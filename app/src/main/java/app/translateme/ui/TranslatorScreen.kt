package app.translateme.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.translateme.R
import app.translateme.engine.Language
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.ConversationState
import app.translateme.pipeline.Doubt
import app.translateme.pipeline.Phase
import app.translateme.pipeline.Problem
import app.translateme.pipeline.Turn

@Composable
fun TranslatorScreen(conversation: Conversation, input: String, onInput: (String) -> Unit, modifier: Modifier = Modifier) {
    val state by conversation.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var asked by remember { mutableStateOf<Language?>(null) }
    var refused by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        if (granted) asked?.let(conversation::listen)
    }
    val talk = { language: Language ->
        keyboard?.hide()
        when {
            state.phase == Phase.LISTENING && state.speaker == language -> conversation.stopListening()
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> {
                refused = false
                conversation.listen(language)
            }
            else -> {
                asked = language
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Turns(state, conversation, onInput, Modifier.weight(1f))
        Status(state, conversation::cancel)
        if (refused) {
            Text(stringResource(R.string.microphone_refused), color = MaterialTheme.colorScheme.error)
            TextButton({ context.openAppSettings() }) { Text(stringResource(R.string.open_settings)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, onInput, Modifier.weight(1f), label = { Text(stringResource(R.string.type_text)) }, maxLines = 5)
            Button(
                onClick = { keyboard?.hide(); conversation.translate(input); onInput("") },
                enabled = input.isNotBlank(),
                modifier = Modifier.heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.translate)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(state.me, state.peer).forEach { TalkButton(it, state, { talk(it) }, Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun Turns(state: ConversationState, conversation: Conversation, onEdit: (String) -> Unit, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(state.turns.size) { if (state.turns.isNotEmpty()) list.animateScrollToItem(state.turns.lastIndex) }
    LazyColumn(modifier.fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.turns.isEmpty()) item { Text(stringResource(R.string.translator_hint)) }
        items(state.turns, key = Turn::id) { TurnCard(it, it.from == state.me, conversation, onEdit) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnCard(turn: Turn, mine: Boolean, conversation: Conversation, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Card(colors = CardDefaults.cardColors(containerColor = if (mine) colors.primaryContainer else colors.tertiaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${turn.from.label} → ${turn.to.label}", style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(turn.translated, style = MaterialTheme.typography.headlineSmall) }
            Text(turn.original, style = MaterialTheme.typography.bodyMedium)
            turn.doubt?.let {
                val text = when (it) {
                    Doubt.SPOKEN_TIME -> R.string.doubt_time
                    Doubt.NUMBER -> R.string.doubt_number
                }
                Text(stringResource(text), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            turn.back?.let { Text(stringResource(R.string.back_translation, it), style = MaterialTheme.typography.bodyMedium) }
            Button({ context.copy(turn.translated) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.copy)) }
            FlowRow {
                TextButton({ conversation.repeat(turn) }) { Text(stringResource(R.string.speak)) }
                TextButton({ onEdit(turn.original) }) { Text(stringResource(R.string.edit)) }
                if (turn.back == null) TextButton({ conversation.checkBack(turn) }) { Text(stringResource(R.string.check_back)) }
            }
        }
    }
}

@Composable
internal fun Status(state: ConversationState, onCancel: () -> Unit) {
    val phase = when (state.phase) {
        Phase.IDLE -> null
        Phase.LISTENING -> R.string.phase_listening
        Phase.TRANSLATING -> R.string.phase_translating
        Phase.SPEAKING -> R.string.phase_speaking
    }
    if (phase != null) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(stringResource(phase), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
            TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
        }
        // Not final yet, hence the muted colour.
        if (state.draft.isNotEmpty()) Text(state.draft, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6)
    }
    val problem = when (state.problem) {
        null -> return
        Problem.NO_SPEECH -> R.string.problem_no_speech
        Problem.MICROPHONE -> R.string.problem_microphone
        Problem.ENGINE -> R.string.problem_engine
    }
    Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TalkButton(language: Language, state: ConversationState, onClick: () -> Unit, modifier: Modifier) {
    val active = state.phase == Phase.LISTENING && state.speaker == language
    val colors = MaterialTheme.colorScheme
    // In the language of the one who presses it.
    val label = when (language) {
        Language.EN -> if (active) "Done" else "Speak"
        Language.DE -> if (active) "Fertig" else "Sprechen"
        Language.PL -> if (active) "Gotowe" else "Mów"
        Language.RU -> if (active) "Готово" else "Говорить"
        Language.UK -> if (active) "Готово" else "Говорити"
    }
    Button(
        onClick,
        modifier.heightIn(min = 96.dp),
        colors = when {
            active -> ButtonDefaults.buttonColors(colors.error, colors.onError)
            language == state.me -> ButtonDefaults.buttonColors(colors.primary, colors.onPrimary)
            else -> ButtonDefaults.buttonColors(colors.tertiary, colors.onTertiary)
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(language.label, style = MaterialTheme.typography.labelMedium)
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
fun VoiceSwitch(conversation: Conversation) {
    val state by conversation.state.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(state.voice, conversation::setVoice)
        Text(stringResource(R.string.speak_translation), Modifier.weight(1f))
        if (state.turns.isNotEmpty()) TextButton(conversation::clear) { Text(stringResource(R.string.clear)) }
    }
}

private fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    // Newer versions of Android confirm it themselves.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

/** The owner's language on the left, as on the buttons below. Choosing the language of the other side swaps them. */
@Composable
fun LanguagePicker(languages: Pair<Language, Language>, enabled: Boolean, onChoose: (me: Language, peer: Language) -> Unit) {
    val (me, peer) = languages
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.Bottom) {
        LanguageMenu(R.string.my_language, me, enabled, Modifier.weight(1f)) { onChoose(it, if (it == peer) me else peer) }
        val swap = stringResource(R.string.swap_languages)
        TextButton({ onChoose(peer, me) }, Modifier.semantics { contentDescription = swap }, enabled) { Text("⇄", style = MaterialTheme.typography.titleLarge) }
        LanguageMenu(R.string.their_language, peer, enabled, Modifier.weight(1f)) { onChoose(if (it == me) peer else me, it) }
    }
}

@Composable
private fun LanguageMenu(label: Int, chosen: Language, enabled: Boolean, modifier: Modifier, onChoose: (Language) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(stringResource(chosen.title()) + " ▾", maxLines = 1)
            }
            DropdownMenu(open, { open = false }) {
                Language.entries.forEach { DropdownMenuItem({ Text(stringResource(it.title())) }, { open = false; onChoose(it) }) }
            }
        }
    }
}

internal fun Language.title() = when (this) {
    Language.RU -> R.string.russian
    Language.EN -> R.string.english
    Language.DE -> R.string.german
    Language.PL -> R.string.polish
    Language.UK -> R.string.ukrainian
}

private fun Context.openAppSettings() {
    runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
}
