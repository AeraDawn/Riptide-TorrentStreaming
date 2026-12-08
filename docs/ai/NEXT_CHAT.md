# Starting a new chat

Paste the prompt below as the first message of a new chat. Keep it up to date: the chat that
ends rewrites the "Now" part (and `CURRENT_TASK.md`) before the owner switches.

## When to switch (the AI warns the owner)
Say "Time for a new chat" and give this prompt when any of these is true:
- A build has just finished and the next piece of work is a different area.
- The chat has read several large files (DetailsScreen, TorrentEngine, PlayerController, …) or many logs.
- The chat has run for hours or replies are slowing down / earlier details are being forgotten.
- Before starting a big batch (several tasks) in a chat that already did one.
Before warning: update `CURRENT_TASK.md`, `TASKS.md`, and the "Now" part below, then push the docs
(docs-only pushes don't build).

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
Updated 2026-12-08 03:25. Groups 1 (Player) and 2 (Subtitles) are done but not built; their code is in
`docs/ai/wip/groups-1-2-player-subtitles.patch`. Apply it first (`git apply …`), check `git status`,
then do group 3. Commit nothing until "build"; before switching chats again, refresh the patch
(`git diff` of everything outside docs/, new files added with `git add -N`) and push docs only.

Owner's request: do all remaining tasks in `TASKS.md` (everything not done/ready, except research and
items waiting on the owner), then build once. After that, review the research items (shaders/LUTs,
frame generation, watch profiles, proxies) with the owner and decide routes forward.

Groups (one chat per group if context gets big):
1. ~~Player~~ — done (S1, P5–P7, P9–P12; "ready", in the patch).
2. ~~Subtitles~~ — done (S3–S7; "ready", in the patch).
3. **Next:** Settings: U1 autosave + Undo, U2–U5 submenus (+ proxy settings, no free-proxy list), U7, U8, U9,
   P13, P14. Group 2 added settings rows (Subtitles → Anime group, Edge thickness, Bold text, Prefer
   styled) and group 1 added Player → Skip intro; place them in the new submenus.
4. Storage/torrents: T1–T5, H2 watch history viewer.
5. Windows: W1 layout previews, W2 Cloudflare in-app browser. Then B2 README, P15 animations.
