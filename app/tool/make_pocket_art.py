#!/usr/bin/env python3
"""Build Pocket's Umi assets from an unmodified dsh-furry-partner checkout.

    python3 -m pip install Pillow==13.0.0
    python3 tool/make_pocket_art.py /path/to/dsh-furry-partner

Source revision cdf028eb10e180503c4f75e281a40f1cbdbe4e32. Only the catalog
and referenced assets/animated/hires files are needed. Artwork: all rights
reserved, see THIRD_PARTY_NOTICES.md. No network access at build or runtime.
"""
import base64
import hashlib
import json
from pathlib import Path
import sys

from PIL import Image, ImageChops, ImageColor, ImageDraw, ImageFilter

APP = Path(__file__).resolve().parents[1]
RES = APP / 'android/app/src/main/res'
OUT = APP / 'assets/pocket'
BRAND = APP / 'assets/brand'
LANCZOS = Image.Resampling.LANCZOS
THEMES = {
    'mist': ('#A6E6FF', '#4380EA', 'idle'),
    'night': ('#43558E', '#10132F', 'rest'),
    'frost': ('#FFFFFF', '#BCDEF8', 'joy'),
    'ink': ('#333948', '#0D1019', 'mono'),
}


class Source:
    def __init__(self, root):
        self.directory = root / 'assets/animated'
        catalog = (self.directory / 'catalog.json').read_bytes()
        if hashlib.sha256(catalog).hexdigest() != 'a26b0d2c32df85196a5b77744b882409fc7ad8f9350f81be2c0e3220336e64c7':
            raise ValueError('Unexpected catalog. Check the source revision.')
        self.clips = json.loads(catalog)['clips']

    def frame(self, name, index=0):
        clip = self.clips[name]
        frame = clip['hires']['frames'][index]
        path = self.directory / 'hires' / name / frame['file']
        if not clip['qa']['accepted'] or hashlib.sha256(path.read_bytes()).hexdigest() != frame['webpSha256']:
            raise ValueError(f'Unverified source: {path}')
        image = Image.open(path).convert('RGBA')
        # Clear near-transparent compression fringe before resampling.
        image.putalpha(image.getchannel('A').point(lambda a: 0 if a < 7 else a))
        return image


def resize(image, size):
    return image.resize((size, size), LANCZOS)


def cut(image, radius):
    mask = Image.new('L', image.size)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, image.width - 1, image.height - 1), radius, fill=255)
    image.putalpha(ImageChops.multiply(mask, image.getchannel('A')))
    return image


def outline(image, width, color='#F1FAFF'):
    layer = Image.new('RGBA', image.size, color)
    layer.putalpha(image.getchannel('A').filter(ImageFilter.MaxFilter(width * 2 + 1)))
    return Image.alpha_composite(layer, image)


def portrait(source, pose, index=0):
    image = source.frame(pose, index)
    # Align on the hood and scarf instead of the transparent export canvas.
    left, top, right, _ = image.getchannel('A').point(lambda a: 255 if a > 110 else 0).getbbox()
    cx = (left + right) // 2
    if pose == 'wait':
        cx = 441  # omit the detached question mark at the right edge
        image = image.crop((0, 0, 680, image.height))
    return image.crop((cx - 252, top - 44, cx + 252, top + 460))


def gradient(start, end):
    # Visible center of the adaptive 108 grid. Match Android's vector stops.
    a, b = ImageColor.getrgb(start), ImageColor.getrgb(end)
    ramp = Image.new('L', (288, 288))
    ramp.putdata([round(255 * max(0, min(1, ((x/4 - 6)*60 + y/4*72) / (60**2 + 72**2))))
                  for y in range(288) for x in range(288)])
    return Image.composite(Image.new('RGBA', ramp.size, b), Image.new('RGBA', ramp.size, a), ramp)


# Simplified from idle/000's folded ear, hood, fringe, eyes and neckerchief.
# A white silhouette alone loses the entire face at notification sizes.
MASK = [
    [(7,18),(16,9),(27,14),(35,13),(50,6),(53,10),(52,22),(50,26),(58,41),(57,44),
     (50,48),(47,46),(53,41),(46,29),(34,19),(28,19),(19,26),(11,41),(17,46),(14,48),
     (6,43),(5,40),(13,26),(11,20),(7,20)],
    [(15,37),(22,31),(25,26),(29,33),(30,23),(35,24),(42,30),(48,36),(45,38),(49,42),
     (41,46),(32,48),(23,46),(15,42),(18,39)],
    [(16,49),(32,53),(48,49),(50,52),(44,57),(32,61),(20,57),(14,52)],
]
EYES = [[(x-3,36),(x-1,34),(x+2,34),(x+3,37),(x+2,41),(x-2,41)] for x in (24,40)]


def mono():
    image = Image.new('RGBA', (512, 512))
    draw = ImageDraw.Draw(image)
    for points in MASK + EYES:
        draw.polygon([(8*x, 8*y) for x, y in points], fill='#F5F7FB' if points in MASK else (0, 0, 0, 0))
    return image


def masks():
    path = ''.join('M' + 'L'.join(f'{x},{y}' for x, y in p) + 'Z' for p in MASK + EYES)
    (BRAND / 'glyph-mono.svg').write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">\n'
        f'  <path fill="#F5F7FB" fill-rule="evenodd" d="{path}"/>\n</svg>\n')
    for name, dp, edge in [('ic_launcher_monochrome', 108, 108), ('ic_stat_dsh', 24, 64)]:
        offset = (edge - 64) // 2
        (RES / 'drawable' / f'{name}.xml').write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{dp}dp" android:height="{dp}dp" android:viewportWidth="{edge}" android:viewportHeight="{edge}">
    <group android:translateX="{offset}" android:translateY="{offset}">
        <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{path}" />
    </group>
