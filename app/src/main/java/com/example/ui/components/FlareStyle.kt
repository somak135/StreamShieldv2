package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.ui.theme.Flare

/**
 * The logo's gradient, gold to orchid, for the theme in use: the logo's own colours on dark,
 * deepened on the light cream so text and small icons stay visible (the owner's choice for
 * Settings, December 2026: every coloured piece in the logo's gradient).
 */
val flareColors: List<Color>
    @Composable @ReadOnlyComposable get() = listOf(Flare.gold, Flare.peach, Flare.coral, Flare.pink, Flare.orchid)

/**
 * Paints what this element draws (an icon, a text) with the logo's gradient, left to right as
 * the logo runs: the content is drawn in a layer of its own, then the gradient over it only
 * where it drew (SrcAtop). The content's own colour does not matter, as long as it is opaque.
 */
@Composable
fun Modifier.flareTint(): Modifier {
    val colors = flareColors
    return this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            drawRect(Brush.horizontalGradient(colors), blendMode = BlendMode.SrcAtop)
        }
}

/** A faint wash of the logo's gradient behind a selected option. */
@Composable
fun Modifier.flareBackground(shape: Shape, alpha: Float = 0.2f): Modifier {
    val colors = flareColors.map { it.copy(alpha = alpha) }
    return this.background(Brush.horizontalGradient(colors), shape)
}

/**
 * A switch in the logo's colours: on, the track is the logo's gradient and the knob white; off,
 * as Material's (a grey track with an outline and a small knob). Material's size (52 x 32 dp,
 * a 48 dp touch target) and semantics (a toggleable with the Switch role, so tests and
 * TalkBack see a switch).
 */
@Composable
fun FlareSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = flareColors
    val offTrack = MaterialTheme.colorScheme.surfaceContainerHighest
    val outline = MaterialTheme.colorScheme.outline
    val progress by animateFloatAsState(if (checked) 1f else 0f, tween(SWITCH_MS), label = "flareSwitch")
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                } else Modifier
            )
            .alpha(if (enabled) 1f else 0.38f)
    ) {
        Box(
            modifier = Modifier
                .size(52.dp, 32.dp)
                .drawBehind {
                    val radius = CornerRadius(size.height / 2f)
                    if (progress < 1f) {
                        drawRoundRect(offTrack, cornerRadius = radius, alpha = 1f - progress)
                        val stroke = 2.dp.toPx()
                        drawRoundRect(
                            outline,
                            topLeft = Offset(stroke / 2f, stroke / 2f),
                            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                            cornerRadius = CornerRadius(size.height / 2f - stroke / 2f),
                            style = Stroke(stroke),
                            alpha = 1f - progress
                        )
                    }
                    if (progress > 0f) drawRoundRect(Brush.horizontalGradient(colors), cornerRadius = radius, alpha = progress)
                    val knob = (8.dp + (12.dp - 8.dp) * progress).toPx()
                    val x = 16.dp.toPx() + (size.width - 32.dp.toPx()) * progress
                    drawCircle(lerp(outline, Color.White, progress), knob, Offset(x, size.height / 2f))
                }
        )
    }
}

private const val SWITCH_MS = 150
