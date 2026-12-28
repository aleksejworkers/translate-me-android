package app.translateme.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder.AudioSource
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import app.translateme.call.ProbeProtocol.NO_CALL
import app.translateme.call.ProbeProtocol.RATE
import app.translateme.call.ProbeProtocol.STAGE_LISTEN
import app.translateme.call.ProbeProtocol.STAGE_PLAY
import app.translateme.call.ProbeProtocol.STAGE_SPEAK
import java.lang.reflect.InvocationTargetException
import kotlin.system.exitProcess

/**
 * Created by Shizuku in a separate process of the shell user, which may read call audio and play into the call.
 * Tries both known routes: "redirect" (the call redirection API, Android 13+) and "direct" (voice call source and
 * telephony output device). Measures loudness only.
 */
@Keep
@RequiresApi(31)
@SuppressLint("MissingPermission") // The shell user holds the permissions, not the APK.
class CallProbeService(context: Context) : ICallProbeService.Stub() {
    private val appUid = context.applicationInfo.uid
    private val shell by lazy { ShellAudioContext(ShellAudioContext.systemContext()) }
    private val audio by lazy {
        AudioManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(shell)
    }
    @Volatile private var worker: Thread? = null

    override fun start(speech: ByteArray, listener: ICallProbeListener) {
        checkCaller()
        synchronized(this) {
            check(worker?.isAlive != true) { "already running" }
            worker = Thread({ run(speech, listener) }, "call-probe").apply { start() }
        }
    }

    override fun stop() {
        checkCaller()
        worker?.interrupt()
    }

    override fun destroy() {
        // Shizuku itself calls this one.
        worker?.interrupt()
        exitProcess(0)
    }

    private fun checkCaller() {
        if (Binder.getCallingUid() != appUid) throw SecurityException("foreign caller")
    }

    private fun run(speech: ByteArray, listener: ICallProbeListener) {
        // The app may die in the middle of a call: do not keep holding the call audio.
        val self = Thread.currentThread()
        val death = IBinder.DeathRecipient { self.interrupt() }
        var error = ""
        try {
            listener.asBinder().linkToDeath(death, 0)
            if (!inCall()) throw IllegalStateException(NO_CALL)
            probe(speech, listener)
        } catch (_: InterruptedException) {
            error = "stopped"
        } catch (e: Throwable) {
            error = describe(e)
        }
        runCatching { listener.asBinder().unlinkToDeath(death, 0) }
        runCatching { listener.onFinished(error) }
    }

    private fun probe(speech: ByteArray, listener: ICallProbeListener) {
        fun report(m: Measurement) = listener.onMeasured(m.name, m.peak, m.voicedFrames, m.frames, m.note)

        report(Measurement("setup", 0, 0, 0, setup()))
        listener.onStage(STAGE_LISTEN)
        val redirected = measure("peer-redirect", LISTEN_MS, ::redirectedRecord).also(::report)
        val direct = measure("peer-direct", LISTEN_MS) { record(AudioSource.VOICE_DOWNLINK) }.also(::report)

        listener.onStage(STAGE_PLAY)
        report(play("play-redirect", beepsThenSpeech(1, speech, RATE), ::redirectedTrack))
        pause(1_000)
        report(play("play-direct", beepsThenSpeech(2, speech, RATE), ::directTrack))

        // The microphone has to work while the call audio is held, as it will during translation.
        listener.onStage(STAGE_SPEAK)
        val useRedirect = redirected.voicedFrames > direct.voicedFrames
        val held = runCatching { if (useRedirect) redirectedRecord() else record(AudioSource.VOICE_DOWNLINK) }.getOrNull()
        val track = runCatching { if (useRedirect) redirectedTrack() else directTrack() }.getOrNull()
        try {
            runCatching { held?.startRecording(); track?.play() }
            val sources = listOf("mic" to AudioSource.MIC, "recognition" to AudioSource.VOICE_RECOGNITION, "uplink" to AudioSource.VOICE_UPLINK)
            for ((name, source) in sources) report(measure("you-$name", SPEAK_MS) { record(source) })
        } finally {
            held?.release()
            track?.release()
        }
    }

