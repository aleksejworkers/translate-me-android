package app.translateme.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.translateme.R
import app.translateme.engine.Language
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
fun TelegramScreen(telegram: TelegramCalls, peer: Language, onPeer: (Language) -> Unit, modifier: Modifier = Modifier) {
    val active by telegram.active.collectAsStateWithLifecycle()
    val account by telegram.account.state.collectAsStateWithLifecycle()
    val call = active
    when {
        call != null -> CallScreen(call, telegram::hangUp, telegram::dismiss, modifier)
        account.step == LoginStep.READY -> Contacts(account, telegram, peer, onPeer, modifier)
        else -> Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { Login(account, telegram.account) }
    }
}

@Composable
private fun Login(state: AccountState, account: TelegramAccount) {
    val context = LocalContext.current
    when (state.step) {
        LoginStep.KEY -> {
            Text(stringResource(R.string.tg_key_intro))
            TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps"))) } }) {
                Text(stringResource(R.string.tg_key_open))
            }
            var id by remember { mutableStateOf("") }
            var hash by remember { mutableStateOf("") }
            Field(id, { id = it }, R.string.tg_api_id, KeyboardType.Number)
            Field(hash, { hash = it }, R.string.tg_api_hash, KeyboardType.Ascii)
            Next(id.isNotBlank() && hash.isNotBlank(), state) { account.setKey(id, hash) }
        }
        LoginStep.PHONE -> Ask(R.string.tg_phone_intro, R.string.tg_phone, KeyboardType.Phone, state, onNext = account::setPhone)
        LoginStep.CODE -> Ask(if (state.codeInApp) R.string.tg_code_app else R.string.tg_code_sms, R.string.tg_code, KeyboardType.Number, state, onNext = account::setCode)
        LoginStep.PASSWORD -> {
            if (state.hint.isNotEmpty()) Text(stringResource(R.string.tg_password_hint, state.hint))
            Ask(R.string.tg_password_intro, R.string.tg_password, KeyboardType.Password, state, onNext = account::setPassword)
        }
        LoginStep.UNSUPPORTED -> Text(stringResource(R.string.tg_unsupported, state.hint))
        LoginStep.WAIT, LoginStep.READY -> CircularProgressIndicator()
    }
    LoginError(state.error)
    if (state.step == LoginStep.PHONE || state.step == LoginStep.CODE || state.error.isNotEmpty() && state.step != LoginStep.KEY) {
        TextButton(account::changeKey) { Text(stringResource(R.string.tg_change_key)) }
    }
}

@Composable
private fun Ask(intro: Int, label: Int, keyboard: KeyboardType, state: AccountState, onNext: (String) -> Unit) {
    var value by remember(state.step) { mutableStateOf("") }
    Text(stringResource(intro))
    Field(value, { value = it }, label, keyboard)
    Next(value.isNotBlank(), state) { onNext(value) }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: Int, keyboard: KeyboardType) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
    visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
)

@Composable
private fun Next(ready: Boolean, state: AccountState, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = ready && !state.busy) { Text(stringResource(R.string.tg_next)) }

@Composable
private fun LoginError(error: String) {
    if (error.isEmpty()) return
    val text = when {
        error == TelegramAccount.BAD_KEY || error == "API_ID_INVALID" -> stringResource(R.string.tg_error_key)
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
private fun Contacts(state: AccountState, telegram: TelegramCalls, peer: Language, onPeer: (Language) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Contact?>(null) }
    val greeting = stringResource(R.string.tg_greeting) to greetingIn(peer)
    // The microphone is needed for the owner's own words, the notification for the buttons in the background.
    // The call works without both as well.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { chosen?.let { telegram.call(it, greeting, peer) } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PeerPicker(peer, true, onPeer)
        Text(stringResource(R.string.tg_contacts_intro, stringResource(peer.title())))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.tg_search)) }, singleLine = true)
        LoginError(state.error)
        LazyColumn(Modifier.weight(1f)) {
            items(state.contacts.filter { it.name.contains(query.trim(), ignoreCase = true) }, key = Contact::id) { contact ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(contact.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Button({
                        chosen = contact
                        val missing = callPermissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                        if (missing.isEmpty()) telegram.call(contact, greeting, peer) else permission.launch(missing.toTypedArray())
                    }) { Text(stringResource(R.string.tg_call)) }
                }
            }
        }
        TextButton(telegram.account::logOut) { Text(stringResource(R.string.tg_log_out)) }
    }
}

@Composable
private fun CallScreen(active: ActiveCall, onHangUp: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val call by active.call.state.collectAsStateWithLifecycle()
    val conversation = active.conversation
    val state by conversation.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    var input by remember { mutableStateOf("") }
    val talking = call.phase == CallPhase.TALKING
    // The subtitles are needed all the time; the power button still turns the screen off, see CallService.
    DisposableEffect(call.phase) {
        view.keepScreenOn = call.phase != CallPhase.ENDED
        onDispose { view.keepScreenOn = false }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(call.name, style = MaterialTheme.typography.titleLarge)
        Text(phaseText(call), style = MaterialTheme.typography.titleMedium)
        if (call.emojis.isNotEmpty()) Text(stringResource(R.string.tg_emojis, call.emojis), style = MaterialTheme.typography.bodySmall)
        Turns(state, conversation, { input = it }, Modifier.weight(1f))
        Status(state, conversation::cancelTurn)
        if (talking) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.type_text)) }, maxLines = 3)
                Button({ conversation.translate(input); input = "" }, enabled = input.isNotBlank()) { Text(stringResource(R.string.tg_say)) }
            }
            TalkButton(
                Language.RU, state,
                conversation::ownerButton,
                Modifier.fillMaxWidth(),
            )
        }
        if (call.phase == CallPhase.ENDED) {
            OutlinedButton(onClose, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.tg_close)) }
        } else {
            val colors = MaterialTheme.colorScheme
            Button(onHangUp, Modifier.fillMaxWidth().heightIn(min = 56.dp), colors = ButtonDefaults.buttonColors(colors.error, colors.onError)) {
                Text(stringResource(R.string.tg_hang_up))
            }
        }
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

/** In the language of the other person, whatever the language of the phone. */
private fun greetingIn(language: Language) = when (language) {
    Language.RU -> "Здравствуйте! Я говорю через автоматический переводчик. Пожалуйста, говорите короткими фразами и ждите перевода после каждой."
    Language.EN -> "Hello! I am speaking through an automatic translator. Please use short sentences and wait for the translation after each one."
    Language.DE -> "Guten Tag! Ich spreche über einen automatischen Übersetzer. Bitte sprechen Sie in kurzen Sätzen und warten Sie nach jedem Satz auf die Übersetzung."
    Language.PL -> "Dzień dobry! Rozmawiam przez automatycznego tłumacza. Proszę mówić krótkimi zdaniami i po każdym zdaniu poczekać na tłumaczenie."
    Language.UK -> "Добрий день! Я розмовляю через автоматичний перекладач. Будь ласка, говоріть короткими реченнями й після кожного чекайте на переклад."
}
