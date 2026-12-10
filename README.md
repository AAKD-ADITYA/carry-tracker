# Carry Tracker

A client-side Fabric mod (Minecraft 26.2) for Hypixel Skyblock **carriers**. It counts carries per client, works out what each client is owed, and detects finished runs and coin payments from chat. Everything stays on your computer.

Not affiliated with Hypixel, Skyblocker or SkyHanni. It only reads chat, the sidebar and nearby entities. The one thing it can send is the optional `/pc` progress message, which is off by default. Check Hypixel's current mod rules yourself.

## Quick start

1. Install with Fabric API. Press `]` or type `/carry` to open the Carry Tracker screen (Clients, History, Settings). Most things are done there with buttons.
2. Add your prices: `/carry rate set <server>` opens a guided screen (dungeon floor and score, slayer boss and tier, Kuudra tier, Crimson Isle boss, bulk size, price). Nothing is preset, every carrier adds their own.
3. Add a client: `/carry add <name> <server> <type> <count>`, for example `/carry add Steve myserver "M5 S" 3`.
4. Carry. Runs are counted when they finish, payments by trade add runs at your rate, and the HUD shows who is left.

## What is detected

| Carry | How |
|---|---|
| Dungeons | Result screen: floor, score and boss kill. One run counts for every client on that floor whose minimum score was reached. |
| Slayers | `LOOT SHARE ... assisting <client>`, checked against the boss family and tier your client bought (name tag, mob type, health). |
| Kuudra | `KUUDRA DOWN!` plus the tier from the sidebar (`Kuudra's Hollow (T4)`). |
| Crimson Isle | Ashfang, Magma Boss, Bladesoul, Barbarian Duke X, Mage Outlaw kills. |
| Payments | Trade lines: coins you receive add runs at the client's rate, coins you send settle refunds. |
| Secrets | Skyblocker's "found N secrets" line, added to the clients in that run. |

With several clients on the same floor or boss, each keeps their own counter. If you can see only some of them nearby, only those are counted (setting: *Count nearby clients only*).

## Client types

Dungeons `F1`..`F7`, `M1`..`M7`, optionally a minimum score, `Kuudra` `t1`..`t5`, slayers `rev5`, `tara5`, `sven4`, `eman4`, `blaze3`, `vamp5`, Crimson `ashfang`, `magma`, `bladesoul`, `duke`, `mage`, `miniboss`. A client can switch floor inside one ticket with `/carry add <name> <server> M2 <count>`.

## Tickets, bulk prices and refunds

When a client finishes, the mod asks in chat if the ticket is closed (clickable buttons). If it stays open and they buy more, earlier runs are repriced to the bulk rate and any refund due is shown. Open a client in the Clients tab to see what is owed, mark payments, close the ticket or edit details. The History tab shows earnings and runs by session, day, week or all time.

## Rates

`/carry rate set <server>` (or `Rates...` in the settings screen). Power users can type `/carry rate set <server> <key> <price>` or import a `rates.txt` (see the file for the format) with `/carry rate import`. The mod answers `Used for: ...` so you can see what a key means.

## Troubleshooting

- Hypixel text can change. If something stops counting, those two files show what the mod saw.

## Build

Needs Java 25 and the Fabric Gradle wrapper files (`gradlew`, `gradlew.bat`, `gradle/wrapper`, as in the Fabric example mod).

1. Run `./gradlew build` (Windows: `.\gradlew build`).
2. Put `build/libs/carry-tracker-<version>.jar` (not the `-sources` one) in your mods folder, next to Fabric API for 26.2.

## License

All rights reserved. The code is public so you can read it and report issues, but copying, modifying or redistributing it needs the author's permission. See LICENSE.
