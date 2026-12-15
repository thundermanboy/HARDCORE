# HardcoreLives

A Spigot plugin for an eight-life Hardcore SMP, with one life regenerated every 24 hours while below the maximum, PvP life stealing, and an automatically pasted, protected SakuraSpawn waiting hub.

## Features

- New players begin with 8 lives; maximum lives are configurable (default 8).
- Every death removes one life.
- A player who kills another player steals one life only when the killer is below the maximum. If the killer is already full, the victim still loses a life and no one receives it.
- Natural/environmental deaths never transfer a life.
- When a player reaches 0 lives, they are kept out of survival and sent to `HardcoreHub` in Adventure mode.
- A boss bar counts down to the next life. When the player has at least one life, `/hardcore start` returns them to survival.
- Life regeneration is based on a 24-hour timer and continues while the player is offline. Players at the maximum do not bank extra lives.
- SakuraSpawn is bundled with the plugin and pasted into a dedicated void world once. The pasted structure is not duplicated on every restart.
- In the hub, only players in Creative mode can break/place blocks or use containers and interactables. Non-Creative players are protected from damage, explosions, fire, mobs, and item interactions.
- Players with lives cannot enter the hub unless they are an admin; players with 0 lives cannot teleport out to survival.
- Each player has a floating `❤ current/max lives` counter above their head. It follows them and updates automatically as lives change.
- The survival world can use Minecraft's native Hardcore heart HUD. This is a world-wide Hardcore setting (not a per-player toggle) and locks that world's difficulty to Hard.

The schematic contains saved dropped items and hostile mobs; those entities are intentionally not recreated. Its block structure is pasted. Its saved chest/hopper inventories were empty.

## Installation

1. Build with Java 25 and Maven, or push this project to GitHub and let the included Actions workflow build it.
2. Download `HardcoreLives.jar` from the workflow artifact.
3. Put the JAR in the server's `plugins` folder.
4. Restart the server. The plugin creates `HardcoreHub` and automatically pastes SakuraSpawn.
5. Set the survival return location with `/hardcore setspawn` from the desired survival spawn.
6. If needed, use `/hardcore hub`, switch to Creative, fly to the desired waiting spot, and run `/hardcore sethub`.

## Commands

| Command | Description | Permission |
|---|---|---|
| `/hardcore` | Shows help and your current lives | Everyone |
| `/hardcore start` | Returns to survival if you have at least 1 life | Everyone |
| `/hardcore lives <player>` | Checks an online player's lives | Everyone |
| `/hardcore give <player> <amount>` | Gives lives to an online or previously joined player (up to the maximum of 8) | `hardcore.admin` |
| `/hardcore set <player> <amount>` | Sets an online or previously joined player's lives (0–8) | `hardcore.admin` |
| `/hardcore hub` | Teleports an admin to SakuraSpawn | `hardcore.admin` |
| `/hardcore sethub` | Saves the current hub waiting location | `hardcore.admin` |
| `/hardcore setspawn` | Saves the current survival return location | `hardcore.admin` |
| `/hardcore reload` | Reloads config.yml | `hardcore.admin` |

## Configuration

`plugins/HardcoreLives/config.yml`:

- `max-lives`: default `8`
- `life-regeneration-hours`: default `24`
- `hub-world`: default `HardcoreHub`
- `hub-paste-x/y/z`: schematic paste origin
- `hub-spawn`: initial waiting location (can be set in-game)
- `survival-world`: fallback survival world name
- `enable-hardcore-hearts`: default `true`; enables native Hardcore hearts for everyone in the survival world and locks its difficulty to Hard
- `paste-blocks-per-tick`: number of blocks pasted per server tick (default 4000)

Player lives and regeneration timestamps are stored in `plugins/HardcoreLives/players.yml`.

## Build locally

```bash
mvn --batch-mode clean package
```

The output is `target/HardcoreLives.jar`.
\n\n### Standalone hub command\n\n- `/hub` — Teleports eliminated players to SakuraSpawn. Admins with `hardcore.admin` may use it at any time. Anyone sent there is placed in Adventure mode. Admins can return with `/hardcore start` if they have at least one life.\n