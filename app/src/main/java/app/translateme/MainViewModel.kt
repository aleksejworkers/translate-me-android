package app.translateme

import android.app.Application
import android.content.Context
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
import app.translateme.engine.SpeechRecognizer
import app.translateme.engine.SpeechSynthesizer
import app.translateme.engine.TinyAsr
import app.translateme.engine.TinyLid
import app.translateme.engine.Translator
import app.translateme.log.AppLog
import app.translateme.log.memoryUse
import app.translateme.models.ModelDownloader
import app.translateme.models.NotEnoughSpaceException
import app.translateme.models.parseManifest
import app.translateme.pipeline.ChainResult
import app.translateme.pipeline.ChainTest
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.EngineSet
import app.translateme.pipeline.Pivot
import app.translateme.pipeline.RussianUkrainian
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
    private val manifest = parseManifest(app.assets.open("models.json").bufferedReader().use { it.readText() })
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The language of the other person, for talks and calls alike. */
    var peer by mutableStateOf(Language.peers.find { it.code == settings.getString("peer", null) } ?: Language.EN)
        private set
    private var models = modelsFor(peer)

    // Engines are not thread-safe, so they are created and used only on this thread.
    private val engineThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var chain: ChainTest? = null
    private val speaker = Speaker(app)

    /** Call only on [engineThread]. */
    private val engines = object : EngineSet {
        private val recognizers = mutableMapOf<String, SpeechRecognizer>()
        private val translators = mutableMapOf<String, Translator>()
        private val voices = mutableMapOf<Language, SpeechSynthesizer>()

        override fun recognizer(language: Language) = recognizers.getOrPut(asrModel(language)) {
            timed("asr ${asrModel(language)}") { TinyAsr(models.file("asr/${asrModel(language)}.tzf"), models.file("asr/silero_vad.onnx"), THREADS) }
        }

        override fun translator(from: Language, to: Language): Translator = when {
            // One model for both directions.
            from == Language.UK || to == Language.UK -> RussianUkrainian(direct(Language.RU, Language.UK), to)
            from == Language.EN || to == Language.EN -> direct(from, to)
            else -> Pivot(direct(from, Language.EN), direct(Language.EN, to))
        }

        private fun direct(from: Language, to: Language) =
            translators.getOrPut(from.code + to.code) { timed("mt $from-$to") { Bergamot(models.file("mt/${from.code}${to.code}")) } }

        override fun voice(language: Language) =
            voices.getOrPut(language) { timed("tts $language") { PiperTts(models.file("tts/${language.code}"), THREADS) } }

        override fun keepOnly(peer: Language) {
            val languages = setOf(Language.RU, peer)
            // Only Ukrainian does without English in the middle.
            val codes = (if (peer == Language.UK) languages else languages + Language.EN).map { it.code }
            recognizers.closeOthers { model -> languages.any { asrModel(it) == model } }
            translators.closeOthers { it.take(2) in codes && it.drop(2) in codes }
            voices.closeOthers { it in languages }
        }

        private fun <K> MutableMap<K, out AutoCloseable>.closeOthers(keep: (K) -> Boolean) {
            val unused = keys.filterNot(keep)
            unused.forEach { remove(it)?.close() }
        }

        /** One file may hold several languages. */
        private fun asrModel(language: Language) = when (language) {
            Language.RU, Language.EN, Language.UK -> "en-ru-uk"
            Language.DE -> "fr-de"
            Language.PL -> "pl-cs-sk"
        }

        private fun <T> timed(name: String, load: () -> T): T {
            val start = System.nanoTime()
            return load().also { log.write("engines", "$name loaded in ${(System.nanoTime() - start) / 1_000_000}ms, ${memoryUse()}") }
        }
    }

    val conversation = Conversation(viewModelScope, engineThread, engines, { microphone() }, { pcm, _ -> speaker.play(pcm) }, { message, error -> log.write("talk", message, error) }, peer)

    private val lazyCalls = lazy {
        TelegramCalls(app, viewModelScope, engineThread, engines, speaker) { message, error -> log.write("telegram", message, error) }
    }
    val telegram by lazyCalls

    /** What is being typed; also filled by other apps through "Translate". */
    var input by mutableStateOf("")

    var state by mutableStateOf(currentState())
        private set

    /** The engines are shared, so the language stays the same during a call, a check or a download. */
    val canChoosePeer get() = state !is UiState.Downloading && (state as? UiState.Ready)?.running != true && !(lazyCalls.isInitialized() && telegram.busy)

    fun choosePeer(language: Language) {
        if (language == peer || !canChoosePeer) return
        peer = language
        settings.edit().putString("peer", language.code).apply()
        models = modelsFor(language)
        state = currentState()
        conversation.setPeer(language)
    }

    private fun modelsFor(language: Language) =
        ModelDownloader(File(getApplication<Application>().filesDir, "models"), manifest.filter { it.pack == null || it.pack == language.code })

    private fun currentState(error: UiError? = null): UiState = if (models.isReady()) UiState.Ready() else UiState.NeedModels(models.missingBytes(), error)

    val callProbe = CallProbe(app, log)

    init {
        log.write("app", "start ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.SDK_INT}")
    }

    fun download() {
        if (state is UiState.Downloading) return
        val installed = models.totalBytes - models.missingBytes()
        val total = models.missingBytes()
        state = UiState.Downloading(0, total)
        viewModelScope.launch {
            state = try {
                withContext(Dispatchers.IO) {
                    var shown = 0L
                    models.install { done ->
                        if (done - shown >= PROGRESS_STEP || done == models.totalBytes) {
                            shown = done
                            viewModelScope.launch {
                                if (state is UiState.Downloading) state = UiState.Downloading(done - installed, total)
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
                UiState.NeedModels(models.missingBytes(), describe(e))
            }
        }
    }

    fun run(phrase: String, from: Language) {
        if ((state as? UiState.Ready)?.running != false) return
        state = UiState.Ready(running = true)
        viewModelScope.launch {
            state = try {
                val result = withContext(engineThread) { (chain ?: load().also { chain = it }).run(phrase, from, if (from == Language.RU) peer else Language.RU) }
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
        engines = engines,
        detector = TinyLid(models.file("asr/tinylid.bin"), models.file("asr/silero_vad.onnx")),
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
