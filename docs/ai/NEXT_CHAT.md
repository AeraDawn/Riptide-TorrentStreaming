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
Built 12-18 09:1x: P61 (8 MB asks while starting), P62 (seek kick-start race, P50 cross waits for 1 MB readable), trace skips blocks already here. Owner to self-test twice; see "Built 12-18 09:1x" in `CURRENT_TASK.md`.
H7 Drive extras sync written, waiting for "build" (`docs/ai/wip/h7-drive-extras.patch`; if the working tree is fresh, `git apply` it). Then the P58 start-up lead (TCP racing on a fresh add).
