import { createPortal } from 'preact/compat';
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks';
import { brandLogoUrl, type Me } from '../../api/seedy';
import { userImageUrl } from '../../api/images';
import { JELLYFIN_WEB } from '../../api/client';
import { brandingStore, meStore, signOut, userStore, viewsStore } from '../../lib/app-state';
import { castTarget } from '../../lib/cast';
import { Link, navigate } from '../../lib/router';
import { useStore } from '../../lib/store';
import { Icon, type IconName } from '../icons';
import { useStickyHeader } from '../sticky';
import { MenuButton, MenuItem, toast } from '../overlay';
import { LibrariesButton, LibrariesSheet, currentView } from './LibrariesMenu';
import { NbIcon, type NbIconName } from './icons';
import { SearchBox } from '../search/SearchBox';
import { CastTargets, useCastSessions } from '../cast-menu';
import './navbar.css';
import { t } from '../../lib/i18n';
import { offlineStore } from '../../offline/mode';
import { downloadSupport } from '../../offline/register';

/* The navigation bar (Navigation bar board): brand; Home, Libraries and Watchlist; a real search box in the
   middle; Requests, cast and the account menu on the right. Over the Home banner and a details hero it sits on the
   art with glass controls; elsewhere it uses the solid controls and a hairline under it. When the box no longer fits
   in the middle (under 1240 px) it becomes the phone's search button by cast, opening the full-screen search; the
   Search page keeps its box, on a row under the bar. On phones (as in the Android app): brand, then search, cast and
   avatar on one row (the Search page adds its box under them), and a tab bar at the bottom. Favorites live in the
   account menu (Watchlist took their place in the bar); a plugin without watchlists keeps them in the bar. */

export function BrandMark({ size = 34 }: { size?: number }) {
  const b = useStore(brandingStore);
  const initial = (b.name || 'S').trim().charAt(0).toUpperCase();
  if (b.hasLogo) {
    return <img src={brandLogoUrl(b.logoVersion)} alt="" class="brand-logo" style={{ height: size + 'px', maxWidth: size * 3 + 'px' }} />;
  }
  return (
    <span class="brand-mark" style={{ width: size + 'px', height: size + 'px', fontSize: Math.round(size * 0.53) + 'px', borderRadius: Math.round(size * 0.29) + 'px' }}>
      {initial}
    </span>
  );
}

export function Brand({ small }: { small?: boolean }) {
  const b = useStore(brandingStore);
  return (
    <Link to="/" aria-label={t('{name} home', { name: b.name || 'Seedy' })} class={'brand' + (small ? ' is-small' : '')}>
      <BrandMark size={small ? 30 : 34} />
      <span class="brand-name">{b.name || 'Seedy'}</span>
    </Link>
  );
}

export type HeaderActive = 'home' | 'watchlist' | 'favorites' | 'history' | 'search' | 'settings' | 'requests' | { viewId: string } | { collectionType: string } | null;

function useMedia(query: string): boolean {
  const [hit, setHit] = useState(() => typeof window !== 'undefined' && !!window.matchMedia?.(query).matches);
  useEffect(() => {
    const mq = window.matchMedia?.(query);
    if (!mq) return;
    const on = () => setHit(mq.matches);
    on();
    mq.addEventListener('change', on);
    return () => mq.removeEventListener('change', on);
  }, [query]);
  return hit;
}
/* The app's phone breakpoint (tokens.css: the gutter drops to 16 px), and where the bar's search box stops fitting
   (navbar.css). */
const PHONE = '(max-width: 720px)';
const COMPACT = '(max-width: 1239px)';

/* Narrower windows drop what matters least until the bar fits on one row (navbar.css, data-fit): 1 the brand's
   name, 2 the Requests label, 3 the nav's padding, 4 its icons, 5 its words for icons. Measured, not breakpoints,
   since translations, the server's name and the current library's name all change the widths. */
