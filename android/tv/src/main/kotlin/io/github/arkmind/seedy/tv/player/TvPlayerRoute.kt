package io.github.arkmind.seedy.tv.player

import io.github.arkmind.seedy.core.remote.ScreenCommand
import io.github.arkmind.seedy.tv.remote.LocalTvScreen
import org.jellyfin.sdk.model.api.PlaystateCommand
import androidx.compose.runtime.rememberUpdatedState
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import android.text.format.DateFormat
import androidx.media3.common.util.UnstableApi
import io.github.arkmind.seedy.player.StyledSubtitlesOverlay
import io.github.arkmind.seedy.player.problemText
import java.time.LocalDateTime
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.ui.compose.ContentFrame
import io.github.arkmind.seedy.core.i18n.t
import io.github.arkmind.seedy.player.PlayerClock
import io.github.arkmind.seedy.player.PlayerViewModel
import io.github.arkmind.seedy.player.StillWatchingStopMs
import io.github.arkmind.seedy.tv.nav.LocalTvNav
import io.github.arkmind.seedy.tv.parts.TvButton
import io.github.arkmind.seedy.tv.parts.bp
import io.github.arkmind.seedy.tv.parts.bsp
import io.github.arkmind.seedy.tv.parts.focusSoon
import io.github.arkmind.seedy.ui.components.VideoSpinner
import io.github.arkmind.seedy.ui.theme.SText
import io.github.arkmind.seedy.ui.theme.SeedyColors
import io.github.arkmind.seedy.ui.theme.currentSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import java.util.UUID

