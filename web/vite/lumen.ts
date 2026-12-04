import type { Plugin } from 'vite';
import { build, type Plugin as EsbuildPlugin } from 'esbuild';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { copyFileSync, cpSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { basename, join, relative } from 'node:path';

/* Lumen (https://github.com/LK59/lumen, AGPL-3.0) repackages a film in the browser for its own <video> element and
   converts only the sound the browser can't play (src/player/remux-media.ts). It isn't published as a package: its
   engine (lumen-core) is downloaded at a pinned commit, checked against the hash of its files, built the way its own
   build.mjs does, and served as it is at assets/lumen-<commit>/ (it loads its worker and WebAssembly decoders from
   next to itself, by address). The build is cached in node_modules. */

const COMMIT = '51a3b33c01630bb283039bd6c4758b5a803fe185';
/* sha256 over "<path>\0<sha256 of the file>\n" for every file kept (sorted), see treeHash. */
const TREE = '8fcefced27a7e9d913e60d7190aa02b9bbec3a8ea41c6ea66ea894a3968bdf2e';
const SHORT = COMMIT.slice(0, 7);
const BASE = `assets/lumen-${SHORT}`;
const WEB = fileURLToPath(new URL('../', import.meta.url));
const CACHE = join(WEB, `node_modules/.cache/seedy-lumen/${COMMIT}`);

/* What is kept from the repository: the engine's sources, its compiler settings and the licence. */
const KEEP = ['lumen-core/src', 'lumen-core/tsconfig.json', 'LICENSE'];
/* Served as they are, flat next to the bundle (their own build copies them byte for byte). */
const RAW = ['engine/truehd/truehdWorker.mjs', 'engine/truehd/truehd-wasm.mjs', 'engine/ac3dts/ac3dts-wasm.mjs', 'engine/aac/aac-wasm.mjs'];

const sha256 = (b: Buffer | string) => createHash('sha256').update(b).digest('hex');

function walk(dir: string): string[] {
  return readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory() ? walk(join(dir, e.name)) : [join(dir, e.name)]));
}

function treeHash(root: string): string {
  const files = KEEP.flatMap((k) => (statSync(join(root, k)).isDirectory() ? walk(join(root, k)) : [join(root, k)]))
    .map((f) => relative(root, f).split('\\').join('/'))
    .sort();
  return sha256(files.map((f) => `${f}\0${sha256(readFileSync(join(root, f)))}\n`).join(''));
}

/* The repository at COMMIT, reduced to KEEP, in CACHE/source. */
async function source(): Promise<string> {
  const dir = join(CACHE, 'source');
  if (existsSync(join(dir, 'LICENSE')) && treeHash(dir) === TREE) return dir;
  const url = `https://codeload.github.com/LK59/lumen/tar.gz/${COMMIT}`;
  const res = await fetch(url);
  if (!res.ok) throw new Error(`lumen: ${url} answered ${res.status}`);
  const tmp = join(CACHE, 'download');
  rmSync(tmp, { recursive: true, force: true });
  mkdirSync(tmp, { recursive: true });
  writeFileSync(join(tmp, 'lumen.tar.gz'), Buffer.from(await res.arrayBuffer()));
  execFileSync('tar', ['-xzf', 'lumen.tar.gz'], { cwd: tmp });
  const top = join(tmp, `lumen-${COMMIT}`);
  rmSync(dir, { recursive: true, force: true });
  for (const k of KEEP) cpSync(join(top, k), join(dir, k), { recursive: true });
  rmSync(tmp, { recursive: true, force: true });
  const got = treeHash(dir);
  if (got !== TREE) throw new Error(`lumen: the files at ${SHORT} hash to ${got}, not the pinned ${TREE}; update web/vite/lumen.ts`);
  return dir;
}

/* Their build.mjs, step for step: the worker and the WebAssembly modules stay out of the bundle and are named
   "./<name>" (in the repository they sit in three folders), so the worker runs the very bytes the tests ran. */
