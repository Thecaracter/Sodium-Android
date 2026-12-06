package id.sodium.android.webview

import id.sodium.android.model.DownloadJson
import id.sodium.android.model.DownloadRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

class InAppDownloadTest {

    // --- File name sanitising (no path traversal, no duplicates) ---

    @Test
    fun sanitiseStripsTraversal() {
        assertEquals("etc_passwd", InAppDownload.sanitiseFileName("../../etc/passwd"))
        assertEquals("unduhan", InAppDownload.sanitiseFileName(".."))
        assertEquals("unduhan", InAppDownload.sanitiseFileName("   "))
        assertEquals("file.pdf", InAppDownload.sanitiseFileName("file.pdf"))
        assertEquals("a_b_c.txt", InAppDownload.sanitiseFileName("a/b\\c.txt"))
        assertTrue(InAppDownload.sanitiseFileName("x".repeat(200)).length <= 100)
        // Never leaves a ".." fragment that could confuse a viewer.
        assertFalse(InAppDownload.sanitiseFileName("../../etc/passwd").contains(".."))
    }

    @Test
    fun fileNameFromContentDisposition() {
        assertEquals(
            "laporan akhir.pdf",
            InAppDownload.fileNameFromContentDisposition(
                "attachment; filename=\"laporan akhir.pdf\"",
                "https://example.com/dl?id=1",
                "application/pdf",
            ),
        )
        assertEquals(
            "foto liburan.jpg",
            InAppDownload.fileNameFromContentDisposition(
                "attachment; filename*=UTF-8''foto%20liburan.jpg",
                "https://example.com/dl",
                null,
            ),
        )
        assertEquals(
            "dokumen.pdf",
            InAppDownload.fileNameFromContentDisposition(
                null,
                "https://example.com/files/dokumen.pdf?token=abc",
                null,
            ),
        )
        assertEquals(
            "dl.pdf",
            InAppDownload.fileNameFromContentDisposition(null, "https://example.com/dl", "application/pdf"),
        )
        assertEquals(
            "dl",
            InAppDownload.fileNameFromContentDisposition(null, "https://example.com/dl", null),
        )
    }

