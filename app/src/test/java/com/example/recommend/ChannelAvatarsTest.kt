package com.example.recommend

import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Channel pictures are kept by channel id and written for the next start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChannelAvatarsTest {

    @Test
    fun `pictures are recorded, sized and written`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ChannelAvatars.load(context)
        ChannelAvatars.record(
            listOf(
                "UCchan00000000000000000A" to "https://yt3.ggpht.com/a=s68-c-k",
                "not-a-channel" to "https://yt3.ggpht.com/b=s68",
                "UCblank0000000000000000A" to ""
            )
        )
        assertEquals(mapOf("UCchan00000000000000000A" to "https://yt3.ggpht.com/a=s96-c-k"), ChannelAvatars.all.value)
        ChannelAvatars.persist()
        val saved = JSONObject(File(context.filesDir, "channel_avatars.json").readText())
        assertEquals("https://yt3.ggpht.com/a=s96-c-k", saved.optString("UCchan00000000000000000A"))
    }
}
