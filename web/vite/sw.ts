import type { Plugin } from 'vite';
import { build } from 'esbuild';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { LIBASS_FILES } from './jassub';

/* The service worker (src/sw/sw.ts) as one classic script at /seedy/sw.js: bundled with esbuild (it shares the
   offline code with the app), with the app files to keep for offline written in. `bun run dev` builds it on each
   request. */

const ENTRY = fileURLToPath(new URL('../src/sw/sw.ts', import.meta.url));

/* What the app needs to open offline: its scripts and styles, and the Latin fonts. Not the experimental player's
   decoders, Lumen, the reader's epub.js or the party song: they load when used, and are kept then. */
/* Not needed offline (the admin, the reader, Wrapped, the party, the experimental players, the subtitle animator):
   fetched on first use. The subtitle animator (libass) is kept while a saved title has styled subtitles. */
const OPTIONAL = /libmedia|avplayer|jassub|lumen|-wasm-|epub|party|admin|server|reader|wrapped|\.wasm$|\.mp3$|\.ogg$/i;
const keep = (name: string) => !OPTIONAL.test(name) && (/\.(js|css)$/.test(name) || (/\.woff2$/.test(name) && /latin/.test(name) && !/ext/.test(name)));

async function bundle(define: Record<string, string>, minify: boolean): Promise<string> {
  const out = await build({
    entryPoints: [ENTRY], bundle: true, format: 'iife', write: false, minify, target: 'es2020', platform: 'browser', define, logLevel: 'silent'
  });
  return out.outputFiles[0].text;
}

export function serviceWorker(): Plugin {
  return {
    name: 'seedy-sw',
    configureServer(server) {
      server.middlewares.use(async (req, res, next) => {
        if (!req.url || !/^\/seedy\/sw\.js(\?|$)/.test(req.url)) return next();
        try {
          const code = await bundle({ __SEEDY_ASSETS__: '[]', __SEEDY_LIBASS__: '[]', __SEEDY_BUILD__: '"dev"', __SEEDY_DEV__: 'true' }, false);
          res.setHeader('Content-Type', 'text/javascript; charset=utf-8');
          res.setHeader('Cache-Control', 'no-cache');
          res.setHeader('Service-Worker-Allowed', '/');
          res.end(code);
        } catch (e) {
          next(e as Error);
        }
      });
    },
    async generateBundle(_, files) {
      const assets = Object.keys(files).filter(keep).sort();
      const id = createHash('sha256').update(assets.join('\n')).digest('hex').slice(0, 12);
      const libass = LIBASS_FILES.filter((name) => name in files);
      const code = await bundle(
        { __SEEDY_ASSETS__: JSON.stringify(assets), __SEEDY_LIBASS__: JSON.stringify(libass), __SEEDY_BUILD__: JSON.stringify(id), __SEEDY_DEV__: 'false' },
        true
      );
      this.emitFile({ type: 'asset', fileName: 'sw.js', source: code });
    }
  };
}
