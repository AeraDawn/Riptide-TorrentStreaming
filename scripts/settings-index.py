#!/usr/bin/env python3
"""Builds shared/.../ui/SettingsIndex.kt, what the Settings search looks through.

Reads the settings pages (shared/.../ui/*.kt): every Toggle, Steps, Group, Label, NavRow, Field and
KeyField with a written title, under the submenus (Sub) it sits in, following calls into other
settings functions. Run it after adding or renaming a setting (scripts/check.sh warns when it's stale).
  scripts/settings-index.py          write the file
  scripts/settings-index.py --check  exit 1 if the file is out of date
"""
import os
import re
import sys

ROOT = os.path.join(os.path.dirname(__file__), "..")
UI = os.path.join(ROOT, "shared/src/main/kotlin/io/github/aeradawn/riptide/ui")
OUT = os.path.join(UI, "SettingsIndex.kt")

# Pages on the Settings home screen and the function that draws each.
PAGES = [
    ("appearance", "AppearanceSettings"), ("player", "PlayerSettings"), ("torrent", "TorrentSettings"),
    ("network", "NetworkSettings"), ("storage", "StorageSettings"), ("advanced", "AdvancedSettings"),
]
CONTROL = re.compile(r'\b(Toggle|Steps|Group|Label|NavRow|Field|KeyField)\(\s*(?:label\s*=\s*|title\s*=\s*)?"((?:[^"\\]|\\.)*)"(?:\s*,\s*"((?:[^"\\]|\\.)*)")?')
SUB = re.compile(r'\bSub\(\s*d\s*,\s*(?:"((?:[^"\\]|\\.)*)"|(\w+))')
FUN = re.compile(r'\bfun\s+(\w+)\s*\(')
CALL = re.compile(r'\b([A-Z]\w*)\(')


def lex(text):
    """Per character: True where it's plain code (not in a string, template or comment)."""
    code = [False] * len(text)
    stack = ["code"]  # "code", "str", "raw", ("tpl", depth)
    i = 0
    while i < len(text):
        c = text[i]
        top = stack[-1]
        if top in ("str", "raw"):
            if text.startswith("${", i):
                stack.append(["tpl", 0]); i += 2; continue
            if top == "str" and c == "\\":
                i += 2; continue
            if top == "raw" and text.startswith('"""', i):
                stack.pop(); i += 3; continue
            if top == "str" and c == '"':
                stack.pop()
            i += 1; continue
        # code or template code
        if text.startswith("//", i):
            j = text.find("\n", i); i = len(text) if j < 0 else j; continue
        if text.startswith("/*", i):
            j = text.find("*/", i); i = len(text) if j < 0 else j + 2; continue
        if text.startswith('"""', i):
            stack.append("raw"); i += 3; continue
        if c == '"':
            stack.append("str"); i += 1; continue
        if c == "'":
            j = i + 1
            if j < len(text) and text[j] == "\\":
                j += 1
            i = text.find("'", j + 1) + 1 if text.find("'", j + 1) >= 0 else i + 1
            continue
        if isinstance(top, list):
            if c == "{":
                top[1] += 1
            elif c == "}":
                if top[1] == 0:
                    stack.pop(); i += 1; continue
                top[1] -= 1
            i += 1; continue
        code[i] = True
        i += 1
    return code


def match_close(text, code, i, open_c, close_c):
    depth = 0
    for j in range(i, len(text)):
        if not code[j]:
            continue
        if text[j] == open_c:
            depth += 1
        elif text[j] == close_c:
            depth -= 1
            if depth == 0:
                return j
    return len(text) - 1


def next_code(text, code, i, ch):
    for j in range(i, len(text)):
        if code[j] and text[j] == ch:
            return j
    return -1


def clean(s):
    s = re.sub(r"\$\{[^}]*\}", "", s)
    s = re.sub(r"\$\w+", "", s)
    return s.replace('\\"', '"').strip(" ·:-")


