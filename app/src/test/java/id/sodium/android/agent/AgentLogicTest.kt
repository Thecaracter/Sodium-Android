package id.sodium.android.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsonTest {

    @Test
    fun parseObjectAndArray() {
        val parsed = Json.parse("""{"a":1,"b":[true,null,"x"],"c":{"d":2.5}}""")
        val obj = Json.obj(parsed)
        assertEquals(1L, Json.num(obj["a"]))
        val arr = Json.arr(obj["b"])
        assertEquals(true, arr[0])
        assertNull(arr[1])
        assertEquals("x", arr[2])
        assertEquals(2.5, Json.obj(obj["c"])["d"])
    }

    @Test
    fun parseStringEscapes() {
        assertEquals("a\"b\\c\nd", Json.parse("\"a\\\"b\\\\c\\nd\""))
        assertEquals("A", Json.parse("\"\\u0041\""))
    }

    @Test
    fun stringifyRoundTrip() {
        val value: Map<String, Any?> = mapOf(
            "name" to "a\"b",
            "n" to 3L,
            "list" to listOf(1L, null, true),
            "nested" to mapOf("x" to "y"),
        )
        val parsed = Json.parse(Json.stringify(value))
        assertEquals("a\"b", Json.str(Json.obj(parsed)["name"]))
        assertEquals(3L, Json.num(Json.obj(parsed)["n"]))
        assertEquals("y", Json.str(Json.obj(Json.obj(parsed)["nested"])["x"]))
    }

    @Test
    fun malformedInputThrows() {
        for (bad in listOf("", "{", "[1,", "{\"a\":}", "\"unterminated", "{'a':1}", "tru")) {
            try {
                Json.parse(bad)
                fail("Expected JsonException for: $bad")
            } catch (_: Json.JsonException) {
                // expected
            }
        }
    }

    @Test
    fun helpersTolerateWrongTypes() {
        assertTrue(Json.obj("nope").isEmpty())
        assertTrue(Json.arr(42L).isEmpty())
        assertNull(Json.str(42L))
        assertNull(Json.num("x"))
    }
}

class LlmClientTest {

    private val toolResponse = """
        {"id":"chatcmpl-1","choices":[{"message":{
          "role":"assistant","content":null,
          "tool_calls":[{"id":"call_1","type":"function",
            "function":{"name":"scrape_text","arguments":"{\"service_id\":\"shopee\",\"selector\":\"\"}"}}]
        }}],
        "usage":{"prompt_tokens":10,"completion_tokens":20,"total_tokens":30}}
    """.trimIndent()

    private val textResponse = """
        {"choices":[{"message":{"role":"assistant","content":"Halo, ada 2 pesanan baru."}}],
         "usage":{"prompt_tokens":5,"completion_tokens":7,"total_tokens":12}}
    """.trimIndent()

    @Test
    fun parseToolCallResponse() {
        val result = LlmClient.parseChatResponse(toolResponse)
        assertNull(result.content)
        assertEquals(1, result.toolCalls.size)
        assertEquals("scrape_text", result.toolCalls[0].name)
        assertEquals("call_1", result.toolCalls[0].id)
        assertEquals(10L, result.promptTokens)
        assertEquals(30L, result.totalTokens)
    }

    @Test
    fun parseTextResponse() {
        val result = LlmClient.parseChatResponse(textResponse)
        assertEquals("Halo, ada 2 pesanan baru.", result.content)
        assertTrue(result.toolCalls.isEmpty())
        assertEquals(12L, result.totalTokens)
    }

    @Test
    fun chatCompletionsUsesFakeTransport() {
        var capturedUrl = ""
        var capturedBody = ""
        val result = LlmClient.chatCompletions(
            apiBase = "https://api.example.com/v1/",
            apiKey = "key-123",
            model = "gpt-4o-mini",
            messages = listOf(mapOf("role" to "user", "content" to "cek pesanan")),
            toolsJson = "[]",
            post = { url, _, body ->
                capturedUrl = url
                capturedBody = body
                textResponse
            },
        )
        assertEquals("https://api.example.com/v1/chat/completions", capturedUrl)
        assertTrue(capturedBody.contains("gpt-4o-mini"))
        assertTrue(capturedBody.contains("cek pesanan"))
        assertEquals("Halo, ada 2 pesanan baru.", result.content)
    }

