// Format conformance: the web codec must read and write exactly what the Android Codec does (CodecTest.kt),
// and everything it writes must validate against schema/openpitchai.schema.json.
import { describe, expect, it } from 'vitest';
import { readdirSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { decode, encodeFile, normalized, fileOf, sanitizeExercise, validate, CodecError } from '../src/model/codec';
import { fileText } from '../src/io/files';
import type { Exercise, Session } from '../src/model/types';

const root = resolve(__dirname, '../..');
const examplesDir = join(root, 'schema/examples');
const fixturesDir = join(__dirname, 'fixtures');
const files = (d: string) => readdirSync(d).filter((f) => f.endsWith('.openpitchai')).sort().map((f) => join(d, f));
const schema = JSON.parse(readFileSync(join(root, 'schema/openpitchai.schema.json'), 'utf8'));
const ajv = new Ajv2020({ allErrors: true, strict: false });
addFormats(ajv);
const check = ajv.compile(schema);
const valid = (json: unknown) => { const ok = check(json); return ok ? '' : ajv.errorsText(check.errors); };

describe('schema examples and Android-style fixtures', () => {
  const all = [...files(examplesDir), ...files(fixturesDir)];
  it('has the shipped examples', () => expect(files(examplesDir).length).toBeGreaterThanOrEqual(2));
  for (const f of all) {
    const name = f.split(/[\\/]/).pop()!;
    it(`${name}: validates, decodes, re-encodes and decodes to the same model`, () => {
      const text = readFileSync(f, 'utf8');
      expect(valid(JSON.parse(text))).toBe('');
      const first = decode(text);
      // The TS model keeps what the file says; Kotlin fills defaults. Equal models = equal normalized encodings.
      const second = decode(encodeFile(first));
      expect(normalized(second)).toEqual(normalized(first));
      const third = decode(encodeFile(second, true));
      expect(normalized(third)).toEqual(normalized(first));
      expect(encodeFile(third)).toBe(encodeFile(second)); // encoding is a fixpoint
      expect(validate(first)).toEqual([]);
      expect(valid(JSON.parse(encodeFile(first)))).toBe('');
    });
  }
});

describe('example content is read faithfully (CodecTest.exampleContentIsReadFaithfully)', () => {
  it('ladder and session', () => {
    const ladder = decode(readFileSync(join(examplesDir, 'passing-ladder-10x30.openpitchai'), 'utf8')).exercise!;
    expect(ladder.graphic.pitch).toBe('BLANK_GRASS');
    expect(ladder.graphic.players!.length).toBe(6);
    expect(ladder.graphic.equipment!.length).toBe(10);
    expect(ladder.graphic.equipment!.find((e) => e.id === 'b1')!.attachedToPlayerId).toBe('p2');
    expect(ladder.intensityLoad).toBe('LOW_TECHNICAL');
    expect(ladder.graphic.lines!.filter((l) => l.sequenceNumber !== undefined).length).toBe(3);
    expect(ladder.graphic.zones!.every((z) => z.isLocked)).toBe(true);
    const session = decode(readFileSync(join(examplesDir, 'session-with-rondo-and-full-pitch.openpitchai'), 'utf8')).session!;
    const full = session.exercises[1].graphic;
    expect(full.unitsPerYard).toBeCloseTo(9.09, 4);
    expect(full.isHorizontalPitch).toBe(false);
    expect(full.players!.find((p) => p.id === 'gk')!.team).toBe('GOALKEEPER');
    expect(full.lines![0].controlX).toBeCloseTo(450, 4);
  });
});

describe('encoding rules', () => {
  it('always writes the header and required fields', () => {
    const json = encodeFile(fileOf.session({ id: 's', exercises: [] } as Session));
    expect(json).toContain('"app":"OpenPitchAI"');
    expect(json).toContain('"schemaVersion":1');
    expect(json).toContain('"kind":"session"');
    expect(json).toContain('"exercises":[]');
    const ex = encodeFile(fileOf.exercise({ id: 'e', graphic: { pitch: 'BLANK_GRASS' } } as Exercise));
    expect(ex).toContain('"pitch":"BLANK_GRASS"');
  });
  it('omits defaults and nulls', () => {
    const json = encodeFile(fileOf.exercise({ id: 'e1', graphic: { pitch: 'HALF_PITCH', isHorizontalPitch: true, players: [{ id: 'p1', x: 1, y: 2, team: 'HOME', label: '1' }] } } as Exercise));
    expect(json).not.toContain('facingAngle');
    expect(json).not.toContain('scale');
    expect(json).not.toContain('null');
    expect(json).not.toContain('unitsPerYard');
  });
  it('rejects unknown fields, like Android (ignoreUnknownKeys = false)', () => {
    expect(() => decode('{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a","graphic":{"pitch":"HALF_PITCH","players":[{"id":"p","x":1,"y":2,"team":"HOME","label":"1","nickname":"Zed"}]}}}')).toThrow(/nickname/);
    expect(() => decode('{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","extra":1,"exercise":{"id":"a","graphic":{"pitch":"BLANK_GRASS"}}}')).toThrow(CodecError);
  });
  it('rejects a wrong header or a missing payload', () => {
    for (const t of [
      '{"app":"SomethingElse","schemaVersion":1,"kind":"pack","pack":{"name":"x","exercises":[]}}',
      '{"app":"OpenPitchAI","schemaVersion":2,"kind":"pack","pack":{"name":"x","exercises":[]}}',
      '{"app":"OpenPitchAI","schemaVersion":1,"kind":"session"}',
      '{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a"}}',
      '{"app":"OpenPitchAI","schemaVersion":1,"kind":"exercise","exercise":{"id":"a","graphic":{"pitch":"NOT_A_PITCH"}}}',
      'not json at all',
    ]) expect(() => decode(t), t).toThrow(CodecError);
  });
  it('sanitize clamps coordinates and ranges (CodecTest.sanitizeClampsCoordinatesAndRanges)', () => {
    const e = sanitizeExercise({
      id: 'e', durationMinutes: 9999, sets: 0,
      graphic: {
        pitch: 'BLANK_GRASS', unitsPerYard: 500,
        players: [{ id: 'p', x: -50, y: 1500, team: 'HOME', label: '1', facingAngle: 720, scale: 9 }],
        equipment: [{ id: 'c', type: 'CONE', x: 1000.5, y: NaN, rotation: -999, scale: 0 }],
        lines: [{ id: 'l', style: 'SOLID_PASS', startX: -1, startY: 2000, endX: 3, endY: 4, controlX: 5000, controlY: -5, strokeWidth: 99, sequenceNumber: 500 }],
        zones: [{ id: 'z', x: -3, y: 1200, width: 0, height: 5000, alpha: 7 }],
        labels: [{ id: 't', x: 2000, y: -1, text: 'hi', rotation: 1000 }],
      },
    } as unknown as Exercise);
    const g = e.graphic;
    const p = g.players![0];
    expect([p.x, p.y, p.facingAngle, p.scale]).toEqual([0, 1000, 360, 3]);
    const c = g.equipment![0];
    expect([c.x, c.y, c.rotation, c.scale]).toEqual([1000, 500, -360, 0.3]);
    const l = g.lines![0];
    expect([l.startX, l.startY, l.controlX, l.controlY, l.strokeWidth, l.sequenceNumber]).toEqual([0, 1000, 1000, 0, 20, 99]);
    const z = g.zones![0];
    expect([z.x, z.y, z.width, z.height, z.alpha]).toEqual([0, 1000, 1, 1000, 1]);
    const t = g.labels![0];
    expect([t.x, t.y, t.rotation]).toEqual([1000, 0, 360]);
    expect(g.unitsPerYard).toBe(100);
    expect(e.durationMinutes).toBe(300);
    expect(e.sets).toBe(1);
  });
  it('reads the optional sync fields and strips them on export, so older Android builds still open the file', () => {
    const f = decode(readFileSync(join(fixturesDir, 'android-exercise-synced.openpitchai'), 'utf8'));
    expect(f.exercise!.updatedAt).toBe('2026-12-14T18:03:11.402Z');
    expect(f.exercise!.authorId).toBe('m_Q2xvdWRDb2FjaDAx');
    const out = fileText('exercise', f.exercise!);
    expect(out).not.toContain('updatedAt');
    expect(out).not.toContain('authorId');
    expect(valid(JSON.parse(out))).toBe('');
  });
});