def scan():
    consts, funcs = {}, {}
    files = sorted(f for f in os.listdir(UI) if f.endswith(".kt") and f != "SettingsIndex.kt")
    texts = {f: open(os.path.join(UI, f), encoding="utf-8").read() for f in files}
    for t in texts.values():
        for m in re.finditer(r'const val (SUB_\w+)\s*=\s*"([^"]*)"', t):
            consts[m.group(1)] = m.group(2)
    for f, text in texts.items():
        code = lex(text)
        for m in FUN.finditer(text):
            if not code[m.start()]:
                continue
            p_close = match_close(text, code, m.end() - 1, "(", ")")
            b = next_code(text, code, p_close, "{")
            eq = next_code(text, code, p_close, "=")
            if b < 0 or (0 <= eq < b):
                continue
            end = match_close(text, code, b, "{", "}")
            vals = {}
            body = text[b:end]
            for vm in re.finditer(r'val (\w+)\s*=\s*[^\n]*?"([^"]+)"', body):
                vals[vm.group(1)] = vm.group(2)
            subs = []  # (start, end, title)
            for sm in SUB.finditer(text, b, end):
                if not code[sm.start()]:
                    continue
                title = sm.group(1) if sm.group(1) is not None else consts.get(sm.group(2)) or vals.get(sm.group(2))
                if not title:
                    continue
                pc = match_close(text, code, text.index("(", sm.start()), "(", ")")
                lb = next_code(text, code, pc, "{")
                if lb < 0:
                    continue
                subs.append((lb, match_close(text, code, lb, "{", "}"), clean(title)))

            def path_at(p):
                return [s[2] for s in sorted(subs) if s[0] < p < s[1]]

            items, calls = [], []
            for cm in CONTROL.finditer(text, b, end):
                if code[cm.start()]:
                    title = clean(cm.group(2))
                    if title:
                        items.append((path_at(cm.start()), title, clean(cm.group(3) or "")))
            for sm in subs:
                items.append((path_at(sm[0] - 1), sm[2], ""))
            for cm in CALL.finditer(text, b, end):
                if code[cm.start()] and cm.group(1) != m.group(1):
                    calls.append((path_at(cm.start()), cm.group(1)))
            funcs[m.group(1)] = (items, calls)
    return funcs


def collect(funcs, name, prefix, seen):
    if name not in funcs or name in seen:
        return []
    items, calls = funcs[name]
    out = [(prefix + p, t, d) for p, t, d in items]
    for p, callee in calls:
        out += collect(funcs, callee, prefix + p, seen | {name})
    return out


def kt(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def build():
    funcs = scan()
    rows, seen = [], set()
    for key, fn in PAGES:
        for path, title, detail in collect(funcs, fn, [], set()):
            k = (key, tuple(path), title)
            if k in seen:
                continue
            seen.add(k)
            sub = " › ".join(path)
            rows.append(f"        E({kt(title)}, {kt(detail)}, {kt(key)}, {kt(sub) if sub else 'null'}),")
    return "\n".join([
        "package io.github.aeradawn.riptide.ui",
        "",
        "// Generated by scripts/settings-index.py from the settings pages. Run it again after adding or renaming a setting.",
        "",
        "/** Every setting with a written title: where it is (page key, submenu path) for the Settings search. */",
        "internal object SettingsIndex {",
        "    class E(val title: String, val detail: String, val page: String, val sub: String?)",
        "",
        "    val ALL = listOf(",
        *rows,
        "    )",
        "}",
        "",
    ])


if __name__ == "__main__":
    out = build()
    if "--check" in sys.argv:
        current = open(OUT, encoding="utf-8").read() if os.path.exists(OUT) else ""
        sys.exit(0 if current == out else 1)
    open(OUT, "w", encoding="utf-8").write(out)
    print(f"Wrote {os.path.relpath(OUT, ROOT)} ({out.count('E(') - 1} settings)")
