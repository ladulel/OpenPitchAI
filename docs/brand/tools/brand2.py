"""OpenPitchAI logo concepts, round 2: OP^AI lettermark is the hero; goal, player and ball are a quiet background layer."""
import math, os
OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'concepts')).replace(os.sep, '/')
INK, INK2, ACC, SKY, TURF, TURF_D, TURF_L, WHITE = '#0F172A', '#1E293B', '#0284C7', '#38BDF8', '#2E8B57', '#1F6B42', '#35975F', '#FFFFFF'

# ---------- letterforms (local units: cap height H=40, baseline y=40, top y=0) ----------
H = 40.0
def _letters_geometric(w=10.0, lig=False, square=False):
    """Returns (paths as list of (d, kind)), width. kind: 'stroke'."""
    r = (H - w) / 2 + 0.9                          # O overshoots the cap height a little (optical)
    cx, cy = r + w / 2 - 0.9, H / 2
    parts = []
    if square:
        s = 2 * r
        parts.append((f'M{cx-r+12},{cy-r} H{cx+r-12} A12,12 0 0 1 {cx+r},{cy-r+12} V{cy+r-12} A12,12 0 0 1 {cx+r-12},{cy+r} '
                      f'H{cx-r+12} A12,12 0 0 1 {cx-r},{cy+r-12} V{cy-r+12} A12,12 0 0 1 {cx-r+12},{cy-r} Z', 'o'))
    else:
        parts.append((f'M{cx-r},{cy} A{r},{r} 0 1 1 {cx+r},{cy} A{r},{r} 0 1 1 {cx-r},{cy} Z', 'o'))
    o_right = cx + r + w / 2
    stem = cx + r if lig else o_right + 5.2 + w / 2   # optical gap between round O and straight stem
    rb = 11.0 if lig else 9.6
    top = w / 2
    bx = stem + 5.5
    if square:
        bowl = f'M{stem},{top} H{bx+rb-8} A8,8 0 0 1 {bx+rb},{top+8} V{top+2*rb-8} A8,8 0 0 1 {bx+rb-8},{top+2*rb} H{stem}'
    else:
        bowl = f'M{stem},{top} H{bx} A{rb},{rb} 0 0 1 {bx},{top+2*rb} H{stem}'
    stem_top = 0 if not lig else top
    parts.append((f'M{stem},{stem_top} V{H}', 'stem'))
    parts.append((bowl, 'bowl'))
    width = (bx + rb + w / 2) if not square else (bx + rb + w / 2)
    return parts, width, w

def _ai(x, y, h, w):
    """Superscript AI: geometric A (no crossbar gap) and I; top-left at (x,y), cap height h, stroke w."""
    a_w = h * 0.92
    a = f'M{x+w/2},{y+h} L{x+a_w/2},{y+w*0.55} L{x+a_w-w/2},{y+h} M{x+a_w*0.30},{y+h*0.66} H{x+a_w*0.70}'
    ix = x + a_w + h * 0.26
    i = f'M{ix},{y+w*0.1} V{y+h}'
    return a, i, ix + w / 2

def lettermark(style, paint, ai_paint, ai_scale=0.42, icon=False, mono=False):
    """Returns (svg group string in local units, width, height)."""
    lig = style == 'lig'; square = style == 'sport'
    w = 10.0 if not icon else 11.0
    parts, width, w = _letters_geometric(w, lig, square)
    stroke = 'currentColor' if mono else paint
    s = ''
    for d, kind in parts:
        cap = 'butt'
        s += f'<path d="{d}" fill="none" stroke="{stroke}" stroke-width="{w}" stroke-linecap="{cap}" stroke-linejoin="round"/>'
    h = H * ai_scale
    aw = max(2.6, w * (0.42 if not icon else 0.5))
    a, i, end = _ai(width + 3.2, -1.0, h, aw)
    aip = 'currentColor' if mono else ai_paint
    s += f'<path d="{a} {i}" fill="none" stroke="{aip}" stroke-width="{aw}" stroke-linecap="round" stroke-linejoin="round"/>'
    total_w = end + 0.5
    g = f'<g>{s}</g>'
    if square:
        g = f'<g transform="skewX(-9) translate(6 0)">{s}</g>'; total_w += 6
    return g, total_w, H

