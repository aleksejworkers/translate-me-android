package app.translateme.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.translateme.BuildConfig
import app.translateme.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

private const val SOURCE = "https://github.com/aleksejworkers/translate-me-android"

private enum class Document(val title: Int, val open: (Context) -> InputStream) {
    GPL(R.string.about_gpl, { it.assets.open("licenses/GPL-3.0.txt") }),
    PARTS(R.string.about_parts, { it.assets.open("licenses/NOTICES.txt") }),

    // The call library packs its own list next to its classes.
    CALLS(R.string.about_calls, { context ->
        val loader = checkNotNull(context.classLoader)
        val texts = listOf("LICENSE", "THIRD_PARTY_NOTICES.md").map { checkNotNull(loader.getResourceAsStream("META-INF/ntgcalls/$it")) }
        java.io.SequenceInputStream(texts[0], texts[1])
    }),
}

@Composable
fun AboutScreen(modifier: Modifier = Modifier) {
    var document by rememberSaveable { mutableStateOf<Document?>(null) }
    val shown = document
    if (shown != null) {
        BackHandler { document = null }
        LicenceText(shown, modifier)
        return
    }
    val context = LocalContext.current
    fun browse(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Column(modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        Text(stringResource(R.string.about_privacy_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_privacy))
        Text(stringResource(R.string.about_limits_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_limits))
        Text(stringResource(R.string.about_licences_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.about_licence))
        // The licence asks for the source of exactly this version.
        TextButton({ browse("$SOURCE/tree/${BuildConfig.COMMIT}") }) { Text(stringResource(R.string.about_source)) }
        Document.entries.forEach { TextButton({ document = it }) { Text(stringResource(it.title)) } }
        TextButton({ browse("$SOURCE/blob/${BuildConfig.COMMIT}/docs/MODELS.md") }) { Text(stringResource(R.string.about_models)) }
    }
}

/** The texts are long, so only the visible paragraphs are laid out. */
@Composable
private fun LicenceText(document: Document, modifier: Modifier) {
    val context = LocalContext.current
    val paragraphs by produceState(emptyList<String>(), document) {
        value = withContext(Dispatchers.IO) {
            document.open(context).bufferedReader().use { it.readText() }.split(Regex("\n\\s*\n")).filter(String::isNotBlank)
        }
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(paragraphs) { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
