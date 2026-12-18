@AGENTS.md

# Syndicate Bingo plugin - runbook for Claude

Public RuneLite plugin for the clan bingo. Site and API: `..\syndicate-bingo` (its own CLAUDE.md).

## Never
- Interact with RuneScape through screen or input tools. Only the user tests in-game.
- Add anything from the AGENTS.md forbidden list. The "Connect to The Syndicate" switch must stay off by
  default with RuneLite's exact warning text, and every network call must stay behind it.
- Print the install key (hidden config `installKey`) or anything from `credentials.properties`.

## Commands (bash, from this folder)
```bash
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-11.0.33.10-hotspot"
./gradlew build                 # compile + tests (BingoBoardTest)
./gradlew run                   # dev client with the plugin (run in background; user logs in)
```
- If the build fails with "Unable to delete directory", a dev client is still open: stop it, `rm -rf build`.
- Before relaunching, stop the previous `gradlew run` task.
- Preview renders without the game (Java 11, headless):
  `./gradlew -I tools/preview.gradle popupPreview` (or `sidebarPreview`). Details are in `tools/preview.gradle`.
- Install guide images: `docs/guide/install.html` and `features.html`. Serve that folder locally, capture at
  1200x675 with Playwright, and save as `1-setup.png` and `2-what-you-get.png`.

## How it fits together
- `SyndicateBingoPlugin` - events (NpcLootReceived, LootReceived, ChatMessage for pets and the collection log),
  flags tile drops, screenshots, popups, team progress polling.
  Raid chests, clue caskets, the Unsired and other non-NPC loot come ONLY through RuneLite's Loot Tracker plugin
  (LootReceived). If a player has Loot Tracker off, the game's clan loot broadcast about them ("X received a drop /
  special loot from a raid / a clue item: Y", what TrackScape reads) is used instead, after a 3-tick wait to skip
  loot RuneLite did report (lootFromBroadcast, since 2026-12-18; trigger was a TFA purple with no screenshot).
- `DropSender` - all HTTP:
  - `/api/plugin/register` and `/api/plugin/drop` (with a JPEG screenshot)
  - `/api/plugin/progress` (own team board) and `/api/plugin/changed` (CDN-cached stamp, every 15 s)
- `DropLine` - the one chat line per drop (bingo + clan points). When a drop is sent for points, `PointsSender`
  posts the line once the server answers; otherwise the plugin posts it straight away.
- `BingoPanel` - sidebar team board.
- `BingoPopupOverlay` - tier-coloured popups. Teammate popups compare with `popupBaseline`, which is cleared on
  logout, so anything done while the player was offline loads quietly.
- `BingoOverlay` - codeword, name and UTC time overlay.
- The board always comes from `/api/board` (the site's current event). The Advanced section (codeword override,
  only-during-event, test item, practice board) was removed 2026-12-14: drops count only while the event runs.
- Hub name is "The Syndicate" (displayName); the config group stays `syndicatebingo` so installs keep settings.

## Test flow for the user
1. Make a test event current (test events may be current since 2026-12-14):
   `node ../syndicate-bingo/scripts/bingo.mjs current test-lab`, on the practice board, running now.
2. Put the testers' RSNs on its teams. Switch `current` back to the real event before it starts.
3. Restart it: `node ../syndicate-bingo/scripts/bingo.mjs restart test-lab`.
4. The user kills chickens and cows; tiles, popups and the site update within seconds.
5. Teammate popups: add a test drop for RedTester1 with `bingo.mjs testdrop`.

## Plugin Hub (approved and merged 2026-12-14, PR runelite/plugin-hub#21430)
1. Push this repo, public, under the user's GitHub. The README is the Hub listing text.
2. Fork runelite/plugin-hub and add `plugins/syndicate-bingo` containing two lines:
   - `repository=https://github.com/<user>/<repo>.git`
   - `commit=<full sha>`
3. Open the PR, ending the description with `Generated-by: Claude Code`.
4. Updates: bump `commit=` in a new PR.

## Drop points (live since 2026-12-16)
- `PointsSender` + config section "Drop points" (`points` switch, off by default with the warning; `pointsCode`).
- Link: one-time code -> `POST /api/points/link` {code, rsn, accountHash} -> {linkId, key, rsn, minValue}.
  Stored per account in config key `pointsLink_<accountHash>` (never shown, never sent again).
- Drops: `POST /api/points/drop`, headers x-link, x-ts, x-sig = hex HMAC-SHA256(key, ts + "." + body).
  The server prices items itself and decides points; the plugin only skips items under `minValue`. `kind`: `item`,
  `fixed` (untradeables with set points, listed in `PointsSender.FIXED_ITEMS`) or `pet` (empty item = name unknown). Pets are named by the game's own
  clan broadcast about this player (CLAN_MESSAGE, never typed chat, never other players), else the collection log line.
  The set points live in the bot, which sends them to the server.
- Server: https://osrsthesyndicate.netlify.app (Projectssyndicate-site, its own runbook). The bot collects from it outbound only.
  Override for the local test server with `-PpointsApi=...` on `./gradlew run`.
- Test: `node tools/points-test-server.mjs` (1 gp = 1 point; `--real` = 1 per 1M), page at http://localhost:8787,
  then `./gradlew run -PpointsApi=http://localhost:8787`. Data in tools/.points-test (git-ignored).
- Optional Discord output for testing: put a webhook URL in tools/.points-test/webhook.txt (git-ignored). Test only;
  the live version posts as the bot, and points never come from reading Discord messages.
- Tested in game 2026-12-06 (link, drops, unlinked alt, server down then resend, Discord cards): all passed.
