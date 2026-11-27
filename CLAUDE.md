@AGENTS.md

# Syndicate Bingo plugin - runbook for Claude

Public RuneLite plugin for the clan bingo. Site and API: `..\syndicate-bingo` (its own CLAUDE.md).

## Never
- Interact with RuneScape through screen or input tools. Only the user tests in-game.
- Add anything from the AGENTS.md forbidden list. The "Connect to Syndicate Bingo" switch must stay off by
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
- `DropSender` - all HTTP:
  - `/api/plugin/register` and `/api/plugin/drop` (with a JPEG screenshot)
  - `/api/plugin/progress` (own team board) and `/api/plugin/changed` (CDN-cached stamp, every 15 s)
- `BingoPanel` - sidebar team board.
- `BingoPopupOverlay` - tier-coloured popups.
- `BingoOverlay` - codeword, name and UTC time overlay.
- The board comes from `/api/board` (the current event), or `?slug=test-lab` when the Advanced "Practice board"
  setting is on.

## Test flow for the user
1. Practice board on.
2. test-lab on the practice board: `node ../syndicate-bingo/scripts/bingo.mjs board test-lab practice`.
3. Restart it: `node ../syndicate-bingo/scripts/bingo.mjs restart test-lab`.
4. The user kills chickens and cows; tiles, popups and the site update within seconds.
5. Teammate popups: add a test drop for RedTester1 with `bingo.mjs testdrop`.

## Plugin Hub submission (not done yet; needs the user's GitHub account)
1. Push this repo, public, under the user's GitHub. The README is the Hub listing text.
2. Fork runelite/plugin-hub and add `plugins/syndicate-bingo` containing two lines:
   - `repository=https://github.com/<user>/<repo>.git`
   - `commit=<full sha>`
3. Open the PR, ending the description with `Generated-by: Claude Code`.
4. Updates: bump `commit=` in a new PR.
