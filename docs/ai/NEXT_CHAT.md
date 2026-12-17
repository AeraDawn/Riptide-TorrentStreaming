# Starting a new chat

Paste the prompt below as the first message of a new chat. Keep it up to date: the chat that
ends rewrites the "Now" part (and `CURRENT_TASK.md`) before the owner switches.

## When to switch (the AI warns the owner)
Say "Time for a new chat" and give this prompt when any of these is true:
- A build has just finished and the next piece of work is a different area.
- The chat has read several large files (DetailsScreen, TorrentEngine, PlayerController, …) or many logs.
- The chat has run for hours or replies are slowing down / earlier details are being forgotten.
- Before starting a big batch (several tasks) in a chat that already did one.
Before warning: refresh the patch, update `TASKS.md` and `CURRENT_TASK.md` (state + a code map for the
next group: files and functions it will touch), then push docs only (docs-only pushes don't build).

## Prompt

```
You're the next development chat for Riptide (AeraDawn/Riptide-TorrentStreaming, branch Riptide-Beta).
Clone the repo, then read docs/ai/AI_INSTRUCTIONS.md and docs/ai/CURRENT_TASK.md before anything else.
Use docs/ai/FILE_INDEX.md and grep to find code; read only the line ranges you need.
Rules: never build/commit/push until I say "build" (docs-only pushes are fine when I ask); one commit
per build; short answers, plain words. Warn me when it's time for a new chat (docs/ai/NEXT_CHAT.md).

Now: see "Now" in docs/ai/NEXT_CHAT.md.
```

## Now
Built 2026-12-17 06:0x: D7 (verbose log split per playback and per torrent, with a playback summary) and P47 fix 1 (streamed
torrent finished by its files: seeding clock/ratio, heartbeat progress); see `CURRENT_TASK.md`. First: CI result (paste `e:`
lines if it failed), then owner's Upload log with verbose on: check the playback summaries. Next work, owner to pick:
W2 Windows parity fixes (list in `TASKS.md`), W3/R7 Linux build + mpv (research write-up `tasks/desktop-mpv.md`, approve first),
P47 fix 2. Still open: owner tests of F1/F2/A8, compact search, P39/P40, P34-P38, S9/S10; then release to main (1.8 build 129).