    /** Tells from the log alone why a route is closed on this phone. */
    private fun setup(): String {
        val attribution = runCatching { shell.installAsProcessDefault() }.exceptionOrNull()?.let(::describe) ?: "ok"
        val interceptable = runCatching { AudioManager::class.java.getMethod("isPstnCallAudioInterceptable").invoke(audio).let { "$it" } }
            .getOrElse(::describe)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        return "sdk=${Build.VERSION.SDK_INT} attribution=$attribution interceptable=$interceptable outputs=$outputs"
    }

    /** A route that does not work is a result, not a failure of the whole check. */
    private fun measure(name: String, millis: Long, open: () -> AudioRecord): Measurement {
        val meter = LevelMeter(FRAME)
        var note = ""
        var record: AudioRecord? = null
        try {
            record = open().also { it.startRecording() }
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "did not start" }
            val buffer = ShortArray(FRAME)
            val end = SystemClock.elapsedRealtime() + millis
            // Non-blocking: some audio drivers never return from a blocking read.
            while (SystemClock.elapsedRealtime() < end) {
                val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "read error $count" }
                if (count > 0) meter.add(buffer, count) else pause(10)
                requireCall()
            }
        } catch (e: CallEndedException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Throwable) {
            note = describe(e)
        } finally {
            record?.release()
        }
        return Measurement(name, meter.peak, meter.voicedFrames, meter.frames, note)
    }

    private fun play(name: String, pcm: ByteArray, open: () -> AudioTrack): Measurement {
        var written = 0
        var note = ""
        var track: AudioTrack? = null
        try {
            track = open().also { it.play() }
            // Half a second of silence at the end pushes the last words out of the buffers.
            val data = pcm + ByteArray(RATE)
            val end = SystemClock.elapsedRealtime() + data.size * 1000L / (2 * RATE) + 3_000
            while (written < data.size && SystemClock.elapsedRealtime() < end) {
                val count = track.write(data, written, minOf(data.size - written, FRAME * 2), AudioTrack.WRITE_NON_BLOCKING)
                check(count >= 0) { "write error $count" }
                written += count
                if (count == 0) pause(10)
                requireCall()
            }
            pause(500)
            note = "device=${track.routedDevice?.type}" + if (written < data.size) " stalled" else ""
        } catch (e: CallEndedException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Throwable) {
            note = describe(e)
        } finally {
            track?.release()
        }
        return Measurement(name, 0, 0, written / (FRAME * 2), note)
    }

    private fun record(source: Int): AudioRecord = AudioRecord.Builder().setContext(shell).setAudioSource(source)
        .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO)).setBufferSizeInBytes(BUFFER).build()

    private fun redirectedRecord() =
        AudioManager::class.java.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat::class.java)
            .invoke(audio, format(AudioFormat.CHANNEL_IN_MONO)) as AudioRecord

    private fun redirectedTrack() =
        AudioManager::class.java.getMethod("getCallUplinkInjectionAudioTrack", AudioFormat::class.java)
            .invoke(audio, format(AudioFormat.CHANNEL_OUT_MONO)) as AudioTrack

    private fun directTrack(): AudioTrack {
        val device = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY }
        checkNotNull(device) { "no telephony output" }
        val builder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO)).setBufferSizeInBytes(BUFFER)
        if (Build.VERSION.SDK_INT >= 34) builder.setContext(shell)
        val track = builder.build()
        if (!track.setPreferredDevice(device)) {
            track.release()
            error("telephony output refused")
        }
        return track
    }

    private fun format(channel: Int) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(RATE).setChannelMask(channel).build()

    private fun inCall() = audio.mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_CALL_REDIRECT }

    private fun requireCall() {
        if (!inCall()) throw CallEndedException()
    }

    private fun pause(millis: Long) = Thread.sleep(millis)

    private fun describe(error: Throwable): String {
        var cause = error
        while (cause is InvocationTargetException) cause = cause.cause ?: break
        if (cause.message == NO_CALL) return NO_CALL
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    private class CallEndedException : Exception("the call has ended")

    companion object {
        private const val FRAME = RATE / 50
        private const val BUFFER = FRAME * 2 * 10
        private const val LISTEN_MS = 6_000L
        private const val SPEAK_MS = 4_000L
    }
}
