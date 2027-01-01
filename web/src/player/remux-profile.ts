import type { MediaSource } from '../api/types';
import { browserSupport, buildDeviceProfile, mediaSourceApi, type DeviceProfile, type ProfileOptions } from './device-profile';

/* Repackaging in the browser (Lumen, remux-media.ts): the server sends the file as it is, and this browser plays its
   picture with its own decoder, converting only sound it can't play. Spares the server repackaging a file (Matroska in
   Safari) and converting its sound (AC-3, DTS or TrueHD in Chrome). Kept free of Lumen, which only loads when a stream
   uses it. */

/* MediaSource (ManagedMediaSource on iPhone) and WebAssembly. Converting sound also needs a secure page, which Lumen
   checks for itself. */
export const remuxAvailable = () => !!mediaSourceApi() && typeof WebAssembly === 'object';

/* Matroska/WebM and MP4/QuickTime, as Jellyfin names them ("mov,mp4,m4a,3gp,3g2,mj2" for an MP4). */
const CONTAINERS = new Set(['mkv', 'matroska', 'webm', 'mp4', 'm4v', 'mov']);
const remuxContainer = (c?: string) => (c ?? '').split(',').some((x) => CONTAINERS.has(x.trim().toLowerCase()));

/* The pictures Lumen carries that this browser decodes, within this device's settings. */
function remuxVideo(o: ProfileOptions): string[] {
  const b = browserSupport();
  return [b.h264 && 'h264', b.hevc && o.hevc && 'hevc', b.av1 && o.av1 && 'av1', b.vp9 && 'vp9'].filter((c): c is string => !!c);
}

/* Sound Lumen copies, or converts here when this browser can't play it (it declines what it can't, like Vorbis 5.1 in
   Safari). */
const REMUX_AUDIO = 'aac,ac3,eac3,dts,dca,truehd,mlp,flac,opus,mp3,vorbis,'
  + 'pcm_s16le,pcm_s24le,pcm_s32le,pcm_f32le,pcm_s16be,pcm_s24be,pcm_s32be';

/* HDR the browser shows as it is, plus Dolby Vision with a base layer (the picture plays as that layer). Profile 5 has
   none; profile 7's enhancement layer is left to the server. */
const ranges = (hdr: boolean) =>
  hdr ? 'SDR|HDR10|HDR10Plus|HLG|DOVIWithHDR10|DOVIWithHDR10Plus|DOVIWithHLG|DOVIWithSDR' : 'SDR|DOVIWithSDR';

/* Whether Lumen may take [source] playing audio track [audioIndex]: a container it reads, a picture this browser
   decodes, a range it shows, sound it handles. */
export function remuxFits(source: MediaSource, o: ProfileOptions, audioIndex?: number): boolean {
  const streams = source.MediaStreams ?? [];
  const v = streams.find((m) => m.Type === 'Video');
  if (!v?.Codec || !remuxContainer(source.Container) || !remuxVideo(o).includes(v.Codec.toLowerCase())) return false;
  const a = streams.find((m) => m.Type === 'Audio' && m.Index === (audioIndex ?? source.DefaultAudioStreamIndex));
  if (a && (a.IsExternal || !REMUX_AUDIO.split(',').includes((a.Codec ?? '').toLowerCase()))) return false;
  const range = v.VideoRangeType ?? 'SDR';
  return range === 'Unknown' || ranges(browserSupport().hdr && o.hdr).split('|').includes(range);
}

/* Why the server would convert, when repackaging here makes it unnecessary: the container, the sound, or a Dolby
   Vision layer (Jellyfin copies the picture then, but converts the sound with it). Its conversions don't carry VP9, so
   it names the picture's codec too (remuxFits knows whether this browser decodes it). Not a bitrate limit or a subtitle
   to burn in. */
const FIXABLE = new Set([
  'VideoCodecNotSupported',
  'ContainerNotSupported', 'AudioCodecNotSupported', 'AudioChannelsNotSupported', 'AudioProfileNotSupported',
  'AudioSampleRateNotSupported', 'AudioBitDepthNotSupported', 'SecondaryAudioNotSupported', 'VideoRangeTypeNotSupported'
]);
export const remuxFixes = (reasons: string[]) => reasons.length > 0 && reasons.every((r) => FIXABLE.has(r));

/* The usual profile, playing as it is every file Lumen reads: any of the file's audio tracks (Lumen picks it itself),
   its sound in any codec Lumen handles, Dolby Vision with a base layer. Channel and picture limits stay. */
export function remuxDeviceProfile(maxBitrate: number, o: ProfileOptions): DeviceProfile {
  const base = buildDeviceProfile(maxBitrate, o);
  const range = ranges(browserSupport().hdr && o.hdr);
  return {
    ...base,
    DirectPlayProfiles: [
      { Container: 'mkv,webm,mp4,m4v,mov', Type: 'Video', VideoCodec: remuxVideo(o).join(','), AudioCodec: REMUX_AUDIO },
      ...base.DirectPlayProfiles.filter((p) => p.Type === 'Audio')
    ],
    CodecProfiles: base.CodecProfiles.map((p) => ({
      ...p,
      Conditions: p.Conditions
        .filter((c) => c.Property !== 'IsSecondaryAudio')
        .map((c) => (c.Property === 'VideoRangeType' && (p.Codec === 'hevc' || p.Codec === 'av1') ? { ...c, Value: range } : c))
    }))
  };
}
