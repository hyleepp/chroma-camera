"""Compile Chroma's open iris, signature and adjustable aperture."""
import math
import re
from pathlib import Path

CENTER, RIM = 512, 424
STEP = 360 / 7
# A with the violet blade removed. Keep the seven-blade pitch and original
# rim angles, including the inward-curving blue tip. Only center the artwork.
SHIFT = complex(56, 32)
ACTIVE = range(2, 6)
COLORS = (
    ("#2963D1", "#219FE9", "#43D3E9"),
    ("#85F2CE", "#43DEC0", "#12A395"),
    ("#FE625C", "#ED4866", "#AF326A"),
    ("#FFAD7C", "#FF816C", "#FF5667"),
)
MONO = ("#B3FFFFFF", "#FFFFFFFF", "#BDFFFFFF", "#F5FFFFFF")
REST = ("#E7E7E7", "#C6C6C6", "#A4A4A4", "#808080", "#D4D4D4", "#999999", "#BABABA")


def polar(radius, degrees):
    return radius * complex(math.cos(math.radians(degrees)), math.sin(math.radians(degrees)))


def xy(point):
    return f"{CENTER + point.real:.4f} {CENTER + point.imag:.4f}"


def edges(rest=False, opened=False):
    offset = 0 if rest else SHIFT
    opening, twist, oh, ih = (.655, 72, .43, .19) if opened else (.38, 105, .70, .37)
    beta = math.degrees(math.asin(opening * math.sin(math.pi / 7) / 1.35))
    for i in range(8):
        angle = 17 + STEP * i
        inner = angle - twist
        rim = offset + polar(RIM, angle)
        vertex = offset + polar(RIM * opening, inner)
        handle = rim + polar(oh * RIM, angle - 143)
        tangent = vertex - polar(ih * RIM, inner - 90 - STEP / 2 + beta)
        yield angle, rim, handle, tangent, vertex


def geometry(rest=False, opened=False):
    points = list(edges(rest, opened))
    for i in (range(7) if rest else ACTIVE):
        a, r, h, t, v = points[i]
        b, s, k, u, w = points[i+1]
        # Use one quadratic for the short curved facet in both renderers.
        d = abs(v-w)
        sag = 1.35*RIM - math.sqrt((1.35*RIM)**2 - (d/2)**2)
        q = (v+w)/2 + 2*sag*(w-v)/(1j*d)
        yield i, (a, b-a), (r, s, k, u, w, q, v, t, h)


def path(nodes):
    r,s,k,u,w,q,v,t,h = map(xy,nodes)
    return f"M {r} A {RIM} {RIM} 0 0 1 {s} C {k} {u} {w} Q {q} {v} C {t} {h} {r} Z"


def gradient(i):
    a = 17 + (i + .53)*STEP
    return (SHIFT + polar(415, a), SHIFT + polar(144, a-105))


def svg(background=None):
    lines = ['<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">',
             '<title>Chroma · A4</title>', '<defs>']
    for i, stops in zip(ACTIVE, COLORS):
        a,b = gradient(i)
        lines.append(f'<linearGradient id="leaf{i}" gradientUnits="userSpaceOnUse" x1="{a.real+CENTER:.4f}" y1="{a.imag+CENTER:.4f}" x2="{b.real+CENTER:.4f}" y2="{b.imag+CENTER:.4f}">')
        for j,c in enumerate(stops):
            lines.append(f'<stop offset="{j/2}" stop-color="{c}"/>')
        lines.append('</linearGradient>')
    lines.append('</defs>')
    if background:
        lines.append(f'<rect width="1024" height="1024" fill="{background}"/>')
    for i,_,nodes in geometry():
        fill = f"url(#leaf{i})"
        lines.append(f'<path d="{path(nodes)}" fill="{fill}"/>')
    return '\n'.join(lines+['</svg>', ''])


def vector(layer):
    lines = ['<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    xmlns:aapt="http://schemas.android.com/aapt"',
             '    android:width="108dp" android:height="108dp"',
             '    android:viewportWidth="1024" android:viewportHeight="1024">']
    if layer == "rest":
        lines.append('    <path android:fillColor="#242424" android:pathData="M512 37a475 475,0 1,1 0,950a475 475,0 1,1 0,-950Z"/>')
    for i,_,nodes in geometry(rest=layer=="rest"):
        tag = f'    <path android:name="leaf{i}" android:pathData="{path(nodes)}"'
        if layer != "color":
            color = REST[i] if layer=="rest" else MONO[i-ACTIVE.start]
            lines.append(tag+f' android:fillColor="{color}"/>')
            continue
        (x,y),(u,v) = [xy(p).split() for p in gradient(i)]
        lines.extend([tag+'>','        <aapt:attr name="android:fillColor">',
            f'            <gradient android:type="linear" android:startX="{x}" android:startY="{y}" android:endX="{u}" android:endY="{v}">'])
        for j,c in enumerate(COLORS[i-ACTIVE.start]):
            lines.append(f'                <item android:offset="{j/2}" android:color="{c}"/>')
        lines.extend(['            </gradient>', '        </aapt:attr>', '    </path>'])
    return '\n'.join(lines+['</vector>', ''])