const FIT_STEPS = 5;
function useFitBar(ref: { current: HTMLElement | null }, on: boolean, searchRow: boolean) {
  const fit = useRef<() => void>(() => undefined);
  fit.current = () => {
    const bar = ref.current;
    if (!bar) return;
    delete bar.dataset.fit;
    if (!on) return;
    const parts = [...bar.children].filter((el) => !(searchRow && el.classList.contains('nb-search-wrap')));
    for (let step = 1; step <= FIT_STEPS && !oneRow(parts); step++) {
      bar.dataset.fit = Array.from({ length: step }, (_, i) => i + 1).join(' ');
    }
  };
  useLayoutEffect(() => fit.current());
  useEffect(() => {
    const run = () => fit.current();
    const bar = ref.current;
    window.addEventListener('resize', run);
    bar?.addEventListener('load', run, true);
    void document.fonts?.ready.then(run);
    return () => { window.removeEventListener('resize', run); bar?.removeEventListener('load', run, true); };
  }, []);
}
function oneRow(parts: Element[]): boolean {
  let top = -Infinity, bottom = Infinity;
  for (const el of parts) {
    const r = el.getBoundingClientRect();
    top = Math.max(top, r.top);
    bottom = Math.min(bottom, r.bottom);
  }
  return top < bottom;
}

export function Header({ variant = 'plain', active }: { variant?: 'overlay' | 'plain'; active: HeaderActive }) {
  const glass = variant === 'overlay';
  const phone = useMedia(PHONE);
  const compact = useMedia(COMPACT);
  const { ref, stuck } = useStickyHeader<HTMLElement>();
  const pageMode = active === 'search';
  const searchButton = compact && !pageMode;
  const placeholder = searchPlaceholder(useStore(viewsStore), active);
  // The bar re-measures on each render, so it follows what changes its width: Requests appearing, the brand's name.
  const watchlist = !!useStore(meStore).watchlist;
  useStore(brandingStore);
  const offline = useStore(offlineStore);
  useFitBar(ref, !phone && !offline, compact && pageMode);
  if (offline) {
    // Offline mode: what's saved in this browser, Downloads, and the Offline mark.
    return (
      <header ref={ref} class={'site-header nb nb-is-offline' + (glass ? ' is-overlay' : ' is-plain') + (stuck ? ' is-stuck' : '') + (phone ? ' is-phone' : '')}>
        <Brand small={phone} />
        {!phone && (
          <nav aria-label={t('Main')} class="nb-nav">
            <NavLink to="/" icon="home" label={t('Home')} current={active === 'home'} glass={glass} />
            <NavLink to="/downloads" icon="download" label={t('Downloads')} current={false} glass={glass} />
          </nav>
        )}
        <div class="nb-actions header-actions">
          <span class={'nb-offline' + (glass ? ' is-glass' : '')}><Icon name="cloudOff" size={16} stroke={2.2} />{t('Offline')}</span>
          <AccountButton variant={phone ? 'phone' : 'pill'} glass={glass} highlighted={active === 'settings'} />
        </div>
      </header>
    );
  }
  return (
    <>
      <header ref={ref} class={'site-header nb' + (glass ? ' is-overlay' : ' is-plain') + (stuck ? ' is-stuck' : '') + (phone ? ' is-phone' : '')}>
        {phone ? (
          <>
            <div class="nb-ptop">
              <Brand small />
              <div class="nb-pactions">
                {!pageMode && <SearchBox phone glass={glass} />}
                <CastButton glass={glass} />
                <AccountButton variant="phone" highlighted={active === 'settings'} />
              </div>
            </div>
            {pageMode && <SearchBox phone glass={glass} pageMode />}
          </>
        ) : (
          <>
            <Brand />
            <nav aria-label={t('Main')} class="nb-nav">
              <NavLink to="/" icon="home" label={t('Home')} current={active === 'home'} glass={glass} />
              <LibrariesButton active={active} glass={glass} />
              {watchlist
                ? <NavLink to="/watchlist" icon="bookmark" label={t('Watchlist')} current={active === 'watchlist'} glass={glass} />
                : <NavLink to="/favorites" icon="heart" label={t('Favorites')} current={active === 'favorites'} glass={glass} />}
            </nav>
            {!searchButton && <SearchBox glass={glass} pageMode={pageMode} placeholder={placeholder} />}
            <HeaderActions glass={glass} active={active} searchButton={searchButton} />
          </>
        )}
      </header>
      {phone && <TabBar active={active} />}
    </>
  );
}

/* Inside a music library the box says what it finds there. */
function searchPlaceholder(views: Parameters<typeof currentView>[0], active: HeaderActive): string | undefined {
  const ct = currentView(views, active)?.CollectionType;
  // In a music or books library the box says what it finds there (Music and Books library boards).
  if (ct === 'music') return t('Search artists, albums and songs');
  if (ct === 'books') return t('Search books, authors and series');
  if (ct === 'photos' || ct === 'homevideos') return t('Search photos, folders and dates');
  return undefined;
}

