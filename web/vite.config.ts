import { defineConfig, type Plugin } from 'vite';
import { readFileSync, writeFileSync, mkdirSync, readdirSync, statSync, copyFileSync } from 'node:fs';
import { join, relative } from 'node:path';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';

const __dirname = fileURLToPath(new URL('.', import.meta.url));

/**
 * After the build: write the service worker with the exact list of files to precache (offline use),
 * and a copy of index.html at /join/ so join links work on plain static hosting.
 */
function pwa(): Plugin {
  return {
    name: 'openpitchai-pwa',
    apply: 'build',
    closeBundle() {
      const dist = join(__dirname, 'dist');
      const files: string[] = [];
      const walk = (d: string) => {
        for (const n of readdirSync(d)) {
          const p = join(d, n);
          if (statSync(p).isDirectory()) walk(p);
          else files.push('/' + relative(dist, p).replace(/\\/g, '/'));
        }
      };
      walk(dist);
      // The Claude SDK is only for coaches who connect Claude, which needs the network anyway.
      const precache = files.filter((f) => !/^\/assets\/(claude|node\.browser)-/.test(f) && !f.endsWith('.map') && f !== '/sw.js' && f !== '/.htaccess' && !f.startsWith('/join/') && f !== '/config.js');
      const version = createHash('sha256').update(precache.join('\n')).digest('hex').slice(0, 12);
      const sw = readFileSync(join(__dirname, 'src/sw.template.js'), 'utf8')
        .replace('__VERSION__', version)
        .replace('__PRECACHE__', JSON.stringify(['/', ...precache.filter((f) => f !== '/index.html')]));
      writeFileSync(join(dist, 'sw.js'), sw);
      mkdirSync(join(dist, 'join'), { recursive: true });
      copyFileSync(join(dist, 'index.html'), join(dist, 'join', 'index.html'));
    },
  };
}

export default defineConfig({
  plugins: [pwa()],
  esbuild: { jsx: 'automatic', jsxImportSource: 'preact' },
  server: { port: 5173, strictPort: true, fs: { allow: ['..'] } },
  preview: { port: 4173, strictPort: true },
  build: { target: 'es2021', sourcemap: false, chunkSizeWarningLimit: 700, assetsInlineLimit: 0 },
  test: {
    environment: 'node',
    include: ['test/**/*.test.ts'],
  },
} as any);
