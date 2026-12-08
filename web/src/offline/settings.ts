import { APP_VERSION, SERVER_URL, deviceId, deviceName, getSession } from '../api/client';
import { meStore } from '../lib/app-state';
import { getLang } from '../lib/i18n';
import { createStore, safeLocal, saveLocal } from '../lib/store';
import { buildDeviceProfile } from '../player/device-profile';
import { deviceStore as playerDevice, profileOptions } from '../player/settings';
import { CUSTOM, readCustom, saveCustom } from '../screens/me/prefs';
import { DEVICE_DEFAULTS, PROFILE_DEFAULTS, idb, putMeta, type Context, type DeviceSettings, type ProfileSettings } from './model';

/* Settings · Downloads: rows tagged "This device" stay in this browser (localStorage for the page, IndexedDB for the
   service worker); the others follow the profile (prefs.custom `downloads.profile`). */

const DEVICE_KEY = 'seedy.device.downloads';

const readDevice = (): DeviceSettings => ({ ...DEVICE_DEFAULTS, ...safeLocal<Partial<DeviceSettings>>(DEVICE_KEY, {}) });

export const downloadDevice = createStore<DeviceSettings>(readDevice());

export function setDownloadDevice<K extends keyof DeviceSettings>(key: K, value: DeviceSettings[K]) {
  const next = { ...downloadDevice.get(), [key]: value };
  downloadDevice.set(next);
  saveLocal(DEVICE_KEY, next);
  void putMeta('device', next).catch(() => undefined);
}

export function profileSettings(prefs = meStore.get().prefs): ProfileSettings {
  const raw = readCustom(CUSTOM.downloads, prefs) as Partial<ProfileSettings>;
  const out = { ...PROFILE_DEFAULTS };
  for (const k of Object.keys(PROFILE_DEFAULTS) as (keyof ProfileSettings)[]) {
    if (typeof raw[k] === typeof PROFILE_DEFAULTS[k]) (out as Record<string, unknown>)[k] = raw[k];
  }
  return out;
}

export function setProfileSetting<K extends keyof ProfileSettings>(key: K, value: ProfileSettings[K]) {
  void saveCustom({ [CUSTOM.downloads]: { ...profileSettings(), [key]: value } });
}

/* What the service worker needs to download for the signed-in profile by itself; written whenever it changes. */
export function currentContext(): Context | null {
  const s = getSession();
  if (!s) return null;
  const me = meStore.get();
  return {
    server: SERVER_URL,
    userId: s.userId,
    token: s.token,
    deviceId: deviceId(),
    deviceName: deviceName(),
    version: APP_VERSION,
    lang: getLang(),
    deviceProfile: buildDeviceProfile(120_000_000, profileOptions(playerDevice.get())),
    watchlist: !!me.watchlist,
    profile: profileSettings(me.prefs)
  };
}

let lastWritten = '';
export async function writeContext() {
  const ctx = currentContext();
  const json = JSON.stringify(ctx);
  if (json === lastWritten) return;
  lastWritten = json;
  if (ctx) await putMeta('context', ctx).catch(() => undefined);
  else await idb.del('meta', 'context').catch(() => undefined);
  await putMeta('device', downloadDevice.get()).catch(() => undefined);
}

/* Signed out: the worker mustn't keep downloading with the old token. */
export async function clearContext() {
  lastWritten = '';
  await idb.del('meta', 'context').catch(() => undefined);
}
