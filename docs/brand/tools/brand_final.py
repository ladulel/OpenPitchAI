"""OpenPitchAI brand, final: concept A "Night pitch" (picked by the owner, 2026-12-17).

One geometry, two outputs: SVG files for docs/brand/ and Android VectorDrawables for the app. Every shape is
flattened into absolute coordinates of its final canvas, so gradients and strokes mean the same in both formats.
The geometry is concept A from brand2.py (kept as the record of the concepts), plus the icon variant with a
larger, heavier "AI" that still reads at 48 px.

    python -I docs/brand/tools/brand_final.py      # writes SVGs and drawables
    node docs/brand/tools/render.cjs               # writes the PNGs, favicons and legacy mipmaps
"""
import hashlib
import math
import os
import re

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..', '..'))
BRAND = os.path.join(ROOT, 'docs', 'brand')
RES = os.path.join(ROOT, 'app', 'src', 'main', 'res')

# Palette (chrome tokens from docs/design-tokens.json plus the night pitch).
INK, ACCENT, SKY = '#0F172A', '#0284C7', '#38BDF8'
NIGHT, NIGHT_STRIPE, NIGHT_LINE = '#0E2A22', '#10301F', '#7FD1A8'
LETTER_TOP, LETTER_BOTTOM = '#FFFFFF', '#D7F0FF'


# ------------------------------------------------------------------ shapes
class Shape:
    """One path. fill/stroke are a colour, None, or ('grad', x1, y1, x2, y2, c1, c2) in canvas coordinates."""
    def __init__(self, d, fill=None, fa=1.0, stroke=None, sw=0.0, sa=1.0, cap='butt', join='miter'):
        self.d, self.fill, self.fa, self.stroke, self.sw, self.sa, self.cap, self.join = d, fill, fa, stroke, sw, sa, cap, join


def f(v):
    s = f'{v:.3f}'.rstrip('0').rstrip('.')
    return '0' if s in ('-0', '') else s


_TOK = re.compile(r'[MmLlHhVvAaQqCcZz]|-?\d*\.?\d+(?:e-?\d+)?')


def transform(d, k, tx, ty):
    """Uniform scale k then translate (tx, ty), for the commands used here (absolute and relative)."""
    toks = _TOK.findall(d)
    out, i, cmd = [], 0, None
    arity = {'M': 2, 'L': 2, 'H': 1, 'V': 1, 'A': 7, 'Q': 4, 'C': 6, 'Z': 0}
    while i < len(toks):
        t = toks[i]
        if t.isalpha():
            cmd = t; i += 1; out.append(cmd)
            if cmd in 'Zz':
                continue
        n = arity[cmd.upper()]
        a = [float(x) for x in toks[i:i + n]]; i += n
        rel = cmd.islower()
        X = (lambda x: x * k) if rel else (lambda x: x * k + tx)
        Y = (lambda y: y * k) if rel else (lambda y: y * k + ty)
        u = cmd.upper()
        if u in 'MLQC':
            out += [f(X(a[j]) if j % 2 == 0 else Y(a[j])) for j in range(n)]
        elif u == 'H':
            out.append(f(X(a[0])))
        elif u == 'V':
            out.append(f(Y(a[0])))
        elif u == 'A':
            out += [f(a[0] * k), f(a[1] * k), f(a[2]), str(int(a[3])), str(int(a[4])), f(X(a[5])), f(Y(a[6]))]
    return ' '.join(out)


def place(shapes, k, tx, ty):
    res = []
    for s in shapes:
        g = lambda p: p if not isinstance(p, tuple) else ('grad', p[1] * k + tx, p[2] * k + ty, p[3] * k + tx, p[4] * k + ty, p[5], p[6])
        res.append(Shape(transform(s.d, k, tx, ty), g(s.fill), s.fa, g(s.stroke), s.sw * k, s.sa, s.cap, s.join))
    return res


def rect(x, y, w, h): return f'M{f(x)},{f(y)} H{f(x + w)} V{f(y + h)} H{f(x)} Z'
def circle(cx, cy, r): return f'M{f(cx - r)},{f(cy)} A{f(r)},{f(r)} 0 1 1 {f(cx + r)},{f(cy)} A{f(r)},{f(r)} 0 1 1 {f(cx - r)},{f(cy)} Z'
def ellipse(cx, cy, rx, ry): return f'M{f(cx - rx)},{f(cy)} A{f(rx)},{f(ry)} 0 1 1 {f(cx + rx)},{f(cy)} A{f(rx)},{f(ry)} 0 1 1 {f(cx - rx)},{f(cy)} Z'


