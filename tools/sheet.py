"""Contact sheet of check images: python3 sheet.py OUT.png DIR1 DIR2 ..."""
import sys
from PIL import Image, ImageDraw
rows = []
for d in sys.argv[2:]:
    im = Image.open(f'{d}/check.png')
    s = 900 / im.width
    im = im.resize((900, round(im.height * s)))
    lab = Image.new('RGB', (900, im.height + 18), 'white')
    lab.paste(im, (0, 18))
    ImageDraw.Draw(lab).text((4, 2), d.rstrip('/').split('/')[-1], fill='black')
    rows.append(lab)
H = sum(r.height for r in rows)
sheet = Image.new('RGB', (900, H), 'white')
y = 0
for r in rows:
    sheet.paste(r, (0, y)); y += r.height
sheet.save(sys.argv[1])
