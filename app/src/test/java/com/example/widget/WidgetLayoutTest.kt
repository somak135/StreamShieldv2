package com.example.widget

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.example.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The widget's two layouts measured with real text (native graphics: Robolectric's default
 * graphics gives every text line the same made-up height): each fits the height it is picked at,
 * at the normal font size and a larger one, so no button or picture is cut off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLayoutTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val look = MusicWidgetRule.look(
        MusicWidgetState(
            videoId = "abcdefghijk",
            title = "A title long enough to need both of the card's lines, and then some more",
            artist = "An artist with a long name too",
            live = true,
            playing = true
        ),
        alive = true, serviceRunning = true
    )

    /** [layout] drawn [widthDp] wide (a 4-column widget upright), as high as it wants: its height in dp. */
    private fun heightDp(layout: Int, widthDp: Int = 276): Float {
        val view = MusicWidgetViews.views(context, layout, look, Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
            .apply(context, FrameLayout(context))
        val density = context.resources.displayMetrics.density
        view.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return view.measuredHeight / density
    }

    @Test
    fun `each layout fits the height it is picked at`() {
        val card = heightDp(R.layout.widget_music_card)
        val strip = heightDp(R.layout.widget_music_strip)
        // 12 + 64 picture + 8 + 52 play button + 12; 3 + 44 picture + 3.
        assertEquals(148f, card, 1f)
        assertEquals(MusicWidgetViews.STRIP_HEIGHT_DP.toFloat(), strip, 1f)
        assertTrue("card $card dp", card <= MusicWidgetViews.CARD_MIN_HEIGHT_DP)
        assertEquals(MusicWidgetViews.CARD_MIN_HEIGHT_DP, MusicWidgetViews.cardMinHeightDp(1f))
        // Android's figures for a phone: one row is 51 dp high sideways; two rows 116 dp sideways
        // and 220 dp upright. The strip fits one row both ways; two rows are a card only upright.
        assertTrue(MusicWidgetViews.STRIP_HEIGHT_DP <= 51)
        assertTrue(MusicWidgetViews.CARD_MIN_HEIGHT_DP in 117..220)
    }

    @Test
    fun `with larger text the card is picked only where it fits`() {
        RuntimeEnvironment.setFontScale(1.3f)
        val card = heightDp(R.layout.widget_music_card)
        val needed = MusicWidgetViews.cardMinHeightDp(context.resources.configuration.fontScale)
        assertTrue("card $card dp, picked from $needed dp", card > 148f && card <= needed)
        // Still a card on two rows held upright.
        assertTrue(needed <= 220)
    }
}
