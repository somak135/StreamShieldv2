package com.example.nativeplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which of YouTube's caption tracks the native player shows, and how their WebVTT is cleaned. */
class NativeCaptionRuleTest {
    private fun t(lang: String, auto: Boolean = false, extra: String = "") =
        NativeCaptionRule.Track(lang, auto, "https://www.youtube.com/api/timedtext?v=x&lang=$lang${if (auto) "&kind=asr" else ""}$extra&fmt=ttml")

    /** dQw4w9WgXcQ's list (28 Dec 2026): hand-made en, automatic en, and other hand-made ones. */
    private val rick = listOf(t("en"), t("en", auto = true), t("de-DE"), t("ja"), t("pt-BR"), t("es-419"))

    @Test
    fun theOriginalLanguagesHandMadeTrackFirst() {
        assertEquals(t("en"), NativeCaptionRule.pick(rick, "en", "de"))
        // Original sound not named (one sound track): the automatic track's language is it.
        assertEquals(t("en"), NativeCaptionRule.pick(rick, "", "de"))
    }

    @Test
    fun elseTheOriginalLanguagesAutomaticTrack() {
        val tracks = listOf(t("en", auto = true), t("fr"), t("de"))
        assertEquals(t("en", auto = true), NativeCaptionRule.pick(tracks, "en", "fr"))
        assertEquals("a regional tag matches its language", t("en", auto = true), NativeCaptionRule.pick(tracks, "en-US", "fr"))
    }

    @Test
    fun neverADubsTranscriptOrATranslation() {
        val tracks = listOf(
            t("hi", auto = true, extra = "&variant=timing-optimized"),
            t("en", auto = true, extra = "&tlang=en"),
            t("en", auto = true, extra = "&variant=gemini")
        )
        // The dub's transcript (Hindi) is not the original's, though it is the first automatic one.
        assertEquals(t("en", auto = true, extra = "&variant=gemini"), NativeCaptionRule.pick(tracks, "", "de"))
        assertNull(NativeCaptionRule.pick(tracks.take(2), "", "de"))
    }

    @Test
    fun theExactRegionalTagIsPreferred() {
        val tracks = listOf(t("pt"), t("pt-BR"))
        assertEquals(t("pt-BR"), NativeCaptionRule.pick(tracks, "pt-BR", "en"))
        assertEquals(t("pt"), NativeCaptionRule.pick(tracks, "pt", "en"))
    }

    @Test
    fun noTrackInTheOriginalLanguage() {
        // Hindi sound, hand-made English and Spanish captions: the phone's language, else the first.
        val tracks = listOf(t("es"), t("en"))
        assertEquals(t("en"), NativeCaptionRule.pick(tracks, "hi", "en"))
        assertEquals(t("es"), NativeCaptionRule.pick(tracks, "hi", "fr"))
        assertNull("no tracks", NativeCaptionRule.pick(emptyList(), "en", "en"))
        // Only automatic tracks of other languages (dubs): none.
        assertNull(NativeCaptionRule.pick(listOf(t("fr", auto = true)), "hi", "en"))
    }

    @Test
    fun theAddressAsksForWebVtt() {
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=x&lang=en&kind=asr&fmt=vtt",
            NativeCaptionRule.vttUrl("https://www.youtube.com/api/timedtext?v=x&lang=en&kind=asr&fmt=ttml")
        )
        assertEquals("https://h/a?v=1&fmt=vtt", NativeCaptionRule.vttUrl("https://h/a?v=1&tlang=de"))
        assertEquals("https://h/a?fmt=vtt", NativeCaptionRule.vttUrl("https://h/a"))
    }

    /** YouTube's hand-made WebVTT (dQw4w9WgXcQ, 28 Dec 2026, its first cues). */
    @Test
    fun handMadeCaptionsKeptAsTheyAre() {
        val raw = "WEBVTT\nKind: captions\nLanguage: en\n\n00:00:01.360 --> 00:00:03.040\n[♪♪♪]\n\n" +
            "00:00:18.640 --> 00:00:21.880\n♪ We're no strangers to love ♪\n\n00:00:22.640 --> 00:00:26.960\n♪ You know the rules\nand so do I ♪\n"
        val clean = NativeCaptionRule.cleanVtt(raw)!!
        assertEquals(
            "WEBVTT\n\n00:00:01.360 --> 00:00:03.040\n[♪♪♪]\n\n00:00:18.640 --> 00:00:21.880\n♪ We're no strangers to love ♪\n\n" +
                "00:00:22.640 --> 00:00:26.960\n♪ You know the rules\nand so do I ♪\n",
            clean
        )
    }

    /** YouTube's automatic WebVTT: cue settings, word times, <c> tags and the 10 ms cues go. */
    @Test
    fun automaticCaptionsCleaned() {
        val raw = "WEBVTT\r\nKind: captions\r\nLanguage: en\r\n\r\n" +
            "00:00:00.320 --> 00:00:18.790 align:start position:0%\r\n \r\n[Music]\r\n\r\n" +
            "00:00:18.790 --> 00:00:18.800 align:start position:0%\r\n[Music]\r\n \r\n\r\n" +
            "00:00:18.800 --> 00:00:21.790 align:start position:0%\r\n[Music]\r\nWe're<00:00:19.039><c> no</c><00:00:19.359><c> strangers</c>\r\n"
        val clean = NativeCaptionRule.cleanVtt(raw)!!
        assertEquals(
            "WEBVTT\n\n00:00:00.320 --> 00:00:18.790\n[Music]\n\n00:00:18.800 --> 00:00:21.790\n[Music]\nWe're no strangers\n",
            clean
        )
        assertFalse(clean.contains("align:"))
    }

    @Test
    fun anEmptyAnswerIsNoCaptions() {
        assertNull(NativeCaptionRule.cleanVtt(""))
        assertNull(NativeCaptionRule.cleanVtt("WEBVTT\n\n"))
        assertNull("only a 10 ms cue", NativeCaptionRule.cleanVtt("WEBVTT\n\n00:00:01.000 --> 00:00:01.010\nx\n"))
        assertNotNull(NativeCaptionRule.cleanVtt("WEBVTT\n\n00:01.000 --> 00:02.000\nshort times\n"))
    }

    @Test
    fun times() {
        assertEquals(3_723_456L, NativeCaptionRule.parseTime("01:02:03.456"))
        assertEquals(63_500L, NativeCaptionRule.parseTime("01:03.500"))
        assertNull(NativeCaptionRule.parseTime("x"))
        assertNull(NativeCaptionRule.parseTime("1:2:3:4"))
    }

    @Test
    fun shownByYouTubesChoiceOrAndroids() {
        assertTrue(NativeCaptionRule.shownAtOpen(pageChoice = true, systemOn = false))
        assertTrue(NativeCaptionRule.shownAtOpen(pageChoice = false, systemOn = true))
        assertFalse(NativeCaptionRule.shownAtOpen(pageChoice = false, systemOn = false))
    }
}
