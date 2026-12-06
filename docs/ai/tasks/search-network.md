# Task Context: Torrent Search and Network

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/TorrentSearch.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/SiteSearch.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/ResultParser.kt`
- Anime matching context: `docs/ai/tasks/anime-metadata.md`

## Related areas
- Network settings in shared `Settings.kt` and settings UI.
- Cloudflare verification and in-app browser flow: locate platform-specific implementation by symbol search.
- Torrent engine/network configuration: `TorrentEngine.kt`.

## Inspect for a task
Trace query construction, site adapters, response parsing, filtering, quality/resolution extraction, tracker/source attribution, proxy configuration and platform web verification.

## Regression checklist
- Search results remain correctly associated with title/episode.
- Resolution and quality data survive parsing and filtering.
- Tracker/source metadata is retained for transfer display.
- Failures/timeouts are handled without blocking unrelated searches.
- Proxy settings do not bypass private-tracker or other privacy protections.
- Cloudflare flow works on Windows without breaking Android.

## Guardrails
Do not recommend or silently configure untrusted free proxies. Any proxy discovery feature needs security, privacy, reliability and legal-risk review, not just ping sorting.
