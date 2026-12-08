import {
  ApiError, allowAdoption, blockAdoption, candidateSessions, currentUserId, getSession, sessionFromAuth, setSession, setUnauthorizedHandler, storedSession, type Session
} from '../api/client';
import { castTarget } from './cast';
import * as jf from '../api/jellyfin';
import * as seedy from '../api/seedy';
import type { AuthResult, BaseItem, User } from '../api/types';
import { createStore, forgetSummaries } from './store';
import { setTitleBrand } from './title';
import { clearWatchlist, loadWatchlist } from './watchlist';

/* Subtitles at the normal size, lifted above the controls while they show. */
export const DEFAULT_SUBTITLES: seedy.SubtitlePrefs = { size: 'M', lift: true };

export const DEFAULT_PLAYBACK: seedy.PlaybackPrefs = {
  skipIntro: 'button',
  skipRecap: 'button',
  skipCredits: 'button',
  autoPlayNext: true,
  upNextSeconds: 15,
  moviePicksSeconds: 15,
  seekBackSeconds: 10,
  seekForwardSeconds: 30,
  pauseScreenSeconds: 10,
  maxQuality: 'auto'
};

export const DEFAULT_BRANDING: seedy.Branding = { name: 'Seedy', accent: '#ff9fff', hasLogo: false, logoVersion: '0', signInBackground: 'backdrops' };

const fallbackMe = (): seedy.Me => ({
  isAdmin: false,
  branding: DEFAULT_BRANDING,
  prefs: {
    playback: DEFAULT_PLAYBACK, subtitles: DEFAULT_SUBTITLES, adaptRowOrder: true, hiddenRows: [], hiddenSeeds: [],
    rowOrder: 'auto', rows: [], privacy: { personalRecs: true, countInTop10: true }, notifyRequests: true, custom: {}
  },
  defaults: DEFAULT_PLAYBACK,
  requests: { connected: false, discover: false, upcomingMovies: false, requestButtons: false, requestInSearch: false, canRequest: false, allow4k: false },
  historyEnabled: true,
  pluginVersion: '0.1.0'
});

export const userStore = createStore<User | null>(null);
export const meStore = createStore<seedy.Me>(fallbackMe());

/* The profile's playback settings over the defaults. */
export const playbackPrefs = (prefs: seedy.UserPrefs | undefined = meStore.get().prefs): seedy.PlaybackPrefs => ({ ...DEFAULT_PLAYBACK, ...(prefs?.playback ?? {}) });
export const viewsStore = createStore<BaseItem[]>([]);
export const brandingStore = createStore<seedy.Branding>(DEFAULT_BRANDING);
/* 'offline': the server didn't answer (restarting, network down) — keep the session and offer a retry.
   'offlineMode': no server, but this browser has downloads — Seedy opens them (offline/mode.ts). */
export const bootState = createStore<'booting' | 'signedOut' | 'ready' | 'offline' | 'offlineMode'>('booting');

/* A personal accent (Settings · Display) goes over the server's; Seedy's personal settings install it at start-up. */
let accentFilter: (serverAccent: string) => string = (a) => a;
export function setAccentFilter(fn: (serverAccent: string) => string) {
  accentFilter = fn;
  applyBranding(brandingStore.get());
}

export function applyBranding(b: seedy.Branding) {
  brandingStore.set(b);
  const accent = /^#[0-9a-f]{6}$/i.test(b.accent) ? b.accent : DEFAULT_BRANDING.accent;
  document.documentElement.style.setProperty('--seedy-accent', accentFilter(accent));
  setTitleBrand(b.name);
  setFavicon(seedy.faviconUrl(b));
}

/* The tab icon follows the branding: a new logo (or name, without one) shows without a reload. */
function setFavicon(href: string) {
  let link = document.querySelector<HTMLLinkElement>('link[rel~="icon"]');
  if (!link) {
    link = document.createElement('link');
    link.rel = 'icon';
    document.head.appendChild(link);
  }
  if (link.href !== new URL(href, window.location.href).href) link.href = href;
}

