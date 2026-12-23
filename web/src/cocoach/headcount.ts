// Port of LayoutTidier's headcount re-balancer: change the number of players the way a coach would.
import type { G, Player, Team } from '../model/types';
import { PitchLayout, type Pt } from '../model/pitch';
import * as Ops from '../model/ops';
import type { Bounds } from '../model/ops';
import { bounds, drillArea, enforceSpacing } from '../model/tidy';

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v));
const OUTFIELD = ['HOME', 'AWAY', 'NEUTRAL'] as const;
type Outfield = (typeof OUTFIELD)[number];

/** The player of [mates] to give up first: the most crowded one, the ball carrier last. */
function mostCrowded(g: G, mates: Player[]): Player | undefined {
  const carriers = new Set(g.equipment.filter((e) => Ops.isBall(e) && e.attachedToPlayerId).map((e) => e.attachedToPlayerId!));
  const gap = (p: Player) => Math.min(Infinity, ...mates.filter((m) => m.id !== p.id).map((m) => Math.hypot(m.x - p.x, m.y - p.y)));
  return mates.map((p) => ({ p, c: carriers.has(p.id) ? 1 : 0, d: Math.fround(gap(p)) }))
    .sort((a, b) => a.c - b.c || (a.d === b.d ? 0 : a.d - b.d))[0]?.p;
}

/**
 * Changes the number of players to [target]: goalkeepers stay, the two sides keep their ratio (8v8 at 16 becomes 7v7
 * at 14), the most crowded player on a side goes first, and new players take the biggest open space.
 */
export function rebalanceHeadcount(g: G, target: number): G {
  const goal = clamp(target, 0, 40);
  if (g.players.length === goal) return g;
  if (!g.players.length) return addPlayers(g, [['HOME', Math.floor((goal + 1) / 2)], ['AWAY', Math.floor(goal / 2)]]);

  const keepers = g.players.filter((p) => p.team === 'GOALKEEPER');
  const count = (t: Team) => g.players.filter((p) => p.team === t).length;
  const counts: Record<Outfield, number> = { HOME: count('HOME'), AWAY: count('AWAY'), NEUTRAL: count('NEUTRAL') };
  if (goal < keepers.length) {
    return removePlayers(g, new Set([...g.players.filter((p) => p.team !== 'GOALKEEPER'), ...keepers.slice(goal)].map((p) => p.id)));
  }
  // Neutrals stay unless the two sides would have to give up their last players.
  const outfieldGoal = goal - keepers.length;
  const sides = ['HOME', 'AWAY'] as const;
  const sideNow = counts.HOME + counts.AWAY, sidesPresent = sides.filter((t) => counts[t] > 0).length;
  const keepNeutrals = outfieldGoal - counts.NEUTRAL >= sidesPresent ? counts.NEUTRAL : Math.max(0, outfieldGoal - sidesPresent);
  const sideGoal = outfieldGoal - keepNeutrals;
  const desired: Record<Outfield, number> = { HOME: Math.floor((sideGoal + 1) / 2), AWAY: Math.floor(sideGoal / 2), NEUTRAL: keepNeutrals };
  if (sideNow > 0) {
    // Largest-remainder rounding keeps the ratio.
    const exact = { HOME: (counts.HOME * sideGoal) / sideNow, AWAY: (counts.AWAY * sideGoal) / sideNow };
    sides.forEach((t) => { desired[t] = Math.floor(exact[t]); });
    let left = sideGoal - desired.HOME - desired.AWAY;
    [...sides].sort((a, b) => Math.fround(exact[b] % 1) - Math.fround(exact[a] % 1)).forEach((t) => { if (left > 0) { desired[t]++; left--; } });
    // A side that had players keeps at least one while there is room.
    for (const t of sides) {
      if (!(counts[t] > 0 && desired[t] === 0 && sideGoal >= 2)) continue;
      const donor = desired.HOME >= desired.AWAY ? 'HOME' : 'AWAY';
      if (desired[donor] > 1) { desired[donor]--; desired[t] = 1; }
    }
  }
  const gone = new Set<string>();
  for (const t of OUTFIELD) {
    for (let extra = counts[t] - desired[t]; extra > 0; extra--) {
      const pick = mostCrowded(g, g.players.filter((p) => p.team === t && !gone.has(p.id)));
      if (pick) gone.add(pick.id);
    }
  }
  return addPlayers(removePlayers(g, gone), OUTFIELD.map((t) => [t, Math.max(0, desired[t] - counts[t])]));
}

/** Removes [n] players of [team], the most crowded first (the ball carrier last). */
export function removeFromTeam(g: G, team: Team, n: number): G {
  const ids = new Set<string>();
  for (let i = 0; i < n; i++) {
    const pick = mostCrowded(g, g.players.filter((p) => p.team === team && !ids.has(p.id)));
    if (pick) ids.add(pick.id);
  }
  return removePlayers(g, ids);
}

