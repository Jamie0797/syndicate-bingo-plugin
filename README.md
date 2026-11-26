# Syndicate Bingo (RuneLite plugin)

Clan bingo helper for the Syndicate clan. This is the player plugin, separate from the private Syndicate Clan admin plugin.

- Downloads the current board's tile list from https://syndicate-bingo.netlify.app/api/board. This is opt-in: off by default, with RuneLite's standard third-party warning.
- Flags your own loot that counts for a tile: NPC drops, raid and other chests, pets, and new collection log slots. It posts a chat line naming the tile.
- Takes a full-client screenshot two ticks after a flagged drop, into the RuneLite screenshots folder under `Syndicate Bingo`.
- Shows an overlay with the event codeword, your name and the UTC date and time, so every screenshot carries proof of when it was taken.

Not yet: sending drops to the site. That comes with account linking (phase 2/3).

## Development

JDK 11. Run the dev client with `./gradlew run` (`gradlew.bat run` on Windows), then log in using RuneLite's "Using Jagex Accounts" guide.

## Testing without a real tile drop

Settings > Syndicate Bingo > Advanced > **Test item**: type an everyday item
(for example `Bones`). Getting that item as loot then posts the chat line and
takes the screenshot, even with the board download off and outside the event.
Clear the box afterwards.
