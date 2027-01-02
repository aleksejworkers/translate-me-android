package app.translateme

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.translateme.call.CallProbeScreen
import app.translateme.engine.Language
import app.translateme.pipeline.ChainResult
import app.translateme.ui.AboutScreen
import app.translateme.ui.AppTheme
import app.translateme.ui.BigButton
import app.translateme.ui.Greetings
import app.translateme.ui.Icons
import app.translateme.ui.KeyScreen
import app.translateme.ui.LanguagePicker
import app.translateme.ui.MenuRow
import app.translateme.ui.RoundButton
import app.translateme.ui.Segments
import app.translateme.ui.TelegramScreen
import app.translateme.ui.TextInput
import app.translateme.ui.TranslatorScreen

private enum class Screen(val title: Int) {
    TRANSLATOR(R.string.translator),
    CALL(R.string.telegram_call),
    MENU(R.string.menu),
    KEY(R.string.tg_key_menu),
    CHECKS(R.string.checks),
    ABOUT(R.string.about);

    val main get() = this == TRANSLATOR || this == CALL
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<MainViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeText(intent)
        setContent {
            AppTheme { Surface(Modifier.fillMaxSize()) { App() } }
        }
    }

    @Composable
    private fun App() {
        var screen by rememberSaveable { mutableStateOf(Screen.TRANSLATOR) }
        var lastMain by rememberSaveable { mutableStateOf(Screen.TRANSLATOR) }
        val back = {
            when (screen) {
                Screen.TRANSLATOR -> moveTaskToBack(true) // older Android versions would close the app and with it a running call
                Screen.CALL -> screen = Screen.TRANSLATOR
                Screen.MENU -> screen = lastMain
                else -> screen = Screen.MENU
            }
        }
        BackHandler { back() }
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (screen.main) {
                    val tabs = listOf(Screen.TRANSLATOR, Screen.CALL)
                    Segments(tabs.map(Screen::title), tabs.indexOf(screen), { screen = tabs[it] }, Modifier.weight(1f))
                    RoundButton(Icons.Menu, R.string.menu, { lastMain = screen; screen = Screen.MENU })
                } else {
                    RoundButton(Icons.Back, R.string.back, { back() })
                    Text(stringResource(screen.title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                }
            }
            val state = model.state
            when (screen) {
                Screen.ABOUT -> AboutScreen(Modifier.weight(1f))
                Screen.MENU -> Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    MenuRow(Icons.Info, R.string.about, null) { screen = Screen.ABOUT }
                    if (state is UiState.Ready) MenuRow(Icons.Key, R.string.tg_key_menu, R.string.tg_key_menu_note) { screen = Screen.KEY }
                    MenuRow(Icons.Pulse, R.string.checks, R.string.checks_note) { screen = Screen.CHECKS }
                    MenuRow(Icons.Share, R.string.share_log, R.string.log_note, ::shareLog)
                }
                Screen.KEY if state is UiState.Ready -> Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) { KeyScreen(model.telegram.account, model.telegram::busy) { screen = Screen.CALL } }
                Screen.CHECKS -> Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
                    if (state is UiState.Ready) TestScreen(state, model.languages, model::run)
                    CallProbeScreen(model.callProbe, model::checkCall)
                    TextButton(::shareLog) { Text(stringResource(R.string.share_log)) }
                }
                Screen.CALL if state is UiState.Ready -> TelegramScreen(model.telegram, model.languages, model::chooseLanguages, Modifier.weight(1f))
                else -> {
                    LanguagePicker(model.languages, model.canChooseLanguages, model::chooseLanguages)
                    if (state is UiState.Ready) TranslatorScreen(model.conversation, model.input, { model.input = it }, Modifier.weight(1f))
                    else Setup(state, model.languages, model::download, ::shareLog, Modifier.weight(1f))
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeText(intent)
    }

    override fun onStart() {
        super.onStart()
        model.log.write("app", "on the screen")
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return // a rotation must not break a phrase
        model.log.write("app", "in the background")
        // Only calls go on: here Android would silence the microphone.
        model.conversation.cancel()
    }

    /** Text sent from another app is only put into the field: the user decides whether to translate it. */
    private fun takeText(intent: Intent) {
        val text = when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        model.input = text.toString().take(MAX_SHARED_TEXT)
    }

    override fun onResume() {
        super.onResume()
        // The user comes back from installing or starting Shizuku.
        model.callProbe.refresh()
    }

    private fun shareLog() {
        // Plain text keeps us from needing a FileProvider; an intent can carry only a limited amount.
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, model.log.readAll().takeLast(100_000))
        startActivity(Intent.createChooser(send, getString(R.string.share_log)))
    }

    private companion object {
        const val MAX_SHARED_TEXT = 5_000
    }
}

