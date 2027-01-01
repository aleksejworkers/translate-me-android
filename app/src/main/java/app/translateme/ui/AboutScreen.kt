package app.translateme.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.translateme.BuildConfig
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Document(val open: (Context) -> InputStream) {
    GPL({ it.assets.open("licenses/GPL-3.0.txt") }),
    PARTS({ it.assets.open("licenses/NOTICES.txt") }),

    // The call library packs its own list next to its classes.
    CALLS({ context ->
        val loader = checkNotNull(context.classLoader)
        val texts = listOf("LICENSE", "THIRD_PARTY_NOTICES.md").map { checkNotNull(loader.getResourceAsStream("META-INF/ntgcalls/$it")) }
        java.io.SequenceInputStream(texts[0], texts[1])
    }),
}

/** The description has its own language buttons, so that it can be shown to the other person. */
private enum class AboutLanguage(val code: String, val label: String) {
    EN("en", "English"), DE("de", "Deutsch"), PL("pl", "Polski"), RU("ru", "Русский"), UK("uk", "Українська")
}

@Composable
fun AboutScreen(modifier: Modifier = Modifier) {
    var document by rememberSaveable { mutableStateOf<Document?>(null) }
    val system = LocalConfiguration.current.locales[0].language
    var language by rememberSaveable { mutableStateOf(AboutLanguage.entries.find { it.code == system } ?: AboutLanguage.EN) }
    val shown = document
    if (shown != null) {
        BackHandler { document = null }
        LicenceText(shown, modifier)
        return
    }
    val context = LocalContext.current
    val text = remember(language) {
        context.assets.open("about/${language.code}.txt").bufferedReader().use { it.readText() }
            .replace("{version}", BuildConfig.VERSION_NAME).replace("{build}", BuildConfig.VERSION_CODE.toString())
    }
    // "# " is a heading; the "> " lines are the titles of the documents, in order.
    val (titles, lines) = text.lines().filter(String::isNotBlank).partition { it.startsWith("> ") }
    Column(modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AboutLanguage.entries.forEach { FilterChip(it == language, { language = it }, { Text(it.label) }, shape = CircleShape) }
        }
        lines.forEach {
            if (it.startsWith("# ")) Text(it.drop(2), style = MaterialTheme.typography.titleMedium) else Text(it)
        }
        Document.entries.zip(titles).forEach { (item, title) -> TextButton({ document = item }) { Text(title.drop(2)) } }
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