def dashed_quad(p0, p1, p2, dash, gap):
    """A quadratic curve cut into dashes (VectorDrawable has no dash array)."""
    pts = []
    for i in range(401):
        t = i / 400
        pts.append(((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0],
                    (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1]))
    segs, on, left, cur = [], True, dash, [pts[0]]
    for a, b in zip(pts, pts[1:]):
        L = math.dist(a, b)
        while L > 0:
            step = min(L, left)
            r = step / math.dist(a, b) if math.dist(a, b) else 0
            p = (a[0] + (b[0] - a[0]) * r, a[1] + (b[1] - a[1]) * r)
            if on:
                cur.append(p)
            a, L, left = p, L - step, left - step
            if left <= 1e-9:
                if on and len(cur) > 1:
                    segs.append((cur[0], cur[-1]))
                on = not on; left = dash if on else gap; cur = [a]
    if on and len(cur) > 1:
        segs.append((cur[0], cur[-1]))
    return ' '.join(f'M{f(a[0])},{f(a[1])} L{f(b[0])},{f(b[1])}' for a, b in segs)


# ------------------------------------------------------------------ the night pitch (background layer)
def scene(W, H, icon=False):
    base, stripe, line, op = NIGHT, NIGHT_STRIPE, NIGHT_LINE, 0.30
    n = 6; sw = W / n
    s = [Shape(rect(0, 0, W, H), fill=base)]
    s += [Shape(rect(i * sw, 0, sw, H), fill=stripe) for i in range(1, n, 2)]
    k = (W / 108) if icon else (H / 108)
    top = 30 if icon else H * 0.25
    gw, gh = 24 * k, 7 * k
    gx, gt = W / 2 - gw / 2, top - gh
    lw = 1.5 * k
    s.append(Shape(rect(W / 2 - 22 * k, top, 44 * k, 12 * k), stroke=line, sa=op, sw=lw))
    s.append(Shape(f'M{f(W/2-10*k)},{f(top+12*k)} A{f(10*k)},{f(10*k)} 0 0 0 {f(W/2+10*k)},{f(top+12*k)}', stroke=line, sa=op, sw=lw))
    s.append(Shape(f'M0,{f(top)} H{f(W)}', stroke=line, sa=op, sw=lw))
    net = ' '.join(f'M{f(gx + j*gw/8)},{f(gt)} V{f(top)}' for j in range(1, 8))
    net += ' ' + ' '.join(f'M{f(gx)},{f(gt + j*gh/3)} H{f(gx+gw)}' for j in range(1, 3))
    s.append(Shape(net, stroke=line, sa=op * 0.7, sw=0.6 * k))
    s.append(Shape(f'M{f(gx)},{f(top)} V{f(gt)} H{f(gx+gw)} V{f(top)}', stroke=line, sa=min(1, op * 1.5), sw=2 * k, join='round'))
    if icon:
        px, py, bx, by = 71, 78, 37, 79
    else:
        px, py, bx, by = W * 0.80, H * 0.74, W * 0.20, H * 0.76
    R, br = (6.2 if icon else 8.5) * k, (3.4 if icon else 4.6) * k
    player = ellipse(px, py + R * 0.1, R * 1.2, R * 0.52) + ' ' + circle(px, py, R * 0.8) + \
        f' M{f(px)},{f(py - R*1.15)} L{f(px - R*0.28)},{f(py - R*0.73)} H{f(px + R*0.28)} Z'
    s.append(Shape(player, fill=line, fa=op * 1.2))
    s.append(Shape(circle(bx, by, br + 1.1 * k), fill=line, fa=op * 0.6))
    s.append(Shape(circle(bx, by, br), fill=line, fa=op * 1.3))
    s.append(Shape(dashed_quad((bx + 5 * k, by - 1.5 * k), ((bx + px) / 2, by + 4 * k), (px - 8 * k, py + 1 * k), 2.6 * k, 2.2 * k),
                   stroke=line, sa=op * 0.8, sw=1.1 * k, cap='round'))
    return s


# ------------------------------------------------------------------ the OP^AI lettermark (local units, cap height 40)
CAP = 40.0