/** Deletes players together with the arrows that belonged only to them. */
function removePlayers(g: G, ids: Set<string>): G {
  if (!ids.size) return g;
  const near = 0.6 * PitchLayout.of(g).upy;
  const at = (p: Player, x: number, y: number) => Math.hypot(p.x - x, p.y - y) < near;
  const gone = g.players.filter((p) => ids.has(p.id)), stays = g.players.filter((p) => !ids.has(p.id));
  const onGone = (x: number, y: number) => gone.some((p) => at(p, x, y)) && !stays.some((p) => at(p, x, y));
  const orphans = g.lines.filter((l) => onGone(l.startX, l.startY) || onGone(l.endX, l.endY)).map((l) => l.id);
  return Ops.del(g, new Set([...ids, ...orphans]));
}

/** Adds players per team at the most open spot of each team's area (inside the drill's zone when there is one). */
export function addPlayers(g: G, perTeam: [Team, number][]): G {
  const layout = PitchLayout.of(g), upy = layout.upy;
  const box = drillArea(g);
  // Inside a marked area new players stand clear of its lines (like rondo defenders); on open grass 0.8 yd in.
  const inset = box ? clamp((Math.min(box.maxX - box.minX, box.maxY - box.minY) / upy) * 0.18, 0.8, 2.5) * upy : 0.8 * upy;
  const outer = box ?? bounds(layout.left, layout.top, layout.right, layout.bottom);
  const area = bounds(outer.minX + inset, outer.minY + inset, outer.maxX - inset, outer.maxY - inset);
  const edgeDist = (p: Player, b: Bounds) => Math.min(Math.abs(p.x - b.minX), Math.abs(p.x - b.maxX), Math.abs(p.y - b.minY), Math.abs(p.y - b.maxY));
  const step = 0.5 * upy;
  let out = g;
  for (const [team, n] of perTeam) for (let i = 0; i < n; i++) {
    const mates = out.players.filter((p) => p.team === team);
    let candidates: Pt[] = [];
    if (box && mates.length >= 2 && mates.every((p) => edgeDist(p, box) <= 1.2 * upy)) {
      // A team that stands on the area's lines (rondo attackers) gets its new player on the lines too.
      for (let x = box.minX; x <= box.maxX + 1e-3; x += step) candidates.push({ x, y: box.minY }, { x, y: box.maxY });
      for (let y = box.minY; y <= box.maxY + 1e-3; y += step) candidates.push({ x: box.minX, y }, { x: box.maxX, y });
    } else {
      // Prefer the team's own region (its players' box, grown by 4 yd), falling back to the whole area.
      const grow = 4 * upy, xs = mates.map((p) => p.x), ys = mates.map((p) => p.y);
      const region = mates.length >= 2
        ? bounds(Math.max(area.minX, Math.min(...xs) - grow), Math.max(area.minY, Math.min(...ys) - grow), Math.min(area.maxX, Math.max(...xs) + grow), Math.min(area.maxY, Math.max(...ys) + grow))
        : area;
      candidates = grid(region.maxX > region.minX && region.maxY > region.minY ? region : area, step);
    }
    const spot = openSpot(out, candidates, upy);
    out = Ops.addPlayer(out, team, spot.x, spot.y)[0];
  }
  // New players follow the same spacing rules as generated drills; the existing ones stay where they are.
  const had = new Set(g.players.map((p) => p.id));
  return enforceSpacing(out, new Set(out.players.filter((p) => !had.has(p.id)).map((p) => p.id)), new Set())[0];
}

function grid(b: Bounds, step: number): Pt[] {
  if (b.maxX < b.minX || b.maxY < b.minY) return [{ x: b.cx, y: b.cy }];
  const nx = clamp(Math.ceil((b.maxX - b.minX) / step - 1e-4), 0, 200), ny = clamp(Math.ceil((b.maxY - b.minY) / step - 1e-4), 0, 200);
  const out: Pt[] = [];
  for (let i = 0; i <= nx; i++) for (let j = 0; j <= ny; j++) out.push({ x: Math.min(b.minX + i * step, b.maxX), y: Math.min(b.minY + j * step, b.maxY) });
  return out;
}

/** The candidate farthest from every player, marker and label (ties go to the middle of the candidates). */
function openSpot(g: G, candidates: Pt[], upy: number): Pt {
  const cx = candidates.reduce((s, p) => s + p.x, 0) / candidates.length, cy = candidates.reduce((s, p) => s + p.y, 0) / candidates.length;
  // Text labels count too (sampled along their width), so a new player never lands on "15 x 15 yd".
  const obstacles: Pt[] = [
    ...g.players, ...g.equipment.filter((e) => !Ops.isBall(e)),
    ...g.labels.flatMap((t) => [-1, -0.5, 0, 0.5, 1].map((f) => ({ x: t.x + f * t.text.length * 0.3 * upy, y: t.y }))),
  ];
  let best = candidates[0], bestScore = -Infinity;
  for (const c of candidates) {
    const toMiddle = Math.hypot(c.x - cx, c.y - cy);
    // A slight pull to the middle, so ties do not all land on an edge.
    const score = obstacles.length ? Math.min(...obstacles.map((o) => Math.hypot(o.x - c.x, o.y - c.y))) - toMiddle * 0.05 : -toMiddle;
    // Mirror-image spots score the same up to rounding: keep the first, as Android does.
    if (score > bestScore + 1e-3) { bestScore = score; best = c; }
  }
  return best;
}
