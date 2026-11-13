import json

transcript_path = r'C:\Users\goluk\.gemini\antigravity\brain\9d99c9d6-54de-43ef-8786-cd7a02b8a2e0\.system_generated\logs\transcript_full.jsonl'
output_path = r'F:\VidGrab\VideoDownloader\VideoDownloader\myconversation.md'

with open(transcript_path, 'r', encoding='utf-8') as f:
    lines = f.readlines()

with open(output_path, 'w', encoding='utf-8') as out:
    out.write('# Conversation Export\n\n')
    for line in lines:
        if not line.strip(): continue
        try:
            data = json.loads(line)
            step_type = data.get('type', '')
            content = data.get('content', '')
            
            if step_type == 'USER_INPUT':
                out.write('## USER\n\n')
                if content: out.write(content.strip() + '\n\n')
            elif step_type == 'PLANNER_RESPONSE':
                out.write('## AGENT\n\n')
                if content: out.write(content.strip() + '\n\n')
            elif step_type == 'SYSTEM_MESSAGE':
                out.write('## SYSTEM\n\n')
                if content: out.write(content.strip() + '\n\n')
        except Exception as e:
            print('Error parsing a line:', e)
