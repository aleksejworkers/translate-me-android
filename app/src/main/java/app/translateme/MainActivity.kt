package app.translateme

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.translateme.call.CallProbeScreen
import app.translateme.engine.Language
import app.translateme.pipeline.ChainResult

class MainActivity : ComponentActivity() {
    private val model by viewModels<MainViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                        when (val state = model.state) {
                            is UiState.NeedModels -> NeedModels(state, model::download)
                            is UiState.Downloading -> Downloading(state)
                            is UiState.Ready -> TestScreen(state, model::run)
                        }
                        CallProbeScreen(model.callProbe, model::checkCall)
                        TextButton(onClick = ::shareLog) { Text(stringResource(R.string.share_log)) }
                    }
                }
            }
        }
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
}

private fun megabytes(bytes: Long) = (bytes + 999_999) / 1_000_000

@Composable
private fun NeedModels(state: UiState.NeedModels, onDownload: () -> Unit) {
    Text(stringResource(R.string.models_needed, megabytes(state.totalBytes)))
    state.error?.let { ErrorText(it) }
    Button(onDownload, Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
        Text(stringResource(if (state.error == null) R.string.download else R.string.retry))
    }
}

@Composable
private fun Downloading(state: UiState.Downloading) {
    Text(stringResource(R.string.downloading, megabytes(state.doneBytes), megabytes(state.totalBytes)))
    LinearProgressIndicator({ state.doneBytes.toFloat() / state.totalBytes }, Modifier.fillMaxWidth())
}

@Composable
private fun TestScreen(state: UiState.Ready, onRun: (String, Language) -> Unit) {
    val samples = mapOf(Language.RU to stringResource(R.string.sample_ru), Language.EN to stringResource(R.string.sample_en))
    var from by rememberSaveable { mutableStateOf(Language.RU) }
    var phrase by rememberSaveable { mutableStateOf(samples.getValue(Language.RU)) }

    Text(stringResource(R.string.test_hint))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Language.entries.forEach { language ->
            FilterChip(
                selected = from == language,
                onClick = { from = language; phrase = samples.getValue(language) },
                label = { Text("${language.name} → ${language.other.name}") },
            )
        }
    }
    OutlinedTextField(phrase, { phrase = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phrase)) })
    Button(
        onClick = { onRun(phrase.trim(), from) },
        enabled = !state.running && phrase.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) { Text(stringResource(if (state.running) R.string.running else R.string.run)) }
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
        else stringResource(R.string.detected, detected.language.name, detected.probability),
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
