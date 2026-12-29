package app.translateme

import android.app.Application
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.translateme.audio.Speaker
import app.translateme.audio.microphone
import app.translateme.call.CallProbe
import app.translateme.call.toPcm16
import app.translateme.engine.Bergamot
import app.translateme.engine.Language
import app.translateme.engine.PiperTts
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.TinyAsr
import app.translateme.engine.TinyLid
import app.translateme.engine.Translator
import app.translateme.log.AppLog
import app.translateme.models.ModelDownloader
import app.translateme.models.NotEnoughSpaceException
import app.translateme.models.parseManifest
import app.translateme.pipeline.ChainResult
import app.translateme.pipeline.ChainTest
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.EngineSet
import app.translateme.telegram.TelegramCalls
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
    private val speaker = Speaker(app)

    /** Call only on [engineThread]. */
    private val engines = object : EngineSet {
        private val recognizer by lazy { timed("asr") { TinyAsr(models.file("asr/en-ru-uk.tzf"), models.file("asr/silero_vad.onnx"), THREADS) } }
        private val translators = mutableMapOf<Language, Translator>()
        private val voices = mutableMapOf<Language, SpeechSynthesizer>()

        override fun recognizer() = recognizer
        override fun translator(from: Language) =
            translators.getOrPut(from) { timed("mt $from") { Bergamot(models.file("mt/${from.code}${from.other.code}")) } }
        override fun voice(language: Language) =
            voices.getOrPut(language) { timed("tts $language") { PiperTts(models.file("tts/${language.code}"), THREADS) } }

        private fun <T> timed(name: String, load: () -> T): T {
            val start = System.nanoTime()
            return load().also { log.write("engines", "$name loaded in ${(System.nanoTime() - start) / 1_000_000}ms") }
        }
    }

    val conversation = Conversation(viewModelScope, engineThread, engines, { microphone() }, { pcm, _ -> speaker.play(pcm) }) { message, error ->
        log.write("talk", message, error)
    }

    private val lazyCalls = lazy {
        TelegramCalls(app, viewModelScope, engineThread, engines, speaker) { message, error -> log.write("telegram", message, error) }
    }
    val telegram by lazyCalls

    /** What is being typed; also filled by other apps through "Translate". */
    var input by mutableStateOf("")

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
                speaker.play(result.speech)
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
                    engines.voice(Language.RU).synthesize(phrase).resampled(CallProbe.SAMPLE_RATE).toPcm16()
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

    private fun load() = ChainTest(
        recognizer = engines.recognizer(),
        detector = TinyLid(models.file("asr/tinylid.bin"), models.file("asr/silero_vad.onnx")),
        translators = Language.entries.associateWith(engines::translator),
        voices = Language.entries.associateWith(engines::voice),
    )

    private fun describe(e: Exception): UiError = when (e) {
        is NotEnoughSpaceException -> UiError.NoSpace(e.missingBytes)
        is IOException -> UiError.Network
        else -> UiError.Other(e.message ?: e.javaClass.simpleName)
    }

    override fun onCleared() {
        callProbe.close()
        if (lazyCalls.isInitialized()) telegram.close()
        engineThread.close()
    }

    private companion object {
        const val THREADS = 2
        const val PROGRESS_STEP = 500_000L
    }
}
