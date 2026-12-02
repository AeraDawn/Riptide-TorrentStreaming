import json, urllib.request
qs = ["big buck bunny", "sintel", "tears of steel", "cosmos laundromat", "night of the living dead 1968", "nosferatu 1922", "charade 1963", "his girl friday 1940", "plan 9 from outer space", "elephants dream", "spring blender", "agent 327", "sprite fright", "the general 1926", "metropolis 1927", "a trip to the moon", "sherlock jr 1924", "the kid 1921"]
for q in qs:
    try:
        body = json.dumps({"search_type":"100%","search_field":"title","query":q,"order_by":"seeders","order_direction":"desc","size":6,"hide_unsafe":True,"hide_xxx":True}).encode()
        req = urllib.request.Request("https://api.knaben.org/v1", data=body, headers={"Content-Type":"application/json","User-Agent":"Mozilla/5.0"})
        r = json.load(urllib.request.urlopen(req, timeout=40))
        print(f"## {q}")
        for h in r.get("hits", []):
            print(f"   S{h.get('seeders')} P{h.get('peers')} {int(h.get('bytes') or 0)//1048576}MB {h.get('hash')} | {h.get('title')} | {h.get('tracker')}")
    except Exception as e:
        print(f"## {q} failed {e}")
