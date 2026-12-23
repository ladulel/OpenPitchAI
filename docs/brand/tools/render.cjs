// Renders the brand PNGs, favicons, Android legacy mipmaps and docs/brand/preview.png from the SVGs that
// brand_final.py writes. Uses the Playwright Chromium installed for the web app (cd web && npm ci).
//   python -I docs/brand/tools/brand_final.py && node docs/brand/tools/render.cjs
const path = require('node:path');
const fs = require('node:fs');
const root = path.resolve(__dirname, '../../..');
const { chromium } = require(require.resolve('playwright', { paths: [path.join(root, 'web')] }));

const brand = path.join(root, 'docs/brand');
const png = path.join(brand, 'png');
const res = path.join(root, 'app/src/main/res');
fs.mkdirSync(png, { recursive: true });
const read = (f) => fs.readFileSync(path.join(brand, f), 'utf8');
const inner = (s) => s.replace(/^[\s\S]*?<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '');
const ICON = inner(read('openpitchai-icon.svg'));
const SMALL = inner(read('openpitchai-icon-small.svg'));
const MONO = inner(read('openpitchai-icon-monochrome.svg'));

// The launcher shows the central 72 of the 108 grid; plain web/desktop icons use the central 80, rounded.
const crop = (body, x, size, rx) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${x} ${x} ${size} ${size}">` +
  (rx != null ? `<defs><clipPath id="c"><rect x="${x}" y="${x}" width="${size}" height="${size}" rx="${rx}"/></clipPath></defs><g clip-path="url(#c)">${body}</g>` : body) + '</svg>';
