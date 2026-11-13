import json, gzip, base64

with open(r'f:\VidGrab\design\unpacked_frames\Detected_notification_quality_open.html', 'r', encoding='utf-8') as f:
    content = f.read()

template_idx = content.find('<script type="__bundler/template">')
end_t_idx = content.find('</script>', template_idx)
template = json.loads(content[template_idx + len('<script type="__bundler/template">'):end_t_idx].strip())

with open(r'f:\VidGrab\design\unpacked_frames\Detected_notification_quality_open_template.html', 'w', encoding='utf-8') as f:
    f.write(template)

print('Wrote Detected_notification_quality_open_template.html')
