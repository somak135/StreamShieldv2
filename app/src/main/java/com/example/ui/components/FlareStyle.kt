package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.ui.theme.SwitchOffOutlineDark
import com.example.ui.theme.SwitchOffOutlineLight
import com.example.ui.theme.SwitchOffTrackDark
import com.example.ui.theme.SwitchOffTrackLight

/*
 * What used to be the app's accent, in one place. The pieces were painted with the logo's
 * gradient, then (26 Dec 2026, "One coral") one solid coral; since the same day the app is
 * monochrome (the owner's choice): the theme's primary is the plain text colour, so these helpers
 * draw in near-white on black and near-black on the cream. The names stay from the gradient days
 * (flareTint has about 50 uses).
 */

/**
 * Paints what this element draws (a text button's label, a check mark) in the theme's primary, the
 * text colour: the content is drawn in a layer of its own, then the colour over it only where it
 * drew (SrcAtop). The content's own colour does not matter, as long as it is opaque. Only on the
 * normal background and cards: on an inverted or coloured fill use that fill's content colour.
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

/**
 * A switch. On: a track in the text colour (#F1F1F1 on black, #0F0F0F on the cream) with a knob in
 * the background's colour (`onPrimary`: black, or the cream), as the YouTube app's switches are
 * neutral. Off: a dark (or cream) track with an outline and a small knob that keep 3:1 or more
 * against the card (Material's outline was 2:1 on black). Material's size (52 x 32 dp, a 48 dp
 * touch target) and semantics (a toggleable with the Switch role, so tests and TalkBack see a
 * switch).
 */
@Composable
fun FlareSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val onTrack = MaterialTheme.colorScheme.primary
    val onKnob = MaterialTheme.colorScheme.onPrimary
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
                    drawCircle(lerp(outline, onKnob, progress), knob, Offset(x, size.height / 2f))
                }
        )
    }
}

private const val SWITCH_MS = 150
