# Task Context: Anime and Metadata

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/Metadata.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/EpisodeGuide.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/EpisodeFinder.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/NameParser.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/Previews.kt`

## Related areas
- Torrent results: `TorrentSearch.kt`, `SiteSearch.kt`, `ResultParser.kt`
- Details UI and resume UI: locate relevant symbols in `DetailsScreen.kt` and player/library screens.
- Metadata provider/API configuration: inspect current implementation before changing.

## Inspect for a task
Trace title normalization, alternate-title matching, season/episode extraction, release parsing, resolution/quality filtering, metadata lookup and preview retrieval. Compare behavior before and after rematching.

## Regression checklist
- Anime titles with resolution tags and other release metadata.
- Alternate titles and punctuation/romanisation variants.
- Season/episode numbering and specials.
- Episode names and preview images before/after rematch.
- Resume UI and episode identity.
- Non-anime title matching must remain intact.

## Guardrails
Do not treat resolution tokens as disposable until their roles in release parsing and quality selection are understood. Keep provider-specific behavior and matching heuristics explicit.
