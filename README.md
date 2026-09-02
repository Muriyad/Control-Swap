# Control Swap (Fabric mod)

Server-side Fabric mod for **Minecraft 26.2**. One shared character per team;
control rotates between team members on a timer. Run two (or more) teams at once
and you get "2 teams of 3 controlling 2 characters." The non-driving members are
camera-locked spectators; the live driver is the body, and the body's full state
is carried across each handoff.

Both the server and clients need the mod.

## Features

- **Teams (groups).** Each group is one character controlled by an ordered list
  of players. Any number of groups run in parallel.
- **Full shared-state handoff** on each swap: inventory, armor, offhand, ender
  chest, health, hunger/saturation, XP, status effects, air, fire, freeze progress,
  attack cooldown, fall distance, position + rotation, velocity, and dimension.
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
  - *AFK members* — bench a player with `/controlswap bench <player> true` so they're
    removed from the rotation (they stay a spectator); `false` puts them back. Benching
    the live driver hands control off immediately.
- **Shared advancements.** The team shares one set of advancements: an advancement the
  driver earns is mirrored onto the whole team, so it's announced once (with the team
  name) and the next driver never re-earns it after a swap.
- **Per-team settings** — each team has its own:
  - *Turn length* (`period`, default 600 ticks = 30s) — set globally, per team, or per
    player: give one member 5-second turns while the rest keep 30, and each turn runs
    the length of whoever is holding the wheel.
  - *Spectator blindness* (`blindness`, default off) — a dark fog while spectating,
    toggled globally or per team.
- **Shared team spawn point.** The team controls one body, so it shares one respawn
  point: whenever a member sets a spawn (bed, respawn anchor, `/spawnpoint`) it's
  copied to the whole team, so the body always respawns in the same place no matter
  who was driving when it died.
- **Real driver HUD for spectators** — instead of a reconstructed overlay, spectators see the
  *actual* vanilla HUD driving the driver's body: hotbar, hearts (damage/heal flashes, poison/
  wither/freezing tints), hunger (rotten sprites under the Hunger effect), armor, air with bubble
  pops, XP/locator bar, mount health + jump-charge bar, the crosshair with the live
  **attack-cooldown indicator**, and the first-person hand in the driver's skin — swinging,
  dipping on hits/misses/item swaps (with vanilla's exact triggers), and playing item-use
  animations (bow draw, eating, shield, spyglass). Screen overlays (fire, underwater) follow the
  driver too. It works by unlocking the survival HUD render path for the spectator and mirroring
  the driver's live state onto the local player, so third-party HUD mods that read the local
  player (e.g. **AppleSkin**) render for spectators too. Requires the mod on the client (vanilla
  clients still play normally, just without the enhanced spectator HUD).
- **Now/Next indicator** — a per-team boss bar (`current ▶ next ⏱ 12s`, draining
  progress) shown **only to that team's members**.
- **Team color-coding (applied as soon as a player joins a team):**
  - *Nametags* (above the body) and the *chat name* show in the team color (via a vanilla
    scoreboard team — works on vanilla clients).
  - *Tab list* — members appear as their own name in their team color, grouped and sorted by
    team (the mod's client makes each team fully contiguous).
  - During a game, death and advancement messages use the team **name**; chat messages and
    join/leave messages always name the actual player (in the team color).
- **Locator bar** — a team is one shared, co-located body, so its single waypoint is hidden from
  its *own* members (it'd just sit on top of them), but every *other* team still shows up as one
  waypoint on the bar. Implemented server-side in `LivingEntityWaypointMixin` (drops the
  waypoint connection between same-team members). Spectators get the vanilla locator bar for the
  other teams unchanged.
- **Chest-GUI rotation editor** — `/controlswap order <team>` opens a server-side
  double chest of player heads; left-click moves a player earlier, right-click later.
  Online members in the rotation sit in the top section (the only reorderable ones); offline
  and benched members appear greyed-out in their own labelled sections below, each shown only
  when it has anyone. A section with more than nine members shows ◀ / ▶ arrows on the row ends
  to scroll through them.

## Toolchain (Minecraft 26.2)

26.1+ is **un-obfuscated**, so the build differs from older Fabric mods:

- Plugin `net.fabricmc.fabric-loom` `1.16-SNAPSHOT` (the non-remapping Loom).
- **No `mappings` dependency** — the game already uses official Mojang names.
- Dependencies use plain `implementation`, not `modImplementation`; the build
  task is `jar`, not `remapJar`.
- Fabric Loader `0.19.3`, Fabric API `0.153.0+26.2`.
- **Java 25** (26.2 requires it) and **Gradle ≥ 9.4**.

## Build

Needs JDK 25 and Gradle ≥ 9.4. With `JAVA_HOME` pointing at a JDK 25:

```bash
./gradlew build      # Windows: gradlew.bat build
```

The mod jar lands in `build/libs/`. Drop it (plus Fabric
API) into your server's `mods/` folder.

## Usage

All commands require op (permission level 2).

Team names and colors tab-complete (autofill) as you type.

```
/controlswap create <team> [color]        # color = a vanilla color name, e.g. red, blue, pink (autofills)
/controlswap addplayer <team> <players>   # @-selectors or names
/controlswap removeplayer <players>
/controlswap bench                        # list who is currently benched
/controlswap bench <players> <true|false> # bench/un-bench AFK members from the rotation
/controlswap order <team>                 # open the chest GUI to set rotation order
/controlswap start [team]                 # start one group, or all
/controlswap stop  [team]
/controlswap period                       # list the default, every team's period, and per-player ones
/controlswap period <ticks>               # turn length for all teams + the default
/controlswap period <team> <ticks>        # turn length for one team
/controlswap period <team> <players> <ticks|reset>  # one player's own turn length
/controlswap blindness [team] <on|off>    # spectator blindness for one team, or all teams + default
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
/controlswap period red Alice 100   # ...but Alice only drives for 5s at a time
/controlswap start
```