private fun megabytes(bytes: Long) = (bytes + 999_999) / 1_000_000

/** Before the first talk: the models of the chosen pair have to be downloaded. */
@Composable
private fun Setup(state: UiState, languages: Pair<Language, Language>, onDownload: () -> Unit, onShareLog: () -> Unit, modifier: Modifier) {
    val type = MaterialTheme.typography
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(20.dp)) {
            Greetings(languages.first, languages.second, Modifier.padding(top = 24.dp))
            when (state) {
                is UiState.NeedModels -> {
                    Text(stringResource(R.string.models_needed, megabytes(state.totalBytes)), style = type.bodyLarge)
                    state.error?.let {
                        ErrorText(it)
                        if (it is UiError.Other) TextButton(onShareLog) { Text(stringResource(R.string.share_log)) }
                    }
                }
                is UiState.Downloading -> {
                    val done = state.doneBytes.toFloat() / state.totalBytes
                    Text("${(done * 100).toInt()} %", style = type.displayLarge)
                    LinearProgressIndicator({ done }, Modifier.fillMaxWidth().height(12.dp), drawStopIndicator = {})
                    Text(stringResource(R.string.downloading, megabytes(state.doneBytes), megabytes(state.totalBytes)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = type.bodyLarge)
                }
                is UiState.Ready -> Unit
            }
        }
        if (state is UiState.NeedModels) BigButton(if (state.error == null) R.string.download else R.string.retry, onDownload)
    }
}

@Composable
private fun TestScreen(state: UiState.Ready, languages: Pair<Language, Language>, onRun: (String, Language) -> Unit) {
    val samples = mapOf(
        Language.RU to stringResource(R.string.sample_ru),
        Language.EN to stringResource(R.string.sample_en),
        Language.DE to stringResource(R.string.sample_de),
        Language.PL to stringResource(R.string.sample_pl),
        Language.UK to stringResource(R.string.sample_uk),
    )
    val (me, peer) = languages
    var from by rememberSaveable(languages) { mutableStateOf(me) }
    var phrase by rememberSaveable(languages) { mutableStateOf(samples.getValue(me)) }

    Text(stringResource(R.string.test_hint))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(me to peer, peer to me).forEach { (language, to) ->
            FilterChip(
                selected = from == language,
                onClick = { from = language; phrase = samples.getValue(language) },
                label = { Text("${language.label} → ${to.label}") },
            )
        }
    }
    TextInput(phrase, { phrase = it }, R.string.phrase, lines = 5)
    BigButton(if (state.running) R.string.running else R.string.run, { onRun(phrase.trim(), from) }, enabled = !state.running && phrase.isNotBlank())
    state.error?.let { ErrorText(it) }
    state.result?.let { Result(it) }
}

@Composable
private fun Result(result: ChainResult) {
    Text(result.translated, style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.recognized, result.recognized), style = MaterialTheme.typography.bodyMedium)
    val detected = result.detection
    Text(
        if (detected == null) stringResource(R.string.no_speech)
        else stringResource(R.string.detected, detected.language.label, detected.probability),
        style = MaterialTheme.typography.bodyMedium,
    )
    Column {
        result.timings.forEach { (step, ms) -> Text(stringResource(R.string.timing, step, ms), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ErrorText(error: UiError) {
    val text = when (error) {
        is UiError.NoSpace -> stringResource(R.string.error_space, megabytes(error.missingBytes))
        UiError.Network -> stringResource(R.string.error_network)
        is UiError.Other -> stringResource(R.string.error_other, error.message)
    }
    Text(text, color = MaterialTheme.colorScheme.error)
}
