import { currentUserId, deviceId, get, getSession, SERVER_URL, sessionToken } from '../api/client';
import { getItem, getPublicInfo } from '../api/jellyfin';
import type { BaseItem, ItemsResult, MediaStream, SessionInfo } from '../api/types';
import { deviceStore, resolveStyle, SUB_COLORS, type SubOutline, type SubSize } from '../player/settings';
import { toast } from '../ui/overlay';
import { meStore, userStore } from './app-state';
import { castTarget, GOOGLE_CAST } from './cast';
import { secondsToTicks, ticksToSeconds } from './format';
import { t } from './i18n';
import { createStore, removeLocal, safeLocal, saveLocal } from './store';

/* Google Cast (Chromecast, Google TV, TVs with it built in). Google's script finds the devices and shows the browser's
   own list; the TV opens Jellyfin's receiver app (Settings · Playback, "Chromecast app"), which plays straight from the
   server and tells it what's playing. This sends that app its commands, in the messages Jellyfin's own web app uses,
   and follows what it answers. Only Chrome, Edge and the like can cast, and only from an https page.
   The script comes from Google, so it loads when a "Play on" menu opens (or a cast is on), not with every page. */

const SDK = 'https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1';
const CHANNEL = 'urn:x-cast:com.connectsdk';
/* Jellyfin's stable receiver: what its server hands out by default. */
const RECEIVER = 'F007D354';
/* Set while a cast is on, so a reloaded page joins it again. */
const ACTIVE_KEY = 'seedy.cast.active';
/* The TV says nothing when it can't reach the server: give up waiting after this. */
const START_TIMEOUT = 45_000;

/* ── The parts of Google's sender framework used here ── */

interface CastSession {
  getCastDevice(): { friendlyName?: string };
  sendMessage(channel: string, data: string): Promise<string | undefined>;
  addMessageListener(channel: string, fn: (channel: string, data: string) => void): void;
}
interface CastContext {
  setOptions(o: { receiverApplicationId: string; autoJoinPolicy: string; resumeSavedSession: boolean }): void;
  addEventListener(type: string, fn: (e: { sessionState: string }) => void): void;
  requestSession(): Promise<string | undefined>;
  getCurrentSession(): CastSession | null;
  endCurrentSession(stopCasting: boolean): void;
}
interface RemotePlayer { isMediaLoaded: boolean; playerState: string | null; volumeLevel: number; isMuted: boolean; canControlVolume: boolean }
interface RemoteControl {
  addEventListener(type: string, fn: () => void): void;
  playOrPause(): void;
  setVolumeLevel(): void;
  muteOrUnmute(): void;
}
interface CastFramework {
  CastContext: { getInstance(): CastContext };
  CastContextEventType: { SESSION_STATE_CHANGED: string };
  SessionState: { SESSION_STARTED: string; SESSION_RESUMED: string; SESSION_ENDED: string };
  RemotePlayer: new () => RemotePlayer;
  RemotePlayerController: new (p: RemotePlayer) => RemoteControl;
  RemotePlayerEventType: { ANY_CHANGE: string };
}
type CastWindow = Window & {
  cast?: { framework: CastFramework };
  chrome?: { cast?: { AutoJoinPolicy: { ORIGIN_SCOPED: string } } };
  __onGCastApiAvailable?: (ok: boolean) => void;
};
const win = window as unknown as CastWindow;

/* ── What the app shows ── */

export interface CastMedia {
  id: string;
  title: string;
  type?: string;
  mediaType?: string;
  series?: string;
  season?: number;
  episode?: number;
  image?: { id: string; tag?: string };
  streams: MediaStream[];
  sourceId?: string;
  audio: number | null;
  subtitle: number | null;
  /* Seconds, as of `at` (ms). */
  position: number;
  at: number;
  duration: number;
  paused: boolean;
  loading: boolean;
  hasNext: boolean;
}

export interface CastState {
  /* The script: not asked for, on its way, ready, or refused (an ad blocker, a browser with casting switched off). */
  api: 'off' | 'loading' | 'ready' | 'blocked';
  media: CastMedia | null;
  volume: number;
  muted: boolean;
  canVolume: boolean;
}

