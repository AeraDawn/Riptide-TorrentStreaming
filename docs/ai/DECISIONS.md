# Decisions

Lasting decisions. Add new ones at the end: date, decision, why.

## From the owner (standing)
- **O-1 Branches.** Work on `Riptide-Beta`; `main` is stable and gets a release only when the owner asks.
- **O-2 Builds.** Nothing is built, committed or pushed until the owner says "build". Changes are
  batched into one build; ask first whether there's more.
- **O-3 Legally clean.** No bundled torrent sites and no direct connections to them. Sites come from the
  community list (Prowlarr Cardigann definitions) or the user. New site types are generic.
  "Best releases" lists (e.g. SeaDex) or ID-based sources may be added by the user by URL, never shipped.
- **O-4 No client spoofing.** Riptide identifies as itself.
- **O-5 Tests stay out of main builds** (the self-test lives in `shared/src/beta`).
- **O-6 Anime by absolute number.** Anime is searched, matched and labelled by absolute episode number;
  seasons are kept internally because metadata has them. Long anime shown in groups (default 50).
- **O-7 Speed first.** Fastest play-to-picture of any torrent streamer; exact-range index fetch and
  custom block requests (own libtorrent4j fork) are kept.
- **O-8 Research items need approval.** Shaders/LUTs, frame generation, watch profiles, proxy lists:
  write-ups only until the owner says go.

## Engineering
- **D-1 Shared first.** Common logic and UI live in `shared/`. Player, DB and casting are still
  per-platform (Media3 on Android, VLC on Windows); merging duplicated code is a goal, done one area at a time.
- **D-2 High-risk code changes narrowly:** `TorrentEngine`, `TorrentStream`, storage cleanup, resume data,
  private-tracker behaviour.
- **D-3 New small stores are JSON files via `SafeFiles`** (e.g. `WatchHistory`), not Room tables,
  so Android needs no migration and Windows shares the code.
- **D-4 Diagnostics are user-started and redacted** (2026-12-07, PR #5). Public log links go through
  `PublicLogUploader`, which strips trackers, keys, hashes, IPs and URLs. The ZIP bundle was removed
  2026-12-08 (owner: uploading is easier).
- **D-5 Change-aware CI** (2026-12-06, PR #4). Docs-only pushes run the quick check only.

## Workflow (2026-12-08)
- **W-1 AI docs live in `docs/ai/`**, read in the order given in `AI_INSTRUCTIONS.md`.
- **W-2 One commit per build**, not per file.
- **W-3 `FILE_INDEX.md` is generated** by `scripts/file-index.sh`; use it instead of exploring.
- **W-4 Unbuilt code is committed on Riptide-Beta but not pushed** until "build" (a push is a build). If a session must end first, save it as a patch in `docs/ai/wip/`.
- **W-5 Docs-only pushes use `[skip ci]`** (2026-12-18): every push to Riptide-Beta otherwise makes a beta.

## From the owner (2026-12-17/18)
- **O-9 Windows is on hold for betas.** Beta CI builds Android only; Windows only when asked (manual run).
- **O-10 No guessed credits time.** When TheIntroDB has nothing that fits, say so and link to submit it
  (no fixed "2 minutes before the end").
- **O-11 Slow-swarm card only after a 60 s stall**, not from the swarm's average alone.
