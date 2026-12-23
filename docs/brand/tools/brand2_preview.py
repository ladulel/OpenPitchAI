import sys
import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from brand2 import CONCEPTS, OUT
MASKS = [('circle', '50%'), ('squircle', '32%'), ('rounded square', '16%')]
def icon(c, size, radius):
    # launchers show the central 72 of the 108 canvas
    return (f'<div class="ic" style="width:{size}px;height:{size}px;border-radius:{radius}">'
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="{size}" height="{size}">{c.icon_bg()}{c.icon_fg()}</svg></div>')
def mono_icon(c, size, fgc, bgc):
    return (f'<div class="ic" style="width:{size}px;height:{size}px;border-radius:50%;background:{bgc};color:{fgc}">'
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72" width="{size}" height="{size}">{c.icon_mono()}</svg></div>')
def logo(c, w):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 160" width="{w}" height="{w//2}" style="border-radius:{w//14}px">{c.logo()}</svg>'
def mark_on(c, w, bg):
    return f'<div style="background:{bg};padding:10px 16px;border-radius:14px"><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 120" width="{w}" height="{w*3//8}">{c.wordless()}</svg></div>'
CSS = """body{margin:0;font:14px/1.4 system-ui,Segoe UI,Roboto,Arial;background:#fff;color:#0F172A}
.row{display:flex;gap:18px;align-items:center}
.panel{padding:16px 22px}
.wall-l{background:linear-gradient(135deg,#DCE6F5,#F6E7DA)}
.wall-d{background:linear-gradient(135deg,#0B1220,#2A1F3B)}
.ic{overflow:hidden;flex:none;box-shadow:0 1px 4px #0004}
.lbl{font-size:12px;color:#64748B;margin:0 0 6px}
.wall-d .lbl{color:#94A3B8}
h1{font-size:20px;margin:0 0 4px}p.b{margin:0 0 4px;max-width:1100px;color:#334155}
.grp{display:flex;flex-direction:column;align-items:center;gap:6px}
"""
def page_for(c):
    walls = ''
    for cls, title in (('wall-l', 'Light wallpaper'), ('wall-d', 'Dark wallpaper')):
        cells = ''.join('<div class="grp"><div class="row">' + ''.join(icon(c, s, rad) for s in (48, 72, 192)) + f'</div><div class="lbl">{m}: 48 / 72 / 192 px</div></div>' for m, rad in MASKS)
        walls += f'<div class="panel {cls}"><div class="lbl">{title}</div><div class="row">{cells}</div></div>'
    monos = '<div class="panel" style="background:#EEF2FF"><div class="lbl">Themed (monochrome) icon: the OP<sup>AI</sup> mark alone, Material You light and dark</div><div class="row">'
    for fgc, bgc in (('#1D4E89', '#D6E3FF'), ('#D6E3FF', '#1B2A3F')):
        monos += ''.join(mono_icon(c, s, fgc, bgc) for s in (48, 72, 192))
    monos += '</div></div>'
    return f'''<!DOCTYPE html><html><head><meta charset="utf-8"><style>{CSS}</style></head><body>
<div class="panel"><h1>Concept {c.name}</h1><p class="b">{c.blurb}</p></div>
<div class="panel row" style="background:#F8FAFC">{logo(c, 480)}{logo(c, 200)}{mark_on(c, 260, "#FFFFFF" if c.key=="c" else "#0F172A")}{mark_on(c, 120, "#FFFFFF" if c.key=="c" else "#0F172A")}</div>
{walls}{monos}</body></html>'''
def compare():
    cols = ''
    for c in CONCEPTS:
        cols += (f'<div style="flex:1;min-width:0;padding:16px;border:1px solid #E2E8F0;border-radius:16px;background:#fff">'
                 f'<h1>{c.name}</h1>{logo(c, 440)}'
                 f'<div class="panel wall-l" style="border-radius:12px;margin-top:10px"><div class="row">'
                 + icon(c, 48, '50%') + icon(c, 72, '32%') + icon(c, 120, '16%') + mono_icon(c, 48, '#1D4E89', '#D6E3FF') +
                 f'</div></div><div class="panel wall-d" style="border-radius:12px;margin-top:8px"><div class="row">'
                 + icon(c, 48, '50%') + icon(c, 72, '32%') + icon(c, 120, '50%') + mono_icon(c, 48, '#D6E3FF', '#1B2A3F') +
                 f'</div></div><p class="b" style="margin-top:10px">{c.blurb}</p></div>')
    return f'''<!DOCTYPE html><html><head><meta charset="utf-8"><style>{CSS}</style></head><body style="background:#F1F5F9">
<div class="panel"><h1>OpenPitchAI logo: three directions. Pick one.</h1><p class="b">The OP<sup>AI</sup> lettermark is the hero. The goal, a player and the ball sit quietly in the background (on Android that's the icon's background layer). The themed icon is the mark alone.</p></div>
<div class="panel" style="display:flex;gap:16px;align-items:flex-start">{cols}</div></body></html>'''
for c in CONCEPTS:
    open(f'{OUT}/preview-{c.key}.html', 'w', encoding='utf-8').write(page_for(c))
open(f'{OUT}/compare.html', 'w', encoding='utf-8').write(compare())
print('ok')
