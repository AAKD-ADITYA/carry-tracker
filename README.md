# Carry Tracker

A client-side Fabric mod (Minecraft 26.2) for Hypixel Skyblock **carriers**. It keeps count of every client's carries, works out what each client owes, and detects finished runs and coin payments from chat. Everything stays on your computer.

> **Status: beta.** Dungeons, Kuudra (T1 to T3), Revenant and Tarantula slayers and the Crimson Isle mini bosses have been tested in game. Other slayers and Kuudra tiers use the same logic but need more testing. Bug reports are welcome.

Not affiliated with Hypixel, Skyblocker or SkyHanni. The mod only reads chat, the sidebar and nearby entities, and saves its data in one file in your Minecraft config folder. It makes no network connections. The one message it can send is an optional `/pc` progress line, off by default. Check Hypixel's current mod rules yourself.

## Features

- Per-client counters for dungeons, slayers, Kuudra and Crimson Isle carries.
- Your own prices per server and per type (floor and score, boss and tier, bulk sizes). Nothing is preset.
- Automatic run detection and automatic payment detection from trades.
- Tracks what each client owes, has paid and has as credit. Handles refunds.
- Several clients on the same floor or boss are counted together, each with their own counter.
- A screen with Clients, History and Settings tabs, plus a small HUD.
- Quiet by design: it only speaks up for clients you are actually carrying.

## Quick start

1. Install the mod together with Fabric API.
2. Press `]` or type `/carry` to open the screen.
3. Open **Rates** and add your prices. Pick a server name, a floor or boss, a score or tier, and a price. You can also type your own key.
4. In **Clients**, press **+ Add client**. Pick the server and click a rate from the list under the Type box.
5. Carry. Runs are counted when they finish, trades add runs at your rate, and the HUD shows who is left.

## What it helps with

| Carry | What the mod does for you |
|---|---|
| **Dungeons** | Counts finished runs for every client on that floor. |
| **Slayers** | Counts boss kills for the right client and tier. |
| **Kuudra** | Counts runs for the right tier. |
| **Crimson Isle** | Counts Ashfang, Magma Boss, Bladesoul, Barbarian Duke X and Mage Outlaw kills. |
| **Payments** | Turns trades into ordered runs at your rates and tracks what is owed. |

You can carry several clients at once, and each keeps their own counter. The mod stays quiet about anyone you are not carrying.

## Client types

- **Dungeons:** `F1` to `F7`, `M1` to `M7`, optionally with a minimum score, such as `M5 S`.
- **Kuudra:** `t1` to `t5`.
- **Slayers:** `rev5`, `tara5`, `sven4`, `eman4`, `blaze3`, `vamp5`.
- **Crimson Isle:** `ashfang`, `magma`, `bladesoul`, `duke`, `mage`, `miniboss`.

## Tickets, payments and switching

- When a client finishes, the mod asks in chat if the ticket is closed, with clickable buttons.
- If a client who finished pays again, it asks whether to continue with the **same order**, or to **change it in the GUI** so you can pick a new floor.
- Payments from people who are not clients wait under **Payments** until you assign them in the GUI.
- To move a client to another floor on the same ticket (M1 to M2), open them in the GUI and use the type picker with **Switch**. Unused runs become credit.
- **History** shows earnings and runs by session, day, week or all time, and can export a CSV.

## Commands and keys

Most of the mod is used through the screen. A few commands remain:

| Command | What it does |
|---|---|
| `/carry` | Open the screen |
| `/carry add <name> <server> <type> <count>` | Add a client |
| `/carry select <name>`, `next` | Choose or cycle the active client |
| `/carry inc`, `dec`, `undo` | Correct a count by hand |
| `/carry switch <name> <type> [runs]` | Move a client to another floor or tier |
| `/carry ticket closed\|open <name>` | Close or reopen a ticket |
| `/carry rate`, `rate set <server>`, `rate import` | Open the rates screen, or import a `rates.txt` |

Keys (rebindable): `]` open the screen, `Page Up` +1 run, `Page Down` -1 run, `End` next client, `Home` send the active client's progress to party chat.

## Troubleshooting

Hypixel's text can change. If something stops counting or counts wrongly, open an issue and include a screenshot of the chat line and what you expected to happen.

## Build

Needs Java 25 and the Gradle wrapper files included in this repository.

1. Run `./gradlew build` (Windows: `.\gradlew build`).
2. Put `build/libs/carry-tracker-<version>.jar` (not the `-sources` one) in your mods folder, next to Fabric API for 26.2.

## License

All rights reserved. The code is public so you can read it and report issues, but copying, modifying or redistributing it needs the author's permission. See `LICENSE`.
