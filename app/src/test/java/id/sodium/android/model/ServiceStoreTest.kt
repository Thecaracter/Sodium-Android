package id.sodium.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceJsonTest {

    @Test
    fun roundTripPreservesAllFields() {
        val services = listOf(
            Service(id = "whatsapp", name = "WhatsApp", url = "https://web.whatsapp.com", colorHex = "#1FAA55", pinned = true, enabled = true, zoom = 1.25f),
            Service(id = "custom-1", name = "Klinik \"Saya\"", url = "https://example.com/x", colorHex = "#1F2127", pinned = false, enabled = false, zoom = 0.8f),
        )
        val decoded = ServiceJson.decode(ServiceJson.encode(services))
        assertEquals(services, decoded)
    }

    @Test
    fun decodeEmptyOrCorruptGivesEmptyList() {
        assertEquals(emptyList<Service>(), ServiceJson.decode(null))
        assertEquals(emptyList<Service>(), ServiceJson.decode(""))
        assertEquals(emptyList<Service>(), ServiceJson.decode("not json at all"))
    }

    @Test
    fun decodeMissingFieldsUseDefaults() {
        val decoded = ServiceJson.decode(
            """[{"id":"a","name":"A","url":"https://a.example"}]""",
        )
        assertEquals(1, decoded.size)
        assertEquals("#1F2127", decoded[0].colorHex)
        assertEquals(false, decoded[0].pinned)
        assertEquals(true, decoded[0].enabled)
        assertEquals(1f, decoded[0].zoom)
    }

    @Test
    fun nextCopyIdSkipsTakenIds() {
        assertEquals("x", ServiceJson.nextCopyId(setOf("whatsapp"), "x"))
        assertEquals("x-2", ServiceJson.nextCopyId(setOf("x"), "x"))
        assertEquals("x-3", ServiceJson.nextCopyId(setOf("x", "x-2"), "x"))
    }

    @Test
    fun nextCopyNameSkipsTakenNames() {
        assertEquals("WhatsApp", ServiceJson.nextCopyName(setOf("Telegram"), "WhatsApp"))
        assertEquals("WhatsApp 2", ServiceJson.nextCopyName(setOf("WhatsApp"), "WhatsApp"))
        assertEquals("WhatsApp 3", ServiceJson.nextCopyName(setOf("WhatsApp", "WhatsApp 2"), "WhatsApp"))
    }
}

class MuteLogicTest {

    @Test
    fun offIsNotMuted() {
        assertTrue(!MuteLogic.isMuted(MuteLogic.OFF, 1_000L))
    }

    @Test
    fun untilTurnedOffIsAlwaysMuted() {
        assertTrue(MuteLogic.isMuted(MuteLogic.UNTIL_TURNED_OFF, Long.MAX_VALUE - 1))
    }

    @Test
    fun deadlineMutedBeforeAndNotAfter() {
        assertTrue(MuteLogic.isMuted(2_000L, 1_000L))
        assertTrue(!MuteLogic.isMuted(2_000L, 2_000L))
        assertTrue(!MuteLogic.isMuted(2_000L, 3_000L))
    }
}

class PinLockTest {

    @Test
    fun validPinNeedsFourDigits() {
        assertTrue(PinLock.isValidPin("1234"))
        assertTrue(!PinLock.isValidPin("123"))
        assertTrue(!PinLock.isValidPin("12a4"))
        assertTrue(!PinLock.isValidPin(""))
    }

    @Test
    fun hashAndVerifyRoundTrip() {
        val salt = PinLock.generateSalt()
        val hash = PinLock.hash("2468", salt)
        assertTrue(PinLock.verify("2468", salt, hash))
        assertTrue(!PinLock.verify("8642", salt, hash))
        assertTrue(!PinLock.verify("2468", "other-salt", hash))
    }

    @Test
    fun verifyRejectsMissingMaterial() {
        assertTrue(!PinLock.verify("1234", null, "abc"))
        assertTrue(!PinLock.verify("1234", "salt", null))
    }

    @Test
    fun samePinDifferentSaltDifferentHash() {
        val a = PinLock.hash("1234", "salt-a")
        val b = PinLock.hash("1234", "salt-b")
        assertTrue(a != b)
    }
}

class DownloadJsonTest {

    @Test
    fun roundTrip() {
        val records = listOf(
            DownloadRecord(id = "1", fileName = "a.pdf", url = "https://x/a.pdf", timeMs = 123L),
            DownloadRecord(id = "2", fileName = "b.png", url = "https://x/b.png", timeMs = 456L, status = "Selesai"),
        )
        assertEquals(records, DownloadJson.decode(DownloadJson.encode(records)))
    }

    @Test
    fun decodeEmptyGivesEmptyList() {
        assertEquals(emptyList<DownloadRecord>(), DownloadJson.decode(null))
    }
}
