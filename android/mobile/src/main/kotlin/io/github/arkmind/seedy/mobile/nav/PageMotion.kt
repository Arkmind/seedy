package io.github.arkmind.seedy.mobile.nav

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigationevent.NavigationEvent
import io.github.arkmind.seedy.ui.components.LocalOverlayHost
import io.github.arkmind.seedy.ui.components.OverlayHost
import io.github.arkmind.seedy.ui.theme.SeedyColors

/*
 * How the phone moves between pages. A page opened slides in from the right over the one it came from, which drifts
 * a quarter of the way left and dims; Back plays it the other way. A back swipe drags the page along with the finger
 * (to the right from the left edge, to the left from the right edge), the page under it coming up from the dim; let
 * go and it finishes or settles back. The tab bar (and the mini player over it) stay put between two pages that both
 * have it ([stayPut]).
 */

private const val PageMs = 380
// Material's emphasized curve, near enough: a quick start, a long soft landing.
private val PageEase: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private const val Dim = .55f

private fun <T> page(easing: Easing): FiniteAnimationSpec<T> = tween(PageMs, easing = easing)

private fun push(): ContentTransform = ContentTransform(
    slideInHorizontally(page<IntOffset>(PageEase)) { it },
    slideOutHorizontally(page<IntOffset>(PageEase)) { -it / 4 } + fadeOut(page(PageEase), targetAlpha = Dim),
)

/** Back: the page slides off to the right ([fromRight]: off to the left, for a swipe from the right edge). */
private fun pop(easing: Easing, fromRight: Boolean = false): ContentTransform {
    val side = if (fromRight) -1 else 1
    return ContentTransform(
        slideInHorizontally(page<IntOffset>(easing)) { -side * it / 4 } + fadeIn(page(easing), initialAlpha = Dim),
        slideOutHorizontally(page<IntOffset>(easing)) { side * it },
    )
}

/** The shared tab bar's room for [stayPut] (null outside the phone's page stacks). */
@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalPageShare = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * Keeps this in place while the page moves, when the next page has the same [key] (the tab bar, the mini player):
 * two pages that both have the tab bar slide over and under it, not with it.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.stayPut(key: String): Modifier {
    val share = LocalPageShare.current ?: return this
    val scope = LocalNavAnimatedContentScope.current
    return with(share) { this@stayPut.sharedElement(rememberSharedContentState(key), scope) }
}

/**
 * The phone's page stack: [NavDisplay] with the moves above, each page on the app's background with a soft shadow on
 * its edges (seen only while it slides over another), and a place for its sheets ([OverlayHost]) when it doesn't make
 * its own.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun <T : Any> PhonePages(backStack: List<T>, onBack: () -> Unit, entryProvider: (T) -> NavEntry<T>) {
    val pageFrame = remember { NavEntryDecorator<T> { entry -> PageFrame { entry.Content() } } }
    SharedTransitionLayout {
        CompositionLocalProvider(LocalPageShare provides this) {
            NavDisplay(
                backStack = backStack,
                onBack = onBack,
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), pageFrame),
                sharedTransitionScope = this,
                transitionSpec = { push() },
                popTransitionSpec = { pop(PageEase) },
                // The swipe's progress seeks it: linear, so the page stays under the finger.
                predictivePopTransitionSpec = { edge -> pop(LinearEasing, fromRight = edge == NavigationEvent.EDGE_RIGHT) },
                entryProvider = entryProvider,
            )
        }
    }
}

private val Shadow = 24.dp

@Composable
private fun PageFrame(content: @Composable () -> Unit) {
    val overlay = remember { OverlayHost() }
    Box(
        Modifier.fillMaxSize()
            .drawBehind {
                val w = Shadow.toPx()
                val dark = Color.Black.copy(alpha = .32f)
                drawRect(Brush.horizontalGradient(listOf(Color.Transparent, dark), startX = -w, endX = 0f), Offset(-w, 0f), Size(w, size.height))
                drawRect(Brush.horizontalGradient(listOf(dark, Color.Transparent), startX = size.width, endX = size.width + w), Offset(size.width, 0f), Size(w, size.height))
            }
            .background(SeedyColors.Bg),
    ) {
        CompositionLocalProvider(LocalOverlayHost provides overlay, content = content)
        overlay.content?.invoke()
    }
}
