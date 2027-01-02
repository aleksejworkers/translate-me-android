package app.translateme.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.translateme.R
import app.translateme.engine.Language
import app.translateme.pipeline.Conversation
import app.translateme.pipeline.ConversationState
import app.translateme.telegram.AccountState
import app.translateme.telegram.ActiveCall
import app.translateme.telegram.CallEnd
import app.translateme.telegram.CallPhase
import app.translateme.telegram.CallState
import app.translateme.telegram.Contact
import app.translateme.telegram.LoginStep
import app.translateme.telegram.TelegramAccount
import app.translateme.telegram.TelegramCalls

@Composable
fun TelegramScreen(telegram: TelegramCalls, languages: Pair<Language, Language>, onLanguages: (Language, Language) -> Unit, modifier: Modifier = Modifier) {
    val active by telegram.active.collectAsStateWithLifecycle()
    val account by telegram.account.state.collectAsStateWithLifecycle()
    val call = active
    when {
        call != null -> CallScreen(call, telegram::hangUp, telegram::dismiss, modifier)
        account.step == LoginStep.READY -> Contacts(account, telegram, languages, onLanguages, modifier)
        else -> Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { Login(account, telegram.account) }
    }
}

@Composable
internal fun Login(state: AccountState, account: TelegramAccount) {
    val context = LocalContext.current
    when (state.step) {
        LoginStep.KEY -> {
            Text(stringResource(R.string.tg_key_intro))
            TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) } }) {
                Text(stringResource(R.string.tg_key_open))
            }
            KeyFields(state, account::setKey)
            if (account.hasBuiltInKey) TextButton(account::useBuiltInKey) { Text(stringResource(R.string.tg_built_in_key)) }
        }
        LoginStep.PHONE -> {
            Text(stringResource(R.string.tg_intro))
            Ask(R.string.tg_phone_intro, R.string.tg_phone, KeyboardType.Phone, state, onNext = account::setPhone)
        }
        LoginStep.CODE -> {
            Ask(if (state.codeInApp) R.string.tg_code_app else R.string.tg_code_sms, R.string.tg_code, KeyboardType.Number, state, onNext = account::setCode)
            // The code comes from the service account of Telegram, its id is public and the same for everybody.
            if (state.codeInApp) TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("tg://openmessage?user_id=777000"))) } }) {
                Text(stringResource(R.string.tg_open_telegram))
            }
            if (state.canResend) TextButton(account::resendCode, enabled = !state.busy) { Text(stringResource(R.string.tg_resend)) }
        }
        LoginStep.PASSWORD -> {
            if (state.hint.isNotEmpty()) Text(stringResource(R.string.tg_password_hint, state.hint))
            Ask(R.string.tg_password_intro, R.string.tg_password, KeyboardType.Password, state, onNext = account::setPassword)
        }
        LoginStep.UNSUPPORTED -> Text(stringResource(R.string.tg_unsupported, state.hint))
        LoginStep.WAIT, LoginStep.READY -> CircularProgressIndicator()
    }
    if (state.step in listOf(LoginStep.CODE, LoginStep.PASSWORD, LoginStep.UNSUPPORTED)) {
        TextButton(account::changePhone, enabled = !state.busy) { Text(stringResource(R.string.tg_change_phone)) }
    }
    LoginError(state.error)
    if (state.step == LoginStep.PHONE || state.error.isNotEmpty() && state.step == LoginStep.WAIT) {
        TextButton(account::changeKey) { Text(stringResource(R.string.tg_change_key)) }
    }
}

@Composable
private fun KeyFields(state: AccountState, onSave: (String, String) -> Unit) {
    var id by remember { mutableStateOf("") }
    var hash by remember { mutableStateOf("") }
    Field(id, { id = it }, R.string.tg_api_id, KeyboardType.Number)
    Field(hash, { hash = it }, R.string.tg_api_hash, KeyboardType.Password)
    Next(id.isNotBlank() && hash.isNotBlank(), state) { onSave(id, hash) }
}

/** In the menu: a spare way for the day when Telegram limits the key of the app. */
@Composable
fun KeyScreen(account: TelegramAccount, busy: () -> Boolean, onDone: () -> Unit) {
    val state by account.state.collectAsStateWithLifecycle()
    val own by account.ownKey.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Text(stringResource(if (own) R.string.tg_key_now_own else if (account.hasBuiltInKey) R.string.tg_key_now_app else R.string.tg_key_now_none), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.tg_key_menu_intro))
    TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) } }) { Text(stringResource(R.string.tg_key_open)) }
    KeyFields(state) { id, hash -> if (!busy() && account.setKey(id, hash)) onDone() }
    LoginError(state.error)
    if (own && account.hasBuiltInKey) TextButton({ if (!busy()) { account.useBuiltInKey(); onDone() } }) { Text(stringResource(R.string.tg_built_in_key)) }
}

@Composable
private fun Ask(intro: Int, label: Int, keyboard: KeyboardType, state: AccountState, onNext: (String) -> Unit) {
    var value by remember(state.step) { mutableStateOf("") }
    Text(stringResource(intro))
    Field(value, { value = it }, label, keyboard)
    Next(value.isNotBlank(), state) { onNext(value) }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: Int, keyboard: KeyboardType) = TextInput(
    value, onChange, label, keyboard = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
    transformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
)

@Composable
private fun Next(ready: Boolean, state: AccountState, onClick: () -> Unit) = BigButton(R.string.tg_next, onClick, enabled = ready && !state.busy)

