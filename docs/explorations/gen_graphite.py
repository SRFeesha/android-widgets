"""Static comparison using the existing tile geometry."""
import os, tempfile

# Legacy generators write HTML on import. Keep their output out of the checkout.
with tempfile.TemporaryDirectory() as scratch:
    here = os.getcwd()
    try:
        os.chdir(scratch)
        import gen_tiles as t
    finally:
        os.chdir(here)

original = t.key
def cap(c,x,y,w,h,k,label,state,r,size,**kw):
    if not variant:
        return original(c,x,y,w,h,k,label,state,r,size,**kw)
    bad = state == 'bad'
    down = state == 'down'
    red = k == 'logo'
    light = bad or (variant == 2 and k != 'none' and not red)
    face, edge, rim = ('#df1231','#84091b','#ff5062') if red else ('#eeeae1','#98948c','#fff') if light else ('#37383b','#18191b','#55565a') if k=='none' else ('#505154','#232427','#707174')
    ink = '#202022' if light else '#f6f4ee'
    depth = 1 if down else 4
    top = y+4-depth
    def rect(a,b,j,l,radius,color):
        return f'<rect x="{a}" y="{b}" width="{j}" height="{l}" rx="{radius}" fill="{color}"/>'
    s = rect(x-1,y-1,w+2,h+2,9,'#090a0b') + rect(x,y,w,h,8,edge)
    s += rect(x,top,w,h-4,8,rim)+rect(x,top+.9,w,h-5,8,face)
    mark = original(c,x,y,w,h,k,label,state,r,size,**kw).split('/>')
    rest = '/>'.join(mark[7:])
    return s + f'<g transform="translate(0 {0 if down else -1.5})">'+rest.replace('#292524',ink).replace('#FAF9F7',ink)+'</g>'

t.key = cap
html = '''<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Robo · dark key studies</title>
<style>body{background:radial-gradient(ellipse at 10% 70%,#292b32,transparent 58%),#0e0f12;color:#eee;font:14px system-ui;margin:3vw 1vw}main{display:flex;flex-wrap:wrap;justify-content:center;gap:2vw}section{width:min(92vw,356px);display:grid;justify-items:center;gap:30px}svg{max-width:100%;height:auto;filter:drop-shadow(0 6px 6px #0005)}h2{font:14px monospace;letter-spacing:.06em}small{color:#bbb}</style><main>'''
for variant,title in enumerate(['00 / Current geometry','01 / Graphite','02 / Bone controls']):
    html += f'<section><h2>{title}</h2>'
    for states,opts in [({},{}),({},t.WIDE),({'toggle':('down','Pausing'),'Bathroom':('bad','Check|vacuum'),'Corridor':('lit','Sent')},{})]:
        svg = t.grid(t.D,st=states,**opts)
        if variant:
            svg = svg.replace('rx="28" fill="#1C1917"','rx="18" fill="#242529" stroke="#424347"').replace('#9A3A0C','#ffab73').replace('#FAF9F7','#252525').replace('fill="#292524"','fill="#f7f5ef"')
            if variant==2: svg=svg.replace('fill="#f7f5ef">Play','fill="#202022">Play').replace('fill="#f7f5ef">Dock','fill="#202022">Dock').replace('fill="#f7f5ef">Pausing','fill="#202022">Pausing')
        html+=svg
    html+='<small>Sending · Sent · Check vacuum (simulated)</small></section>'
open('widget-graphite.html','w').write(html+'</main>')