    @Test
    fun resolveUniqueFileNeverOverwrites() {
        val dir = createTempDir("sodium-dl-test")
        try {
            File(dir, "a.pdf").writeText("lama")
            assertEquals("a (2).pdf", InAppDownload.resolveUniqueFile(dir, "a.pdf").name)
            File(dir, "a (2).pdf").writeText("lama2")
            assertEquals("a (3).pdf", InAppDownload.resolveUniqueFile(dir, "a.pdf").name)
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- Headers: cookies + UA keep the session ---

    @Test
    fun buildHeadersCarriesSession() {
        val headers = InAppDownload.buildHeaders(
            DownloadRequest(
                url = "https://web.whatsapp.com/file",
                userAgent = "Mozilla/5.0 Chrome/126",
                cookie = "wa=abc; sid=123",
                referer = "https://web.whatsapp.com/",
                mimeType = "application/pdf",
                contentLength = -1,
                suggestedName = "f.pdf",
            ),
        )
        assertEquals("Mozilla/5.0 Chrome/126", headers["User-Agent"])
        assertEquals("wa=abc; sid=123", headers["Cookie"])
        assertEquals("https://web.whatsapp.com/", headers["Referer"])
        val noCookie = InAppDownload.buildHeaders(
            DownloadRequest("https://example.com/f", "UA", null, null, null, -1, "f"),
        )
        assertNull(noCookie["Cookie"])
    }

    // --- Redirects: same host / subdomain only, https only ---

    @Test
    fun redirectHostCheck() {
        assertTrue(
            InAppDownload.isAllowedRedirect(
                "https://example.com/a",
                "https://example.com/b",
            ),
        )
        assertTrue(
            InAppDownload.isAllowedRedirect(
                "https://example.com/a",
                "https://cdn.example.com/b",
            ),
        )
        assertTrue(
            InAppDownload.isAllowedRedirect("https://example.com/a", "/b"),
        )
        // Suffix hole: evil-example.com is NOT example.com.
        assertFalse(
            InAppDownload.isAllowedRedirect(
                "https://example.com/a",
                "https://evil-example.com/b",
            ),
        )
        assertFalse(
            InAppDownload.isAllowedRedirect(
                "https://example.com/a",
                "https://other.org/b",
            ),
        )
        // Downgrade to http is rejected.
        assertFalse(
            InAppDownload.isAllowedRedirect(
                "https://example.com/a",
                "http://example.com/b",
            ),
        )
    }

    // --- Progress ---

    @Test
    fun progressFraction() {
        assertEquals(0.5f, InAppDownload.progressFraction(50, 100)!!, 0.001f)
        assertEquals(1f, InAppDownload.progressFraction(100, 100)!!, 0.001f)
        assertNull(InAppDownload.progressFraction(10, -1))
        assertNull(InAppDownload.progressFraction(10, 0))
    }

    // --- Cleanup: 12-hour lifetime, delete-after-use, record kept ---

    @Test
    fun cleanupExpiryIs12Hours() {
        val now = 1_700_000_000_000L
        val twelveHours = DownloadCleanup.MAX_AGE_MS
        assertEquals(12L * 60L * 60L * 1000L, twelveHours)
        assertFalse(DownloadCleanup.isExpired(now - twelveHours + 1, now))
        assertTrue(DownloadCleanup.isExpired(now - twelveHours, now))
        assertTrue(DownloadCleanup.isExpired(now - twelveHours - 1, now))
        assertFalse(DownloadCleanup.isExpired(0L, now))
    }

    @Test
    fun cleanupShouldDelete() {
        val now = 1_700_000_000_000L
        val fresh = now - 60_000L
        val old = now - DownloadCleanup.MAX_AGE_MS - 1
        // Opened + auto-delete ON: delete even when fresh.
        assertTrue(DownloadCleanup.shouldDelete(fresh, true, true, now))
        // Not opened, fresh: keep.
        assertFalse(DownloadCleanup.shouldDelete(fresh, false, true, now))
        // Not opened, but older than 12 hours: delete.
        assertTrue(DownloadCleanup.shouldDelete(old, false, true, now))
        // No file on disk: nothing to delete.
        assertFalse(DownloadCleanup.shouldDelete(old, true, false, now))
    }

    @Test
    fun cleanupCachedBytesCountsOnlyFilesOnDisk() {
        val records = listOf(
            DownloadRecord("1", "a.pdf", "https://x/a", 1, "Selesai", sizeBytes = 100, localPath = "/c/a.pdf"),
            DownloadRecord("2", "b.pdf", "https://x/b", 1, "Selesai", sizeBytes = 200, localPath = null),
            DownloadRecord("3", "c.pdf", "https://x/c", 1, "Dihapus", sizeBytes = 300, localPath = null),
            DownloadRecord("4", "d.pdf", "https://x/d", 1, "Mengunduh", sizeBytes = 400, localPath = "/c/d.pdf"),
        )
        assertEquals(100L, DownloadCleanup.cachedBytes(records))
    }

    @Test
    fun deleteKeepsRecordForRedownload() {
        val record = DownloadRecord(
            id = "r1",
            fileName = "a.pdf",
            url = "https://example.com/a.pdf",
            timeMs = 1_700_000_000_000L,
            status = "Selesai",
            sizeBytes = 10,
            localPath = "/cache/downloads/a.pdf",
        )
        // What "Hapus" does: the file goes, the record stays (status
        // "Dihapus") so "Unduh lagi" can fetch it again from the URL.
        val deleted = record.copy(status = "Dihapus", localPath = null, downloadedBytes = 0L)
        val roundTripped = DownloadJson.decode(DownloadJson.encode(listOf(deleted))).single()
        assertEquals("Dihapus", roundTripped.status)
        assertNull(roundTripped.localPath)
        assertEquals("https://example.com/a.pdf", roundTripped.url)
        assertEquals("a.pdf", roundTripped.fileName)
    }

    @Test
    fun downloadJsonKeepsDeleteAfterUseFlag() {
        val record = DownloadRecord(
            "r1", "a.pdf", "https://x/a", 1, "Selesai",
            localPath = "/c/a.pdf", deleteAfterUse = true,
        )
        val decoded = DownloadJson.decode(DownloadJson.encode(listOf(record))).single()
        assertTrue(decoded.deleteAfterUse)
        assertEquals("/c/a.pdf", decoded.localPath)
    }

    // --- Streaming download (fake connection, no network) ---

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val body: ByteArray,
        private val location: String? = null,
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Location", ignoreCase = true)) location else super.getHeaderField(name)
        override fun getInputStream(): ByteArrayInputStream = ByteArrayInputStream(body)
        override fun getContentLengthLong(): Long = body.size.toLong()
    }

    private fun request(url: String = "https://example.com/f.pdf") = DownloadRequest(
        url = url,
        userAgent = "UA",
        cookie = "c=1",
        referer = null,
        mimeType = "application/pdf",
        contentLength = -1,
        suggestedName = "f.pdf",
    )

    @Test
    fun downloadStreamsToFileWithoutLoadingAllInMemory() {
        val dir = createTempDir("sodium-dl-test")
        try {
            val body = ByteArray(100_000) { (it % 251).toByte() }
            var progressCalls = 0
            val outcome = InAppDownload.download(
                request(),
                dir,
                onProgress = { _, _ -> progressCalls++ },
                openConnection = { FakeConnection(it, 200, body) },
            )
            assertTrue(outcome is DownloadOutcome.Success)
            val file = (outcome as DownloadOutcome.Success).file
            assertEquals(100_000L, outcome.bytes)
            assertEquals(100_000, file.length().toInt())
            assertTrue(progressCalls > 1)
            assertFalse(File(dir, "f.pdf.part").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadHttpErrorIsFailedNotSuccess() {
        val dir = createTempDir("sodium-dl-test")
        try {
            val outcome = InAppDownload.download(
                request(),
                dir,
                openConnection = { FakeConnection(it, 404, "not found".toByteArray()) },
            )
            assertTrue(outcome is DownloadOutcome.Failed)
            assertFalse(File(dir, "f.pdf").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadEvilRedirectIsRejected() {
        val dir = createTempDir("sodium-dl-test")
        try {
            val outcome = InAppDownload.download(
                request(),
                dir,
                openConnection = {
                    FakeConnection(it, 302, ByteArray(0), "https://evil-example.com/f.pdf")
                },
            )
            assertTrue(outcome is DownloadOutcome.Failed)
            assertFalse(File(dir, "f.pdf").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadCancelDeletesPartialFile() {
        val dir = createTempDir("sodium-dl-test")
        try {
            val body = ByteArray(200_000) { 7 }
            val cancelled = AtomicBoolean(false)
            val outcome = InAppDownload.download(
                request(),
                dir,
                onProgress = { _, _ -> cancelled.set(true) },
                isCancelled = { cancelled.get() },
                openConnection = { FakeConnection(it, 200, body) },
            )
            assertEquals(DownloadOutcome.Cancelled, outcome)
            assertFalse(File(dir, "f.pdf").exists())
            assertFalse(File(dir, "f.pdf.part").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