function NavLink({ to, icon, label, current, glass }: { to: string; icon: IconName; label: string; current: boolean; glass?: boolean }) {
  return (
    <Link to={to} class={'nb-link' + (current ? ' is-current' : '') + (glass ? ' is-glass' : '')} aria-current={current ? 'page' : undefined}>
      <Icon name={icon} size={18} stroke={2.2} />
      {label}
    </Link>
  );
}

/* Where Requests opens: movies and shows when Seerr is connected, else music, else books; null when none is set up. */
function requestsPath(me: Me): string | null {
  if (me.requests.connected) return '/requests';
  if (me.media?.music) return '/requests/music';
  return me.media?.books ? '/requests/books' : null;
}

/* Requests (when Seerr, Lidarr or a book app is connected), search (narrower windows), cast, and the account button. */
function HeaderActions({ glass, active, searchButton }: { glass?: boolean; active?: HeaderActive; searchButton?: boolean }) {
  const me = useStore(meStore);
  const current = active === 'requests';
  const to = requestsPath(me);
  return (
    <div class="nb-actions header-actions">
      {to && (
        <Link to={to} class={'nb-req' + (glass ? ' is-glass' : '') + (current ? ' is-current' : '')} aria-current={current ? 'page' : undefined}>
          <NbIcon name="request" size={18} />
          {t('Requests')}
        </Link>
      )}
      {searchButton && <SearchBox phone glass={glass} />}
      <CastButton glass={glass} />
      <AccountButton variant="pill" glass={glass} highlighted={active === 'settings'} />
    </div>
  );
}

/* ── Phone tab bar: Home, Libraries, Watchlist, Requests ── */

function TabBar({ active }: { active: HeaderActive }) {
  const me = useStore(meStore);
  const requests = requestsPath(me);
  const [libs, setLibs] = useState(false);
  // Pages leave room for the bar at the bottom while it's there.
  useLayoutEffect(() => {
    const root = document.documentElement;
    root.classList.add('nb-has-tabbar');
    return () => root.classList.remove('nb-has-tabbar');
  }, []);
  const inLibrary = !!active && typeof active === 'object';
  const tab = (icon: NbIconName, label: string) => (
    <>
      <span class="nb-tab-pill"><NbIcon name={icon} size={20} /></span>
      {t(label)}
    </>
  );
  return createPortal(
    <>
      <nav aria-label={t('Main')} class={'nb-tabbar' + (requests ? '' : ' is-3')}>
        <Link to="/" class="nb-tab" aria-current={active === 'home' ? 'page' : undefined}>{tab('home', 'Home')}</Link>
        <button type="button" class="nb-tab" aria-haspopup="dialog" aria-expanded={libs ? 'true' : 'false'} aria-current={inLibrary ? 'page' : undefined} onClick={() => setLibs(true)}>
          {tab('grid', 'Libraries')}
        </button>
        {me.watchlist
          ? <Link to="/watchlist" class="nb-tab" aria-current={active === 'watchlist' ? 'page' : undefined}>{tab('bookmark', 'Watchlist')}</Link>
          : <Link to="/favorites" class="nb-tab" aria-current={active === 'favorites' ? 'page' : undefined}>{tab('heart', 'Favorites')}</Link>}
        {requests && <Link to={requests} class="nb-tab" aria-current={active === 'requests' ? 'page' : undefined}>{tab('request', 'Requests')}</Link>}
      </nav>
      <LibrariesSheet open={libs} onClose={() => setLibs(false)} active={active} />
    </>,
    document.body
  );
}

export function CastButton({ glass }: { glass?: boolean }) {
  const target = useStore(castTarget);
  const { sessions, load } = useCastSessions();
  return (
    <MenuButton
      width={300}
      button={({ ref, open, toggle }) => (
        <button
          ref={ref}
          type="button"
          aria-label={target ? t('Casting to {device}', { device: target.DeviceName ?? '' }) : t('Cast to a device')}
          aria-expanded={open ? 'true' : 'false'}
          class={'btn icon-btn nb-cast' + (glass ? ' is-glass' : '')}
          style={target ? { color: 'var(--seedy-accent)' } : undefined}
          onClick={() => { if (!open) load(); toggle(); }}
        >
          <Icon name="cast" size={20} />
        </button>
      )}
    >
      {(close) => (
        <CastTargets
          sessions={sessions}
          target={target}
          hereSub={t('Play here')}
          herePressed={!target}
          onHere={() => { castTarget.set(null); close(); }}
          onPick={(s) => {
            castTarget.set(s);
            toast(t('Playing on {device}', { device: s.DeviceName || s.Client || '' }));
            close();
          }}
        />
      )}
    </MenuButton>
  );
}

