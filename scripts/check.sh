#!/usr/bin/env bash
# Riptide's check-over: run after every commit (CI runs it on every push to every branch).
#
#   scripts/check.sh           everything: repo checks, code checks, unit tests, both apps compile
#   scripts/check.sh --quick   repo and code checks only (seconds; what the git hook runs)
#   scripts/check.sh --ci      as CI runs it: the Android app is compiled by the build job instead,
#                              and with CHANGED (a list of changed files) only what changed is
#                              checked, tests run only if shared or Windows code changed, and
#                              Android lint only if Android code changed.
#
# Exits non-zero if anything fails, after listing every problem found.
set -uo pipefail
cd "$(dirname "$0")/.."

QUICK=0
CI_MODE=0
[ "${1:-}" = "--quick" ] && QUICK=1
[ "${1:-}" = "--ci" ] && CI_MODE=1
FAILS=0
WARNS=0
fail() { echo "  ✗ $*"; FAILS=$((FAILS + 1)); }
warn() { echo "  ! $*"; WARNS=$((WARNS + 1)); }
ok() { echo "  ✓ $*"; }
section() { echo; echo "== $* =="; }

# Files git would commit (tracked, plus anything staged) — or, given CHANGED, just those.
if [ -n "${CHANGED:-}" ]; then
  FILES=$(echo "$CHANGED" | while read -r f; do [ -f "$f" ] && echo "$f"; done | sort -u)
  echo "Checking $(echo "$FILES" | grep -c . ) changed file(s)"
else
  FILES=$( { git ls-files; git diff --cached --name-only --diff-filter=AM; } 2>/dev/null | sort -u)
fi
changed() { [ -z "${CHANGED:-}" ] || echo "$CHANGED" | grep -qE "$1"; }
KT=$(echo "$FILES" | grep -E '\.kt$' | grep -v '/test/' || true)

section "Repository"
bad=$(echo "$FILES" | grep -Ei '\.(torrent|jks|keystore|p12|pem)$|(^|/)\.env$|local\.properties$|google-services\.json$' || true)
[ -n "$bad" ] && fail "files that must never be committed: $(echo $bad)" || ok "no torrents, keys or local config"
big=$(echo "$FILES" | while read -r f; do [ -f "$f" ] && [ "$(stat -c%s "$f")" -gt 10485760 ] && echo "$f"; done)
[ -n "$big" ] && fail "files over 10 MB: $(echo $big)" || ok "no huge files"
secrets=$(echo "$FILES" | grep -vE '\.(png|ico|jar|webp)$|^scripts/check\.sh$' | xargs -r grep -nIE -e \
  '-----BEGIN [A-Z ]*PRIVATE KEY-----|(passkey|torrent_pass|apikey|api_key|rsskey|authkey)=[0-9a-fA-F]{16,}|ghp_[A-Za-z0-9]{30,}|AIza[0-9A-Za-z_-]{35}' 2>/dev/null || true)
[ -n "$secrets" ] && { fail "looks like a key or passkey in the code:"; echo "$secrets" | sed "s/^/      /"; } || ok "no keys or passkeys in the code"
conflict=$(echo "$FILES" | xargs -r grep -lE '^(<<<<<<<|>>>>>>>) ' 2>/dev/null || true)
[ -n "$conflict" ] && fail "unresolved merge conflicts in: $(echo $conflict)" || ok "no merge-conflict markers"

