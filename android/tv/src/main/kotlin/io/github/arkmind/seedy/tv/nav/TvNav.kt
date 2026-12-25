package io.github.arkmind.seedy.tv.nav

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

/** The pages the TV app opens over its rail places. */
sealed interface TvRoute {
    data class Details(val id: UUID) : TvRoute {
        /** The title as the card that opened it has it: on screen while the server's answer is on its way. */
        var known: BaseItemDto? = null
    }
    data class Library(val id: UUID) : TvRoute {
        /** The library as the page that opened it has it. */
        var known: BaseItemDto? = null
    }
    /** [startTicks] starts there instead of where the person left off (a phone handed it over). */
    data class Player(val id: UUID, val startTicks: Long? = null) : TvRoute {
        /** The title as the page that opened it has it. */
        var known: BaseItemDto? = null
    }
    data object Settings : TvRoute
    /** A title that's on Seerr but not on the server. */
    data class SeerrTitle(val mediaType: String, val tmdbId: Int) : TvRoute
    /** Seedy Wrapped for [year] (board "Seedy Wrapped · TV"). */
    data class Wrapped(val year: Int) : TvRoute
    /** What's saved on this TV, over the page that opened it. */
    data object Downloads : TvRoute
}

/**
 * Between pages: a short fade (Navigation's own takes 700 ms, both pages composed and blended all that time). A page
 * opened fades in over the one it came from, which stays whole beneath it (gone at the end); Back fades it out from
 * over it.
 */
object TvPageMotion {
    private const val Ms = 140
    val open: ContentTransform get() = ContentTransform(fadeIn(tween(Ms)), fadeOut(snap(Ms)))
    val back: ContentTransform get() = ContentTransform(EnterTransition.None, fadeOut(tween(Ms)))
}

/** Moves between pages; every TV screen reaches it through [LocalTvNav]. */
class TvNav(private val stack: SnapshotStateList<Any>) {
    fun go(route: TvRoute) {
        // A player still under other pages makes way for the new one, which stops it.
        if (route is TvRoute.Player) stack.removeAll { it is TvRoute.Player }
        stack.add(route)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Opens a title where it belongs: an episode opens its show, a library or folder its grid, a channel plays. */
    fun open(item: BaseItemDto) = when (item.type) {
        BaseItemKind.EPISODE, BaseItemKind.SEASON -> go(TvRoute.Details(item.seriesId ?: item.id).apply { known = item.takeIf { it.id == id } })
        BaseItemKind.COLLECTION_FOLDER, BaseItemKind.USER_VIEW -> go(TvRoute.Library(item.id).apply { known = item })
        BaseItemKind.FOLDER -> go(TvRoute.Library(item.id))
        BaseItemKind.TV_CHANNEL -> play(item)
        else -> go(TvRoute.Details(item.id).apply { known = item })
    }

    fun play(item: BaseItemDto) = go(TvRoute.Player(item.id).apply { known = item })

    /** Play from the beginning, not where the person left off ("Play again", "Start over"). */
    fun playFromStart(item: BaseItemDto) = go(TvRoute.Player(item.id, startTicks = 0).apply { known = item })
}

val LocalTvNav = staticCompositionLocalOf<TvNav> { error("No TV navigation here") }
