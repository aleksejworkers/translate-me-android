// Based on ModernAudioContext from Voice SIP Agent (https://github.com/sparkcyf/android-voice-sip-agent)
// as published in SimBridge (https://github.com/ttabouch12/simbridge), GPL-2.0-or-later. Shortened.
package app.translateme.call

import android.app.Application
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Process
import androidx.annotation.RequiresApi

/**
 * Android checks who asks for call audio. The code runs as the shell user but is loaded from our APK,
 * so it has to name the package that owns the shell uid.
 */
@RequiresApi(31)
class ShellAudioContext(base: Context) : ContextWrapper(base) {
    private val shell = Process.myUid() == Process.SHELL_UID
    private val source = AttributionSource.Builder(Process.myUid()).setPackageName(if (shell) SHELL else null).build()

    override fun getPackageName() = if (shell) SHELL else ""
    override fun getOpPackageName() = packageName
    override fun getAttributionSource() = source
    override fun getApplicationContext(): Context = this
    override fun getDeviceId() = 0

    /** AudioTrack.Builder takes a context only since Android 14, and the call helpers never do. */
    fun installAsProcessDefault() {
        val thread = Class.forName("android.app.ActivityThread")
        val app = thread.getMethod("currentApplication").invoke(null) as? Application ?: return
        val outer = this
        val wrapper = object : ContextWrapper(app.baseContext) {
            override fun getOpPackageName() = outer.opPackageName
            override fun getAttributionSource() = outer.source
        }
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, wrapper)
    }

    companion object {
        private const val SHELL = "com.android.shell"

        fun systemContext(): Context {
            val type = Class.forName("android.app.ActivityThread")
            val thread = type.getMethod("currentActivityThread").invoke(null) ?: type.getMethod("systemMain").invoke(null)
            return type.getMethod("getSystemContext").invoke(thread) as Context
        }
    }
}
