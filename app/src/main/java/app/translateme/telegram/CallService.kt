package app.translateme.telegram

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.translateme.MainActivity
import app.translateme.R
import app.translateme.engine.Language
import app.translateme.pipeline.ConversationState
import app.translateme.pipeline.Phase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What the notification says about a call. */
enum class CallNotice(val text: Int) {
    WAITING(R.string.notice_waiting),
    HEARING(R.string.notice_hearing),
    YOUR_TURN(R.string.notice_your_turn),
    TRANSLATING(R.string.phase_translating),
    SPEAKING(R.string.phase_speaking),
}

/** Null when the call is over. */
fun noticeOf(call: CallPhase, talk: ConversationState): CallNotice? = when (call) {
    CallPhase.ENDED -> null
    CallPhase.DIALING, CallPhase.RINGING, CallPhase.CONNECTING -> CallNotice.WAITING
    CallPhase.TALKING -> when (talk.phase) {
        Phase.TRANSLATING -> CallNotice.TRANSLATING
        Phase.SPEAKING -> CallNotice.SPEAKING
        Phase.LISTENING, Phase.IDLE -> if (talk.speaker == Language.RU) CallNotice.YOUR_TURN else CallNotice.HEARING
    }
}

/** What the service needs from a call. Everything is used on the main thread. */
class CallControls(
    val notices: Flow<CallNotice?>,
    val talk: () -> Unit,
    val hangUp: () -> Unit,
    val log: (String, Throwable?) -> Unit,
)

/**
 * Keeps a call alive while the app is not on the screen: without it Android silences the microphone and may stop the
 * process. The call itself lives in [TelegramCalls].
 */
class CallService : Service() {
    private var scope: CoroutineScope? = null
    private var updates: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controls = current
        if (controls == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            TALK -> controls.talk()
            HANG_UP -> controls.hangUp()
            else -> begin(controls)
        }
        // After the process is gone there is no call to come back to.
        return START_NOT_STICKY
    }

    private fun begin(controls: CallControls) {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notice_channel), NotificationManager.IMPORTANCE_LOW))
        try {
            show(notification(CallNotice.WAITING))
        } catch (e: RuntimeException) {
            // The call goes on, but only on the screen.
            controls.log("no background mode", e)
            stopSelf()
            return
        }
        controls.log("background mode on", null)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "translate-me:call").apply { acquire(LONGEST_CALL_MS) }
        }
        val scope = scope ?: MainScope().also { scope = it }
        updates?.cancel()
        updates = scope.launch {
            controls.notices.collect { if (it != null) getSystemService(NotificationManager::class.java).notify(ID, notification(it)) }
        }
    }

    private fun show(notification: Notification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return startForeground(ID, notification)
        // The microphone type is refused without the permission; the call then works by typing.
        val microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        startForeground(ID, notification, if (microphone) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    /** It is visible on the lock screen, so neither the name nor the words are in it. */
    private fun notification(notice: CallNotice): Notification {
        val open = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(getString(R.string.notice_title))
            .setContentText(getString(notice.text))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (notice != CallNotice.WAITING) addAction(action(if (notice == CallNotice.YOUR_TURN) R.string.notice_done else R.string.notice_talk, TALK))
                addAction(action(R.string.tg_hang_up, HANG_UP))
            }
            .build()
    }

    private fun action(title: Int, name: String): Notification.Action {
        val intent = PendingIntent.getService(this, 0, Intent(this, CallService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null as Icon?, getString(title), intent).build()
    }

    /** Swiping the app away ends the call, as the user can no longer see it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        current?.hangUp()
        stopSelf()
    }

    override fun onDestroy() {
        scope?.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    companion object {
        private const val CHANNEL = "call"
        private const val ID = 1
        private const val LONGEST_CALL_MS = 3 * 60 * 60 * 1_000L
        internal const val TALK = "app.translateme.TALK"
        internal const val HANG_UP = "app.translateme.HANG_UP"

        private var current: CallControls? = null

        /** Call while the app is on the screen: only then Android lets the microphone work in the background. */
        fun start(context: Context, controls: CallControls) {
            current = controls
            try {
                context.startService(Intent(context, CallService::class.java))
            } catch (e: IllegalStateException) {
                controls.log("no background mode", e)
            }
        }

        fun stop(context: Context, controls: CallControls) {
            // A new call may already have taken over.
            if (current !== controls) return
            current = null
            context.stopService(Intent(context, CallService::class.java))
        }
    }
}
