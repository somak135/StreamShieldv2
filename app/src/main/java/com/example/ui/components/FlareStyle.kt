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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.luminance
import com.example.ui.theme.SwitchOffOutlineDark
import com.example.ui.theme.SwitchOffOutlineLight
import com.example.ui.theme.SwitchOffTrackDark
import com.example.ui.theme.SwitchOffTrackLight

/*
 * The app's accent in one place ("One coral", the owner's choice of 26 Dec 2026). Until then
 * every coloured piece (links, values, buttons, switches) was painted with the logo's gradient;
 * now they are one solid coral, the theme's primary, and the logo is the only gradient left. The
 * names stay (flareTint has about 50 uses); icons and titles in Settings are no longer tinted at
 * all (plain text colour, as in the YouTube app).
 */

/** The accent's colours, kept as a list for the few that drew a gradient: one solid colour now. */
val flareColors: List<Color>
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary.let { listOf(it, it) }

/**
 * Paints what this element draws (a link, a value, a check mark) in the accent: the content is
 * drawn in a layer of its own, then the colour over it only where it drew (SrcAtop). The
 * content's own colour does not matter, as long as it is opaque.
 */
@Composable
fun Modifier.flareTint(): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            drawRect(color, blendMode = BlendMode.SrcAtop)
        }
}

/** A faint wash of the accent behind a selected option. */
@Composable
fun Modifier.flareBackground(shape: Shape, alpha: Float = 0.2f): Modifier =
    this.background(MaterialTheme.colorScheme.primary.copy(alpha = alpha), shape)

/**
 * A switch in the accent: on, a solid coral track and a white knob; off, a dark (or cream) track
 * with an outline and a small knob that keep 3:1 or more against the card (Material's outline was
 * 2:1 on black). Material's size (52 x 32 dp, a 48 dp touch target) and semantics (a toggleable
 * with the Switch role, so tests and TalkBack see a switch).
 */
@Composable
fun FlareSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val onTrack = MaterialTheme.colorScheme.primary
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val offTrack = if (dark) SwitchOffTrackDark else SwitchOffTrackLight
    val outline = if (dark) SwitchOffOutlineDark else SwitchOffOutlineLight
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
                    if (progress > 0f) drawRoundRect(onTrack, cornerRadius = radius, alpha = progress)
                    val knob = (8.dp + (12.dp - 8.dp) * progress).toPx()
                    val x = 16.dp.toPx() + (size.width - 32.dp.toPx()) * progress
                    drawCircle(lerp(outline, Color.White, progress), knob, Offset(x, size.height / 2f))
                }
        )
    }
}

private const val SWITCH_MS = 150
