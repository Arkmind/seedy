import type { Plugin } from 'vite';
import { transform } from 'esbuild';
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

/* The French dictionaries (src/i18n/fr/*.ts) as one i18n/fr.json next to the app: the server reads it to write
   browser notifications in the person's language (Services/Words.cs). */

const DIR = fileURLToPath(new URL('../src/i18n/fr/', import.meta.url));

async function french(): Promise<Record<string, string>> {
  const all: Record<string, string> = {};
  for (const file of readdirSync(DIR).filter((f) => f.endsWith('.ts')).sort()) {
    const { code } = await transform(readFileSync(join(DIR, file), 'utf8'), { loader: 'ts', format: 'esm' });
    const mod = (await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'))) as { default: Record<string, string> };
    Object.assign(all, mod.default);
  }
  return all;
}

export function words(): Plugin {
  return {
    name: 'seedy-words',
    apply: 'build',
    async generateBundle() {
      this.emitFile({ type: 'asset', fileName: 'i18n/fr.json', source: JSON.stringify(await french()) });
    }
  };
}
