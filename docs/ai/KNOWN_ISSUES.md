# Known Issues and Investigations

This file tracks reported issues, not confirmed root causes. Do not mark an issue fixed until reproduced or otherwise verified and the relevant regression check passes.

| ID | Area | Reported symptom | Evidence | Status |
|---|---|---|---|---|
| KI-001 | Anime previews | Episode previews fail, including after rematching. | User report | Reported |
| KI-002 | Anime titles | Title matching/filtering appears to remove resolution-related information. | User report | Reported |
| KI-003 | Episode metadata | Episode names/previews sometimes fail; rematching temporarily fixes them. | Screenshot reference | Reported |
| KI-004 | Anime resume | Resume button shows season/episode details unexpectedly. | User report | Reported |
| KI-005 | Windows UI | Layout previews are broken. | User report | Reported |
| KI-006 | Windows verification | Cloudflare check fails; proposed in-app browser flow. | User report | Reported |
| KI-007 | Playback | Intermittent stutter remains on fully downloaded content. | User report; torrent log showed repeated pause/resume events | Investigating |
| KI-008 | 4K playback | Stuttering reported on 4K videos. | User report | Reported |
| KI-009 | Framerate | Playback framerate problems require investigation. | Diagnostic bundle export is now available in the beta feature branch; device log capture still needed | Awaiting diagnostic bundle |
| KI-010 | Subtitles | Selection/settings are lost after app switching or player exit. | User report | Reported |
| KI-011 | Credits detection | Next-episode prompt appeared during credits on GoT S01E03; background time tracking may be involved. | Screenshot reference | Reported |
| KI-012 | Player controls | Play buttons misalign beside seek bar. | Screenshot reference | Reported |
| KI-013 | Dropdowns | Dropdown opens on wrong side of associated option. | Screenshot reference | Reported |
| KI-014 | Metadata scores | Tomatometer/Metacritic alignment is wrong with OMDb key enabled. | Screenshot reference | Reported |
| KI-015 | Wave seek bar | Underlying seek bar shows behind played wave section. | User report | Reported |
| KI-016 | Storage limit | Unexpected content queued for download when nothing is explicitly pinned/downloaded; max-limit cleanup needs revision. | Screenshot reference | Reported |
| KI-018 | Native crash | SIGABRT reported when returning to Riptide while playback was active. | Incomplete user-provided native trace; diagnostic bundle export added on beta feature branch | Investigating |\n| KI-017 | Wi-Fi-only torrent policy | Stream read loop could resume a torrent after the network policy paused it; service recreation could leave engine policy stale; policy recovery could resume user-paused torrents. | Source trace; candidate fix in PR, requires device verification | Fix proposed; unverified |

## Investigation protocol
For each issue, record:
- Reproduction steps and platform/version.
- Expected versus actual behavior.
- Relevant logs/screenshots.
- Suspected subsystem (clearly labelled as hypothesis).
- Root cause once demonstrated.
- Fix commit/PR and regression test.
- Verification result on Android and Windows where applicable.

Do not infer root causes from symptoms alone. Keep unrelated symptoms separate until evidence shows a shared cause.
