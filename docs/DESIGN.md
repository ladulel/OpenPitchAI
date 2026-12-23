# OpenPitchAI drawing guide for the web port

The PC web app must look like the Android app: same layout, colours, pitch drawing and tool order. Every number
below comes from `docs/design-tokens.json`. That file mirrors the Kotlin sources (`DesignTokens.kt`, `Palette` in
`GraphicOps.kt`, `Turf`, `ui/theme/Color.kt`, `ui/theme/Type.kt`), and `DesignTokensTest` fails if they drift.
Change a value in Kotlin, then in the JSON, then run the unit tests.

## Units and camera

- **World:** board coordinates run 0..1000 on both axes, with the pitch centred at (500, 500). Saved files use world units.
- **Real size:** `PitchSpec` (in `PitchGeometry.kt`) gives the yards for each preset. `upy` is world units per yard.
- **dp:** one dp is one CSS px at zoom 1. Item art is measured in dp, not world units, so a player stays the same size on any pitch.
- **Fit:** at zoom 1, `k = min(availW / (pitchW + 2*marginWorld), availH / (pitchH + 2*marginWorld))`.
  - `avail` is the view minus the strips covered by chrome (`FitInsets`).
  - The pitch is centred on the whole view, then nudged only as far as needed to clear those strips.
  - The strips include the space that option pills open into (`chrome.dock.overlayRule`): 76dp above the dock in
    portrait, and an 84dp side lane (`chrome.sideLane`) beside the drawing rail in landscape. An open tray therefore
    never covers the pitch.
- **Default orientation:** a new, empty exercise takes whichever orientation gives the larger on-screen pitch.
  - Compare `k` for horizontal and vertical. Keep the current orientation unless the other is more than 2% larger.
  - Re-check when the view size or the chrome changes (rotation, floating mode, preset change), but only while the
    exercise is still empty and the coach has not chosen.
  - Once the coach picks Horizontal or Vertical, that choice always wins and is saved with the exercise
    (`isHorizontalPitch` is always written). The first item placed also locks the orientation.
  - An automatic flip is not an edit: it must not save an untouched exercise to the library.
  - Zoom runs from 1 to 4, and pan is clamped to the pitch plus margin.
- **Item growth:** item art scales with `zoom^0.75` (`items.iconZoomExp`). It grows when you zoom in, but more slowly than the grass does.

## Turf and markings

1. Fill the view with `pitch.surround` (Daylight or Night).
2. Fill the pitch rectangle with `pitch.turf`.
3. Draw mowing bands in `pitch.mowBand`: alternate stripes across the length of the pitch.
   - When 5 channels or thirds are on, calm the bands: mix the band colour toward the turf by
     `pitch.overlays.bandCalm` (0.35 of the original contrast stays), so the bands don't compete with the overlay lines.
4. Draw the markings in `pitch.marking` (white) at their real proportions: centre circle, boxes, spots, arcs and goals.
   - Channel and thirds overlays are secondary: white at alpha `pitch.overlays.alpha` (82/255), dash 4/6dp,
     width `max(minWidth, touchline width x widthFactor)` (0.55 of the touchline). They are drawn with the markings,
     under every item, so they never run across a player.
5. Draw the scale bar chip in a corner of the fitted area (the view minus the strips above), so no tray covers it.
   - It sits 12dp in from the edges of that area.
   - Try bottom-left, top-left, bottom-right, then top-right. Take the first corner where the chip does not touch
     the pitch rectangle. If every corner touches it, take the one with the least overlap.
   - It is a dark pill containing a bar of 1, 2, 5, 10, 20 or 50 units (the largest that fits in 64dp) and a label such as "10 yd".

## Items

Every item gets the same contrast treatment: a soft dark drop (`items.outline.shadow`, offset 1.2dp down) under a
crisp white rim. Sizes are radii in dp at zoom 1 (the **Medium** item size), multiplied by:

- `zoom^0.75`;
- the **fit shrink**: (dp per yard as fitted now / dp per yard on the 360x400dp reference view), clamped to
  `items.fitShrinkMin`..1. A pitch drawn smaller than on a phone in portrait (landscape with a tall pitch,
  thumbnails) gets proportionally smaller art instead of a pile-up. Tablets never grow art;
