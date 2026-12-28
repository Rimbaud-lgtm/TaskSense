import hashlib,json
from pathlib import Path
root=Path(__file__).resolve().parents[1]
fixtures=root/'tests/fixtures/ocr-phase6'
manifest=json.loads((fixtures/'manifest.json').read_text())
assert hashlib.sha256((fixtures/'labels.json').read_bytes()).hexdigest()==manifest['labelsSha256']
for path,expected in manifest['engine'].items():
    assert hashlib.sha256((root/path).read_bytes().replace(b'\r\n',b'\n')).hexdigest()==expected,path
rows=json.loads((fixtures/'labels.json').read_text(encoding='utf-8'))
assert len(rows)==60
for row in rows:
    assert hashlib.sha256((fixtures/row['file']).read_bytes()).hexdigest()==row['sha256'],row['id']
assert (root/'THIRD_PARTY_NOTICES.md').read_text(encoding='utf-8')==(root/'app/src/main/assets/legal/THIRD_PARTY_NOTICES.md').read_text(encoding='utf-8')
print('PASS: image fixtures and bundled notices')
