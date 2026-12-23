// Mirrors schema/openpitchai.schema.json (v1) and app/.../SessionModels.kt. Field order matches the Kotlin
// declaration order, so files written here look like files written on Android.

export type FileKind = 'session' | 'exercise' | 'pack';
export type MeasurementUnit = 'YARDS' | 'METERS';
export type IntensityLoad = 'LOW_TECHNICAL' | 'MEDIUM_TACTICAL' | 'HIGH_CONDITIONING';
export type PitchPreset =
  | 'FULL_11V11' | 'HALF_PITCH' | 'BUILD_UP_THIRD' | 'SET_PIECE_BOX' | 'NINE_V_NINE' | 'SEVEN_V_SEVEN' | 'PENALTY_BOX' | 'BLANK_GRASS';
export type Team = 'HOME' | 'AWAY' | 'NEUTRAL' | 'GOALKEEPER';
export type EquipmentType =
  | 'BALL' | 'CONE' | 'DISC_MARKER' | 'GOAL_FULL' | 'GOAL_MINI' | 'MANNEQUIN' | 'COACH' | 'POLE' | 'HURDLE' | 'AGILITY_LADDER' | 'REBOUNDER';
export type LineStyle = 'SOLID_PASS' | 'DASHED_RUN' | 'SNAKED_DRIBBLE' | 'TRANSITION_COUNTER' | 'SHOT';
export type ZoneShape = 'RECTANGLE' | 'ELLIPSE';

export const PITCH_PRESETS: PitchPreset[] = ['FULL_11V11', 'HALF_PITCH', 'BUILD_UP_THIRD', 'SET_PIECE_BOX', 'NINE_V_NINE', 'SEVEN_V_SEVEN', 'PENALTY_BOX', 'BLANK_GRASS'];
export const TEAMS: Team[] = ['HOME', 'AWAY', 'NEUTRAL', 'GOALKEEPER'];
export const EQUIPMENT_TYPES: EquipmentType[] = ['BALL', 'CONE', 'DISC_MARKER', 'GOAL_FULL', 'GOAL_MINI', 'MANNEQUIN', 'COACH', 'POLE', 'HURDLE', 'AGILITY_LADDER', 'REBOUNDER'];
export const LINE_STYLES: LineStyle[] = ['SOLID_PASS', 'DASHED_RUN', 'SNAKED_DRIBBLE', 'TRANSITION_COUNTER', 'SHOT'];
export const ZONE_SHAPES: ZoneShape[] = ['RECTANGLE', 'ELLIPSE'];
export const INTENSITY_LOADS: IntensityLoad[] = ['LOW_TECHNICAL', 'MEDIUM_TACTICAL', 'HIGH_CONDITIONING'];

export const PITCH_LABEL: Record<PitchPreset, string> = {
  FULL_11V11: '11v11', HALF_PITCH: 'Half pitch', BUILD_UP_THIRD: 'Build-up third', SET_PIECE_BOX: 'Set-piece box',
  NINE_V_NINE: '9v9', SEVEN_V_SEVEN: '7v7', PENALTY_BOX: 'Penalty box', BLANK_GRASS: 'Blank grass',
};
export const EQUIPMENT_LABEL: Record<EquipmentType, string> = {
  BALL: 'Ball', CONE: 'Cone', DISC_MARKER: 'Disc', GOAL_FULL: 'Goal', GOAL_MINI: 'Mini goal', MANNEQUIN: 'Mannequin',
  COACH: 'Coach', POLE: 'Pole', HURDLE: 'Hurdle', AGILITY_LADDER: 'Ladder', REBOUNDER: 'Rebounder',
};
export const INTENSITY_LABEL: Record<IntensityLoad, string> = {
  LOW_TECHNICAL: 'Low / technical', MEDIUM_TACTICAL: 'Medium / tactical', HIGH_CONDITIONING: 'High / conditioning',
};
export const UNIT_SHORT: Record<MeasurementUnit, string> = { YARDS: 'yd', METERS: 'm' };
export const UNIT_PER_YARD: Record<MeasurementUnit, number> = { YARDS: 1, METERS: 0.9144 };

