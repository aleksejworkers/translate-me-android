package app.translateme.call

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.translateme.R

@Composable
fun CallProbeScreen(probe: CallProbe, onCheck: (String) -> Unit) {
    val state = probe.state
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.call_title), style = MaterialTheme.typography.titleLarge)
        if (state.running) {
            Running(state.stage, probe::stop)
            return@Column
        }
        Text(stringResource(R.string.call_intro))
        if (state.finished) Report(state, probe::answer)
        when (state.access) {
            Access.OLD_ANDROID -> Text(stringResource(R.string.call_old_android))
            Access.NOT_INSTALLED -> Step(R.string.call_install, R.string.call_install_button) { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD))) }
            Access.NOT_RUNNING -> Step(R.string.call_not_running, R.string.call_open_shizuku) { context.openShizuku() }
            Access.OLD_SHIZUKU -> Step(R.string.call_old_shizuku, R.string.call_install_button) { context.open(Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD))) }
            Access.NEEDS_PERMISSION -> Step(R.string.call_permission, R.string.call_allow, probe::requestPermission)
            Access.DENIED -> Step(R.string.call_denied, R.string.call_open_shizuku) { context.openShizuku() }
            Access.READY -> {
                val phrase = stringResource(R.string.call_phrase)
                Step(R.string.call_ready, R.string.call_check) { onCheck(phrase) }
            }
        }
        if (state.access != Access.OLD_ANDROID && state.access != Access.NOT_INSTALLED) {
            Text(stringResource(R.string.call_debugging), style = MaterialTheme.typography.bodySmall)
            TextButton({ context.open(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }) { Text(stringResource(R.string.call_debugging_button)) }
        }
    }
}

@Composable
private fun Running(stage: Int, onStop: () -> Unit) {
    val text = when (stage) {
        ProbeProtocol.STAGE_LISTEN -> R.string.call_stage_listen
        ProbeProtocol.STAGE_PLAY -> R.string.call_stage_play
        ProbeProtocol.STAGE_SPEAK -> R.string.call_stage_speak
        else -> R.string.call_connecting
    }
    Text(stringResource(text), style = MaterialTheme.typography.headlineSmall)
    OutlinedButton(onStop, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.call_stop)) }
}

@Composable
private fun Report(state: ProbeState, onAnswer: (Heard) -> Unit) {
    if (state.error.isNotEmpty()) {
        val text = if (state.error == ProbeProtocol.NO_CALL) stringResource(R.string.call_no_call) else stringResource(R.string.call_failed, state.error)
        Text(text, color = MaterialTheme.colorScheme.error)
        return
    }
    Text(stringResource(R.string.call_hears_peer, yesNo(state.hearsPeer)))
    Text(stringResource(R.string.call_hears_you, yesNo(state.hearsYou)))
    if (state.answer != null) {
        Text(stringResource(R.string.call_thanks))
        return
    }
    Text(stringResource(R.string.call_question), style = MaterialTheme.typography.titleMedium)
    val answers = listOf(
        Heard.ONE to R.string.call_heard_one, Heard.TWO to R.string.call_heard_two,
        Heard.BOTH to R.string.call_heard_both, Heard.NONE to R.string.call_heard_none,
    )
    answers.forEach { (heard, label) ->
        OutlinedButton({ onAnswer(heard) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(label)) }
    }
}

@Composable
private fun yesNo(value: Boolean) = stringResource(if (value) R.string.yes else R.string.no)

@Composable
private fun Step(text: Int, button: Int, onClick: () -> Unit) {
    Text(stringResource(text))
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp)) { Text(stringResource(button)) }
}

/** Some phones have no browser or hide the settings page; that must not crash the app. */
private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent) }
}

private fun Context.openShizuku() {
    packageManager.getLaunchIntentForPackage(CallProbe.SHIZUKU_PACKAGE)?.let(::open)
}

private const val DOWNLOAD = "https://shizuku.rikka.app/download/"
