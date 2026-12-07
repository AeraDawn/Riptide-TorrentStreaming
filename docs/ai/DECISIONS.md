# Development Decisions

Record durable architectural and workflow decisions here. Add the date, context, decision, alternatives considered and consequences when making a new decision.

## Current working agreements

### D-001 — Development branch
- **Decision:** Use `Riptide-Beta` as the initial development baseline for this infrastructure branch.
- **Context:** First-pass branch comparison found beta ahead of main with no commits behind at the time of audit; beta also contained newer development work.
- **Consequence:** `main` remains the stable-release branch. Re-check branch divergence before rebasing or merging; this relationship can change.

### D-002 — Keep platform-specific playback implementations
- **Decision:** Preserve separate Android and Windows playback integrations unless a focused design review demonstrates a safe shared abstraction.
- **Context:** Android uses Media3/ExoPlayer and a torrent data source; Windows uses VLC/vlcj and a local stream-serving path.
- **Consequence:** Playback changes must consider platform-specific lifecycle, subtitle, data-source and casting behavior.

### D-003 — Treat torrent engine and streaming as high risk
- **Decision:** Avoid opportunistic refactoring of torrent engine, streaming, storage lifecycle and custom libtorrent4j integration.
- **Context:** These systems affect startup speed, seeking, piece prioritisation, seeding, privacy and storage.
- **Consequence:** Changes require narrow scope and relevant regression checks.

### D-004 — Shared source changes require both-platform validation
- **Decision:** Any change to shared source must be assessed against Android and Windows consumers.
- **Context:** Shared Kotlin source is included in both app builds.
- **Consequence:** Run relevant checks for both platforms where feasible and document any untested platform.

### D-005 — Documentation-first AI workflow
- **Decision:** Use `AI_INSTRUCTIONS.md`, `PROJECT_MAP.md`, task context maps and `CURRENT_TASK.md` to limit repeated codebase exploration.
- **Context:** Large files and multi-platform code make broad rereads costly.
- **Consequence:** Keep maps concise, update them when verified architecture changes, and never treat documentation as more authoritative than current source.

### D-007 — Explicit, privacy-filtered diagnostic export
- **Decision:** Provide two explicit Android diagnostic exports: a filtered ZIP shared through Android's chooser, and a filtered public paste link for quick log review. Both exclude torrent payloads, account data and settings; the ZIP additionally carries app/device metadata and retained crash details.
- **Context:** External paste services can block automated retrieval, while Riptide already has live diagnostics, verbose log files and Android crash capture.
- **Consequence:** Redact tracker URLs/hosts, passkeys, API tokens, long torrent hashes and IP addresses; warn that media/file names and device details may remain. Both exports are user-initiated; public paste URLs are accessible to anyone who obtains them. The player self-test and normal Diagnostics screen share one uploader. Android is the initial target; Windows retains its current log-folder workflow.

## Pending decisions
- Confirm preferred merge strategy for the infrastructure branch.
- Determine whether a dedicated Gradle convention/build module would provide measurable value; do not restructure build logic without profiling.
- Determine whether any oversized source files should be split after dependency and change-frequency analysis.


### D-006 — Beta-first development and documentation maintenance
- **Decision:** Implement and verify new work on `Riptide-Beta` or a short-lived branch based on it before considering promotion to `main`.
- **Context:** Beta is the active development line; main is reserved for stable releases.
- **Consequence:** Do not commit feature work directly to main. Promotion from beta to main requires completed review, verification and explicit project-owner approval. Keep the AI task tracker, current-task handoff, known issues, changelog, project map, architecture overview and relevant task maps updated as part of each implementation task.
