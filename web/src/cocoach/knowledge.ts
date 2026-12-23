// The coaching answers of TacticalKnowledgeBase.kt: a small dictionary the offline engine answers questions from.
interface Entry { keywords: string[]; text: string }

export const DICTIONARY: Entry[] = [
  { keywords: ['salida', 'lavolpiana', 'la volpe', 'dm drops', 'back three build', 'drop between'],
    text: 'Salida Lavolpiana: the defensive midfielder drops between the two centre-backs to make a back three in the first phase of build-up. ' +
      'The centre-backs split wide to the edges of the box, the full-backs push high and wide. Use it when the opponent presses with two forwards: ' +
      '3v2 in the first line. Vertical half pitch: CBs at about (300, 800) and (700, 800), DM at (500, 850), full-backs high at y 600.' },
  { keywords: ['third man', 'third-man', '3rd man', 'blind side', 'lay off', 'layoff'],
    text: 'Third-man run: A passes to B, who draws pressure and plays first time to C, who ran blind-side while the ball travelled. ' +
      'Draw it as sequence 1 SOLID_PASS A->B, 2 DASHED_RUN of C, 3 SOLID_PASS B->C. It breaks pressure because the defender watches B.' },
  { keywords: ['press', 'pressing', 'trap', 'cover shadow', 'pressing trigger', 'counter-press', 'gegenpress'],
    text: 'Pressing traps: let the ball go wide, then press with the touchline as an extra defender. The presser bends the run (curved DASHED_RUN) ' +
      'to keep the central player in his cover shadow (showCoverShadow = true, facing the ball carrier). Triggers: a back pass, a poor touch, ' +
      'a pass to a full-back facing his own goal. Counter-press for five seconds after losing the ball.' },
  { keywords: ['offside line', 'defensive line', 'defending line', 'back line', 'high line', 'plain line', 'straight line', 'boundary line', 'draw a line', 'add a line'],
    text: 'Offside, defensive and boundary lines: draw them with the Line tool (tray option Line or Dashed, no arrowhead). Write each as one Line with ' +
      'hasArrow false, style DASHED_RUN for an offside or defensive line (dashed) or SOLID_PASS for a boundary or gate, colorHex #22D3EE, strokeWidth 4. ' +
      'An offside line runs across the pitch at the depth of the last defender; a defensive line at the average depth of the back line; a gate is a short ' +
      'line between two cones. Keep the line level or upright (it snaps within 4 degrees) and leave a gap behind it for the players to move into.' },
  { keywords: ['rondo', 'rondos', 'keep away', 'piggy', '4v1', '4v2', '5v2', '3v1', '6v3', 'split pass'],
    text: 'Rondos: attackers on the outside of a box, defenders inside. 3v1 in 8-10 yd, 4v2 in 10-12 yd, 5v2 in 12-15 yd, 6v3 in 15-18 yd. ' +
      'Two-touch, the defender who wins it swaps out. A pass between the two defenders (split pass) scores. Focus: body shape open to two options, ' +
      'passing to the far foot, defenders pressing as a pair (one presses, one cuts the split).' },
  { keywords: ['positional', 'juego de posicion', 'possession game', '4v4+3', 'overload', 'half-space', 'half space'],
    text: 'Positional play: create numerical, positional and qualitative superiority. In a 4v4+3 the three neutrals sit on the ends and the middle so ' +
      'the team on the ball plays 7v4. Occupy the five vertical channels (wide, half-spaces, centre) and the three thirds.' },
  { keywords: ['build', 'build-up', 'build out', 'playing out', 'from the back', 'goal kick'],
    text: 'Building out: keeper plus centre-backs split wide, a midfielder shows between the lines, full-backs offer width. Against a high press, ' +
      'use the keeper as the spare man and find the third man. Score by playing through mini-goals or gates on the halfway line.' },
  { keywords: ['transition', 'counter', 'counter-attack', 'counterattack', 'win the ball'],
    text: 'Transition: when the ball is won, look forward first (pass or run into the space behind) within five seconds; when it is lost, the nearest ' +
      'player presses and the rest close the centre. Use TRANSITION_COUNTER lines for the first forward action.' },
  { keywords: ['finish', 'finishing', 'shoot', 'shooting', 'striker', 'goal'],
    text: 'Finishing: lots of repetitions, game-like angles, a keeper. Shape the body before the ball arrives, shoot low across the keeper to the far post, ' +
      'follow in for rebounds. Draw the shot with the SHOT line style.' },
  { keywords: ['density', 'how big', 'size', 'space per player', 'area', 'dimensions', 'how much space'],
    text: 'Space per outfield player: about 50-80 sq yd for tight possession and rondos, 80-120 for small-sided games, 120-150 for game-realistic ' +
      'transition work; a full 11v11 pitch gives about 330. Smaller areas mean more pressure and touches; bigger areas mean more running and longer passes.' },
];

export const PITCH_SIZES = `- U5-U6: 3v3, no keepers, about 20 x 15 to 25 x 20. Lots of touches, 1v1.
- U7-U8: 4v4, about 25 x 35. 1v1, 2v1, ball mastery.
- U9-U10: 7v7, about 40 x 60 (35-45 x 55-65). Playing out from the back, 3v2.
- U11-U12: 9v9, about 50 x 75 (45-55 x 70-80). Positional rotation, 4v4+3.
- U13-U19: 11v11, full pitch about 70 x 110. Unit and team tactics.
- Adults and veterans (O30, O35, O40+): full pitch, or 9v9 / 7v7 on reduced pitches for recreational and walking football; shorter work bouts, longer rests.`;

/** The dictionary is written for agents (enum names, "->"); this reads it to a coach. */
const COACH_WORDS: Record<string, string> = {
  SOLID_PASS: 'pass', DASHED_RUN: 'run', SNAKED_DRIBBLE: 'dribble', TRANSITION_COUNTER: 'counter-attack line', SHOT: 'shot',
  HOME: 'your team', AWAY: 'opponents', NEUTRAL: 'neutrals', GOALKEEPER: 'keeper',
};
const forCoaches = (text: string) => text
  .replace(/\b(SOLID_PASS|DASHED_RUN|SNAKED_DRIBBLE|TRANSITION_COUNTER|SHOT|HOME|AWAY|NEUTRAL|GOALKEEPER)\b/g, (w) => COACH_WORDS[w])
  .replaceAll('->', '→').replace(/\bDraw it as\b/g, 'On the board:');

/** An offline answer to a coaching question: age-group pitch sizes, or the best dictionary entry; null if nothing fits. */
export function answer(query: string): string | null {
  const q = query.toLowerCase();
  if (/\b(u\s?\d{1,2}|under[- ]\d{1,2}|o\s?\d{2}|veterans?|age)\b/.test(q) && /\b(pitch|size|field|how big)\b/.test(q)) return PITCH_SIZES;
  let best: Entry | null = null, hits = 0;
  for (const e of DICTIONARY) {
    const n = e.keywords.filter((k) => q.includes(k)).length;
    if (n > hits) { best = e; hits = n; }
  }
  return best && forCoaches(best.text);
}
