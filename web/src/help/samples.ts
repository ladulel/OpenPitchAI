// "Try it" samples and the sandbox they open in (Help.kt: Sandbox, HelpSamples). Port of the Android rules:
// a sample's id starts with "sample-", edits stay in memory, and only "Keep a copy" makes a new, ordinary exercise.
import { fromG } from '../model/codec';
import { newId } from '../model/ids';
import type { Exercise, G } from '../model/types';
import { buildOut, messy, rondo, smallSided } from './drills';

/** Sample exercises carry this id prefix; the library refuses them, so a sample can never be saved or synced by mistake. */
export const SAMPLE_ID_PREFIX = 'sample-';
export const isSampleId = (id: string) => id.startsWith(SAMPLE_ID_PREFIX);

export const SAMPLE_TITLE_PREFIX = 'Sample: ';
export const keptTitle = (title?: string) => (title ?? '').replace(/^Sample: /, '').trim() || 'Untitled exercise';

export const HelpSamples = {
  DRAWING_RONDO: 'drawing-rondo', EDITING_POSSESSION: 'editing-possession', TIDY_MESSY: 'tidy-messy', TEAMS_BUILDOUT: 'teams-buildout',
  ALL: ['drawing-rondo', 'editing-possession', 'tidy-messy', 'teams-buildout'],
  /** The topic that owns each sample: Back from a sample returns there. */
  TOPIC: { 'drawing-rondo': 'drawing', 'editing-possession': 'editing', 'tidy-messy': 'tidy', 'teams-buildout': 'teams' } as Record<string, string>,
} as const;

const make = (key: string, title: string, minutes: number, g: G, fieldDimensions?: string): Exercise => ({
  id: SAMPLE_ID_PREFIX + key, title: SAMPLE_TITLE_PREFIX + title, durationMinutes: minutes, ...(fieldDimensions ? { fieldDimensions } : {}), graphic: fromG(g),
});

/** A fresh copy of a sample exercise (every call builds new ids, so one sandbox never leaks into the next). */
export function buildSample(key: string): Exercise | null {
  switch (key) {
    case HelpSamples.DRAWING_RONDO: return make(key, '5v2 rondo', 10, rondo(5, 2, 15), '15 x 15 yd');
    case HelpSamples.EDITING_POSSESSION: return make(key, '5v5 small-sided game', 15, smallSided(5, 40, 30), '40 x 30 yd');
    case HelpSamples.TEAMS_BUILDOUT: return make(key, '8v6 build-out', 15, buildOut());
    case HelpSamples.TIDY_MESSY: return make(key, 'Messy layout', 10, messy());
    default: return null;
  }
}

/**
 * A sample opened in the editor. Edits stay in memory: nothing is written to the library and nothing reaches the sync
 * outbox, because the library (whose save hook feeds sync) is only touched by [keep], which makes a new exercise with
 * its own id. [save] is that hook; the app passes the library's save.
 */
export class Sandbox {
  current: Exercise;
  kept: Exercise | null = null;
  constructor(readonly sample: Exercise, private save: (e: Exercise) => Promise<unknown> | void) { this.current = sample; }

  /** The editor's autosave. Memory only. */
  edited(e: Exercise) { this.current = e; }

  /** "Keep a copy": a brand new exercise (fresh id, no "Sample:" in the title) saved to the library once. */
  async keep(): Promise<Exercise> {
    const { parentExerciseId: _p, updatedAt: _u, authorId: _a, ...rest } = this.current;
    const copy: Exercise = { ...rest, id: newId('ex'), title: keptTitle(this.current.title) };
    await this.save(copy);
    this.kept = copy;
    return copy;
  }
}