@Composable
private fun LoginError(error: String) {
    if (error.isEmpty()) return
    val text = when {
        error == TelegramAccount.BAD_KEY || error == "API_ID_INVALID" -> stringResource(R.string.tg_error_key)
        error == "API_ID_PUBLISHED_FLOOD" -> stringResource(R.string.tg_error_key_blocked)
        error == "PHONE_NUMBER_INVALID" -> stringResource(R.string.tg_error_phone)
        error == "PHONE_CODE_INVALID" || error == "PHONE_CODE_EXPIRED" -> stringResource(R.string.tg_error_code)
        error == "PASSWORD_HASH_INVALID" -> stringResource(R.string.tg_error_password)
        error.startsWith("Too Many Requests") || error.contains("FLOOD") -> stringResource(R.string.tg_error_flood, error)
        else -> stringResource(R.string.error_other, error)
    }
    Text(text, color = MaterialTheme.colorScheme.error)
}

private val callPermissions = listOfNotNull(
    Manifest.permission.RECORD_AUDIO,
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
)

@Composable
private fun Contacts(state: AccountState, telegram: TelegramCalls, languages: Pair<Language, Language>, onLanguages: (Language, Language) -> Unit, modifier: Modifier) {
    val (me, peer) = languages
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Contact?>(null) }
    // The microphone is needed for the owner's own words, the notification for the buttons in the background.
    // The call works without both as well.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { chosen?.let { telegram.call(it, me, peer) } }
    val call = { contact: Contact ->
        chosen = contact
        val missing = callPermissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) telegram.call(contact, me, peer) else permission.launch(missing.toTypedArray())
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LanguagePicker(languages, true, onLanguages)
        TextInput(query, { query = it }, R.string.tg_search, leading = { Icon(Icons.Search, null) })
        LoginError(state.error)
        LazyColumn(Modifier.weight(1f)) {
            item { Text(stringResource(R.string.tg_contacts_intro), Modifier.padding(bottom = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            items(state.contacts.filter { it.name.contains(query.trim(), ignoreCase = true) }, key = Contact::id) { ContactRow(it, call) }
            item { TextButton(telegram.account::logOut) { Text(stringResource(R.string.tg_log_out), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}

@Composable
internal fun ContactRow(contact: Contact, onCall: (Contact) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Letter(contact.name, 46)
        Text(contact.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        RoundButton(Icons.Phone, R.string.tg_call, { onCall(contact) }, container = colors.primary, content = colors.onPrimary)
    }
}

@Composable
private fun Letter(name: String, size: Int) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(size.dp).background(colors.tertiaryContainer, CircleShape), Alignment.Center) {
        // Only for the eye: the name itself is next to it.
        Text(name.trim().take(1).uppercase(), Modifier.clearAndSetSemantics {}, colors.onTertiaryContainer, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun CallScreen(active: ActiveCall, onHangUp: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val call by active.call.state.collectAsStateWithLifecycle()
    val conversation = active.conversation
    val state by conversation.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    // The subtitles are needed all the time; the power button still turns the screen off, see CallService.
    DisposableEffect(call.phase) {
        view.keepScreenOn = call.phase != CallPhase.ENDED
        onDispose { view.keepScreenOn = false }
    }
    CallContent(call, state, conversation, onHangUp, onClose, modifier)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CallContent(call: CallState, state: ConversationState, conversation: Conversation, onHangUp: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val keyboard = LocalSoftwareKeyboardController.current
    var input by remember { mutableStateOf("") }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Letter(call.name, 52)
            Column(Modifier.weight(1f)) {
                Text(call.name, style = type.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(phaseText(call), call.emojis).filter(String::isNotEmpty).joinToString("  "), color = if (call.end == CallEnd.FAILED) colors.error else colors.onSurfaceVariant, style = type.bodyMedium)
            }
            // Up here, far from the button that is pressed all the time.
            if (call.phase != CallPhase.ENDED) RaisedKey(onHangUp, CircleShape, colors.error, colors.onError, Modifier.size(56.dp)) {
                Icon(Icons.Phone, stringResource(R.string.tg_hang_up), Modifier.size(28.dp).rotate(135f))
            }
        }
        Turns(state, conversation, { input = it }, Modifier.weight(1f)) {
            Greetings(state.me, state.peer)
            if (call.phase != CallPhase.ENDED) Text(stringResource(R.string.tg_keeps_going), color = colors.onSurfaceVariant, style = type.bodyMedium)
            if (call.emojis.isNotEmpty()) Text(stringResource(R.string.tg_emojis, call.emojis), color = colors.onSurfaceVariant, style = type.bodyMedium)
        }
        ProblemText(state)
        if (call.phase == CallPhase.TALKING) {
            Progress(state, conversation, conversation::cancelTurn, bars = state.speaker == state.peer)
            MessageInput(input, { input = it }, R.string.tg_say) { keyboard?.hide(); conversation.translate(input); input = "" }
            if (!WindowInsets.isImeVisible) TalkButtons(listOf(state.me), state, conversation) { conversation.ownerButton() }
        }
        if (call.phase == CallPhase.ENDED) BigButton(R.string.tg_close, onClose)
    }
}

@Composable
private fun phaseText(call: CallState): String = when (call.phase) {
    CallPhase.DIALING -> stringResource(R.string.tg_dialing)
    CallPhase.RINGING -> stringResource(R.string.tg_ringing)
    CallPhase.CONNECTING -> stringResource(R.string.tg_connecting)
    CallPhase.TALKING -> stringResource(R.string.tg_talking)
    CallPhase.ENDED -> when (call.end) {
        CallEnd.DECLINED -> stringResource(R.string.tg_declined)
        CallEnd.MISSED -> stringResource(R.string.tg_missed)
        CallEnd.LOST -> stringResource(R.string.tg_lost)
        CallEnd.FAILED -> if (call.reason.contains("PRIVACY")) stringResource(R.string.tg_privacy) else stringResource(R.string.tg_failed, call.reason)
        else -> stringResource(R.string.tg_finished)
    }
}
