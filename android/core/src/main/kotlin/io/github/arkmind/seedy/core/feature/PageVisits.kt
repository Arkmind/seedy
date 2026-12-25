package io.github.arkmind.seedy.core.feature

/**
 * Whether a page coming on screen should load again. Not the first time, as its load has just run, unless it was made
 * well before (the TV's menu starts a place's page while it rests on it).
 */
internal class PageVisits(private val now: () -> Long = System::nanoTime) {
    private val made = now()
    private var shown = false

    fun loadAgain(): Boolean = (shown || now() - made > FreshNs).also { shown = true }

    private companion object {
        const val FreshNs = 15_000_000_000L
    }
}