export const castStore = createStore<CastState>({ api: 'off', media: null, volume: 1, muted: false, canVolume: false });
const patch = (p: Partial<CastState>) => castStore.set((s) => ({ ...s, ...p }));
const patchMedia = (p: Partial<CastMedia>) => castStore.set((s) => (s.media ? { ...s, media: { ...s.media, ...p } } : s));

/* Where the title is now: the TV reports every second or two, the clock fills in between. */
export function castPosition(m: CastMedia): number {
  const now = m.paused || m.loading ? m.position : m.position + (Date.now() - m.at) / 1000;
  return m.duration ? Math.min(now, m.duration) : now;
}

export function castSupport(): 'yes' | 'browser' | 'insecure' {
  if (!win.chrome) return 'browser';
  if (!window.isSecureContext) return 'insecure';
  return 'PresentationRequest' in window ? 'yes' : 'browser';
}

/* ── Google's script ── */

let context: CastContext | null = null;
let remote: RemotePlayer | null = null;
let control: RemoteControl | null = null;
let session: CastSession | null = null;
let receiver = '';

export function loadGoogleCast() {
  if (castSupport() !== 'yes' || castStore.get().api === 'loading' || castStore.get().api === 'ready') return;
  patch({ api: 'loading' });
  const script = document.createElement('script');
  const blocked = () => {
    if (castStore.get().api !== 'loading') return;
    script.remove();
    patch({ api: 'blocked' });
  };
  win.__onGCastApiAvailable = (ok) => {
    if (!ok || !win.cast || !win.chrome?.cast) { blocked(); return; }
    if (context) return;
    start(win.cast.framework);
    patch({ api: 'ready' });
  };
  script.src = SDK;
  script.onerror = blocked;
  document.head.appendChild(script);
  window.setTimeout(blocked, 15_000);
}

function applyReceiver() {
  const id = deviceStore.get().castReceiver
    || (userStore.get()?.Configuration as { CastReceiverId?: string | null } | undefined)?.CastReceiverId
    || RECEIVER;
  if (id === receiver) return;
  receiver = id;
  context!.setOptions({ receiverApplicationId: id, autoJoinPolicy: win.chrome!.cast!.AutoJoinPolicy.ORIGIN_SCOPED, resumeSavedSession: true });
}

function start(fw: CastFramework) {
  context = fw.CastContext.getInstance();
  context.addEventListener(fw.CastContextEventType.SESSION_STATE_CHANGED, ({ sessionState }) => {
    if (sessionState === fw.SessionState.SESSION_STARTED || sessionState === fw.SessionState.SESSION_RESUMED) attach();
    else if (sessionState === fw.SessionState.SESSION_ENDED) detach();
  });
  remote = new fw.RemotePlayer();
  control = new fw.RemotePlayerController(remote);
  control.addEventListener(fw.RemotePlayerEventType.ANY_CHANGE, onRemote);
  applyReceiver();
}

/* A page opened while a cast is on takes its controls back. */
export function resumeGoogleCast() {
  if (!safeLocal<boolean>(ACTIVE_KEY, false)) return;
  loadGoogleCast();
  window.setTimeout(() => { if (!session) removeLocal(ACTIVE_KEY); }, 20_000);
}

/* ── The session ── */

const device = () => session?.getCastDevice().friendlyName || t('Your TV');

function attach() {
  const next = context?.getCurrentSession() ?? null;
  if (!next || next === session) return;
  session = next;
  next.addMessageListener(CHANNEL, (_channel, data) => { if (session === next) onMessage(data); });
  saveLocal(ACTIVE_KEY, true);
  castTarget.set({ Id: GOOGLE_CAST, DeviceName: device(), Client: 'Google Cast' });
  // The TV answers with what it's playing, if anything.
  send('Identify').catch(() => undefined);
}

function detach() {
  session = null;
  settle();
  window.clearTimeout(gone);
  removeLocal(ACTIVE_KEY);
  patch({ media: null });
  if (castTarget.get()?.Id === GOOGLE_CAST) castTarget.set(null);
}

