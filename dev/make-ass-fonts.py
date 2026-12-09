#!/usr/bin/env python3
"""A short MKV with styled ASS subtitles and the fonts they use packed in, like an anime fansub release, to check that
players draw them with the file's fonts: ./make-ass-fonts.py [out.mkv] (default: data/media/Home videos/).

The fonts are installed ones (Liberation, Ubuntu) renamed so no machine has them: "Seedy Opening" (regular + bold
files), and a collection (.ttc) holding "Seedy Signs" (also named シーディー看板 in Japanese) and "Seedy Signs Alt".
Every line says which font it should show in."""

import os
import struct
import subprocess
import sys
import tempfile

FONTS = '/usr/share/fonts/truetype'
HERE = os.path.dirname(os.path.abspath(__file__))


def tables(data, at=0):
    n = struct.unpack_from('>H', data, at + 4)[0]
    out = {}
    for i in range(n):
        tag, _, off, length = struct.unpack_from('>4sIII', data, at + 12 + i * 16)
        out[tag] = data[off:off + length]
    return out


def name_table(family, style, weight_name, extra=()):
    full = family if style == 'Regular' else f'{family} {style}'
    ps = family.replace(' ', '') + '-' + style.replace(' ', '')
    recs = [(1, family), (2, weight_name), (4, full), (6, ps)]
    rows = [(0x409, i, s) for i, s in recs] + list(extra)
    rows.sort(key=lambda r: (r[0], r[1]))
    strings = b''
    head = b''
    for lang, nid, s in rows:
        b = s.encode('utf-16-be')
        head += struct.pack('>HHHHHH', 3, 1, lang, nid, len(b), len(strings))
        strings += b
    return struct.pack('>HHH', 0, len(rows), 6 + len(head)) + head + strings


def checksum(b):
    b += b'\0' * (-len(b) % 4)
    return sum(struct.unpack(f'>{len(b) // 4}I', b)) & 0xFFFFFFFF


def sfnt(tbls):
    """Table bytes for one font file: (directory, tables) with offsets relative to where the font starts."""
    tags = sorted(tbls)
    n = len(tags)
    es = max(i for i in range(8) if 2 ** i <= n)
    dirlen = 12 + n * 16
    body = b''
    recs = b''
    for t in tags:
        d = tbls[t]
        recs += struct.pack('>4sIII', t, checksum(d), dirlen + len(body), len(d))
        body += d + b'\0' * (-len(d) % 4)
    return struct.pack('>IHHHH', 0x10000, n, 2 ** es * 16, es, n * 16 - 2 ** es * 16) + recs, body


def renamed(src, family, style, weight_name, extra=()):
    with open(src, 'rb') as f:
        t = tables(f.read())
    t[b'name'] = name_table(family, style, weight_name, extra)
    head = bytearray(t[b'head'])
    head[8:12] = b'\0\0\0\0'
    t[b'head'] = bytes(head)
    return t


def ttf(tbls):
    d, body = sfnt(tbls)
    data = bytearray(d + body)
    adj = (0xB1B0AFBA - checksum(bytes(data))) & 0xFFFFFFFF
    off = struct.unpack_from('>I', data, 12 + sorted(tbls).index(b'head') * 16 + 8)[0]
    struct.pack_into('>I', data, off + 8, adj)
    return bytes(data)


def ttc(fonts):
    header = 12 + 4 * len(fonts)
    parts = []
    pos = header
    for tbls in fonts:
        d, body = sfnt(tbls)
        # Offsets in a collection count from the start of the file.
        d = bytearray(d)
        for i in range(len(tbls)):
            rec = 12 + i * 16
            struct.pack_into('>I', d, rec + 8, struct.unpack_from('>I', d, rec + 8)[0] + pos)
        parts.append((pos, bytes(d) + body))
        pos += len(d) + len(body)
    out = struct.pack('>4sII', b'ttcf', 0x10000, len(fonts)) + b''.join(struct.pack('>I', p) for p, _ in parts)
    return out + b''.join(b for _, b in parts)


ASS = r"""[Script Info]
Title: Seedy packed fonts test
ScriptType: v4.00+
PlayResX: 1280
PlayResY: 720
WrapStyle: 0
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Arial,44,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,2.5,1,2,40,40,36,1
Style: OP,Seedy Opening,56,&H00F0E0FF,&H000000FF,&H00602040,&H80000000,0,0,0,0,100,100,0,0,1,3,0,8,40,40,40,1
Style: Sign,シーディー看板,48,&H0020D0FF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,5,40,40,40,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
Dialogue: 0,0:00:00.00,0:00:40.00,OP,,0,0,0,,Seedy Opening (serif) — {\b1}its bold file{\b0} — regular again
Dialogue: 0,0:00:00.00,0:00:40.00,Default,,0,0,0,,{\pos(640,250)}Arial style, then {\fnSeedy Opening}an inline switch to Seedy Opening
Dialogue: 0,0:00:00.00,0:00:40.00,Sign,,0,0,0,,{\pos(640,360)}Japanese name → Seedy Signs (mono, from a .ttc)
Dialogue: 0,0:00:00.00,0:00:40.00,Sign,,0,0,0,,{\pos(640,450)\fnSeedy Signs Alt}Second font of the .ttc (Ubuntu bold look)
Dialogue: 0,0:00:00.00,0:00:40.00,Default,,0,0,0,,Plain dialogue in Arial (not packed: system or app font)
"""


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, 'data/media/Home videos/Packed fonts test/Packed fonts test.mkv')
    os.makedirs(os.path.dirname(out), exist_ok=True)
    jp = 'シーディー看板'
    with tempfile.TemporaryDirectory() as tmp:
        files = {
            'SeedyOpening-Regular.ttf': ttf(renamed(f'{FONTS}/liberation/LiberationSerif-Regular.ttf', 'Seedy Opening', 'Regular', 'Regular')),
            'SeedyOpening-Bold.ttf': ttf(renamed(f'{FONTS}/liberation/LiberationSerif-Bold.ttf', 'Seedy Opening', 'Bold', 'Bold')),
            'seedy-signs.ttc': ttc([
                renamed(f'{FONTS}/ubuntu/UbuntuMono-R.ttf', 'Seedy Signs', 'Regular', 'Regular', [(0x411, 1, jp), (0x411, 4, jp)]),
                renamed(f'{FONTS}/ubuntu/Ubuntu-B.ttf', 'Seedy Signs Alt', 'Regular', 'Regular'),
            ]),
        }
        for name, data in files.items():
            with open(os.path.join(tmp, name), 'wb') as f:
                f.write(data)
        subs = os.path.join(tmp, 'subs.ass')
        with open(subs, 'w', encoding='utf-8') as f:
            f.write(ASS)
        cmd = ['ffmpeg', '-v', 'error', '-y',
               '-f', 'lavfi', '-i', 'testsrc2=size=1280x720:rate=24:duration=40',
               '-f', 'lavfi', '-i', 'sine=frequency=440:duration=40',
               '-i', subs, '-map', '0', '-map', '1', '-map', '2',
               '-c:v', 'libx264', '-preset', 'veryfast', '-pix_fmt', 'yuv420p', '-c:a', 'aac', '-c:s', 'ass',
               '-metadata:s:s:0', 'language=eng', '-metadata:s:s:0', 'title=Styled']
        for i, name in enumerate(files):
            cmd += ['-attach', os.path.join(tmp, name), f'-metadata:s:t:{i}', 'mimetype=application/x-truetype-font']
        subprocess.run(cmd + [out], check=True)
    print(out)


if __name__ == '__main__':
    main()
