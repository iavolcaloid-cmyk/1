"""Copy converted drawings into the app assets and write catalog.json.
Usage: python3 assemble.py OUT_DIR ASSETS_DIR [TEST_ID]"""
import json, shutil, sys
from pathlib import Path
out, assets = Path(sys.argv[1]), Path(sys.argv[2])
test = sys.argv[3] if len(sys.argv) > 3 else '01'
art = assets / 'art'
shutil.rmtree(art, ignore_errors=True)
items = []
for d in sorted(p for p in out.iterdir() if (p / 'stats.json').exists()):
    st = json.loads((d / 'stats.json').read_text())
    dst = art / st['id']
    dst.mkdir(parents=True)
    for f in ('art.bin', 'thumb.png', 'source.jpg'):
        shutil.copy(d / f, dst / f)
    items.append({'id': st['id'], 'title': f"Coloriage mystère {d.name}", 'width': st['width'], 'height': st['height'],
                  'colors': st['colors'], 'regions': st['regions']})
t = next(i for i in items if i['id'] == f'art-{test}')
items.insert(0, dict(t, id='test-avant-apres', dir=t['id'], title='Coloriage test', test=True))
(assets / 'catalog.json').write_text(json.dumps(items, ensure_ascii=False, indent=1))
print(len(items), 'entrées')
