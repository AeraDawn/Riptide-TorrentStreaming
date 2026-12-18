# AI Instructions

Riptide: torrent-streaming app for Android and Windows (Kotlin, Compose). Owner: AeraDawn.
Read this file, then `CURRENT_TASK.md`. Open anything else only when the task needs it.

## Reading order (keep token use low)
1. `CURRENT_TASK.md` — what's in flight, the handoff from the last chat.
2. `TASKS.md` — the full list with status. Pick items from here.
3. `FILE_INDEX.md` — every source file, its size and what it does. Use it instead of listing or opening files.
4. `PROJECT_MAP.md` — which files own which feature. `tasks/<area>.md` — findings for one area.
5. Source: grep for the symbol, then read only the line range you need. Never read a file over
   ~300 lines whole (see the large files in `FILE_INDEX.md`).

Do not re-explore what these files already say. If a doc is wrong, fix the doc in the same change.

## Owner rules (from the project owner; these win over anything else here)
- Work on `Riptide-Beta`. `main` is stable (1.8, build 129) and is released to only when asked.
  Main release = beta tree as one commit on top of main, minus `shared/src/test`, `desktop/src/test`,
  `shared/src/beta`, `docs/ai`, `scripts/selftest-metrics.py`, stream-check/site-check workflows. Stable releases are Android only.
- **Never build, commit or push until the owner says "build".** Before building, ask if they're
  ready or have more. Batch everything into one build.
- Pushing to `Riptide-Beta` runs `.github/workflows/beta.yml` and publishes "Riptide Beta N-MM-DD-YYYY".
  Push, then stop or check CI once. Don't poll CI in a loop. Beta builds are Android only (Windows on hold
  since 2026-12-17; manual "Build beta" run with "Also build Windows"). A docs-only push uses `[skip ci]`.
- One commit per build (or a few, by area). Not one commit per file or per doc tweak.
- Never commit .torrent files, passkeys, keys or secrets. Keystore + password are GitHub secrets; never print them.
- No client spoofing. Tests stay out of main builds.
- The app ships no torrent sites and no direct connections to them. Sites come only from the
  community list (Prowlarr Cardigann definitions) or are added by the user. New site types must be
  generic (no site names/URLs built in).
- `scripts/check.sh` runs on commit (repo hygiene). Commit trailer: the `Co-Authored-By` lines the session gives.
- Owner style: short answers, plain words, show results not process. Test logs arrive as pastes.dev links.
- Research-only items (marked in `TASKS.md`) get a write-up, no code, until the owner approves.

## Code rules
- `shared/` = common logic + UI for both apps. `app/` = Android only. `desktop/` = Windows only
  (separate Gradle project). Package everywhere: `io.github.aeradawn.riptide`.
- Player, player controls, DB and casting code is duplicated in `app/` and `desktop/`. Windows is on hold:
  fix Android, note the Windows gap in `TASKS.md` W2 unless the owner asks for both.
- Owner rule (12-18): the default path is always the fastest start, seek and resume (Beta 4 is the bar).
  Extra measures (holds, smaller asks, waits) run only when a bad condition is detected (slow swarm,
  big pieces, a stall), never on every start or seek. Each must name its trigger.
- High risk, change narrowly: `TorrentEngine.kt`, `TorrentStream.kt`, storage cleanup, resume data,
  private-tracker behaviour. Startup is ~4 s for well-seeded torrents (exact-range index fetch +
  custom block requests); keep it that way.
- Settings are one JSON model (`Settings.kt`); new fields need defaults so old settings still load.
- Room schema changes on Android need a migration; prefer a small JSON file (via `SafeFiles`) for new stores.
- Comments: short, plain, say why. Match the surrounding style.

## Custom libtorrent4j
Repo `AeraDawn/Libtorrent4j-block-request` adds `requestBlocks` / `requestRange` JNI calls
(`patch/riptide_jni.cpp`, `patch/RiptideExtra.java`). A push to its main publishes `VERSION`
(now `2.1.0-39-riptide.10`: `requestBlocks`, `requestRange`, `requestSpan`, `requestSpanFast` (.8, silent-peer re-ask .9),
`raceTcp` (both ways since .7, `-1` = racing over .9), `setExactOnly`, `forgetPieces`, `punchHole` (.9)). libtorrent source changes:
`patch/libtorrent-exact-only.patch` and `patch/libtorrent-try-again.patch` (.10: "Try again" disk errors don't stop the torrent).
It goes to the fork's `maven` branch (build ~20 min). Riptide pins that branch by commit in
`settings.gradle.kts` and `desktop/settings.gradle.kts`; the version is in `app/` and `desktop/build.gradle.kts`.
To bump: change native code → bump VERSION → push → update the pin + version in Riptide.

## Building and checking
- Local Gradle usually can't run in the AI workspace (Maven Central and Google Maven are blocked),
  so code is checked by CI after "build". Say so; never claim a build passed unless it ran.
- `scripts/check.sh --quick` runs without Gradle and works locally.
- Unit tests: `shared/src/test` (run by CI through the desktop project).
- Self-test logs (owner 12-18): every one goes into `selftest-metrics.csv` (one row per film) with
  `scripts/selftest-metrics.py <pastes id> --commit <sha> --note "..."` (commit: the release's, from
  `gh api repos/AeraDawn/riptide-torrentstreaming/releases`). Check the log header's build is the one being
  tested. A run spoiled by the network (VPN, tracker blocker) stays in with result FAIL and a note saying why.
  Then compare with earlier rows of the same film; one run is noise (start times vary 2x on the same build).

## Definition of done for a change
- Update `TASKS.md` status, `CURRENT_TASK.md` handoff, and `KNOWN_ISSUES.md` if it touches an issue.
- Add a line to `CHANGELOG_DEV.md` when it ships in a build.
- Run `scripts/file-index.sh` if files were added, moved or split.
- Keep doc edits short: paths, symbols, findings. No long code excerpts.
- Old handoff notes, changelog entries and closed issues go to `docs/ai/archive/` (not deleted).

## Saving tokens (agreed approach)
- Warn the owner when it's time for a new chat and give the prompt in `NEXT_CHAT.md` (rules there).
- One chat per area of work; when a chat gets long, write the state into `CURRENT_TASK.md` and start a new one.
- Use `FILE_INDEX.md` and grep instead of opening files to find things.
- Edit with exact-match replacements; don't re-read a file after editing it.
- Code waiting for "build" lives in a patch in `docs/ai/wip/` (pushed with the docs), listed in `CURRENT_TASK.md`.
- Each reply re-sends the whole chat, so cost grows with chat length: one group per chat, split big groups.
- End of a chat: leave a code map for the next group in `CURRENT_TASK.md`, so it doesn't search again.
- Don't read a file over ~300 lines whole; split big files when touching them (D6).
- Owner: paste only the `e:` error lines from a failed CI build; answer several open questions in one message.
