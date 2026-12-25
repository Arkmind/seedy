import { useEffect, useState } from 'preact/hooks';
import { imageUrl } from '../api/images';
import type { MediaStream } from '../api/types';
import { clock, remaining, SeekBar, VolumeBar, volumeIcon } from '../audio/parts';
import { AIcon, Skip30 } from '../audio/icons';
import { playbackPrefs } from '../lib/app-state';
import { castTarget } from '../lib/cast';
import {
  castPosition, castStore, nextOnCast, seekCast, setCastAudio, setCastSubtitle, setCastVolume, stopGoogleCast, toggleCastMute, toggleCastPause,
  type CastMedia
} from '../lib/google-cast';
import { episodeTag, join, secondsToTicks } from '../lib/format';
import { t } from '../lib/i18n';
import { Link, navigate } from '../lib/router';
import { useStore } from '../lib/store';
import { deviceStore, seekSteps } from '../player/settings';
import { Icon } from './icons';
import { MenuButton, MenuItem, toast } from './overlay';

/* What a Google Cast device is playing, at the bottom of every page: the music bar's look and places (ap-bar), with the
   TV's name under the title and the tracks in a menu. */
export function CastBar() {
  const { media: m, volume, muted, canVolume } = useStore(castStore);
  const target = useStore(castTarget);
  const dev = useStore(deviceStore);
  const [, tick] = useState(0);
  const moving = !!m && !m.paused && !m.loading;
  useEffect(() => {
    if (!moving) return;
    const timer = window.setInterval(() => tick((n) => n + 1), 500);
    return () => window.clearInterval(timer);
  }, [moving]);
  if (!m) return null;

  const at = castPosition(m);
  const steps = seekSteps(dev, playbackPrefs());
  const device = target?.DeviceName ?? '';
  const title = m.series ? join(m.series, episodeTag({ ParentIndexNumber: m.season, IndexNumber: m.episode })) : m.title;
  const stop = () => {
    const spot = secondsToTicks(castPosition(m));
    stopGoogleCast();
    toast(t('Stopped on {device}', { device }), 'ok', 8000, { icon: 'cast', action: { label: t('Watch here'), run: () => navigate(`/play/${m.id}?t=${spot}`) } });
  };

  return (
    <div role="region" aria-label={t('Casting to {device}', { device })} class="ap-bar cast-bar">
      <div class="ap-bar-left">
        <Link to={`/details/${m.id}`} class="cast-poster" aria-label={m.title}>
          {m.image && <img src={imageUrl(m.image.id, 'Primary', { tag: m.image.tag, maxWidth: 120 })} alt="" />}
        </Link>
        <span class="ap-bar-text">
          <Link to={`/details/${m.id}`} class="ap-bar-title">{title}</Link>
          {m.series && <span class="ap-bar-sub">{m.title}</span>}
          <span class="cast-device"><Icon name="cast" size={13} />{device}</span>
        </span>
      </div>
      <div class="ap-bar-mid">
        <div class="ap-bar-controls">
          {m.duration > 0 && (
            <button type="button" class="ap-bar-btn is-hide-phone" data-tip={t('Back {n} seconds', { n: steps.back })} aria-label={t('Back {n} seconds', { n: steps.back })} onClick={() => seekCast(at - steps.back)}>
              <Skip30 dir="back" n={steps.back} />
            </button>
          )}
          <button type="button" class={'ap-bar-play' + (m.loading ? ' is-loading' : '')} aria-label={m.paused ? t('Play') : t('Pause')} onClick={toggleCastPause}>
            <AIcon name={m.paused ? 'play' : 'pause'} size={20} />
          </button>
          {m.duration > 0 && (
            <button type="button" class="ap-bar-btn is-hide-phone" data-tip={t('Forward {n} seconds', { n: steps.forward })} aria-label={t('Forward {n} seconds', { n: steps.forward })} onClick={() => seekCast(at + steps.forward)}>
              <Skip30 dir="forward" n={steps.forward} />
            </button>
          )}
          {m.hasNext && (
            <button type="button" class="ap-bar-btn is-hide-phone" data-tip={t('Next')} aria-label={t('Next')} onClick={nextOnCast}><AIcon name="next" size={20} /></button>
          )}
        </div>
        {m.duration > 0 && (
          <div class="ap-bar-progress">
            <span>{clock(at)}</span>
            <SeekBar value={at} max={m.duration} label={t('Position')} valueText={`${clock(at)} / ${clock(m.duration)}`} onSeek={seekCast} />
            <span>{remaining(m.duration - at)}</span>
          </div>
        )}
      </div>
      <div class="ap-bar-right">
        <Tracks m={m} />
        {canVolume && (
          <span class="ap-bar-volume">
            <button type="button" class="ap-bar-mute" data-tip={muted ? t('Unmute') : t('Mute')} aria-label={muted ? t('Unmute') : t('Mute')} onClick={toggleCastMute}>
              <AIcon name={volumeIcon(volume, muted)} size={18} />
            </button>
            <VolumeBar volume={volume} muted={muted} onChange={setCastVolume} />
          </span>
        )}
        <button type="button" class="ap-bar-btn is-soft ap-tip-end cast-stop" data-tip={t('Stop casting')} aria-label={t('Stop casting')} onClick={stop}>
          <AIcon name="close" size={16} stroke={2.4} />
        </button>
      </div>
    </div>
  );
}

const trackName = (s: MediaStream) => s.DisplayTitle || s.Title || s.Language || t('Track {n}', { n: s.Index });

function Tracks({ m }: { m: CastMedia }) {
  const audio = m.streams.filter((s) => s.Type === 'Audio');
  const subtitles = m.streams.filter((s) => s.Type === 'Subtitle');
  if (m.mediaType === 'Audio' || (audio.length < 2 && !subtitles.length)) return null;
  const off = m.subtitle === null || m.subtitle < 0;
  const label = t('Audio & subtitles');
  return (
    <MenuButton
      width={320}
      placement="above"
      button={({ ref, open, toggle }) => (
        <button ref={ref} type="button" class="ap-bar-btn is-soft" data-tip={label} aria-label={label} aria-expanded={open ? 'true' : 'false'} onClick={toggle}>
          <Icon name="captions" size={20} />
        </button>
      )}
    >
      {(close) => (
        <>
          {audio.length > 1 && <span class="menu-label">{t('Audio')}</span>}
          {audio.length > 1 && audio.map((s) => (
            <MenuItem key={s.Index} label={trackName(s)} pressed={s.Index === m.audio} onSelect={() => { close(); if (s.Index !== m.audio) setCastAudio(s.Index); }} />
          ))}
          {subtitles.length > 0 && <span class="menu-label">{t('Subtitles')}</span>}
          {subtitles.length > 0 && <MenuItem label={t('Off')} pressed={off} onSelect={() => { close(); if (!off) setCastSubtitle(-1); }} />}
          {subtitles.map((s) => (
            <MenuItem key={s.Index} label={trackName(s)} pressed={s.Index === m.subtitle} onSelect={() => { close(); if (s.Index !== m.subtitle) setCastSubtitle(s.Index); }} />
          ))}
        </>
      )}
    </MenuButton>
  );
}
