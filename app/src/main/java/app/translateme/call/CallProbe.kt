package app.translateme.call

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.translateme.log.AppLog
import rikka.shizuku.Shizuku

enum class Access { OLD_ANDROID, NOT_INSTALLED, NOT_RUNNING, OLD_SHIZUKU, NEEDS_PERMISSION, DENIED, READY }

enum class Heard { ONE, TWO, BOTH, NONE }

data class ProbeState(
    val access: Access = Access.NOT_RUNNING,
    val running: Boolean = false,
    val stage: Int = 0,
    val measurements: List<Measurement> = emptyList(),
    val finished: Boolean = false,
    val error: String = "",
    val answer: Heard? = null,
) {
    val hearsPeer get() = measurements.any { it.name.startsWith("peer-") && it.heard }
    val hearsYou get() = measurements.any { it.name.startsWith("you-") && it.heard }
}

/** App side of the call check. Everything here runs on the main thread. */
class CallProbe(private val context: Context, private val log: AppLog) {
    var state by mutableStateOf(ProbeState())
        private set

    private val main = Handler(Looper.getMainLooper())
    private var speech = ByteArray(0)
    private var service: ICallProbeService? = null
    private var bound = false

    private val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, "app.translateme.call.CallProbeService"))
        .daemon(false)
        .processNameSuffix("call")
        // A reinstalled APK must not talk to the old code.
        .version((context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime / 1000 % Int.MAX_VALUE).toInt())

    private val binderReceived = Shizuku.OnBinderReceivedListener { main.post(::refresh) }
    private val binderDead = Shizuku.OnBinderDeadListener { main.post { fail("Shizuku stopped"); refresh() } }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> main.post(::refresh) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
            if (!state.running) return
            try {
                service = ICallProbeService.Stub.asInterface(binder).also { it.start(speech, listener) }
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = fail("the helper process stopped")
    }

    private val listener = object : ICallProbeListener.Stub() {
        override fun onStage(stage: Int) = onMain { state = state.copy(stage = stage) }

        override fun onMeasured(name: String, peak: Int, voicedFrames: Int, frames: Int, note: String) = onMain {
            val measurement = Measurement(name, peak, voicedFrames, frames, note)
            log.write("call", measurement.toString())
            state = state.copy(measurements = state.measurements + measurement)
        }

        override fun onFinished(error: String) = onMain { finish(error) }
    }

    init {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    fun refresh() {
        state = state.copy(access = access())
    }

    fun requestPermission() {
        try {
            Shizuku.requestPermission(1)
        } catch (e: RuntimeException) {
            log.write("call", "permission request failed", e)
            refresh()
        }
    }

    /** Shows progress at once, because preparing the phrase takes a few seconds. False if a check cannot start. */
    fun begin(): Boolean {
        if (state.running) return false
        refresh()
        if (state.access != Access.READY) return false
        state = ProbeState(access = Access.READY, running = true)
        return true
    }

    fun start(speech: ByteArray) {
        if (!state.running || bound) return // Stopped meanwhile.
        log.write("call", "check started, speech=${speech.isNotEmpty()}")
        this.speech = speech
        try {
            Shizuku.bindUserService(args, connection)
            bound = true
        } catch (e: RuntimeException) {
            fail(e.message ?: e.javaClass.simpleName)
        }
        main.postDelayed(timeout, TIMEOUT_MS)
    }

    fun stop() = fail("stopped")

    fun answer(heard: Heard) {
        log.write("call", "other side heard: $heard")
        state = state.copy(answer = heard)
    }

    fun close() {
        fail("closed")
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
    }

    private val timeout = Runnable { fail("timeout") }

    private fun fail(error: String) {
        if (state.running) finish(error)
    }

    private fun finish(error: String) {
        if (!state.running) return
        main.removeCallbacks(timeout)
        log.write("call", "check finished" + if (error.isEmpty()) "" else ": $error")
        state = state.copy(running = false, finished = true, error = error)
        // Stop first: it releases the call audio even if removing the helper fails.
        runCatching { service?.stop() }
        service = null
        if (bound) runCatching { Shizuku.unbindUserService(args, connection, true) }.onFailure { log.write("call", "unbind failed", it) }
        bound = false
    }

    private fun onMain(block: () -> Unit) {
        main.post { if (state.running) block() }
    }

    private fun access(): Access = when {
        Build.VERSION.SDK_INT < 31 -> Access.OLD_ANDROID
        !Shizuku.pingBinder() -> if (installed()) Access.NOT_RUNNING else Access.NOT_INSTALLED
        else -> try {
            when {
                Shizuku.isPreV11() || Shizuku.getVersion() < 13 -> Access.OLD_SHIZUKU
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Access.READY
                Shizuku.shouldShowRequestPermissionRationale() -> Access.DENIED
                else -> Access.NEEDS_PERMISSION
            }
        } catch (_: RuntimeException) {
            Access.NOT_RUNNING // It stopped between the two calls.
        }
    }

    private fun installed() = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null

    companion object {
        const val SAMPLE_RATE = ProbeProtocol.RATE
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val TIMEOUT_MS = 90_000L
    }
}
