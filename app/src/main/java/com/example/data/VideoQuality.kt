package com.example.data

/**
 * Which of the two quality settings applies: the network the phone uses costs data or not.
 *
 * [WIFI] ("Wi-Fi" in Settings): a network Android marks not metered (NOT_METERED): Wi-Fi,
 * Ethernet, also a mobile plan the carrier marks unmetered. [MOBILE] ("mobile data"): every
 * metered network: mobile data, a phone's hotspot, Wi-Fi set as metered in Android's settings.
 * Android's own judgement, as its downloads "over Wi-Fi only" use, with one exception: a VPN
 * over Wi-Fi or Ethernet counts as Wi-Fi, because Android 10+ marks a VPN metered unless the VPN
 * app says otherwise (most leave it), and people on their home Wi-Fi expect its quality.
 */
enum class NetworkKind {
    WIFI, MOBILE;

    companion object {
        /**
         * The kind of a network from its capabilities: [notMetered] (NET_CAPABILITY_NOT_METERED)
         * and its transports (NetworkCapabilities.TRANSPORT_*; a VPN carries its underlying
         * network's too).
         */
        fun classify(notMetered: Boolean, wifi: Boolean, cellular: Boolean, ethernet: Boolean, vpn: Boolean): NetworkKind = when {
            notMetered -> WIFI
            vpn && (wifi || ethernet) && !cellular -> WIFI
            else -> MOBILE
        }
    }
}

/**
 * Settings → Playback → Video quality (the owner's decision, December 2026): one choice for
 * Wi-Fi and one for mobile data ([NetworkKind]), each [AUTO] (YouTube's own choice, the default)
 * or a quality. Videos then play in that quality, or the nearest lower one a video has (YouTube's
 * player lowers a level the video lacks by itself), or lower while the connection is too slow for
 * it (YouTube holds a chosen level until playback runs dry, so the page leaves the choice to
 * YouTube then; shield.js, "Video quality"). While only the sound plays (the app hidden,
 * not in PiP) the page asks for the lowest quality instead (shield.js, "Video quality").
 * Applied to videos on m.youtube.com; not to YouTube Music songs, Shorts or downloads.
 *
 * [key] is what is stored and backed up; [level] is YouTube's player's name for it
 * (setPlaybackQualityRange); [height] the lines of the picture (0 for Auto).
 */
enum class VideoQuality(val key: String, val label: String, val level: String, val height: Int) {
    AUTO("auto", "Auto", "auto", 0),
    P1080("1080p", "1080p", "hd1080", 1080),
    P720("720p", "720p", "hd720", 720),
    P480("480p", "480p", "large", 480),
    P360("360p", "360p", "medium", 360),
    P144("144p", "144p", "tiny", 144);

    companion object {
        /** The choices for Wi-Fi, best first after Auto. */
        val WIFI_CHOICES = listOf(AUTO, P1080, P720, P480, P360)

        /** The choices for mobile data: also 144p, for little data or mostly listening. */
        val MOBILE_CHOICES = listOf(AUTO, P1080, P720, P480, P360, P144)

        /** A stored or restored value; anything unknown is [AUTO]. */
        fun of(key: String?): VideoQuality = entries.firstOrNull { it.key == key } ?: AUTO

        /** A stored Wi-Fi choice: one of [WIFI_CHOICES], else [AUTO]. */
        fun ofWifi(key: String?): VideoQuality = of(key).takeIf { it in WIFI_CHOICES } ?: AUTO

        /** A stored mobile-data choice: one of [MOBILE_CHOICES], else [AUTO]. */
        fun ofMobile(key: String?): VideoQuality = of(key).takeIf { it in MOBILE_CHOICES } ?: AUTO

        /** The choice for [kind]. */
        fun forNetwork(wifi: VideoQuality, mobile: VideoQuality, kind: NetworkKind): VideoQuality =
            if (kind == NetworkKind.WIFI) wifi else mobile

        /** "480p" for YouTube's level name ("large"); "?" for one it does not know. */
        fun labelOfLevel(level: String): String = when (level) {
            "auto" -> "Auto"
            "hd2160" -> "2160p"
            "hd1440" -> "1440p"
            "small" -> "240p"
            else -> entries.firstOrNull { it.level == level && it != AUTO }?.label ?: "?"
        }

        /**
         * The Settings row's description: "Auto on Wi-Fi · 480p on mobile data", or one phrase
         * when both are the same ("Auto on Wi-Fi and mobile data").
         */
        fun settingText(wifi: VideoQuality, mobile: VideoQuality): String =
            if (wifi == mobile) "${wifi.label} on Wi-Fi and mobile data"
            else "${wifi.label} on Wi-Fi · ${mobile.label} on mobile data"

        /** Diagnostics' Copy header ("quality Wi-Fi auto, mobile data 480p"). */
        fun reportText(wifi: VideoQuality, mobile: VideoQuality): String =
            "quality Wi-Fi ${wifi.label.lowercase()}, mobile data ${mobile.label.lowercase()}"

        /**
         * Settings → Diagnostics' "Video quality" line for the last video, from the page's report:
         * what the app asked ([asked]: YouTube's level name, blank when it left YouTube to choose;
         * [low]: the lowest while only the sound played), YouTube's quality
         * (player.getPlaybackQuality(), what it fetches) and the picture's size (the shorter
         * side, as "720p" names it), e.g. "asked 480p on mobile data · YouTube 480p · picture
         * 360p". [lowStalls]: waits for data soon after a switch to the lowest; [released]: the
         * connection did not keep up with the chosen quality, so YouTube chooses (" · slow
         * connection: YouTube chooses"); [lastLow] / [lastLowMs]: the last time only the sound
         * played on the page (" · last sound only: 144p for 12 min"). Opening Settings shows the
         * app, which brings the picture back, so "asked lowest" itself is rarely seen there.
         * Null without a report (a song, or no video yet).
         */
        fun diagnosticsLine(
            asked: String,
            low: Boolean,
            youtube: String,
            width: Int,
            height: Int,
            kind: NetworkKind,
            lowStalls: Int = 0,
            released: Boolean = false,
            lastLow: String = "",
            lastLowMs: Long = 0
        ): String? {
            if (youtube.isBlank()) return null
            val network = if (kind == NetworkKind.WIFI) "Wi-Fi" else "mobile data"
            val ask = when {
                low -> "lowest (only the sound plays)"
                asked.isBlank() -> "Auto on $network"
                else -> "${labelOfLevel(asked)} on $network"
            }
            val picture = listOf(width, height).filter { it > 0 }.minOrNull()
            return buildString {
                append("asked ").append(ask)
                append(" · YouTube ").append(labelOfLevel(youtube))
                if (picture != null) append(" · picture ").append(picture).append('p')
                if (released && !low && asked.isNotBlank()) append(" · slow connection: YouTube chooses")
                if (lowStalls > 0) append(" · waited for data after the switch")
                if (lastLow.isNotBlank() && lastLowMs > 0) {
                    append(" · last sound only: ").append(labelOfLevel(lastLow))
                    append(" for ").append(durationText(lastLowMs))
                }
            }
        }

        /** "40 s", "12 min", "2 h 5 min" for Diagnostics. */
        private fun durationText(ms: Long): String {
            val s = ms / 1000
            return when {
                s < 60 -> "$s s"
                s < 3600 -> "${s / 60} min"
                else -> if (s % 3600 / 60 == 0L) "${s / 3600} h" else "${s / 3600} h ${s % 3600 / 60} min"
            }
        }
    }
}
