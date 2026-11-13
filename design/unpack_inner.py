import json, gzip, base64

with open(r'f:\VidGrab\design\unpacked_frames\Detected_notification.html', 'r', encoding='utf-8') as f:
    content = f.read()

idx = content.find('<script type="__bundler/manifest">')
end_idx = content.find('</script>', idx)
manifest = json.loads(content[idx + len('<script type="__bundler/manifest">'):end_idx].strip())

template_idx = content.find('<script type="__bundler/template">')
end_t_idx = content.find('</script>', template_idx)
template = json.loads(content[template_idx + len('<script type="__bundler/template">'):end_t_idx].strip())

with open(r'f:\VidGrab\design\unpacked_frames\Detected_notification_template.html', 'w', encoding='utf-8') as f:
    f.write(template)

print('Wrote Detected_notification_template.html')
for k in manifest:
    raw = base64.b64decode(manifest[k]['data'])
    txt = gzip.decompress(raw).decode('utf-8', errors='ignore')
    with open(f'f:\\VidGrab\\design\\unpacked_frames\\notif_asset_{k}.txt', 'w', encoding='utf-8') as f:
        f.write(txt)
    print('Wrote asset', k)
