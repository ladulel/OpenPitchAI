// Blank graphics and new items (Graphic.blank and MainActivity.newExercise in Kotlin).
import type { Exercise, G, PitchPreset, Session } from './types';
import { fitUnitsPerYard, specOf, defaultHorizontal } from './pitch';
import { fromG } from './codec';
import { newId } from './ids';

export function blankG(preset: PitchPreset = 'HALF_PITCH', horizontal = true): G {
  return {
    pitch: preset, isHorizontalPitch: horizontal, showVerticalChannels: false, showFieldThirds: false,
    unitsPerYard: fitUnitsPerYard(specOf(preset)), displayUnit: 'YARDS',
    players: [], equipment: [], lines: [], zones: [], labels: [],
  };
}

export const portraitScreen = () => typeof window !== 'undefined' && window.innerHeight >= window.innerWidth;

export function newExercise(durationMinutes?: number): Exercise {
  const preset: PitchPreset = 'HALF_PITCH';
  const ex: Exercise = { id: newId('ex'), graphic: fromG(blankG(preset, defaultHorizontal(portraitScreen(), specOf(preset)))) };
  if (durationMinutes !== undefined) ex.durationMinutes = durationMinutes;
  return ex;
}

export const newSession = (): Session => ({ id: newId('s'), exercises: [] });
