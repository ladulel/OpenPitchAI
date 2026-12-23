/** Canvas font string; Inter is self-hosted (see src/styles.css). */
export const FONT = (weight: number, px: number) => `${weight} ${px.toFixed(2)}px "Inter Variable", "Inter", system-ui, -apple-system, "Segoe UI", Roboto, sans-serif`;

/** Draws text centred on (x, y) the way Android centres by font ascent/descent. */
export function drawCentered(c: CanvasRenderingContext2D, label: string, x: number, y: number) {
  c.textAlign = 'center';
  c.textBaseline = 'alphabetic';
  const m = c.measureText(label);
  const asc = m.fontBoundingBoxAscent ?? m.actualBoundingBoxAscent;
  const desc = m.fontBoundingBoxDescent ?? m.actualBoundingBoxDescent;
  c.fillText(label, x, y + (asc - desc) / 2);
}
