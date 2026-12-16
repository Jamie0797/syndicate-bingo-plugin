# The Syndicate

The plugin for the Syndicate clan: clan bingo and drop points. Your tile drops are tracked automatically, screenshotted with proof, and
shown on your team's board, in game and on the website.

## Setup

1. Install **The Syndicate** from the Plugin Hub.
2. In its settings, turn on **Connect to The Syndicate**.

That's it. The codeword appears on screen by itself when the event starts.

## What it does

- **Tracks tile drops**: boss loot, raid and minigame chests, pets and new collection log slots that count
  for a bingo tile are sent to the clan's bingo site.
- **Takes the proof screenshot** with the event codeword, your name and the UTC time on screen.
- **Popups** when you or a teammate complete a tile, and progress on set tiles (for example 3 / 5 Barrows).
- **Team board in the sidebar**: your team's tiles, score and who got what. Updates within seconds.
- **Stays quiet** about tiles your team has already completed.
- **Clan drop points** (optional, separate switch): your own valuable drops and pets earn points on the clan's
  leaderboard. Each account is linked once with a one-time code from the clan Discord (the **Get plugin code** button).

## Settings

| Setting | Default | What it does |
|---|---|---|
| Connect to The Syndicate | Off | Turns the plugin on for the bingo. Shows RuneLite's third-party server warning. |
| Show codeword overlay | On | Codeword, your name and UTC time on screen during the event. |
| Screenshot tile drops | On | Saves a screenshot to your RuneLite screenshots folder and attaches it to the drop. |
| Popups | On | Tile complete and progress popups. |
| Chat messages for drops | On | A line in your own chat box for each tile drop, with the bingo points it is worth. |
| Track drop points | Off | Sends your own valuable drops and pets to the clan site for drop points. Shows RuneLite's third-party server warning. |
| Link code | | Paste the one-time code from the clan Discord while logged in. Clears itself once linked. |

## Data and privacy

Only while **Connect to The Syndicate** is on, the plugin talks to `syndicate-bingo.netlify.app`, the clan's
bingo site:

- **Downloads** the bingo board, the event codeword (only during the event) and your own team's progress.
- **Sends**, for drops that count for a tile: your RSN, the item, the quantity, the time, and the screenshot.
- **On login**: your RSN and a random install key made on first connect, so only your computer can send drops
  for your RSN.

Only while **Track drop points** is on, the plugin talks to `osrsthesyndicate.netlify.app`, the clan's site:

- **Linking (once per account)**: the one-time code, your RSN and RuneLite's account ID for the logged-in account,
  so the link belongs to that account only. The site answers with a private key kept in your RuneLite settings.
- **Sends**, for each of your own drops worth at least the clan's minimum, pets, and a few untradeable items the clan
  gives set points for (such as dusts and mutagens): the item, quantity, its value, what dropped it and the time,
  signed with that key so nobody else can send drops for you.

To name a new pet it also looks for the game's own clan broadcast about you. Broadcasts about anyone else are ignored.

It sends nothing else: no account details, no bank or inventory, nothing about other players. Drops are only
accepted from players on a bingo team. As with any website, the server can see your IP address. That is what
RuneLite's warning on the Connect setting is about.

## For clan admins

Events, teams and drop reviews are managed on the bingo site's staff page. Players who change PC may need an
admin to reset their RSN link (Staff, then Plugin players).

## License

BSD 2-Clause. See `LICENSE`.