</vector>
''')


def launcher(source):
    masks()
    for theme, (a, b, pose) in THEMES.items():
        name = 'ic_launcher' + ('' if theme == 'mist' else '_' + theme)
        (RES / 'drawable' / f'{name}_background.xml').write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr name="android:fillColor">
            <gradient android:startX="24" android:startY="18" android:endX="84" android:endY="90">
                <item android:offset="0" android:color="#FF{a[1:]}" />
                <item android:offset="1" android:color="#FF{b[1:]}" />
            </gradient>
        </aapt:attr>
    </path>
</vector>
''')
        layer = Image.new('RGBA', (432, 432))
        if pose == 'mono':
            layer.alpha_composite(resize(mono(), 256), (88, 88))
            resize(mono(), 192).save(OUT / 'umi-mono.png')
        else:
            # Keep ear tips inside a circular launcher mask. The shoulders
            # extend below the visible tile to leave room for icon parallax.
            body = source.frame(pose)
            y = 59 if pose == 'idle' else 149 if pose == 'rest' else 147
            x = 320 if pose == 'idle' else 448
            face = resize(body.crop((x - 260, y - 12, x + 260, y + 508)), 270)
            layer.alpha_composite(outline(face, 3 if theme != 'frost' else 1), (81, 112))
            if theme == 'night':
                draw = ImageDraw.Draw(layer)
                for cx, cy, r in [(113, 207, 11), (327, 228, 7), (225, 114, 8)]:
                    draw.polygon([(cx,cy-r),(cx+3,cy-3),(cx+r,cy),(cx+3,cy+3),
                                  (cx,cy+r),(cx-3,cy+3),(cx-r,cy),(cx-3,cy-3)], '#FFF1BD')
        fg = layer.crop((72, 72, 360, 360))
        fg.save(OUT / f'umi-{theme}.png', optimize=True)
        tile = Image.alpha_composite(gradient(a, b), fg)
        square, circle = cut(tile.copy(), 68), cut(tile.copy(), 144)
        for density, factor in {'mdpi':1, 'hdpi':1.5, 'xhdpi':2, 'xxhdpi':3, 'xxxhdpi':4}.items():
            folder = RES / f'mipmap-{density}'
            resize(layer, int(108*factor)).save(folder / f'{name}_foreground.png', optimize=True)
            resize(square, int(48*factor)).save(folder / f'{name}.png', optimize=True)
            resize(circle, int(48*factor)).save(folder / f'{name}_round.png', optimize=True)
        if theme == 'mist':
            square.save(OUT / 'umi-tile.png', optimize=True)
            data = base64.b64encode((OUT / 'umi-tile.png').read_bytes()).decode()
            (BRAND / 'tile.svg').write_text('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 288 288">\n'
                                           f'<image width="288" height="288" href="data:image/png;base64,{data}"/>\n</svg>\n')


def status(source):
    for pose, index in [('idle',0), ('work',40), ('think',50), ('wait',0), ('joy',0), ('sad',0), ('listen',0)]:
        face = outline(cut(portrait(source, pose, index), 252), 6)
        resize(face, 144).save(RES / 'drawable-nodpi' / f'umi_{pose}.png', optimize=True)
        if pose == 'idle':
            resize(face, 256).save(OUT / 'umi.png', optimize=True)
    for pose, name, size in [('joy','star',576), ('listen','month',720)]:
        art = source.frame(pose).crop((112, 62, 784, 734))
        draw = ImageDraw.Draw(art)
        for x, y, r in [(93,238,42), (569,140,26), (591,224,14)]:
            draw.polygon([(x,y-r),(x+r//4,y-r//4),(x+r,y),(x+r//4,y+r//4),
                          (x,y+r),(x-r//4,y+r//4),(x-r,y),(x-r//4,y-r//4)], '#FFC355')
        resize(outline(art, 4), size).save(OUT / f'{name}.png', optimize=True)


def activity(source):
    # Fixed clip-wide crops keep the paws anchored. Sample each original loop
    # at ~10 fps; the Flutter painter interpolates adjacent frames.
    levels = []
    w, h, columns = 100, 80, 8
    for level, (pose, frames, box) in enumerate([
        ('idle', 1, None), ('think', 44, (133, 0, 753, 620)),
        ('search', 48, (0, 5, 640, 645)), ('work', 66, (13, 24, 627, 638)),
    ], 1):
        clip = source.clips[pose]
        sheet = Image.new('RGBA', (w*min(columns, frames), h*((frames + columns-1)//columns)))
        for i in range(frames):
            index = round(i * clip['frameCount'] / frames)
            if box is None:
                sprite = resize(Image.open(OUT / 'umi.png'), 76)
            else:
                sprite = outline(resize(source.frame(pose, index).crop(box), 76), 1)
            sheet.alpha_composite(sprite, (w*(i % columns) + 12, h*(i//columns) + 2))
        name = f'activity_{level}.png'
        sheet.save(OUT / name, optimize=True)
        levels.append(dict(level=level, image=name, frames=frames, frameMs=round(clip['periodMs']/frames) if frames > 1 else 0))
    manifest = dict(frameWidth=w, frameHeight=h, columns=columns, levels=levels)
    (OUT / 'activity.json').write_text(json.dumps(manifest, indent=2) + '\n')


if __name__ == '__main__':
    source = Source(Path(sys.argv[1]))
    launcher(source)
    status(source)
    activity(source)
