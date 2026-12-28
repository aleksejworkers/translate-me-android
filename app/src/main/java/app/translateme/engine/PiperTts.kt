package app.translateme.engine

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/** A Piper voice; [dir] is an unpacked sherpa-onnx voice archive. */
class PiperTts(dir: File, threads: Int) : SpeechSynthesizer {
    private val tts: OfflineTts

    init {
        // sherpa-onnx terminates the process when a file is missing, so check first.
        val model = dir.listFiles().orEmpty().singleOrNull { it.extension == "onnx" }
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        check(model != null && tokens.isFile && espeak.isDirectory) { "incomplete voice in ${dir.name}" }
        val vits = OfflineTtsVitsModelConfig(model = model.path, tokens = tokens.path, dataDir = espeak.path)
        tts = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(vits = vits, numThreads = threads)))
    }

    override fun synthesize(text: String): Pcm {
        val audio = tts.generate(text, 0, 1f)
        return Pcm(audio.samples, audio.sampleRate)
    }

    override fun close() = tts.release()
}
