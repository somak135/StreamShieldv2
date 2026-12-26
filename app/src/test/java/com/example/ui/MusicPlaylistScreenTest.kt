package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.BuiltInPlaylist
import com.example.data.PlaylistKind
import com.example.data.PlaylistSummary
import com.example.data.PlaylistVideo
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MusicListActions
import com.example.ui.screens.MusicPlaylistScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Music tab's playlist screen (MusicPlaylistScreen) and the You tab's playlists row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1600dp")
class MusicPlaylistScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val songs = listOf(
        PlaylistVideo(1L, "song0000001", 0, "First song", "UCa", "Artist A - Topic", 200),
        PlaylistVideo(1L, "song0000002", 1, "Second song", "UCb", "Artist B", 100),
        PlaylistVideo(1L, "song0000003", 2, "Third song", "UCc", "Artist C", 3700)
    )

    private val calls = mutableListOf<String>()

    private fun actions(withEdit: Boolean = true) = MusicListActions(
        play = { list, start -> calls += "play:${list.size}:$start" },
        shuffle = { calls += "shuffle" },
        playNext = { ids -> calls += "next:" + ids.joinToString(",") },
        addToQueue = { ids -> calls += "add:" + ids.joinToString(",") },
        radio = { calls += "radio" },
        downloadAll = { list -> calls += "download:${list.size}" },
        download = { s -> calls += "dl:${s.videoId}:${s.title}:${s.channelName}:music=${s.isMusic}:tab=${s.fromMusicTab}" },
        remove = { s -> calls += "remove:" + s.videoId },
        rename = if (withEdit) ({ name: String -> calls += "rename:$name" }) else null,
        delete = if (withEdit) ({ calls += "delete" }) else null
    )

    private fun show(likedSongs: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                MusicPlaylistScreen(
                    title = if (likedSongs) "Liked songs" else "Road trip",
                    songs = songs,
                    likedIds = setOf("song0000002"),
                    onBack = { calls += "back" },
                    actions = actions(withEdit = !likedSongs),
                    likedSongs = likedSongs
                )
            }
        }
    }

    @Test
    fun `the header names the list, its songs and length`() {
        show()
        compose.onNodeWithTag("music_list_title").assertTextEquals("Road trip")
        // 200 + 100 + 3700 s = 66 min 40 s.
        compose.onNodeWithTag("music_list_count").assertTextEquals("3 songs \u2022 1 hr 7 min")
        compose.onNodeWithText("First song").assertIsDisplayed()
        compose.onNodeWithText("Artist A \u2022 3:20").assertIsDisplayed()
        compose.onNodeWithText("Artist C \u2022 1:01:40").assertIsDisplayed()
    }

    @Test
    fun `play, shuffle, download and a tapped song`() {
        show()
        compose.onNodeWithTag("music_list_play").performClick()
        compose.onNodeWithTag("music_list_shuffle").performClick()
        compose.onNodeWithTag("music_list_download").performClick()
        compose.onNodeWithText("Third song").performClick()
        assertEquals(listOf("play:3:0", "shuffle", "download:3", "play:3:2"), calls)
    }

    @Test
    fun `a song's menu has YouTube Music's options`() {
        show()
        // The header's ⋮ first, then the songs'.
        compose.onAllNodesWithContentDescription("More")[2].performClick()
        for (label in listOf("Play next", "Add to queue", "Start radio", "Remove from playlist", "Remove from liked songs", "Download", "Save to playlist")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("Play next").performClick()
        compose.waitForIdle()
        assertEquals(listOf("next:song0000002"), calls)
    }

    // The Music tab is YouTube Music's (the owner's surface rule): its download keeps the
    // library's names, YouTube Music's for a song saved or liked there (OfflineDownloader.keptNames).
    private fun downloadFirstSong(likedSongs: Boolean) {
        show(likedSongs = likedSongs)
        compose.onAllNodesWithContentDescription("More")[1].performClick()
        compose.onNodeWithText("Download").performClick()
        compose.waitForIdle()
        assertEquals(listOf("dl:song0000001:First song:Artist A - Topic:music=true:tab=true"), calls)
    }

    @Test
    fun `a playlist song's Download is the Music tab's`() = downloadFirstSong(likedSongs = false)

    @Test
    fun `a liked song's Download is the Music tab's`() = downloadFirstSong(likedSongs = true)

    @Test
    fun `the list's menu plays it next, renames and deletes`() {
        show()
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        for (label in listOf("Play next", "Add to queue", "Start radio", "Rename", "Delete playlist")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("Add to queue").performClick()
        compose.waitForIdle()
        assertEquals(listOf("add:song0000001,song0000002,song0000003"), calls)
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onNodeWithText("Delete playlist").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("music_list_delete_confirm").performClick()
        assertEquals("delete", calls.last())
    }

    @Test
    fun `edit mode shows handles instead of menus`() {
        show()
        compose.onNodeWithTag("music_list_edit").performClick()
        compose.onNodeWithTag("music_list_handle_0").assertIsDisplayed()
        compose.onNodeWithTag("music_list_handle_2").assertIsDisplayed()
        // Rows do not play while editing; Done leaves the mode.
        compose.onNodeWithText("Second song").performClick()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("music_list_done").performClick()
        compose.onNodeWithTag("music_list_handle_0").assertDoesNotExist()
    }

    @Test
    fun `liked songs has no edit, rename or delete`() {
        show(likedSongs = true)
        compose.onNodeWithTag("music_list_edit").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onAllNodesWithText("Rename").assertCountEquals(0)
        compose.onAllNodesWithText("Delete playlist").assertCountEquals(0)
    }

    @Test
    fun `the You tab shows only YouTube playlists`() {
        val playlists = listOf(
            PlaylistSummary(1, "Watch later", PlaylistKind.VIDEO.name, BuiltInPlaylist.WATCH_LATER.name, 0, null),
            PlaylistSummary(2, "Liked videos", PlaylistKind.VIDEO.name, BuiltInPlaylist.LIKED.name, 0, null),
            PlaylistSummary(3, "Video list", PlaylistKind.VIDEO.name, null, 0, null),
            PlaylistSummary(4, "Song list", PlaylistKind.MUSIC.name, null, 0, null)
        )
        compose.setContent {
            MaterialTheme {
                LibraryScreen(
                    route = LibraryRoute.Root,
                    history = emptyList(),
                    playlists = playlists,
                    historyPaused = false,
                    playlistItems = { flowOf(emptyList()) },
                    onNavigate = {},
                    onOpenVideo = { _, _ -> },
                    onDeleteHistoryEntry = {},
                    onClearHistory = {},
                    onToggleHistoryPaused = {},
                    onCreatePlaylist = {},
                    onRenamePlaylist = { _, _ -> },
                    onDeletePlaylist = {},
                    onRemoveFromPlaylist = { _, _ -> },
                    onMovePlaylistItem = { _, _, _ -> },
                    onOpenSettings = {},
                    downloadsSummary = "Nothing downloaded yet",
                    onDownload = {}
                )
            }
        }
        compose.onNodeWithTag("library_playlist_3").assertExists()
        compose.onNodeWithTag("library_playlist_2").assertExists()
        compose.onNodeWithTag("library_playlist_4").assertDoesNotExist()
        compose.onAllNodesWithText("Song list").assertCountEquals(0)
    }
}