/* The server's own name (Jellyfin's ServerName), remembered so "Can't reach your server" can still say which one. */
const NAME_KEY = 'seedy.serverName';
const savedName = () => { try { return window.localStorage.getItem(NAME_KEY) ?? ''; } catch { return ''; } };
export const serverNameStore = createStore<string>(savedName());
export function loadServerName() {
  return jf.getPublicInfo().then((info) => {
    serverNameStore.set(info.ServerName);
    try { window.localStorage.setItem(NAME_KEY, info.ServerName); } catch { /* private window */ }
  }).catch(() => undefined);
}

export async function loadBranding() {
  try {
    applyBranding(await seedy.getClientBranding());
  } catch {
    applyBranding(DEFAULT_BRANDING);
  }
}

async function loadSignedIn(user: User) {
  userStore.set(user);
  const [me, views] = await Promise.all([
    // Without the plugin's profile, admins must still reach the admin (it's where Seerr gets fixed).
    seedy.getMe().catch(() => ({ ...fallbackMe(), isAdmin: !!user.Policy?.IsAdministrator })),
    jf.getUserViews().then((r) => r.Items).catch(() => [] as BaseItem[])
  ]);
  /* Jellyfin ties the websocket to the app and device a token was made for. On a token borrowed from Jellyfin's web
     app (even an older one) the socket lands in a session of its own, and the admin can't stop or message the player:
     the plugin says so, and Seedy trades it for a token of its own before the socket opens. */
  const current = getSession();
  if (me.borrowedToken && current) {
    const own = await seedy.ownToken().catch(() => null);
    if (own?.accessToken && getSession() === current) setSession({ ...current, token: own.accessToken });
  }
  meStore.set(me);
  applyBranding(me.branding);
  viewsStore.set(views);
  if (me.watchlist) void loadWatchlist();
  bootState.set('ready');
  // What offline mode opens with, should the connection go.
  void import('../offline/mode').then((m) => m.saveSnapshot(user, me, [])).catch(() => undefined);
}

/* Set by the personal settings' save queue: while it still has prefs on the way, a profile refresh keeps the prefs
   already on screen instead of briefly showing the older ones the server returned. */
let prefsBusy = () => false;
export function setPrefsBusyCheck(fn: () => boolean) { prefsBusy = fn; }

export async function refreshMe() {
  try {
    const me = await seedy.getMe();
    meStore.set(prefsBusy() ? { ...me, prefs: meStore.get().prefs } : me);
    applyBranding(me.branding);
  } catch { /* keep the last known profile */ }
}

export async function boot() {
  setUnauthorizedHandler((token) => {
    if (bootState.get() !== 'ready') return;
    // Another tab may have signed in as someone else since; follow it rather than wiping its session.
    const stored = storedSession();
    if (stored && stored.token !== token) {
      window.location.reload();
      return;
    }
    signOutLocal();
  });
  bootState.set('booting');
  void loadServerName();
  await loadBranding();
  for (const s of candidateSessions()) {
    try {
      const user = await jf.getMe(s.token);
      const session: Session = { ...s, userId: user.Id, userName: user.Name };
      setSession(session);
      await loadSignedIn(user);
      return;
    } catch (e) {
      // Only a rejected token means signed out; anything else is the server being away for a moment.
      if (!(e instanceof ApiError) || (e.status !== 401 && e.status !== 403)) {
        const offline = await import('../offline/mode').then((m) => m.offlineAtStart(), () => false);
        if (!offline) bootState.set('offline');
        return;
      }
    }
  }
  setSession(null);
  bootState.set('signedOut');
}

export async function completeSignIn(auth: AuthResult) {
  allowAdoption();
  forgetSummaries();
  setSession(sessionFromAuth(auth));
  await loadSignedIn(auth.User);
}

function signOutLocal() {
  setSession(null);
  userStore.set(null);
  meStore.set(fallbackMe());
  viewsStore.set([]);
  clearWatchlist();
  castTarget.set(null);
  forgetSummaries();
  bootState.set('signedOut');
}

export async function signOut() {
  try { await jf.logout(); } catch { /* token may already be gone */ }
  blockAdoption();
  signOutLocal();
}

export const isAdmin = () => !!userStore.get()?.Policy?.IsAdministrator;
/* The profile may download original files (Jellyfin's "Download media"). */
export const canDownload = (user = userStore.get()) => !!user?.Policy?.EnableContentDownloading;
export { currentUserId };
