import { useEffect, useMemo, useRef, useState } from 'preact/hooks';
import { ApiError, get } from '../api/client';
import { PLAYER_FIELDS, getEpisodes, getItem, getMediaSegments, getMoviePicks } from '../api/jellyfin';
import { castTarget } from '../lib/cast';
import { isAudioItem } from '../audio/api';
import { holdSession, playItem, playTracks, releaseSession } from '../audio/engine';
import { resolvePlayable } from '../screens/browse/parts';
import { chapterImageUrl, primaryUrl } from '../api/images';
import type { PlaybackPrefs, SubtitlePrefs } from '../api/seedy';
import { savePrefsPatch as queuePrefs } from '../screens/me/prefs';
import type { BaseItem, MediaSegment, MediaSource, MediaStream } from '../api/types';
import { currentUserId, DEFAULT_SUBTITLES, meStore, playbackPrefs, userStore } from '../lib/app-state';
import {
  endsAt, episodeTag, seasonEpisodeLong, secondsToTicks, ticksToSeconds, timeLeft, timecode
} from '../lib/format';
import { sendOrigin } from '../lib/origin';
import { on } from '../lib/remote';
import { afterClick } from '../lib/remote-screen';
import { back, navigate, useLocation } from '../lib/router';
import { safeLocal, useStore } from '../lib/store';
import { t as tr } from '../lib/i18n';
import { Icon, SeekIcon, volumeIcon } from '../ui/icons';
import { Medu } from '../ui/medu';
import { toast } from '../ui/overlay';
import { loadAss } from './ass';
import { loadAssFonts, packedFontFiles, releaseAssFonts } from './ass-fonts';
import { closestTrack, lastTracks, trackSig } from './carry';
import { ChaptersPanel } from './ChaptersPanel';
import { Compare } from './Compare';
import { TEXT_SUB_CODECS } from './device-profile';
import { EndOfMovie, type TileRect } from './EndOfMovie';
import { EpisodesPanel } from './EpisodesPanel';
import { externalApps, openExternal } from './external';
import { keyAction } from './keys';
import { cropRect, useBlackBars, useViewport } from './bars';
import { MediaBridge } from './media';
import { useNativeCues } from './native-cues';
import { PausedOverlay } from './PausedOverlay';
import {
  activeAudio, audioStreams, errorCopy, nextAttempt, PlaybackError, PlaybackSession, qualityBitrate, resLabel, subtitleFormat, subtitleStreams,
  subtitleUrl, videoStream, type ActiveStream, type FailedPart, type QualityId, type StreamOptions
} from './playback';
import { loadPgs } from './pgs';
import { Scrubber, VolumeSlider } from './Scrubber';
import {
  applyCastQuality, AUTO_BITRATE, autoBitrate, bitrateLabel, customPlayback, detectLocation, deviceStore, locationStore, profileOptions,
  resolveStyle, seekSteps, stillRule, segmentMode, setSubtitleStyle, SIZE_FROM_PREFS, SIZE_TO_PREFS, softPlayerSlow,
  type NetworkLocation, type SubtitleStyle
} from './settings';
import { recordMoment } from '../screens/wrapped/api';
import { StillWatching } from './StillWatching';
import { SubtitleLayer, type LoadedSubtitles } from './SubtitleLayer';
import { loadCues, type Cue } from './subtitles';
import {
  bindSyncPlayer, groupLoading, groupPaused, inGroup, leaveGroup, reportBuffering, reportReady, requestPause, requestQueue,
  requestSeek, requestUnpause, syncStore
} from './syncplay';
import { CastMenu, WatchTogether } from './TopMenus';
import { TracksPanel, channelsLabel, subtitleTitle, type TracksTab } from './TracksPanel';
import { EdgeProgress, UpNext } from './UpNext';
import { useWakeLock } from './wake-lock';
import { LivePlayer } from './LivePlayer';
import { sendToDevice } from '../ui/cast-menu';
import { toggleFullscreen as toggleFullscreenOf, useFullscreen } from '../lib/fullscreen';
import { pipSupported, saveVolume, setVolume as setMediaVolume, toggleMute as toggleMediaMute, togglePip as togglePipOf } from './controls';
import { BackButton, NAME_TIP, PBtn, PlayerTitle } from './parts';
import { itemTitle, useTitle } from '../lib/title';
import { isOffline } from '../offline/mode';

/* ───────────────────────── Route entry ───────────────────────── */

interface Params {
  t: string | null;
  restart: boolean;
  from: string | null;
  queue: string[];
  /* Trailers before a movie (cinema mode): the movie they lead to, and the trailers still to come. */
  preroll: string | null;
  pre: string[];
  /* The movie after its trailers: don't look for trailers again. */
  noIntros: boolean;
}

const fromParam = (from: string | null) => (from ? '&from=' + encodeURIComponent(from) : '');
const prerollPath = (ids: string[], movieId: string, from: string | null) =>
  `/play/${ids[0]}?restart=1&preroll=${movieId}${ids.length > 1 ? '&pre=' + ids.slice(1).join(',') : ''}${fromParam(from)}`;
const afterPrerollPath = (movieId: string, from: string | null) => `/play/${movieId}?restart=1&intros=0${fromParam(from)}`;

/* Where this tab was playing, so refreshing the player carries on from there. Neither the address can say (the
   experimental player's reload into an isolated page leaves its start time there, "from the beginning" leaves
   restart=1) nor the server, whose resume point moves every 10 s and only once 5% of the title has played. Kept for
   the tab (sessionStorage), and read by the first player of a page that was reloaded on it. */
const SPOT_KEY = 'seedy.playerSpot';
let spotRead = false;
function saveSpot(id: string, seconds: number) {
  try { sessionStorage.setItem(SPOT_KEY, JSON.stringify({ id, seconds })); } catch { /* refused: a refresh resumes as before */ }
}
function reloadSpot(id: string): number | null {
  if (spotRead) return null;
  const nav = performance.getEntriesByType?.('navigation')[0] as PerformanceNavigationTiming | undefined;
  if (!nav || (nav.type !== 'reload' && nav.type !== 'back_forward') || new URL(nav.name).pathname !== window.location.pathname) return null;
  try {
    const spot = JSON.parse(sessionStorage.getItem(SPOT_KEY) ?? 'null') as { id?: string; seconds?: number } | null;
    return spot?.id === id && typeof spot.seconds === 'number' && Number.isFinite(spot.seconds) ? spot.seconds : null;
  } catch {
    return null;
  }
}

export function Player({ id }: { id: string }) {
  const loc = useLocation();
  const params = useMemo<Params>(() => ({
    t: loc.query.get('t'),
    restart: loc.query.get('restart') === '1',
    from: loc.query.get('from'),
    queue: (loc.query.get('queue') ?? '').split(',').map((s) => s.trim()).filter(Boolean),
    preroll: loc.query.get('preroll'),
    pre: (loc.query.get('pre') ?? '').split(',').map((s) => s.trim()).filter(Boolean),
    noIntros: loc.query.get('intros') === '0'
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }), []);
  const [state, setState] = useState<{ item?: BaseItem; error?: Error }>({});
  useTitle(itemTitle(state.item));
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let alive = true;
    setState({});
    getItem(id, PLAYER_FIELDS).then(
      async (item) => {
        if (!alive) return;
        // Songs, albums, artists, music playlists and audiobooks play in the audio player, over the page they came from.
        if (isAudioItem(item) && !castTarget.get()) {
          // Another app may hand over a whole queue (remote Play with several songs).
          if (item.Type === 'Audio' && params.queue.length) void playTracks([item.Id, ...params.queue], 0, { startTicks: params.t ? Number(params.t) || 0 : undefined });
          else void playItem(item, { startTicks: params.t ? Number(params.t) || 0 : undefined });
          back('/');
          return;
        }
        // Books open in the reader.
        if (item.Type === 'Book') {
          navigate(`/read/${item.Id}`, { replace: true, force: true });
          return;
        }
        // A show, season, collection, album or playlist: play what it leads to (resume point, next up, first track).
        if (!isPlayable(item)) {
          const target = await resolvePlayable(item).catch(() => undefined);
          if (!alive) return;
          if (target && target.Id !== item.Id) {
            const q = new URLSearchParams(window.location.search);
            navigate(`/play/${target.Id}${q.toString() ? '?' + q.toString() : ''}`, { replace: true, force: true });
            return;
          }
        }
        // "Play on" another device from the header: hand the title over instead of playing here.
        const target = castTarget.get();
        if (target && isPlayable(item)) {
          const spot = reloadSpot(item.Id);
          const ticks = spot !== null ? secondsToTicks(spot) : params.t ? Number(params.t) || 0 : params.restart ? 0 : item.UserData?.PlaybackPositionTicks ?? 0;
          if (await sendToDevice(target, [item.Id], ticks)) applyCastQuality(target.Id);
          if (alive) back('/');
          return;
        }
        // "Trailers before a movie": play the intros the server has for it first, when starting from the top.
        const custom = customPlayback(meStore.get().prefs?.custom);
        const fromTop = reloadSpot(item.Id) === null
          && (params.t !== null && params.t !== '' ? Number(params.t) === 0 : params.restart || !(item.UserData?.PlaybackPositionTicks ?? 0));
        if (custom.cinemaMode && item.Type === 'Movie' && !params.preroll && !params.noIntros && fromTop) {
          const intros = await get<{ Items?: BaseItem[] }>(`/Items/${item.Id}/Intros`, { userId: currentUserId() })
            .then((r) => (r?.Items ?? []).filter((x) => x.Id !== item.Id), () => [] as BaseItem[]);
          if (!alive) return;
          if (intros.length) {
            navigate(prerollPath(intros.map((x) => x.Id), item.Id, params.from), { replace: true, force: true });
            return;
          }
        }
        setState({ item });
      },
      (error: Error) => alive && setState({ error })
    );
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [id, attempt]);

  if (state.error || (state.item && !isPlayable(state.item))) {
    const copy = state.error && isOffline()
      ? { title: tr('Not on this computer'), text: tr('This title isn’t downloaded. It plays once you’re back online.') }
      : state.error
      ? state.error instanceof ApiError && state.error.status === 404
        ? { title: tr('Title not found'), text: tr('It may have been removed from the library.') }
        : { title: tr("Couldn't load this title"), text: state.error.message || tr('The server did not answer.') }
      : { title: tr('Nothing to play here'), text: tr('Pick an episode or a movie to start watching.') };
    return (
      <div class="pl-root">
        <ErrorPanel {...copy} onRetry={() => setAttempt((a) => a + 1)} onBack={() => back('/')} backLabel={tr('Back')} />
      </div>
    );
  }
  if (!state.item) {
    return (
      <div class="pl-root">
        <div class="pl-top"><BackButton onClick={() => back('/')} /></div>
        <div class="pl-spinner spinner" aria-label={tr('Loading')} />
      </div>
    );
  }
  if (state.item.Type === 'TvChannel') {
    // Live TV: its own player (Player · Live TV board); the address follows the channel without reloading it.
    const prefs: PlaybackPrefs = playbackPrefs();
    return (
      <LivePlayer
        key="live"
        channel={state.item}
        profile={profileOptions(deviceStore.get())}
        bitrateFor={makeBitrateFor(prefs)}
      />
    );
  }
  return <PlayerView key={state.item.Id} item={state.item} params={params} />;
}