export interface Trigger { ifCondition: string; thenAction: string }
export interface Kit { name?: string; primaryColorHex: string; secondaryColorHex?: string; gkColorHex?: string }

export interface Player {
  id: string; x: number; y: number; team: Team; label: string;
  /** Degrees clockwise from "up" (towards y=0). */
  facingAngle?: number; scale?: number; linkedUnitId?: string;
  showCoverShadow?: boolean; showGkAngleArc?: boolean; squadPlayerId?: string;
}

export interface Equipment {
  id: string; type: EquipmentType; x: number; y: number;
  rotation?: number; colorHex?: string; scale?: number; attachedToPlayerId?: string;
}

export interface Line {
  id: string; style: LineStyle; startX: number; startY: number; endX: number; endY: number;
  controlX?: number; controlY?: number; hasArrow?: boolean; colorHex?: string; strokeWidth?: number; sequenceNumber?: number;
}

export interface Zone {
  id: string; shape?: ZoneShape; x: number; y: number; width: number; height: number;
  colorHex?: string; alpha?: number; isLocked?: boolean; zIndex?: number;
}

export interface Label { id: string; x: number; y: number; text: string; colorHex?: string; rotation?: number }

export interface Graphic {
  pitch: PitchPreset;
  isHorizontalPitch?: boolean;
  showVerticalChannels?: boolean; showFieldThirds?: boolean;
  unitsPerYard?: number; displayUnit?: MeasurementUnit;
  homeKit?: Kit; awayKit?: Kit; neutralKit?: Kit;
  players?: Player[]; equipment?: Equipment[]; lines?: Line[]; zones?: Zone[]; labels?: Label[];
}

export interface SquadPlayer { id: string; name: string; number?: string; position?: string; benchOrder?: number; subMinute?: number }

export interface Exercise {
  id: string; title?: string; durationMinutes?: number; sets?: number; repsOrInterval?: string; fieldDimensions?: string;
  intensityLoad?: IntensityLoad; setupNotes?: string; rulesAndScoring?: string; coachingPoints?: string[];
  triggers?: Trigger[]; tags?: string[]; parentExerciseId?: string;
  /** Sync (optional): last edit, ISO-8601 UTC. */
  updatedAt?: string;
  /** Sync (optional): team member ID of the author. */
  authorId?: string;
  graphic: Graphic;
}

export interface Session {
  id: string; title?: string; date?: string; ageGroup?: string; playerCount?: number; topicTags?: string[];
  targetDurationMinutes?: number; intensity?: number; debriefNotes?: string; isMatchdayLineup?: boolean;
  squadRoster?: SquadPlayer[];
  updatedAt?: string; authorId?: string;
  exercises: Exercise[];
}

export interface Pack { name: string; author?: string; license?: string; description?: string; exercises: Exercise[] }

export interface OpenPitchFile {
  app: 'OpenPitchAI'; schemaVersion: 1; kind: FileKind;
  session?: Session; exercise?: Exercise; pack?: Pack;
}

/** Fully defaulted graphic, as the editor works with it (Kotlin data-class defaults applied). */
export interface G {
  pitch: PitchPreset; isHorizontalPitch: boolean; showVerticalChannels: boolean; showFieldThirds: boolean;
  unitsPerYard: number; displayUnit: MeasurementUnit; homeKit?: Kit; awayKit?: Kit; neutralKit?: Kit;
  players: Player[]; equipment: Equipment[]; lines: Line[]; zones: Zone[]; labels: Label[];
}

export const displayTitle = (x: { title?: string } | undefined, fallback: string) => (x && x.title && x.title.trim() ? x.title : fallback);
export const exerciseTitle = (e?: Exercise) => displayTitle(e, 'Untitled exercise');
export const sessionTitle = (s?: Session) => displayTitle(s, 'Untitled session');
