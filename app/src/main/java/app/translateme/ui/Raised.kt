package app.translateme.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Light falls from above: the top is lighter, the rim catches it, and the shadow has the colour of the thing itself.
 * [height] goes down to zero when the thing is pressed.
 */
internal fun Modifier.raised(color: Color, shape: Shape, height: Dp = 10.dp): Modifier {
    val light = Color.White.copy(alpha = 0.16f).compositeOver(color)
    val shade = Color.Black.copy(alpha = 0.04f).compositeOver(color)
    return shadow(height, shape, ambientColor = color, spotColor = color)
        .background(Brush.verticalGradient(0f to light, 0.55f to color, 1f to shade), shape)
        .border(1.5.dp, Brush.verticalGradient(0f to Color.White.copy(alpha = 0.55f), 0.35f to Color.White.copy(alpha = 0.08f), 1f to Color.Black.copy(alpha = 0.08f)), shape)
}

/** A key that goes down under the finger. Only for the main actions: if everything is raised, nothing is. */
@Composable
internal fun RaisedKey(onClick: () -> Unit, shape: Shape, color: Color, content: Color, modifier: Modifier = Modifier, enabled: Boolean = true, body: @Composable BoxScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val down by animateFloatAsState(if (pressed) 1f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    val look = if (enabled) Modifier.raised(color, shape, (10 * (1 - down)).coerceAtLeast(0f).dp) else Modifier.background(colors.surfaceContainerHigh, shape)
    Box(
        modifier.graphicsLayer { val scale = 1 - 0.03f * down; scaleX = scale; scaleY = scale }.then(look).clip(shape)
            .clickable(touch, ripple(), enabled, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (enabled) content else colors.onSurfaceVariant) { body() }
    }
}