def grad(id_, a, b, x1, y1, x2, y2):
    return f'<linearGradient id="{id_}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"><stop offset="0" stop-color="{a}"/><stop offset="1" stop-color="{b}"/></linearGradient>'

# ---------- quiet background layer: pitch, goal, player, ball ----------
def scene(W, Hh, base, stripe, line, op, icon=False):
    """Tone-on-tone pitch: stripes, box + goal at the top, a player and a ball low down, in `line` at opacity `op`.
    For the icon, everything sits inside the central 72 of the 108 canvas (what launchers show)."""
    n = 6; sw = W / n
    s = f'<rect width="{W}" height="{Hh}" fill="{base}"/>'
    s += ''.join(f'<rect x="{i*sw:.2f}" width="{sw:.2f}" height="{Hh}" fill="{stripe}"/>' for i in range(1, n, 2))
    k = (W / 108) if icon else (Hh / 108)
    top = 30 if icon else Hh * 0.25
    gw, gh = 24 * k, 7 * k
    gx, gt = W / 2 - gw / 2, top - gh
    lw = 1.5 * k
    s += f'<g fill="none" stroke="{line}" stroke-opacity="{op}" stroke-width="{lw:.2f}">'
    s += f'<rect x="{W/2-22*k:.2f}" y="{top:.2f}" width="{44*k:.2f}" height="{12*k:.2f}"/>'
    s += f'<path d="M{W/2-10*k:.2f},{top+12*k:.2f} A{10*k:.2f},{10*k:.2f} 0 0 0 {W/2+10*k:.2f},{top+12*k:.2f}"/>'
    s += f'<line x1="0" y1="{top:.2f}" x2="{W}" y2="{top:.2f}"/></g>'
    s += f'<g stroke="{line}" stroke-opacity="{op*0.7:.2f}" stroke-width="{0.6*k:.2f}">'
    for j in range(1, 8): s += f'<line x1="{gx + j*gw/8:.2f}" y1="{gt:.2f}" x2="{gx + j*gw/8:.2f}" y2="{top:.2f}"/>'
    for j in range(1, 3): s += f'<line x1="{gx:.2f}" y1="{gt + j*gh/3:.2f}" x2="{gx+gw:.2f}" y2="{gt + j*gh/3:.2f}"/>'
    s += '</g>'
    s += f'<path d="M{gx:.2f},{top:.2f} V{gt:.2f} H{gx+gw:.2f} V{top:.2f}" fill="none" stroke="{line}" stroke-opacity="{min(1,op*1.5):.2f}" stroke-width="{2*k:.2f}" stroke-linejoin="round"/>'
    if icon: px, py, bx, by = 71, 78, 37, 79
    else: px, py, bx, by = W * 0.80, Hh * 0.74, W * 0.20, Hh * 0.76
    R, br = (6.2 if icon else 8.5) * k, (3.4 if icon else 4.6) * k
    s += f'<g fill="{line}" fill-opacity="{op*1.2:.2f}"><ellipse cx="{px:.2f}" cy="{py+R*0.1:.2f}" rx="{R*1.2:.2f}" ry="{R*0.52:.2f}"/>' \
         f'<circle cx="{px:.2f}" cy="{py:.2f}" r="{R*0.8:.2f}"/><path d="M{px:.2f},{py-R*1.15:.2f} l{-R*0.28:.2f},{R*0.42:.2f} h{R*0.56:.2f}z"/></g>'
    s += f'<circle cx="{bx:.2f}" cy="{by:.2f}" r="{br+1.1*k:.2f}" fill="{line}" fill-opacity="{op*0.6:.2f}"/>' \
         f'<circle cx="{bx:.2f}" cy="{by:.2f}" r="{br:.2f}" fill="{line}" fill-opacity="{op*1.3:.2f}"/>'
    s += f'<path d="M{bx+5*k:.2f},{by-1.5*k:.2f} Q{(bx+px)/2:.2f},{by+4*k:.2f} {px-8*k:.2f},{py+1*k:.2f}" fill="none" stroke="{line}" stroke-opacity="{op*0.8:.2f}" stroke-width="{1.1*k:.2f}" stroke-dasharray="{2.6*k:.2f} {2.2*k:.2f}" stroke-linecap="round"/>'
    return s

