package io.github.arkmind.seedy.player

import kotlinx.coroutines.Deferred
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.Loader
import androidx.media3.session.MediaSession
import io.github.arkmind.seedy.core.data.DevicePrefs
import io.github.arkmind.seedy.core.data.DeviceSettings
import io.github.arkmind.seedy.core.format.Images
import io.github.arkmind.seedy.core.format.TICKS_PER_SECOND
import io.github.arkmind.seedy.core.format.episodeTag
import io.github.arkmind.seedy.core.notify.CoreOwner
import io.github.arkmind.seedy.core.offline.OfflineEntry
import io.github.arkmind.seedy.core.offline.OfflineLibrary
import io.github.arkmind.seedy.core.offline.OfflineSync
import io.github.arkmind.seedy.player.offline.OfflineEngine
import io.github.arkmind.seedy.player.offline.SmartDownload
import io.github.arkmind.seedy.core.settings.ResolvedStyle
import io.github.arkmind.seedy.core.settings.StillWatchingRules
import io.github.arkmind.seedy.core.settings.SystemCaptions
import io.github.arkmind.seedy.core.session.UserSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.mediaSegmentApi
import org.jellyfin.sdk.api.client.extensions.showApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.MediaSegmentDto
import io.github.arkmind.seedy.core.wrapped.MomentKind
import io.github.arkmind.seedy.core.wrapped.Moments
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.PlayMethod
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Where the video is and how far it has loaded, several times a second. Kept out of [PlayerState], so that only the
 * scrubber, the times and the like are drawn again each time, and nothing at all while the controls are hidden.
 */
data class PlayerClock(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0) {
    /** How far in, 0 to 1. */
    val fraction: Float get() = (positionMs.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/** Everything the player screens draw, but the time ([PlayerClock]). Stream indexes are Jellyfin's; subtitle -1 is off. */
data class PlayerState(
    val item: BaseItemDto? = null,
    val loading: Boolean = true,
    /** Why playback stopped: a Jellyfin code ("NotAllowed"…), "network", "media", "serverError" or "liveUnavailable". */
    val problem: String? = null,
    val playing: Boolean = false,
    /** It should play (not paused), even while the picture waits for the stream. */
    val wantsPlay: Boolean = false,
    val buffering: Boolean = false,
    /** The stream broke and Seedy is opening it again where it stood. */
    val reconnecting: Boolean = false,
    val ended: Boolean = false,
    val audio: List<MediaStream> = emptyList(),
    val subtitles: List<MediaStream> = emptyList(),
    val audioIndex: Int? = null,
    val subtitleIndex: Int = -1,
    val subtitleOffsetMs: Long = 0,
    /** Text subtitle lines on screen now (Seedy draws them). */
    val lines: List<CharSequence> = emptyList(),
    /** A styled subtitle (ASS, SSA) libass draws as the file has it, instead of [lines] (StyledSubtitlesOverlay). */
    val styled: StyledSubtitles? = null,
    /** Picture subtitles (PGS, VobSub) on screen now, as the file has them. */
    val pictureCues: List<Cue> = emptyList(),
    val speed: Float = 1f,
    val quality: Quality = Quality.Auto,
    /** What Auto came down to because the connection doesn't carry more (bits per second); null when it didn't. */
    val autoLowered: Int? = null,
    val method: PlayMethod? = null,
    /** "Direct play · 4K HDR10 · 5.1". */
    val streamLabel: String = "",
    val segments: List<MediaSegmentDto> = emptyList(),
    /** The intro, recap or credits the Skip button jumps over right now. */
    val skip: MediaSegmentDto? = null,
    val next: BaseItemDto? = null,
    /** The show's seasons and the playing episode's season, for the Episodes panel. */
    val seasons: List<BaseItemDto> = emptyList(),
    val episodes: List<BaseItemDto> = emptyList(),
    /** A live channel's programme on now (refreshed every minute). */
    val program: BaseItemDto? = null,
    /** Seedy asks "Still watching?" before playing [asked] (the next episode, or the end-of-movie pick). */
    val ask: StillWatchingAsk? = null,
    val asked: BaseItemDto? = null,
    /** A movie's similar titles, for the end-of-movie screen ([endShown]); the first one plays in [pickLeft] s. */
    val picks: List<BaseItemDto> = emptyList(),
    val endShown: Boolean = false,
    /** The Up next card is over an episode's credits; [next] plays in [pickLeft] s (null: it waits to be asked). */
    val upNextShown: Boolean = false,
    val pickLeft: Int? = null,
    /** Black bars baked into the video's frame (from its thumbnails); null while unknown, and when there are none. */
    val bars: Bars? = null,
    /** The server burns the subtitles into the picture, where they may sit in those bars. */
    val burntIn: Boolean = false,
) {
    val live: Boolean get() = item?.type == BaseItemKind.TV_CHANNEL
    /** [autoLowered], when it shapes what plays: a file sent as it is still fits it. */
    val lowered: Int? get() = autoLowered.takeIf { quality == Quality.Auto && method == PlayMethod.TRANSCODE }
    /** The bars the screen may crop away. */
    val crop: Bars? get() = bars.takeIf { !burntIn && !live }
    /** The picture is held up: the stream opening, running dry while it should play, or reconnecting (the spinner). */
    val waiting: Boolean get() = problem == null && !ended && ask == null && !endShown && (loading || reconnecting || (buffering && wantsPlay))
}

/**
 * One playback session: asks the server for a stream fitted to this device, plays it in ExoPlayer, keeps the server
 * told (start, progress every 10 s, stop) and handles tracks, skips and the next episode. [crops]: the screen crops
 * the black bars baked into the picture away. [upNextCard]: it draws the Up next card, so it comes up at an episode's
 * credits; without it the next one just starts once this one ends.
 */
@OptIn(UnstableApi::class)
class PlayerController(
    private val context: Context,
    private val session: UserSession,
    parent: CoroutineScope,
    private val crops: Boolean = false,
    private val upNextCard: Boolean = false,
) {
    /** The screen's scope, or less: it ends with [release], which comes sooner when another player takes over. */
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    private val caps = CapabilitiesCache.get(context)
    /** This device's settings (Settings · Playback and Subtitles), as they were when the player opened. */
    private val device = DevicePrefs.get(context).current
    private val options = ProfileOptions(
        maxAudioChannels = device.audioChannels,
        maxWidth = when (device.maxResolution) {
            -1 -> null
            0 -> screenWidth(context)
            else -> device.maxResolution
        },
        pictureSubtitles = device.pictureSubtitles,
        burnIn = device.burnIn,
        // TV · Match dynamic range off: HDR is tone-mapped to SDR, so the TV never switches mode (phones don't show it).
        hevc = device.hevc, av1 = device.av1, hdr = device.hdr && device.matchDynamicRange, dts = device.dts, truehd = device.truehd, mkv = device.mkv,
        preferFmp4 = device.preferFmp4,
    )

    /** What Auto stands for here (the quality set for home, away or mobile data); known once the player opens. */
    private var autoBitrate = Quality.Auto.bitrate
    private var placed = false
    /** Auto's fit to the connection: what came in, and what it came down to. */
    private val auto = AutoQuality()
    private val meter = LinkMeter(DefaultBandwidthMeter.getSingletonInstance(context))
    private var fitting: Job? = null
    /** The stream loading behind this one, to take over from it without a break. */
    private var upcoming: Handover? = null
    private val tracks = DefaultTrackSelector(context)
    private val sources = DefaultMediaSourceFactory(context)

    private fun bitrate(q: Quality) = if (q == Quality.Auto) minOf(autoBitrate, auto.cap ?: Int.MAX_VALUE) else q.bitrate

    /** What Auto came down to, when that's less than it stands for here. */
    private fun lowered(q: Quality): Int? = auto.cap?.takeIf { q == Quality.Auto && it < autoBitrate }

    /**
     * The settings, with a smaller picture where Auto came down to a rate too low for a full one; a [file] that fits as it
     * is keeps its own.
     */
    private fun profileOptions(file: MediaSourceInfo?): ProfileOptions {
        val cap = lowered(_state.value.quality)?.takeIf { it < (file?.bitrate ?: Int.MAX_VALUE) } ?: return options
        val width = AutoQuality.widthFor(cap) ?: return options
        return options.copy(maxWidth = minOf(width, options.maxWidth ?: Int.MAX_VALUE))
    }
    // Settings · Playback › Quality is where every playback starts.
    private val _state = MutableStateFlow(
        PlayerState(
            quality = when (session.seedy?.prefs?.playback?.maxQuality) {
                "4k" -> Quality.Uhd
                "1080p" -> Quality.FullHd
                "720p" -> Quality.Hd
                else -> Quality.Auto
            },
        ),
    )
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _clock = MutableStateFlow(PlayerClock())
    val clock: StateFlow<PlayerClock> = _clock.asStateFlow()

    private val streams = Streams(
        session,
        profile = { file ->
            val video = file?.mediaStreams?.firstOrNull { it.type == MediaStreamType.VIDEO }
            Profiles.build(caps, bitrate(_state.value.quality), profileOptions(file), video)
        },
        liveProfile = { Profiles.buildLive(caps, bitrate(_state.value.quality), options) },
    )
    private val prefs = session.seedy?.prefs?.playback

    private val buffer = Connection.loadControl(context)

    val exo: ExoPlayer = ExoPlayer.Builder(context)
        // A second video decoder gets the next stream's first picture ready while this one plays (a device with only one
        // to give does without: the picture holds a moment there).
        .setRenderersFactory(DefaultRenderersFactory(context).experimentalSetEnableMediaCodecVideoRendererPrewarming(true))
        .setLoadControl(buffer)
        .setTrackSelector(tracks)
        .setMediaSourceFactory(sources)
        .setBandwidthMeter(meter)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(seekBackSeconds * 1000L)
        .setSeekForwardIncrementMs(seekForwardSeconds * 1000L)
        .build()
        .apply {
            // Match frame rate: the display follows the video's rate when it can switch without going dark (Android TV's
            // "Match content frame rate" setting can make that every time); off keeps the screen's rate.
            videoChangeFrameRateStrategy = if (device.matchFrameRate) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        }

    /**
     * The system's view of this player: headset and Bluetooth buttons, Google Assistant, Android TV's media controls.
     * An episode's Next goes to the next one.
     */
    private val mediaSession = MediaSession.Builder(context, object : ForwardingPlayer(exo) {
        private val episode get() = item?.type == BaseItemKind.EPISODE
        // (A second stream waiting to take over isn't something to go on to.)
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
            .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).removeIf(Player.COMMAND_SEEK_TO_NEXT, !episode).addIf(Player.COMMAND_SEEK_TO_NEXT, episode).build()
        override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
        override fun seekToNext() = playNext()
    }).setId("seedy-player-${UUID.randomUUID()}").build()

    /** Bound to [VideoService] while this video may play on with the screen off. */
    private val background = if (device.backgroundAudio) VideoService.start(context, mediaSession) else null

    /** Settings · Playback › Keep the sound going with the screen off. */
    val playsInBackground: Boolean get() = background != null

    private var item: BaseItemDto? = null
    private var stream: ActiveStream? = null
    /** The player's side of [stream] (null for a saved title). */
    private var playing: HandoverSource? = null
    /** Settings · Downloads: titles saved on the device play from it; offline, only they play. */
    private val offline = (context.applicationContext as CoreOwner).core.offline
    private val offlineKey = OfflineSync.keyOf(session)
    /** The saved copy of what plays, when it plays from the device (null: the server's stream). */
    private var saved: OfflineEntry? = null
    private var text: TextSubtitles? = null
    private var styled: StyledSubtitles? = null
    /** Counts subtitle changes, so a slow load for an earlier choice doesn't land. */
    private var textLoads = 0
    /** Settings · Subtitles › Styled subtitles, from the player's Subtitle style panel too: the subtitle redraws at once. */
    private val styledSwitch = scope.launch {
        DevicePrefs.get(context).flow.map { it.styledSubtitles }.distinctUntilChanged().drop(1).collect { loadText(_state.value.subtitleIndex) }
    }
    private var started = false
    /** The start being told to the server, and the last stop: reports go in the order things happened. */
    private var starting: Job? = null
    private var lastStop: Job? = null
    /** Another player took over (or the screen closed): nothing plays here any more. */
    var released = false
        private set
    private val putAway: () -> Unit = ::release
    private var skipped = mutableSetOf<UUID>()
    /** Skips back and forward still adding up, and the end of their run ([settleSkips]). */
    private val skips = SkipRun()
    private var settling: Job? = null
    private var skipSlackMs = 0L
    /** What comes after the title (the next episode, a movie's picks): loaded once it plays, or when it ends first. */
    private var after: Job? = null
    private var jobs = mutableListOf<Job>()
    private val reconnects = Reconnects()
    private var reconnecting: Job? = null

    /** Skip steps: this device's, else the profile's. */
    val seekBackSeconds: Int get() = device.seekBack ?: prefs?.seekBackSeconds ?: 10
    val seekForwardSeconds: Int get() = device.seekForward ?: prefs?.seekForwardSeconds ?: 30

    /**
     * Settings · Subtitles › how they look, here: [now] is this device's settings as they are now (the player's Subtitle
     * style panel changes them while it plays). Android's caption style replaces Seedy's look when this device follows it.
     */
    fun subtitleLook(now: DeviceSettings = DevicePrefs.get(context).current): ResolvedStyle {
        val base = ResolvedStyle.of(now, session.seedy?.prefs?.subtitles)
        return if (now.systemCaptionStyle) SystemCaptions.look(context, base) else base
    }

    /** Settings · Gestures and Remote. */
    val settings: DeviceSettings get() = device

    /**
     * "Are you still watching?" (Settings · Playback): the episodes and movies auto-started in a row and when someone
     * last touched the player. Starting something by hand is someone being there.
     */
    private val stillWatching = StillWatchingRules.of(session.seedy?.prefs?.custom.orEmpty())
    private var episodeRun = 0
    private var movieRun = 0
    private var lastInput = SystemClock.elapsedRealtime()
    /** What starts next was started by Seedy (the next episode, a pick when the countdown ran out). */
    private var autoStart = false
    /** Leaving from the credits: the stop is reported at the end, so the title counts as watched. */
    private var finishOnRelease = false

    /** The end of a movie: Settings · Playback › "Suggestions when a movie ends" (the web's, on unless turned off). */
    private val moviePicksOn = session.seedy?.prefs?.custom?.get("playback.moviePicks")
        ?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } != false
    /** How long the first pick counts down (the profile's Movie picks countdown). */
    val pickSeconds: Int get() = prefs?.moviePicksSeconds ?: 15
    /** How long the Up next card counts down (the profile's Up next countdown); 0 when episodes don't play on by themselves. */
    val upNextSeconds: Int get() = if (prefs?.autoPlayNext == false) 0 else prefs?.upNextSeconds ?: 15
    private var endFlow = EndFlow.Idle
    /** A title is on its way and has no video yet: a skip would count from nothing and lose the place it resumes at. */
    private var opening = false

