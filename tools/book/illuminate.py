"""Draw the Codex of the Broken Star. Python 3 + Pillow; no input images or fonts."""
from pathlib import Path
from math import sin, cos, pi
from random import Random
from PIL import Image, ImageDraw, ImageOps

ROOT = Path(__file__).resolve().parents[2]
DEST = ROOT / 'src/main/resources/assets/endsustain/textures/gui/finale_codex.png'
ATLAS = Image.new('RGBA', (512, 256))
# Ink, leather, oxidised silver, amethyst, vellum. Work at final pixel size.
ink = '#180e26'
hide = ['#0e0918', '#21152f', '#332146', '#49325c', '#664879', '#896490']
steel = ['#282036', '#4b415f', '#746881', '#a59aae', '#d2cdd5', '#fbf4e4']
am = ['#321947', '#4f256d', '#763da9', '#9e62db', '#d4a0ff', '#fff2ff']
page = ['#63516e', '#8b7599', '#a58eb2', '#bca6c8', '#cebad9', '#d8c6e3', '#e3d5ed', '#f6ecfa']
pen = ['#3b224d', '#624074', '#875b92', '#a57bae', '#bfa0c9', '#d7bfe1', '#fff4fd']


def sheet(w, h, fill=None):
    global im, dot, line, rect, poly, oval
    im = Image.new('RGBA', (w, h), fill)
    d = ImageDraw.Draw(im)
    dot, line, rect, poly, oval = d.point, d.line, d.rectangle, d.polygon, d.ellipse


def put(u, v, tile=None):
    tile = tile if tile is not None else im
    assert u + tile.width <= ATLAS.width and v + tile.height <= ATLAS.height
    ATLAS.alpha_composite(tile, (u, v))