# ---------- concepts ----------
def place(mark, mw, mh, cx, cy, width):
    k = width / mw
    return f'<g transform="translate({cx - width/2:.2f} {cy - mh*k/2:.2f}) scale({k:.4f})">{mark}</g>'

class Concept:
    def __init__(self, key, name, blurb, style, bg, letters, ai, defs_fn, icon_ai_scale=0.5):
        self.key, self.name, self.blurb = key, name, blurb
        self.style, self.bg, self.letters, self.ai, self.defs_fn, self.icon_ai_scale = style, bg, letters, ai, defs_fn, icon_ai_scale
    def mark(self, icon=False, mono=False):
        return lettermark(self.style, self.letters, self.ai, self.icon_ai_scale if icon else 0.42, icon, mono)
    def logo(self, W=320, Hh=160):
        g, mw, mh = self.mark()
        return self.defs_fn(mw, mh) + self.bg(W, Hh) + place(g, mw, mh, W/2, Hh*0.56, W*0.46)
    def wordless(self, W=320, Hh=120, dark=False):
        g, mw, mh = self.mark()
        return self.defs_fn(mw, mh) + place(g, mw, mh, W/2, Hh/2, W*0.7)
    def icon_bg(self): return self.bg(108, 108, True)
    def icon_fg(self):
        g, mw, mh = self.mark(icon=True)
        return self.defs_fn(mw, mh) + place(g, mw, mh, 54, 56, 58)
    def icon_mono(self):
        g, mw, mh = self.mark(icon=True, mono=True)
        return place(g, mw, mh, 54, 56, 58)

def defs_a(mw, mh): return f'<defs>{grad("la", "#FFFFFF", "#D7F0FF", 0, 0, 0, mh)}</defs>'
def defs_b(mw, mh): return f'<defs>{grad("lb", "#FFFFFF", "#E8F7EE", 0, 0, mw, mh)}</defs>'
def defs_c(mw, mh): return f'<defs>{grad("lc", ACC, TURF, 0, 0, mw, mh)}</defs>'

CONCEPTS = [
    Concept('a', 'A · Night pitch', 'Round geometric O and P, heavy and calm, in white with a cool tint. AI superscript in sky blue. '
            'Behind: a night pitch in ink and dark turf, with the goal, box, a player and a ball drawn tone-on-tone.',
            'geo', lambda W, Hh, i=False: scene(W, Hh, '#0E2A22', '#10301F', '#7FD1A8', .30, i), 'url(#la)', SKY, defs_a),
    Concept('b', 'B · Matchday turf', 'Sporty oblique OP with squared-round counters, leaning forward like a sprint. White on striped turf, '
            'AI in ink. Behind: the goal, box, a player and a ball in a darker turf green.',
            'sport', lambda W, Hh, i=False: scene(W, Hh, TURF, TURF_L, '#0B3D22', .34, i), 'url(#lb)', INK, defs_b),
    Concept('c', 'C · Ligature', 'O and P share one stem: a single compact mark with an accent-to-turf gradient and AI in accent blue. '
            'Behind: a pale pitch with the goal, box, a player and a ball as faint grey-green lines.',
            'lig', lambda W, Hh, i=False: scene(W, Hh, '#F4F8F6', '#EDF4F0', '#2E8B57', .26, i), 'url(#lc)', ACC, defs_c),
]

def svg(inner, w, h, vb, extra=''):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" width="{w}" height="{h}" {extra}>{inner}</svg>'

if __name__ == '__main__':
    for c in CONCEPTS:
        open(f'{OUT}/concept-{c.key}-logo.svg', 'w', encoding='utf-8').write(svg(c.logo(), 640, 320, '0 0 320 160'))
        open(f'{OUT}/concept-{c.key}-mark.svg', 'w', encoding='utf-8').write(svg(c.wordless(), 640, 240, '0 0 320 120'))
        open(f'{OUT}/concept-{c.key}-icon.svg', 'w', encoding='utf-8').write(svg(c.icon_bg() + c.icon_fg(), 432, 432, '0 0 108 108'))
        open(f'{OUT}/concept-{c.key}-icon-monochrome.svg', 'w', encoding='utf-8').write(svg(c.icon_mono(), 432, 432, '0 0 108 108', 'color="#000000"'))
    print('svgs ok')
