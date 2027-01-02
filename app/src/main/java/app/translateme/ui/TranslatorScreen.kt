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
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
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
        Turns(state, conversation, onInput, Modifier.weight(1f)) {
            Greetings(state.me, state.peer)
            Text(stringResource(R.string.translator_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        if (refused) {
            Text(stringResource(R.string.microphone_refused), color = MaterialTheme.colorScheme.error)
            TextButton({ context.openAppSettings() }) { Text(stringResource(R.string.open_settings)) }
        }
        ProblemText(state)
        if (state.phase == Phase.IDLE) VoiceAndClear(state, conversation) else Progress(state, conversation, conversation::cancel)
        MessageInput(input, onInput, R.string.translate) { keyboard?.hide(); conversation.translate(input); onInput("") }
        // The keyboard needs the room more.
        if (!WindowInsets.isImeVisible) TalkButtons(listOf(state.me, state.peer), state, conversation, talk)
    }
}

/** The send button appears only when there is something to send. */
@Composable
internal fun MessageInput(text: String, onText: (String) -> Unit, action: Int, onSend: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val send: (@Composable () -> Unit)? = if (text.isBlank()) null else {
        { RoundButton(Icons.Send, action, onSend, Modifier.padding(end = 4.dp), container = colors.primary, content = colors.onPrimary) }
    }
    TextInput(text, onText, R.string.type_text, lines = 5, trailing = send)
}

@Composable
internal fun Turns(state: ConversationState, conversation: Conversation, onEdit: (String) -> Unit, modifier: Modifier, empty: @Composable () -> Unit = {}) {
    val list = rememberLazyListState()
    var opened by remember { mutableStateOf<Long?>(null) }
    val draft = state.draft.isNotEmpty() && state.speaker != null
    LaunchedEffect(state.turns.size, draft) {
        opened = null
        if (state.turns.isEmpty()) return@LaunchedEffect
        list.animateScrollToItem(0)
        // A long text is read from its beginning.
        val newest = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 } ?: return@LaunchedEffect
        val hidden = newest.size - list.layoutInfo.viewportSize.height
        if (hidden > 0 && !draft) list.animateScrollToItem(0, hidden)
    }
    if (state.turns.isEmpty() && !draft) {
        LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) { item { Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { empty() } } }
        return
    }
    // Reversed: the newest turn stays above the buttons when it grows or when the room gets smaller.
    LazyColumn(modifier.fillMaxWidth().fadingTop(), list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom), contentPadding = PaddingValues(top = 20.dp)) {
        // Not final yet, hence only an outline of colour.
        if (draft) item { Draft(state.draft, state.speaker == state.me) }
        items(state.turns.asReversed(), key = Turn::id) { turn ->
            val last = turn.id == state.turns.last().id && !draft
            TurnBubble(turn, turn.from == state.me, last, last || opened == turn.id, { opened = if (opened == turn.id) null else turn.id }, conversation, onEdit)
        }
    }
}

/** Turns that scroll away dissolve under the header instead of being cut. */
private fun Modifier.fadingTop() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = 20.dp.toPx()), blendMode = BlendMode.DstIn)
}

@Composable
private fun Draft(text: String, mine: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            text,
            Modifier.padding(start = if (mine) 20.dp else 0.dp, end = if (mine) 0.dp else 20.dp)
                .background(colors.surfaceContainer, bubble(mine)).animateContentSize().padding(horizontal = 18.dp, vertical = 14.dp),
            colors.onSurfaceVariant, style = MaterialTheme.typography.titleLarge,
        )
    }
}

