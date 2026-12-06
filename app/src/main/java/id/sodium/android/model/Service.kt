package id.sodium.android.model

/**
 * A service in the Sodium rail. Mirrors Sodium desktop (`ui/main.js`):
 * a service has an id, name, URL, brand colour tile, and can be pinned,
 * disabled, duplicated (multi-account) and zoomed per service.
 *
 * `zoom` is a multiplier (1.0 = 100%), persisted per service like
 * desktop's `sodium.zoomByService`.
 */
data class Service(
    val id: String,
    val name: String,
    val url: String,
    val colorHex: String,
    val pinned: Boolean = false,
    val enabled: Boolean = true,
    val zoom: Float = 1f,
    /**
     * Per-service YouTube Adblock opt-in (default off). Effective only
     * together with the global Adblock switch; see [Adblock].
     */
    val adblock: Boolean = false,
)

object Services {

    /**
     * The 5 services v0.1.0 shipped with, now in desktop colours
     * (desktop CATALOG: WhatsApp `#1faa55`, Telegram `#229ed9`,
     * Instagram `#c13584`, Messenger `#0084ff`, X `#14171a`).
     */
    val defaults: List<Service> = listOf(
        Service(id = "whatsapp", name = "WhatsApp", url = "https://web.whatsapp.com", colorHex = "#1FAA55"),
        Service(id = "telegram", name = "Telegram", url = "https://web.telegram.org/k/", colorHex = "#229ED9"),
        Service(id = "instagram", name = "Instagram", url = "https://www.instagram.com", colorHex = "#C13584"),
        Service(id = "messenger", name = "Messenger", url = "https://www.messenger.com", colorHex = "#0084FF"),
        Service(id = "x", name = "X (Twitter)", url = "https://x.com", colorHex = "#14171A"),
    )

    /**
     * Full desktop picker catalog (`ui/main.js` CATALOG, 31 entries),
     * copied verbatim (names, URLs, colours). The 5 defaults above are
     * the same entries with Android-stable ids (`x` instead of
     * desktop's `twitter`).
     */
    val catalog: List<Service> = listOf(
        Service(id = "whatsapp", name = "WhatsApp", url = "https://web.whatsapp.com/", colorHex = "#1FAA55"),
        Service(id = "telegram", name = "Telegram", url = "https://web.telegram.org/k/", colorHex = "#229ED9"),
        Service(id = "instagram", name = "Instagram", url = "https://www.instagram.com/", colorHex = "#C13584"),
        Service(id = "messenger", name = "Messenger", url = "https://www.messenger.com/", colorHex = "#0084FF"),
        Service(id = "discord", name = "Discord", url = "https://discord.com/channels/@me", colorHex = "#5865F2"),
        Service(id = "gmail", name = "Gmail", url = "https://mail.google.com/", colorHex = "#D93025"),
        Service(id = "facebook", name = "Facebook", url = "https://www.facebook.com/", colorHex = "#1877F2"),
        Service(id = "tiktok", name = "TikTok", url = "https://www.tiktok.com/", colorHex = "#161823"),
        Service(id = "youtube", name = "YouTube", url = "https://www.youtube.com/", colorHex = "#FF0000"),
        Service(id = "x", name = "X (Twitter)", url = "https://x.com/", colorHex = "#14171A"),
        Service(id = "slack", name = "Slack", url = "https://app.slack.com/client", colorHex = "#611F69"),
        Service(id = "teams", name = "Microsoft Teams", url = "https://teams.microsoft.com/", colorHex = "#4B53BC"),
        Service(id = "gcal", name = "Google Calendar", url = "https://calendar.google.com/", colorHex = "#4285F4"),
        Service(id = "spotify", name = "Spotify", url = "https://open.spotify.com/", colorHex = "#1DB954"),
        Service(id = "github", name = "GitHub", url = "https://github.com/", colorHex = "#24292E"),
        Service(id = "linkedin", name = "LinkedIn", url = "https://www.linkedin.com/", colorHex = "#0A66C2"),
        Service(id = "reddit", name = "Reddit", url = "https://www.reddit.com/", colorHex = "#FF4500"),
        Service(id = "pinterest", name = "Pinterest", url = "https://www.pinterest.com/", colorHex = "#E60023"),
        Service(id = "netflix", name = "Netflix", url = "https://www.netflix.com/", colorHex = "#B20710"),
        Service(id = "tokopedia", name = "Tokopedia", url = "https://www.tokopedia.com/", colorHex = "#42B549"),
        Service(id = "shopee", name = "Shopee", url = "https://shopee.co.id/", colorHex = "#EE4D2D"),
        Service(id = "lazada", name = "Lazada", url = "https://www.lazada.co.id/", colorHex = "#0F146D"),
        Service(id = "blibli", name = "Blibli", url = "https://www.blibli.com/", colorHex = "#0072FF"),
        Service(id = "bukalapak", name = "Bukalapak", url = "https://www.bukalapak.com/", colorHex = "#E31E52"),
        Service(id = "threads", name = "Threads", url = "https://www.threads.net/", colorHex = "#14171A"),
        Service(id = "chatgpt", name = "ChatGPT", url = "https://chatgpt.com/", colorHex = "#10A37F"),
        Service(id = "gemini", name = "Google Gemini", url = "https://gemini.google.com/", colorHex = "#8E75B2"),
        Service(id = "claude", name = "Claude", url = "https://claude.ai/", colorHex = "#D97757"),
        Service(id = "notion", name = "Notion", url = "https://www.notion.so/", colorHex = "#14161A"),
        Service(id = "zoom", name = "Zoom", url = "https://zoom.us/", colorHex = "#2D8CFF"),
        Service(id = "gdrive", name = "Google Drive", url = "https://drive.google.com/", colorHex = "#0066DA"),
    )
}
