import json
import gzip
import base64
import re

with open(r'f:\VidGrab\design\design.html', 'r', encoding='utf-8') as f:
    content = f.read()

idx = content.find('<script type="__bundler/manifest">')
if idx != -1:
    end_idx = content.find('</script>', idx)
    json_str = content[idx + len('<script type="__bundler/manifest">'):end_idx].strip()
    manifest = json.loads(json_str)
    for page_id, name in [
        ('178c8111-54d5-41dd-84e6-db7fb952723d', 'Detected_notification'),
        ('0c699a0c-ad37-48d4-ac59-6a5c34b50ed4', 'Detected_notification_quality_open')
    ]:
        if page_id in manifest:
            raw = base64.b64decode(manifest[page_id]['data'])
            html = gzip.decompress(raw).decode('utf-8')
            out_path = f'f:\\VidGrab\\design\\unpacked_frames\\{name}.html'
            with open(out_path, 'w', encoding='utf-8') as out:
                out.write(html)
            print(f'Saved {out_path}')
else:
    print('Manifest script tag not found')