/* Shows the browser's list of devices (from a click only) and connects to the one picked. */
export async function connectGoogleCast(): Promise<SessionInfo | null> {
  if (!context) return null;
  if (!session) {
    applyReceiver();
    try {
      const error = await context.requestSession();
      if (error) throw error;
    } catch (e) {
      if (e !== 'cancel') toast(t("Couldn't connect to that device"), 'error');
      return null;
    }
    attach();
  }
  return castTarget.get();
}

/* Another device was picked, this one, or the person signed out: the TV stops. */
castTarget.subscribe((target) => {
  if (!session || target?.Id === GOOGLE_CAST) return;
  const playing = castStore.get().media;
  const ending = session;
  settle();
  patch({ media: null });
  const end = () => context?.endCurrentSession(true);
  if (!playing) { end(); return; }
  // Stop first, and leave it a moment to tell the server where the title was left.
  send('Stop').catch(() => undefined).then(() => window.setTimeout(() => { if (session === ending) end(); }, 1000));
});

export const stopGoogleCast = () => { if (castTarget.get()?.Id === GOOGLE_CAST) castTarget.set(null); };

/* ── Commands ── */

/* The address the TV can use: this page's, unless that's only good on this computer. */
async function serverAddress(): Promise<string> {
  const host = new URL(SERVER_URL).hostname;
  if (host !== 'localhost' && host !== '[::1]' && !host.startsWith('127.')) return SERVER_URL;
  return getPublicInfo().then((i) => i.LocalAddress || SERVER_URL, () => SERVER_URL);
}

const EDGES: Record<SubOutline, string> = { none: 'NONE', shadow: 'DROP_SHADOW', outline: 'OUTLINE', raised: 'RAISED' };
const SIZES: Record<SubSize, string> = { small: 'small', normal: 'normal', large: 'large', xlarge: 'extralarge' };

/* Settings · Subtitles, as far as the receiver goes. */
function subtitleAppearance() {
  const s = resolveStyle(deviceStore.get(), meStore.get().prefs?.subtitles);
  return {
    textSize: SIZES[s.size],
    textColor: SUB_COLORS.find((c) => c.value === s.color)?.css ?? '#ffffff',
    textBackground: s.background === 'none' ? 'transparent' : '',
    dropShadow: EDGES[s.outline]
  };
}

async function send(command: string, options: Record<string, unknown> = {}) {
  const to = session;
  if (!to) throw new Error('Not casting');
  const error = await to.sendMessage(CHANNEL, JSON.stringify({
    command,
    options,
    userId: currentUserId(),
    deviceId: deviceId(),
    accessToken: sessionToken(),
    serverAddress: await serverAddress(),
    serverId: getSession()?.serverId,
    receiverName: to.getCastDevice().friendlyName,
    maxBitrate: deviceStore.get().qualityCast || undefined,
    subtitleAppearance: subtitleAppearance()
  }));
  if (error) throw new Error(error);
}

const tell = (command: string, options?: Record<string, unknown>) => {
  send(command, options).catch(() => toast(t("Couldn't reach {device}", { device: device() }), 'error'));
};

/* Tracks to start with; left out, the server picks as usual. -1: no subtitles. */
export interface CastTracks { mediaSourceId?: string; audioStreamIndex?: number; subtitleStreamIndex?: number }

const stub = (i: Pick<BaseItem, 'Id' | 'Name' | 'Type' | 'ServerId' | 'MediaType' | 'IsFolder'>) =>
  ({ Id: i.Id, ServerId: i.ServerId, Name: i.Name, Type: i.Type, MediaType: i.MediaType, IsFolder: !!i.IsFolder });

/* What the TV was last asked to play, until it reports it. */
let starting: { id: string; timer: number } | null = null;
function settle() {
  if (starting) window.clearTimeout(starting.timer);
  starting = null;
}

const same = (a?: string | null, b?: string | null) => (a ?? '').replace(/-/g, '').toLowerCase() === (b ?? '').replace(/-/g, '').toLowerCase();

