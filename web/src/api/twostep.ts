import { ApiError, SERVER_URL, get, post, del, request } from './client';
import type { AuthResult } from './types';

/* Two-step verification (Services/TwoStep.cs on the server). A profile with it on gets a challenge instead of a
   session from the password sign-in; the browser answers it with a code, a recovery code, or a tap on a phone. A
   trusted browser keeps a token per profile and sends it back as X-Seedy-Trust, so it skips the step for 30 days. */

export interface TwoStepChallenge {
  challenge: string;
  userId: string;
  userName: string;
  imageTag?: string | null;
  app: boolean;
  phones: string[];
  recoveryLeft: number;
  canTrust: boolean;
  issuer: string;
  expiresAt: string;
}

export interface TwoStepResult {
  state: 'ok' | 'wrong' | 'wait' | 'expired' | 'denied' | 'pending';
  auth?: AuthResult;
  trustToken?: string | null;
  triesLeft?: number | null;
  retryAfter?: number | null;
  recoveryLeft?: number | null;
  answeredOn?: string | null;
}

export interface TwoStepPhone { id: string; name: string; app: string; lastUsedAt?: string | null; approves: boolean; current: boolean }
export interface TwoStepTrusted { id: string; label: string; lastUsedAt?: string | null; expiresAt: string; current: boolean }
export interface TwoStepSignIn { at: string; device: string; ip?: string | null; network?: 'home' | 'away' | null; outcome: 'phone' | 'app' | 'recovery' | 'denied' | 'wrong'; via?: string | null }

export interface TwoStepState {
  on: boolean;
  since?: string | null;
  mode: 'new' | 'always';
  required: boolean;
  hasApp: boolean;
  appAddedAt?: string | null;
  /* Oldest first; a server before 1.2 doesn't send it (one app at most, from hasApp). */
  apps?: TwoStepApp[];
  phones: TwoStepPhone[];
  devices: TwoStepPhone[];
  recoveryLeft: number;
  recoveryTotal: number;
  trusted: TwoStepTrusted[];
  recent: TwoStepSignIn[];
  passwordChangedAt?: string | null;
  issuer: string;
}

export interface TwoStepSetup { id: string; secret: string; uri: string; issuer: string }
/* An authenticator app; an empty name shows as "Authenticator app". */
export interface TwoStepApp { id: string; name: string; addedAt: string; lastUsedAt?: string | null }
export interface RecoveryCode { code: string; used: boolean }

/* The password was right; the profile has two-step on. */
export class TwoStepRequired extends Error {
  constructor(public challenge: TwoStepChallenge) {
    super('Two-step verification');
  }
}

/* ── Trusted browser ── */

const TRUST_KEY = 'seedy.trust';
const trustKey = (name: string) => SERVER_URL + '|' + name.trim().toLowerCase();

function trusts(): Record<string, string> {
  try { return JSON.parse(window.localStorage.getItem(TRUST_KEY) || '{}') as Record<string, string>; } catch { return {}; }
}

export function trustTokenFor(name: string): string | undefined {
  return trusts()[trustKey(name)];
}

export function saveTrust(name: string, token: string | null | undefined) {
  const all = trusts();
  if (token) all[trustKey(name)] = token;
  else delete all[trustKey(name)];
  try { window.localStorage.setItem(TRUST_KEY, JSON.stringify(all)); } catch { /* private mode: asks next time */ }
}

/* ── Signing in ── */

/* Jellyfin's password sign-in, sending this browser's trust for the profile; throws TwoStepRequired for the second step. */
export async function signInWithPassword(name: string, password: string): Promise<AuthResult> {
  const token = trustTokenFor(name);
  try {
    return await request<AuthResult>('POST', '/Users/AuthenticateByName', {
      body: { Username: name, Pw: password },
      token: null,
      headers: token ? { 'X-Seedy-Trust': token } : undefined
    });
  } catch (e) {
    const body = e instanceof ApiError ? (e.body as { twoStep?: TwoStepChallenge } | undefined) : undefined;
    if (e instanceof ApiError && e.status === 401 && body && typeof body === 'object' && body.twoStep) throw new TwoStepRequired(body.twoStep);
    throw e;
  }
}

