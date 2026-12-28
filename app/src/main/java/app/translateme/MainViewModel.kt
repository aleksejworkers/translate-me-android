package app.translateme

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.translateme.call.CallProbe
import app.translateme.call.toPcm16
import app.translateme.engine.Bergamot
import app.translateme.engine.Language
import app.translateme.engine.Pcm
import app.translateme.engine.PiperTts
import app.translateme.engine.TinyAsr
import app.translateme.engine.TinyLid
import app.translateme.log.AppLog
import app.translateme.models.ModelDownloader
import app.translateme.models.NotEnoughSpaceException
import app.translateme.models.parseManifest
import app.translateme.pipeline.ChainResult
import app.translateme.pipeline.ChainTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

sealed interface UiState {
    data class NeedModels(val totalBytes: Long, val error: UiError? = null) : UiState
    data class Downloading(val doneBytes: Long, val totalBytes: Long) : UiState
    data class Ready(val running: Boolean = false, val result: ChainResult? = null, val error: UiError? = null) : UiState
}

sealed interface UiError {
    data class NoSpace(val missingBytes: Long) : UiError
    data object Network : UiError
    data class Other(val message: String) : UiError
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val log = AppLog(File(app.filesDir, "logs"))
    private val models = ModelDownloader(
        File(app.filesDir, "models"),
        parseManifest(app.assets.open("models.json").bufferedReader().use { it.readText() }),
    )

    // Engines are not thread-safe, so they are created and used only on this thread.
    private val engineThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var chain: ChainTest? = null
    private var track: AudioTrack? = null

    var state by mutableStateOf<UiState>(if (models.isReady()) UiState.Ready() else UiState.NeedModels(models.totalBytes))
        private set

    val callProbe = CallProbe(app, log)

    init {
        log.write("app", "start ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.SDK_INT}")
    }

    fun download() {
        if (state is UiState.Downloading) return
        state = UiState.Downloading(0, models.totalBytes)
        viewModelScope.launch {
            state = try {
                withContext(Dispatchers.IO) {
                    var shown = 0L
                    models.install { done ->
                        if (done - shown >= PROGRESS_STEP || done == models.totalBytes) {
                            shown = done
                            viewModelScope.launch {
                                if (state is UiState.Downloading) state = UiState.Downloading(done, models.totalBytes)
                            }
                        }
                    }
                }
                log.write("models", "installed")
                UiState.Ready()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.write("models", "download failed", e)
                UiState.NeedModels(models.totalBytes, describe(e))
            }
        }
    }

    fun run(phrase: String, from: Language) {
        if ((state as? UiState.Ready)?.running != false) return
        state = UiState.Ready(running = true)
        viewModelScope.launch {
            state = try {
                val result = withContext(engineThread) { (chain ?: load().also { chain = it }).run(phrase, from) }
                // Timings only: the phrase itself must not get into the log.
                log.write("chain", "$from audio=${"%.1f".format(result.inputSeconds)}s lid=${result.detection} " + result.timings.joinToString(" ") { "${it.first}=${it.second}ms" })
                play(result.speech)
                UiState.Ready(result = result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.write("chain", "failed", e)
                UiState.Ready(error = describe(e))
            }
        }
    }

    /** The spoken phrase is a bonus: without the models the other side hears only the beeps. */
    fun checkCall(phrase: String) {
        if (!callProbe.begin()) return
        viewModelScope.launch {
            val speech = if (!models.isReady()) ByteArray(0) else try {
                withContext(engineThread) {
                    PiperTts(models.file("tts/${Language.RU.code}"), THREADS).use { it.synthesize(phrase).resampled(CallProbe.SAMPLE_RATE).toPcm16() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.write("call", "no test phrase", e)
                ByteArray(0)
            }
            callProbe.start(speech)
        }
    }

    private fun load(): ChainTest {
        val start = System.nanoTime()
        val vad = models.file("asr/silero_vad.onnx")
        return ChainTest(
            recognizer = TinyAsr(models.file("asr/en-ru-uk.tzf"), vad, THREADS),
            detector = TinyLid(models.file("asr/tinylid.bin"), vad),
            translators = mapOf(Language.RU to Bergamot(models.file("mt/ruen")), Language.EN to Bergamot(models.file("mt/enru"))),
            voices = Language.entries.associateWith { PiperTts(models.file("tts/${it.code}"), THREADS) },
        ).also { log.write("engines", "loaded in ${(System.nanoTime() - start) / 1_000_000}ms") }
    }

    private fun play(pcm: Pcm) {
        track?.release()
        track = null
        if (pcm.samples.isEmpty()) return
        val bytes = pcm.samples.size * Float.SIZE_BYTES
        val next = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(pcm.sampleRate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bytes)
            .build()
        track = next
        next.write(pcm.samples, 0, pcm.samples.size, AudioTrack.WRITE_BLOCKING)
        next.play()
    }

    private fun describe(e: Exception): UiError = when (e) {
        is NotEnoughSpaceException -> UiError.NoSpace(e.missingBytes)
        is IOException -> UiError.Network
        else -> UiError.Other(e.message ?: e.javaClass.simpleName)
    }

    override fun onCleared() {
        callProbe.close()
        track?.release()
        engineThread.close()
    }

    private companion object {
        const val THREADS = 2
        const val PROGRESS_STEP = 500_000L
    }
}
