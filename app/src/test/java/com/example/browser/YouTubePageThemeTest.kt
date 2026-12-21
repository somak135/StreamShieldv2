package com.example.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** YouTube's dark bit in its PREF cookie (values as seen on m.youtube.com, 2026-12-21). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class YouTubePageThemeTest {

    @Test
    fun `dark bit set and cleared, other settings kept`() {
        assertEquals(
            "f6=40000000&tz=America.New_York&f7=100",
            YouTubePageTheme.withDarkBit("tz=America.New_York&f7=100", dark = true)
        )
        assertEquals(
            "tz=America.New_York&f7=100",
            YouTubePageTheme.withDarkBit("f6=40000000&tz=America.New_York&f7=100", dark = false)
        )
        // Other f6 bits stay.
        assertEquals("f6=40000400&hl=en", YouTubePageTheme.withDarkBit("f6=400&hl=en", dark = true))
        assertEquals("f6=400&hl=en", YouTubePageTheme.withDarkBit("f6=40000400&hl=en", dark = false))
        assertEquals("f6=40000000", YouTubePageTheme.withDarkBit("", dark = true))
    }

    @Test
    fun `nothing to change`() {
        assertNull(YouTubePageTheme.withDarkBit("f6=40000000&tz=X", dark = true))
        assertNull(YouTubePageTheme.withDarkBit("tz=X", dark = false))
        assertNull(YouTubePageTheme.withDarkBit("", dark = false))
    }
}