function expect(media: CastMedia) {
  settle();
  window.clearTimeout(gone);
  starting = {
    id: media.id,
    timer: window.setTimeout(() => {
      starting = null;
      patch({ media: null });
      toast(t('{device} didn’t start playing. It has to reach {server} by itself.', { device: device(), server: new URL(SERVER_URL).host }), 'error', 9000);
    }, START_TIMEOUT)
  };
  patch({ media });
}

/* Plays [ids] on the TV, starting [ticks] in. After an episode the TV goes on with the ones that follow it. */
export async function playOnGoogleCast(ids: string[], ticks: number, tracks: CastTracks = {}) {
  const items = ids.length === 1
    ? [await getItem(ids[0])]
    : (await get<ItemsResult>('/Items', { userId: currentUserId(), ids })).Items.sort((a, b) => ids.indexOf(a.Id) - ids.indexOf(b.Id));
  const first = items[0];
  if (!first) throw new Error('Nothing to play');
  await send('PlayNow', { items: items.map(stub), startPositionTicks: ticks, ...tracks });
  const poster = first.SeriesPrimaryImageTag && first.SeriesId ? { id: first.SeriesId, tag: first.SeriesPrimaryImageTag }
    : first.ImageTags?.Primary ? { id: first.Id, tag: first.ImageTags.Primary }
    : first.AlbumPrimaryImageTag && first.AlbumId ? { id: first.AlbumId, tag: first.AlbumPrimaryImageTag } : undefined;
  expect({
    id: first.Id, title: first.Name, type: first.Type, mediaType: first.MediaType,
    series: first.SeriesName, season: first.ParentIndexNumber, episode: first.IndexNumber, image: poster,
    streams: [], audio: null, subtitle: null,
    position: ticksToSeconds(ticks), at: Date.now(), duration: ticksToSeconds(first.RunTimeTicks), paused: false, loading: true, hasNext: false
  });
}

export const toggleCastPause = () => {
  const m = castStore.get().media;
  if (!m || !control) return;
  patchMedia({ position: castPosition(m), at: Date.now(), paused: !m.paused });
  control.playOrPause();
};

/* A report sent before the jump would pull the bar back: positions are ignored for a moment. */
let soughtAt = 0;
export function seekCast(seconds: number) {
  const m = castStore.get().media;
  if (!m) return;
  const to = Math.max(0, m.duration ? Math.min(seconds, m.duration - 1) : seconds);
  soughtAt = Date.now();
  patchMedia({ position: to, at: soughtAt });
  tell('Seek', { position: to });
}

export const nextOnCast = () => tell('NextTrack');

export function setCastAudio(index: number) {
  patchMedia({ audio: index });
  tell('SetAudioStreamIndex', { index });
}

/* -1: off. */
export function setCastSubtitle(index: number) {
  const m = castStore.get().media;
  if (!m) return;
  if (m.subtitle !== null) {
    patchMedia({ subtitle: index });
    tell('SetSubtitleStreamIndex', { index });
    return;
  }
  // Started without a subtitle choice, the receiver has no text tracks to switch to: play again from here with one.
  const at = castPosition(m);
  send('PlayNow', {
    items: [{ Id: m.id, ServerId: getSession()?.serverId, Name: m.title, Type: m.type, MediaType: m.mediaType, IsFolder: false }],
    startPositionTicks: secondsToTicks(at),
    mediaSourceId: m.sourceId,
    audioStreamIndex: m.audio ?? undefined,
    subtitleStreamIndex: index
  }).then(
    () => expect({ ...m, position: at, at: Date.now(), subtitle: index, loading: true }),
    () => toast(t("Couldn't reach {device}", { device: device() }), 'error')
  );
}

let volumeTimer = 0;
export function setCastVolume(level: number) {
  if (!remote || !control) return;
  patch({ volume: level, muted: false });
  window.clearTimeout(volumeTimer);
  volumeTimer = window.setTimeout(() => {
    volumeTimer = 0;
    if (remote!.isMuted) control!.muteOrUnmute();
    remote!.volumeLevel = level;
    control!.setVolumeLevel();
  }, 120);
}