export function Avatar({ size = 44, light }: { size?: number; light?: boolean }) {
  const user = useStore(userStore);
  const img = user ? userImageUrl(user, size * 2) : undefined;
  return (
    <span class={'header-avatar' + (light ? ' is-light' : '')} style={{ width: size + 'px', height: size + 'px' }}>
      {img ? <img src={img} alt="" /> : (user?.Name ?? '?').charAt(0).toUpperCase()}
    </span>
  );
}

/* The account menu. `circle` is the admin header's avatar button, `pill` the bar's avatar and chevron, `phone`
   the phone bar's light avatar. */
export function AccountButton({ highlighted, variant = 'circle', glass }: { highlighted?: boolean; variant?: 'circle' | 'pill' | 'phone'; glass?: boolean }) {
  const user = useStore(userStore);
  const me = useStore(meStore);
  const offline = useStore(offlineStore);
  const leave = () => signOut().then(() => navigate('/', { replace: true, force: true }));
  return (
    <MenuButton
      width={260}
      button={({ ref, open, toggle }) => {
        const label = highlighted ? t('Account menu, Settings open') : t('Account menu');
        if (variant === 'pill') {
          return (
            <button ref={ref} type="button" aria-label={label} aria-expanded={open ? 'true' : 'false'} onClick={toggle}
              class={'nb-account' + (glass ? ' is-glass' : '') + (highlighted || open ? ' is-current' : '')}>
              <Avatar size={36} light />
              <Icon name="chevronDown" size={15} stroke={2.4} class="nb-chev" />
            </button>
          );
        }
        if (variant === 'phone') {
          return (
            <button ref={ref} type="button" aria-label={label} aria-expanded={open ? 'true' : 'false'} onClick={toggle}
              class={'nb-account-phone' + (highlighted || open ? ' is-current' : '')}>
              <Avatar size={44} light />
            </button>
          );
        }
        return (
          <button ref={ref} type="button" aria-label={label} aria-expanded={open ? 'true' : 'false'} class="avatar-btn" onClick={toggle}>
            <Avatar light={highlighted || open} />
          </button>
        );
      }}
    >
      {(close) => (
        <>
          <div class="menu-who">
            <Avatar size={36} />
            <span class="two"><span class="menu-who-name">{user?.Name}</span><span class="sub">{me.isAdmin ? t('Administrator') : t('Profile')}</span></span>
          </div>
          <div class="menu-sep" />
          {me.watchlist && !offline && <MenuItem icon="heart" label={t('Favorites')} onSelect={() => { close(); navigate('/favorites'); }} />}
          {offline ? (
            <>
              <MenuItem icon="download" label={t('Downloads')} onSelect={() => { close(); navigate('/downloads'); }} />
              <MenuItem icon="sliders" label={t('Download settings')} onSelect={() => { close(); navigate('/settings/downloads'); }} />
            </>
          ) : (
            <>
              {me.historyEnabled && <MenuItem icon="history" label={t('Viewing history')} onSelect={() => { close(); navigate('/history'); }} />}
              {downloadSupport() !== 'unsupported' && <MenuItem icon="download" label={t('Downloads')} onSelect={() => { close(); navigate('/downloads'); }} />}
              <MenuItem icon="sliders" label={t('Settings')} onSelect={() => { close(); navigate('/settings'); }} />
            </>
          )}
          {me.isAdmin && !offline && <MenuItem icon="shield" label={t('Admin')} onSelect={() => { close(); navigate('/admin'); }} />}
          {!offline && <MenuItem icon="external" label={t('Jellyfin app')} href={JELLYFIN_WEB} />}
          <div class="menu-sep" />
          <MenuItem icon="signOut" label={t('Sign out')} onSelect={() => { close(); void leave(); }} />
        </>
      )}
    </MenuButton>
  );
}
