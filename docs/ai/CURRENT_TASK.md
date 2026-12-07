# Current Task

**Status:** Android diagnostic bundle export implemented on a feature branch; build and device validation pending.

## Active work
Replace manual paste-site log sharing with a one-tap, privacy-filtered diagnostic ZIP that can be attached directly to a ChatGPT conversation or shared through Android's standard share sheet.

## Scope
- Keep changes on a short-lived branch based on Riptide-Beta.
- Reuse existing live diagnostics, verbose log files and crash capture.
- Include app/device/version metadata, recent player/torrent events, available verbose logs and the latest retained crash report.
- Redact tracker URLs/hosts, passkeys, API tokens, long torrent hashes and IP addresses.
- Exclude torrent payloads, downloads, library databases, account data and settings.
- Keep Windows compatible; its existing log-folder workflow remains unchanged.
- Do not merge to main; beta-first workflow applies.

## Changes made
- Added Android DiagnosticBundle ZIP creation under app-private files/logs.
- Added summary metadata (app/version code, Android/API level, device model, ABIs, locale and time zone).
- Added current diagnostics snapshot and optional current/previous/split verbose logs.
- Preserved the most recently captured crash report in app-private logs after the startup dialog consumes it.
- Added a synchronous verbose-log flush before export.
- Added Android FileProvider sharing as application/zip and a Share bundle action in the shared Diagnostics screen.
- Added a desktop Platform contract stub so shared UI remains cross-platform; Windows export itself is not implemented.
- Documented contents, privacy limits, workflow, architecture and validation in docs/ai/tasks/diagnostics.md and related AI docs.

## Verification
- Source paths and existing Android crash/logging/diagnostics architecture inspected on Riptide-Beta before implementation.
- Static source review performed after edits; no Gradle build or device test has been run in this session.
- Must verify Android and Windows compilation, FileProvider sharing, export with verbose logging both off and on, crash-report retention, ZIP contents and redaction.
- Android minimum SDK is 24; implementation uses SimpleDateFormat rather than java.time to avoid requiring API 26+ desugaring.

## Session handoff
Branch: ai/diagnostic-bundle-export, based on Riptide-Beta. No changes were made to main. Next: inspect the complete diff, validate Android/Windows builds through CI, correct any failures, then test ZIP export and crash-report inclusion on a device. Open a PR against Riptide-Beta only after static review; do not merge without explicit approval.
