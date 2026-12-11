import type { Plugin } from 'vite';
import { build } from 'esbuild';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

/* Styled subtitles with animations (src/player/libass.tsx) are drawn by JASSUB, libass built for WebAssembly. Like
   libmedia it is served as a folder of its own, assets/jassub-<version>-r<revision>/, in the package's layout: its scripts
   find their worker, the WebAssembly (and its threads) and the default font next to themselves. The two scripts are
   bundled with esbuild, since they import a few small packages; the rest is copied as it is.
   Its scripts also run as workers, in the experimental player's cross-origin isolated page too (?isolate=1): a worker
   there must come with an embedder policy of its own, or Chrome refuses it (WebController sends it in production). */

const PKG = fileURLToPath(new URL('../node_modules/jassub/', import.meta.url));
const VERSION: string = JSON.parse(readFileSync(join(PKG, 'package.json'), 'utf8')).version;
/* Browsers keep these files a year under one name: a new revision when the way they're served changes (2: the
   embedder policy). */
const REVISION = 2;
const DIR = `jassub-${VERSION}-r${REVISION}`;
const BASE = `assets/${DIR}`;
const BUNDLED = ['jassub.js', 'worker/worker.js'];
const COPIED = ['wasm/jassub-worker.js', 'wasm/jassub-worker.wasm', 'wasm/jassub-worker-modern.js', 'wasm/jassub-worker-modern.wasm', 'default.woff2'];
/* What it needs to run (the service worker keeps these while a saved title has styled subtitles: vite/sw.ts). */
export const LIBASS_FILES = [...BUNDLED, ...COPIED].map((name) => `${BASE}/${name}`);

let loading: Promise<Map<string, Uint8Array>> | null = null;

/* Everything served under the folder, by path below it. */
function files(): Promise<Map<string, Uint8Array>> {
  loading ??= (async () => {
    const out = new Map<string, Uint8Array>();
    for (const name of BUNDLED) {
      const res = await build({
        entryPoints: [join(PKG, 'dist', name)], bundle: true, format: 'esm', write: false, minify: true, target: 'es2020',
        platform: 'browser', logLevel: 'silent', legalComments: 'none'
      });
      out.set(name, res.outputFiles[0].contents);
    }
    for (const name of COPIED) out.set(name, readFileSync(join(PKG, 'dist', name)));
    out.set('LICENSE', readFileSync(join(PKG, 'LICENSE')));
    return out;
  })();
  loading.catch(() => { loading = null; });
  return loading;
}

const TYPES: Record<string, string> = { js: 'text/javascript', wasm: 'application/wasm', woff2: 'font/woff2' };

export function jassub(): Plugin {
  return {
    name: 'seedy-jassub',
    config: () => ({ define: { __JASSUB_DIR__: JSON.stringify(DIR) } }),
    configureServer(server) {
      const prefix = `${server.config.base}${BASE}/`;
      server.middlewares.use((req, res, next) => {
        const url = req.url ?? '';
        if (!url.startsWith(prefix)) { next(); return; }
        const name = decodeURIComponent(url.slice(prefix.length).split('?')[0]);
        files().then((all) => {
          const body = all.get(name);
          if (!body) { next(); return; }
          res.setHeader('Content-Type', TYPES[name.split('.').pop()!] ?? 'text/plain; charset=utf-8');
          if (name.endsWith('.js')) res.setHeader('Cross-Origin-Embedder-Policy', 'credentialless');
          res.end(body);
        }, next);
      });
    },
    async generateBundle() {
      for (const [name, source] of await files()) this.emitFile({ type: 'asset', fileName: `${BASE}/${name}`, source });
    }
  };
}
