package id.sodium.android.model

data class Service(
    val id: String,
    val name: String,
    val url: String,
    val colorHex: String,
)

object Services {
    val defaults: List<Service> = listOf(
        Service(
            id = "whatsapp",
            name = "WhatsApp",
            url = "https://web.whatsapp.com",
            colorHex = "#25D366",
        ),
        Service(
            id = "telegram",
            name = "Telegram",
            url = "https://web.telegram.org",
            colorHex = "#229ED9",
        ),
        Service(
            id = "messenger",
            name = "Messenger",
            url = "https://www.messenger.com",
            colorHex = "#0084FF",
        ),
        Service(
            id = "instagram",
            name = "Instagram",
            url = "https://www.instagram.com",
            colorHex = "#E1306C",
        ),
        Service(
            id = "x",
            name = "X",
            url = "https://x.com",
            colorHex = "#000000",
        ),
    )
}
