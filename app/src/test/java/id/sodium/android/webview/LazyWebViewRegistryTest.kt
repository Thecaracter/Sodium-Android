package id.sodium.android.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the pure-Kotlin lazy WebView lifecycle decisions (v0.2.0
 * Fase 1). No Android imports here: the registry holds the decisions,
 * [WebViewManager] applies them to real WebViews.
 */
class LazyWebViewRegistryTest {

    @Test
    fun requestCreatesOnlyOnce() {
        val registry = LazyWebViewRegistry()
        assertTrue(registry.request("whatsapp", 100L))
        assertFalse(registry.request("whatsapp", 200L))
        assertEquals(setOf("whatsapp"), registry.createdIds)
    }

    @Test
    fun activatePausesPreviousAndResumesNew() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)

        assertEquals(emptySet<String>(), registry.activate("whatsapp", 300L))
        assertEquals("whatsapp", registry.activeId)
        assertFalse(registry.isPaused("whatsapp"))

        assertEquals(setOf("whatsapp"), registry.activate("telegram", 400L))
        assertEquals("telegram", registry.activeId)
        assertTrue(registry.isPaused("whatsapp"))
        assertFalse(registry.isPaused("telegram"))
    }

    @Test
    fun activateSameServiceIsNoop() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.activate("whatsapp", 200L)
        assertEquals(emptySet<String>(), registry.activate("whatsapp", 300L))
        assertFalse(registry.isPaused("whatsapp"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun activateUncreatedThrows() {
        LazyWebViewRegistry().activate("whatsapp", 100L)
    }

    @Test
    fun pauseAllAndResumeActive() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)
        registry.activate("whatsapp", 300L)

        assertEquals(setOf("whatsapp"), registry.pauseAll())
        assertTrue(registry.isPaused("whatsapp"))
        assertTrue(registry.isPaused("telegram"))

        assertEquals("whatsapp", registry.resumeActive())
        assertFalse(registry.isPaused("whatsapp"))
        // The inactive one stays paused: only the active WebView resumes.
        assertTrue(registry.isPaused("telegram"))
    }

    @Test
    fun resumeActiveWithNoActiveReturnsNull() {
        assertNull(LazyWebViewRegistry().resumeActive())
    }

    @Test
    fun evictCandidatesEmptyBelowModerate() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)
        registry.activate("whatsapp", 300L)
        // TRIM_MEMORY_BACKGROUND = 40, below MODERATE (60).
        assertEquals(emptyList<String>(), registry.evictCandidates(40))
        assertEquals(emptyList<String>(), registry.evictCandidates(59))
    }

    @Test
    fun evictCandidatesNeverIncludeActive() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.activate("whatsapp", 200L)
        assertEquals(emptyList<String>(), registry.evictCandidates(60))
    }

    @Test
    fun evictCandidatesOldestUnusedFirst() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)
        registry.request("x", 300L)
        registry.activate("whatsapp", 400L)
        // Re-using telegram makes it newer than x.
        registry.request("telegram", 500L)
        // TRIM_MEMORY_MODERATE = 60.
        assertEquals(listOf("x", "telegram"), registry.evictCandidates(60))
        // TRIM_MEMORY_COMPLETE = 80 also evicts.
        assertEquals(listOf("x", "telegram"), registry.evictCandidates(80))
    }

    @Test
    fun removeForgetsServiceAndClearsActive() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)
        registry.activate("whatsapp", 300L)
        registry.remove("whatsapp")
        assertEquals(setOf("telegram"), registry.createdIds)
        assertNull(registry.activeId)
        assertFalse(registry.isCreated("whatsapp"))
        // Requesting again after removal creates it anew.
        assertTrue(registry.request("whatsapp", 400L))
    }

    @Test
    fun evictCandidatesNeverIncludePinned() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.request("telegram", 200L)
        registry.request("x", 300L)
        registry.activate("whatsapp", 400L)
        // telegram is pinned: only x may be evicted.
        assertEquals(listOf("x"), registry.evictCandidates(60, setOf("telegram")))
        assertEquals(emptyList<String>(), registry.evictCandidates(60, setOf("telegram", "x")))
    }

    @Test
    fun clearResetsEverything() {
        val registry = LazyWebViewRegistry()
        registry.request("whatsapp", 100L)
        registry.activate("whatsapp", 200L)
        registry.clear()
        assertEquals(emptySet<String>(), registry.createdIds)
        assertNull(registry.activeId)
        assertFalse(registry.isPaused("whatsapp"))
    }
}
