"""Render the original Pocket island marks. Requires Pillow; no runtime blur or animation."""
from math import cos, sin, pi, exp
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

OUT = Path(__file__).resolve().parents[1] / 'android/app/src/main/res/drawable-nodpi'
S = 12
SIZE = 24 * S


def circle(x, y, radius, value=255):
    draw.ellipse(tuple(round(n*S) for n in (x-radius, y-radius, x+radius, y+radius)), fill=value)


def stroke(w, *points):
    draw.line([(round(x*S), round(y*S)) for x, y in points], fill=255, width=round(w*S), joint='curve')
    for x, y in points:
        circle(x, y, w/2)


def polygon(*points):
    draw.polygon([(round(x*S), round(y*S)) for x, y in points], fill=255)


def ring(x, y, radius, w):
    circle(x, y, radius+w/2)
    circle(x, y, radius-w/2, 0)


def spark(x, y, radius):
    polygon(*[(x+radius*cos(t)**3, y+radius*sin(t)**3) for t in (n*pi/48 for n in range(96))])
    for dx, dy in ((0, 1), (1, 0)):
        stroke(radius*.20, (x-dx*radius*.85, y-dy*radius*.85), (x+dx*radius*.85, y+dy*radius*.85))


def render(name, top, bottom):
    global draw
    mask = Image.new('L', (SIZE, SIZE))
    draw = ImageDraw.Draw(mask)
    if name == 'think':
        spark(10, 13.6, 9.7)
        spark(18.6, 5.6, 4.4)
    elif name == 'work':
        points = [(13.8, 2.4), (4.8, 13.1), (11, 13.1), (9.7, 21.5), (19.6, 10), (13, 10)]
        polygon(*points)
        stroke(1.7, *points, points[0])
    elif name == 'search':
        ring(10, 10, 6.6, 3.6)
        stroke(4.0, (15.2, 15.2), (20.4, 20.4))
    elif name == 'shell':
        stroke(3.6, (3.5, 5.3), (10.6, 12), (3.5, 18.7))
        stroke(3.4, (13.4, 18.7), (20.6, 18.7))
    elif name == 'edit':
        stroke(5.7, (6, 16.5), (16.1, 6.4))
        stroke(5.6, (19.2, 3.3), (19.4, 3.1))
        polygon((2.2, 20.3), (3.5, 14.7), (7.9, 19))
        stroke(2.7, (12.8, 20.2), (20.8, 20.2))
    elif name == 'team':
        stroke(2.5, (5, 17), (12, 5.6), (19, 17), (5, 17))
        for x, y in ((5, 17), (12, 5.6), (19, 17)):
            circle(x, y, 3.9)
    elif name == 'compact':
        stroke(3.6, (4.2, 3.9), (12, 9.4), (19.8, 3.9))
        stroke(3.6, (4.2, 20.1), (12, 14.6), (19.8, 20.1))
    elif name == 'retry':
        stroke(3.4, *((12+7.9*cos(t), 12+7.9*sin(t)) for t in (n*pi/90 for n in range(12, 155))))
        stroke(3.1, (13.3, 8.3), (20, 8.3), (20, 2.5))
    elif name == 'wait':
        ring(12, 12, 9.1, 3.0)
        stroke(2.6, (12, 7.1), (12, 12.3), (15.4, 14.3))
    elif name == 'pause':
        for x in (7.5, 16.5):
            stroke(5.1, (x, 5.5), (x, 18.5))
    elif name == 'phone':
        draw.rounded_rectangle((4*S, 1.5*S, 20*S, 22.5*S), radius=4*S, outline=255, width=round(2.9*S))
        stroke(2.1, (10, 16.7), (14, 16.7))
    elif name == 'reply':
        for x, y in ((4, 3), (9.3, 6), (14.7, 8.6), (20, 4)):
            stroke(3.5, (x, 12-y), (x, 12+y))
    elif name == 'plan':
        for y, w in ((5, 20.6), (12, 20.6), (19, 15)):
            circle(4, y, 1.9)
            stroke(3.3, (10, y), (w, y))
    elif name == 'stop':
        draw.rounded_rectangle((4*S, 4*S, 20*S, 20*S), radius=4*S, fill=255)
    elif name == 'done':
        stroke(4.5, (3.7, 12.7), (9.2, 18.3), (20.4, 6.4))
    elif name == 'failed':
        stroke(4.3, (5.3, 5.3), (18.7, 18.7))
        stroke(4.3, (18.7, 5.3), (5.3, 18.7))
    else:
        raise ValueError(name)

    # Refract a cool edge light, a diagonal softbox and a lower caustic through
    # the glyph itself. Keep the silhouette opaque enough at status-bar scale.
    smooth = mask.filter(ImageFilter.GaussianBlur(S*.68)).load()
    rim = mask.filter(ImageFilter.GaussianBlur(S*.16)).load()
    result = Image.new('RGBA', mask.size)
    pixels, alpha = result.load(), mask.load()
    for j in range(2, SIZE-2):
        for i in range(2, SIZE-2):
            if not alpha[i, j]:
                continue
            x, y = i/SIZE, j/SIZE
            d = (smooth[i+2, j]-smooth[i-2, j]+smooth[i, j+2]-smooth[i, j-2])/52
            edge = max(0, (255-rim[i, j])/136)
            v = min(1., max(0., y*1.12 + .32*x - .22))
            band = exp(-((y+.36*x-.48)/.074)**2)
            light = min(.98, edge*.87 + max(0,d)*.72 + band*.38 + .24*exp(-((y-.82)/.1)**2))
            body = .98 - .29*max(0, -d) - .15*exp(-((y+.36*x-.62)/.105)**2)
            rgb = [round(255*light+(1-light)*body*((1-v)*a+v*b)) for a,b in zip(top,bottom)]
            pixels[i,j] = (*rgb, round(222+33*light))
    result.resize((120,120), Image.Resampling.LANCZOS).save(OUT/f'island_{name}.png')


if __name__ == '__main__':
    for names, start, end in [
        ('think compact team', (236,213,255), (139,99,255)),
        ('work shell plan phone', (152,255,253), (25,148,255)),
        ('search reply edit', (166,247,255), (72,128,255)),
        ('wait pause retry stop', (255,242,159), (255,143,29)),
        ('done', (150,255,229), (0,210,142)),
        ('failed', (255,195,195), (255,52,91)),
    ]:
        for key in names.split():
            render(key, start, end)
