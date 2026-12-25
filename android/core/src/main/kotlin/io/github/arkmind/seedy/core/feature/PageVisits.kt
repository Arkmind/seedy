package io.github.arkmind.seedy.core.feature

/**
 * Whether a page coming on screen should load again. Not the first time, as its load has just run, unless it was made
 * well before (the TV's menu starts a place's page while it rests on it).
 */
internal class PageVisits(private val freshSeconds: Int = 3, private val now: () -> Long = System::nanoTime) {
    private val made = now()
    private var shown = false

    fun loadAgain(): Boolean = (shown || now() - made > freshSeconds * 1_000_000_000L).also { shown = true }

    /** Only for that first time: a page that keeps what it had, and its place in it, when it's back on screen. */
    fun lateStart(): Boolean = !shown && loadAgain()
}
