import json, re, sys
tu_re=re.compile(r'"@tuid":\s*"([^"]+)"')
lang_re=re.compile(r'"@xml:lang":\s*"([^"]+)"')
seg_re=re.compile(r'"seg":\s*(.*?)(,?)\s*$')
out={}
cur=None; lang=None
n=0
with open('_data/localization.json', encoding='utf-8') as f:
    for line in f:
        s=line.strip()
        if s.startswith('"@tuid"'):
            m=tu_re.search(s)
            if m: cur=m.group(1)
            lang=None
            continue
        if s.startswith('"@xml:lang"'):
            m=lang_re.search(s)
            lang=m.group(1) if m else None
            continue
        if s.startswith('"seg"') and cur and lang in ('EN-US','ES-ES'):
            m=seg_re.search(line.rstrip('\n'))
            if not m: continue
            raw=m.group(1)
            if raw.endswith(','): raw=raw[:-1]
            try: val=json.loads(raw)
            except Exception as e:
                print("parse fail", cur, lang, raw[:60], e, file=sys.stderr); continue
            d=out.setdefault(cur,{})
            if lang=='EN-US': d['en']=val
            else: d['es']=val
print("keys:", len(out), file=sys.stderr)
items={k:v for k,v in out.items() if k.startswith('@ITEMS_')}
print("ITEMS keys:", len(items), file=sys.stderr)
names={k[7:]:v for k,v in items.items() if not k.endswith('_DESC')}
print("names:", len(names), file=sys.stderr)
json.dump(names, open('_scratch_cat2/loc_names.json','w'), ensure_ascii=False)
