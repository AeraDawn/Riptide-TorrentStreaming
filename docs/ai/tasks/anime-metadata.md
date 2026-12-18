# Task Context: Anime and Metadata

## Start here
- `shared/src/main/kotlin/io/github/aeradawn/riptide/Metadata.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/EpisodeGuide.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/search/EpisodeFinder.kt`
- `shared/src/main/kotlin/io/github/aeradawn/riptide/NameParser.kt`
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

## Findings (2026-12-04/08)
- `NameParser` anime numbering refused 360/480/576/720/1080/1440/2160 as episode numbers, so
  "One Piece - 480" files became extras and episode 480 stayed greyed out. A resolution always carries
  its "p", which the patterns already exclude, so the refusal was dropped (built 12-08) + reparse v3.
- Episode names/pictures are written to the DB only in `Library.fetchEpisodes` (match/add time, inside
  `runCatching`). One Piece's Cinemeta listing is ≈1.3 MB and timed out at the 20 s read limit, so long
  anime never got names/pictures. The show page only loaded `EpisodeGuide` when "missing episodes" or
  anime groups were on. Patch: page always loads the guide and calls `Library.fillEpisodesFromGuide`
  when anything differs; `Metadata.details` reads for 45 s and retries once.
- Cinemeta thumbnails are `episodes.metahub.space/<imdb>/<season>/<episode>/w780.jpg`. For long anime
  many look the same (A4); likely metahub falls back to one image. Not fixed.
- Resume button + player up-next card printed `S2 · E9` for anime: must use `EpisodeGuide.label`.