    @Test
    fun fetchModelsFiltersNonChatModels() {
        val models = LlmClient.fetchModels(
            apiBase = "https://api.example.com/v1",
            apiKey = "k",
            get = { _, _ ->
                """{"data":[{"id":"gpt-4o"},{"id":"text-embedding-3-small"},{"id":"whisper-1"},{"id":"gpt-4o-mini"}]}"""
            },
        )
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), models)
    }
}

class AgentMemoryTest {

    @Test
    fun recallRanksByKeywordOverlap() {
        val entries = listOf(
            AgentMemory.newEntry("Toko Sepatu Agung buka jam 9 pagi", "panel", 1L),
            AgentMemory.newEntry("Resi JNE dikirim tiap sore", "telegram", 2L),
            AgentMemory.newEntry("Harga sepatu lari Rp 250 ribu", "panel", 3L),
        )
        val recalled = AgentMemory.recall("jam berapa toko sepatu buka?", entries)
        assertEquals("Toko Sepatu Agung buka jam 9 pagi", recalled.first().text)
    }

    @Test
    fun recallIgnoresUnrelatedFacts() {
        val entries = listOf(
            AgentMemory.newEntry("Toko Sepatu Agung buka jam 9 pagi", "panel", 1L),
        )
        assertTrue(AgentMemory.recall("berapa harga kopi hari ini?", entries).isEmpty())
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val entries = listOf(
            AgentMemory.newEntry("Fakta \"penting\" \\ satu", "telegram", 123L),
            AgentMemory.newEntry("Fakta dua", "panel", 456L),
        )
        val decoded = AgentMemory.decode(AgentMemory.encode(entries))
        assertEquals(entries, decoded)
    }

    @Test
    fun decodeCorruptGivesEmptyList() {
        assertEquals(emptyList<MemoryEntry>(), AgentMemory.decode("bukan json"))
        assertEquals(emptyList<MemoryEntry>(), AgentMemory.decode(null))
    }

    @Test
    fun historyRoundTrip() {
        val messages = listOf(
            AgentChatMessage("1", "user", "cek pesanan", "panel", 10L),
            AgentChatMessage("2", "agent", "Ada 2 pesanan.", "panel", 11L, toolName = null),
        )
        assertEquals(messages, AgentHistory.decode(AgentHistory.encode(messages)))
    }
}

class CsvTest {

    @Test
    fun commaCsvParses() {
        val rows = Csv.parse("nama,harga,stok\nSepatu,250000,10\nTas,150000,5\n")
        assertEquals(3, rows.size)
        assertEquals(listOf("nama", "harga", "stok"), rows[0])
        assertEquals(listOf("Sepatu", "250000", "10"), rows[1])
    }

    @Test
    fun semicolonDelimiterDetected() {
        // Standard Indonesian Excel export.
        val rows = Csv.parse("nama;harga;stok\nSepatu;250000;10\n")
        assertEquals(Csv.Delimiter.SEMICOLON, Csv.detectDelimiter("nama;harga;stok"))
        assertEquals(listOf("Sepatu", "250000", "10"), rows[1])
    }

    @Test
    fun quotedCommasDoNotSplit() {
        val rows = Csv.parse("nama,catatan\n\"Sepatu, lari\",\"bagus, ringan\"\n")
        assertEquals(listOf("Sepatu, lari", "bagus, ringan"), rows[1])
    }

    @Test
    fun summarizeCapsRows() {
        val text = buildString {
            append("a,b\n")
            repeat(25) { append("x$it,y$it\n") }
        }
        val summary = Csv.summarize(Csv.parse(text))
        assertTrue(summary.contains("25 baris data"))
        assertTrue(summary.contains("5 baris lagi"))
    }
}
