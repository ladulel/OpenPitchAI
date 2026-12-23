// Renders the PWA icons, favicon and iPhone splash screens (npm run icons; output goes to public/icons).
// Uses Playwright's Chromium, so no image libraries are needed.
//
// Brand: logo A "Night pitch" from docs/brand/ (see docs/brand/README.md). BRAND_SOURCE is the full-bleed 108-grid
// icon master; BRAND_SMALL is the plain tile used below 48 px (favicon, header). The brand's own rendered PNGs in
// docs/brand/png/ are copied as they are, so the web icons match Android's pixel for pixel; only the iPhone splash
// screens are rendered here. Set BRAND_SOURCE to null for the neutral placeholder.
import { chromium } from '@playwright/test';
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const here = import.meta.dirname;
const out = resolve(here, '../public/icons');
mkdirSync(out, { recursive: true });
const BRAND = resolve(here, '../../docs/brand');
const BRAND_SOURCE = resolve(BRAND, 'openpitchai-icon.svg');
const BRAND_SMALL = BRAND_SOURCE ? resolve(BRAND, 'favicon.svg') : null;
const BRAND_PNG = BRAND_SOURCE ? resolve(BRAND, 'png') : null;

// Neutral placeholder on the same 108 x 108 adaptive-icon grid: a plain slate tile with the initials. Not a logo.
const PLACEHOLDER = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108"><rect width="108" height="108" fill="#475569"/>
  <text x="54" y="63" text-anchor="middle" font-family="system-ui,Segoe UI,Arial,sans-serif" font-size="26" font-weight="700" fill="#fff">OP</text></svg>`;
const master = (BRAND_SOURCE ? readFileSync(BRAND_SOURCE, 'utf8') : PLACEHOLDER).replace(/<!--[\s\S]*?-->/g, '');
const vb = /viewBox="([^"]+)"/.exec(master)?.[1].split(/[ ,]+/).map(Number) ?? [0, 0, 108, 108];
const inner = master.replace(/^[\s\S]*?<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '');
// Normalise any source viewBox onto the 108 grid so the crops below work for every logo file.
const grid = (body) => `<g transform="scale(${108 / vb[2]} ${108 / vb[3]}) translate(${-vb[0]} ${-vb[1]})">${body}</g>`;

// Plain icon: the adaptive-icon safe zone (central 66 of 108) zoomed a little and clipped to a rounded square.
const plain = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="14 14 80 80"><defs><clipPath id="c"><rect x="14" y="14" width="80" height="80" rx="18"/></clipPath></defs><g clip-path="url(#c)">${grid(inner)}</g></svg>`;
const full = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108">${grid(inner)}</svg>`;
const appleTouch = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="14 14 80 80">${grid(inner)}</svg>`; // iOS rounds it itself
const small = BRAND_SMALL ? readFileSync(BRAND_SMALL, 'utf8') : plain;
writeFileSync(resolve(out, 'favicon.svg'), small);
writeFileSync(resolve(out, 'logo.svg'), small); // header tile (HEADER_LOGO in src/ui/brand.ts), shown at 36 px

const browser = await chromium.launch();
const page = await browser.newPage();
async function png(svg, w, h, file, bg = 'transparent', iconFrac = 1, caption = false) {
  await page.setViewportSize({ width: w, height: h });
  const icon = Math.round(Math.min(w, h) * iconFrac);
  await page.setContent(`<!doctype html><html><body style="margin:0;width:${w}px;height:${h}px;background:${bg};display:flex;flex-direction:column;align-items:center;justify-content:center;gap:${Math.round(icon * 0.18)}px">
    <div style="width:${icon}px;height:${icon}px">${svg.replace('<svg ', `<svg width="${icon}" height="${icon}" `)}</div>
    ${caption ? `<div style="font:700 ${Math.round(icon * 0.2)}px system-ui,-apple-system,Segoe UI,sans-serif;color:#0F172A;letter-spacing:-0.01em">OpenPitch<span style="color:#0284C7">AI</span></div>` : ''}
  </body></html>`);
  await page.screenshot({ path: resolve(out, file), omitBackground: bg === 'transparent' });
}
const brandPngs = { 'icon-192.png': 'icon-192.png', 'icon-512.png': 'icon-512.png', 'icon-maskable-512.png': 'icon-maskable-512.png', 'apple-touch-icon.png': 'apple-touch-icon-180.png' };
if (BRAND_PNG && Object.values(brandPngs).every((f) => existsSync(resolve(BRAND_PNG, f)))) {
  for (const [to, from] of Object.entries(brandPngs)) copyFileSync(resolve(BRAND_PNG, from), resolve(out, to));
  copyFileSync(resolve(BRAND_PNG, 'favicon.ico'), resolve(out, '../favicon.ico')); // for browsers that ask for /favicon.ico
} else {
  await png(plain, 192, 192, 'icon-192.png');
  await png(plain, 512, 512, 'icon-512.png');
  await png(full, 512, 512, 'icon-maskable-512.png');
  await png(appleTouch, 180, 180, 'apple-touch-icon.png', '#0E2A22');
}
for (const [w, h] of [[750, 1334], [1125, 2436], [1170, 2532], [1179, 2556], [828, 1792], [1284, 2778], [1290, 2796]]) {
  await png(plain, w, h, `splash-${w}x${h}.png`, '#F8FAFC', 0.26, true);
}
await browser.close();
console.log('icons written to', out);
