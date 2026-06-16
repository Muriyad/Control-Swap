# Control Swap (Fabric mod)

Server-side Fabric mod for **Minecraft 26.1.2**. One shared character per team;
control rotates between team members on a timer. Run two (or more) teams at once
and you get "2 teams of 3 controlling 2 characters." The non-driving members are
camera-locked spectators; the live driver is the body, and the body's full state
is carried across each handoff.

Works with **vanilla clients** — only the server needs the mod.

## Features

- **Teams (groups).** Each group is one character controlled by an ordered list
  of players. Any number of groups run in parallel.
- **Full shared-state handoff** on each swap: inventory, armor, offhand, ender
  chest, health, hunger/saturation, XP, status effects, air, fire, fall
  distance, position + rotation, velocity, and dimension.
- **Edge cases handled:**
  - *Death* — announced; the respawned driver resumes as the body (vanilla
    keepInventory rules apply).
  - *Dimension change* — spectators are pulled into the driver's dimension and
    re-locked each tick.
  - *Sleeping* — the body is woken before a handoff; only the driver counts
    toward the sleep vote (spectators don't).
  - *Crawling/poses* — handled implicitly: the next driver is teleported onto the
    exact spot, so a low ceiling forces the same crawl.
  - *Disconnects* — if the driver logs off, control passes to the next online
    member; if nobody's online the group pauses.
- **Per-team settings** — each team has its own:
  - *Turn length* (`period`, default 600 ticks = 30s) — set globally or per team.
  - *Spectator blindness* (`blindness`, default off) — a dark fog while spectating,
    toggled globally or per team.
- **Shared team spawn point.** The team controls one body, so it shares one respawn
  point: whenever a member sets a spawn (bed, respawn anchor, `/spawnpoint`) it's
  copied to the whole team, so the body always respawns in the same place no matter
  who was driving when it died.
- **Status-aware HUD** — the spectator HUD recolors the driver's hearts for poison,
  wither and freezing, and the hunger bar for the Hunger effect, just like vanilla.
- **Now/Next indicator** — a per-team boss bar (`current ▶ next ⏱ 12s`, draining
  progress) shown **only to that team's members**.
- **Team color-coding (applied as soon as a player joins a team):**
  - *Nametags* (above the body) and the *chat name* show in the team color (via a vanilla
    scoreboard team — works on vanilla clients).
  - *Tab list* — members appear as their own name in their team color, grouped and sorted by
    team (the mod's client makes each team fully contiguous).
  - During a game, death/advancement messages and chat use the team **name**; join/leave
    messages always name the actual player.
- **Locator bar** — a team is one shared, co-located body, so its single waypoint is hidden from
  its *own* members (it'd just sit on top of them), but every *other* team still shows up as one
  waypoint on the bar. Implemented server-side in `LivingEntityWaypointMixin` (drops the
  waypoint connection between same-team members). For spectators, the locator bar and the driver's
  XP bar share the vanilla contextual-bar slot just like vanilla: the locator bar shows when other
  teams are present, and the XP bar takes the slot when there are no other teams or the driver has
  just picked up XP (a brief priority window — `SpectatorHudState` / `GuiContextualBarMixin`).
- **Chest-GUI rotation editor** — `/controlswap order <team>` opens a server-side
  chest of player heads; left-click moves a player earlier, right-click later.

## Toolchain (Minecraft 26.1)

26.1 is the first **un-obfuscated** Minecraft release, so the build differs from
older Fabric mods:

- Plugin `net.fabricmc.fabric-loom` `1.16-SNAPSHOT` (the non-remapping Loom).
- **No `mappings` dependency** — the game already uses official Mojang names.
- Dependencies use plain `implementation`, not `modImplementation`; the build
  task is `jar`, not `remapJar`.
- Fabric Loader `0.19.3`, Fabric API `0.151.0+26.1.2`.
- **Java 25** (26.1.2 requires it) and **Gradle ≥ 9.4**.

## Build

Needs JDK 25 and Gradle ≥ 9.4. With `JAVA_HOME` pointing at a JDK 25:

```bash
./gradlew build      # Windows: gradlew.bat build
```

The mod jar lands in `build/libs/controlswap-1.0.0.jar`. Drop it (plus Fabric
API) into your server's `mods/` folder.

## Usage

All commands require op (permission level 2).

Team names and colors tab-complete (autofill) as you type.

```
/controlswap create <team> [color]        # color = a vanilla color name, e.g. red, blue, pink (autofills)
/controlswap addplayer <team> <players>   # @-selectors or names
/controlswap removeplayer <players>
/controlswap order <team>                 # open the chest GUI to set rotation order
/controlswap start [team]                 # start one group, or all
/controlswap stop  [team]
/controlswap period [team] <ticks>        # turn length for one team, or (no team) all teams + default
/controlswap blindness [team] <on|off>    # spectator blindness for one team, or all teams + default
/controlswap status
```

Example — two teams of three:

```
/controlswap create red red
/controlswap create blue blue
/controlswap addplayer red Alice Bob Carol
/controlswap addplayer blue Dan Erin Frank
/controlswap order red          # arrange the rotation, then close
/controlswap order blue
/controlswap period 400         # 20-second turns
/controlswap start
```

## How it maps to the requirements

| Requirement              | Where |
|--------------------------|-------|
| Teams controlling chars  | `Group` / `GroupManager` (one shared body per group) |
| Inventory/health/etc.    | `SharedBodyState.captureFrom` / `applyTo` |
| Death / respawn          | `GroupManager.onPlayerDeath` / `onPlayerRespawn` |
| Dimension change         | `onPlayerChangeWorld` + `enforce` world-sync |
| Sleeping / crawling      | `swap` (stopSleeping) + teleport-onto-spot |
| Per-team blindness       | `Group.spectatorBlindness` → HUD `blind` flag + `FogRendererMixin` |
| Shared team spawn point  | `ServerPlayerMixin` → `GroupManager.onRespawnConfigSet` / `shareRespawn` |
| Status-aware HUD         | `sendHud` flags → `SpectatorHudElement` heart/hunger sprites |
| Now/Next indicator       | `updateBossBar` (audience reconciled to team members only) |
| Chest-GUI order editor   | `gui/OrderGui` |
| Per-team timer           | `Group.periodTicks` + `/controlswap period [name] <ticks>` |

Persistence (group definitions) is stored as `controlswap.json` in the world
folder via `game/ConfigStore`.