/**
 * Boards "Android TV · Player" and its panels. With the controls hidden, OK brings them back and left and right
 * jump back and forward; the remote's media keys work at any time; Back closes a panel, the Up next card, then the
 * controls, then the player. Skip intro comes up by itself for a few seconds: OK then skips, Back puts it away.
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayerRoute(id: UUID, startTicks: Long? = null, known: BaseItemDto? = null) {
    val session = currentSession()
    val context = LocalContext.current
    val nav = LocalTvNav.current
    val vm = viewModel { PlayerViewModel(context, session, id, startTicks, upNextCard = true, known = known) }
    val player = vm.controller
    val state by player.state.collectAsStateWithLifecycle()
    // Only read by what shows it (the scrubber, the times…): read here, every tick would draw the whole player again.
    val clock = player.clock.collectAsStateWithLifecycle()
    val time = remember(clock) { { clock.value } }
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current

    var controls by remember { mutableStateOf(true) }
    var tool by remember { mutableStateOf<TvTool?>(null) }
    // The tool whose panel is open, so its button gets the remote back when the panel closes.
    var opener by remember { mutableStateOf<TvTool?>(null) }
    var page by remember { mutableStateOf(SettingsPage.Main) }
    var picture by remember { mutableStateOf(PictureSize.Fit) }
    var info by remember { mutableStateOf(false) }
    var touched by remember { mutableIntStateOf(0) }
    var seasonId by remember { mutableStateOf<UUID?>(null) }
    var seasonEpisodes by remember { mutableStateOf<List<BaseItemDto>?>(null) }
    val focus = remember { TvPlayerFocus() }
    val root = remember { FocusRequester() }
    // The Up next card over an episode's credits.
    val upNext = state.upNextShown && state.next != null && state.ask == null && state.problem == null
    val skipAlone = rememberSkipAlone(
        state.skip?.id, state.playing,
        free = !controls && tool == null && !upNext && state.ask == null && !state.endShown && state.problem == null,
    )
    // Left or Right held down since the controls were hidden: it goes on skipping, though they have the focus by now.
    var held by remember { mutableStateOf<Key?>(null) }

    // Videos don't play in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    // Back on a player another one took over from: there's nothing left to play here.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (player.released) nav.back() }
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // Board "Android TV · Screensaver": paused and untouched a while; any key brings the player back.
    var saver by remember { mutableStateOf(false) }
    LaunchedEffect(state.playing, state.wantsPlay, touched, state.problem, state.item?.id) {
        saver = false
        // (Not while it waits for the stream to play on.)
        if (!state.playing && !state.wantsPlay && state.item != null && state.problem == null && !state.live && state.ask == null && !state.endShown) {
            delay(ScreensaverAfterMs)
            saver = true
        }
    }
    // The controls fade after 5 s of playing untouched.
    LaunchedEffect(controls, state.playing, tool, touched) {
        if (controls && state.playing && tool == null) {
            delay(5_000)
            controls = false
        }
    }
    // Where the remote lands: the button whose panel just closed; else Skip when there's something to skip, else
    // Pause; Skip when it's up by itself; the hidden-controls catcher when the controls are away.
    LaunchedEffect(controls, tool, state.ask, state.endShown, upNext, skipAlone.up) {
        when {
            tool != null || state.ask != null || state.endShown || upNext -> Unit
            controls -> {
                val back = opener?.let { focus.tools.getValue(it) }
                opener = null
                if (back == null || !back.focusSoon()) (if (state.skip != null) focus.skip else focus.play).focusSoon()
            }
            skipAlone.up -> focus.skip.focusSoon()
            else -> root.focusSoon()
        }
    }
    LaunchedEffect(state.item?.id) {
        seasonId = state.item?.seasonId
        seasonEpisodes = null
    }
    // "Still watching?" covers the player: no panel stays open under it.
    LaunchedEffect(state.ask, state.endShown) { if (state.ask != null || state.endShown) tool = null }
    // Up next takes the controls' place, and the credits are on their own once it's put away.
    LaunchedEffect(upNext) {
        if (upNext) {
            tool = null
            controls = false
        }
    }
    // "I’m done for now", Back to browse, Back: leaving from the credits counts the title as watched.
    val leave = { player.doneForNow(); nav.back() }
    // Watch credits; once they're over there's nothing left to watch.
    val watchCredits = { if (state.ended) leave() else player.watchCredits() }
    // The video: full screen, or in the end-of-movie tile (a new surface there, so it lays out afresh each time).
    val videoFrame: @Composable () -> Unit = { ContentFrame(player = player.exo, modifier = Modifier.fillMaxSize(), contentScale = picture.scale) }

    BackHandler {
        when {
            saver -> touched++
            state.problem != null -> nav.back()
            state.ask != null || state.endShown -> leave()
            upNext -> watchCredits()
            // A settings page goes back to the settings list; Chapters opened from its own button just closes.
            tool == TvTool.Settings && page != SettingsPage.Main -> page = SettingsPage.Main
            tool != null -> tool = null
            // Settings · Remote › "Back button closes the player".
            controls && !player.settings.backClosesPlayer -> controls = false
            skipAlone.up && !player.settings.backClosesPlayer -> skipAlone.putAway()
            else -> nav.back()
        }
    }

    // A phone controlling the TV: play, pause, seek, the next episode and the tracks.
    val screen = LocalTvScreen.current
    val remote = rememberUpdatedState<(ScreenCommand) -> Unit> { c ->
        touched++
        player.touched()
        when (c) {
            is ScreenCommand.Playback -> when (c.command) {
                PlaystateCommand.PAUSE -> if (state.playing) player.playPause()
                PlaystateCommand.UNPAUSE -> if (!state.playing) player.playPause()
                PlaystateCommand.PLAY_PAUSE -> player.playPause()
                PlaystateCommand.STOP -> leave()
                PlaystateCommand.SEEK -> c.seekTicks?.let { player.seekTo(it / 10_000) }
                PlaystateCommand.NEXT_TRACK -> player.playNext()
                PlaystateCommand.PREVIOUS_TRACK -> player.seekTo(0)
                PlaystateCommand.FAST_FORWARD -> player.seekBy(player.seekForwardSeconds * 1000L)
                PlaystateCommand.REWIND -> player.seekBy(-player.seekBackSeconds * 1000L)
            }
            is ScreenCommand.Audio -> player.selectAudio(c.index)
            is ScreenCommand.Subtitle -> player.selectSubtitle(c.index)
            else -> Unit
        }
    }
    DisposableEffect(screen) {
        val handler: (ScreenCommand) -> Unit = { remote.value(it) }
        screen?.player = handler
        onDispose { if (screen?.player === handler) screen.player = null }
    }

    val subtitleSize = when (session.seedy?.prefs?.subtitles?.size) {
        "S" -> 32.bsp
        "L" -> 48.bsp
        "XL" -> 56.bsp
        else -> 40.bsp
    }

    Box(
        Modifier.fillMaxSize()
            .onPreviewKeyEvent { e ->
                // Any key says someone is there ("Are you still watching?").
                if (e.type == KeyEventType.KeyDown) player.touched()
                if (saver) {
                    // The key only wakes the player up (its key-up is swallowed too).
                    if (e.type == KeyEventType.KeyDown) touched++
                    return@onPreviewKeyEvent true
                }
                // "Still watching?" and the end of a movie take the remote: their buttons and Back.
                if (state.ask != null || state.endShown) return@onPreviewKeyEvent false
                val skip = when (e.key) {
                    Key.DirectionLeft -> -player.seekBackSeconds * 1000L
                    Key.DirectionRight -> player.seekForwardSeconds * 1000L
                    else -> 0L
                }
                if (e.type != KeyEventType.KeyDown) {
                    if (e.key == held) held = null
                    return@onPreviewKeyEvent false
                }
                touched++
                if (e.key == held && e.nativeKeyEvent.repeatCount > 0) {
                    player.seekBy(skip)
                    return@onPreviewKeyEvent true
                }
                held = null
                when (e.key) {
                    Key.MediaPlayPause -> { player.playPause(); return@onPreviewKeyEvent true }
                    Key.MediaPlay -> { if (!state.playing) player.playPause(); return@onPreviewKeyEvent true }
                    Key.MediaPause -> { if (state.playing) player.playPause(); return@onPreviewKeyEvent true }
                    Key.MediaFastForward -> { player.seekBy(player.seekForwardSeconds * 1000L); return@onPreviewKeyEvent true }
                    Key.MediaRewind -> { player.seekBy(-player.seekBackSeconds * 1000L); return@onPreviewKeyEvent true }
                    Key.MediaNext -> { player.playNext(); return@onPreviewKeyEvent true }
                }
                // Up next: its buttons and Back.
                if (upNext) return@onPreviewKeyEvent false
                // Menu (the phone remote's Options): the player's settings.
                if (e.key == Key.Menu && tool == null) {
                    page = SettingsPage.Main
                    opener = TvTool.Settings
                    tool = TvTool.Settings
                    return@onPreviewKeyEvent true
                }
                if (controls || tool != null) return@onPreviewKeyEvent false
                // Skip by itself has the remote: OK is for it.
                if (skipAlone.up && (e.key == Key.DirectionCenter || e.key == Key.Enter)) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionCenter, Key.Enter, Key.DirectionUp, Key.DirectionDown -> controls = true
                    Key.DirectionLeft, Key.DirectionRight -> { player.seekBy(skip); held = e.key; controls = true }
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusRequester(root)
            .focusable(),
    ) {
        TvPlayerScreen(
            state = state,
            time = time,
            controls = controls && tool == null && state.problem == null && state.ask == null && !state.endShown && !upNext,
            seekBack = player.seekBackSeconds,
            seekForward = player.seekForwardSeconds,
            subtitleSize = subtitleSize,
            look = player.subtitleLook(),
            panelOpen = tool != null,
            cardUp = upNext,
            skipAlone = skipAlone.up,
            focus = focus,
            actions = TvPlayerActions(
                onPlayPause = player::playPause,
                onSeekBy = player::seekBy,
                onSkip = {
                    player.skip()
                    if (skipAlone.up) skipAlone.putAway() else scope.launch { focus.play.focusSoon() }
                },
                onNext = player::playNext,
                onTool = { t ->
                    page = if (t == TvTool.Chapters) SettingsPage.Chapters else SettingsPage.Main
                    // The episodes open on the playing one's season, whichever was looked at last time.
                    if (t == TvTool.Episodes) {
                        seasonId = state.item?.seasonId
                        seasonEpisodes = null
                    }
                    opener = t
                    tool = t
                },
                onActivity = { touched++ },
            ),
            video = { if (!state.endShown) videoFrame() },
            styledSubtitles = { clear ->
                state.styled?.takeIf { !state.endShown }?.let { subs ->
                    StyledSubtitlesOverlay(subs, player.exo, state.subtitleOffsetMs, clear, scale = picture.scale)
                }
            },
            panel = {
                when (tool) {
                    TvTool.Subtitles, TvTool.Audio -> TvTracksPanel(
                        state = state,
                        startOnAudio = tool == TvTool.Audio,
                        onAudio = player::selectAudio,
                        onSubtitle = player::selectSubtitle,
                        onOffset = player::setSubtitleOffset,
                    )
                    TvTool.Episodes -> TvEpisodesPanel(
                        state = state,
                        time = time,
                        seasonId = seasonId,
                        episodes = seasonEpisodes ?: state.episodes,
                        onSeason = { s ->
                            seasonId = s.id
                            scope.launch {
                                val list = player.season(s.id)
                                // Unless another season was picked, or the panel reopened, while it loaded.
                                if (seasonId == s.id) seasonEpisodes = list
                            }
                        },
                        onEpisode = { e -> tool = null; player.play(e) },
                    )
                    TvTool.Settings, TvTool.Chapters -> TvSettingsPanel(
                        state = state,
                        time = time,
                        page = page,
                        picture = picture,
                        info = info,
                        onPage = { page = it },
                        onQuality = { player.setQuality(it); page = SettingsPage.Main },
                        onSpeed = { player.setSpeed(it); page = SettingsPage.Main },
                        onPicture = { picture = it; page = SettingsPage.Main },
                        onChapter = { player.seekTo(it); tool = null },
                        onInfo = { info = it },
                    )
                    null -> if (info && controls) TvPlaybackInfo(state, time)
                }
            },
        )
        // The picture held up (opening, the stream running dry, reconnecting): the web player's spinner, so a frozen
        // frame doesn't pass for a pause.
        if (state.waiting && tool == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { VideoSpinner(64.bp) }
        state.problem?.let { Problem(it, onBack = { nav.back() }) }
        val item = state.item
        if (state.endShown && item != null) WithTime(time) { c ->
            TvEndOfMovie(
                item = item, picks = state.picks, positionMs = c.positionMs, durationMs = c.durationMs,
                left = state.pickLeft, total = player.pickSeconds,
                onWatchCredits = watchCredits,
                onBack = leave,
                onPlay = player::playPick,
                video = videoFrame,
            )
        }
        state.next?.takeIf { upNext }?.let {
            WithTime(time) { c ->
                TvUpNext(
                    next = it, left = state.pickLeft, total = player.upNextSeconds, fraction = c.fraction,
                    onPlay = player::playNext,
                    onWatchCredits = watchCredits,
                )
            }
        }
        val ask = state.ask
        val next = state.asked ?: state.next
        if (ask != null && item != null && next != null) {
            // Nobody answers: the player closes when the countdown ends, freeing the server.
            val left by produceState((StillWatchingStopMs / 1000).toInt(), ask) {
                val end = SystemClock.elapsedRealtime() + StillWatchingStopMs
                while (true) {
                    val ms = end - SystemClock.elapsedRealtime()
                    value = ((ms + 999) / 1000).toInt().coerceAtLeast(0)
                    if (ms <= 0) break
                    delay(1000 - ms % 1000)
                }
                leave()
            }
            WithTime(time) { c ->
                TvStillWatching(
                    item = item, next = next, ask = ask, secondsLeft = left,
                    fraction = if (c.durationMs > 0) c.positionMs.toFloat() / c.durationMs else 1f,
                    onKeep = player::keepWatching,
                    onDone = leave,
                )
            }
        }
        if (saver) state.item?.let { item ->
            val now by produceState(LocalDateTime.now()) {
                while (true) {
                    delay(10_000)
                    value = LocalDateTime.now()
                }
            }
            WithTime(time) { c -> TvScreensaver(item, c.positionMs, c.durationMs, now, DateFormat.is24HourFormat(context)) }
        }
    }
}

/** [content] with the time, composed again by itself as it goes on (not with all that's around it). */
@Composable
private fun WithTime(time: () -> PlayerClock, content: @Composable (PlayerClock) -> Unit) = content(time())

/** Why playback stopped, in words, and a way back. */
@Composable
private fun Problem(code: String, onBack: () -> Unit) {
    val (title, text) = problemText(code)
    val back = remember { FocusRequester() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(900.bp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.bp)) {
            SText(title, size = 44.bsp, weight = 900, color = SeedyColors.White, align = TextAlign.Center)
            SText(text, size = 22.bsp, color = SeedyColors.Text2, align = TextAlign.Center, lineHeight = 1.45f)
            TvButton(t("Back"), onBack, Modifier.focusRequester(back), primary = true)
        }
    }
    LaunchedEffect(Unit) { back.focusSoon() }
}
