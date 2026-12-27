package com.example.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The four-point sparkle (✦) that marks "Ask about this video" wherever it shows: the button
 * under videos, which shield.js draws from the same path (`ASK_ICON`; a unit test keeps the two
 * equal), the Ask sheet's title and answers, and the Settings switch. The app's own drawing in a
 * 24 x 24 box.
 */
internal const val ASK_SPARKLE_PATH = "M12 2Q13 11 22 12Q13 13 12 22Q11 13 2 12Q11 11 12 2Z"

/** [ASK_SPARKLE_PATH] as a solid icon; tint it. */
internal val AskSparkleIcon: ImageVector by lazy {
    ImageVector.Builder("AskSparkle", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(PathParser().parsePathString(ASK_SPARKLE_PATH).toNodes(), fill = SolidColor(Color.Black))
    }.build()
}

/**
 * The ✦ in the plain text colour (white on black, near-black on the cream), like the other icons
 * and the page's Ask button (monochrome, the owner's choice of 26 Dec 2026; it was the logo's
 * gradient, then the coral). Decorative: no content description.
 */
@Composable
internal fun FlareSparkle(modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Icon(AskSparkleIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = modifier.size(size))
}
