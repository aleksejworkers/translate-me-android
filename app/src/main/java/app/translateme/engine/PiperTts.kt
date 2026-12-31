package app.translateme.engine

import app.translateme.pipeline.UkrainianReading
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/** A Piper voice; [dir] is an unpacked sherpa-onnx voice archive. With stress.bin instead of the espeak data the voice reads Ukrainian letters. */
class PiperTts(dir: File, threads: Int) : SpeechSynthesizer {
    private val tts: OfflineTts
    private val reading: UkrainianReading?

    init {
        // sherpa-onnx terminates the process when a file is missing, so check first.
        val model = dir.listFiles().orEmpty().singleOrNull { it.extension == "onnx" }
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        val stress = File(dir, "stress.bin")
        check(model != null && tokens.isFile && (espeak.isDirectory || stress.isFile)) { "incomplete voice in ${dir.name}" }
        reading = if (stress.isFile) UkrainianReading(StressDictionary.open(stress)::vowel) else null
        val vits = OfflineTtsVitsModelConfig(model = model.path, tokens = tokens.path, dataDir = if (reading == null) espeak.path else "")
        tts = OfflineTts(config = OfflineTtsConfig(model = OfflineTtsModelConfig(vits = vits, numThreads = threads)))
    }

    override fun synthesize(text: String): Pcm {
        val spoken = reading?.prepare(text) ?: text
        // Nothing to say, for example only an emoji.
        if (reading != null && spoken.none(Char::isLetter)) return Pcm(FloatArray(0), tts.sampleRate())
        val audio = tts.generate(spoken, 0, 1f)
        return Pcm(audio.samples, audio.sampleRate)
    }

    override fun close() = tts.release()
}