def resources():
    lines = ['<resources>', '    <color name="iris_paper">#000000</color>']
    def array(name,values):
        lines.append(f'    <integer-array name="{name}">')
        lines.extend(f'        <item>{v}</item>' for v in values)
        lines.append('    </integer-array>')
    def coords(points):
        return [round((d+CENTER)*1000) for p in points for d in (p.real,p.imag)]
    array('iris_blades',["0xFF"+c[1:] for stops in COLORS for c in stops])
    array('iris_gradients',coords(p for i in ACTIVE for p in gradient(i)))
    array('iris_arcs',[round(a*1000) for _,arc,_ in geometry() for a in arc])
    for opened in [False,True]:
        array('iris_open' if opened else 'iris_closed',coords(p for _,_,nodes in geometry(opened=opened) for p in nodes[2:]))
    lines.extend([f'    <integer name="iris_center_x">{CENTER+int(SHIFT.real)}</integer>',
                  f'    <integer name="iris_center_y">{CENTER+int(SHIFT.imag)}</integer>',
                  '</resources>',''])
    return '\n'.join(lines)


# Set the italic lowercase on a 74 unit x-height and 100 unit ascender.
# Only the lettering leans forward. The aperture is the original upright C.
LETTERS = [
    (113,'M0 100V0H16V36C21 28 29 24 40 24C57 24 66 35 66 53V100H50V55C50 43 45 38 36 38C24 38 16 46 16 59V100Z'),
    (194,'M0 100V26H15V39C20 29 27 24 39 24H44V40H38C24 40 16 48 16 64V100Z'),
    (244,'M37 24C59 24 74 40 74 63C74 86 59 102 37 102C15 102 0 86 0 63C0 40 15 24 37 24Z M37 37C24 37 16 48 16 63C16 78 24 89 37 89C50 89 58 78 58 63C58 48 50 37 37 37Z'),
    (330,'M0 100V26H15V36C20 28 27 24 37 24C48 24 55 29 59 38C65 29 73 24 85 24C101 24 110 35 110 52V100H94V54C94 43 89 38 80 38C69 38 63 46 63 58V100H47V54C47 43 42 38 33 38C22 38 16 46 16 58V100Z'),
    (453,'M33 24C45 24 54 29 59 37V26H74V100H59V89C54 97 45 102 33 102C13 102 0 86 0 63C0 40 13 24 33 24Z M37 37C24 37 16 48 16 63C16 78 24 89 37 89C50 89 59 78 59 63C59 48 50 37 37 37Z'),
]


def italic(x, shape):
    # Resolve horizontal/vertical segments before applying the shear.
    path = []
    a=b=0
    for cmd,args in re.findall(r'([MLHVCZ])([^MLHVCZ]*)',shape):
        nums=list(map(int,args.split()))
        if cmd=='H': nums=[nums[0],b]
        if cmd=='V': nums=[a,nums[0]]
        path.append('L' if cmd in 'HV' else cmd)
        for a,b in zip(nums[::2],nums[1::2]):
            path.append(f'{x-11+a+.21256*(100-b):.3f} {12+b}')
    return ' '.join(path)


def signature(proofs, drawable):
    text=' '.join(italic(x,shape) for x,shape in LETTERS)
    content=svg().split('</title>')[1].split('</svg>')[0]
    for ink,name in [('#161719','Ink'),('#FFFFFF','Light')]:
        (proofs/f'Chroma-{name}.svg').write_text(
            '<svg xmlns="http://www.w3.org/2000/svg" width="534" height="124" viewBox="0 0 534 124"><title>Chroma</title>'
            f'<g transform="translate(-20 -14) scale(.146)">{content}</g>'
            f'<path fill="{ink}" fill-rule="evenodd" d="{text}"/></svg>\n')
    # Reuse exactly the same gradient and blade paths as the adaptive icon.
    iris=vector('color').split('android:viewportHeight="1024">')[1].split('</vector>')[0]
    (drawable/'chroma_signature.xml').write_text(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="133.5dp" android:height="31dp" android:viewportWidth="534" android:viewportHeight="124">\n'
        '    <group android:translateX="-20" android:translateY="-14" android:scaleX=".146" android:scaleY=".146">'
        +iris+'    </group>\n'
        f'    <path android:fillColor="#161719" android:fillType="evenOdd" android:pathData="{text}"/>\n</vector>\n')


if __name__ == "__main__":
    camera = Path(__file__).resolve().parents[1]
    proofs = camera / "artwork/marks"
    proofs.mkdir(parents=True,exist_ok=True)
    for suffix,background in [("",None),("-black","#000000"),("-white","#FFFFFF")]:
        (proofs/f"A4{suffix}.svg").write_text(svg(background), encoding="utf-8")
    drawable = camera / "res/drawable"
    signature(proofs,drawable)
    for name, layer in [("chroma_iris","color"),("chroma_iris_mono","mono"),("iris_rest","rest")]:
        (drawable/f"{name}.xml").write_text(vector(layer))
    (drawable/"chroma_paper.xml").write_text('<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle"><solid android:color="@color/iris_paper"/></shape>\n')
    (camera/"res/values/iris.xml").write_text(resources())
