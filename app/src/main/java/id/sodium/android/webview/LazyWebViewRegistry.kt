package id.sodium.android.webview

/**
 * Pure-Kotlin state machine for lazy WebView lifecycle (v0.2.0 Fase 1).
 *
 * This class holds every lazy / pause / eviction decision and nothing else:
 * it has no Android imports, so it is unit-testable on the JVM without
 * Robolectric. [WebViewManager] owns the actual [android.webkit.WebView]
 * objects and applies the decisions made here.
 *
 * Semantics (plan §5):
 * - A service's WebView is created only when first requested. Creation is
 *   delayed, not repeated: once created, a WebView stays alive across
 *   service switches, so login sessions survive switching.
 * - Only the active WebView runs. Activating a service pauses the
 *   previously active one; pausing never destroys anything.
 * - Eviction happens only under memory pressure, oldest-unused inactive
 *   WebView first — never the active one, never on a timer.
 */
class LazyWebViewRegistry {

    private val created = linkedSetOf<String>()

    /** Last time each created WebView was requested or activated (ms). */
    private val lastUsedMs = linkedMapOf<String, Long>()

    private val paused = mutableSetOf<String>()

    /**
     * Ids that have been active at least once. A WebView counts as
     * "running" only after its first activation: merely creating it
     * (request without activate) never resumes it, so [pauseAll] must
     * not report it as newly paused.
     */
    private val everActive = mutableSetOf<String>()

    var activeId: String? = null
        private set

    val createdIds: Set<String>
        get() = created.toSet()

    fun isCreated(id: String): Boolean = created.contains(id)

    fun isPaused(id: String): Boolean = paused.contains(id)

    /**
     * Records a request for [id].
     *
     * @return true when this is the first request for [id] — the caller
     * must create the WebView. False when it already exists.
     */
    fun request(id: String, nowMs: Long): Boolean {
        val isNew = created.add(id)
        lastUsedMs[id] = nowMs
        return isNew
    }

    /**
     * Marks [id] as the active WebView.
     *
     * @return the ids that became paused as a result (the previously active
     * id, if any, different from [id], and not already paused). The caller
     * applies `onPause()` to those and `onResume()` to [id].
     * @throws IllegalArgumentException when [id] was never requested.
     */
    fun activate(id: String, nowMs: Long): Set<String> {
        require(created.contains(id)) { "activate() called for uncreated WebView: $id" }
        val newlyPaused = mutableSetOf<String>()
        val previous = activeId
        if (previous != null && previous != id && previous !in paused) {
            paused.add(previous)
            newlyPaused.add(previous)
        }
        activeId = id
        everActive.add(id)
        paused.remove(id)
        lastUsedMs[id] = nowMs
        return newlyPaused
    }

    /**
     * Pauses every created WebView.
     *
     * @return the ids that became paused as a result (i.e. the ones that
     * were running before this call: active at least once and not already
     * paused). A merely-created, never-activated WebView is still marked
     * paused — it must stay frozen — but it never ran, so it is not
     * reported as newly paused.
     */
    fun pauseAll(): Set<String> {
        val newlyPaused = created.filter { it in everActive && it !in paused }.toSet()
        paused.addAll(created)
        return newlyPaused
    }

    /**
     * Resumes the active WebView after a [pauseAll].
     *
     * @return the resumed id, or null when there is no active WebView.
     */
    fun resumeActive(): String? {
        val id = activeId ?: return null
        paused.remove(id)
        return id
    }

    /** Forgets all state for [id] (called when its WebView is destroyed). */
    fun remove(id: String) {
        created.remove(id)
        lastUsedMs.remove(id)
        paused.remove(id)
        everActive.remove(id)
        if (activeId == id) activeId = null
    }

    /** Forgets all state (called when every WebView is destroyed). */
    fun clear() {
        created.clear()
        lastUsedMs.clear()
        paused.clear()
        everActive.clear()
        activeId = null
    }

    /**
     * Ids to evict under memory pressure, oldest-unused inactive first.
     *
     * Empty unless [trimLevel] is at least [TRIM_MEMORY_MODERATE] (the
     * `ComponentCallbacks2.TRIM_MEMORY_MODERATE` value, duplicated here so
     * this class stays free of Android imports). The active WebView is
     * never a candidate, and neither is any id in [protectedIds] —
     * pinned services stay alive for notifications (desktop rule).
     */
    fun evictCandidates(trimLevel: Int, protectedIds: Set<String> = emptySet()): List<String> {
        if (trimLevel < TRIM_MEMORY_MODERATE) return emptyList()
        return lastUsedMs.keys
            .filter { it != activeId && it !in protectedIds }
            .sortedBy { lastUsedMs[it] ?: 0L }
    }

    companion object {
        /** Mirrors `ComponentCallbacks2.TRIM_MEMORY_MODERATE`. */
        const val TRIM_MEMORY_MODERATE = 60
    }
}
