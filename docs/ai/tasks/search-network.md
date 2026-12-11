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

## F1 Search upgrade (approved and coded 2026-12-11; see CURRENT_TASK.md)
Owner: filter by year, better result grabbing, all of One Piece in one try; "a torrent indexer or something?"

What exists: own engine `SiteSearch` (community Cardigann defs + user sites, one page per query) and
Jackett/Prowlarr (`TorrentSearch.kt`): Prowlarr `type=search`, `limit=200`, no offset; Jackett text `Query` only.
`EpisodeFinder.queries` caps at 6 queries; anime: "batch", one range, "complete", bare name, two singles.

Why One Piece misses: ~1150 episodes but each query returns one page (50–100 results, 200 max in Prowlarr);
packs are split by arc/range under many names; one range query ("0001-1150") matches almost nothing.

Indexer answer: Jackett/Prowlarr already are "the indexer". What they add that we don't use:
- ID search: Prowlarr `type=tvsearch&imdbId=…&season=&episode=` / `type=movie&imdbId=` (and tmdb/tvdb);
  Jackett Torznab `t=tvsearch|movie` with `imdbid`. Sites that support IDs return exact matches, no name guessing.
- Paging: Prowlarr `offset`, Torznab `offset`/`limit`. Ask for more pages while a page is full.
- Categories: 5070 (TV/Anime) for anime, 2000 for movies.
No new built-in sites needed (rule: generic only), and nothing to install for people who don't run one.

Plan (in order of payoff):
1. Gap-driven rounds: after the first queries, work out which wanted episodes are still uncovered and search
   again just for those (ranges in 100s: "One Piece 401-500", "0401-0500"; then singles), up to ~4 rounds /
   ~30 queries, 4 at a time. The user still taps once.
2. Paging: next page while a page comes back full and still yields new matches (own engine: Cardigann `paths`
   with `{{ .Query.Page }}`/offset where the def has it; Prowlarr/Jackett `offset`).
3. Alternate titles: search the English and romaji names too (`Target.titles` already holds them; only the
   first is searched). Learned release groups: when results show a group ("[Erai-raws] One Piece - …"),
   one follow-up "[Group] Show" query per top group (names come from results, none built in).
4. ID search through Prowlarr/Jackett (IMDb id is on every matched title).
5. Year filter for movies: search "Title Year", drop results whose parsed year is off by more than one
   (episodes already do this via `EpisodeFinder.match`); a year chip on the manual search screen.
Not worth it: DHT search on a phone (slow, battery, spam).
Size: 1–3 are one chat (`EpisodeFinder`, `SiteSearch`, `TorrentSearch`); 4–5 another.
Done 2026-12-11: 1-5. Paging only on Prowlarr (Cardigann/Jackett JSON have none). Groups searched as "Group Show".