const flatAssets: EsbuildPlugin = {
  name: 'lumen-flat-assets',
  setup(b) {
    b.onResolve({ filter: /-wasm\.mjs$/ }, (args) => (args.kind === 'dynamic-import' ? { path: `./${basename(args.path)}`, external: true } : null));
    b.onLoad({ filter: /truehdDecoder\.ts$/ }, (args) => {
      const text = readFileSync(args.path, 'utf8');
      const flat = text.replaceAll('new URL("../ac3dts/ac3dts-wasm.mjs", import.meta.url)', 'new URL("./ac3dts-wasm.mjs", import.meta.url)');
      if (flat === text) throw new Error('lumen: truehdDecoder.ts no longer names ac3dts-wasm.mjs as expected; check web/vite/lumen.ts');
      return { contents: flat, loader: 'ts' };
    });
  }
};

/* Built once per commit, then read back and checked like their build does. */
async function compile(): Promise<string> {
  const out = join(CACHE, 'dist');
  const stamp = join(out, '.built');
  if (existsSync(stamp) && readFileSync(stamp, 'utf8') === TREE) return out;
  const src = await source();
  const core = join(src, 'lumen-core');
  rmSync(out, { recursive: true, force: true });
  mkdirSync(out, { recursive: true });
  await build({
    entryPoints: { 'lumen-core': join(core, 'src/index.ts') },
    outdir: out,
    bundle: true,
    format: 'esm',
    splitting: true,
    chunkNames: 'lumen-[name]-[hash]',
    platform: 'browser',
    target: 'es2022',
    minify: true,
    legalComments: 'linked',
    logLevel: 'warning',
    tsconfig: join(core, 'tsconfig.json'),
    // Its one dependency (the FLAC decoder) comes from Seedy's own packages.
    nodePaths: [join(WEB, 'node_modules')],
    plugins: [flatAssets]
  });
  for (const f of RAW) copyFileSync(join(core, 'src', f), join(out, basename(f)));
  copyFileSync(join(src, 'LICENSE'), join(out, 'LICENSE'));
  writeFileSync(join(out, 'SOURCE'), `Lumen (AGPL-3.0): https://github.com/LK59/lumen/tree/${COMMIT}/lumen-core\n`);

  const problems: string[] = [];
  for (const f of RAW) if (sha256(readFileSync(join(core, 'src', f))) !== sha256(readFileSync(join(out, basename(f))))) problems.push(`${basename(f)} differs from its source`);
  const emitted = readdirSync(out).filter((n) => n.endsWith('.js'));
  const named = new Set<string>();
  for (const n of emitted) {
    const code = readFileSync(join(out, n), 'utf8');
    for (const m of code.matchAll(/new URL\(\s*"([^"]+)"\s*,\s*import\.meta\.url\s*\)/g)) named.add(m[1]);
    for (const m of code.matchAll(/\bimport\(\s*"(\.[^"]+)"\s*\)/g)) named.add(m[1]);
    for (const m of code.matchAll(/\bfrom\s*"(\.[^"]+)"/g)) named.add(m[1]);
    if (/ENVIRONMENT_IS_WORKER/.test(code)) problems.push(`${n} carries an emscripten module`);
  }
  for (const p of named) {
    if (!p.startsWith('./') || p.includes('/', 2)) problems.push(`address outside the folder: ${p}`);
    else if (!existsSync(join(out, p))) problems.push(`named but missing: ${p}`);
  }
  for (const f of RAW) if (!named.has(`./${basename(f)}`)) problems.push(`${basename(f)} is named by no module`);
  if (problems.length) throw new Error(`lumen: the build emitted something unexpected:\n  ${problems.join('\n  ')}`);
  writeFileSync(stamp, TREE);
  return out;
}

let loading: Promise<Map<string, Buffer>> | null = null;

/* Everything served under assets/lumen-<commit>/, by name. */
function files(): Promise<Map<string, Buffer>> {
  loading ??= (async () => {
    const dir = await compile();
    return new Map(readdirSync(dir).filter((n) => !n.startsWith('.')).map((n) => [n, readFileSync(join(dir, n))] as const));
  })();
  loading.catch(() => { loading = null; });
  return loading;
}

const TYPES: Record<string, string> = { js: 'text/javascript', mjs: 'text/javascript' };

export function lumen(): Plugin {
  return {
    name: 'seedy-lumen',
    config: () => ({ define: { __LUMEN_VERSION__: JSON.stringify(SHORT) } }),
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
          res.end(body);
        }, next);
      });
    },
    async generateBundle() {
      for (const [name, source] of await files()) this.emitFile({ type: 'asset', fileName: `${BASE}/${name}`, source });
    }
  };
}