    /** Someone is there: a touch on the phone's player, a key on the TV's. The runs start over. */
    fun touched() {
        episodeRun = 0
        movieRun = 0
        lastInput = SystemClock.elapsedRealtime()
    }

    /** "Still watching?" › Keep watching: on to what it held back, the runs started over. */
    fun keepWatching() {
        val upcoming = _state.value.asked ?: _state.value.next ?: return
        if (_state.value.ask != null) moment(MomentKind.StillYes)
        touched()
        _state.update { it.copy(ask = null, asked = null) }
        play(upcoming)
    }

    /** Leaving now ("I’m done for now", Back to browse): from the credits, this one counts as watched. */
    fun doneForNow() {
        if (_state.value.ask != null) moment(MomentKind.StillStop)
        if (_state.value.ended || inEndZone()) finishOnRelease = true
    }

    /** End of a movie, Up next › Watch credits: the screen or the card goes and the video is on its own again. */
    fun watchCredits() {
        touched()
        setEndFlow(EndFlow.Dismissed)
    }

    /** End of a movie › a pick chosen by hand (Play, or one of "Or try"). */
    fun playPick(pick: BaseItemDto) {
        touched()
        play(pick)
    }

    /** The audio and subtitle kind picked in the last episode, for "Keep my audio and subtitle choice". */
    private data class Picks(val seriesId: UUID?, val audioLang: String?, val subtitleLang: String?, val subtitleOff: Boolean, val forced: Boolean)
    private var picks: Picks? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(playing = isPlaying) }
            if (started) report()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            _state.update { it.copy(wantsPlay = playWhenReady) }
            // Paused (by a key, the system, another app) or played again: from where the skips lead.
            settleSkips()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            _state.update { it.copy(buffering = playbackState == Player.STATE_BUFFERING) }
            if (playbackState == Player.STATE_READY) {
                buffer.cushion = false
                buffer.handover = upcoming != null
                _state.update { it.copy(reconnecting = false) }
            }
            // (Without a stream it's the last title, playing on while the next one opens.)
            if (stream == null) return
            if (playbackState == Player.STATE_READY && !started) {
                started = true
                _state.update { it.copy(loading = false) }
                starting = scope.launch {
                    // The last title's stop comes first, or the server would think nothing plays.
                    withTimeoutOrNull(5_000) { lastStop?.join() }
                    reportNow { streams.reportStart(it) }
                }
                after?.start()
            }
            if (playbackState == Player.STATE_ENDED) onEnded()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) auto.moved()
            val next = upcoming ?: return
            if (newPosition.mediaItemIndex > 0) return takeOver(next)
            // Moved past where this stream ends, or back to what it no longer holds: the next one plays from there.
            if (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.positionMs !in oldPosition.positionMs until next.atMs) exo.seekTo(1, newPosition.positionMs)
        }

        // A conversion's picture is only known once it's here (the server may make it smaller).
        override fun onRenderedFirstFrame() = showPicture()
        override fun onVideoSizeChanged(videoSize: VideoSize) = showPicture()

        override fun onTracksChanged(tracks: Tracks) = applyFileTracks()

        override fun onCues(cueGroup: CueGroup) {
            _state.update { it.copy(pictureCues = cueGroup.cues.filter { c -> c.bitmap != null }) }
        }

        // (The last title's troubles don't matter any more while the next one opens.)
        override fun onPlayerError(error: PlaybackException) {
            if (stream != null) onError(error)
        }
    }

    private fun showPicture() {
        val s = stream ?: return
        if (s.method == PlayMethod.TRANSCODE) _state.update { it.copy(streamLabel = label(s, exo.videoFormat)) }
    }

    init {
        OneDecoder.take(putAway)
        exo.addListener(listener)
    }

    /**
     * Starts [id] where the person left it (or from the start once watched), or at [startTicks] when given; [maxBitrate]
     * is what Auto stands for this time (the mobile data prompt's pick). [known], the title as the page before has it, is
     * on screen at once; with its files, its stream is asked for alongside the title instead of after it.
     */
    fun open(id: UUID, startTicks: Long? = null, maxBitrate: Int? = null, known: BaseItemDto? = null) {
        opening = true
        if (known?.id == id) {
            _state.update { it.copy(item = known, wantsPlay = true) }
            _clock.value = openingClock(known, startTicks)
        }
        scope.launch {
            if (session.offline) placed = true
            // Asked alongside the title: neither waits for the other.
            val place = if (placed) null else async {
                autoBitrate = maxBitrate ?: Network.autoBitrate(device, Network.place(context, session), session.user.policy?.remoteClientBitrateLimit ?: 0)
                val now = SystemClock.elapsedRealtime()
                auto.start(AutoQuality.known(Network.connection(context, session), now), now)
                placed = true
            }
            offline.load()
            // The same title again: it starts where its stop leaves it, so that has to be there first.
            if (id == item?.id) withTimeoutOrNull(5_000) { lastStop?.join() }
            val early = known?.takeIf { it.id == id && !session.offline && it.type != BaseItemKind.TV_CHANNEL && !it.mediaSources.isNullOrEmpty() && offline.entry(offlineKey, id)?.done != true }
                ?.let { k ->
                    EarlyStream(k, async {
                        place?.await()
                        runCatching { streams.request(k, startOptions(k, startTicks, null)) }.getOrNull()
                    })
                }
            val fetched = if (session.offline) null else runCatching {
                withIo {
                    session.api.libraryApi.getItems(
                        userId = session.userId, ids = listOf(id),
                        fields = listOf(ItemFields.MEDIA_SOURCES, ItemFields.MEDIA_STREAMS, ItemFields.CHAPTERS, ItemFields.OVERVIEW),
                    ).content.items.firstOrNull()
                }
            }.getOrNull()
            place?.await()
            // Without the server (offline, or it just went): the saved title, where it was left on this device.
            val loaded = fetched ?: offline.entry(offlineKey, id)?.takeIf { it.done }?.let(::localItem)
            if (loaded == null) {
                early?.stream?.cancel()
                opening = false
                return@launch _state.update { it.copy(loading = false, problem = if (session.offline) "offline" else "network") }
            }
            start(loaded, startTicks, early)
            if (loaded.type == BaseItemKind.TV_CHANNEL) followProgram(loaded.id)
        }
    }

    /** The stream asked for with the title as the page before had it ([known]); null when the server refused. */
    private class EarlyStream(val known: BaseItemDto, val stream: Deferred<ActiveStream?>)

    /** Where [it] starts: where the person left it, from the start once watched, or at [startTicks]. */
    private fun startAt(it: BaseItemDto, startTicks: Long?): Long =
        startTicks ?: if (it.userData?.played == true) 0L else it.userData?.playbackPositionTicks ?: 0L

    /** The scrubber and the times until the video is there: they don't start from nothing. */
    private fun openingClock(it: BaseItemDto, startTicks: Long?) =
        PlayerClock(startAt(it, startTicks) / 10_000, (it.runTimeTicks ?: 0L) / 10_000)

    /** What to ask the server for to start [it] ([entry]: its saved copy). */
    private fun startOptions(it: BaseItemDto, startTicks: Long?, entry: OfflineEntry?): StreamOptions {
        val source = entry?.source ?: it.mediaSources?.firstOrNull()
        val (audio, subtitle) = keptPicks(it, withDefaultSubtitle(it, entry, source))
        return StreamOptions(
            mediaSourceId = source?.id,
            audioIndex = audio,
            subtitleIndex = subtitle,
            maxBitrate = bitrate(_state.value.quality),
            startTicks = startAt(it, startTicks),
        )
    }

    private suspend fun start(it: BaseItemDto, startTicks: Long? = null, early: EarlyStream? = null) {
        item = it
        started = false
        dropSkips()
        after?.cancel()
        after = scope.launch(start = CoroutineStart.LAZY) {
            if (crops) scope.launch { loadBars(it) }
            launch { loadEpisodes(it) }
            launch { loadPicks(it) }
        }
        skipped.clear()
        reconnecting?.cancel()
        reconnects.reset()
        // A title Seedy started adds to its run; one started by hand starts the runs over.
        if (autoStart) {
            if (it.type == BaseItemKind.MOVIE) movieRun++ else episodeRun++
        } else {
            touched()
        }
        autoStart = false
        endFlow = EndFlow.Idle
        finishOnRelease = false
        _state.update { s -> PlayerState(item = it, wantsPlay = true, quality = s.quality, speed = s.speed, subtitleOffsetMs = s.subtitleOffsetMs) }
        _clock.value = openingClock(it, startTicks)
        saved = offline.entry(offlineKey, it.id)?.takeIf { e -> e.done }
        val opts = startOptions(it, startTicks, saved)
        // Asked for already, unless the title moved on since (watched further elsewhere, another file).
        val fits = early != null && opts == startOptions(early.known, startTicks, null) && early.known.mediaSources?.firstOrNull()?.eTag == it.mediaSources?.firstOrNull()?.eTag
        if (!fits) early?.stream?.cancel()
        openStream(opts, ready = if (fits) early?.stream?.await() else null)
        opening = false
        startTicking()
        // (What comes after it waits until it plays: the picture needs the connection and the processor first.)
        scope.launch { loadSegments(it) }
    }

    /**
     * Asks the server for a stream with [opts] (or takes [ready], just asked for with the same) and plays it; false when it
     * couldn't (said so, unless [quiet]). [here]: from where the video is once the server answered, as it plays on meanwhile.
     */
    private suspend fun openStream(
        opts: StreamOptions, keepPaused: Boolean = false, quiet: Boolean = false, ready: ActiveStream? = null, here: Boolean = false,
    ): Boolean {
        val it = item ?: return false
        val local = saved?.let { e -> localStream(it, e, opts) }
        if (local == null && session.offline) {
            if (!quiet) _state.update { st -> st.copy(loading = false, problem = "offline") }
            return false
        }
        val s = local?.first ?: ready ?: try {
            streams.request(it, opts)
        } catch (e: PlaybackProblem) {
            if (!quiet) _state.update { st -> st.copy(loading = false, problem = e.code) }
            return false
        } catch (_: Exception) {
            if (!quiet) _state.update { st -> st.copy(loading = false, problem = "network") }
            return false
        }
        // Another title took its place while the server answered.
        if (item?.id != it.id) return false
        dropUpcoming()
        val old = stream
        val from = if (here) position() else opts.startTicks / 10_000
        stream = s
        auto.moved()
        val wasPlaying = exo.playWhenReady
        OneDecoder.free()
        playing = if (local != null) null else HandoverSource(source(it, s))
        exo.setMediaSource(playing ?: local!!.second, from)
        exo.prepare()
        exo.playWhenReady = if (keepPaused) wasPlaying else true
        if (old != null && old.playSessionId != s.playSessionId) letGo(old)
        _state.update { st ->
            st.copy(
                audio = s.audioStreams, subtitles = s.subtitleStreams, audioIndex = s.audioIndex, subtitleIndex = s.subtitleIndex,
                method = s.method, streamLabel = label(s), autoLowered = lowered(st.quality), problem = null, burntIn = s.burnIn, wantsPlay = exo.playWhenReady,
            )
        }
        loadText(s.subtitleIndex)
        applyFileTracks()
        return true
    }

    private fun source(it: BaseItemDto, s: ActiveStream): MediaSource = sources.createMediaSource(
        MediaItem.Builder().setUri(s.url).setMediaMetadata(metadata(it)).apply { if (s.isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build(),
    )

    /**
     * Asks for a stream with [opts] and loads it behind the one playing, from where that one has loaded up to, or a little
     * further on than the picture when it's a better one; it takes over there ([takeOver]). Too little time left for that:
     * it opens in its place at once. False when there's none. [was]: what Auto kept to before.
     */
    private suspend fun handOver(opts: StreamOptions, was: Int?): Boolean {
        val it = item ?: return false
        val s = stream ?: return false
        val from = playing ?: return openStream(opts, keepPaused = true, quiet = true, here = true)
        val next = runCatching { streams.request(it, opts) }.getOrNull() ?: return false
        if (stream !== s || playing !== from) {
            letGo(next)
            return false
        }
        val better = opts.maxBitrate > s.options.maxBitrate
        val at = handoverAt(s, _clock.value.durationMs, better) ?: return openStream(opts, keepPaused = true, quiet = true, ready = next, here = true)
        lateinit var handover: Handover
        val source = HandoverSource(source(it, next), fromMs = at) { groups -> if (next.method == PlayMethod.DIRECT_PLAY) keepAudio(handover, groups) }
        handover = Handover(next, source, at, was)
        upcoming = handover
        buffer.handover = true
        exo.addMediaSource(source)
        // (After the next one is in the playlist, or this one's end would be the title's.)
        Handler(exo.playbackLooper).post { from.cut(at) }
        return true
    }

    /**
     * Where [s] can hand over: the end of the piece it's loading; for a [better] stream, which needn't wait for all of that
     * to play, of an earlier one. Null when it plays there too soon, or ends about there.
     */
    private fun handoverAt(s: ActiveStream, durationMs: Long, better: Boolean): Long? {
        if (exo.playbackState != Player.STATE_READY) return null
        val loaded = if (better) minOf(exo.bufferedPosition, exo.currentPosition + HANDOVER_UP_MS) else exo.bufferedPosition
        val pieces = (exo.currentManifest as? HlsManifest)?.takeIf { s.isHls }?.mediaPlaylist?.segments
        val at = pieces?.firstOrNull { p -> p.relativeStartTimeUs >= loaded * 1000 }?.let { p -> (p.relativeStartTimeUs + 999) / 1000 } ?: loaded
        return at.takeIf { it - exo.currentPosition > HANDOVER_MS && durationMs - it > 2 * HANDOVER_MS }
    }

    /** The file that takes over plays the sound track chosen here, not its first one (on ExoPlayer's playback thread). */
    private fun keepAudio(handover: Handover, groups: TrackGroupArray) {
        val group = (0 until groups.length).map { groups[it] }.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(audioPlace(handover.stream, handover.stream.audioIndex)) ?: return
        val pick = TrackSelectionOverride(group, 0)
        handover.audio = pick
        tracks.setParameters(tracks.parameters.buildUpon().addOverride(pick))
    }

    /** The stream that was loading behind plays now; the last one's conversion ends. */
    private fun takeOver(next: Handover) {
        val old = stream ?: return
        upcoming = null
        buffer.handover = exo.playbackState == Player.STATE_BUFFERING
        playing = next.source
        val s = next.stream.copy(subtitleIndex = old.subtitleIndex, options = next.stream.options.copy(subtitleIndex = old.options.subtitleIndex))
        stream = s
        auto.moved()
        exo.removeMediaItem(0)
        letGo(old)
        _state.update { it.copy(method = s.method, streamLabel = label(s, exo.videoFormat), autoLowered = lowered(it.quality), burntIn = s.burnIn) }
        if (s.burnIn != old.burnIn) loadText(s.subtitleIndex)
        report()
    }

    /** The stream loading behind isn't wanted any more: something else opens instead. */
    private fun dropUpcoming() {
        upcoming?.let { letGo(it.stream) }
        upcoming = null
        buffer.handover = false
    }

    /** The server can stop converting [s] and free what it holds. */
    private fun letGo(s: ActiveStream) {
        CoroutineScope(Dispatchers.IO).launch { streams.stopEncoding(s); streams.closeLive(s) }
    }

    /**
     * The saved copy of [it] as the player opens it, with the tracks it holds: a file kept as it is has them all (text
     * subtitles from their saved copies); a conversion has one sound track and the text subtitles saved with it. Null
     * when the download isn't there after all.
     */
    private fun localStream(it: BaseItemDto, entry: OfflineEntry, opts: StreamOptions): Pair<ActiveStream, MediaSource>? {
        val engine = OfflineEngine.get(context)
        val download = runCatching { engine.download(entry.downloadId) }.getOrNull()?.takeIf { d -> d.state == Download.STATE_COMPLETED } ?: return null
        val file = entry.source ?: it.mediaSources?.firstOrNull() ?: return null
        val texts = entry.subtitles.map { sub -> sub.index }.toSet()
        val kept = file.mediaStreams.orEmpty().filter { st ->
            when (st.type) {
                org.jellyfin.sdk.model.api.MediaStreamType.AUDIO -> !entry.hls || st.index == entry.audioIndex
                org.jellyfin.sdk.model.api.MediaStreamType.SUBTITLE -> if (st.isTextSubtitleStream) st.index in texts else !entry.hls && st.isExternal != true
                else -> true
            }
        }
        val source = file.copy(mediaStreams = kept)
        val audio = if (entry.hls) kept.firstOrNull { st -> st.type == org.jellyfin.sdk.model.api.MediaStreamType.AUDIO }?.index ?: entry.audioIndex
        else opts.audioIndex ?: source.defaultAudioStreamIndex
        val subtitle = opts.subtitleIndex.takeIf { i -> i < 0 || kept.any { st -> st.index == i && st.type == org.jellyfin.sdk.model.api.MediaStreamType.SUBTITLE } } ?: -1
        val media = download.request.toMediaItem().buildUpon().setMediaMetadata(metadata(it)).build()
        val stream = ActiveStream(
            playSessionId = null, source = source, method = PlayMethod.DIRECT_PLAY, url = media.localConfiguration?.uri?.toString().orEmpty(),
            isHls = entry.hls, audioIndex = audio, subtitleIndex = subtitle, burnIn = false,
            options = opts.copy(audioIndex = audio, subtitleIndex = subtitle), local = true,
        )
        return stream to DefaultMediaSourceFactory(engine.playback).createMediaSource(media)
    }

    /** A saved title as the server last described it, with where it was left on this device. */
    private fun localItem(entry: OfflineEntry): BaseItemDto = OfflineLibrary.withProgress(entry.item, offline.progressOf(offlineKey, entry.id))

    /** Picks the chosen audio and picture-subtitle tracks inside the file (when it plays as it is). */
    private fun applyFileTracks() {
        val s = stream ?: return
        val params = exo.trackSelectionParameters.buildUpon()
        val groups = exo.currentTracks.groups
        if (s.method == PlayMethod.DIRECT_PLAY) {
            val audioGroups = groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            audioGroups.getOrNull(audioPlace(s, _state.value.audioIndex))?.let { params.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
            upcoming?.audio?.let(params::addOverride)
        }
        val sub = s.subtitleStreams.firstOrNull { it.index == _state.value.subtitleIndex }
        val picture = sub != null && !sub.isTextSubtitleStream && s.method == PlayMethod.DIRECT_PLAY
        if (picture) {
            val textGroups = groups.filter { it.type == C.TRACK_TYPE_TEXT }
            val pos = s.subtitleStreams.filter { !it.isExternal }.sortedBy { it.index }.indexOfFirst { it.index == sub.index }
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            textGroups.getOrNull(pos)?.let { params.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        } else {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        }
        exo.trackSelectionParameters = params.build()
    }

    /** Which of the file's own sound tracks [index] is. */
    private fun audioPlace(s: ActiveStream, index: Int?): Int =
        s.audioStreams.filter { !it.isExternal }.sortedBy { it.index }.indexOfFirst { it.index == index }

    private fun loadText(index: Int) {
        val load = ++textLoads
        text = null
        styled?.close()
        styled = null
        _state.update { it.copy(lines = emptyList(), styled = null) }
        val s = stream ?: return
        val it = item ?: return
        val sub = s.subtitleStreams.firstOrNull { st -> st.index == index } ?: return
        if (!sub.isTextSubtitleStream || s.burnIn) return
        val entry = saved?.takeIf { s.local }
        val savedSub = entry?.subtitles?.firstOrNull { f -> f.index == sub.index }
        val savedFile = savedSub?.let { f -> offline.file(offlineKey, entry, f.file) }
        // A saved copy keeps a styled subtitle's script and fonts too (titles saved before they were kept: WebVTT only).
        val savedScript = savedSub?.styled?.let { f -> offline.file(offlineKey, entry, f) }
        val savedFonts = entry?.let { e -> e.fonts.mapNotNull { f -> offline.file(offlineKey, e, f.file)?.let { file -> f.name to file } } }.orEmpty()
        // Settings · Subtitles › Styled subtitles: ASS and SSA keep their look.
        val keepLook = DevicePrefs.get(context).current.styledSubtitles && sub.isStyled && (!s.local || savedScript != null)
        scope.launch {
            if (keepLook) {
                val opened = runCatching {
                    val script = if (savedScript != null) StyledScript.read(savedScript, savedFonts)
                    else StyledScript.load(streams.styledUrl(it, s.source, sub), streams.fontUrls(it, s.source))
                    StyledSubtitles.open(script, s.videoStream?.let { v -> maxOf(v.averageFrameRate ?: 0f, v.realFrameRate ?: 0f) } ?: 0f)
                }.onFailure { e -> android.util.Log.w("Seedy", "Styled subtitles: libass failed, showing them as text", e) }.getOrNull()
                if (opened != null) {
                    if (load != textLoads) {
                        opened.close()
                    } else {
                        styled = opened
                        _state.update { st -> st.copy(styled = opened) }
                    }
                    return@launch
                }
            }
            val loaded = runCatching { if (s.local) savedFile?.let { f -> TextSubtitles.load(f) } else TextSubtitles.load(streams.subtitleUrl(it, s.source, sub)) }.getOrNull()
            if (load == textLoads) text = loaded
        }
    }

    fun playPause() {
        if (_state.value.ended) seekTo(0)
        exo.playWhenReady = !exo.playWhenReady
    }

    fun pause() {
        exo.playWhenReady = false
    }

    /** The furthest a seek goes: a little before the end, so the video ends by itself. */
    private val lastPlace: Long get() = (_clock.value.durationMs - 250).coerceAtLeast(0)

    fun seekTo(ms: Long) {
        if (opening) return
        dropSkips()
        exo.seekTo(ms.coerceIn(0, lastPlace))
        moved(exo.currentPosition)
        if (started) report()
    }

    /**
     * Skips back or forward. Presses in a row (a held key too) move the place shown at once and play from where they
     * lead once they stop ([SkipRun]).
     */
    fun seekBy(ms: Long) {
        if (opening) return
        val skip = skips.add(exo.currentPosition, ms, lastPlace)
        skipSlackMs = SkipRun.slackMs(ms)
        if (skip.now) seekNear(skip.toMs)
        moved(skip.toMs)
        settling?.cancel()
        settling = scope.launch {
            delay(if (skip.now) SkipRun.FirstSettleMs else SkipRun.SettleMs)
            settleSkips()
        }
    }

    /** The skips' run is over: the video goes where it leads, and the server hears of it. */
    private fun settleSkips() {
        val job = settling ?: return
        settling = null
        skips.end()?.let {
            seekNear(it)
            moved(it)
        }
        if (started) report()
        job.cancel()
    }

    /** Something else decides where the video goes. */
    private fun dropSkips() {
        settling?.cancel()
        settling = null
        skips.end()
    }

    /** Seeks to [ms] or to a keyframe near it, for skips; anything else goes to the exact place. */
    private fun seekNear(ms: Long) {
        exo.setSeekParameters(SeekParameters(skipSlackMs * 1000, skipSlackMs * 1000))
        exo.seekTo(ms)
        exo.setSeekParameters(SeekParameters.EXACT)
    }

    private fun moved(ms: Long) {
        _clock.update { it.copy(positionMs = ms) }
        _state.update { it.copy(ended = false) }
    }

    /** Where the video is, or where the skips under way lead. */
    private fun position(): Long = skips.waiting ?: exo.currentPosition

    fun selectAudio(index: Int) {
        val s = stream ?: return
        fitting?.cancel()
        _state.update { it.copy(audioIndex = index) }
        if (s.method == PlayMethod.DIRECT_PLAY && upcoming == null) {
            stream = s.copy(audioIndex = index, options = s.options.copy(audioIndex = index))
            applyFileTracks()
            report()
        } else {
            reopen(s.options.copy(audioIndex = index))
        }
    }

    fun selectSubtitle(index: Int) {
        val s = stream ?: return
        val sub = s.subtitleStreams.firstOrNull { it.index == index }
        fitting?.cancel()
        _state.update { it.copy(subtitleIndex = index) }
        when {
            // A saved copy: what it holds, nothing to ask the server for.
            s.local -> {
                stream = s.copy(subtitleIndex = index, options = s.options.copy(subtitleIndex = index))
                loadText(index)
                applyFileTracks()
                report()
            }
            // A subtitle the server has to burn in (a picture one while converting, or as the settings ask): convert.
            sub != null && needsBurn(sub, s.method) ->
                reopen(s.options.copy(subtitleIndex = index, forceTranscode = true))
            // Leaving a burnt-in subtitle: back to the plain stream.
            s.burnIn -> reopen(s.options.copy(subtitleIndex = index, forceTranscode = false))
            // (Picture subtitles are part of the stream: the one loading behind has the last choice.)
            upcoming != null && listOf(sub, s.subtitleStreams.firstOrNull { it.index == s.subtitleIndex }).any { it != null && !it.isTextSubtitleStream } ->
                reopen(s.options.copy(subtitleIndex = index))
            else -> {
                stream = s.copy(subtitleIndex = index, options = s.options.copy(subtitleIndex = index))
                loadText(index)
                applyFileTracks()
                report()
            }
        }
    }

    fun setSubtitleOffset(ms: Long) = _state.update { it.copy(subtitleOffsetMs = ms) }

    fun setSpeed(speed: Float) {
        exo.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    fun setQuality(q: Quality) {
        val s = stream?.takeIf { !it.local } ?: return
        fitting?.cancel()
        _state.update { it.copy(quality = q) }
        reopen(s.options.copy(maxBitrate = bitrate(q)))
    }

    /**
     * Settings · Subtitles › Rendering: picture subtitles are burnt in when converting, when they aren't drawn here, or
     * when "Burn subtitles in" says so; styled and plain text ones only when it says so.
     */
    private fun needsBurn(sub: MediaStream, method: PlayMethod): Boolean {
        val styled = sub.codec?.lowercase() in setOf("ass", "ssa")
        return when {
            !sub.isTextSubtitleStream -> method != PlayMethod.DIRECT_PLAY || !device.pictureSubtitles || device.burnIn != "auto"
            styled -> device.burnIn == "styled" || device.burnIn == "all"
            else -> device.burnIn == "all"
        }
    }

    /**
     * A converted copy was asked for without a subtitle (so none is drawn into its picture), and the server then says it
     * has no default one: the title's own default (the file's, or the profile's subtitle language) is used instead.
     */
    private fun withDefaultSubtitle(item: BaseItemDto, entry: OfflineEntry?, source: org.jellyfin.sdk.model.api.MediaSourceInfo?): org.jellyfin.sdk.model.api.MediaSourceInfo? {
        if (entry?.hls != true || source == null) return source
        val own = (item.mediaSources ?: entry.item.mediaSources)?.firstOrNull { m -> m.id == source.id } ?: return source
        return source.copy(defaultSubtitleStreamIndex = own.defaultSubtitleStreamIndex ?: source.defaultSubtitleStreamIndex)
    }

    /**
     * The audio and subtitle tracks to start [item] with: the file's defaults, or with "Keep my audio and subtitle
     * choice" (Jellyfin's remember settings), the same language as the last episode of the show.
     */
    private fun keptPicks(item: BaseItemDto, source: org.jellyfin.sdk.model.api.MediaSourceInfo?): Pair<Int?, Int> {
        val audio = source?.defaultAudioStreamIndex
        val subtitle = source?.defaultSubtitleStreamIndex ?: -1
        val p = picks ?: return audio to subtitle
        if (p.seriesId == null || p.seriesId != item.seriesId || source == null) return audio to subtitle
        val config = session.user.configuration
        val streams = source.mediaStreams.orEmpty()
        val keptAudio = if (config?.rememberAudioSelections != false && p.audioLang != null) {
            streams.firstOrNull { it.type == org.jellyfin.sdk.model.api.MediaStreamType.AUDIO && it.language == p.audioLang }?.index ?: audio
        } else audio
        val keptSubtitle = if (config?.rememberSubtitleSelections != false) {
            if (p.subtitleOff) -1
            else streams.firstOrNull { it.type == org.jellyfin.sdk.model.api.MediaStreamType.SUBTITLE && it.language == p.subtitleLang && it.isForced == p.forced }?.index ?: subtitle
        } else subtitle
        return keptAudio to keptSubtitle
    }

    /** Notes what's playing now, before moving to another episode. */
    private fun rememberPicks() {
        val s = stream ?: return
        val st = _state.value
        val sub = s.subtitleStreams.firstOrNull { it.index == st.subtitleIndex }
        picks = Picks(
            seriesId = item?.seriesId,
            audioLang = s.audioStreams.firstOrNull { it.index == st.audioIndex }?.language,
            subtitleLang = sub?.language,
            subtitleOff = sub == null,
            forced = sub?.isForced == true,
        )
    }

    /** Jumps past the intro, recap or credits on screen. */
    fun skip() {
        val seg = _state.value.skip ?: return
        skipped += seg.id
        introSkipped(seg)
        seekTo(seg.endTicks / 10_000)
    }

    /** Seedy Wrapped counts the intros skipped (by the button or by themselves) and the time they gave back. */
    private fun introSkipped(seg: MediaSegmentDto) {
        if (seg.type == MediaSegmentType.INTRO) moment(MomentKind.IntroSkipped, (seg.endTicks - seg.startTicks) / 10_000)
    }

    private fun moment(kind: MomentKind, ms: Long? = null) {
        Moments.record(session, kind, _state.value.item?.id?.toString()?.replace("-", ""), ms)
    }

    fun playNext() {
        val next = _state.value.next ?: return
        play(next)
    }

    /**
     * Switches to another episode (Next episode, the Episodes panel). Moving on to the next one from the credits
     * finishes this one, so it doesn't stay in Continue watching with the credits left; earlier, it keeps its place.
     */
    fun play(other: BaseItemDto) {
        rememberPicks()
        val finished = other.id == _state.value.next?.id && inEndZone()
        // On its way: a countdown still running, or this one ending meanwhile, doesn't start another.
        _state.update { it.copy(pickLeft = it.pickLeft?.let { 0 }) }
        stopReporting(finished)
        open(other.id)
    }

    /** In the credits (an Outro segment in the second half) or, without one, the last seconds of the video. */
    private fun inEndZone(): Boolean {
        val dur = _clock.value.durationMs
        return dur > 0 && position() >= upNextAt(dur, creditsMs(dur)) - 2_000
    }

    /** Where the credits start: an Outro segment in the second half. */
    private fun creditsMs(dur: Long): Long? =
        _state.value.segments.firstOrNull { it.type == MediaSegmentType.OUTRO && it.startTicks / 10_000 >= dur / 2 }?.let { it.startTicks / 10_000 }

    /** Restarts the stream where it is with new options (an audio track or quality the server has to convert). */
    private fun reopen(opts: StreamOptions) {
        scope.launch {
            settleSkips()
            val at = exo.currentPosition
            if (started) reportNow { streams.reportProgress(it) }
            openStream(opts.copy(startTicks = at * 10_000), keepPaused = true)
        }
    }

    /**
     * Auto and the connection ([AutoQuality]), a few times a second: a stream it doesn't carry gives way to one it does,
     * behind the picture while there's something left to play. Not for live channels (their source sets the rate) nor saved titles.
     */
    private fun fitConnection() {
        val (ms, bytes) = meter.take()
        val now = SystemClock.elapsedRealtime()
        // A file's download stands still while the buffer is full: that isn't a slow connection.
        if (exo.isLoading || bytes > 0) auto.received(now, ms, bytes)
        val s = stream ?: return
        val st = _state.value
        if (st.quality != Quality.Auto || s.local || st.live || !st.wantsPlay || st.reconnecting || st.problem != null || st.ended || skips.waiting != null) return
        if (fitting?.isActive == true || upcoming != null) return
        val waiting = when (exo.playbackState) {
            Player.STATE_BUFFERING -> true
            Player.STATE_READY -> false
            else -> return
        }
        val to = auto.next(
            now, waiting, streamRate(s), autoBitrate, canRaise = s.method == PlayMethod.TRANSCODE, aheadMs = exo.totalBufferedDuration,
            file = s.source.bitrate?.toLong()?.takeIf { s.overLimit },
        ) ?: return
        fitting = scope.launch { fitTo(to, dry = waiting) }
    }

    /** What [s] takes, in bits per second: the file's own rate when it's sent as it is, else what the server says of its conversion. */
    private fun streamRate(s: ActiveStream): Long {
        val file = s.source.bitrate?.toLong()
        val own = if (s.method == PlayMethod.TRANSCODE) exo.videoFormat?.bitrate?.takeIf { it > 0 }?.toLong() else file
        return ((minOf(own ?: file ?: Long.MAX_VALUE, s.options.maxBitrate.toLong())) * exo.playbackParameters.speed).toLong()
    }

    /** Goes on with a stream at most at [cap]; when the server has none, this one goes on. [dry]: the picture already waits. */
    private suspend fun fitTo(cap: Int, dry: Boolean) {
        val s = stream ?: return
        val was = auto.cap
        var opened = false
        val at = SystemClock.elapsedRealtime()
        android.util.Log.i("Seedy", "Auto quality: ${(was ?: autoBitrate) / 1000} → ${cap / 1000} kbps (takes ${streamRate(s) / 1000}, the connection carries ${(auto.speed(at) ?: 0) / 1000})")
        auto.changed(cap, at)
        try {
            if (started) reportNow { streams.reportProgress(it) }
            val opts = s.options.copy(maxBitrate = bitrate(Quality.Auto), startTicks = position() * 10_000)
            opened = if (dry) openStream(opts, keepPaused = true, quiet = true, here = true) else handOver(opts, was)
        } finally {
            val now = SystemClock.elapsedRealtime()
            if (opened) {
                buffer.cushion = upcoming == null && cap < (was ?: autoBitrate)
                AutoQuality.remember(Network.connection(context, session), auto.cap, now)
            } else {
                auto.refused(was, now)
            }
        }
    }

    private fun onError(error: PlaybackException) {
        val s = stream
        // The saved copy doesn't play here: the server's stream instead, while there's a connection.
        if (s?.local == true) {
            saved = null
            if (!session.offline) return reopen(s.options)
            return _state.update { it.copy(problem = "media", loading = false, reconnecting = false) }
        }
        val failed = upcoming
        dropUpcoming()
        // The connection dropped once it was playing: open it again where it stood, waiting a little longer each time.
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (s != null && started && Connection.lost(error.errorCode, status) && reconnect()) return
        // The stream meant to take over broke: this one goes on by itself.
        if (s != null && failed != null) {
            auto.refused(failed.was, SystemClock.elapsedRealtime())
            return reopen(s.options)
        }
        // A stream this device turned out not to decode or read: the server converts it, a step further each time.
        val mime = (error as? ExoPlaybackException)?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }?.rendererFormat?.sampleMimeType
        val unreadable = error.cause is Loader.UnexpectedLoaderException
        val next = s?.takeIf { error.errorCode !in Connection.NetworkErrors }?.let { nextAttempt(it.options, it.method, failedPart(error.errorCode, mime, unreadable)) }
        if (next != null) return reopen(next)
        // The server answered with an error: a live channel whose source is down, or a conversion that failed.
        val problem = when {
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> if (_state.value.live) "liveUnavailable" else "serverError"
            error.errorCode in Connection.NetworkErrors -> "network"
            else -> "media"
        }
        _state.update { it.copy(problem = problem, loading = false, reconnecting = false) }
    }

    /**
     * The next reconnect attempt, after its wait; false once they're all spent. A file played as it is reloads from
     * the same address (still valid after a server restart); a conversion asks the server for a fresh one, as the old
     * one may be gone. A server that doesn't answer yet costs an attempt too.
     */
    private fun reconnect(): Boolean {
        val wait = reconnects.next(SystemClock.elapsedRealtime()) ?: return false
        val id = item?.id
        _state.update { it.copy(reconnecting = true) }
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(wait)
            val s = stream
            if (item?.id != id || s == null) return@launch
            val ok = if (s.method == PlayMethod.DIRECT_PLAY && exo.mediaItemCount == 1) {
                exo.prepare()
                true
            } else {
                val opts = if (_state.value.live) s.options else s.options.copy(startTicks = position() * 10_000)
                openStream(opts, keepPaused = true, quiet = true)
            }
            if (!ok && !reconnect()) _state.update { it.copy(problem = "network", loading = false, reconnecting = false) }
        }
        return true
    }

    private fun onEnded() {
        // It ran out under skips that lead back into it: they go on instead.
        if (skips.waiting != null) return settleSkips()
        dropSkips()
        fitting?.cancel()
        _state.update { it.copy(ended = true, playing = false) }
        _clock.update { it.copy(positionMs = it.durationMs) }
        report(_clock.value.durationMs)?.let { tellStop(it, told = true, letGo = false) }
        started = false
        val id = item?.id
        scope.launch {
            // An episode ends: Smart Download looks at what's next a minute later.
            if (!session.offline && device.smartDownload && _state.value.item?.type == BaseItemKind.EPISODE) SmartDownload.soon(context)
            // It ended before what comes after it was there (opened at its end, or sent there at once): worth the wait.
            after?.join()
            if (item?.id != id || !_state.value.ended) return@launch
            val next = _state.value.next
            when {
                // The countdown already ran out, or Play was pressed: what plays next is on its way.
                _state.value.pickLeft == 0 -> Unit
                next != null && prefs?.autoPlayNext != false -> autoPlay(next)
                // Episodes don't play on by themselves: the card offers the next one (again, after Watch credits).
                next != null && upNextCard -> setEndFlow(EndFlow.Shown)
                // A movie with picks: the end-of-movie screen (again, after Watch credits), its countdown going on.
                _state.value.item?.type == BaseItemKind.MOVIE && _state.value.picks.isNotEmpty() -> setEndFlow(EndFlow.Shown)
            }
        }
    }

    /** Starts [upcoming] as Seedy's own pick, unless it's time to ask whether anyone is still there. */
    private fun autoPlay(upcoming: BaseItemDto) {
        val movie = _state.value.item?.type == BaseItemKind.MOVIE
        val ask = stillWatchingAsk(stillWatching, movie, if (movie) movieRun else episodeRun, SystemClock.elapsedRealtime() - lastInput)
        if (ask != null) {
            exo.playWhenReady = false
            endFlow = EndFlow.Dismissed
            _state.update { it.copy(ask = ask, asked = upcoming, endShown = false, upNextShown = false, pickLeft = null) }
            moment(MomentKind.StillAsked)
            return
        }
        autoStart = true
        play(upcoming)
    }

    /** Puts the end-of-movie screen (an episode's Up next card) up or away; its countdown starts over each time it comes up. */
    private fun setEndFlow(flow: EndFlow) {
        val was = endFlow
        endFlow = flow
        val shown = flow == EndFlow.Shown
        _state.update {
            val movie = it.item?.type == BaseItemKind.MOVIE
            val seconds = if (movie) pickSeconds else upNextSeconds
            it.copy(
                endShown = shown && movie,
                upNextShown = shown && !movie,
                pickLeft = when {
                    !shown || seconds <= 0 -> null
                    was == EndFlow.Shown -> it.pickLeft
                    else -> seconds
                },
            )
        }
    }

    /** The countdown, a second at a time: at 0 the first pick or the next episode plays (or Seedy asks first). */
    private fun countDown() {
        val st = _state.value
        val left = st.pickLeft ?: return
        if (!(st.endShown || st.upNextShown) || st.ask != null || left <= 0) return
        val next = countdownStep(left, exo.isPlaying, st.ended)
        if (next > 0) return _state.update { it.copy(pickLeft = next) }
        // Once: what plays next is on its way (or Seedy asks first).
        _state.update { it.copy(pickLeft = 0) }
        endFlow = EndFlow.Dismissed
        val upcoming = if (st.upNextShown) st.next else st.picks.firstOrNull()
        upcoming?.let(::autoPlay)
    }

    private fun startTicking() {
        jobs.forEach { it.cancel() }
        jobs = mutableListOf(
            scope.launch {
                while (isActive) {
                    tick()
                    delay(200)
                }
            },
            scope.launch {
                while (isActive) {
                    delay(10_000)
                    if (started && exo.isPlaying) report()
                }
            },
            scope.launch {
                while (isActive) {
                    delay(1_000)
                    countDown()
                }
            },
            scope.launch {
                while (isActive) {
                    delay(30_000)
                    listOfNotNull(stream, upcoming?.stream).filter { it.method != PlayMethod.DIRECT_PLAY }.forEach { streams.ping(it) }
                }
            },
        )
    }

    private fun tick() {
        reconnects.playing(exo.isPlaying, SystemClock.elapsedRealtime())
        fitConnection()
        val pos = exo.currentPosition
        val skipping = skips.waiting
        val dur = exo.duration.takeIf { it > 0 } ?: ((item?.runTimeTicks ?: 0L) / 10_000)
        val st = _state.value
        val lines = text?.at(pos, st.subtitleOffsetMs).orEmpty()
        _clock.value = PlayerClock(skipping ?: pos, dur, if (upcoming == null) exo.bufferedPosition else pos + exo.totalBufferedDuration)
        // While skips add up the video is about to be elsewhere: nothing comes up or gets skipped until it's there.
        if (skipping != null) {
            if (lines != st.lines) _state.update { it.copy(lines = lines) }
            return
        }
        val ticks = pos * 10_000
        // A movie with picks keeps its credits: the end-of-movie screen comes up over them instead (nor are they
        // skipped while the picks may still come).
        val movie = st.item?.type == BaseItemKind.MOVIE
        val picking = movie && st.picks.isNotEmpty()
        // So does an episode with the Up next card (credits set to skip by themselves still do, and it comes up after them).
        val upNext = upNextCard && st.item?.type == BaseItemKind.EPISODE && st.next != null
        val keepsCredits = picking || (movie && moviePicksOn && !session.offline && after?.isCompleted == false) ||
            (upNext && skipMode(MediaSegmentType.OUTRO) != "auto")
        val seg = st.segments.firstOrNull {
            ticks >= it.startTicks && ticks < it.endTicks - TICKS_PER_SECOND && skipMode(it.type) != "off" && !(keepsCredits && it.type == MediaSegmentType.OUTRO)
        }
        if (seg != null && skipMode(seg.type) == "auto" && seg.id !in skipped) {
            skipped += seg.id
            introSkipped(seg)
            seekTo(seg.endTicks / 10_000)
            return
        }
        val skip = seg?.takeIf { s -> s.id !in skipped }
        if (lines != st.lines || skip != st.skip) _state.update { it.copy(lines = lines, skip = skip) }
        if (picking && dur > 0 && !st.ended && st.ask == null && skipMode(MediaSegmentType.OUTRO) != "off") {
            val credits = st.segments.firstOrNull { it.type == MediaSegmentType.OUTRO }?.let { it.startTicks / 10_000 }
            val flow = endFlowAt(endFlow, pos, moviePicksAt(dur, credits))
            if (flow != endFlow) setEndFlow(flow)
        }
        // (Not for the last instant, when the credits were skipped to the very end: onEnded goes on from there.)
        if (upNext && dur > 0 && !st.ended && st.ask == null && st.pickLeft != 0 && dur - pos > 1_000 && skipMode(MediaSegmentType.OUTRO) != "off") {
            val flow = endFlowAt(endFlow, pos, upNextAt(dur, creditsMs(dur)))
            if (flow != endFlow) setEndFlow(flow)
        }
    }

    private fun skipMode(type: MediaSegmentType): String = when (type) {
        MediaSegmentType.INTRO -> prefs?.skipIntro ?: "button"
        MediaSegmentType.RECAP, MediaSegmentType.PREVIEW -> prefs?.skipRecap ?: "button"
        MediaSegmentType.OUTRO -> prefs?.skipCredits ?: "button"
        else -> "off"
    }

    private suspend fun loadSegments(it: BaseItemDto) {
        if (session.offline) return _state.update { s -> s.copy(segments = offline.entry(offlineKey, it.id)?.segments.orEmpty()) }
        val segments = runCatching {
            withIo { session.api.mediaSegmentApi.getItemSegments(it.id).content.items }
        }.getOrDefault(emptyList())
        _state.update { s -> s.copy(segments = segments) }
    }

    private suspend fun loadBars(it: BaseItemDto) {
        if (it.type == BaseItemKind.TV_CHANNEL || it.mediaType == MediaType.AUDIO || session.offline) return
        val bars = runCatching { withIo { trickplayBars(session.api, session.userId, it) } }.getOrNull()?.takeIf { it.any } ?: return
        if (item?.id == it.id) _state.update { s -> s.copy(bars = bars) }
    }

    private suspend fun loadEpisodes(it: BaseItemDto) {
        if (it.type != BaseItemKind.EPISODE) return
        val seriesId = it.seriesId ?: return
        if (session.offline) return savedEpisodes(it, seriesId)
        runCatching {
            val all = withIo {
                session.api.showApi.getEpisodes(
                    seriesId = seriesId, userId = session.userId,
                    fields = listOf(ItemFields.OVERVIEW, ItemFields.PRIMARY_IMAGE_ASPECT_RATIO), enableUserData = true,
                ).content.items
            }
            val seasons = withIo { session.api.showApi.getSeasons(seriesId = seriesId, userId = session.userId).content.items }
            val i = all.indexOfFirst { e -> e.id == it.id }
            _state.update { s ->
                s.copy(
                    next = all.getOrNull(i + 1),
                    seasons = seasons,
                    episodes = all.filter { e -> e.seasonId == it.seasonId },
                )
            }
        }
    }

    /** Offline: the show's saved episodes, its seasons that have some, and the saved one after [it]. */
    private fun savedEpisodes(it: BaseItemDto, seriesId: UUID) {
        val all = offline.list(offlineKey)
        val eps = all.filter { e -> e.done && e.isEpisode && e.item.seriesId == seriesId }.sortedWith(OfflineLibrary.EpisodeOrder)
        val seasons = offline.show(offlineKey, seriesId.toString())?.seasons?.filter { s -> eps.any { e -> e.item.seasonId == s.id } }
            ?: eps.mapNotNull { e -> e.season }.distinctBy { s -> s.id }
        _state.update { s ->
            s.copy(
                next = OfflineLibrary.nextEpisode(all, it)?.let(::localItem),
                seasons = seasons,
                episodes = eps.filter { e -> e.item.seasonId == it.seasonId }.map(::localItem),
            )
        }
    }

    /**
     * What to offer at a movie's end (not for trailers before it, nor with the suggestions turned off): the plugin's
     * picks, its collection's next film first; Jellyfin's similar titles without the plugin (or with an older one).
     */
    private suspend fun loadPicks(it: BaseItemDto) {
        if (it.type != BaseItemKind.MOVIE || !moviePicksOn || session.offline) return
        val fields = listOf(ItemFields.GENRES, ItemFields.PRIMARY_IMAGE_ASPECT_RATIO)
        val picks = session.seedyApi?.let { seedy -> runCatching { withIo { seedy.moviePicks(it.id, 3, fields) } }.getOrNull() }
            ?: runCatching {
                withIo { session.api.libraryApi.getSimilarItems(itemId = it.id, userId = session.userId, limit = 8, fields = fields).content.items }
            }.getOrDefault(emptyList())
        _state.update { s -> if (s.item?.id == it.id) s.copy(picks = moviePicks(picks, it)) else s }
    }

    /** A channel's programme on now, refreshed every minute while it plays. */
    private fun followProgram(channelId: UUID) {
        jobs += scope.launch {
            while (isActive) {
                val program = runCatching { withIo { session.api.liveTvApi.getChannel(channelId, session.userId).content.currentProgram } }.getOrNull()
                _state.update { it.copy(program = program ?: it.program) }
                delay(60_000)
            }
        }
    }

    /** The episodes of another season, for the Episodes panel's season switcher. */
    suspend fun season(seasonId: UUID): List<BaseItemDto> {
        val seriesId = item?.seriesId ?: return emptyList()
        if (session.offline) {
            return offline.list(offlineKey).filter { e -> e.done && e.item.seriesId == seriesId && e.item.seasonId == seasonId }
                .sortedWith(OfflineLibrary.EpisodeOrder).map(::localItem)
        }
        return runCatching {
            withIo {
                session.api.showApi.getEpisodes(
                    seriesId = seriesId, userId = session.userId, seasonId = seasonId,
                    fields = listOf(ItemFields.OVERVIEW, ItemFields.PRIMARY_IMAGE_ASPECT_RATIO), enableUserData = true,
                ).content.items
            }
        }.getOrDefault(emptyList())
    }

    private fun report() {
        scope.launch {
            starting?.join()
            reportNow { streams.reportProgress(it) }
        }
    }

    private suspend fun reportNow(send: suspend (Streams.Report) -> Unit) {
        val r = report(position()) ?: return
        keepPlace(r, _clock.value.durationMs, _state.value.segments)
        if (!session.offline) send(r)
    }

    /** What plays and how, at [positionMs]; null while nothing does. */
    private fun report(positionMs: Long): Streams.Report? {
        val it = item ?: return null
        val s = stream ?: return null
        return Streams.Report(it, s, positionMs * 10_000, !exo.playWhenReady, exo.playbackParameters.speed, _state.value.subtitleIndex)
    }

    /**
     * A saved title keeps its place on this device too (the offline pages and Continue watching read it); offline,
     * the server gets it once it's back. Watched from its credits (or its last tenth) on.
     */
    private suspend fun keepPlace(r: Streams.Report, durationMs: Long, segments: List<MediaSegmentDto>) {
        if (offline.entry(offlineKey, r.item.id)?.done != true) return
        val dur = durationMs.takeIf { it > 0 } ?: ((r.item.runTimeTicks ?: 0L) / 10_000)
        val at = r.positionTicks / 10_000
        val credits = segments.firstOrNull { it.type == MediaSegmentType.OUTRO && it.startTicks / 10_000 >= dur / 2 }?.let { it.startTicks / 10_000 - 2_000 }
        val played = dur > 0 && (at >= dur * 9 / 10 || (credits != null && at >= credits))
        offline.saveProgress(offlineKey, r.item.id, if (played) 0 else r.positionTicks, played, synced = !session.offline)
    }

    /**
     * This title stops, without waiting for the server to hear of it: the next one opens meanwhile, or the screen is
     * gone. [finished]: report the stop at the end, so the server marks the video watched.
     */
    private fun stopReporting(finished: Boolean = false) {
        val r = report(if (finished) _clock.value.durationMs else position())
        dropSkips()
        fitting?.cancel()
        starting?.cancel()
        r?.let { tellStop(it, told = started, letGo = true) }
        dropUpcoming()
        started = false
        stream = null
    }

    /**
     * Sends a stop on its own, after the reports before it: the place kept here (for a saved title), the server told
     * when it knew this title played ([told]), and with [letGo] its conversion ended and the tuner a channel holds freed.
     */
    private fun tellStop(r: Streams.Report, told: Boolean, letGo: Boolean) {
        val duration = _clock.value.durationMs
        val segments = _state.value.segments
        val before = listOfNotNull(lastStop, starting)
        lastStop = CoroutineScope(Dispatchers.IO).launch {
            before.joinAll()
            keepPlace(r, duration, segments)
            if (session.offline) return@launch
            if (told) streams.reportStopped(r)
            if (!letGo) return@launch
            streams.stopEncoding(r.stream)
            streams.closeLive(r.stream)
        }
    }

    /** What the system's media controls show: the title, its show and episode, and its picture. */
    private fun metadata(it: BaseItemDto): MediaMetadata {
        val images = Images(session.api, offline::art)
        val art = if (it.type == BaseItemKind.TV_CHANNEL) images.primary(it, 512) else images.landscape(it, 960)
        return MediaMetadata.Builder()
            .setTitle(it.name)
            .setArtist(if (it.type == BaseItemKind.EPISODE) listOfNotNull(it.seriesName, it.episodeTag.ifEmpty { null }).joinToString(" · ") else null)
            .setArtworkUri(art?.let { a -> if (a.startsWith("/")) Uri.fromFile(File(a)) else Uri.parse(a) })
            .build()
    }

    /**
     * Reports the stop, ends any conversion and lets the decoder go: when the screen closes, or sooner when another
     * player opens ([OneDecoder]). Twice is fine.
     */
    fun release() {
        if (released) return
        released = true
        stopReporting(finishOnRelease)
        scope.cancel()
        exo.removeListener(listener)
        VideoService.stop(context, mediaSession, background)
        mediaSession.release()
        styled?.close()
        styled = null
        OneDecoder.give(exo, putAway)
    }

    /** How [s] plays, for the player's corner; [shown] is a conversion's own picture, once it's there. */
    private fun label(s: ActiveStream, shown: Format? = null): String {
        val converted = s.method == PlayMethod.TRANSCODE
        val method = when {
            s.local -> "Downloaded"
            s.method == PlayMethod.DIRECT_PLAY -> "Direct play"
            s.method == PlayMethod.DIRECT_STREAM -> "Direct stream"
            else -> "Transcoding"
        }
        val v = s.videoStream
        val height = if (converted) shown?.height else v?.height
        val res = (if (converted) shown?.width?.takeIf { it > 0 } else v?.width)?.let { w ->
            when {
                w >= 3800 -> "4K"
                w >= 1900 -> "1080p"
                w >= 1260 -> "720p"
                else -> "${height ?: w}p"
            }
        }
        val range = if (converted && !ColorInfo.isTransferHdr(shown?.colorInfo)) null else when (v?.videoRangeType?.serialName) {
            "HDR10" -> "HDR10"
            "HDR10Plus" -> "HDR10+"
            "HLG" -> "HLG"
            null, "SDR", "Unknown" -> null
            else -> "Dolby Vision"
        }
        val channels = s.audioStreams.firstOrNull { it.index == s.audioIndex }?.channels?.let {
            when (it) {
                1 -> "Mono"
                2 -> "Stereo"
                6 -> "5.1"
                8 -> "7.1"
                else -> "$it ch"
            }
        }
        val picture = listOfNotNull(res, range).joinToString(" ")
        return listOf(method, picture, channels).filter { !it.isNullOrBlank() }.joinToString(" · ")
    }

    private suspend fun <T> withIo(block: suspend () -> T): T = withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
}

/** A stream hands over to the next one with at least this much left to play: the time to get the first of it. */
private const val HANDOVER_MS = 3_000L

/** A better stream takes over at most this far on, whatever is loaded already: the time to get well into it. */
private const val HANDOVER_UP_MS = 30_000L

/** The screen's longer side in pixels: "Screen size" for the largest picture when converting. */
private fun screenWidth(context: Context): Int? {
    val dm = context.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return null
    val mode = dm.mode
    return maxOf(mode.physicalWidth, mode.physicalHeight).takeIf { it > 0 }
}

/** Device capabilities don't change while the app runs; reading the decoder list takes a moment. */
object CapabilitiesCache {
    @Volatile private var caps: Capabilities? = null

    /** (One reading at a time: a Play during [warm] waits for what's left of it, rather than starting over.) */
    fun get(context: Context): Capabilities = caps ?: synchronized(this) {
        caps ?: Capabilities.detect(context.applicationContext).also { caps = it }
    }

    /**
     * Reads them on a thread of their own before the first Play, which would otherwise wait for them on the main thread.
     * ExoPlayer's own lists of the usual decoders too, which it keeps. Again costs nothing.
     */
    @OptIn(UnstableApi::class)
    fun warm(context: Context) {
        if (caps != null) return
        thread(name = "seedy-codecs", isDaemon = true) {
            runCatching {
                get(context)
                for (mime in listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265, MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_E_AC3)) {
                    MediaCodecUtil.warmDecoderInfoCache(mime, false, false)
                }
            }
        }
    }
}
