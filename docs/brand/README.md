# OpenPitchAI brand: "Night pitch"

The OP<sup>AI</sup> lettermark is the logo. A geometric O and P in white, with a slight cool tint, carry a small sky-blue
"AI". Behind them sits a night pitch drawn tone-on-tone: the goal and box at the top, a ball, a pass and a player
low down. The pitch is background only. The letters carry the name.

![Preview](preview.png)

## Files

| File | Use it for |
|---|---|
| `openpitchai-logo.svg`, `png/openpitchai-logo-512.png`, `-1024.png` | The full logo (2:1 tile): README header, social cards, slides. It carries its own background, so it works on light and dark pages. |
| `openpitchai-mark-on-dark.svg`, `png/openpitchai-mark-on-dark-*.png` | The mark alone, transparent, for dark backgrounds (white letters, sky-blue AI). |
| `openpitchai-mark-on-light.svg`, `png/openpitchai-mark-on-light-*.png` | The mark alone, transparent, for light backgrounds (ink letters, accent-blue AI). |
| `openpitchai-icon.svg` | App icon master: full bleed on the 108 × 108 adaptive-icon grid, with everything that matters inside the central 66. Use it as is for maskable icons. |
| `openpitchai-icon-background.svg`, `-foreground.svg`, `-monochrome.svg` | The three Android adaptive-icon layers. The monochrome layer (the mark alone) is the themed icon. |
| `openpitchai-icon-small.svg`, `favicon.svg` | Icons below 48 px: the plain night tile with the mark, no pitch drawing (at 16 and 32 px it would only be noise). |
| `png/openpitchai-icon-512.png`, `-1024.png`, `png/icon-192.png`, `png/icon-512.png` | Rounded-square app icon (the central 80 of the grid). |
| `png/icon-maskable-512.png` | PWA `"purpose": "maskable"`. |
| `png/apple-touch-icon-180.png` | iOS home screen. Opaque; iOS rounds the corners itself. |
| `png/favicon-16.png`, `-32.png`, `-48.png`, `png/favicon.ico` | Browser tabs. |
| `icon.svg` | Same as `openpitchai-icon.svg`; kept for scripts that read the old path. |
| `concepts/` | The three concepts the owner chose from (A was picked). Record only. |

The Android app uses the same geometry. `app/src/main/res/drawable/ic_launcher_background.xml`, `_foreground.xml` and
`_monochrome.xml` form the adaptive icon. `ic_brand_tile.xml` is the tile on the start screen and in About. The legacy
`mipmap-*/ic_launcher*.png` files are bitmaps.

## Rules

- **Colours:**
  - night `#0E2A22` with stripes `#10301F`;
  - pitch lines `#7FD1A8` at 30% opacity;
  - letters `#FFFFFF` → `#D7F0FF` (top to bottom);
  - AI `#38BDF8` on dark;
  - on light: ink `#0F172A` with accent `#0284C7`.
- **Clear space:** at least the height of the "AI" on every side of the mark. Never place the mark on top of the
  pitch drawing anywhere else; the logo tile already does that.
- **Don't:**
  - recolour the letters;
  - stretch the mark or add outlines or shadows;
  - set "OP" in another typeface;
  - drop the "AI";
  - use the dark-background mark on a light page.
- **Next to the name:** use the icon tile followed by the word "OpenPitch**AI**" in the UI font, with "AI" in the
  accent colour. The start screen and the site headers work this way.
- **Small sizes:** below 48 px use `favicon.svg` / `openpitchai-icon-small.svg`. From 48 px up, use the full icon.
  The icon's "AI" is larger and heavier than the logo's so that it still reads at 48 px.

## Regenerating

```sh
python -I docs/brand/tools/brand_final.py   # SVGs here + the Android drawables
node docs/brand/tools/render.cjs            # PNGs, favicon.ico, legacy mipmaps, preview.png (needs: cd web && npm ci)
```

Edit the generator, not the generated files. `tools/brand2.py` and `tools/brand2_preview.py` made the concepts.
