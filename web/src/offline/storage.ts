/* What this browser says about Seedy's storage. */

export interface BrowserStorage {
  usage: number;
  /* Bytes Seedy can still use, or null when the browser won't say. */
  free: number | null;
  persisted: boolean;
}

const GIB = 1024 ** 3;

/* Chrome and Edge tell every site the same thing since version 133: 10 GiB left (a smaller disk: its size, in whole
   GiB), whatever is stored already. What they enforce hasn't changed: a site may fill 60% of the disk. So a round
   answer up to 10 GiB says nothing about the room left. Firefox and Safari answer with the real number. */
const placeholder = (left: number) => /Chrome\//.test(navigator.userAgent) && left > 0 && left <= 10 * GIB && left % GIB === 0;

export async function browserStorage(): Promise<BrowserStorage | null> {
  const est = await navigator.storage?.estimate?.().catch(() => undefined);
  if (!est) return null;
  const persisted = (await navigator.storage.persisted?.().catch(() => false)) ?? false;
  const usage = est.usage ?? 0;
  const left = (est.quota ?? 0) - usage;
  return { usage, free: placeholder(left) ? null : Math.max(0, left), persisted };
}
