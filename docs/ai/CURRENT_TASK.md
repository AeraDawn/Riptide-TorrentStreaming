# Current Task

**Status:** ZIP and public-link diagnostics exports implemented on the feature branch; GitHub Actions validation for the latest shared-uploader changes is in progress. Device validation remains pending.

## Active work
Extend diagnostics sharing with both a privacy-filtered ZIP and the same public paste-link workflow already used by the player self-test.

## Scope
- Keep changes on a short-lived branch based on Riptide-Beta.
- Reuse existing live diagnostics, verbose log files and crash capture.
- Include app/device/version metadata, recent player/torrent events, available verbose logs and the latest retained crash report.
- Redact tracker URLs/hosts, passkeys, API tokens, long torrent hashes and IP addresses.
- Exclude torrent payloads, downloads, library databases, account data and settings.
- Keep Windows compatible; public-paste upload is available on both platforms, while ZIP bundle export is Android-only and Windows retains its existing log-folder workflow.
- Centralize the public uploader so self-test and normal Diagnostics cannot drift apart; sanitize every public upload immediately before sending.
- Do not merge to main; beta-first workflow applies.

## Changes made
- Added Android DiagnosticBundle ZIP creation under app-private files/logs.
- Added summary metadata (app/version code, Android/API level, device model, ABIs, locale and time zone).
- Added current diagnostics snapshot and optional current/previous/split verbose logs.
- Preserved the most recently captured crash report in app-private logs after the startup dialog consumes it.
- Added a synchronous verbose-log flush before export.
- Added Android FileProvider sharing as application/zip and a Share bundle action in the shared Diagnostics screen.
- Added a shared PublicLogUploader with the existing pastes.dev → paste.rs → dpaste.com fallback order, split app/peer/torrent pastes, generated-link preservation in the main report and centralized privacy filtering.
- Added Upload log (public link) and Copy public link to the regular Android Diagnostics screen; the beta player self-test now calls the same uploader instead of maintaining its own HTTP implementation.
- Added a desktop Platform contract stub so shared UI remains cross-platform; Windows export itself is not implemented.
- Documented contents, privacy limits, workflow, architecture and validation in docs/ai/tasks/diagnostics.md and related AI docs.

## Verification
- Source paths and existing Android crash/logging/diagnostics architecture inspected on Riptide-Beta before implementation.
- The earlier ZIP-only revision passed quick checks, changed-code checks and Android compilation. The latest shared-uploader revision has passed quick checks; changed-code checks and Android compilation are still running.
- No device test has been run. Still verify FileProvider sharing, public paste upload and generated part links, redaction against representative secrets/IPs/hashes, export with verbose logging both off and on, crash-report retention and ZIP contents on an Android device.
- Android minimum SDK is 24; implementation uses SimpleDateFormat rather than java.time to avoid requiring API 26+ desugaring.

## Session handoff
Branch: ai/diagnostic-bundle-export, based on Riptide-Beta. Draft PR #5 is open against Riptide-Beta. No changes were made to main. Next: run GitHub Actions validation, then install the beta build and test both public-link upload and ZIP export, redaction, FileProvider sharing and crash-report inclusion on a device. Do not merge without explicit approval.
