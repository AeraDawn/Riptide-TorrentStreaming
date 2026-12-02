import hashlib, json, urllib.request
def bdec(b, i=0):
    c = b[i:i+1]
    if c == b'i':
        e = b.index(b'e', i); return int(b[i+1:e]), e+1
    if c == b'l':
        i += 1; out = []
        while b[i:i+1] != b'e':
            v, i = bdec(b, i); out.append(v)
        return out, i+1
    if c == b'd':
        i += 1; out = {}; spans = {}
        while b[i:i+1] != b'e':
            k, i = bdec(b, i); s = i; v, i = bdec(b, i); out[k] = v; spans[k] = (s, i)
        out[b'__spans'] = spans
        return out, i+1
    col = b.index(b':', i); n = int(b[i:col]); return b[col+1:col+1+n], col+1+n
q = "https://archive.org/advancedsearch.php?q=(title:(big%20buck%20bunny)%20OR%20title:(sintel)%20OR%20title:(tears%20of%20steel)%20OR%20title:(elephants%20dream)%20OR%20title:(cosmos%20laundromat)%20OR%20title:(spring%20blender))%20AND%20mediatype:movies&fl[]=identifier&sort[]=downloads%20desc&rows=40&output=json"
ids = [d['identifier'] for d in json.load(urllib.request.urlopen(q, timeout=60))['response']['docs']]
for ident in ids:
    try:
        m = json.load(urllib.request.urlopen(f"https://archive.org/metadata/{ident}", timeout=60))
        md = m.get('metadata', {})
        t = urllib.request.urlopen(f"https://archive.org/download/{ident}/{ident}_archive.torrent", timeout=60).read()
        d, _ = bdec(t)
        s, e = d[b'__spans'][b'info']
        ih = hashlib.sha1(t[s:e]).hexdigest()
        info = d[b'info']
        files = [(b'/'.join(f[b'path']).decode('utf-8','replace'), f[b'length']) for f in info.get(b'files', [])]
        vids = [(p, l) for p, l in files if p.lower().rsplit('.',1)[-1] in ('mp4','mkv','webm','avi','mov','ogv','m4v')]
        subs = [p for p, l in files if p.lower().rsplit('.',1)[-1] in ('srt','vtt','ass')]
        dims = {f.get('name'): f"{f.get('width','?')}x{f.get('height','?')}" for f in m.get('files', []) if f.get('width')}
        print(f"== {ident} | dl={m.get('item',{}).get('downloads','')} | lic={md.get('licenseurl','')} | infohash={ih} | piece={info.get(b'piece length')} | total={sum(l for _,l in files)//1048576}MB | title={md.get('title')}")
        for p, l in sorted(vids, key=lambda x: -x[1])[:6]: print(f"   video {l//1048576}MB {dims.get(p,'')} {p}")
        for p in subs[:6]: print(f"   sub {p}")
    except Exception as ex:
        print(f"== {ident} failed: {ex}")