/* The answers come back as a state, whatever the status code. */
async function answer(path: string, body: unknown): Promise<TwoStepResult> {
  try {
    return await request<TwoStepResult>('POST', path, { body, token: null });
  } catch (e) {
    if (e instanceof ApiError && e.body && typeof e.body === 'object' && 'state' in e.body) return e.body as TwoStepResult;
    if (e instanceof ApiError && e.status === 404) return { state: 'expired' };
    throw e;
  }
}

export const answerCode = (challenge: string, code: string, trust: boolean) => answer('/Seedy/TwoStep/Code', { challenge, code, trust });
export const answerRecovery = (challenge: string, code: string, trust: boolean) => answer('/Seedy/TwoStep/Recovery', { challenge, code, trust });
export const phoneState = (challenge: string, trust: boolean) => answer('/Seedy/TwoStep/Phone/State', { challenge, trust });

/* Sends the request to the phones; null when the sign-in expired (start again). */
export async function askPhone(challenge: string): Promise<{ number: number; phones: string[]; expiresAt: string } | null> {
  try {
    return await request('POST', '/Seedy/TwoStep/Phone', { body: { challenge }, token: null });
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null;
    throw e;
  }
}

/* ── Settings ── */

export const getTwoStep = () => get<TwoStepState>('/Seedy/Me/TwoStep');
/* Turning two-step on (false), or adding an app to the ones there are (true). */
export const beginSetup = (addApp: boolean) => post<TwoStepSetup>('/Seedy/Me/TwoStep/Setup', addApp ? { appOnly: true, add: true } : { appOnly: false });
export const confirmSetup = (id: string, code: string, name?: string) => post<{ codes: RecoveryCode[] }>('/Seedy/Me/TwoStep/Setup/Confirm', { id, code, name });
export const turnOn = (id: string, phones: string[]) => post<TwoStepState>('/Seedy/Me/TwoStep/On', { id, phones });
export const turnOff = () => post<void>('/Seedy/Me/TwoStep/Off');
export const removeApp = (id: string) => del<void>(`/Seedy/Me/TwoStep/Apps/${encodeURIComponent(id)}`);
export const renameApp = (id: string, name: string) => post<void>(`/Seedy/Me/TwoStep/Apps/${encodeURIComponent(id)}`, { name });
export const setPhone = (id: string | null, on: boolean) => post<void>('/Seedy/Me/TwoStep/Phones', { id, on });
export const testPhone = (id: string) => post<{ number: number; phones: string[] }>('/Seedy/Me/TwoStep/Phones/Test', { id });
export const recoveryCodes = () => get<{ codes: RecoveryCode[] }>('/Seedy/Me/TwoStep/Codes');
export const newRecoveryCodes = () => post<{ codes: RecoveryCode[] }>('/Seedy/Me/TwoStep/Codes');
export const setMode = (mode: 'new' | 'always') => post<void>('/Seedy/Me/TwoStep/Mode', { mode });
export const forgetTrusted = (id?: string) => del<void>('/Seedy/Me/TwoStep/Trusted', id ? { id } : undefined);
export const trustThisBrowser = () => post<TwoStepResult>('/Seedy/Me/TwoStep/Trusted');

/* ── Admins ── */

export interface TwoStepAdmin { forAdmins: boolean; users: { userId: string; on: boolean; since?: string | null }[] }
export const adminTwoStep = () => get<TwoStepAdmin>('/Seedy/Admin/TwoStep');
export const adminTwoStepOff = (userId: string) => del<void>(`/Seedy/Admin/TwoStep/${userId}`);
export const setTwoStepForAdmins = (on: boolean) => post<void>('/Seedy/Admin/TwoStep/ForAdmins', { on });

/* Recovery codes as a text file to keep. */
export function codesText(codes: RecoveryCode[], issuer: string, name: string): string {
  return [`${issuer} · ${name}`, '', ...codes.map((c, i) => `${String(i + 1).padStart(2, '0')}  ${c.code}${c.used ? '  (used)' : ''}`), ''].join('\n');
}