section "Workflows and versions"
if command -v python3 >/dev/null; then
  for w in .github/workflows/*.yml; do
    python3 -c "import sys,yaml; yaml.safe_load(open(sys.argv[1]))" "$w" 2>/dev/null && ok "$w parses" || fail "$w isn't valid YAML"
  done
fi
grep -qE '^[0-9]+\.[0-9]+ at build [0-9]+' VERSION && ok "VERSION is in the expected form" || fail "VERSION should read like '1.7 at build 127'"
for f in app/build.gradle.kts desktop/build.gradle.kts; do
  grep -q 'BuildChannel' "$f" && ok "$f generates BuildChannel" || fail "$f doesn't generate BuildChannel (beta/stable switch)"
done
for d in mdpi hdpi xhdpi xxhdpi xxxhdpi; do
  [ -f "app/src/beta/res/mipmap-$d/ic_launcher_glyph.png" ] || fail "beta icon missing for $d (run scripts/make_beta_icons.py)"
done
[ -f desktop/icons/beta/icon.ico ] && [ -f desktop/src/main/resources/icon-beta.png ] && ok "beta icons present" || fail "beta Windows icons missing (run scripts/make_beta_icons.py)"

section "Code"
# Package declarations must match the folder (a mismatch compiles on one platform and not the other).
mism=$(for f in $KT; do
  pkg=$(grep -m1 '^package ' "$f" | awk '{print $2}')
  dir=$(dirname "$f" | sed -E 's#^(shared/src/(main|beta|stable)/kotlin|desktop/src/(main|test)/kotlin|app/src/main/java)/##; s#/#.#g')
  [ -n "$pkg" ] && [ "$pkg" != "$dir" ] && echo "$f ($pkg)"
done)
[ -n "$mism" ] && fail "package doesn't match folder: $(echo $mism)" || ok "packages match folders"
# Shared code is compiled for both apps: no Android or desktop-only APIs in it.
plat=$(grep -nE '^import (android\.|androidx\.(activity|core|media3|lifecycle\.viewmodel|work)\.|java\.awt\.|javax\.swing\.|uk\.co\.caprica\.)' shared/src/main/kotlin shared/src/beta/kotlin shared/src/stable/kotlin -r 2>/dev/null || true)
[ -n "$plat" ] && { fail "platform-only imports in shared code:"; echo "$plat" | sed "s/^/      /"; } || ok "shared code uses no platform-only APIs"
# The Settings search's list of settings (made from the settings pages).
if command -v python3 >/dev/null; then
  python3 scripts/settings-index.py --check && ok "settings search index up to date" || warn "settings search index is stale: run scripts/settings-index.py"
fi
# Things that crash or hang at run time.
todo=$(echo "$KT" | xargs -r grep -nE '\bTODO\(' 2>/dev/null || true)
[ -n "$todo" ] && { fail "TODO() calls (they throw when reached):"; echo "$todo" | sed "s/^/      /"; } || ok "no TODO() calls"
blocking=$(echo "$KT" | xargs -r grep -nE 'runBlocking *\{' 2>/dev/null | grep -v '/test/' | grep -vE 'Main\.kt|// ok: ' || true)
[ -n "$blocking" ] && { warn "runBlocking in app code (can freeze the UI if called from it):"; echo "$blocking" | sed "s/^/      /"; }
# libtorrent calls block for seconds when it's busy: never directly from Compose code.
ui_lt=$(grep -rnE '\b(handle|th)\.(status|havePiece|setPieceDeadline|pieceAvailability)\(' --include=*.kt shared/src/main/kotlin/io/github/aeradawn/riptide/ui app/src/main/java/io/github/aeradawn/riptide/ui desktop/src/main/kotlin/io/github/aeradawn/riptide/ui 2>/dev/null || true)
[ -n "$ui_lt" ] && { fail "libtorrent calls in UI code (move them to a background thread):"; echo "$ui_lt" | sed "s/^/      /"; } || ok "no libtorrent calls in UI code"
# Android manifest: every activity/service/receiver class must exist.
for cls in $(grep -oE 'android:name="\.[A-Za-z.]+"' app/src/main/AndroidManifest.xml | sed -E 's/android:name="\.//; s/"//' | sort -u); do
  path=$(echo "$cls" | tr . /)
  ls app/src/main/java/io/github/aeradawn/riptide/$path.kt shared/src/main/kotlin/io/github/aeradawn/riptide/$path.kt >/dev/null 2>&1 \
    || grep -rqE "class ${cls##*.}\b" app/src/main/java shared/src/main/kotlin || fail "manifest names .$cls but no such class"
done
ok "manifest classes checked"

if [ $QUICK = 0 ]; then
  chmod +x gradlew
  if changed '^(shared/|desktop/|build\.gradle|settings\.gradle|gradle|VERSION)'; then
    section "Unit tests (shared code) and the Windows app compiling"
    ./gradlew -p desktop test --console=plain -q && ok "tests pass, Windows app compiles" || fail "tests failed or the Windows app doesn't compile"
  else
    section "Unit tests"; ok "skipped: no shared or Windows code changed"
  fi
  if [ $CI_MODE = 0 ]; then
    section "Android app compiling"
    ./gradlew :app:compileReleaseKotlin --console=plain -q && ok "Android app compiles" || fail "the Android app doesn't compile"
  fi
  if changed '^(app/|shared/src/main/kotlin/.*/ui/)'; then
    ./gradlew :app:lintRelease --console=plain -q >/dev/null 2>&1 && ok "Android lint ran (report: app/build/reports/lint-results-release.html)" || warn "Android lint couldn't run"
  fi
fi

echo
if [ $FAILS -gt 0 ]; then echo "check: $FAILS problem(s), $WARNS warning(s)"; exit 1; fi
echo "check: all good ($WARNS warning(s))"
