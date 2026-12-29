"""Cuts the sheets into pictures, and stops if one is empty."""
import json, os, sys
from PIL import Image
out, colour = sys.argv[1:]
total, look = 0, Image.new('RGB', (1920, 960), '#8b8f98')
for k in range(48):
    n = k % 12; x, y = n % 4 * 480, n // 4 * 480
    i = Image.open(f'sheet{k // 12}.png').convert('RGBA').crop((x, y, x + 480, y + 480)); b = i.getbbox()
    if not b or b[2] - b[0] < 150 or b[0] == 0 or b[1] == 0 or b[2] == 480 or b[3] == 480: sys.exit(f'{colour} {k}: empty or cut off, {b}')
    f = f'{out}/{k:02d}.webp'; i.save(f, quality=76, method=6); total += os.path.getsize(f)
    if k % 6 == 0: look.paste(i, (k // 6 % 4 * 480, k // 24 * 480), i)
look.save(f'look-{colour}.png'); print(colour, total // 1024, 'KB')
if colour == 'black':
    # Where the green light is in each picture, from 0 to 1, and whether it can be seen from that side.
    lamps = [p for q in range(4) for p in json.load(open(f'lamp{q}.json'))]; assert len(lamps) == 48
    open('out/lamp.csv', 'w').write('\n'.join(f'{x},{y},{s}' for x, y, s in lamps) + '\n')
