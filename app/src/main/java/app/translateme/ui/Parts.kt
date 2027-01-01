package app.translateme.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.translateme.engine.Language
import kotlinx.coroutines.flow.StateFlow

/** The owner's words sit on the right, those of the other person on the left: the corner next to the speaker is sharp. */
internal fun bubble(mine: Boolean, round: Int = 26) =
    if (mine) RoundedCornerShape(round.dp, round.dp, 6.dp, round.dp) else RoundedCornerShape(round.dp, round.dp, round.dp, 6.dp)

/** The last moments of a voice, newest on the right. Flat when it is quiet, so silence is seen too. */
@Composable
internal fun VoiceBars(loudness: StateFlow<Float>, color: Color, modifier: Modifier = Modifier, count: Int = 9) {
    var history by remember { mutableStateOf(List(count) { 0f }) }
    LaunchedEffect(loudness) { loudness.collect { history = history.drop(1) + it } }
    val heights = history.map { animateFloatAsState(it, label = "bar").value }
    Canvas(modifier) {
        val step = size.width / count
        val width = step * 0.56f
        heights.forEachIndexed { i, value ->
            val height = (size.height * value).coerceAtLeast(width)
            drawRoundRect(color, Offset(i * step + (step - width) / 2, (size.height - height) / 2), Size(width, height), CornerRadius(width / 2))
        }
    }
}

@Composable
internal fun RoundButton(icon: ImageVector, label: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, container: Color = Color.Transparent, content: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    if (container == Color.Transparent) IconButton(onClick, modifier.size(48.dp), enabled, IconButtonDefaults.iconButtonColors(container, content)) { Icon(icon, stringResource(label)) }
    else RaisedKey(onClick, CircleShape, container, content, modifier.size(48.dp), enabled) { Icon(icon, stringResource(label)) }

/** Switches between the two main screens. */
@Composable
internal fun Segments(titles: List<Int>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.clip(CircleShape).background(colors.surfaceContainerHigh).padding(4.dp).selectableGroup()) {
        titles.forEachIndexed { index, title ->
            val on = index == selected
            Box(
                Modifier.weight(1f).clip(CircleShape).background(if (on) colors.onSurface else Color.Transparent)
                    .selectable(on, role = Role.Tab) { onSelect(index) }.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                Alignment.Center,
            ) { Text(stringResource(title), color = if (on) colors.surface else colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
internal fun BigButton(text: Int, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    RaisedKey(onClick, MaterialTheme.shapes.large, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, modifier.fillMaxWidth().heightIn(min = 64.dp), enabled) {
        Text(stringResource(text), Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }

@Composable
internal fun TextInput(
    value: String, onChange: (String) -> Unit, hint: Int, modifier: Modifier = Modifier, lines: Int = 1, keyboard: KeyboardOptions = KeyboardOptions.Default,
    transformation: VisualTransformation = VisualTransformation.None, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value, onChange, modifier.fillMaxWidth(), placeholder = { Text(stringResource(hint)) }, leadingIcon = leading, trailingIcon = trailing,
        visualTransformation = transformation, keyboardOptions = keyboard, singleLine = lines == 1, maxLines = lines, shape = MaterialTheme.shapes.large,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh, unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** A line of the menu. */
@Composable
internal fun MenuRow(icon: ImageVector, title: Int, note: Int?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surfaceContainer) {
        Row(Modifier.heightIn(min = 76.dp).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Icon(icon, null, tint = colors.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                if (note != null) Text(stringResource(note), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.Next, null, tint = colors.onSurfaceVariant)
        }
    }
}

/** "Hello" of both sides, which also shows the chosen pair at a glance. */
@Composable
internal fun Greetings(me: Language, peer: Language, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Hello(peer, bubble(false, 32), colors.tertiary, colors.onTertiary, Modifier.align(Alignment.Start))
        Hello(me, bubble(true, 32), colors.primary, colors.onPrimary, Modifier.align(Alignment.End))
    }
}

@Composable
private fun Hello(language: Language, shape: RoundedCornerShape, container: Color, content: Color, modifier: Modifier) {
    val word = when (language) {
        Language.EN -> "Hello"
        Language.DE -> "Hallo"
        Language.PL -> "Cześć"
        Language.RU -> "Привет"
        Language.UK -> "Привіт"
    }
    Text(word, modifier.raised(container, shape).padding(horizontal = 26.dp, vertical = 14.dp), content, style = MaterialTheme.typography.displaySmall, maxLines = 1)
}
