package app.translateme.engine

import java.io.File

internal object AsrNative {
    init {
        System.loadLibrary("translate_asr")
    }

    @JvmStatic external fun loadModel(asr: String, vad: String, threads: Int): Long
    @JvmStatic external fun freeModel(model: Long)
    @JvmStatic external fun newSession(model: Long, lang: String): Long
    @JvmStatic external fun push(session: Long, pcm: FloatArray): String
    @JvmStatic external fun finish(session: Long): String
    @JvmStatic external fun freeSession(session: Long)
    @JvmStatic external fun loadDetector(lid: String, vad: String): Long
    @JvmStatic external fun freeDetector(detector: Long)
    @JvmStatic external fun detect(detector: Long, pcm: FloatArray, candidates: String, probability: FloatArray): String?
}

/** Owns a native object and makes a use after close an exception rather than a crash. */
internal class Handle(private var value: Long, private val free: (Long) -> Unit) : AutoCloseable {
    fun get(): Long = value.also { check(it != 0L) { "already closed" } }

    override fun close() {
        if (value != 0L) free(value)
        value = 0
    }
}

class TinyAsr(model: File, vad: File, threads: Int) : SpeechRecognizer {
    private val handle = Handle(AsrNative.loadModel(model.path, vad.path, threads), AsrNative::freeModel)
    private var sessions = 0
    private var closing = false

    override fun open(language: Language): RecognitionSession {
        val session = Handle(AsrNative.newSession(handle.get(), language.code), AsrNative::freeSession)
        sessions++
        return object : RecognitionSession {
            override fun push(pcm: FloatArray) = parseAsrEvents(AsrNative.push(session.get(), pcm))
            override fun finish() = parseAsrEvents(AsrNative.finish(session.get()))
            private var open = true
            override fun close() {
                if (!open) return
                open = false
                session.close()
                if (--sessions == 0 && closing) handle.close()
            }
        }
    }

    /** A session still in use keeps the model alive until it ends. */
    override fun close() {
        closing = true
        if (sessions == 0) handle.close()
    }
}

class TinyLid(model: File, vad: File) : LanguageDetector {
    private val handle = Handle(AsrNative.loadDetector(model.path, vad.path), AsrNative::freeDetector)

    override fun detect(pcm: FloatArray, candidates: List<Language>): Detection? {
        val probability = FloatArray(1)
        val code = AsrNative.detect(handle.get(), pcm, candidates.joinToString(",") { it.code }, probability)
        return code?.let { found -> Detection(candidates.first { it.code == found }, probability[0]) }
    }

    override fun close() = handle.close()
}
