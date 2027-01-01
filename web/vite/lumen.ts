import type { Plugin } from 'vite';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

/* Lumen (src/player/remux-media.ts) is bundled like any package; its license, and those of the decoders it carries, go
   with it at assets/lumen-<version>/. */

const PKG = fileURLToPath(new URL('../node_modules/@lk59/lumen-core/', import.meta.url));
const { version, repository } = JSON.parse(readFileSync(join(PKG, 'package.json'), 'utf8'));
const REPOSITORY = repository.url.replace(/^git\+|\.git$/g, '');

export function lumen(): Plugin {
  return {
    name: 'seedy-lumen',
    // It finds its worker and decoders next to its own module, which the dev server's bundling ahead would move.
    config: () => ({ optimizeDeps: { exclude: ['@lk59/lumen-core'] } }),
    generateBundle() {
      const ship = (name: string, source: string | Uint8Array) => this.emitFile({ type: 'asset', fileName: `assets/lumen-${version}/${name}`, source });
      const texts = readdirSync(join(PKG, 'licenses')).map((n) => `licenses/${n}`);
      for (const name of ['LICENSE', 'THIRD-PARTY-NOTICES.md', ...texts]) ship(name, readFileSync(join(PKG, name)));
      ship('SOURCE', `Lumen ${version} (MPL-2.0): ${REPOSITORY}/tree/v${version}.0/lumen-core\n`);
    }
  };
}