def lettermark(letters, ai, icon=False):
    """letters/ai: colour or 'grad'. Returns (shapes, width, top, bottom) in local units."""
    w = 11.0 if icon else 10.0
    r = (CAP - w) / 2 + 0.9                         # O overshoots the cap height a little (optical)
    cx, cy = r + w / 2 - 0.9, CAP / 2
    o_right = cx + r + w / 2
    stem = o_right + 5.2 + w / 2                    # optical gap between round O and straight stem
    rb, top = 9.6, w / 2
    bx = stem + 5.5
    width = bx + rb + w / 2
    # Icon variant: a larger, heavier AI so it still reads at 48 px.
    h = CAP * (0.60 if icon else 0.42)
    aw = w * (0.64 if icon else 0.42)
    x, y = width + (3.6 if icon else 3.2), -1.0 - (2.2 if icon else 0)
    a_w = h * 0.92
    a = f'M{f(x+aw/2)},{f(y+h)} L{f(x+a_w/2)},{f(y+aw*0.55)} L{f(x+a_w-aw/2)},{f(y+h)} M{f(x+a_w*0.30)},{f(y+h*0.66)} H{f(x+a_w*0.70)}'
    ix = x + a_w + h * 0.26
    i = f'M{f(ix)},{f(y+aw*0.1)} V{f(y+h)}'
    end = ix + aw / 2 + 0.5
    lo = -r + cy - w / 2
    paint = ('grad', 0, lo, 0, CAP + 1.4, LETTER_TOP, LETTER_BOTTOM) if letters == 'grad' else letters
    s = [Shape(circle(cx, cy, r), stroke=paint, sw=w),
         Shape(f'M{f(stem)},0 V{f(CAP)}', stroke=paint, sw=w),
         Shape(f'M{f(stem)},{f(top)} H{f(bx)} A{f(rb)},{f(rb)} 0 0 1 {f(bx)},{f(top+2*rb)} H{f(stem)}', stroke=paint, sw=w, join='round'),
         Shape(a + ' ' + i, stroke=ai, sw=aw, cap='round', join='round')]
    return s, end, min(lo, y + aw * 0.1 - aw / 2), CAP + 1.4


def fit(mark, cx, cy, width):
    shapes, mw, t, b = mark
    k = width / mw
    return place(shapes, k, cx - width / 2, cy - (t + b) / 2 * k)


# ------------------------------------------------------------------ writers
def svg(shapes, vw, vh, w=None, h=None, extra='', title=None):
    defs, body = [], []
    for n, s in enumerate(shapes):
        attrs = []
        for key, p in (('fill', s.fill), ('stroke', s.stroke)):
            if isinstance(p, tuple):
                # Id from the gradient itself, so several SVGs inlined in one page never clash.
                gid = 'g' + hashlib.sha1(repr(p).encode()).hexdigest()[:8]
                if gid not in ''.join(defs): defs.append(f'<linearGradient id="{gid}" gradientUnits="userSpaceOnUse" x1="{f(p[1])}" y1="{f(p[2])}" x2="{f(p[3])}" y2="{f(p[4])}">'
                            f'<stop offset="0" stop-color="{p[5]}"/><stop offset="1" stop-color="{p[6]}"/></linearGradient>')
                attrs.append(f'{key}="url(#{gid})"')
            else:
                attrs.append(f'{key}="{p or "none"}"')
        if s.fill and s.fa < 1: attrs.append(f'fill-opacity="{f(s.fa)}"')
        if s.stroke:
            attrs.append(f'stroke-width="{f(s.sw)}"')
            if s.sa < 1: attrs.append(f'stroke-opacity="{f(s.sa)}"')
            if s.cap != 'butt': attrs.append(f'stroke-linecap="{s.cap}"')
            if s.join != 'miter': attrs.append(f'stroke-linejoin="{s.join}"')
        body.append(f'<path d="{s.d}" {" ".join(attrs)}/>')
    t = f'<title>{title}</title>' if title else ''
    size = f' width="{w}" height="{h}"' if w else ''
    d = f'<defs>{"".join(defs)}</defs>' if defs else ''
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {f(vw)} {f(vh)}"{size}{extra}>{t}{d}{"".join(body)}</svg>\n'