def gem(x, y, rx, ry, colors=am):
    def facet(a, b):
        return [(x-a, y), (x, y-b), (x+a, y), (x, y+b)]
    poly(facet(rx, ry), colors[0]); poly(facet(rx-1, ry-1), colors[2])
    poly([(x-rx+1, y), (x, y-ry+1), (x+rx-1, y)], colors[4])
    poly([(x, y-ry+1), (x+rx-1, y), (x, y+ry-1)], colors[1])
    if rx > 2:
        poly(facet(rx//2, ry//2), colors[3]); dot((x-1, y-1), colors[5])
    dot((x, y-ry+1), colors[5])


def star(x, y, r, c, light):
    a = max(1, r-1)
    poly([(x, y-r), (x+1, y-1), (x+a, y), (x+1, y+1), (x, y+r),
          (x-1, y+1), (x-a, y), (x-1, y-1)], c)
    line((x, y-r//2, x, y+r//2), light)


def ring(x, y, radius, c, gaps=4, tilt=0.25):
    for i in range(gaps):
        pts = []
        for n in range(30):
            a = (i+n/34)*2*pi/gaps + tilt
            pts.append((x+round(radius*cos(a)), y+round(radius*sin(a))))
        line(pts, c)


def pair(tile):
    tile.alpha_composite(ImageOps.mirror(tile))


def corner():
    # Riveted openwork caps, two opposing engraved leaves and a chiselled star.
    sheet(40, 40)
    rim = [(1, 5), (5, 1), (26, 1), (29, 3), (31, 3), (32, 4), (29, 6),
           (21, 7), (19, 9), (14, 9), (9, 14), (9, 19), (7, 21), (6, 29),
           (4, 32), (3, 31), (3, 29), (1, 26)]
    poly(rim, steel[1], ink); line(rim[:6], steel[4]); line((1, 6, 1, 25), steel[3])
    for s in range(2):
        poly([(3, 6), (6, 2), (25, 2), (28, 4), (19, 4), (15, 7), (8, 8)], steel[3])
        line((4, 6, 7, 3, 19, 3, 22, 4), steel[5]); line((11, 7, 15, 4, 24, 4, 27, 3), steel[1])
        line((10, 9, 16, 6, 20, 6, 23, 4), steel[4]); line((10, 10, 16, 8, 20, 8), steel[0])
        gem(25, 4, 3, 2, steel)
        line((13, 12, 18, 12, 20, 10, 26, 10, 28, 9), page[1]); dot((30, 10), page[1])
        line((14, 13, 19, 13, 21, 11, 24, 11), page[7]); line((15, 15, 18, 14, 19, 15, 18, 16), page[2])
        im.paste(im.transpose(Image.Transpose.TRANSPOSE))
    poly([(2, 7), (7, 2), (12, 7), (7, 12)], steel[0], steel[4]); star(7, 7, 4, steel[3], steel[5])
    dot((7, 7), '#ffffff'); dot((12, 12), page[0]); dot((13, 13), page[2])
    return im


def binding():
    cap = corner()
    sheet(160, 160)
    r = Random(616)
    # The central 80 pixels repeat on both axes, including the saddle stitches.
    for y in range(160):
        for x in range(160):
            a, b = min(x, 159-x), min(y, 159-y)
            if a+b < 5:
                continue
            d = min(a, b)
            skin = [hide[0], hide[3], hide[4], hide[2], hide[1], hide[2], hide[1], hide[1], hide[0]]
            if d < 9:
                c = skin[d]
                if y > 150 and d > 0: c = hide[1 if d % 3 else 2]
                if r.randrange(10) == 0 and d in (2, 3, 5): c = hide[3]
                if d == 5 and (y if a < b else x) % 5 < 3: c = steel[2]
            else:
                w = 1 if (y//17 % 4 == 0 and a < b or x//18 % 3 == 1 and b < a) else 0
                depth = min(a-9, b-(9 if y < 80 else 11))
                if depth < 0: c = hide[0]
                elif depth < 6: c = page[([0, 3, 1, 4, 2, 5, 3][depth+w])]
                else:
                    edge = min(a, b-(2 if y > 80 else 0))
                    c = page[7 if edge == 15 else 5 if edge <= 17 or a+b < 42 else 6]
                    if r.randrange(86) == 0: c = '#e8dcf0' if r.randrange(2) else '#ddcee8'
            dot((x, y), c)
    for x in (0, 120):
        for y in (0, 120):
            t = ImageOps.mirror(cap) if x else cap
            im.alpha_composite(ImageOps.flip(t) if y else t, (x, y))
    for i in range(160):
        if 33 < i < 126:
            if r.random() < .1:
                line((i, 14, i+1, 16), page[4]); line((145, i, 147, i+1), page[2])
            if r.random() < .12:
                line((13, i, 15, i), page[3]); line((i, 143, i+1, 145), page[3])
    put(0, 0)
    sheet(38, 160)
    for y in range(160):
        b = min(y, 159-y)
        for x in range(38):
            a = min(x, 37-x)
            if a < 4: continue
            if b < 15+(y > 80)*2:
                if a < 9: continue
                c = [ink, steel[1], steel[3], hide[0], hide[3], hide[2], hide[1], hide[0]][min(b, 7)]
            else:
                c = page[[6, 5, 5, 5, 5, 4, 4, 3, 3, 2, 2, 1, 1, 0, 0][a-4]]
                if x == 18: c = '#392342'
                elif x == 20: c = page[3]
            dot((x, y), c)
    for y in range(20, 145, 10):
        for x in (15, 22):
            oval((x-1, y-1, x+1, y+1), steel[1]); dot((x, y+2), page[7])
        line((15, y+1, 22, y), hide[1]); line((15, y, 22, y-1), steel[4]); line((18, y-1, 20, y-1), steel[5])
        line((16, y+1, 21, y+8), steel[1]); line((17, y+2, 21, y+7), steel[3])
    for s in (1, -1):
        def yy(t): return t if s == 1 else 159-t
        for k, w in enumerate([10, 11, 12, 12, 11, 10, 9, 10, 10, 9, 8, 8, 7, 6, 6, 5, 5, 4, 3, 2, 1]):
            y = yy(k); line((19-w, y, 19+w, y), ink)
            if k > 0: line((20-w, y, 18+w, y), steel[3] if k in (2, 6, 9) else hide[2])
        gem(19, yy(10), 8, 10, steel); gem(19, yy(10), 5, 7, hide); star(19, yy(10), 4, steel[3], steel[5])
        for x in (10, 28): dot((x, yy(3)), steel[5])
    put(160, 0)


def band(w, h, pal, tab=False):
    sheet(w, h)
    for y in range(h):
        m = max(0, 3-y, y-h+4) if tab else max(0, abs(y-h//2)-3)
        line((m, y, w-m-1, y), ink)
        if 0 < y < h-1:
            line((m+1, y, w-2-m, y), pal[3 if y == 1 else 1 if y == h-2 else 2])
            if 2 <= y <= h-4:
                line((m+2, y, w-m-3, y), pal[1])
                for x in range(m+4, w-m-4):
                    if (x+y*2) % 13 in (1, 3) and y in (3, 4, h-5): dot((x, y), pal[2])
    for y in (2, h-4):
        line((6, y, w-7, y), pal[3]); dot((4, y), steel[4]); dot((w-5, y), steel[4])
    if tab:
        for x in (4, w-5):
            for y in range(5, h-5, 4): line((x, y, x, y+1), steel[3])
            gem(x, 13, 3, 5, steel)
    else:
        for x in (7, w-8): gem(x, h//2, 3, 4, pal)


def furniture():
    for i, pal in enumerate((am, hide, steel)):
        band(80, 26, pal, True)
        if i == 0:
            for x in range(7, 74): dot((x, 2), am[4]); dot((x, 22), am[3])
            gem(75, 13, 3, 5)
        put(200, i*26)
    sheet(16, 16)
    poly([(2, 13), (5, 5), (10, 1), (14, 1), (14, 5), (11, 8), (12, 8), (8, 11), (5, 11)], steel[3], steel[5])
    line((1, 14, 12, 3), '#fffcf6'); line((8, 5, 8, 7), steel[5]); line((1, 15, 10, 15), steel[3]); put(280, 0)
    sheet(16, 16)
    poly([(5, 9), (11, 1), (15, 0), (14, 4), (7, 11)], steel[3], steel[5]); line((6, 10, 13, 3), steel[2])
    line((2, 7, 9, 14), steel[4]); line((1, 14, 5, 10), steel[4]); gem(5, 10, 2, 3); star(3, 3, 2, steel[5], steel[5]); put(280, 16)
    band(118, 24, hide)
    for x in (18, 99):
        ring(x, 12, 7, steel[2]); star(x, 12, 6, steel[3], steel[5]); star(x+9, 12, 2, steel[4], steel[5])
    put(296, 0)
    for i in (0, 1):
        sheet(20, 20); oval((0, 0, 19, 19), hide[2], ink); oval((2, 2, 17, 17), hide[1+i*2], steel[2+i*2])
        for x in (6, 13): line((x, 6, 19-x, 13), steel[4+i], 2)
        put(420, i*22)
    # Flourished separator: two stems and a diamond.
    sheet(96, 9)
    line((1, 4, 42, 4), pen[3]); line((14, 5, 41, 5), page[7]); line((8, 4, 12, 2, 21, 2, 24, 4), pen[3])
    poly([(27, 4), (32, 2), (38, 4)], pen[2]); line((16, 5, 20, 7, 22, 6), pen[3]); dot((4, 2), pen[2]); pair(im)
    gem(47, 4, 4, 4, pen); put(200, 80)
    band(96, 18, am); put(200, 92)
    sheet(96, 18); poly([(0, 9), (7, 1), (88, 1), (95, 9), (88, 16), (7, 16)], pen[5], pen[3]); put(200, 112)
    # Wax rosette, empty mount and lock.
    for i in range(3):
        sheet(15, 15)
        if i == 0:
            poly([(3, 8), (11, 8), (13, 14), (8, 12), (7, 10), (3, 14)], am[1]); oval((0, 0, 13, 13), am[2], am[0]); oval((2, 1, 12, 11), am[1], am[4]); star(7, 6, 4, am[3], am[5]); dot((11, 12), am[4])
        elif i == 1:
            oval((1, 1, 13, 13), page[6], pen[0]); ring(7, 7, 4, pen[2]); gem(7, 7, 2, 2, pen)
        else:
            oval((4, 1, 10, 9), page[6], steel[1]); oval((5, 2, 9, 8), page[6], steel[3]); rect((2, 6, 12, 12), steel[2], steel[1]); line((3, 7, 11, 7), steel[4]); line((7, 9, 7, 11), steel[0]); dot((6, 9), steel[0])
        put(300+i*16, 92)
    for n, pal in enumerate((am, hide, pen, steel)):
        sheet(28, 28); oval((2, 2, 25, 25), page[5] if n else hide[2], pal[1]); ring(14, 14, 13, pal[2]); ring(14, 14, 10, pal[3]); ring(14, 14, 12, pal[4], 6, .6)
        for x, y in ((2, 14), (14, 2), (25, 14), (14, 25)): gem(x, y, 2, 2, pal)
        put(300+n*30, 112)
    for n in range(3):
        sheet(20, 16)
        c = (pen[1], pen[0], pen[4])[n]; hi = (pen[3], pen[2], pen[5])[n]
        poly([(1, 7), (10, 0), (9, 5), (16, 5), (19, 7), (16, 10), (9, 10), (10, 15)], hi, c)
        line((3, 7, 9, 2), page[7]); line((4, 8, 15, 8), c); gem(15, 7, 2, 3, pen if n != 2 else page)
        put(420+22*n, 94); put(420+22*n, 112, ImageOps.mirror(im))
    sheet(9, 15); gem(4, 7, 4, 7, steel); gem(4, 7, 3, 5, pen); put(490, 94)
    sheet(9, 15); gem(4, 7, 4, 7, steel); gem(4, 7, 3, 5, am); put(500, 94)
    sheet(3, 8); line((0, 0, 0, 7), page[4]); line((1, 0, 1, 7), page[2]); line((2, 0, 2, 7), page[7]); put(490, 112)
    sheet(3, 8); line((1, 0, 1, 7), pen[3]); dot((0, 3), pen[2]); dot((2, 3), pen[2]); put(495, 112)
    # Section initials: cut crystal, cross-blade, padlock, sundial.
    for n in range(4):
        sheet(13, 13)
        if n == 0: gem(6, 6, 5, 6, pen)
        if n == 1:
            poly([(0, 12), (8, 1), (12, 0), (11, 4)], pen[2], pen[0]); line((2, 6, 6, 10), pen[0]); star(2, 2, 2, pen[1], page[7])
        if n == 2:
            oval((3, 0, 9, 9), None, pen[1]); rect((1, 5, 11, 11), pen[2], pen[0]); star(6, 8, 2, pen[4], page[7])
        if n == 3:
            ring(6, 6, 6, pen[1]); line((6, 2, 6, 6, 9, 7), pen[0]); dot((6, 6), pen[3])
        put(300+16*n, 74)


def etching(n):
    # A travelling ink miniature for each act. Layers progress from the sky to the foreground.
    sheet(132, 38); r = Random(53+n)
    for x in range(6, 126):
        radius = 1-abs(66-x)/61
        for y in range(int(18-17*radius**.5+r.randrange(3)), int(20+16*radius**.5-r.randrange(4))):
            dot((x, y), pen[4 if y < 11 else 5] if r.randrange(15) else page[6])
    for _ in range(29):
        x = r.randrange(22, 110); y = r.randrange(5, 22); line((x, y, x+r.randrange(2, 10), y), page[6])
    def spire(x, y, h, w, c):
        rect((x-w, y-h, x+w, y), c); line((x+w, y-h, x+w, y-2), pen[3]); poly([(x-w-1, y-h), (x, y-h-w*2-1), (x+w+1, y-h)], c)
        for i in range(y-h+1, y-1, 4): dot((x-1, i), page[7])
    if n == 0:
        oval((47, 4, 67, 24), page[7]); oval((53, 2, 69, 19), pen[4]); ring(57, 14, 12, pen[3], 7)
        for k in range(2):
            ridge = [(x, r.randrange(9+7*k, 25+4*k)) for x in range(16, 120, 6)]
            poly(ridge+[(110, 28), (21, 28)], pen[3-k]); line(ridge, page[7])
        for x, h, w in ((68, 12, 2), (72, 19, 3), (77, 15, 2), (82, 10, 2), (62, 9, 2), (88, 5, 2)): spire(x, 26, h, w, pen[1])
        line((72, 0, 78, 1, 75, 2), pen[0]); star(45, 10, 4, pen[0], page[7])
        for x in list(range(10, 44, 3))+list(range(92, 123, 3)):
            y = 23+r.randrange(5); h = r.randrange(5, 15)
            for k in (0, 3, 6): poly([(x-2, y-k), (x+2, y-k), (x, y-k-h//2)], pen[1])
    elif n == 1:
        for a in range(18):
            angle = a*pi/17; rad = r.randrange(19, 28)
            line((66, 25, 66+int(rad*cos(angle)), 25-int(rad*sin(angle))), pen[3])
        for j in (23, 19, 14): ring(66, 24, j, pen[2], 8)
        for x in (33, 41, 50, 82, 91, 99): spire(x, 27, 23-abs(x-66)//2, 2, pen[1])
        poly([(53, 29), (53, 13), (66, 2), (79, 13), (79, 29)], pen[0]); poly([(58, 29), (58, 14), (66, 6), (74, 14), (74, 29)], pen[3]); star(66, 17, 8, page[7], '#fffaff')
        for y in range(24, 33, 2): line((66-(y-18), y, 66+(y-18), y), pen[1])
    else:
        for j in (13, 16): ring(70, 15, j, pen[2], 7)
        oval((60, 5, 80, 25), pen[0], page[7]); oval((64, 4, 80, 20), pen[2]); star(77, 11, 6, pen[5], page[7])
        for x, y, w in [(28, 18, 10), (49, 24, 13), (94, 25, 14), (109, 12, 6), (70, 31, 4)]:
            for a in range(-w, w):
                h = int((w-abs(a))*r.uniform(.45, 1.12)); line((x+a, y, x+a, y+h), pen[1+r.randrange(2)]); dot((x+a, y), pen[0])
            spire(x-2, y, w, 1, pen[0]); spire(x+2, y, w//2, 1, pen[1]); dot((x+4, y+w), pen[1])
    for a in range(2):
        for x in range(10, 62 if n else 71):
            y = 22+int((x-10)*.2)+r.randrange(4)
            line((x, y, x, y+r.randrange(1, 4)), pen[1 if x < 34 else 2]); dot((x, y), pen[0]); dot((x, y+2), pen[4])
        star(6, 18, 5, pen[2], page[7]); star(16, 11, 3, pen[3], page[7]); line((1, 21, 12, 21, 17, 24), pen[3]); im.paste(ImageOps.mirror(im))
    for x in range(24, 109, 6): dot((x, r.randrange(3, 10)), page[7])
    put(0 if n < 2 else 132, 164+40*n if n < 2 else 164)


def device(n):
    # Broken circular seal, winged lock / hourglass / last-page crystal.
    sheet(112, 66)
    for k in range(3):
        x, y = 1+6*k, 18+9*k
        poly([(x, y), (x+12, y+5), (x+31, y+5), (x+41, 35), (x+29, y+13), (x+9, y+8)], pen[4], pen[2])
        line((x+5, y+3, x+14, y+7, x+28, y+7, x+34, 34), page[7]); line((x+7, y+6, x+18, y+11, x+27, y+11), pen[1])
        line((x+9, y+10, x+16, y+14, x+22, y+14), pen[3]); dot((x+25, y+14), pen[2])
    star(19, 13, 4, pen[2], page[7]); star(25, 8, 2, pen[3], pen[0]); star(11, 47, 3, pen[2], page[7]); pair(im)
    for j in (31, 27, 25, 21): ring(56, 32, j, pen[3 if j in (21, 31) else 1], 6, .7)
    for k in range(12):
        a = k*pi/6; x, y = round(56+26*cos(a)), round(32+26*sin(a)); gem(x, y, 4, 5, pen)
    oval((36, 12, 76, 52), page[6], pen[3]); ring(56, 32, 17, pen[4], 5)
    if n == 0:
        for j, c in enumerate((steel[1], steel[3], steel[4], steel[1])): oval((46+j, 15+j, 66-j, 41-j), None, c)
        for j, c in enumerate((pen[0], steel[3], pen[1], pen[2])):
            poly([(42+j, 27+j), (70-j, 27+j), (69-j, 41-j), (56, 50-j), (43+j, 41-j)], c)
        line((46, 31, 56, 34, 66, 31), steel[4]); gem(56, 38, 8, 10, steel); oval((53, 33, 59, 39), ink); poly([(56, 37), (54, 43), (58, 43)], ink)
    else:
        for s in (-1, 1):
            y = 32+s*15; poly([(46, y), (66, y), (65, y-s*6), (56, 33), (47, y-s*6)], pen[5], pen[1]); rect((44, y-1, 68, y+1), steel[3], steel[0])
        poly([(49, 22), (63, 22), (56, 30)], am[2]); line((56, 29, 56, 40), am[3]); poly([(49, 45), (63, 45), (56, 41)], am[2])
    put(264+114*n, 164)


def insignia(i):
    # Six offset-print seals: thorn blossom, wisp, prism, trident, flame and eclipse.
    sheet(40, 40)
    ring(20, 20, 18, pen[3], 6, .7); ring(20, 20, 16, pen[2]); ring(20, 20, 14, pen[4], 8)
    for x, y in ((2, 20), (20, 2), (37, 20), (20, 37)): gem(x, y, 2, 3, pen)
    if i == 0:
        for k in range(6):
            def p(a, t): return 20+round(t*cos(k*pi/3+a)), 20+round(t*sin(k*pi/3+a))
            poly([p(-.35, 7), p(0, 14), p(.35, 7), p(.2, 3)], pen[4], pen[1]); line((p(0, 10), p(.2, 3)), pen[2])
        gem(20, 20, 5, 6, am)
    elif i == 1:
        poly([(20, 32), (13, 29), (10, 24), (12, 18), (16, 14), (14, 20), (19, 17),
              (22, 6), (26, 11), (25, 17), (30, 21), (29, 27), (25, 30)], pen[3], pen[0])
        poly([(20, 31), (14, 25), (18, 24), (22, 16), (22, 24), (26, 22), (25, 28)], pen[1]); star(20, 26, 4, am[4], page[7]); star(13, 11, 3, pen[2], pen[0])
    elif i == 2:
        for k in range(8):
            a = k*pi/4; line((20, 20, 20+round(14*cos(a)), 20+round(14*sin(a))), pen[1])
        poly([(8, 20), (20, 13), (32, 20), (20, 27)], pen[4], pen[0]); gem(20, 20, 7, 11, pen); gem(20, 20, 5, 7, am)
    elif i == 3:
        for x in (11, 20, 29):
            y = 6 if x == 20 else 11
            line((x, y, x, 21, 20, 27), pen[1], 2); gem(x, y+2, 3, 5, pen)
        line((20, 21, 20, 33), pen[0], 2); gem(20, 25, 4, 5, am)
        for y in (26, 29): line((9, y, 12, y+1, 15, y, 17, y+1), pen[2]); line((23, y, 26, y+1, 29, y, 31, y+1), pen[2])
    elif i == 4:
        poly([(20, 33), (11, 26), (10, 15), (16, 20), (14, 13), (20, 6), (19, 13), (25, 19), (29, 11), (30, 22), (25, 30)], pen[2], pen[0]); gem(20, 24, 7, 9, am); star(20, 24, 5, page[7], pen[5])
    else:
        oval((9, 9, 31, 31), pen[1], pen[0]); oval((13, 8, 31, 26), page[6], pen[3]); ring(20, 20, 13, pen[2], 3); star(23, 16, 8, am[2], am[4]); star(29, 23, 3, pen[0], pen[1])
    put(*[(298, 28), (338, 28), (378, 28), (420, 48), (462, 48), (448, 2)][i])


if __name__ == '__main__':
    binding(); furniture()
    for i in range(3): etching(i)
    for i in range(2): device(i)
    for i in range(6): insignia(i)
    # The colophon is a small winged lozenge rather than a full-page seal.
    sheet(108, 32)
    for k in range(3):
        x, y = 1+k*7, 4+k*6
        line((x, y, x+9, y+4, x+27, y+4, 51, 17), pen[1]); line((x+5, y+4, x+14, y+7, x+25, y+7), pen[3]); star(x+17, y+4, 2, pen[2], page[7])
    pair(im); ring(54, 16, 14, pen[2]); gem(54, 16, 8, 14, steel); gem(54, 16, 6, 12); star(54, 14, 5, am[4], page[7]); put(132, 204)
    ATLAS.save(DEST, optimize=True)