- the **pitch shrink**: `sqrt(refPpy / items.pitchRefPpy)` clamped to `items.pitchShrinkMin`..1, where refPpy is the
  preset's dp per yard on the reference view. Half pitch, 7v7, boxes and grids stay at 1; 9v9 is about 0.9 and
  11v11 about 0.8, so 22 players don't swamp a full pitch;
- the app's **Item size** setting (`items.itemSize`: Small 0.85, Medium 1, Large 1.25; Large is the pre-v1 size).
  It is a display preference in WorkspacePrefs (Pitch sheet), never written into exercises; items keep their own
  `scale` field for per-item size;
- the item's own `scale`.

**Touch targets never shrink.** Every item's hit radius is at least `items.minTouch` (24dp, a 48dp target),
whatever the art size.

| Item | Size | How to draw |
|---|---|---|
| Player (pawn) | `playerR` 12 (x1.05 for pawns) | Slim shoulders: an oval `pawn.shoulderW` x `pawn.shoulderH` of r (1.18 x 0.5) in a deeper shade of the kit, under a head disc of `pawn.head` x r (0.8) ringed in the kit's secondary colour. Shadow +2.2dp, white rim +1.5dp around both. The facing nose is a small wedge 4.2dp (scaled with r) beyond the head. The number is bold white or ink, 1.08 x head radius (0.82 for 3+ characters), shrunk to fit 1.62 x head radius, so 1- and 2-digit numbers always sit inside the head. |
| Player (badge) | `playerR` | A disc in the kit colour with a white rim and the shirt number. |
| Ball | `ballR` 6.5 | Shadow r+2.6, white halo r+2.1, ink ring r+1.1, then a white ball with ink panels. The halo keeps the ball readable on dark turf. |
| Cone | `coneHalf` 9 | A side-view triangle in the cone colour with a white rim and a darker base band. It is always drawn upright. |
| Disc marker | `discR` 5.5 | A flat ellipse in the marker colour with a white rim. |
| Goal (full / mini) | 8yd / 3yd real width, at least 35 / 21dp | A translucent white net (#FFFFFF2E) with a grid of #FFFFFF73 lines. The frame is a dark under-stroke of 4.2dp, then the colour at 2dp. The crossbar is a 6dp dark stroke under a 3.6dp colour stroke, with round post caps. In tool icons on light chrome, the frame is drawn in the ink colour. |
| Hurdle, ladder, rebounder | real size in yards, with a minimum in dp (see `items.realSize`) | Flat top-down art. These items rotate with the pitch. |
| Mannequin, coach, pole | `smallR` 9.5, `poleR` 5.5 | Side-view art, always drawn upright. |
| Text label | `labelText` 12 | Bold text on a rounded plate, dark or light depending on the text colour. |

`items.uprightTypes` lists the side-view items. They never rotate, even when the pitch turns 90°.

### Render-time placement (de-clutter)

These offsets are computed every frame and never change stored coordinates.

- **Ball at the feet.** A ball attached to a player (within its radius) is drawn at `r + ballR x 0.8` from the
  player's centre, in the stored direction (default down-right), turning in steps until it clears other players.
  It never covers the number. Hit-testing uses the drawn spot.
- **Sequence badges** (1-2-3) sit beside their line, never on a player. Candidates along the line at
  t = 0.5, 0.42, 0.58, 0.34, 0.66, 0.26, 0.74, on both sides, offset `badgeR + lineWidth/2 + 2.5dp`; take the first
  with 3dp clearance from players, balls, labels, other badges and other lines. Badge radius
  `lines.sequenceBadge.radius` (8.5dp) follows the item art scale clamped to 0.75..1.3; two digits always fit.
- **Labels** nudge up, down or sideways until they clear players and balls. A selected or rotated label stays put.

### Density rules (generated drills)

The offline parser, agent replies, the headcount re-balancer and Tidy all apply the same rules (`Spacing`):

- Minimum player gap = a pawn's drawn width (after the pitch shrink, plus rim) x 1.05 at the reference fit, clamped
  to `density.minGapYd`..`density.maxGapYd` (3..10 yd): about 4 yd on blank grass, 6.4-7 yd on a half pitch,
  8.5-9 yd on 11v11. Cones get a smaller gap from players.
- A de-overlap pass pushes apart only the players a proposal added or moved, keeps them inside the area they describe
  (the biggest zone, else the box of the cones), and bends arrows that would cross a player.
- When the area can't hold the headcount at that gap, the Ghost Diff says so ("Tight for space: ...") instead of
  cramming.

## Lines

The screen width of a line is `max(2dp, strokeWidth * 0.62 * (0.7 + 0.3 * zoom^0.75))`. `strokeWidth` is saved in
the file, and each style's default is in `lines.styles.*.strokeWidth`.

Draw every line in the same order:

1. The selection or eraser halo, if any: the path stroked at width + 12dp.
2. A dark under-stroke (#00000073) at width + 2.4dp.
3. The coloured stroke.
4. The arrowhead.
5. The sequence badge.

The stroke stops `0.7 × arrowLength` short of the tip so it never pokes through the head. Lines that start or end on
a player are trimmed to the player's rim. Curved lines are quadratic Béziers through `controlX` and `controlY`.

| Style | Look |
|---|---|
| `SOLID_PASS` Pass | A solid stroke with a round cap. White by default. |
| `DASHED_RUN` Run | A dashed stroke (9 on, 6 off, in dp) with a butt cap. Yellow by default. |
| `SNAKED_DRIBBLE` Dribble | A sine wave laid along the path: wavelength 13dp, amplitude 4dp, sampled every 2.5dp. The amplitude eases in and out over 0.6 of a wavelength at each end. White by default. |
| `TRANSITION_COUNTER` Counter | A dash-dot stroke (16, 5, 4, 5) with a butt cap. Orange by default, stroke width 6. |
| `SHOT` Shot | A double rail, drawn as described below. Coral #FF5A5F by default, stroke width 12. |

**How to draw the Shot double rail.** Draw it in an offscreen layer:

1. Dark under-stroke at width + 2.4dp.
2. The colour at full width.
3. A darker inner edge (#000000B3) at gap + 1.44dp.
4. Cut the centre out with destination-out at `gap = width × 0.34`, so the turf shows between the rails.

In canvas, step 4 is `globalCompositeOperation = 'destination-out'`; in SVG, use a mask. The Shot's arrowhead is
larger than the others: `max(16dp × zoom^0.75, width × 3.0)`, capped at half the chord. The double rail, not the
hue, is what tells a shot apart, so it still reads in greyscale print and for colour-blind coaches.

**Arrowhead.** A solid notched triangle with length `max(10dp, width × 3.6)`, capped at 45% of the chord.
- Its half-width is 0.52 × the length.
- The back notch sits at 0.78 × the length.
- It is filled with the line colour, and has a 2.4dp #00000073 outline.

**Sequence badge.** An ink disc of radius 9.5dp with a ring in the line colour and a white number.
- It sits `min(18dp, 30% of chord)` from the start of the line, along the curve.
- It is drawn for every style, including Shot.

**Two-finger gestures.**
- Pinch zooms the view (1 to 4). Two fingers moving together pan when zoomed in.
- Twist rotates the selected items, but only once the fingers have turned more than 12° (dead zone) while the
  pinch has changed scale by less than 20%. Until then it is a view gesture.
- Past the dead zone, the items follow the fingers exactly: the angle is the full finger angle since the gesture
  began, not the angle minus 12°. It settles on a multiple of 45° only when within 2° of one.
- The whole twist is one undo step. With nothing selected, a twist only moves the view.

**Plain Line tool (no arrowhead).** A straight line for boundaries, offside and defensive lines, gates and channels.
Tokens are in `lines.plain`.
- **No schema change.** It is saved as an ordinary line with `hasArrow: false`: style `SOLID_PASS` for solid,
  `DASHED_RUN` for dashed. A line is "plain" exactly when `hasArrow` is false and its style is `SOLID_PASS` or
  `DASHED_RUN` (a dribble, shot or counter without an arrowhead stays that style). The selection pill's Arrow switch
  still adds or removes the arrowhead on any line, so a plain line can become a pass-style arrow and back.
- **Look.** Default colour cyan `#22D3EE`, clearly apart from the white pitch markings and from white passes, yellow
  runs, coral shots and orange counters. It is sticky like the other line colours, but one colour shared by solid and
  dashed plain lines and kept apart from the pass colour. Stroke width 4 (the same as a pass); dash, cap and the
  dark under-stroke follow the style. It is drawn in the normal line order, so it sits under equipment and players.
- **No stroke trimming.** A plain line is a marking, so it never stops short of a player it crosses, and Tidy never
  reattaches its ends to a player (it may still square a nearly level or upright line).
- **No badge** unless the 1-2-3 switch is on; then it is numbered like any other line.
- **Dock.** The Pass cell holds Pass, Counter, Line and Dashed line (it remembers the last one; a dashed line is still
  labelled "Line"). That keeps seven cells per row at 360dp with a 1.3x font. In the tray, the first two choices are
  **Line** and **Dashed**, each with real line art (the board's own line, no arrowhead, in the plain colour), then Pass,
  Run, Dribble, Shot, Counter (`tools.lineTray`; Counter, a variant of the Pass cell, is last so it is the one that
  scrolls away on a narrow phone). The plain lines are tool options, not extra dock cells: they appear
  in the portrait tray, in the landscape side lane, and in the floating dock's tray. All labels share the dock's one
  size. The seven choices scroll when they cannot fit; "1-2-3" stays pinned at the end. Each choice is at least 42dp
  wide with 2dp side padding. On a 360dp phone with a 1.3x font everything but Counter is in view (Counter peeks out
  at the edge as a scroll cue); at 411dp all seven fit. In the landscape lane the choices scroll vertically with
  1-2-3 pinned at the foot.
- **Drawing.** Drag from start to end; straight by default. The middle dot still bends it after drawing.

**Angle snapping (every line tool).** While drawing, if the end is within 4 degrees of a multiple of 45 degrees,
the end swings about the start to that exact angle and keeps the dragged length. The pitch axes are the world axes,
so this means level along the pitch, upright across it, or exactly diagonal (`lines.snap`).
- Outside the window nothing moves, so a diagonal at 30 or 60 degrees is never pulled.
- It is off whenever either end is within (player radius + 8dp) of a player or any equipment, so a pass still lands
  on its team-mate and a gate line on its cones.
- Feedback: a light tick when it engages, and a faint dashed guide (white 60%, 1.4dp, dash 4 on 5 off) along the snapped
  axis, running 48dp past both ends, only while snapped. Dragging an end handle of an existing line is free.

**Double-tap cycle.** Double-tapping a line cycles through `lines.doubleTapCycle` (Pass → Run → Dribble → Counter → Shot → Pass).

**Sticky colours.** Line and cone colours are sticky per style: the next line or cone uses the last colour picked for that style. The plain Line has its own sticky colour (see above).

## Turn to fit and preset switches

**Turn to fit.** A drawn drill keeps the orientation the coach gave it (only an empty pitch turns by itself). When
the other orientation would show the pitch at least `gestures.turnToFit.minAreaGain` (1.25) times larger in on-screen
area in the current view (fitted area minus bars and pills), show a small chip at the top-right of the fitted area:
"Turn to fit" plus a close (x) button, surface at 94%, 20dp radius, 4dp elevation, 40dp tall.
- Area gain = (k_other / k_now)^2, where k is the zoom-1 fit scale for each orientation in the current view.
- Tap: the same as picking the other orientation in the Pitch sheet (pitch and contents turn together, one undo step,
  saved as the coach's explicit choice).
- The chip hides when the gain drops under the threshold, while a Co-Coach suggestion is previewed, while the keyboard
  is open and on empty pitches. Once the coach taps x it stays hidden for that exercise (app-level, not in the file).

**Switching presets keeps real size.** Choosing another preset rescales every world coordinate by
newUnitsPerYard / oldUnitsPerYard about the pitch centre (500, 500), so a 15 x 15 yd square stays 15 x 15 yd.
- Covered: player, gear and label positions; line start, end and bend (control) points; zone corners and sizes.
  Item art is not scaled (it follows the Item size rules), and real-size gear already follows units per yard.
- One undo step. If anything ends up more than 0.5 yd off the new pitch, show a snackbar
  "N items are off the pitch" with **Undo** and **Fit them**. Fit scales the whole drill about the pitch centre,
  keeping proportions, until every anchor is at least 1 yd inside the pitch (a second undo step).
- An AI patch that changes the preset uses the same rescale; since it is previewed in the Ghost Diff, it is fitted
  automatically when something would fall off.

## Co-Coach (AI)

- **Co-Coach bar.** Docked: a 56dp bar (`coCoach.barHeight`) under the pitch with a 22dp-radius prompt field, with a sparkle button (chat) and a chat-history
  icon. On-demand: no bar; the sparkle sits in the top bar. Floating mode: a pill above the dock. The choice is
  `WorkspacePrefs.isDockedAiBar` (overflow menu "Co-Coach bar").
- **Ghost Diff.** A proposal is drawn over the pitch, read-only, before it touches the drill:
  added items get a green halo (`ghostDiff.added`, 3dp ring over a soft disc), moved items an amber halo plus a
  dashed 6/5dp trail from the old spot (drawn there at 30%) (`ghostDiff.moved`), removed items a red dashed ring over
  the item faded to 35% (`ghostDiff.removed`). A legend line shows the counts and the
  source ("Offline engine" or the provider). The bar offers Reject, Save as progression and Accept (one undo step).
  On narrow or large-font screens (< 340dp or font scale > 1.15) the bar goes two rows: Reject + Save as progression,
  then a full-width Accept. While a diff is shown the option-tray reserve is dropped so the pitch fills the space.
- **On the web.** The same bar and Ghost Diff with the same offline engine (`web/src/cocoach/`, held to Android's answers by
  `web/test/cocoach.test.ts`; `CoCoachVectorsTest.kt` writes the fixture). Docked under the pitch, or a pill in the
  floating layouts; ideas show when the empty field has the focus; `/` focuses it and Esc rejects a suggestion. No chat
  sheet. While a suggestion is shown the tools are inert.
  **Connect your AI** (three-dot menu, or the sparkle in the bar, which gets a green dot when connected) offers OpenRouter,
  Gemini, Claude and OpenAI; no Ollama or Nano. The key stays in the tab unless the coach ticks Remember; it is never in
  prefs, exports or sync, and requests go straight to the provider. While the AI works the bar shows a thin progress line and
  Send becomes Stop. Whole sessions are not drawn on the web: the AI draws the first drill and outlines the rest.
- **Chat sheet.** History per exercise; every reply shows what it did (chat only, new exercise, patch, session).
- **Connect agent sheet.** Provider chips (OpenRouter, Gemini, Claude, OpenAI, Ollama; Gemini Nano only on supported
  devices), key field with "Get a key" link, Test, model picker and effort chips. Keys are stored with the Android
  Keystore and never shown again.
- **Session "+ slot".** "Generate with AI" opens a prompt; the result is previewed like a Ghost Diff, then added.

## Chrome

**Palettes and type.**
- `chrome.daylight` and `chrome.night` hold the full palettes.
- Material roles: primary = accent, surface = cards, background = screen.
- Typography follows `typography.scale`. Use system-ui or Inter on the web.

**Tool dock (portrait, docked).** Two rows of seven equal cells, listed in `tools.dockedPortrait.rows`.
- Each cell shows the tool's real item art (28dp) over a label.
- Every label is the same size: the largest size, at most 11sp, at which the longest label fits its cell.
- The selected cell has a primaryContainer fill and a 1.5dp accent rim.
- Pressing a cell scales it to 0.92.
- Cells are at least 48dp wide on a 360dp phone.

**Shared cells.**
- **Gear** remembers the last gear item and is always labelled "Gear".
- **Pass** switches between Pass, Counter, Line and Dashed line (the plain lines, see Lines).
- **Zone** holds Box, Ellipse and Text, and is labelled "Zone" or "Text".
- Shared cells show a small ^ badge, and their options open in a pill tray above the dock (portrait) or in the
  side lane (landscape).
- Tray labels use the dock rule (fit the longest label in a 48dp cell, at most 11sp), so a large font on a 360dp
  phone never pushes the last choice off the pill. In a side lane, cells are 46dp tall.
- An off toggle in a tray (1-2-3, Select several) has a 1dp outline, so it reads as a button on the night pill.

**Floating mode.**
- The grass runs edge to edge.
- The top bar, the context bar and the dock become translucent pills: surface colour at 92% alpha, 16dp radius, 6dp elevation and a hairline border.
- The pills keep 6dp from the screen edges and respect the safe areas.
- The pitch is fitted into the space between the pills.

**Landscape.** The tools split into two 2-column rails (`tools.landscapeRails`).
- Placement tools go under one thumb and drawing tools, plus Tidy and Trash, under the other.
- Left-handed mode swaps the two rails, and the side lane follows the drawing rail.
- Option pills (trays and the selection bar) open as a vertical lane next to the drawing rail, centred
  vertically. The selection bar keeps Delete at its foot.
- In floating mode, the rails float as pills at the left and right edges.

**Option pills** (trays and the selection bar) use a white pill (night: surfaceHigh) with a 26dp radius and 6dp elevation.
- The Move and Eraser hints appear for 3.5s: once per run, and again after a tap on empty grass.
- They are never parked over the grass.

## Teams and devices (sync screens)

Both apps use the same patterns; Android's are in `sync/TeamUi.kt`.
- **Status.** A dot on the Teams button and a pill in the team header with a dot (green live, amber connecting,
  outline grey offline): "Live", "Connecting…", "Offline · 2 waiting". Nothing blocks work while offline.
- **Author badge.** A round initials chip (the accent colour for you, a quiet container colour for others) and the
  coach's name. Shown on every team item and in the Coaches list.
- **Read-only first.** Another coach's item opens read-only, with one clear action, "Copy to my work". Menus show only
  what the coach may do: Copy for everyone, Stop sharing for the author, Remove from team for the admin.
- **Safety code.** While someone joins by PIN or a device is linked, both screens show the same 4 digits in large
  monospace type, with a line telling the coach to compare them (and, on the inviter's side, to remove the coach if
  they differ).
- **Approve before joining by PIN.** The joiner sees "Waiting for approval" with the safety code and a countdown to
  the 5-minute deadline, plus Cancel. If it ends badly the card says why ("Request declined", "Request timed out",
  "PIN cancelled") and offers "Try another PIN". The inviter sees a tinted card "<name> wants to join" (pair:
  "<name>'s <device> wants to link"), the safety code, **Approve** (filled) above **Deny** (outlined, danger colour),
  stacked so both stay on one line at 360dp with a large font, and a "m:ss to decide" countdown. Approve is disabled
  until the joiner's name has decrypted. A request waiting on the Invite tab is shown above the QR code. Elsewhere in
  the app a quiet dark pill at the bottom says "<name> wants to join <team>" with **Review**; in the editor it is a
  snackbar with Review instead, so drawing is never covered.
- **Hand over.** Admin only: each other coach's row has a menu with **Make admin** (confirm, primary-coloured button)
  and Remove from team. An admin's "Leave the team" opens "Hand over before you leave": pick the next admin
  (radio rows, 48dp), Continue, then "Make <name> admin and leave?"; or "Or delete the team for everyone". A lone
  admin sees "You are the only coach" with Delete team.
- **Destructive steps** confirm in a dialog whose button names the action in the danger colour (Remove, Delete,
  Leave, Unlink, Reset), never a generic "Confirm".
- **Camera.** Ask only when the Scan tab opens, explain why first, and always offer the PIN and link tabs.


## Help (How to use, welcome cards, sample drills)

**Where the copy lives.** `docs/help-content.json` is the single source of the guide text: a `version`, three `welcome`
cards and ten `topics`. The web app can read the same file. Android never edits it by hand: the Gradle task
`copyHelpContent` (`app/build.gradle.kts`, run before `preBuild`) copies it to `build/generated/help/help-content.json`,
which is added as an assets folder, and `Help.load(context)` reads it from there. All other strings (buttons, labels,
content descriptions) are in `res/values/strings.xml` (`help_*`, `welcome_*`, `sandbox_*`, `editor_menu_help`).

**Topics, in order** (id, title, illustration, Try it sample):

| id | Title | Illustration | Sample |
|---|---|---|---|
| getting-started | Getting started | start | none |
| drawing | Drawing | drawing | Rondo (`drawing-rondo`) |
| editing | Editing | editing | 5v5 game (`editing-possession`) |
| pitch | The pitch | pitch | none |
| tidy | Keeping it tidy | tidy | Messy layout (`tidy-messy`) |
| sessions | Sessions | session | none |
| teams | Teams | teams | Build-out (`teams-buildout`) |
| cocoach | Co-Coach | cocoach | none |
| export | Export, print, share and backups | share | none |
| look | Daylight, Night and the real app | night | none |

Each topic has a one-line summary, search keywords and 2 to 4 items. Every item is a heading plus 2 to 4 plain
sentences (a unit test enforces the sentence count). The words match what is on screen (Home, Away, Neutral, GK, Cone,
Ball, Gear, Pass, Run, Dribble, Shot, Counter, Line, Dashed line, Tidy layout, Turn to fit, Make admin, Approve, Deny,
Reset invite code, Co-Coach, Night Studio). When a button is renamed, change the JSON in the same commit.

**Opening it.** The start screen has a **?** icon button ("How to use") placed before the About (i) button. The editor
overflow menu has "How to use" at the bottom, below a divider, and it opens the Drawing topic. Back from a topic opened
from the editor returns to the editor; Back from a topic reached through the list returns to the list, then to the
start screen. The guide never replaces the editor state: the exercise is flushed to disk first.

**Guide screen.** A search field (56dp, 16dp radius, clear button) over a list of topic cards: an 84 x 60dp illustration, the title
(titleMedium, bold), the summary (bodyMedium, muted). Search matches all words, in the title, summary, keywords and
item text, and ranks title matches first. With no match it says "Nothing matches ... Try a shorter word." The last row
is the text button "Show welcome again". A topic page has the illustration (180dp high, 10dp radius), the summary, the **Try it**
button (filled, with a play icon) with the note "Opens a sample drill. Nothing you change in it is saved.", then the
items as a bold heading over body text. Every card has one merged TalkBack description (title and summary); the
illustrations are decorative.

**Illustrations.** They are drawn live by `PitchRenderer` from small generated drills (the offline engine's own output
for a fixed prompt), so they always match the real tools; they are not screenshots. The renderer scale is `width / 440`
so item art stays small, the camera zooms to the drill (padding factor 1.6, zoom 1 to 3), and the turf uses the
Daylight (`0xFF27794C`) or Night (`0xFF14442A`) colours of the app. The Drawing illustration adds a plain cyan Line
under the drill.

**Welcome cards.** Three pages in a pager: "Draw a drill", "Plan a session", "Share with your team", each with a live
illustration (240dp high), a title and 2 sentences, centred. The bottom row has Skip, three dots ("Page 2 of 3" for TalkBack) and
Next (Done on the last page). Back skips. Both Skip and Done store `welcomeSeen`. The rule is `WelcomeGate.decide(seen,
libraryItems)`: it shows the cards only when the flag is not set and the library has no items at all (a fresh install);
if the flag is not set but there are items (an existing install updating), it sets the flag silently and shows
nothing. Opening the app from a shared file or a team link never shows the cards. "Show welcome again" in the guide
reopens them and returns to the guide.

**Sample drills (Try it).** Four drills, built in `HelpSamples` and opened in the normal editor in a sandbox:
- Rondo: the offline engine's answer to "5v2 rondo in a 15x15 yard square" (Drawing).
- 5v5 game: "5v5 small-sided game 40x30 yards" (Editing, to try select, move, turn, copy, undo).
- Messy layout (Tidy): a half pitch with five cones almost in a row, a back four almost level and a pass whose arrow
  stops just short of its player, so Tidy layout visibly lines up cones, straightens the four, reconnects the arrow
  and brings a stray item back on the pitch.
- Build-out: "8v6 half-pitch build-out" (Teams).

The title is "Sample: " plus the drill's name, and the id starts with `sample-`. Rules: the strip under the top bar
(secondaryContainer, 48dp minimum height) says "Sample: changes aren't saved" and offers **Keep a copy** (primary
coloured text button). Edits live in memory only (`Sandbox.edited`); nothing is written to the library, nothing goes
into the sync outbox, and `LibraryStore.save` refuses any exercise whose id starts with `sample-` as a second guard.
Keep a copy flushes the last edit, makes a new ordinary exercise (new id, "Sample: " removed from the title, no team
fields), saves it once, opens it as a normal exercise and shows "Saved a copy to your library". In a sample, Co-Coach
and "Start session" are not offered, and Back returns to the topic that owns the sample.

**Start screen header.** With four buttons (Teams, Daylight/Night, ?, i) the wordmark measures itself: the name steps
down from 28sp to 18sp to fit whole, and when even 18sp does not fit (360dp with 1.3x font) only the brand tile shows.
The buttons always stay 48dp.