const plain = (body) => crop(body, 14, 80, 18);
const round = (body) => crop(body, 18, 72, 36);
const full = (body) => crop(body, 0, 108, null);

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  async function shot(svg, w, h, file, bg = 'transparent') {
    await page.setViewportSize({ width: w, height: h });
    const sized = svg.replace('<svg ', `<svg width="${w}" height="${h}" `);
    await page.setContent(`<!doctype html><html><body style="margin:0;background:${bg}">${sized}</body></html>`);
    await page.screenshot({ path: file, omitBackground: bg === 'transparent', clip: { x: 0, y: 0, width: w, height: h } });
  }
  // Logos and marks.
  for (const w of [512, 1024]) {
    await shot(read('openpitchai-logo.svg'), w, w / 2, path.join(png, `openpitchai-logo-${w}.png`));
    await shot(read('openpitchai-mark-on-dark.svg'), w, (w * 3) / 8, path.join(png, `openpitchai-mark-on-dark-${w}.png`));
    await shot(read('openpitchai-mark-on-light.svg'), w, (w * 3) / 8, path.join(png, `openpitchai-mark-on-light-${w}.png`));
    await shot(plain(ICON), w, w, path.join(png, `openpitchai-icon-${w}.png`));
  }
  // Web icons and favicons. Below 48 px the pitch drawing is only noise, so 16 and 32 use the plain night tile.
  await shot(plain(SMALL), 16, 16, path.join(png, 'favicon-16.png'));
  await shot(plain(SMALL), 32, 32, path.join(png, 'favicon-32.png'));
  await shot(plain(ICON), 48, 48, path.join(png, 'favicon-48.png'));
  await shot(crop(ICON, 14, 80, null), 180, 180, path.join(png, 'apple-touch-icon-180.png'), '#0E2A22'); // iOS rounds it
  await shot(plain(ICON), 192, 192, path.join(png, 'icon-192.png'));
  await shot(plain(ICON), 512, 512, path.join(png, 'icon-512.png'));
  await shot(full(ICON), 512, 512, path.join(png, 'icon-maskable-512.png'));
  fs.writeFileSync(path.join(brand, 'favicon.svg'), plain(SMALL) + '\n');
  // favicon.ico with PNG entries (16, 32, 48): a 6-byte header, a 16-byte entry per image, then the PNGs.
  const icoPngs = [16, 32, 48].map((n) => [n, fs.readFileSync(path.join(png, `favicon-${n}.png`))]);
  const head = Buffer.alloc(6 + 16 * icoPngs.length);
  head.writeUInt16LE(0, 0); head.writeUInt16LE(1, 2); head.writeUInt16LE(icoPngs.length, 4);
  let offset = head.length;
  icoPngs.forEach(([n, buf], i) => {
    const e = 6 + 16 * i;
    head.writeUInt8(n, e); head.writeUInt8(n, e + 1); head.writeUInt16LE(1, e + 4); head.writeUInt16LE(32, e + 6);
    head.writeUInt32LE(buf.length, e + 8); head.writeUInt32LE(offset, e + 12); offset += buf.length;
  });
  fs.writeFileSync(path.join(png, 'favicon.ico'), Buffer.concat([head, ...icoPngs.map(([, b]) => b)]));
  // Android legacy launcher icons (pre-adaptive launchers and anything that asks for a bitmap).
  for (const [d, s] of [['mdpi', 48], ['hdpi', 72], ['xhdpi', 96], ['xxhdpi', 144], ['xxxhdpi', 192]]) {
    const dir = path.join(res, `mipmap-${d}`);
    fs.mkdirSync(dir, { recursive: true });
    await shot(crop(ICON, 18, 72, 14), s, s, path.join(dir, 'ic_launcher.png'));
    await shot(round(ICON), s, s, path.join(dir, 'ic_launcher_round.png'));
  }
  // Preview sheet.
  const tile = (svg, s, r) => `<div style="width:${s}px;height:${s}px;border-radius:${r};overflow:hidden;flex:none;box-shadow:0 1px 4px #0004">${svg.replace('<svg ', `<svg width="${s}" height="${s}" `)}</div>`;
  const row = (bg, fg) => `<div style="display:flex;gap:18px;align-items:center;padding:18px 22px;background:${bg};color:${fg}">` +
    [16, 32].map((s) => tile(plain(SMALL), s, '22%')).join('') +
    [48, 72, 120].map((s) => tile(round(ICON), s, '50%')).join('') + [48, 72, 120].map((s) => tile(crop(ICON, 18, 72, 16), s, '0')).join('') + '</div>';
  const mono = (fg, bg) => [48, 72, 120].map((s) => `<div style="width:${s}px;height:${s}px;border-radius:50%;background:${bg};color:${fg};flex:none">${crop(MONO.replaceAll('#000000', 'currentColor'), 18, 72, null).replace('<svg ', `<svg width="${s}" height="${s}" `)}</div>`).join('');
  const sheet = `<!doctype html><html><body style="margin:0;font:14px system-ui,Segoe UI,Arial;width:1200px;background:#F8FAFC;color:#0F172A">
  <div style="padding:18px 22px"><b style="font-size:20px">OpenPitchAI brand: Night pitch (final)</b><br>Favicons 16/32, launcher icons 48/72/120 (circle and rounded square), themed icon, logo and marks.</div>
  ${row('linear-gradient(135deg,#DCE6F5,#F6E7DA)', '#0F172A')}${row('linear-gradient(135deg,#0B1220,#2A1F3B)', '#fff')}
  <div style="display:flex;gap:18px;align-items:center;padding:18px 22px;background:#EEF2FF">${mono('#1D4E89', '#D6E3FF')}${mono('#D6E3FF', '#1B2A3F')}</div>
  <div style="display:flex;gap:22px;align-items:center;padding:18px 22px">
    <div style="border-radius:28px;overflow:hidden;width:440px;height:220px">${read('openpitchai-logo.svg').replace(/width="\d+" height="\d+"/, 'width="440" height="220"')}</div>
    <div style="background:#0F172A;border-radius:16px;padding:8px">${read('openpitchai-mark-on-dark.svg').replace(/width="\d+" height="\d+"/, 'width="300" height="112"')}</div>
    <div style="background:#fff;border:1px solid #E2E8F0;border-radius:16px;padding:8px">${read('openpitchai-mark-on-light.svg').replace(/width="\d+" height="\d+"/, 'width="300" height="112"')}</div>
  </div></body></html>`;
  await page.setViewportSize({ width: 1200, height: 800 });
  await page.setContent(sheet);
  await page.screenshot({ path: path.join(brand, 'preview.png'), fullPage: true });
  await browser.close();
  console.log('pngs written');
})();