const isPlayable = (it: BaseItem) => !it.IsFolder && (it.MediaType === 'Video' || it.MediaType === 'Audio' || !!it.MediaSources?.length);

/* ───────────────────────── Small pieces ───────────────────────── */

/* Playback failed board: Medu has dropped the cable, a plain sentence, the ways out, and what went wrong for whoever
   wants to know. Also used when the title itself can't be loaded. */
interface Fatal { title: string; text: string; details?: string[] }

function ErrorPanel({ title, text, details, onRetry, onBack, backLabel, onOtherVersion }: Fatal & {
  onRetry: () => void; onBack: () => void; backLabel?: string; onOtherVersion?: () => void;
}) {
  const retryRef = useRef<HTMLButtonElement>(null);
  useEffect(() => { retryRef.current?.focus({ preventScroll: true, focusVisible: false } as FocusOptions); }, []);
  return (
    <div class="pl-error">
      <div class="pl-error-box" role="alertdialog" aria-modal="true" aria-labelledby="pl-error-h" aria-describedby="pl-error-text">
        <div class="pl-error-main">
          <Medu mood="oops" size={150} />
          <h2 id="pl-error-h" class="pl-error-title">{title}</h2>
          <p id="pl-error-text" class="pl-error-text">{text}</p>
          <div class="pl-error-actions">
            <button ref={retryRef} type="button" class="btn btn-primary medu-actions-btn" onClick={onRetry}><Icon name="refresh" size={18} />{tr('Try again')}</button>
            {onOtherVersion && <button type="button" class="btn btn-secondary medu-actions-btn" onClick={onOtherVersion}>{tr('Play another version')}</button>}
            <button type="button" class="btn btn-secondary medu-actions-btn" onClick={onBack}>{backLabel ?? tr('Close')}</button>
          </div>
        </div>
        {details && details.length > 0 && (
          <details class="pl-error-details">
            <summary>{tr('Technical details')}</summary>
            <p>{details.map((line, i) => <>{i > 0 && <br />}{line}</>)}</p>
          </details>
        )}
      </div>
    </div>
  );
}

function hdrLabel(range?: string): string {
  if (!range || range === 'SDR' || range === 'Unknown') return '';
  if (range.startsWith('DOVI')) return 'Dolby Vision';
  if (range === 'HDR10Plus') return 'HDR10+';
  return range;
}

function statusText(stream: ActiveStream, isAudio: boolean, vw: number, vh: number): string {
  const s = stream.source;
  const a = activeAudio(stream);
  const ch = channelsLabel(a?.Channels);
  if (isAudio) return [tr(stream.kind), (a?.Codec ?? '').toUpperCase(), ch].filter(Boolean).join(' · ');
  if (stream.kind === 'Transcoding') return [tr('Transcoding'), resLabel(vw, vh)].filter(Boolean).join(' · ');
  if (stream.kind === 'Downloaded') return [tr('Downloaded'), stream.label || resLabel(vw, vh), ch].filter(Boolean).join(' · ');
  const v = videoStream(s);
  const pic = [resLabel(v?.Width, v?.Height), hdrLabel(v?.VideoRangeType)].filter(Boolean).join(' ');
  const how = stream.engine === 'soft' ? tr('Decoded here') : stream.engine === 'remux' ? tr('Repackaged here') : tr(stream.kind);
  return [how, pic, ch].filter(Boolean).join(' · ');
}

/* Whether the server hands this subtitle to Seedy to draw (text, styled, PGS) rather than burning it in. */
const drawnHere = (s: MediaStream) =>
  s.DeliveryMethod ? s.DeliveryMethod === 'External' : s.IsTextSubtitleStream ?? TEXT_SUB_CODECS.has((s.Codec ?? '').toLowerCase());
const isStyledSub = (s?: MediaStream) => !!s && /^(ass|ssa)$/i.test(s.Codec ?? '');

/* Choices that carry over to the next title in this tab. */
const memory: { quality: QualityId | null; speed: number } = { quality: null, speed: 1 };

const NO_CUES: Cue[] = [];

const skippedCopy = (type: string) =>
  tr(type === 'Intro' ? 'Skipped intro' : type === 'Recap' ? 'Skipped recap' : type === 'Preview' ? 'Skipped preview' : type === 'Commercial' ? 'Skipped ad' : 'Skipped');

/* "Still watching?": episodes and movies auto-played in a row, and since when nobody has touched anything. */
const presence = { episodes: 0, movies: 0, since: Date.now(), auto: false };
const resetPresence = () => { presence.episodes = 0; presence.movies = 0; presence.since = Date.now(); };

/* Why "Still watching?" came up, and what it holds back. */
interface Ask { next: BaseItem; pick: boolean; byTime: boolean; count: number; movies: boolean; minutes: number }

const prefQuality = (q: PlaybackPrefs['maxQuality']): QualityId => (q === '4k' || q === '1080p' || q === '720p' ? q : 'auto');

/* The bitrate to ask for at quality [q]: "Auto" is this device's limit where it is now (home or away), under the
   profile's cap. */
function makeBitrateFor(prefs: PlaybackPrefs) {
  const cap = prefs.maxQuality !== 'auto' ? qualityBitrate(prefQuality(prefs.maxQuality)) : null;
  return (q: QualityId, loc: NetworkLocation = locationStore.get() ?? 'home') => (q === 'auto' ? autoBitrate(deviceStore.get(), loc, cap) : qualityBitrate(q));
}

/* Same stream after the item's streams were re-read (a downloaded subtitle shifts indexes). */
function remapIndex(oldSrc: MediaSource | undefined, newSrc: MediaSource | undefined, index: number | undefined): number | undefined {
  if (index === undefined || index < 0 || !oldSrc || !newSrc) return index;
  const o = oldSrc.MediaStreams?.find((m) => m.Index === index);
  if (!o) return index;
  const n = newSrc.MediaStreams?.find((m) =>
    m.Type === o.Type && m.Codec === o.Codec && m.Language === o.Language && !!m.IsExternal === !!o.IsExternal
    && (m.Title ?? '') === (o.Title ?? '') && (m.Path ?? '') === (o.Path ?? '') && !!m.IsForced === !!o.IsForced);
  return n?.Index ?? index;
}

function useCountdown(active: boolean, running: boolean, seconds: number, onDone: () => void): number | null {
  const [left, setLeft] = useState(seconds);
  const done = useRef(onDone);
  done.current = onDone;
  useEffect(() => { if (active) setLeft(seconds); }, [active, seconds]);
  useEffect(() => {
    if (!active || !running || seconds <= 0) return;
    const t = window.setInterval(() => setLeft((l) => l - 1), 1000);
    return () => window.clearInterval(t);
  }, [active, running, seconds]);
  useEffect(() => {
    if (active && seconds > 0 && left <= 0) done.current();
  }, [active, left, seconds]);
  return active && seconds > 0 ? Math.max(0, left) : null;
}

type Panel = { kind: 'tracks'; tab: TracksTab } | { kind: 'chapters' } | { kind: 'episodes' } | null;
type Flow = 'idle' | 'shown' | 'dismissed';

interface MediaState {
  time: number;
  paused: boolean;
  waiting: boolean;
  buffered: number;
  volume: number;
  muted: boolean;
  rate: number;
  vw: number;
  vh: number;
  ended: boolean;
  mediaDuration: number;
}

/* ───────────────────────── The player ───────────────────────── */