/** The translation is large, for reading at arm's length. The buttons are under the last turn; a tap shows them under any other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnBubble(turn: Turn, mine: Boolean, last: Boolean, open: Boolean, onClick: () -> Unit, conversation: Conversation, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val content = if (mine) colors.onPrimaryContainer else colors.onTertiaryContainer
    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.padding(start = if (mine) 20.dp else 0.dp, end = if (mine) 0.dp else 20.dp).clip(bubble(mine))
                .background(if (mine) colors.primaryContainer else colors.tertiaryContainer).clickable(enabled = !last, onClick = onClick).animateContentSize()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (open) 6.dp else 14.dp),
            Arrangement.spacedBy(6.dp),
        ) {
            Text("${turn.from.label} → ${turn.to.label}", color = content.copy(alpha = 0.75f), style = type.labelSmall)
            SelectionContainer { Text(turn.translated, color = content, style = if (last) type.headlineMedium else type.titleLarge) }
            Text(turn.original, color = content.copy(alpha = 0.8f), style = type.bodyMedium)
            // Said once: under every older turn the hint about the time only takes room.
            turn.doubt?.takeIf { open || it == Doubt.NUMBER }?.let {
                val text = when (it) {
                    Doubt.SPOKEN_TIME -> R.string.doubt_time
                    Doubt.NUMBER -> R.string.doubt_number
                }
                Text(stringResource(text), color = colors.error, style = type.bodyMedium)
            }
            turn.back?.let { Text(stringResource(R.string.back_translation, it), color = content, style = type.bodyMedium) }
            if (open) FlowRow(verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.Sound, R.string.speak, { conversation.repeat(turn) }, content = content)
                RoundButton(Icons.Copy, R.string.copy, { context.copy(turn.translated) }, content = content)
                RoundButton(Icons.Edit, R.string.edit, { onEdit(turn.original) }, content = content)
                if (turn.back == null) TextButton({ conversation.checkBack(turn) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text(stringResource(R.string.check_back), color = content, style = type.labelMedium) }
            }
        }
    }
}

/** What is going on, in the colour of the one who speaks. */
@Composable
internal fun Progress(state: ConversationState, conversation: Conversation, onCancel: () -> Unit, bars: Boolean = false) {
    val phase = when (state.phase) {
        Phase.IDLE -> return
        Phase.LISTENING -> R.string.phase_listening
        Phase.TRANSLATING -> R.string.phase_translating
        Phase.SPEAKING -> R.string.phase_speaking
    }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val color = if (state.speaker == state.peer) colors.tertiary else colors.primary
        // The owner sees their own voice on the button.
        if (state.phase == Phase.LISTENING && bars) VoiceBars(conversation.loudness, color, Modifier.size(40.dp, 24.dp), count = 5)
        else Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(stringResource(phase), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
internal fun ProblemText(state: ConversationState) {
    var over by remember(state.problem) { mutableStateOf(false) }
    // Nobody spoke: nothing is broken, and on a call listening simply goes on.
    LaunchedEffect(state.problem) {
        if (state.problem != Problem.NO_SPEECH) return@LaunchedEffect
        delay(6_000)
        over = true
    }
    if (over) return
    val problem = when (state.problem) {
        null -> return
        Problem.NO_SPEECH -> R.string.problem_no_speech
        Problem.MICROPHONE -> R.string.problem_microphone
        Problem.ENGINE -> R.string.problem_engine
    }
    Text(stringResource(problem), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun VoiceAndClear(state: ConversationState, conversation: Conversation) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f, fill = false).clip(CircleShape).toggleable(state.voice, role = Role.Switch, onValueChange = conversation::setVoice)
                .heightIn(min = 48.dp).padding(horizontal = 12.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            val color = if (state.voice) colors.primary else colors.onSurfaceVariant
            Icon(if (state.voice) Icons.Sound else Icons.Muted, null, tint = color)
            Text(stringResource(if (state.voice) R.string.voice_on else R.string.voice_off), color = color, style = MaterialTheme.typography.labelLarge)
        }
        if (state.turns.isNotEmpty()) TextButton(conversation::clear) { Text(stringResource(R.string.clear), color = colors.onSurfaceVariant) }
    }
}

/** The button of the one who speaks grows and shows their voice, the other one steps aside. */
@Composable
internal fun TalkButtons(languages: List<Language>, state: ConversationState, conversation: Conversation, onTalk: (Language) -> Unit) {
    val speaking = state.speaker.takeIf { state.phase == Phase.LISTENING && it in languages }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        languages.forEach { language ->
            val weight by animateFloatAsState(if (speaking == language) 2.6f else 1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), label = "talk")
            TalkButton(language, state, conversation, speaking == language, speaking != null && speaking != language, { onTalk(language) }, Modifier.weight(weight).fillMaxHeight())
        }
    }
}

