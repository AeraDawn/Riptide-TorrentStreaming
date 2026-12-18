# Starting a new chat

Paste the prompt below as the first message of a new chat. Keep it up to date: the chat that
ends rewrites the "Now" part (and `CURRENT_TASK.md`) before the owner switches.

## Every self-test log
Add it to `docs/ai/selftest-metrics.csv` (`scripts/selftest-metrics.py`, see `AI_INSTRUCTIONS.md`) and compare with earlier rows.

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
Built 12-18 12:4x (a58e0c1): P63 seek focus at the player's piece, P64 pump 8 MB unless slow swarm, P65 seek hold only for big pieces, H7 Drive extras sync.
Owner to self-test twice: add each log to `selftest-metrics.csv`; peak_MBps_30s should be back near 10+ and open_ready_s near Beta 4. Test H7 on two devices.
Then: TCP racing on every fresh add (P58 lead; fork) under the fast-path rule.

