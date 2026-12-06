package id.sodium.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class AgentToolsTest {

    @Test
    fun unknownToolRejected() {
        assertNotNull(AgentTools.validateArgs("hack_the_planet", emptyMap()))
    }

    @Test
    fun serviceToolsRequireServiceId() {
        for (tool in listOf("scrape_text", "click", "type_text", "navigate", "capture_screenshot")) {
            assertNotNull("$tool should need service_id", AgentTools.validateArgs(tool, emptyMap()))
            assertNull("$tool with service_id should pass", AgentTools.validateArgs(tool, mapOf("service_id" to "shopee")))
        }
    }

    @Test
    fun writeFileRejectsTraversalAndSeparators() {
        assertNotNull(AgentTools.validateArgs("write_file", mapOf("filename" to "../secret.txt", "content" to "x")))
        assertNotNull(AgentTools.validateArgs("write_file", mapOf("filename" to "a/b.txt", "content" to "x")))
        assertNotNull(AgentTools.validateArgs("write_file", mapOf("filename" to "a b.txt", "content" to "x")))
        assertNull(AgentTools.validateArgs("write_file", mapOf("filename" to "catatan-1.csv", "content" to "x")))
        assertNull(AgentTools.validateArgs("write_file", mapOf("filename" to "file.txt", "content" to "x")))
    }

    @Test
    fun fileNameTooLongRejected() {
        assertNotNull(AgentTools.validateFileName("a".repeat(101)))
        assertNull(AgentTools.validateFileName("a".repeat(100)))
    }

    @Test
    fun forgetMemoryAcceptsIdOrText() {
        assertNotNull(AgentTools.validateArgs("forget_memory", emptyMap()))
        assertNull(AgentTools.validateArgs("forget_memory", mapOf("id" to "abc")))
        assertNull(AgentTools.validateArgs("forget_memory", mapOf("text" to "toko buka jam 9")))
    }

    @Test
    fun navigateDomainCheckClosesSuffixHole() {
        // evilshopee.co.id must NOT pass for shopee.co.id (desktop
        // pre-release checklist item: exact match or dot-suffix only).
        assertFalse(AgentTools.isNavigateAllowed("https://shopee.co.id/", "https://evilshopee.co.id/x"))
        assertFalse(AgentTools.isNavigateAllowed("https://shopee.co.id/", "https://shopee.co.id.evil.com/x"))
        assertTrue(AgentTools.isNavigateAllowed("https://shopee.co.id/", "https://shopee.co.id/search?q=a"))
        assertTrue(AgentTools.isNavigateAllowed("https://shopee.co.id/", "https://www.shopee.co.id/"))
        assertFalse(AgentTools.isNavigateAllowed("https://shopee.co.id/", "https://tokopedia.com/"))
    }

    @Test
    fun schemaJsonListsAllTools() {
        val tools = Json.arr(Json.parse(AgentTools.toolsSchemaJson()))
        assertEquals(AgentTools.TOOL_NAMES.size, tools.size)
        val names = tools.mapNotNull { Json.str(Json.obj(Json.obj(it)["function"])["name"]) }
        assertEquals(AgentTools.TOOL_NAMES.sorted(), names.sorted())
    }

    @Test
    fun confirmToolsAreTheMutatingOnes() {
        assertTrue(AgentTools.CONFIRM_TOOLS.contains("write_file"))
        assertTrue(AgentTools.CONFIRM_TOOLS.contains("click"))
        assertFalse(AgentTools.CONFIRM_TOOLS.contains("scrape_text"))
        assertFalse(AgentTools.CONFIRM_TOOLS.contains("get_current_url"))
    }
}

class TelegramApiTest {

    @Test
    fun apiUrlShape() {
        assertEquals(
            "https://api.telegram.org/botTOKEN123/getUpdates",
            TelegramApi.apiUrl("TOKEN123", "getUpdates"),
        )
    }

    @Test
    fun shortMessageIsOneChunk() {
        assertEquals(listOf("halo"), TelegramApi.splitMessage("halo"))
    }

    @Test
    fun longMessageSplitsAt4096() {
        val chunks = TelegramApi.splitMessage("a".repeat(9000))
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.length <= TelegramApi.MAX_MESSAGE_LENGTH })
        assertEquals("a".repeat(9000), chunks.joinToString(""))
    }

    @Test
    fun confirmAnswersParsed() {
        assertEquals(true, TelegramApi.parseConfirmAnswer("YA"))
        assertEquals(true, TelegramApi.parseConfirmAnswer("  lanjut "))
        assertEquals(false, TelegramApi.parseConfirmAnswer("TIDAK"))
        assertEquals(false, TelegramApi.parseConfirmAnswer("batal"))
        assertNull(TelegramApi.parseConfirmAnswer("cek pesanan"))
        assertNull(TelegramApi.parseConfirmAnswer(""))
    }

    @Test
    fun getUpdatesParsesWithFakeTransport() {
        val updates = TelegramApi.getUpdates(
            token = "t",
            offset = 10L,
            get = { url, _ ->
                assertTrue(url.contains("offset=10"))
                assertTrue(url.contains("timeout=20"))
                """{"ok":true,"result":[
                    {"update_id":11,"message":{"chat":{"id":123},"text":"/start"}},
                    {"update_id":12,"message":{"chat":{"id":123},"text":null}}
                ]}"""
            },
        )
        assertEquals(2, updates.size)
        assertEquals(11L, updates[0].updateId)
        assertEquals(123L, updates[0].chatId)
        assertEquals("/start", updates[0].text)
        assertNull(updates[1].text)
    }

    @Test
    fun getUpdatesReturnsEmptyWhenNotOk() {
        val updates = TelegramApi.getUpdates("t", 0L, get = { _, _ -> """{"ok":false}""" })
        assertTrue(updates.isEmpty())
    }
}

/**
 * KeyStore cannot run in JVM unit tests, so the round-trip contract
 * of [SecretCodec] is verified with an in-memory AES-256-GCM codec
 * implementing the same interface; the KeyStore path itself is
 * verified by CI compile + phone test.
 */
class SecretCodecTest {

    private class InMemoryCodec : SecretCodec {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private var stored: ByteArray? = null

        override fun encrypt(plain: String): String {
            val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = iv + ct
            stored = combined
            return java.util.Base64.getEncoder().encodeToString(combined)
        }

        override fun decrypt(cipherText: String): String? {
            return try {
                val combined = java.util.Base64.getDecoder().decode(cipherText)
                val iv = combined.copyOfRange(0, 12)
                val ct = combined.copyOfRange(12, combined.size)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), Charsets.UTF_8)
            } catch (_: Exception) {
                null
            }
        }
    }

    @Test
    fun roundTripPreservesSecret() {
        val codec = InMemoryCodec()
        val encoded = codec.encrypt("sk-test-key-123")!!
        assertTrue(encoded != "sk-test-key-123")
        assertEquals("sk-test-key-123", codec.decrypt(encoded))
    }

    @Test
    fun tamperedCiphertextFailsClosed() {
        val codec = InMemoryCodec()
        val encoded = codec.encrypt("secret")!!
        val tampered = encoded.dropLast(2) + "AA"
        assertNull(codec.decrypt(tampered))
    }

    @Test
    fun garbageFailsClosed() {
        val codec = InMemoryCodec()
        assertNull(codec.decrypt("bukan-base64!!!"))
        assertNull(codec.decrypt(""))
    }
}