export const toggleCastMute = () => control?.muteOrUnmute();

/* ── What the TV says ── */

/* Nothing loaded any more: the bar goes, unless something else starts (the next episode, another sound track). */
let gone = 0;
function clearSoon() {
  window.clearTimeout(gone);
  gone = window.setTimeout(() => { if (!starting && !remote?.isMediaLoaded) patch({ media: null }); }, 2500);
}

function onRemote() {
  if (!remote) return;
  const v = volumeTimer ? {} : { volume: remote.volumeLevel, muted: remote.isMuted };
  patch({ ...v, canVolume: remote.canControlVolume });
  if (!castStore.get().media || starting) return;
  if (!remote.isMediaLoaded) clearSoon();
  else patchMedia({ loading: remote.playerState === 'BUFFERING' });
}

interface Report {
  ItemId?: string;
  PlayState?: { PositionTicks?: number; IsPaused?: boolean; AudioStreamIndex?: number | null; SubtitleStreamIndex?: number | null; MediaSourceId?: string };
  NowPlayingItem?: {
    Name?: string; Type?: string; MediaType?: string; SeriesName?: string; IndexNumber?: number; ParentIndexNumber?: number; RunTimeTicks?: number;
    PrimaryImageItemId?: string; PrimaryImageTag?: string; MediaStreams?: MediaStream[];
  };
  NextMediaType?: string;
}

function onReport(r?: Report) {
  if (!r?.ItemId || !r.PlayState || castTarget.get()?.Id !== GOOGLE_CAST) return;
  // Still the last title, before the one just asked for.
  if (starting && !same(starting.id, r.ItemId)) return;
  const prev = castStore.get().media;
  const now = r.NowPlayingItem ?? {};
  const p = r.PlayState;
  const known = prev && same(prev.id, r.ItemId) ? prev : null;
  settle();
  window.clearTimeout(gone);
  const jumping = known && Date.now() - soughtAt < 1500;
  patch({
    media: {
      id: r.ItemId,
      title: now.Name ?? known?.title ?? '',
      type: now.Type ?? known?.type,
      mediaType: now.MediaType ?? known?.mediaType,
      series: now.SeriesName ?? known?.series,
      season: now.ParentIndexNumber ?? known?.season,
      episode: now.IndexNumber ?? known?.episode,
      image: now.PrimaryImageItemId ? { id: now.PrimaryImageItemId, tag: now.PrimaryImageTag } : known?.image,
      streams: now.MediaStreams?.length ? now.MediaStreams : known?.streams ?? [],
      sourceId: p.MediaSourceId ?? known?.sourceId,
      audio: p.AudioStreamIndex ?? null,
      subtitle: p.SubtitleStreamIndex ?? null,
      position: jumping ? known.position : ticksToSeconds(p.PositionTicks),
      at: jumping ? known.at : Date.now(),
      duration: ticksToSeconds(now.RunTimeTicks) || known?.duration || 0,
      paused: !!p.IsPaused,
      loading: remote?.playerState === 'BUFFERING',
      hasNext: !!r.NextMediaType
    }
  });
}

function onMessage(data: string) {
  let msg: { type?: string; message?: string; data?: Report };
  try { msg = typeof data === 'string' ? JSON.parse(data) : data; } catch { return; }
  switch (msg.type) {
    case 'playbackstart':
    case 'playbackprogress':
    case 'playstatechange':
    case 'volumechange':
      onReport(msg.data);
      break;
    case 'playbackstop':
      // Also its answer to Identify, about the title that's playing.
      if (remote?.isMediaLoaded && !starting) onReport(msg.data);
      else clearSoon();
      break;
    case 'connectionerror':
    case 'playbackerror':
      settle();
      patch({ media: null });
      toast(msg.type === 'connectionerror'
        ? t("{device} can't reach your server", { device: device() })
        : t("{device} can't play this title", { device: device() }), 'error', 6000);
      break;
  }
}