function PlayerView({ item: initialItem, params }: { item: BaseItem; params: Params }) {
  const me = useStore(meStore);
  const user = useStore(userStore);
  const dev = useStore(deviceStore);
  const sync = useStore(syncStore);
  const prefs: PlaybackPrefs = playbackPrefs(me.prefs);
  const custom = customPlayback(me.prefs?.custom);
  const steps = seekSteps(dev, prefs);
  const isPreroll = !!params.preroll;
  const [item, setItem] = useState(initialItem);
  const itemRef = useRef(item);
  itemRef.current = item;
  const isAudio = item.MediaType === 'Audio';
  const isEpisode = item.Type === 'Episode';
  const isMovie = item.Type === 'Movie';
  useTitle(itemTitle(item));

  /* Two <video>s, one behind the other: another stream of the title loads on the one behind and takes over from there. */
  const videos = [useRef<HTMLVideoElement>(null), useRef<HTMLVideoElement>(null)];
  const [front, setFront] = useState(0);
  const mediaRef = videos[front];
  /* Where the experimental player draws, and what the controls drive: the <video> element or that player. */
  const softRef = useRef<HTMLDivElement>(null);
  const bridgeRef = useRef<MediaBridge | null>(null);
  const media = () => (bridgeRef.current ??= new MediaBridge(mediaRef.current!));
  const sessRef = useRef<PlaybackSession | null>(null);
  const ms0 = item.MediaSources?.[0];
  const startSeconds = useMemo(() => {
    const total = ticksToSeconds(item.RunTimeTicks);
    const spot = reloadSpot(item.Id);
    spotRead = true;
    if (spot !== null && !(total && spot > total - 10)) return spot;
    if (params.t !== null && params.t !== '') return ticksToSeconds(Number(params.t) || 0);
    if (params.restart) return 0;
    const pos = ticksToSeconds(item.UserData?.PlaybackPositionTicks);
    return total && pos > total - 10 ? 0 : pos;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  const [quality, setQuality] = useState<QualityId>(memory.quality ?? 'auto');
  const bitrateFor = makeBitrateFor(prefs);
  /* Same kind of tracks as the last episode of this show ("Keep my audio/subtitle choice"). */
  const initialTracks = useMemo(() => {
    let audioIndex = ms0?.DefaultAudioStreamIndex;
    let subtitleIndex = ms0?.DefaultSubtitleStreamIndex ?? -1;
    const cfg = user?.Configuration;
    if (isEpisode && item.SeriesId && lastTracks.seriesId === item.SeriesId && ms0) {
      if (cfg?.RememberAudioSelections !== false && lastTracks.audio) audioIndex = closestTrack(audioStreams(ms0), lastTracks.audio) ?? audioIndex;
      if (cfg?.RememberSubtitleSelections !== false && lastTracks.sub) {
        subtitleIndex = lastTracks.sub === 'off' ? -1 : closestTrack(subtitleStreams(ms0), lastTracks.sub) ?? subtitleIndex;
      }
    }
    return { audioIndex, subtitleIndex };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  const optsRef = useRef<StreamOptions>({
    mediaSourceId: ms0?.Id,
    audioIndex: initialTracks.audioIndex,
    subtitleIndex: initialTracks.subtitleIndex,
    maxBitrate: bitrateFor(quality),
    auto: quality === 'auto',
    startSeconds,
    profile: profileOptions(dev),
    burnWhenConverting: dev.burnInWhenConverting,
    burnSubtitle: dev.subtitleBurnIn === 'styled' && isStyledSub(subtitleStreams(ms0).find((x) => x.Index === initialTracks.subtitleIndex)),
    soft: dev.softPlayer,
    remux: dev.remux
  });
  const lastPos = useRef(startSeconds);
  const [attempt, setAttempt] = useState(0);
  const [stream, setStream] = useState<ActiveStream | null>(null);
  const [fatal, setFatal] = useState<Fatal | null>(null);
  /* How many times the server was asked to convert further before giving up ("Medu tried twice"). */
  const tries = useRef(0);
  /* "Play another version": the version the next start uses. */
  const nextSource = useRef<MediaSource | null>(null);
  const [busy, setBusy] = useState(false);
  /* The server stopped answering mid-stream: what's loaded plays on while the session waits for it. */
  const [away, setAway] = useState(false);
  /* Whether playback should be running (the element pauses by itself on errors and stream switches). */
  const wantPlay = useRef(true);
  const originSent = useRef(false);

  const initialVolume = safeLocal<number>('seedy.volume', me.prefs?.volume ?? 1);
  const [m, setM] = useState<MediaState>({
    time: startSeconds, paused: true, waiting: true, buffered: 0, volume: initialVolume, muted: safeLocal('seedy.muted', false),
    rate: memory.speed, vw: 0, vh: 0, ended: false, mediaDuration: 0
  });

  const [subIndex, setSubIndex] = useState<number>(optsRef.current.subtitleIndex);
  const lastSub = useRef<number>(subIndex >= 0 ? subIndex : -1);
  const [loaded, setLoaded] = useState<LoadedSubtitles | null>(null);
  const [subOffset, setSubOffset] = useState(0);
  const [subPrefs, setSubPrefs] = useState<SubtitlePrefs>(me.prefs?.subtitles ?? DEFAULT_SUBTITLES);
  /* How subtitles look on this device (Settings · Subtitles); the quick S / M / L and lift write to it too. */
  const subStyle: SubtitleStyle = resolveStyle(dev, subPrefs);
  const [pip, setPip] = useState(false);
  /* The run as it was when the question came up (moving the mouse to answer starts a new run). */
  const [ask, setAsk] = useState<Ask | null>(null);
  const [itemVersion, setItemVersion] = useState(0);

  const [panel, setPanel] = useState<Panel>(null);
  const [active, setActive] = useState(true);
  const [scrubbing, setScrubbing] = useState(false);
  const [dragAt, setDragAt] = useState<number | null>(null);
  const [wake, setWake] = useState(0);
  const [pauseScreen, setPauseScreen] = useState(false);
  const [fullscreen] = useFullscreen();
  const [upNext, setUpNext] = useState<Flow>('idle');
  const [endFlow, setEndFlow] = useState<Flow>('idle');
  const [tile, setTile] = useState<TileRect | null>(null);
  /* Once the video has shrunk onto its tile it follows the tile without easing (scrolling, resizing). */
  const [tileSettled, setTileSettled] = useState(false);

  const [segments, setSegments] = useState<MediaSegment[]>([]);
  const [episodes, setEpisodes] = useState<BaseItem[] | null>(null);
  const [queueNext, setQueueNext] = useState<BaseItem | null>(null);
  const [picks, setPicks] = useState<BaseItem[]>([]);
  const [seriesRating, setSeriesRating] = useState<string | undefined>(undefined);
  const skipped = useRef(new Set<string>());

  const duration = ticksToSeconds(stream?.source.RunTimeTicks ?? item.RunTimeTicks) || m.mediaDuration;

  /* ── Side data: segments, episodes, queue, movie picks ── */
  useEffect(() => {
    getMediaSegments(item.Id).then((r) => setSegments(r?.Items ?? []), () => setSegments([]));
    if (isEpisode && item.SeriesId && !item.OfficialRating) {
      getItem(item.SeriesId, []).then((sr) => setSeriesRating(sr.OfficialRating), () => undefined);
    }
    if (isEpisode && item.SeriesId) {
      getEpisodes(item.SeriesId, undefined, { isMissing: false }).then((r) => setEpisodes(r.Items ?? []), () => setEpisodes([]));
    }
    if (params.queue.length) getItem(params.queue[0], ['Overview']).then(setQueueNext, () => setQueueNext(null));
    if (isMovie && custom.moviePicks && !isPreroll) {
      getMoviePicks(item.Id, 3).then((r) => setPicks(r.Items ?? []), () => setPicks([]));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [item.Id]);

  const epIndex = episodes ? episodes.findIndex((e) => e.Id === item.Id) : -1;
  const nextEp = epIndex >= 0 ? episodes![epIndex + 1] ?? null : null;
  const prevEp = epIndex > 0 ? episodes![epIndex - 1] : null;
  const next: BaseItem | null = isPreroll ? null : params.queue.length ? queueNext : nextEp;
  const nextPath = params.queue.length
    ? `/play/${params.queue[0]}${params.queue.length > 1 ? '?queue=' + params.queue.slice(1).join(',') : ''}`
    : nextEp ? `/play/${nextEp.Id}` : null;
  /* After a trailer: the next trailer, or the movie. */
  const prerollNext = params.preroll
    ? params.pre.length ? prerollPath(params.pre, params.preroll, params.from) : afterPrerollPath(params.preroll, params.from)
    : null;

  /* ── Errors ── */
  /* A trailer that won't play mustn't stand between the viewer and the movie: go on to the next one. */
  const skipBrokenPreroll = () => {
    // No session: the player has closed meanwhile, and must not navigate anywhere.
    if (!prerollNext || !sessRef.current) return false;
    sessRef.current.stop({ failed: true });
    navigate(prerollNext, { replace: true });
    return true;
  };
  const fail = (err: unknown) => {
    if (err instanceof Error && err.name === 'AbortError') return;
    if (skipBrokenPreroll()) return;
    if (err instanceof PlaybackError) setFatal(errorCopy(err.code));
    // The proxy in front of the server (502, 504) or the server starting up (503): not a reason the server gave.
    else if (err instanceof ApiError && err.status >= 502 && err.status <= 504) setFatal(errorCopy('network'));
    else if (err instanceof ApiError) setFatal({ title: tr("Couldn't start playback"), text: err.message });
    else setFatal(errorCopy('network'));
    sessRef.current?.stop({ failed: true });
  };
  const onFatal = (code: string, st: ActiveStream, part?: FailedPart) => {
    const s = sessRef.current;
    if (!s) return;
    const me = mediaRef.current?.error;
    console.warn('[seedy] playback error', code, st.method, part ?? '', me ? `${me.code} ${me.message}` : '');
    /* The experimental player couldn't play it, or not fast enough: the server converts it, as without that player.
       ('network': the server stayed away, which converting wouldn't change.) */
    if (st.engine === 'soft' && code !== 'network') {
      const slow = code === 'soft-slow';
      toast(slow && softPlayerSlow()
        ? tr('This device couldn’t keep up again, so the experimental player is now off (Settings › Playback)')
        : slow
          ? tr('This device couldn’t keep up, so the server is converting this video')
          : tr('The experimental player couldn’t play this, so the server is converting it'));
      s.change({ soft: 'off' }).then((ns) => { if (ns && wantPlay.current && !inGroup()) s.play(); }, fail);
      return;
    }
    /* Repackaging here broke down: the server repackages it, as without it (or converts a picture that never shows). */
    if (st.engine === 'remux' && code !== 'network') {
      toast(tr('This couldn’t be played as it is here, so the server is preparing it'));
      s.change({ remux: false, ...(part === 'video' ? { convertVideo: true } : {}) }).then((ns) => { if (ns && wantPlay.current && !inGroup()) s.play(); }, fail);
      return;
    }
    /* A stream the browser said it could play but couldn't: the server converts it, a step further each time. */
    const fallback = code === 'media' ? nextAttempt(s.opts, st.method, part) : null;
    if (fallback) {
      tries.current++;
      s.change(fallback).then((ns) => { if (ns && wantPlay.current && !inGroup()) s.play(); }, fail);
      return;
    }
    if (skipBrokenPreroll()) return;
    s.stop({ failed: true });
    setFatal(failure(code, st, part, me));
  };
  const onFatalRef = useRef(onFatal);
  onFatalRef.current = onFatal;
  /* A player that can't play mustn't hold the group: the others would wait for it until it leaves. */
  useEffect(() => {
    if (!fatal || !inGroup()) return;
    void leaveGroup();
    toast(tr('You left the group so the others can go on'));
  }, [fatal]);

  /* ── Session (re-created on "Try again") ── */
  useEffect(() => {
    const el = media();
    setFatal(null);
    el.volume = Math.max(0, Math.min(1, m.volume));
    el.muted = m.muted;
    let s: PlaybackSession | null = null;
    let cancelled = false;
    // The quality limit depends on whether this device is home or away, so find that out first (once per tab).
    const start = (loc: NetworkLocation) => {
      if (cancelled) return;
      const d = deviceStore.get();
      const other = nextSource.current;
      nextSource.current = null;
      if (other) {
        // Another version starts over: its own default tracks, nothing converted yet.
        const { forceTranscode: _f, convertVideo: _v, convertAudio: _a, ...rest } = optsRef.current;
        optsRef.current = { ...rest, mediaSourceId: other.Id, audioIndex: other.DefaultAudioStreamIndex ?? undefined, subtitleIndex: other.DefaultSubtitleStreamIndex ?? -1 };
      }
      const opts: StreamOptions = {
        ...optsRef.current,
        startSeconds: lastPos.current,
        profile: profileOptions(d),
        burnWhenConverting: d.burnInWhenConverting
      };
      opts.auto = quality === 'auto';
      if (opts.auto) opts.maxBitrate = bitrateFor('auto', loc);
      const sess = new PlaybackSession(itemRef.current, el, {
        onStream: (st) => setStream(st),
        back: () => videos.map((v) => v.current).find((v) => v !== el.video) ?? null,
        onFront: (v) => setFront(videos.findIndex((r) => r.current === v)),
        onFatal: (code, st, part) => onFatalRef.current(code, st, part),
        onAway: (gone, reopened) => {
          setAway(gone);
          if (reopened && wantPlay.current && !inGroup()) sess.play();
        },
        softHost: () => softRef.current,
        isolate: isolateReload,
        together: inGroup
      }, opts);
      s = sess;
      sessRef.current = sess;
      sess.open().then((st) => {
        if (!st) return;
        el.playbackRate = memory.speed;
        if (!inGroup()) sess.play();
        if (!originSent.current && !params.preroll) {
          originSent.current = true;
          sendOrigin(itemRef.current, params.from);
        }
      }, fail);
    };
    const known = locationStore.get();
    if (known) start(known);
    else detectLocation().then(start, () => start('away'));
    const onHide = () => s?.stop();
    window.addEventListener('pagehide', onHide);
    return () => {
      cancelled = true;
      window.removeEventListener('pagehide', onHide);
      if (s) {
        lastPos.current = s.position();
        optsRef.current = { ...s.opts };
        s.release();
        if (sessRef.current === s) sessRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [attempt]);

  /* Where this tab is playing, for a refresh (reloadSpot). */
  useEffect(() => {
    const save = () => {
      const s = sessRef.current;
      if (s) saveSpot(item.Id, s.position());
    };
    const timer = window.setInterval(save, 5000);
    window.addEventListener('pagehide', save);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener('pagehide', save);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  /* The experimental player decodes on several threads only in a cross-origin isolated page, which the server makes
     of a page load that asks for it. Asked once per page: a browser that can't isolate plays on one thread. */
  function isolateReload(seconds: number): boolean {
    const q = new URLSearchParams(window.location.search);
    if (q.get('isolate') === '1') return false;
    q.set('isolate', '1');
    q.set('t', String(secondsToTicks(seconds)));
    q.delete('restart');
    window.location.replace(window.location.pathname + '?' + q.toString());
    return true;
  }

  const retry = () => {
    tries.current = 0;
    setFatal(null);
    setStream(null);
    setAttempt((a) => a + 1);
  };
  const failedSourceId = stream?.source.Id ?? optsRef.current.mediaSourceId ?? ms0?.Id;
  const otherVersion = (item.MediaSources?.length ?? 0) > 1 ? item.MediaSources!.find((x) => x.Id !== failedSourceId) : undefined;
  const playOtherVersion = otherVersion && (() => { nextSource.current = otherVersion; retry(); });

  /* The board's sentence and technical lines for a stream that failed for good. */
  function failure(code: string, st: ActiveStream, part?: FailedPart, me?: MediaError | null): Fatal {
    const copy = errorCopy(code);
    const name = [item.Type === 'Episode' ? item.SeriesName : '', item.Type === 'Episode' ? episodeTag(item) : '', item.Name].filter(Boolean).join(' · ');
    const converting = code === 'media' || code === 'NoCompatibleStream';
    const v = videoStream(st.source);
    const res = resLabel(v?.Width, v?.Height);
    const target = resLabel(undefined, Math.min(v?.Height ?? 0, 1080)) || res;
    return {
      title: converting ? tr('This one won’t play') : copy.title,
      text: converting
        ? (tries.current >= 2 ? tr('The server couldn’t convert {name} for this browser. Medu tried twice.', { name })
          : tr('The server couldn’t convert {name} for this browser.', { name }))
        : copy.text,
      details: [
        [st.kind === 'Transcoding' ? tr('Transcode failed') : st.kind === 'Direct stream' ? tr('Direct stream failed') : tr('Direct play failed'),
          me?.message || (part ? tr('the browser couldn’t decode the {part}', { part: part === 'audio' ? tr('sound') : part === 'video' ? tr('picture') : tr('file') }) : code)].join(' · '),
        [v ? [v.Codec?.toUpperCase(), v.Profile].filter(Boolean).join(' ') + (st.kind === 'Transcoding' ? ' → H.264' : '') : '',
          res ? (st.kind === 'Transcoding' && target !== res ? `${res} → ${target}` : res) : '', new Date().toTimeString().slice(0, 8)].filter(Boolean).join(' · ')
      ]
    };
  }

  /* ── Media element → state, reports, SyncPlay readiness ── */
  const endedRef = useRef<() => void>(() => undefined);
  useEffect(() => {
    const el = media();
    const read = (patch: Partial<MediaState> = {}) => {
      const s = sessRef.current;
      const offset = s?.stream?.timeOffset ?? 0;
      let buffered = 0;
      try {
        for (let i = 0; i < el.buffered.length; i++) {
          if (el.buffered.start(i) <= el.currentTime + 1 && el.buffered.end(i) >= el.currentTime) buffered = el.buffered.end(i) + offset;
        }
      } catch { /* detached */ }
      setM((prev) => ({
        ...prev,
        time: s ? s.position() : el.currentTime,
        paused: el.paused,
        buffered,
        volume: el.volume,
        muted: el.muted,
        rate: el.playbackRate,
        vw: el.videoWidth || prev.vw,
        vh: el.videoHeight || prev.vh,
        mediaDuration: Number.isFinite(el.duration) ? el.duration + offset : prev.mediaDuration,
        ...patch
      }));
    };
    const report = (ev: string) => sessRef.current?.report('progress', ev);
    const handlers: [string, () => void][] = [
      ['timeupdate', () => read()],
      ['progress', () => read()],
      ['durationchange', () => read()],
      ['loadedmetadata', () => read()],
      ['resize', () => read()],
      ['play', () => { read({ ended: false }); report('unpause'); }],
      ['pause', () => { read(); report('pause'); }],
      ['playing', () => { read({ waiting: false, ended: false }); reportReady(); }],
      ['waiting', () => { read({ waiting: true }); if (!el.paused) reportBuffering(); }],
      ['seeking', () => read()],
      ['seeked', () => { read(); report('timeupdate'); reportReady(); }],
      ['canplay', () => { read({ waiting: false }); reportReady(); }],
      ['volumechange', () => {
        read();
        saveVolume(el);
        report('volumechange');
      }],
      ['ratechange', () => { read(); report('ratechange'); }],
      ['ended', () => { read({ ended: true, paused: true }); endedRef.current(); }]
    ];
    handlers.forEach(([ev, fn]) => el.addEventListener(ev, fn));
    return () => handlers.forEach(([ev, fn]) => el.removeEventListener(ev, fn));
  }, []);

  /* ── Subtitle cues ── */
  const source: MediaSource | undefined = stream?.source ?? item.MediaSources?.find((s) => s.Id === optsRef.current.mediaSourceId) ?? ms0;
  const subs = subtitleStreams(source);
  const auds = audioStreams(source);
  const subKey = stream ? `${stream.source.Id}:${stream.burnIn ? 'b' : 't'}` : '';
  useEffect(() => {
    setLoaded(null);
    if (!stream || subIndex < 0 || stream.burnIn) return;
    const st = subs.find((x) => x.Index === subIndex);
    if (!st || !drawnHere(st)) return;
    const ctrl = new AbortController();
    const format = subtitleFormat(st);
    const url = subtitleUrl(item, stream.source, st, format);
    const load: Promise<LoadedSubtitles> = format === 'pgs'
      ? loadPgs(url, ctrl.signal).then((cues) => ({ kind: 'pgs', cues }))
      : format === 'ass'
        ? loadAss(url, ctrl.signal).then((track) => ({ kind: 'ass', track }))
        : loadCues(url, ctrl.signal).then((cues) => ({ kind: 'vtt', cues }));
    load.then((l) => {
      if (ctrl.signal.aborted) return;
      if (l.kind !== 'ass') { setLoaded(l); return; }
      // The file's own fonts follow; lines show in the fallback font until then.
      const ass = { ...l, files: packedFontFiles(item, stream.source) };
      setLoaded(ass);
      void loadAssFonts(ass.track, item, stream.source).then((fonts) => {
        if (fonts.size && !ctrl.signal.aborted) setLoaded((cur) => (cur === ass ? { ...ass, fonts } : cur));
      });
    }, (e: Error) => {
      if (e.name !== 'AbortError') toast(tr("Couldn't load those subtitles"), 'error');
    });
    return () => ctrl.abort();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [subKey, subIndex, itemVersion]);
  useEffect(() => releaseAssFonts, []);

  /* Remember this episode's tracks for the next one. */
  useEffect(() => {
    if (!stream || !isEpisode || !item.SeriesId) return;
    const a = auds.find((x) => x.Index === stream.audioIndex);
    const sb = subs.find((x) => x.Index === subIndex);
    lastTracks.seriesId = item.SeriesId;
    lastTracks.audio = a ? trackSig(a) : null;
    lastTracks.sub = subIndex < 0 ? 'off' : sb ? trackSig(sb) : null;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [stream?.source.Id, stream?.audioIndex, subIndex]);

  /* Browser captions: always with that engine, and in picture in picture / iOS full screen with Auto. */
  useEffect(() => {
    const v = mediaRef.current;
    if (!v) return;
    const on = () => setPip(true);
    const off = () => setPip(!!document.pictureInPictureElement);
    const evs: [string, () => void][] = [
      ['enterpictureinpicture', on], ['leavepictureinpicture', off], ['webkitbeginfullscreen', on], ['webkitendfullscreen', off]
    ];
    evs.forEach(([e, fn]) => v.addEventListener(e, fn));
    return () => evs.forEach(([e, fn]) => v.removeEventListener(e, fn));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [front]);
  const textCues: Cue[] = loaded?.kind === 'vtt' ? loaded.cues : NO_CUES;
  const soft = stream?.engine === 'soft';
  /* (The experimental player has no text tracks: Seedy draws every subtitle over it.) */
  const nativeCues = loaded?.kind === 'vtt' && subIndex >= 0 && !stream?.burnIn && !soft
    && (dev.subtitleEngine === 'browser' || (dev.subtitleEngine === 'auto' && pip));
  /* The viewer's offset, plus how far Lumen's picture runs behind the file's clock (subtitles are timed on the file). */
  const cueShift = subOffset + (stream?.engine === 'remux' ? sessRef.current?.subtitleDelay() ?? 0 : 0);
  useNativeCues(mediaRef.current, textCues, nativeCues, cueShift, subStyle);

  /* ── Actions ── */
  const el = () => media();
  const sess = () => sessRef.current;

  const play = () => {
    wantPlay.current = true;
    if (inGroup()) {
      if (!groupLoading()) void requestUnpause();
      return;
    }
    sess()?.play();
  };
  const pause = () => {
    wantPlay.current = false;
    if (inGroup()) {
      // The group pauses once everyone has loaded; this player stops at once.
      if (groupLoading()) el().pause();
      void requestPause();
      return;
    }
    el().pause();
  };
  const isPaused = () => groupPaused() ?? el().paused;
  const togglePlay = () => (isPaused() ? play() : pause());
  const shownPaused = groupPaused(sync) ?? m.paused;
  const seekTo = (seconds: number) => {
    const t = Math.max(0, Math.min(seconds, duration || seconds));
    if (inGroup()) { void requestSeek(t); return; }
    setM((p) => ({ ...p, time: t }));
    sess()?.seek(t);
  };
  const seekBy = (delta: number) => seekTo((sess()?.position() ?? m.time) + delta);
  const setVolume = (v: number) => setMediaVolume(el(), v);
  const toggleMute = () => toggleMediaMute(el());
  const toggleFullscreen = () => toggleFullscreenOf(mediaRef.current);
  const canPip = !isAudio && typeof document !== 'undefined' && pipSupported();
  const togglePip = () => togglePipOf(() => sess()?.pictureInPicture());

  /* Closes the player, back where it came from or on to [to]. */
  const leavePlayer = (to?: string) => {
    if (inGroup()) void leaveGroup();
    sess()?.stop();
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => undefined);
    if (to) navigate(to, { replace: true });
    else back('/');
  };
  const exit = () => leavePlayer();
  /* In the credits (an Outro segment in the second half) or, without one, the last seconds where Up next opens. */
  const inEndZone = () => {
    if (duration <= 0) return false;
    const outro = segments.find((s) => s.Type === 'Outro' && ticksToSeconds(s.StartTicks) >= duration / 2);
    const from = outro ? ticksToSeconds(outro.StartTicks) : duration - Math.min(25, duration * 0.15);
    return (sess()?.position() ?? 0) >= from - 2;
  };
  const goNext = (fromStart: boolean) => {
    if (!nextPath || !next) return;
    if (inGroup()) { void requestQueue(next.Id, 0); return; }
    /* Moving on from the credits (Up next, its countdown, Next episode) finishes this one, so it doesn't stay in
       Continue watching with the credits left. Earlier on, it keeps its place. */
    if (inEndZone()) sess()?.stop({ ended: true });
    navigate(nextPath + (fromStart ? (nextPath.includes('?') ? '&' : '?') + 'restart=1' : ''), { replace: true });
  };
  /* Leaving "Still watching?": from the credits, this one counts as finished, as moving on would. */
  const doneForNow = (to?: string) => {
    if (inEndZone()) sess()?.stop({ ended: true });
    leavePlayer(to);
  };
  /* Asks whether anyone is still there instead of auto-playing [upcoming] when a ticked rule is met: episodes in a
     row (after an episode), movies in a row (after a movie), or time without touching anything. */
  const askInstead = (upcoming: BaseItem, pick: boolean) => {
    if (inGroup()) return false;
    const sw = custom.stillWatching;
    const minutes = (Date.now() - presence.since) / 60000;
    const movies = isMovie;
    const rule = movies ? stillRule(sw, 'movies') : item.Type === 'Episode' ? stillRule(sw, 'episodes') : 0;
    const count = (movies ? presence.movies : presence.episodes) + 1;
    const byCount = rule > 0 && count >= rule;
    const byTime = stillRule(sw, 'minutes') > 0 && minutes >= stillRule(sw, 'minutes');
    if (!byCount && !byTime) return false;
    if (!el().paused) pause();
    setUpNext('dismissed');
    setEndFlow('dismissed');
    setPanel(null);
    setAsk({ next: upcoming, pick, byTime: byTime && !byCount, count, movies, minutes: Math.round(minutes) });
    recordMoment('stillAsked', item.Id);
    return true;
  };
  /* Auto-play, unless it's time to ask whether anyone is still there. */
  const autoNext = () => {
    if (!next || askInstead(next, false)) return;
    presence.auto = true;
    goNext(true);
  };
  const skipTrailers = () => {
    if (!params.preroll) return;
    sess()?.stop();
    navigate(afterPrerollPath(params.preroll, params.from), { replace: true });
  };
  const goPrev = () => {
    if ((sess()?.position() ?? 0) > 5 || !prevEp) { seekTo(0); return; }
    if (inGroup()) { void requestQueue(prevEp.Id, 0); return; }
    navigate(`/play/${prevEp.Id}?restart=1`, { replace: true });
  };
  const playItem = (it: BaseItem) => {
    if (inGroup()) { void requestQueue(it.Id, 0); return; }
    navigate(`/play/${it.Id}`, { replace: true });
  };
  /* The end-of-movie countdown ran out: the first pick, unless it's time to ask. */
  const autoPick = () => {
    const pick = picks[0];
    if (!pick || askInstead(pick, true)) return;
    presence.auto = true;
    playItem(pick);
  };

  const setSubtitle = (index: number) => {
    const s = sess();
    if (!s) return;
    if (index >= 0) lastSub.current = index;
    const st = subs.find((x) => x.Index === index);
    const d = deviceStore.get();
    /* Burnt in: what the server won't hand over, styled subtitles under "Styled and picture", and anything while
       converting with "Always burn in while converting". */
    const burnStyled = d.subtitleBurnIn === 'styled' && isStyledSub(st);
    const converting = !!stream && stream.method !== 'DirectPlay';
    const needsBurn = !!st && (!drawnHere(st) || burnStyled || (d.burnInWhenConverting && converting));
    setSubIndex(index);
    s.subtitleIndex = index;
    s.opts = { ...s.opts, subtitleIndex: index, burnSubtitle: burnStyled };
    if (needsBurn || stream?.burnIn) {
      setBusy(true);
      s.change({ subtitleIndex: index, burnSubtitle: burnStyled, profile: profileOptions(d), burnWhenConverting: d.burnInWhenConverting }, 'SubtitleTrackChange')
        .catch(fail).finally(() => setBusy(false));
    } else s.report('progress', 'SubtitleTrackChange');
  };
  const toggleSubtitles = () => {
    if (subIndex >= 0) { setSubtitle(-1); return; }
    const pick = lastSub.current >= 0 ? lastSub.current : (source?.DefaultSubtitleStreamIndex ?? -1) >= 0 ? source!.DefaultSubtitleStreamIndex! : subs[0]?.Index;
    if (pick !== undefined && pick >= 0) setSubtitle(pick);
  };
  const setAudio = (index: number) => {
    const s = sess();
    if (!s || index === stream?.audioIndex) return;
    setBusy(true);
    s.change({ audioIndex: index, profile: profileOptions(deviceStore.get()) }, 'AudioTrackChange').catch(fail).finally(() => setBusy(false));
  };
  const chooseQuality = (q: QualityId) => {
    const s = sess();
    memory.quality = q;
    setQuality(q);
    if (!s) return;
    const want = { maxBitrate: bitrateFor(q), auto: q === 'auto' };
    if (want.maxBitrate === stream?.maxBitrate) {
      s.opts = { ...s.opts, ...want };
      return;
    }
    setBusy(true);
    s.change({ ...want, profile: profileOptions(deviceStore.get()) }, 'QualityChange').catch(fail).finally(() => setBusy(false));
  };
  const chooseSpeed = (r: number) => {
    memory.speed = r;
    el().playbackRate = r;
  };
  const updateSubPrefs = (p: SubtitlePrefs) => {
    // The quick S / M / L and lift follow the profile and change this device's look with them.
    const patch: Partial<SubtitleStyle> = {};
    if (p.size !== SIZE_TO_PREFS[subStyle.size]) patch.size = SIZE_FROM_PREFS[p.size];
    if (p.lift !== (subStyle.position === 'lifted')) patch.position = p.lift ? 'lifted' : 'bottom';
    if (Object.keys(patch).length) setSubtitleStyle(patch);
    setSubPrefs(p);
    // The shared prefs queue: quick S / M / L taps reach the server in order.
    void queuePrefs({ subtitles: p });
  };
  const afterSubtitleDownload = async () => {
    const s = sess();
    const fresh = await getItem(item.Id, PLAYER_FIELDS).catch(() => null);
    if (!fresh || !s) return;
    const oldSrc = stream?.source;
    const newSrc = fresh.MediaSources?.find((x) => x.Id === oldSrc?.Id) ?? fresh.MediaSources?.[0];
    const added = subtitleStreams(newSrc).find((n) => n.IsExternal && n.Path && !subtitleStreams(oldSrc).some((o) => o.Path === n.Path));
    s.item = fresh;
    setItem(fresh);
    setItemVersion((v) => v + 1);
    const audioIndex = remapIndex(oldSrc, newSrc, stream?.audioIndex);
    const subtitleIndex = added?.Index ?? remapIndex(oldSrc, newSrc, subIndex) ?? -1;
    setBusy(true);
    try {
      await s.change({ audioIndex, subtitleIndex });
      s.subtitleIndex = subtitleIndex;
      setSubIndex(subtitleIndex);
      if (subtitleIndex >= 0) lastSub.current = subtitleIndex;
    } catch (e) {
      fail(e);
    } finally {
      setBusy(false);
    }
  };

  /* ── Panels ── */
  const tabGroup = (t: TracksTab) => (t === 'speed' ? 'quality' : t);
  const openTracks = (tab: TracksTab) =>
    setPanel((p) => (p?.kind === 'tracks' && tabGroup(p.tab) === tabGroup(tab) ? null : { kind: 'tracks', tab }));
  const tracksTab = panel?.kind === 'tracks' ? panel.tab : null;

  /* ── Activity: controls hide after 3 s of no input while playing ── */
  const hideTimer = useRef(0);
  const lastWake = useRef(0);
  const poke = () => {
    window.clearTimeout(hideTimer.current);
    const arm = () => {
      hideTimer.current = window.setTimeout(() => {
        /* Keep the controls while one of their menus is open. */
        if (document.querySelector('.popover, .' + NAME_TIP)) arm();
        else setActive(false);
      }, 3000);
    };
    arm();
    setActive(true);
    const now = Date.now();
    if (now - lastWake.current > 400) {
      lastWake.current = now;
      setWake((w) => w + 1);
    }
  };
  const pokeRef = useRef(poke);
  pokeRef.current = poke;
  useEffect(() => {
    const fn = () => pokeRef.current();
    window.addEventListener('pointermove', fn, { passive: true });
    window.addEventListener('pointerdown', fn, { passive: true });
    window.addEventListener('wheel', fn, { passive: true });
    poke();
    return () => {
      window.removeEventListener('pointermove', fn);
      window.removeEventListener('pointerdown', fn);
      window.removeEventListener('wheel', fn);
      window.clearTimeout(hideTimer.current);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  /* Someone is there whenever the player gets a click, a scroll or a key (a mouse that only moves can be a nudge on
     the desk, as on Android where only taps and keys count); an auto-played episode adds to the run. */
  useEffect(() => {
    if (!presence.auto) resetPresence();
    else if (item.Type === 'Movie') presence.movies++;
    else presence.episodes++;
    presence.auto = false;
    const types = ['pointerdown', 'wheel', 'keydown'];
    types.forEach((t) => window.addEventListener(t, resetPresence, { passive: true }));
    return () => types.forEach((t) => window.removeEventListener(t, resetPresence));
  }, []);

  /* ── Pause screen ── */
  useEffect(() => {
    setPauseScreen(false);
    // Stopped by the server going away, not by the viewer.
    if (!shownPaused || away || m.ended || !stream || fatal || panel || upNext === 'shown' || endFlow === 'shown' || scrubbing || ask) return;
    if (prefs.pauseScreenSeconds <= 0) return;
    const t = window.setTimeout(() => setPauseScreen(true), prefs.pauseScreenSeconds * 1000);
    return () => window.clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [shownPaused, away, m.ended, wake, !!stream, !!fatal, panel, upNext, endFlow, scrubbing, prefs.pauseScreenSeconds, !!ask]);

  /* The screen stays on while a video plays; paused, the computer may sleep as usual. */
  useWakeLock(!isAudio && !!stream && !fatal && !m.paused && !m.ended);

  /* ── Media segments: skip buttons, auto-skip, credits → Up next / end of movie ── */
  const t = m.time;
  const segOf = (type: string) => segments.find((s) => s.Type === type);
  const outro = segOf('Outro');
  const creditsAt = outro ? ticksToSeconds(outro.StartTicks) : null;
  const creditsMode = segmentMode('Outro', prefs, custom);
  let trigger: number | null = null;
  if (duration > 0 && creditsMode !== 'off' && !isAudio && !isPreroll) {
    if (next) trigger = creditsAt ?? duration - Math.min(25, duration * 0.15);
    else if (isMovie && picks.length) trigger = creditsAt ?? duration - Math.min(120, Math.max(20, duration * 0.1));
  }

  /* Intros, recaps, previews and ads: skipped, offered with a button, or left alone, as set per kind. */
  const skipMode = (type: string) => segmentMode(type, prefs, custom);
  const skippable = segments.find((s) => {
    if (s.Type === 'Outro' || s.Type === 'Unknown' || skipMode(s.Type) === 'off') return false;
    const a = ticksToSeconds(s.StartTicks);
    const b = ticksToSeconds(s.EndTicks);
    return t >= a && t < b - 1;
  });
  const skipLabel = (type: string) => tr(type === 'Intro' ? 'Skip intro' : type === 'Recap' ? 'Skip recap' : type === 'Preview' ? 'Skip preview' : type === 'Commercial' ? 'Skip ad' : 'Skip');
  /* Credits without anything to go on to: a plain "Skip credits". */
  const inOutro = !!outro && t >= ticksToSeconds(outro.StartTicks) && t < ticksToSeconds(outro.EndTicks) - 1;
  const creditsSkip = outro && !next && !(isMovie && picks.length) && creditsMode === 'button' && inOutro;

  useEffect(() => {
    if (!stream || m.ended) return;
    if (skippable && skipMode(skippable.Type) === 'auto' && !skipped.current.has(skippable.Id)) {
      skipped.current.add(skippable.Id);
      if (skippable.Type === 'Intro') recordMoment('introSkipped', item.Id, (ticksToSeconds(skippable.EndTicks) - t) * 1000);
      seekTo(ticksToSeconds(skippable.EndTicks));
      toast(skippedCopy(skippable.Type));
      return;
    }
    // Credits set to Skip with nothing to go on to: jump past them.
    if (outro && inOutro && creditsMode === 'auto' && !next && !(isMovie && picks.length) && !skipped.current.has(outro.Id)) {
      skipped.current.add(outro.Id);
      seekTo(ticksToSeconds(outro.EndTicks));
      toast(tr('Skipped credits'));
      return;
    }
    if (trigger === null) return;
    if (t >= trigger) {
      if (next && upNext === 'idle') {
        if (creditsMode === 'auto' && creditsAt !== null && !inGroup() && (prefs.autoPlayNext || params.queue.length)) {
          toast(tr('Skipped credits'));
          setUpNext('dismissed');
          autoNext();
        } else {
          setUpNext('shown');
          setPanel(null);
        }
      } else if (!next && isMovie && picks.length && endFlow === 'idle') {
        setEndFlow('shown');
        setPanel(null);
      }
    } else if (t < trigger - 2) {
      if (upNext !== 'idle') setUpNext('idle');
      if (endFlow !== 'idle') setEndFlow('idle');
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [Math.floor(t * 2), trigger, !!stream, skippable?.Id, next?.Id, picks.length]);

  endedRef.current = () => {
    const s = sess();
    if (prerollNext) {
      s?.stop({ ended: true });
      navigate(prerollNext, { replace: true });
      return;
    }
    if (next && (prefs.autoPlayNext || params.queue.length)) {
      s?.stop({ ended: true });
      autoNext();
      return;
    }
    if (next && upNext !== 'shown' && !ask) {
      // Auto-play is off: offer the next episode instead of leaving.
      s?.stop({ ended: true });
      setUpNext('shown');
      return;
    }
    if (isMovie && picks.length) {
      s?.stop({ ended: true });
      setEndFlow('shown');
      return;
    }
    if (upNext === 'shown') { s?.stop({ ended: true }); return; }
    s?.stop({ ended: true });
    exit();
  };

  const upNextShown = upNext === 'shown' && !!next;
  const endShown = endFlow === 'shown' && isMovie && picks.length > 0;
  const upCount = useCountdown(upNextShown && prefs.autoPlayNext && !ask, !m.paused || m.ended, prefs.upNextSeconds, autoNext);
  const endCount = useCountdown(endShown && !ask, !m.paused || m.ended, prefs.moviePicksSeconds, autoPick);

  /* ── SyncPlay binding ── */
  useEffect(() => bindSyncPlayer({
    itemId: item.Id,
    play: () => sess()?.play(),
    pause: () => media().pause(),
    seek: (sec) => {
      const s = sess();
      if (s && Math.abs(s.position() - sec) > 0.5) s.seek(sec);
    },
    position: () => sess()?.position() ?? 0,
    paused: () => media().paused,
    load: (id, sec) => navigate(`/play/${id}?t=${secondsToTicks(sec)}`, { replace: true }),
    stop: () => {
      media().pause();
      toast(tr('The group stopped playback'));
    }
  }), [item.Id]);

  /* ── Keyboard ── */
  const keyRef = useRef<(e: KeyboardEvent) => void>(() => undefined);
  keyRef.current = (e: KeyboardEvent) => {
    const a = keyAction(e);
    const isBack = a === 'escape' || a === 'remoteBack';
    /* Esc closes the player (Settings · Controls lists it so); a remote's Back only does with "Back button closes
       the player" on this device, and otherwise hides the controls. */
    const leave = a === 'escape' || (a === 'remoteBack' && dev.backClosesPlayer);
    if (ask) {
      if (isBack) { e.preventDefault(); doneForNow(); }
      return;
    }
    if (pauseScreen) {
      if (leave) { e.preventDefault(); exit(); return; }
      if (a || e.key.length === 1) { e.preventDefault(); setPauseScreen(false); poke(); }
      return;
    }
    if (!isBack) poke();
    if (!a) return;
    if (endShown && !isBack) return;
    e.preventDefault();
    switch (a) {
      case 'toggle': togglePlay(); break;
      case 'back': seekBy(-steps.back); break;
      case 'forward': seekBy(steps.forward); break;
      case 'volUp': setVolume((el().muted ? 0 : el().volume) + 0.05); break;
      case 'volDown': setVolume(el().volume - 0.05); break;
      case 'mute': toggleMute(); break;
      case 'fullscreen': toggleFullscreen(); break;
      case 'subtitles': toggleSubtitles(); break;
      case 'next': goNext(false); break;
      case 'skip':
        if (skipBtn) skipBtn.go();
        else if (upNextShown) goNext(true);
        break;
      case 'escape':
      case 'remoteBack':
        if (panel) { setPanel(null); poke(); }
        else if (leave) exit();
        else if (document.fullscreenElement) void document.exitFullscreen().catch(() => undefined);
        else if (!endShown) {
          window.clearTimeout(hideTimer.current);
          if (!m.paused) setActive(false);
        }
        break;
    }
  };
  useEffect(() => {
    const fn = (e: KeyboardEvent) => keyRef.current(e);
    window.addEventListener('keydown', fn);
    return () => window.removeEventListener('keydown', fn);
  }, []);

  /* ── Remote control from other Jellyfin apps ── */
  const remoteRef = useRef<{ playstate: (d: any) => void; general: (d: any) => void }>({ playstate: () => undefined, general: () => undefined });
  /* What a remote asked for shows on the phone at once: the state goes to the server right after (a media event may
     not come, or come late), and a play the browser refuses (no click on this page yet) asks for one instead of
     doing nothing. */
  const remotePlay = () => {
    play();
    window.setTimeout(() => {
      if (wantPlay.current && el().paused && !inGroup()) afterClick(play, tr('Click anywhere on this page to resume'));
    }, 1500);
  };
  const reportSoon = () => window.setTimeout(() => sess()?.report('progress', 'remote'), 400);
  remoteRef.current = {
    playstate: (d: { Command?: string; SeekPositionTicks?: number }) => {
      reportSoon();
      switch (d?.Command) {
        case 'Pause': pause(); break;
        case 'Unpause': remotePlay(); break;
        case 'PlayPause': if (isPaused()) remotePlay(); else pause(); break;
        case 'Stop': exit(); break;
        case 'Seek': if (d.SeekPositionTicks !== undefined) seekTo(ticksToSeconds(d.SeekPositionTicks)); break;
        case 'NextTrack': goNext(false); break;
        case 'PreviousTrack': goPrev(); break;
        case 'FastForward': seekBy(steps.forward); break;
        case 'Rewind': seekBy(-steps.back); break;
      }
    },
    general: (d: { Name?: string; Arguments?: Record<string, string> }) => {
      const args = d?.Arguments ?? {};
      reportSoon();
      switch (d?.Name) {
        case 'SetVolume': setVolume(Number(args.Volume ?? 100) / 100); break;
        case 'VolumeUp': setVolume(el().volume + 0.05); break;
        case 'VolumeDown': setVolume(el().volume - 0.05); break;
        case 'ToggleMute': toggleMute(); break;
        case 'Mute': el().muted = true; break;
        case 'Unmute': el().muted = false; break;
        case 'SetAudioStreamIndex': setAudio(Number(args.Index)); break;
        case 'SetSubtitleStreamIndex': setSubtitle(Number(args.Index)); break;
        case 'ToggleFullscreen': {
          // A phone's Full screen: the browser may want a click on this page first.
          const root = document.documentElement;
          if (document.fullscreenElement || !root.requestFullscreen) { toggleFullscreen(); break; }
          root.requestFullscreen().catch(() => afterClick(toggleFullscreen, tr('Click anywhere on this page to go full screen')));
          break;
        }
        case 'SendKey': {
          // A phone's Mini player: picture in picture (Jellyfin has no command for it).
          if (args.Key !== 'PictureInPicture' || !canPip) break;
          if (document.pictureInPictureElement) { void document.exitPictureInPicture().catch(() => undefined); break; }
          const opened = sess()?.pictureInPicture();
          opened?.catch(() => afterClick(togglePip, tr('Click anywhere on this page to open the mini player')));
          break;
        }
        case 'SetMaxStreamingBitrate': {
          const b = Number(args.MaxBitrate);
          const q = b >= 80_000_000 ? '4k' : b >= 20_000_000 ? '1080p' : b >= 8_000_000 ? '720p' : b > 0 ? '480p' : 'auto';
          chooseQuality(q);
          break;
        }
        case 'DisplayMessage': {
          const text = [args.Header, args.Text].filter(Boolean).join(': ');
          if (text) toast(text, 'ok', Number(args.TimeoutMs) || 5000);
          break;
        }
      }
    }
  };
  useEffect(() => {
    const offs = [
      on('Playstate', (d) => remoteRef.current.playstate(d)),
      on('GeneralCommand', (d) => remoteRef.current.general(d))
    ];
    return () => offs.forEach((off) => off());
  }, []);

  /* ── Media Session (OS media keys, lock screen) ── */
  const msRef = useRef({ play, pause, seekBy, seekTo, goNext, goPrev });
  msRef.current = { play, pause, seekBy, seekTo, goNext, goPrev };
  useEffect(() => {
    const nav = navigator as Navigator & { mediaSession?: MediaSession };
    if (!nav.mediaSession || typeof MediaMetadata === 'undefined') return;
    holdSession();
    const art = primaryUrl(item, 512);
    try {
      nav.mediaSession.metadata = new MediaMetadata({
        title: item.Name,
        artist: isEpisode ? `${item.SeriesName ?? ''} · ${episodeTag(item)}` : item.AlbumArtist ?? item.Artists?.[0] ?? '',
        album: item.SeasonName ?? item.Album ?? '',
        artwork: art ? [{ src: art, sizes: '512x512' }] : []
      });
    } catch { /* unsupported */ }
    const set = (a: MediaSessionAction, fn: MediaSessionActionHandler | null) => { try { nav.mediaSession!.setActionHandler(a, fn); } catch { /* unsupported action */ } };
    set('play', () => msRef.current.play());
    set('pause', () => msRef.current.pause());
    set('seekbackward', (d) => msRef.current.seekBy(-(d.seekOffset ?? steps.back)));
    set('seekforward', (d) => msRef.current.seekBy(d.seekOffset ?? steps.forward));
    set('seekto', (d) => { if (d.seekTime !== undefined) msRef.current.seekTo(d.seekTime); });
    set('nexttrack', next ? () => msRef.current.goNext(false) : null);
    set('previoustrack', prevEp ? () => msRef.current.goPrev() : null);
    return releaseSession;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [item.Id, next?.Id, prevEp?.Id]);
  useEffect(() => {
    const nav = navigator as Navigator & { mediaSession?: MediaSession };
    if (!nav.mediaSession?.setPositionState || !duration) return;
    try { nav.mediaSession.setPositionState({ duration, position: Math.min(duration, m.time), playbackRate: m.rate || 1 }); } catch { /* ignore */ }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [Math.floor(m.time / 5), duration, m.rate]);

  /* ── Derived view state ── */
  const overlayOwnsScreen = upNextShown || endShown || pauseScreen || !!ask;
  const controlsVisible = !overlayOwnsScreen && !fatal && (isAudio || m.paused || active || panel !== null || scrubbing);
  const remaining = Math.max(0, duration - m.time);
  const fraction = duration ? m.time / duration : 0;
  const chapters = item.Chapters ?? [];
  const subtitlesOn = subIndex >= 0;
  const currentSub = subs.find((s) => s.Index === subIndex);
  const skipBtn: { label: string; go: () => void; pinned: boolean } | null = isPreroll
    ? { label: tr('Skip trailers'), go: skipTrailers, pinned: true }
    : skippable && skipMode(skippable.Type) === 'button'
      ? { label: skipLabel(skippable.Type), go: () => {
        if (skippable.Type === 'Intro') recordMoment('introSkipped', item.Id, (ticksToSeconds(skippable.EndTicks) - t) * 1000);
        seekTo(ticksToSeconds(skippable.EndTicks));
      }, pinned: t - ticksToSeconds(skippable.StartTicks) < 8 }
      : creditsSkip && outro
        ? { label: tr('Skip credits'), go: () => seekTo(ticksToSeconds(outro.EndTicks)), pinned: t - ticksToSeconds(outro.StartTicks) < 8 }
        : null;
  const autoCap = bitrateFor('auto');
  const ext = dev.externalPlayer && !isAudio ? externalApps() : [];

  const topName = isEpisode ? item.SeriesName ?? item.Name : isAudio ? item.Album ?? item.Name : item.Name;
  const topSub = isEpisode ? seasonEpisodeLong(item) : isAudio ? item.AlbumArtist ?? item.Artists?.[0] ?? '' : item.ProductionYear ? String(item.ProductionYear) : '';
  /* Episodes: the show's name gives way, "S1 E3" stays. */
  const overline: { lead?: string; tail?: string } = isEpisode
    ? { lead: item.SeriesName ?? undefined, tail: episodeTag(item) }
    : { lead: isAudio
      ? [item.AlbumArtist ?? item.Artists?.[0], item.Album].filter(Boolean).join(' · ')
      : [item.ProductionYear, ...(item.Genres ?? []).slice(0, 2)].filter(Boolean).join(' · ') };
  const quickStatus = stream ? statusText(stream, isAudio, m.vw, m.vh) : '';
  const currentQuality = stream ? resLabel(m.vw || videoStream(stream.source)?.Width, m.vh || videoStream(stream.source)?.Height) : '';
  const canFindSubs = !isAudio && !!(user?.Policy?.IsAdministrator || user?.Policy?.EnableSubtitleManagement || me.isAdmin);
  const searchLang = user?.Configuration?.SubtitleLanguagePreference || 'eng';
  const art = isAudio ? primaryUrl(item, 800) : undefined;
  const volIcon = volumeIcon(m.volume, m.muted);

  useEffect(() => {
    setTileSettled(false);
    if (!endShown) return;
    const t = window.setTimeout(() => setTileSettled(true), 650);
    return () => window.clearTimeout(t);
  }, [endShown]);

  /* Black bars baked into the frame leave the screen when it is wider than the frame (not with burnt-in subtitles,
     which may sit in them). */
  const bars = useBlackBars(item, source?.Id, !isAudio && !stream?.burnIn, () => (soft ? null : mediaRef.current));
  const viewport = useViewport();
  const crop = bars && !endShown
    ? cropRect(bars, m.vw || videoStream(source)?.Width || 0, m.vh || videoStream(source)?.Height || 0, viewport.w, viewport.h)
    : null;
  /* The zoom eases in once; after that the frame follows the window without easing. */
  const [cropSettled, setCropSettled] = useState(false);
  useEffect(() => {
    setCropSettled(false);
    if (!bars) return;
    const t = window.setTimeout(() => setCropSettled(true), 650);
    return () => window.clearTimeout(t);
  }, [bars]);

  const box = endShown && tile ? tile : crop;
  const videoStyle = box
    ? { left: box.left + 'px', top: box.top + 'px', width: box.width + 'px', height: box.height + 'px' }
    : undefined;
  const settled = endShown ? tileSettled : !!crop && cropSettled;

  const rootCls = [
    'pl-root',
    controlsVisible ? '' : 'is-chrome-hidden',
    !controlsVisible && !overlayOwnsScreen && !fatal && !isAudio ? 'is-idle' : '',
    overlayOwnsScreen ? 'is-overlay' : '',
    endShown ? 'is-end' : '',
    isAudio ? 'is-audio' : ''
  ].filter(Boolean).join(' ');

  const lastPointer = useRef('mouse');
  const swallowClick = useRef(false);
  /* Lifted subtitles clear the control block (300 px on the board; more when controls wrap). */
  const bottomRef = useRef<HTMLDivElement>(null);
  const [lift, setLift] = useState(300);
  useEffect(() => {
    const el = bottomRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => setLift(Math.max(300, Math.round(el.offsetHeight + 24))));
    ro.observe(el);
    return () => ro.disconnect();
  }, [endShown, upNextShown]);

  return (
    <div class={rootCls} style={{ '--sub-lift': lift + 'px' } as Record<string, string>}>
      {isAudio && (
        <div class="pl-audio" aria-hidden="true">
          {art && <div class="pl-audio-bg" style={{ backgroundImage: `url("${art}")` }} />}
          <div class="pl-audio-art">{art ? <img src={art} alt="" /> : <Icon name="music" size={64} />}</div>
        </div>
      )}

      {videos.map((ref, i) => (
        <video
          key={i}
          ref={ref}
          class={'pl-video' + (endShown ? ' is-tile' : '') + (settled ? ' is-settled' : '') + (i !== front ? ' is-back' : '')
            + (isAudio || soft || (i !== front && endShown) ? ' is-hidden' : '')}
          style={videoStyle}
          playsInline
          preload="auto"
          aria-label={i === front ? item.Name : undefined}
          aria-hidden={i === front ? undefined : 'true'}
        />
      ))}
      <div
        ref={softRef}
        class={'pl-video pl-soft' + (endShown ? ' is-tile' : '') + (settled ? ' is-settled' : '') + (soft ? '' : ' is-hidden')}
        style={videoStyle}
        role={soft ? 'img' : undefined}
        aria-label={soft ? item.Name : undefined}
        aria-hidden={soft ? undefined : 'true'}
      />

      <div
        class="pl-hit"
        onPointerDown={(e) => {
          lastPointer.current = e.pointerType;
          /* A click that only closes an open menu shouldn't also pause. */
          swallowClick.current = !!document.querySelector('.popover, .' + NAME_TIP);
        }}
        onClick={() => {
          if (swallowClick.current) { swallowClick.current = false; return; }
          if (panel) { setPanel(null); return; }
          if (lastPointer.current === 'touch' && !controlsVisible) { poke(); return; }
          togglePlay();
        }}
        onDblClick={() => { if (!isAudio) toggleFullscreen(); }}
      />

      {/* "Every video (for testing)": the usual player on the right of a bar that moves. */}
      {soft && dev.softPlayer === 'always' && !endShown && sessRef.current && (
        <Compare item={item} master={media()} opts={sessRef.current.opts} describe={(st, w, h) => statusText(st, false, w, h)} />
      )}

      {panel && <div class="pl-dim" aria-hidden="true" />}
      <div class="pl-grad-top pl-fade" aria-hidden="true" />
      <div class="pl-grad-bottom pl-fade" aria-hidden="true" />

      {subtitlesOn && !stream?.burnIn && loaded && (
        <SubtitleLayer
          subs={loaded}
          time={m.time - cueShift}
          clock={dev.subtitleAnimations && bridgeRef.current ? { media: bridgeRef.current, offset: (stream?.timeOffset ?? 0) - cueShift } : undefined}
          style={subStyle}
          lifted={controlsVisible}
          lift={lift}
          hidden={endShown || pauseScreen || !!ask || (nativeCues && loaded.kind === 'vtt')}
          fit={dev.pictureFit}
          videoWidth={m.vw || videoStream(source)?.Width || 0}
          videoHeight={m.vh || videoStream(source)?.Height || 0}
          frame={crop}
        />
      )}

      {!fatal && !endShown && (!stream || busy || (m.waiting && !m.paused) || (away && wantPlay.current && media().paused) || groupLoading(sync)) && <div class="pl-spinner spinner" aria-label={tr('Loading')} />}
      {away && !fatal && (
        <div class="pl-away" role="status">
          <span class="status-pill is-pending"><span class="pip" />{tr('Reconnecting to the server…')}</span>
        </div>
      )}

      {!endShown && !upNextShown && (
        <header class="pl-top">
          <div class="pl-top-left pl-fade">
            <BackButton onClick={exit} />
            <div class="pl-top-titles">
              <span class="pl-top-name">{topName}</span>
              {topSub && <span class="pl-top-sub">{topSub}</span>}
            </div>
          </div>
          <div class="pl-top-right pl-fade">
            {quickStatus && (
              <span class={'status-pill' + (stream?.kind === 'Transcoding' ? ' is-pending' : '')} title={stream ? tr(stream.kind) : undefined}>
                <span class="pip" />{quickStatus}
              </span>
            )}
            <WatchTogether itemId={item.Id} position={() => sess()?.position() ?? 0} />
            <CastMenu
              itemId={item.Id}
              position={() => sess()?.position() ?? 0}
              tracks={() => ({ mediaSourceId: stream?.source.Id, audioStreamIndex: stream?.audioIndex, subtitleStreamIndex: subIndex })}
              onCast={(id) => { applyCastQuality(id); sess()?.stop(); back('/'); }}
              external={ext.length ? {
                apps: ext,
                open: (app) => { pause(); openExternal(app, item, stream?.source ?? source); }
              } : undefined}
            />
          </div>
        </header>
      )}

      {!endShown && !upNextShown && (
        <div ref={bottomRef} class="pl-bottom">
          <div class="pl-info">
            <div class="pl-titles pl-fade">
              <PlayerTitle lead={overline.lead} tail={overline.tail} name={item.Name ?? ''} visible={controlsVisible} />
              {duration > 0 && <span class="pl-ends">{endsAt(remaining, m.rate)} · {timeLeft(Math.ceil(remaining / 60) * 60)}</span>}
            </div>
            {skipBtn && (
              <button
                type="button"
                class={'btn btn-primary is-compact pl-skip' + (skipBtn.pinned ? '' : ' pl-fade')}
                onClick={skipBtn.go}
              >
                {skipBtn.label}
                <Icon name="skip" size={20} />
              </button>
            )}
          </div>

          <div class="pl-fade">
            <Scrubber
              item={item}
              time={m.time}
              duration={duration}
              buffered={m.buffered}
              chapters={chapters}
              segments={segments}
              mediaSourceId={source?.Id}
              onSeek={seekTo}
              onScrub={setScrubbing}
              onDrag={setDragAt}
              chapterImage={(i) => chapters[i]?.ImageTag ? chapterImageUrl(item.Id, i, chapters[i].ImageTag!, 320) : undefined}
            />
          </div>
          <div class="pl-times pl-fade">
            <span>{timecode(dragAt ?? m.time)}</span>
            <span>{timecode(duration)}</span>
          </div>

          <div class="pl-controls pl-fade">
            <div class="pl-left">
              <button type="button" class="btn player-btn is-primary" aria-label={shownPaused ? tr('Play') : tr('Pause')} onClick={togglePlay}>
                <Icon name={shownPaused ? 'play' : 'pause'} size={22} />
              </button>
              <PBtn label={tr('Back {n} seconds', { n: steps.back })} onClick={() => seekBy(-steps.back)}>
                <SeekIcon dir="back" seconds={steps.back} />
              </PBtn>
              <PBtn label={tr('Forward {n} seconds', { n: steps.forward })} onClick={() => seekBy(steps.forward)}>
                <SeekIcon dir="forward" seconds={steps.forward} />
              </PBtn>
              <PBtn label={isEpisode ? tr('Next episode') : tr('Next')} icon="nextEpisode" onClick={() => goNext(false)} hidden={!next} />
              <div class="pl-volume">
                <PBtn label={m.muted || m.volume === 0 ? tr('Unmute') : tr('Mute')} icon={volIcon} onClick={toggleMute} />
                <VolumeSlider value={m.volume} muted={m.muted} onChange={setVolume} />
              </div>
            </div>
            <div class="pl-right">
              {!isAudio && (
                <PBtn
                  label={subtitlesOn && currentSub ? tr('Subtitles: {track}', { track: subtitleTitle(currentSub) }) : tr('Subtitles: Off')}
                  onClick={() => openTracks('subtitles')}
                  expanded={tracksTab === 'subtitles'}
                >
                  <Icon name="subtitles" size={22} />
                  {subtitlesOn && tracksTab !== 'subtitles' && <span class="dot" aria-hidden="true" />}
                </PBtn>
              )}
              <PBtn label={tr('Audio track')} icon="audio" onClick={() => openTracks('audio')} expanded={tracksTab === 'audio'} hidden={isAudio} />
              <PBtn
                label={tr('Chapters')}
                icon="chapters"
                onClick={() => setPanel((p) => (p?.kind === 'chapters' ? null : { kind: 'chapters' }))}
                expanded={panel?.kind === 'chapters'}
                hidden={isAudio || !chapters.length}
              />
              <PBtn
                label={tr('Episodes')}
                icon="episodes"
                onClick={() => setPanel((p) => (p?.kind === 'episodes' ? null : { kind: 'episodes' }))}
                expanded={panel?.kind === 'episodes'}
                hidden={!isEpisode}
              />
              <PBtn
                label={tr('Playback settings')}
                icon="sliders"
                onClick={() => openTracks('quality')}
                expanded={tracksTab === 'quality' || tracksTab === 'speed'}
              />
              <PBtn label={document.pictureInPictureElement ? tr('Exit picture in picture') : tr('Picture in picture')} icon="pip" onClick={togglePip} hidden={!canPip} />
              <PBtn label={fullscreen ? tr('Exit full screen') : tr('Full screen')} icon={fullscreen ? 'exitFullscreen' : 'fullscreen'} onClick={toggleFullscreen} hidden={isAudio} />
            </div>
          </div>
        </div>
      )}

      {panel?.kind === 'tracks' && controlsVisible && (
        <TracksPanel
          tab={panel.tab}
          onTab={(tab) => setPanel({ kind: 'tracks', tab })}
          itemId={item.Id}
          subtitles={subs}
          subtitleIndex={subIndex}
          onSubtitle={setSubtitle}
          audio={auds}
          audioIndex={stream?.audioIndex ?? optsRef.current.audioIndex}
          onAudio={setAudio}
          quality={quality}
          currentQuality={currentQuality}
          autoLimit={autoCap < AUTO_BITRATE ? bitrateLabel(autoCap) : undefined}
          autoLowered={stream?.lowered ? bitrateLabel(stream.lowered) : undefined}
          onQuality={chooseQuality}
          speed={m.rate}
          onSpeed={chooseSpeed}
          subPrefs={{ size: SIZE_TO_PREFS[subStyle.size], lift: subStyle.position === 'lifted' }}
          onSubPrefs={updateSubPrefs}
          offset={subOffset}
          onOffset={setSubOffset}
          canFindSubtitles={canFindSubs}
          searchLanguage={searchLang}
          onDownloaded={afterSubtitleDownload}
          busy={busy}
        />
      )}
      {panel?.kind === 'chapters' && controlsVisible && (
        <ChaptersPanel item={item} chapters={chapters} time={m.time} mediaSourceId={source?.Id} onSeek={(s) => { seekTo(s); }} />
      )}
      {panel?.kind === 'episodes' && controlsVisible && (
        <EpisodesPanel current={item} episodes={episodes} onPlay={(ep) => { setPanel(null); playItem(ep); }} />
      )}

      {upNextShown && next && (
        <>
          <UpNext
            next={next}
            remaining={upCount}
            total={prefs.upNextSeconds}
            onPlay={() => goNext(true)}
            onDismiss={() => { setUpNext('dismissed'); poke(); }}
          />
          <EdgeProgress fraction={fraction} />
        </>
      )}

      {ask && (
        <StillWatching
          item={item}
          next={ask.next}
          count={ask.count}
          movies={ask.movies}
          minutes={ask.minutes}
          byTime={ask.byTime}
          fraction={fraction}
          onContinue={() => {
            recordMoment('stillYes', item.Id);
            resetPresence();
            setAsk(null);
            if (ask.pick) playItem(ask.next);
            else goNext(true);
          }}
          onLeave={() => { recordMoment('stillStop', item.Id); doneForNow(); }}
          onSettings={() => { recordMoment('stillStop', item.Id); doneForNow('/settings/playback'); }}
        />
      )}

      {pauseScreen && <PausedOverlay item={item} rating={item.OfficialRating ?? seriesRating} fraction={fraction} onWake={() => { setPauseScreen(false); poke(); }} />}

      {endShown && (
        <EndOfMovie
          item={item}
          picks={picks}
          creditsLeft={remaining}
          fraction={fraction}
          remaining={endCount}
          total={prefs.moviePicksSeconds}
          onWatchCredits={() => {
            setEndFlow('dismissed');
            if (m.ended) exit();
            else poke();
          }}
          onBack={exit}
          onPlay={playItem}
          onTileRect={setTile}
        />
      )}

      {fatal && <ErrorPanel {...fatal} onRetry={retry} onBack={exit} onOtherVersion={playOtherVersion} />}
      <span class="sr-only" aria-live="polite">{m.paused && stream ? tr('Paused') : ''}</span>
      {!stream && !fatal && <span class="sr-only">{tr('Loading {title}', { title: item.Name ?? '' })}</span>}
    </div>
  );
}
