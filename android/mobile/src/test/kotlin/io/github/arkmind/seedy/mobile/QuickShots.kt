package io.github.arkmind.seedy.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.arkmind.seedy.core.feature.HomeViewModel
import io.github.arkmind.seedy.core.seedy.HomeRow
import io.github.arkmind.seedy.mobile.home.AccountActions
import io.github.arkmind.seedy.mobile.home.HomeScreen
import io.github.arkmind.seedy.mobile.manage.QuickEntry
import io.github.arkmind.seedy.mobile.manage.QuickSheet
import io.github.arkmind.seedy.mobile.parts.Tab
import io.github.arkmind.seedy.mobile.parts.TabBar
import io.github.arkmind.seedy.mobile.parts.Toast
import io.github.arkmind.seedy.mobile.parts.tabBarHeight
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.ui.icons.AppIcons
import io.github.arkmind.seedy.ui.icons.WebIcons
import io.github.arkmind.seedy.ui.theme.LocalViewer
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.SeedyTheme
import io.github.arkmind.seedy.ui.theme.Viewer
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** Board WatchlistAdd's phone panels: a title's quick sheet (long press) and the Undo note once it's on the watchlist. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h844dp-mdpi", sdk = [35])
class QuickShots {
    @get:Rule val compose = createComposeRule()

    private val halcyon = BaseItemDto(
        id = UUID.nameUUIDFromBytes("Halcyon".toByteArray()), type = BaseItemKind.MOVIE, name = "Halcyon", productionYear = 2026,
        runTimeTicks = 101L * 60 * 10_000_000,
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        val state = HomeViewModel.State(
            loading = false,
            featured = emptyList(),
            hasHero = false,
            rows = listOf(
                HomeViewModel.Row(HomeRow("continue", "continue"), "Continue watching", listOf(Samples.thePass, Samples.paperLanterns, Samples.glassHarbor)),
                HomeViewModel.Row(HomeRow("latest", "latest"), "Latest movies", listOf(halcyon, Samples.paperLanterns)),
            ),
        )
        compose.setContent {
            SeedyTheme {
                CompositionLocalProvider(LocalViewer provides Viewer(name = "Arky")) {
                    val overlay = remember { OverlayHost() }
                    CompositionLocalProvider(LocalOverlayHost provides overlay) {
                        Box(Modifier.fillMaxSize().background(SeedyColors.Bg)) {
                            HomeScreen(state, AccountActions({}, {}), onOpen = {}, onPlay = {}, onSearch = {}, onSeeAll = {}, bottomPadding = tabBarHeight())
                            TabBar(BoardTabs, Tab.Home, {}, Modifier.align(Alignment.BottomCenter))
                            content()
                            overlay.content?.invoke()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun quickSheet() = shot("AndroidQuickSheet") {
        QuickSheet(
            halcyon,
            listOf(
                QuickEntry(WebIcons.Bookmark, "Add to watchlist", lead = true, stroke = 2.1f) {},
                QuickEntry(WebIcons.Check, "Mark as watched", stroke = 2.4f) {},
                QuickEntry(WebIcons.Heart, "Add to favorites") {},
                QuickEntry(WebIcons.PlaylistPlay, "Add to a playlist") {},
            ),
            {},
        )
    }

    /** Continue watching keeps its own line at the end; the watchlist line acts on the episode's show. */
    @Test
    fun quickSheetContinue() = shot("AndroidQuickSheetContinue") {
        QuickSheet(
            Samples.thePass,
            listOf(
                QuickEntry(AppIcons.BookmarkFilled, "Remove from watchlist", lead = true, stroke = 2.1f) {},
                QuickEntry(WebIcons.Check, "Mark as watched", stroke = 2.4f) {},
                QuickEntry(WebIcons.Heart, "Add to favorites") {},
                QuickEntry(WebIcons.PlaylistPlay, "Add to a playlist") {},
                QuickEntry(WebIcons.Close, "Remove from Continue watching", "Starts from the beginning next time") {},
            ),
            {},
        )
    }

    @Test
    fun undo() = shot("AndroidWatchlistUndo") {
        Box(Modifier.fillMaxSize()) {
            Toast(
                "Halcyon is on your watchlist", {}, Modifier.align(Alignment.BottomCenter).padding(bottom = tabBarHeight()),
                icon = AppIcons.BookmarkFilled, action = "Undo",
            )
        }
    }
}
