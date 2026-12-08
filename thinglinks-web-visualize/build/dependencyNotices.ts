import fs from 'node:fs';
import path from 'node:path';
import type { Plugin } from 'vite';

// Collect the packages that contributed modules to the published chunks.
export function dependencyNotices(): Plugin {
  return {
    name: 'thinglinks-dependency-notices',
    apply: 'build',
    generateBundle(_options, output) {
      const roots = new Set<string>();
      for (const file of Object.values(output)) {
        if (file.type !== 'chunk') continue;
        for (const id of Object.keys(file.modules)) {
          const clean = id.replace(/^\0/, '').split('?')[0].replace(/\\/g, '/');
          const match = clean.match(/^(.*\/node_modules\/(?:@[^/]+\/)?[^/]+)/);
          if (match) roots.add(match[1]);
        }
      }

      const notices = new Map<string, string>();
      for (const root of roots) {
        const manifest = path.join(root, 'package.json');
        if (!fs.existsSync(manifest)) continue;
        const pkg = JSON.parse(fs.readFileSync(manifest, 'utf8'));
        const name = pkg.name + '@' + pkg.version;
        if (notices.has(name)) continue;
        const files = fs.readdirSync(root, { withFileTypes: true })
          .filter((entry) => entry.isFile() && /(^|[-_. ])(licen[cs]es?|copying|notices?)([-_. ]|$)/i.test(entry.name))
          .map((entry) => entry.name).sort();
        const lines = [name, 'Package archive: https://www.npmjs.com/package/' + pkg.name + '/v/' + pkg.version];
        if (pkg.license) lines.push('Declared license: ' + (pkg.license.type || pkg.license));
        for (const file of files) {
          lines.push(file, fs.readFileSync(path.join(root, file), 'utf8').trim());
        }
        notices.set(name, lines.join('\n'));
      }

      const entries = Array.from(notices.keys()).sort().map((name) => notices.get(name));
      this.emitFile({
        type: 'asset',
        fileName: 'licenses/BUNDLED-DEPENDENCIES.txt',
        source: entries.join('\n\n' + '='.repeat(72) + '\n\n') + '\n',
      });
    },
  };
}