def vector(shapes, vw, vh, dp=108, tx=0.0, ty=0.0, mono=False):
    out = ['<?xml version="1.0" encoding="utf-8"?>',
           '<!-- Generated by docs/brand/tools/brand_final.py. Edit the generator, not this file. -->',
           f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"',
           f'    android:width="{dp}dp" android:height="{f(dp * vh / vw)}dp" android:viewportWidth="{f(vw)}" android:viewportHeight="{f(vh)}">']
    if tx or ty:
        out.append(f'  <group android:translateX="{f(tx)}" android:translateY="{f(ty)}">')
    for s in shapes:
        a = [f'android:pathData="{s.d}"']
        grads = []
        for key, p, alpha in (('fillColor', s.fill, s.fa), ('strokeColor', s.stroke, s.sa)):
            if p is None: continue
            if mono: p = '#FF000000'
            if isinstance(p, tuple):
                grads.append(f'    <aapt:attr name="android:{key}"><gradient android:type="linear" android:startX="{f(p[1])}" android:startY="{f(p[2])}" '
                             f'android:endX="{f(p[3])}" android:endY="{f(p[4])}" android:startColor="{p[5]}" android:endColor="{p[6]}"/></aapt:attr>')
            else:
                a.append(f'android:{key}="{p}"')
            if alpha < 1: a.append(f'android:{"fillAlpha" if key == "fillColor" else "strokeAlpha"}="{f(alpha)}"')
        if s.stroke:
            a.append(f'android:strokeWidth="{f(s.sw)}"')
            if s.cap != 'butt': a.append(f'android:strokeLineCap="{s.cap}"')
            if s.join != 'miter': a.append(f'android:strokeLineJoin="{s.join}"')
        if grads:
            out.append('  <path ' + '\n      '.join(a) + '>\n' + '\n'.join(grads) + '\n  </path>')
        else:
            out.append('  <path ' + '\n      '.join(a) + ' />')
    if tx or ty:
        out.append('  </group>')
    out.append('</vector>\n')
    return '\n'.join(out)


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as fh:
        fh.write(text)


# ------------------------------------------------------------------ the set
def icon_background(): return scene(108, 108, icon=True)
def icon_foreground(): return fit(lettermark('grad', SKY, icon=True), 54, 55, 60)
def icon_monochrome(): return fit(lettermark('#000000', '#000000', icon=True), 54, 55, 60)
def small_icon(): return [Shape(rect(0, 0, 108, 108), fill=NIGHT)] + icon_foreground()   # favicons below 48 px: no scene


def build():
    # Full logo: the mark on the night pitch (2:1 tile; works on any background).
    logo = scene(320, 160) + fit(lettermark('grad', SKY), 160, 89.6, 147.2)
    write(f'{BRAND}/openpitchai-logo.svg', svg(logo, 320, 160, 640, 320, title='OpenPitchAI'))
    # The mark alone, for dark and for light backgrounds (transparent).
    m = lettermark('grad', SKY)
    write(f'{BRAND}/openpitchai-mark-on-dark.svg', svg(fit(m, 160, 60, 224), 320, 120, 640, 240, title='OpenPitchAI'))
    write(f'{BRAND}/openpitchai-mark-on-light.svg', svg(fit(lettermark(INK, ACCENT), 160, 60, 224), 320, 120, 640, 240, title='OpenPitchAI'))
    # App icon: full-bleed 108 grid (Android adaptive icon, PWA maskable). Content sits inside the central 66.
    write(f'{BRAND}/openpitchai-icon.svg', svg(icon_background() + icon_foreground(), 108, 108, 512, 512, title='OpenPitchAI'))
    write(f'{BRAND}/openpitchai-icon-background.svg', svg(icon_background(), 108, 108, 512, 512))
    write(f'{BRAND}/openpitchai-icon-foreground.svg', svg(icon_foreground(), 108, 108, 512, 512))
    write(f'{BRAND}/openpitchai-icon-monochrome.svg', svg(icon_monochrome(), 108, 108, 512, 512))
    write(f'{BRAND}/openpitchai-icon-small.svg', svg(small_icon(), 108, 108, 512, 512, title='OpenPitchAI'))
    # The old interim master stays a valid full-bleed icon for scripts that read it (site pages).
    write(f'{BRAND}/icon.svg', svg(icon_background() + icon_foreground(), 108, 108, 512, 512))

    # Android.
    write(f'{RES}/drawable/ic_launcher_background.xml', vector(icon_background(), 108, 108))
    write(f'{RES}/drawable/ic_launcher_foreground.xml', vector(icon_foreground(), 108, 108))
    write(f'{RES}/drawable/ic_launcher_monochrome.xml', vector(icon_monochrome(), 108, 108, mono=True))
    # In-app brand tile (start screen, About): the launcher's visible central 80 of the grid.
    write(f'{RES}/drawable/ic_brand_tile.xml', vector(icon_background() + icon_foreground(), 80, 80, dp=80, tx=-14, ty=-14))
    print('svg + drawables written')


if __name__ == '__main__':
    build()
