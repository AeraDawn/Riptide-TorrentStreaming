#!/usr/bin/env python3
"""Adds one self-test log's numbers to docs/ai/selftest-metrics.csv (one row per film).

Usage: scripts/selftest-metrics.py LOG [--date YYYY-MM-DD] [--commit SHA] [--note TEXT]
LOG is a pastes.dev id/URL or a local file. A log already in the sheet is skipped.
"""
import argparse, csv, datetime, os, re, sys, urllib.request

SHEET = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs", "ai", "selftest-metrics.csv")
COLUMNS = ["date", "time", "build", "commit", "log", "film", "result", "peers", "peer_KBps", "peers_s",
           "start_s", "seek_s", "tv_convert_s", "cast_s", "cast_convert_s", "cast_seek_s",
           "find_s", "open_ready_s", "seek1_ready_s", "seek2_ready_s", "peak_MBps_30s", "note"]
# From the app log (the summary's step times include polling and 3 s of playing): finding the torrent,
# player open → first "state ready", each of the two seeks ("jump to") → "state ready", and the torrent's best
# download rate (heartbeats) in the 30 s after opening (P64: a cap on it made playback less smooth).
# Step name in the summary → column.
STEPS = {
    "Peers found": "peers_s", "Video loads and plays": "start_s", "Seeking": "seek_s",
    "TV conversion": "tv_convert_s", "Cast to a pretend AirPlay TV": "cast_s",
    "Cast converted, subtitles burned in": "cast_convert_s", "Seek while casting converted": "cast_seek_s",
}

def load(src):
    if os.path.exists(src):
        return open(src, encoding="utf-8").read(), os.path.basename(src)
    pid = src.rstrip("/").split("/")[-1]
    with urllib.request.urlopen("https://api.pastes.dev/" + pid, timeout=30) as r:
        return r.read().decode("utf-8", "replace"), pid

def parse(text):
    lines = text.splitlines()
    m = re.search(r"\(([\d-]+)\)", lines[0]) if lines else None
    build = "Beta " + m.group(1) if m else ""
    films, film = [], None
    for ln in lines[1:]:
        if ln.startswith("peers.log") or ln.startswith("----"):
            break
        if ln and not ln.startswith((" ", "PASS", "FAIL")):
            film = {"film": ln.split(",")[0].strip(), "result": "PASS"}
            films.append(film)
            continue
        if film is None:
            continue
        s = re.match(r"(PASS|FAIL)\s+(.+?) — (.*)$", ln.strip())
        if not s:
            continue
        ok, step, rest = s.groups()
        if ok == "FAIL":
            film["result"] = "FAIL: " + step
        col = STEPS.get(step)
        if col:
            sec = re.search(r"([\d.]+)s\)?$", rest)
            film[col] = sec.group(1) if ok == "PASS" and sec else "FAIL"
        if step == "Peers found" and ok == "PASS":
            p = re.search(r"(\d+) peers?, (\d+) KB/s", rest)
            if p:
                film["peers"], film["peer_KBps"] = p.groups()
    # The app log can hold earlier runs too: this run starts at the last heading of its first film.
    starts = re.findall(r"^(\d\d:\d\d):\d\d\.\d+ SELFTEST: " + re.escape(films[0]["film"]) if films else "$^", text, re.M)
    timings(text, films)
    return build, (starts[-1] if starts else ""), films

def secs(ts):
    h, m, x = ts.split(":")
    return int(h) * 3600 + int(m) * 60 + float(x)

def timings(text, films):
    names = {f["film"]: f for f in films}
    film = find = opened = jump = None
    seeks = 0
    for ln in text.splitlines():
        m = re.match(r"(\d\d:\d\d:\d\d\.\d+) (\w+): (.*)", ln)
        if not m:
            continue
        ts, tag, msg = secs(m.group(1)), m.group(2), m.group(3)
        if tag == "SELFTEST" and msg.split(",")[0].strip() in names:
            film = names[msg.split(",")[0].strip()]  # a later run of the same film overwrites an earlier one
            for c in ("find_s", "open_ready_s", "seek1_ready_s", "seek2_ready_s", "peak_MBps_30s"):
                film.pop(c, None)
            find = opened = jump = None; seeks = 0
            continue
        if film is None:
            continue
        if tag == "SELFTEST" and "Finding the torrent" in msg:
            find = ts
        elif tag == "SELFTEST" and "Torrent found" in msg and find is not None:
            film["find_s"] = f"{ts - find:.1f}"
        elif tag == "STREAM" and msg.startswith("seek to 0 ") and opened is None:
            opened = ts
        elif tag == "STREAM" and msg.startswith("jump to ") and seeks < 2 and "open_ready_s" in film:
            jump = ts; seeks += 1
        elif tag == "PLAYER" and msg.startswith("state ready"):
            if opened is not None and "open_ready_s" not in film:
                film["open_ready_s"] = f"{ts - opened:.1f}"
            elif jump is not None:
                film[f"seek{seeks}_ready_s"] = f"{ts - jump:.1f}"; jump = None
        elif tag == "HEARTBEAT" and " state=" in msg and opened is not None and ts - opened <= 30:
            d = re.search(r" down=(\d+)", msg)
            if d:
                film["peak_MBps_30s"] = f"{max(float(film.get('peak_MBps_30s') or 0), int(d.group(1)) / 1048576):.1f}"
        elif tag == "SELFTEST" and msg.startswith(("PASS   Seeking", "FAIL   Seeking")):
            seeks = 2

def main():
    a = argparse.ArgumentParser()
    a.add_argument("log"); a.add_argument("--date"); a.add_argument("--commit", default=""); a.add_argument("--note", default="")
    o = a.parse_args()
    text, log = load(o.log)
    build, time, films = parse(text)
    if not films:
        sys.exit("no films found in the summary")
    new = not os.path.exists(SHEET)
    if not new and any(r.get("log") == log for r in csv.DictReader(open(SHEET, encoding="utf-8"))):
        print(f"{log} is already in the sheet"); return
    with open(SHEET, "a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, COLUMNS)
        if new:
            w.writeheader()
        for fm in films:
            w.writerow({**{c: "" for c in COLUMNS}, **fm, "date": o.date or datetime.date.today().isoformat(),
                        "time": time, "build": build, "commit": o.commit[:7], "log": log, "note": o.note})
    for fm in films:
        print(log, build, fm["film"], fm["result"], "start", fm.get("start_s", "-"), "seek", fm.get("seek_s", "-"))

if __name__ == "__main__":
    main()