@Composable
private fun TalkButton(language: Language, state: ConversationState, conversation: Conversation, active: Boolean, aside: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val mine = language == state.me
    // In the language of the one who presses it.
    val label = when (language) {
        Language.EN -> if (active) "Done" else "Speak"
        Language.DE -> if (active) "Fertig" else "Sprechen"
        Language.PL -> if (active) "Gotowe" else "Mów"
        Language.RU -> if (active) "Готово" else "Говорить"
        Language.UK -> if (active) "Готово" else "Говорити"
    }
    val container = if (mine) colors.primary else colors.tertiary
    val content = if (mine) colors.onPrimary else colors.onTertiary
    RaisedKey(onClick, RoundedCornerShape(30.dp), container, content, modifier.heightIn(min = 112.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 14.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            if (active) VoiceBars(conversation.loudness, content, Modifier.fillMaxWidth(0.7f).height(40.dp), count = 15)
            else Icon(Icons.Mic, null, Modifier.size(30.dp))
            if (!aside) Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(language.label, color = content.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

private fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    // Newer versions of Android confirm it themselves.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

/** The owner's language on the left, as on the buttons below. Choosing the language of the other side swaps them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePicker(languages: Pair<Language, Language>, enabled: Boolean, onChoose: (me: Language, peer: Language) -> Unit) {
    val (me, peer) = languages
    val colors = MaterialTheme.colorScheme
    var choosing by remember { mutableStateOf<Boolean?>(null) } // true: the owner's language
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        LanguageField(R.string.my_language, me, true, enabled, Modifier.weight(1f)) { choosing = true }
        RoundButton(Icons.Swap, R.string.swap_languages, { onChoose(peer, me) }, enabled = enabled)
        LanguageField(R.string.their_language, peer, false, enabled, Modifier.weight(1f)) { choosing = false }
    }
    val mine = choosing ?: return
    ModalBottomSheet({ choosing = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surfaceContainerLow) {
        LanguageList(mine, if (mine) me else peer) {
            choosing = null
            if (mine) onChoose(it, if (it == peer) me else peer) else onChoose(if (it == me) peer else me, it)
        }
    }
}

@Composable
private fun LanguageField(label: Int, chosen: Language, mine: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, modifier, enabled, MaterialTheme.shapes.medium, colors.surfaceContainer) {
        Column(Modifier.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(9.dp).background(if (mine) colors.primary else colors.tertiary, CircleShape))
                Text(stringResource(label), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(chosen.title()), color = if (enabled) colors.onSurface else colors.onSurfaceVariant, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun LanguageList(mine: Boolean, chosen: Language, onChoose: (Language) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(4.dp)) {
        Text(stringResource(if (mine) R.string.my_language else R.string.their_language), Modifier.padding(start = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineMedium)
        Language.entries.forEach {
            val on = it == chosen
            val container = if (!on) colors.surfaceContainerLow else if (mine) colors.primary else colors.tertiary
            val content = if (!on) colors.onSurface else if (mine) colors.onPrimary else colors.onTertiary
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(container).selectable(on, role = Role.RadioButton) { onChoose(it) }
                    .heightIn(min = 60.dp).padding(horizontal = 16.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) {
                Column {
                    Text(it.ownName(), color = content, style = MaterialTheme.typography.titleMedium)
                    val name = stringResource(it.title())
                    if (name != it.ownName()) Text(name, color = content.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                }
                if (on) Icon(Icons.Done, null, tint = content)
            }
        }
    }
}

/** For the other person, who may not read the language of the menu. */
internal fun Language.ownName() = when (this) {
    Language.EN -> "English"
    Language.DE -> "Deutsch"
    Language.PL -> "Polski"
    Language.RU -> "Русский"
    Language.UK -> "Українська"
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
