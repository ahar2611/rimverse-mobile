# Built in (Core + Extras) on the Mods page

Approved Dec 14, 2026. Canvas: https://claude.ai/artifact/EAVTX1UUbmM3ox1YBr5W9q

![Built in](built-in-extras.png)

- The Mods page starts with a **Built in** card, then **Your mods** (Workshop mods only).
- **Core**: Rimverse Mobile UI ("Makes the game touch-friendly") and Harmony ("Always up to date"), each with a "Built in" badge and no switch. In Developer mode the real switches show there instead.
- **Extras**: six groups of features built in from popular mods, all ON by default. Each row has a two-tone icon, our own name, an "Inspired by …" credit and a switch. Tap a row for what it adds.
- A group **steps aside** while the real mod is on: its switch shows off and can't be turned on, with "Off while <mod> is on". The launcher only shows that for groups whose mod-side check exists (`BuiltInExtras.Group.asideIds`).
- The game reads the switches at start through the bridge (bridge 11):

```c
int rd_clr_get_extras(void);   // -1 = not told (older launcher): every group on
```

| Bit | Group | Inspired by | Mod side |
|---|---|---|---|
| 0 | Bill and research tools | Dubs Mint Menus, Nice Bill Tab | In-Game UI |
| 1 | Colonist warnings | RimHUD | In-Game UI |
| 2 | Group orders | Achtung! | Mod Support |
| 3 | Build sorting | Better Architect Menu, Dubs Mint Menus | Mod Support |
| 4 | Gear and health details | RPG Style Inventory, Nice Inventory Tab, Quality Colors | In-Game UI |
| 5 | Plant planner | Nice Plants Menu | Mod Support |

Switches are saved as `pd_extra_<id>` (they travel with the phone backup). A change takes effect at the next game start.
