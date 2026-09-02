package com.controlswap.game;

import com.controlswap.mixin.CooldownInstanceAccessor;
import com.controlswap.mixin.ItemCooldownsAccessor;
import com.controlswap.mixin.PlayerSleepAccessor;
import com.controlswap.net.BodyCooldownsPayload;
import com.controlswap.net.BodySleepPayload;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.DriverDeathPayload;
import com.controlswap.net.SwapCountdownPayload;
import com.controlswap.net.TeamHintsPayload;
import com.controlswap.share.TeamMode;
import com.controlswap.share.TeamMode.Mode;
import com.controlswap.net.SpectatorHudPayload;
import com.controlswap.share.EquipMap;
import com.controlswap.share.SharedEnder;
import com.controlswap.share.SharedInv;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class GroupManager {
    private final MinecraftServer server;
    private final Map<String, Group> groups = new LinkedHashMap<>();

    // UUID → last-seen player name, so offline members still resolve to a real name in the GUI and
    // listings (26.2 removed the GameProfileCache accessor we'd otherwise query). Persisted.
    private final Map<UUID, String> nameCache = new HashMap<>();

    // Defaults applied to newly-created groups and by the no-team-name command forms.
    // Each running group uses its OWN Group.periodTicks / Group.spectatorBlindness, and each
    // member may further override the period for their own turns (Group.memberPeriods).
    private int defaultPeriodTicks = 600;
    private boolean defaultBlindness = false;
    // Adventure-map mode: when true, entity selectors (@a/@e/@p/@s/…) treat each running team as a
    // single "player" by collapsing every team member onto that team's live driver (the shared body)
    // and dropping the hidden spectators. Map logic then targets the body, never the individuals.
    private boolean treatTeamAsPlayer = true;

    // Guards the ServerPlayerMixin setGameMode hook: true while WE are setting a member's gamemode
    // (rotation bookkeeping), so only EXTERNAL changes (/gamemode, map command blocks) are recorded
    // as the team's gamemode.
    private boolean applyingGameMode = false;
    private int hudTick = 0; // throttles spectator-HUD packets

    // Guards against re-entrant respawn propagation: setting one member's respawn point
    // (below) triggers the ServerPlayer mixin again on each teammate. See shareRespawn.
    private boolean propagatingRespawn = false;

    // Three spaces (~12px) reserved in the boss-bar text before each player name: the client
    // draws the 8px face at the left and leaves a ~4px gap before the name (BossHealthOverlayMixin).
    private static final String FACE_SLOT = "   ";

    // Ticks to keep re-seating a spectator on the driver's vehicle after a transition (dimension
    // change / reconnect / respawn). Long enough (5s) to outlast destination chunk generation (e.g.
    // a first nether-portal trip), after which the client has the vehicle and the re-seat sticks.
    private static final int RESEAT_TICKS = 100;

    public GroupManager(MinecraftServer server) {
        this.server = server;
    }

    public Collection<Group> groups() {
        return groups.values();
    }

    public Group group(String name) {
        return groups.get(name.toLowerCase(Locale.ROOT));
    }

    /** The default turn length newly-created teams are seeded with. */
    public int periodTicks() {
        return defaultPeriodTicks;
    }

    /**
     * Set the default and apply it to every group (the no-team-name command form).
     * Per-member overrides are deliberately left alone — they're set one at a time and clearing them
     * from here would silently undo that; {@link #clearPeriodTicks} is how they go away.
     */
    public void setPeriodTicks(int ticks) {
        defaultPeriodTicks = Math.max(20, ticks);
        for (Group g : groups.values()) {
            g.periodTicks = defaultPeriodTicks;
            clampTimer(g);
        }
        save();
    }

    /** Set one team's turn length (members with their own period keep it). */
    public void setPeriodTicks(Group g, int ticks) {
        g.periodTicks = Math.max(20, ticks);
        clampTimer(g);
        save();
    }

    /** Give one member their own turn length, overriding the team's. */
    public void setPeriodTicks(Group g, UUID member, int ticks) {
        g.memberPeriods.put(member, Math.max(20, ticks));
        clampTimer(g);
        save();
    }

    /** Drop one member's own turn length, putting them back on the team's. Returns false if they had none. */
    public boolean clearPeriodTicks(Group g, UUID member) {
        if (g.memberPeriods.remove(member) == null) return false;
        clampTimer(g);
        save();
        return true;
    }

    /**
     * Re-clamp a running team's live timer to the current driver's period, so a period LOWERED
     * mid-turn takes effect on that turn instead of only on the next one. A raised period is left
     * for the next handoff — stretching the turn already in progress would be a surprise.
     */
    private void clampTimer(Group g) {
        if (!g.running) return;
        int period = g.currentPeriod();
        if (g.timer > period) g.timer = period;
    }

    /** Set the default and apply it to every group (the no-team-name command form). */
    public void setSpectatorBlindness(boolean value) {
        defaultBlindness = value;
        for (Group g : groups.values()) g.spectatorBlindness = value;
        save();
    }

    /** Set one team's spectator-blindness toggle. */
    public void setSpectatorBlindness(Group g, boolean value) {
        g.spectatorBlindness = value;
        save();
    }

    public boolean treatTeamAsPlayer() {
        return treatTeamAsPlayer;
    }

    public void setTreatTeamAsPlayer(boolean value) {
        treatTeamAsPlayer = value;
        save();
    }

    // ------------------------------------------------------------- team gamemode
    /**
     * Set a member's gamemode as rotation bookkeeping (driver in, spectator out, stop restore),
     * guarded so the {@code ServerPlayerMixin} hook doesn't mistake it for an external change.
     */
    private void setMode(ServerPlayer p, GameType mode) {
        applyingGameMode = true;
        try {
            p.setGameMode(mode);
        } finally {
            applyingGameMode = false;
        }
    }

    /**
     * A gamemode change that did NOT come from the mod itself. If it landed on a running team's
     * live driver, it IS the team's gamemode now (an adventure map putting the body in adventure
     * mode, an admin /gamemode, …): record it so every later driver inherits it across swaps, and
     * persist it with the team. Changes to spectating members are ignored — enforce() re-asserts
     * SPECTATOR on them next tick anyway.
     */
    public void onGameModeChange(ServerPlayer p, GameType mode) {
        if (applyingGameMode) return;
        Group g = groupOf(p.getUUID());
        if (g == null || !g.running || !p.getUUID().equals(g.currentDriver())) return;
        if (g.gamemode == mode) return;
        g.gamemode = mode;
        save();
    }

    /**
     * Bench or un-bench a member from the rotation. A benched member stays on the team and stays a
     * spectator but is never chosen as driver — for AFK players. Returns false if not on any team.
     * If the live driver is benched mid-game, control is handed off immediately.
     */
    public boolean setBenched(ServerPlayer p, boolean bench) {
        Group g = groupOf(p.getUUID());
        if (g == null) return false;
        if (g.benched.contains(p.getUUID()) == bench) return true; // already in that state — idempotent
        if (bench) g.benched.add(p.getUUID());
        else g.benched.remove(p.getUUID());
        save();
        if (bench && g.running && p.getUUID().equals(g.currentDriver())) {
            swap(g); // benched the live body — pass the wheel now instead of waiting for the timer
        }
        return true;
    }

    // ---------------------------------------------------------------- persistence
    public void load() {
        ConfigStore.State state = ConfigStore.load(server);
        groups.clear();
        groups.putAll(state.groups);
        defaultPeriodTicks = state.periodTicks;
        defaultBlindness = state.spectatorBlindness;
        treatTeamAsPlayer = state.treatTeamAsPlayer;
        nameCache.clear();
        nameCache.putAll(state.names);
        for (Group g : groups.values()) ensureScoreboardTeam(g); // (re)create the colored scoreboard teams
        BodyStore.load(server, groups); // restore each team's persisted shared inventory
    }

    public void save() {
        ConfigStore.save(server, groups, defaultPeriodTicks, defaultBlindness, treatTeamAsPlayer, nameCache);
        BodyStore.save(server, groups); // the shared inventory is team data — persist it alongside the config
    }

    /**
     * The server is saving (vanilla autosave / {@code /save-all} / shutdown, via
     * {@code MinecraftServerMixin}). Snapshot each live driver so the persisted body state is current
     * — not last-swap-stale — then write the bodies file. A running game persisted here comes back
     * suspended on the next launch and resumes with the first member to log on ({@link #resumeGame}),
     * keeping the remaining timer. This is the sole crash-safety / periodic persistence path (it
     * rides vanilla's own save cadence — no separate timer). Groups already suspended are saved as-is.
     */
    public void onWorldSave() {
        for (Group g : groups.values()) {
            if (!g.running || g.resuming) continue;
            ServerPlayer driver = server.getPlayerList().getPlayer(g.currentDriver());
            if (driver != null && driver.isAlive()) snapshotBody(g, driver);
        }
        BodyStore.save(server, groups);
    }

    /**
     * Graceful shutdown: SUSPEND rather than stop — same snapshot-and-save as {@link #onWorldSave},
     * kept as its own hook because {@code SERVER_STOPPING} fires before the final vanilla save while
     * every member is still connected (so the driver's vehicle UUID is still capturable).
     */
    public void onServerStopping() {
        onWorldSave();
    }

    /**
     * Capture the live driver's body state for persistence, plus the UUID of any vehicle they're
     * riding. The vehicle stays in the world as a loose entity (the disconnect hook dismounts them),
     * so {@link #resumeGame} re-mounts the new driver on it by UUID after a restart.
     */
    private void snapshotBody(Group g, ServerPlayer driver) {
        g.body.captureFrom(driver);
        Entity vehicle = driver.getVehicle();
        g.pendingVehicleId = (vehicle != null && !vehicle.isRemoved()) ? vehicle.getUUID() : null;
    }

    // ----------------------------------------------------------- group management
    public Group createGroup(String name, ChatFormatting color) {
        Group g = new Group(name, color);
        g.periodTicks = defaultPeriodTicks;     // seed per-team settings from the current defaults
        g.spectatorBlindness = defaultBlindness;
        groups.put(name.toLowerCase(Locale.ROOT), g);
        ensureScoreboardTeam(g); // colored scoreboard team backs the nametag/chat coloring
        save();
        return g;
    }

    public boolean deleteGroup(String name) {
        Group g = groups.remove(name.toLowerCase(Locale.ROOT));
        if (g == null) return false;
        stop(g);
        // The team is gone: hand every online member their own inventory back and drop the shared body.
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) unshareMember(p);
        }
        g.bodyItems = null;
        g.bodyMap = null;
        g.bodyEnder = null;
        deleteScoreboardTeam(g);
        save();
        return true;
    }

    public Group groupOf(UUID player) {
        for (Group g : groups.values()) if (g.order.contains(player)) return g;
        return null;
    }

    /** Add a player to the team. Returns false (no-op) if they're already on it — idempotent. */
    public boolean addPlayer(Group g, UUID player) {
        Group old = groupOf(player);
        if (old == g) return false; // already on this team
        if (old != null) {
            old.order.remove(player);
            old.memberPeriods.remove(player); // their turn length belonged to that team
        }
        g.order.add(player);
        save();
        // Color the player by their (new) team immediately — nametag/chat via the scoreboard team,
        // and the tab entry — so team membership is visible as soon as they're added, not just at start.
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        rememberName(p); // cache the name so they show properly even after logging off
        // If they were sharing a different team's body, hand their own inventory back before adopting
        // this team's — otherwise the ensureShared below would leave them pointed at the old body.
        if (p != null && old != null) unshareMember(p);
        addToScoreboardTeam(g, p); // also moves them off any previous team
        refreshTabFor(p);
        // A team that already has a shared inventory pulls the new member in immediately (their own
        // inventory is stashed until they leave), so membership means sharing the body even off-game.
        if (p != null) ensureShared(g, p);
        return true;
    }

    /** Remove a player from their team. Returns false (no-op) if they weren't on one — idempotent. */
    public boolean removePlayer(UUID player) {
        Group g = groupOf(player);
        if (g == null) return false;
        g.order.remove(player);
        g.memberPeriods.remove(player); // no longer a member — their turn length goes with them
        save();
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        if (p != null) unshareMember(p); // hand back their own inventory + ender chest
        removeFromScoreboardTeam(p);
        refreshTabFor(p); // reset name/order to vanilla
        return true;
    }

    /** On (re)connect, re-apply the player's team color + tab entry (scoreboard membership may be stale). */
    public void onPlayerJoin(ServerPlayer p) {
        rememberName(p); // keep the name cache fresh for offline display later
        // Fresh client, empty autofill hints — resend next tick. Needed explicitly because a
        // non-member joining doesn't change the lists, so the signature check wouldn't fire.
        lastHintSig = null;
        Group g = groupOf(p.getUUID());
        if (g != null) {
            addToScoreboardTeam(g, p);
            refreshTabFor(p);
            ensureShared(g, p); // rebind to the team's shared inventory (persists across restarts, on or off game)
            // A game suspended by a server restart resumes with the FIRST unbenched member to log
            // on as its driver, keeping the timer that was remaining at shutdown.
            if (g.running && g.resuming && !g.benched.contains(p.getUUID())) {
                resumeGame(g, p);
                return;
            }
            // A reconnecting non-driver returns as a fresh client; if the driver is riding, re-seat
            // them on it for a window so the body shows up mounted once it streams in (enforce). The
            // camera itself re-attaches via the per-tick re-assert in enforce.
            if (g.running && !p.getUUID().equals(g.currentDriver())) {
                g.reseatTicks.put(p.getUUID(), RESEAT_TICKS);
            }
            if (g.running) {
                g.lastCooldownSig = -1L; // fresh client — resend the body's cooldowns
                g.lastDriverSleep = -1;  // ...and the body's sleep timer
            }
        }
    }

    // -------------------------------------------------------------- game control
    public void startAll() {
        for (Group g : groups.values()) start(g);
    }

    public void stopAll() {
        for (Group g : new ArrayList<>(groups.values())) stop(g);
    }

    public void start(Group g) {
        if (g.running) return; // already running (incl. suspended-resuming) — idempotent no-op
        if (g.order.isEmpty()) return;
        ServerPlayer driver = firstOnlineFrom(g, 0);
        if (driver == null) return;

        g.running = true;
        g.paused = false;
        g.resuming = false; // an explicit start overrides a pending restart-resume
        g.lastCooldownSig = -1L; // force an initial cooldown sync to every member this session
        g.currentIndex = g.order.indexOf(driver.getUUID());
        // The team's shared inventory persists across stop/restart. Seed it from the first driver
        // only the first time the team is ever started; afterwards the existing (already-shared)
        // inventory is resumed as-is.
        if (g.bodyItems == null || g.bodyMap == null) seedBody(g, driver);
        // A team from before ender sharing has an inventory but no ender chest; seed it from the
        // driver, who under the old copy-on-swap design was carrying the body's ender chest.
        else if (g.bodyEnder == null) seedEnder(g, driver);
        g.body.captureFrom(driver); // non-inventory body state (health/food/xp/effects/pos)

        // The body starts in whatever gamemode the first driver is already playing in, rather than
        // forcing the team's stored one (which for a brand-new team is just SURVIVAL). Starting is
        // the one moment the team has no opinion yet — a creative build session, an adventure map's
        // preset mode — so take it from the player who is about to become the body. From here on the
        // usual rules apply: every later driver inherits this, and an external /gamemode on the live
        // driver overwrites it (onGameModeChange).
        g.gamemode = driver.gameMode.getGameModeForPlayer();

        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) continue;
            setMode(p, p == driver ? g.gamemode : GameType.SPECTATOR);
            shareMember(g, p);      // point everyone at the shared body inventory
            g.bossBar.addPlayer(p);
        }
        g.timer = g.periodFor(driver.getUUID()); // the first turn runs the starting driver's own length
        ensureScoreboardTeam(g); // now running: hide the body's nametag from its own spectators
        shareRespawn(g, driver); // unify the team on the starting driver's respawn point
        refreshTab(g);           // push team-colored names + team sort order to the tab list
        lockSpectators(g, driver);
        sweepAllPets(g, driver); // one exhaustive pass: pool every member's pets and seed the index
        save(); // persist the gamemode we just adopted from the first driver
        broadcast(g, Component.literal("Game started. Driver: " + name(driver)).withStyle(ChatFormatting.GREEN));
    }

    public void stop(Group g) {
        if (!g.running && !g.resuming) return; // already stopped — idempotent no-op
        g.running = false;
        g.resuming = false; // an admin stop also cancels a pending restart-resume
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) continue;
            closeContainerIfOpen(p); // return any cursor-held item to the shared inventory
            p.setCamera(p);
            setMode(p, g.gamemode); // the whole team plays in the team's gamemode while stopped
            p.containerMenu.broadcastFullState();
        }
        // The team's shared inventory is NOT torn down here. Members stay bound to it while stopped —
        // it is the team's one continuous inventory, kept shared and persisted until the team is
        // deleted or a member is removed. Only the running-only presentation is cleared below.
        // Clear the bar from everyone who can currently see it — including any player who was
        // removed from the team mid-game (they'd no longer be in g.order above, so iterate the
        // bar's own player set).
        for (ServerPlayer viewer : new ArrayList<>(g.bossBar.getPlayers())) g.bossBar.removePlayer(viewer);
        ensureScoreboardTeam(g); // no longer running: restore vanilla ALWAYS nametag visibility
        refreshTab(g); // g.running is already false above, so this resets tab names/order to vanilla
        g.bossBar.setVisible(false);
        save(); // persist the shared inventory (and the stopped state)
    }

    /**
     * First unbenched member to log on after a restart suspended a running game: they take the
     * wheel with the persisted body state (health/food/xp/effects/position — the body exactly as it
     * was) and the swap timer that was remaining at shutdown. Members joining later come in as
     * spectators through the normal enforce/lockSpectators path.
     */
    private void resumeGame(Group g, ServerPlayer driver) {
        g.resuming = false;
        g.paused = false;
        g.lastCooldownSig = -1L;
        g.currentIndex = Math.max(0, g.order.indexOf(driver.getUUID()));
        // The restored timer was counting down SOMEONE's turn — who was driving isn't persisted, and
        // the member taking the wheel now may have a shorter period of their own, so cap it at theirs.
        int period = g.currentPeriod();
        if (g.timer <= 0 || g.timer > period) g.timer = period;
        if (g.bodyItems == null || g.bodyMap == null) seedBody(g, driver); // no saved inventory — degrade to a fresh seed
        else if (g.bodyEnder == null) seedEnder(g, driver); // save predates ender sharing
        ensureShared(g, driver);
        setMode(driver, g.gamemode);
        if (g.body.initialized) {
            g.body.applyTo(driver, server); // teleports to the saved dim/pos (loading the vehicle's chunk)
        } else {
            g.body.captureFrom(driver); // save predates body-state persistence — seed from this member
        }
        remountResumed(g, driver);
        lockSpectators(g, driver);
        broadcast(g, Component.literal("Game resumed. Driver: " + name(driver)).withStyle(ChatFormatting.GREEN));
    }

    /**
     * Re-seat the resuming driver on the vehicle they (the team) were riding at shutdown. The body
     * was just teleported to its saved position, force-loading the chunk — but the vehicle entity can
     * stream in a tick or two behind, so open a retry window and attempt now; {@link #tryRemount} is
     * re-run each tick until it resolves (or the window lapses and we give up).
     */
    private void remountResumed(Group g, ServerPlayer driver) {
        if (g.pendingVehicleId == null) return;
        g.resumeMountTicks = RESEAT_TICKS;
        tryRemount(g, driver);
    }

    /** One attempt to seat {@code driver} on the pending vehicle; clears the pending state on success. */
    private void tryRemount(Group g, ServerPlayer driver) {
        if (g.pendingVehicleId == null) return;
        Entity vehicle = ((ServerLevel) driver.level()).getEntityInAnyDimension(g.pendingVehicleId);
        if (vehicle == null || vehicle.isRemoved()) return; // not streamed in yet — tick will retry
        if (!vehicle.equals(driver.getVehicle())) {
            if (driver.isPassenger()) driver.stopRiding();
            driver.startRiding(vehicle, true, true);
        }
        g.lastVehicleId = vehicle.getId(); // seed enforce's change-detection so it re-seats spectators
        g.pendingVehicleId = null;
        g.resumeMountTicks = 0;
    }

    // ------------------------------------------------------------------ main tick
    public void tick() {
        hudTick++;
        syncTeamHints();
        for (Group g : groups.values()) {
            if (!g.running) continue;
            // Suspended by a server restart: nothing to tick until the first unbenched member logs
            // on and takes the wheel (onPlayerJoin -> resumeGame). Skipping also keeps the paused/
            // swap machinery from clobbering the restored timer while nobody is online.
            if (g.resuming) continue;

            ServerPlayer driver = server.getPlayerList().getPlayer(g.currentDriver());
            if (driver == null || g.benched.contains(g.currentDriver())) {
                swap(g); // current driver logged off or got benched — hand control to the next member
                continue;
            }

            // Who would actually take over — the next ELIGIBLE member (skipping offline, benched and
            // respawn-screen members), the same rule swap() uses. Resolved once here and handed to
            // everything below that needs it (countdown, boss bar) instead of three separate walks.
            ServerPlayer next = firstOnlineFrom(g, g.currentIndex + 1);
            if (next == driver) next = null;

            // The driver is sitting on the respawn screen: the shared body is dead, so there is
            // nothing to hand over. Hold the turn until they respawn (which re-seeds the body)
            // rather than swapping a corpse onto the next member — that would apply 0 health to
            // them, killing them on the spot, and then the member after that, and so on.
            boolean respawning = awaitingRespawn(driver);
            // Likewise hold it when the driver is the ONLY eligible member (everyone else offline,
            // benched, or dead): the swap would hand the body straight back to them, so counting
            // down to it just churns the boss bar and burns the turn a solo player is in the middle
            // of. The timer is held, not reset — whoever comes back resumes the turn where it left off.
            boolean alone = next == null;
            if (!respawning && !alone) {
                g.timer--;
                if (g.timer <= 0) {
                    swap(g);
                    continue;
                }
                sendCountdown(g, driver, next);
            }

            // Restart-resume: keep trying to re-seat the driver on the persisted vehicle until it
            // streams in or the window lapses.
            if (g.pendingVehicleId != null && g.resumeMountTicks > 0) {
                g.resumeMountTicks--;
                tryRemount(g, driver);
                if (g.resumeMountTicks == 0) g.pendingVehicleId = null; // gave up — vehicle gone
            }

            // While the body is dead its team's spectators show the same death screen the driver is
            // looking at. Sent on the death itself and then a few times a second, so a member who
            // joins or respawns mid-death picks it up too (see DriverDeathPayload). Ahead of the HUD
            // payload below, because the client waits for this text before opening the screen the
            // HUD payload's `dead` flag asks for.
            if (respawning && (!g.driverWasDead || hudTick % 10 == 0)) sendDeathInfo(g, driver);
            g.driverWasDead = respawning;

            enforce(g, driver);
            sendBodyCooldowns(g, driver);
            sendDriverSleep(g, driver);
            updateBossBar(g, driver, next, respawning, alone);
        }
    }

    /** Push the dead body's death message to every other member, for their spectator death screen. */
    private void sendDeathInfo(Group g, ServerPlayer driver) {
        DriverDeathPayload payload = new DriverDeathPayload(driver.getCombatTracker().getDeathMessage());
        for (UUID u : g.order) {
            if (u.equals(driver.getUUID())) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) ServerPlayNetworking.send(p, payload);
        }
    }

    /**
     * Stream the shared body's active item cooldowns (ender pearl/shield/chorus/…) to every team
     * member so they render on the HUD hotbar with the correct partial sweep. Spectators never
     * receive the driver's cooldowns by vanilla means, and the vanilla cooldown packet carries only
     * a duration (so an inherited-on-swap cooldown would restart its sweep from full) — the payload
     * carries remaining + original total, and {@code ItemCooldownsClientMixin} rebuilds the sweep.
     *
     * <p>Like vanilla, we only send when the cooldown SET changes (one added or expired) and let each
     * client tick its own {@code ItemCooldowns} down in between — no per-tick streaming. The
     * signature keys off groups + totals (not the ever-changing remaining); a swap forces a resend
     * ({@code lastCooldownSig = -1}) because re-applying cooldowns to the new driver sends them a
     * vanilla cooldown packet that would otherwise leave their own client on a full sweep.</p>
     */
    private void sendBodyCooldowns(Group g, ServerPlayer driver) {
        ItemCooldownsAccessor cd = (ItemCooldownsAccessor) driver.getCooldowns();
        int now = cd.controlswap$tickCount();
        @SuppressWarnings("unchecked")
        Map<Identifier, Object> map = (Map<Identifier, Object>) cd.controlswap$cooldowns();
        List<BodyCooldownsPayload.Entry> list = new ArrayList<>();
        for (Map.Entry<Identifier, Object> e : map.entrySet()) {
            CooldownInstanceAccessor inst = (CooldownInstanceAccessor) e.getValue();
            int remaining = inst.controlswap$endTime() - now;
            int total = inst.controlswap$endTime() - inst.controlswap$startTime();
            if (remaining > 0 && total > 0) {
                list.add(new BodyCooldownsPayload.Entry(e.getKey(), remaining, total));
            }
        }
        list.sort((a, b) -> a.group().compareTo(b.group())); // stable order for a stable signature
        long sig = cooldownSignature(list);
        if (sig == g.lastCooldownSig) return; // set unchanged — clients simulate the countdown
        BodyCooldownsPayload payload = new BodyCooldownsPayload(list);
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) ServerPlayNetworking.send(p, payload);
        }
        g.lastCooldownSig = sig;
    }

    /** Signature of the cooldown set (groups + totals, NOT remaining). Empty set = 0. */
    private static long cooldownSignature(List<BodyCooldownsPayload.Entry> list) {
        if (list.isEmpty()) return 0L;
        long sig = 1L;
        for (BodyCooldownsPayload.Entry e : list) {
            sig = sig * 1000003L + e.group().hashCode();
            sig = sig * 1000003L + e.total();
        }
        return sig;
    }

    /**
     * True when {@code sourceId}'s waypoint should be hidden from {@code receiverId}: they're on the
     * same <em>running</em> team. The team is one shared, co-located body, so drawing the driver's
     * locator waypoint on his own teammates' bars is meaningless — but every other team still shows
     * up (one waypoint per team, since only the driver transmits). Called from
     * {@code LivingEntityWaypointMixin} on the per-receiver waypoint-connection gate.
     */
    public boolean hidesWaypointFrom(UUID sourceId, UUID receiverId) {
        Group g = groupOf(sourceId);
        return g != null && g.running && g.order.contains(receiverId);
    }

    // ----------------------------------------------------------- scoreboard teams
    // Each group is mirrored onto a vanilla scoreboard team named "cs_<group>" with the team color.
    // That colors the member's floating nametag + chat name on every client (including vanilla),
    // and it applies the moment a player joins the group — not just when a game starts.
    private String scoreboardTeamName(Group g) {
        return "cs_" + g.name.toLowerCase(Locale.ROOT);
    }

    private PlayerTeam ensureScoreboardTeam(Group g) {
        var sb = server.getScoreboard();
        String tn = scoreboardTeamName(g);
        PlayerTeam team = sb.getPlayerTeam(tn);
        if (team == null) team = sb.addPlayerTeam(tn);
        team.setColor(Group.teamColor(g.color == null ? ChatFormatting.WHITE : g.color));
        // Only while a game is running: hide the body's floating nametag from its own team's
        // spectators (they're locked to the driver's view, so it'd hover in their face), but keep
        // it visible to rival teams. Off-game it stays ALWAYS so teammates look vanilla to each other.
        team.setNameTagVisibility(g.running ? Team.Visibility.HIDE_FOR_OWN_TEAM : Team.Visibility.ALWAYS);
        // Vanilla collision for the body. Spectators are already non-pushable (SPECTATOR), so the
        // team needs no special rule. NEVER disabled mob collision entirely; PUSH_OTHER_TEAMS was
        // worse still — pets inherit the owner's team (TamableAnimal.getTeam), and that rule pushes
        // only allied entities, so the body collided with its own pets but nothing else.
        team.setCollisionRule(Team.CollisionRule.ALWAYS);
        return team;
    }

    private void addToScoreboardTeam(Group g, ServerPlayer p) {
        if (p != null) server.getScoreboard().addPlayerToTeam(p.getScoreboardName(), ensureScoreboardTeam(g));
    }

    private void removeFromScoreboardTeam(ServerPlayer p) {
        if (p != null) server.getScoreboard().removePlayerFromTeam(p.getScoreboardName());
    }

    private void deleteScoreboardTeam(Group g) {
        var sb = server.getScoreboard();
        PlayerTeam team = sb.getPlayerTeam(scoreboardTeamName(g));
        if (team != null) sb.removePlayerTeam(team);
    }

    /**
     * Push the team members' tab-list name + sort order to every client. Their
     * {@code getTabListDisplayName} / {@code getTabListOrder} (see ServerPlayerMixin) are derived
     * from team membership, so this resends the right values whenever membership changes.
     */
    private void refreshTab(Group g) {
        List<ServerPlayer> members = new ArrayList<>();
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) members.add(p);
        }
        if (members.isEmpty()) return;
        server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(
                EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                        ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LIST_ORDER), members));
    }

    /** Push the tab name + sort order for a single player (used on mid-game roster changes). */
    private void refreshTabFor(ServerPlayer p) {
        if (p == null) return;
        server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(
                EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                        ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LIST_ORDER), List.of(p)));
    }

    /** Keep non-drivers as camera-locked spectators in the driver's dimension. */
    private void enforce(Group g, ServerPlayer driver) {
        ServerLevel dw = driver.level();
        // Re-seat spectators on the driver's vehicle only when it changes (mount/dismount). Doing
        // it every tick re-clamped the rider rotation on horse-family mounts, jittering the camera.
        Entity vehicle = driver.getVehicle();
        int vehicleId = vehicle == null ? -1 : vehicle.getId();
        boolean vehicleChanged = vehicleId != g.lastVehicleId;
        g.lastVehicleId = vehicleId;
        updateJumpCharge(g, driver, vehicle);
        updateHandTickers(g, driver);
        updatePortalEffect(g, driver);
        for (UUID u : g.order) {
            if (u.equals(driver.getUUID())) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) continue;
            // Dead and still on the respawn screen: their entity is a corpse their client isn't
            // viewing from, so forcing spectator mode / teleports / a camera lock onto it does
            // nothing but leave them half-applied. onPlayerRespawn re-binds them the moment they
            // click through.
            if (awaitingRespawn(p)) continue;

            if (!p.isSpectator()) setMode(p, GameType.SPECTATOR);
            ensureShared(g, p); // (re)bind newly-joined / respawned spectators to the body

            // Co-locate the spectator's body on the driver so the server streams the chunks
            // (and the vehicle) around the body to their client. The teleport is invisible —
            // they view through the camera below. A cross-dimension move rebuilds the client world
            // (resetting its camera to itself and dropping the not-yet-loaded vehicle), so open a
            // re-seat window to re-assert the driver's seat once the destination streams in.
            boolean crossedDim = p.level() != dw;
            if (crossedDim || p.distanceToSqr(driver) > 0.25) {
                p.teleportTo(dw, driver.getX(), driver.getY(), driver.getZ(),
                        Set.<Relative>of(), driver.getYRot(), driver.getXRot(), false);
            }
            if (crossedDim && vehicle != null) g.reseatTicks.put(u, RESEAT_TICKS);
            if (crossedDim) g.lastCooldownSig = -1L; // rebuilt client on dim change — resend cooldowns

            // Spectate the driver themselves, so the view is the pilot's eyes and look direction.
            // Keep the server-side camera reference correct...
            if (p.getCamera() != driver) p.setCamera(driver);
            // ...but vanilla's setCamera only sends a packet when that reference *changes*. After a
            // respawn / dimension change / reconnect the client resets its own camera to itself while
            // the server still points at the driver, so that guarded send never fires and the view
            // stays detached (until a sneak or the next swap forces a fresh packet). Re-assert the
            // camera every tick instead: it's free and jitter-free (Camera.setEntity just stores the
            // entity), and the client applies it the moment the driver entity finishes loading.
            p.connection.send(new ClientboundSetCameraPacket(driver));

            // A passenger's position is derived client-side from its vehicle, so the body only shows
            // up where the driver is if the client knows the driver is seated. Normal mount/dismount
            // is a one-shot send (re-sending every tick re-clamps horse-rider rotation -> jitter).
            // During a transition window we re-send every tick so the seat re-establishes once the
            // (possibly brand-new, post-portal) vehicle has streamed in on the client.
            Integer reseat = g.reseatTicks.get(u);
            if (vehicle != null && (vehicleChanged || reseat != null)) {
                p.connection.send(new ClientboundSetPassengersPacket(vehicle));
            }
            if (reseat != null) {
                if (reseat <= 1) g.reseatTicks.remove(u);
                else g.reseatTicks.put(u, reseat - 1);
            }

            // Spectator blindness is rendered client-side as a dark fog (a real BLINDNESS
            // effect doesn't render while the camera is locked to the driver). The `blind`
            // flag rides along in the HUD payload below.

            // Mirror the driver's status effects onto the spectator so they show up in
            // the spectator's inventory / effect HUD exactly like vanilla.
            if (hudTick % 5 == 0) syncEffects(driver, p);

            // Stream the driver's stats to the spectator every tick — the payload is a handful of
            // scalars now (items ride on the shared inventory, tints on the mirrored effects), so
            // per-tick costs almost nothing and hotbar-slot/food changes show up without the extra
            // latency the old 3-tick throttle added on top of ping.
            sendHud(g, driver, p);
        }
    }

    /**
     * Replay the driver's mount-jump charge for the spectator HUD's jump bar. The charge is
     * client-local on the driver — only the release is sent — but the held jump key IS synced
     * (player input packets), so rerun the exact state machine from {@code LocalPlayer.aiStep}:
     * while held, {@code ticks*0.1} up to full at 10 ticks then easing back toward 0.8; on
     * release the ticks go to -10 and count back up with the scale KEPT — that's vanilla's
     * 10-tick freeze showing the final jump charge before the bar clears. The vehicle's own
     * jump cooldown (camel dash) needs no replay: it's armed client-side off the synced DASH
     * flag, so the driver's mount reads correctly on spectator clients too.
     */
    private void updateJumpCharge(Group g, ServerPlayer driver, Entity vehicle) {
        boolean held = driver.getLastClientInput().jump();
        if (vehicle instanceof PlayerRideableJumping jumpable && jumpable.getJumpCooldown() == 0) {
            if (g.jumpRidingTicks < 0) {
                g.jumpRidingTicks++;
                if (g.jumpRidingTicks == 0) g.jumpRidingScale = 0f;
            }
            if (g.jumpHeld && !held) {
                g.jumpRidingTicks = -10; // released: freeze the final charge for 10 ticks
            } else if (!g.jumpHeld && held) {
                g.jumpRidingTicks = 0;
                g.jumpRidingScale = 0f;
            } else if (held) {
                g.jumpRidingTicks++;
                g.jumpRidingScale = g.jumpRidingTicks < 10
                        ? g.jumpRidingTicks * 0.1f
                        : 0.8f + 2.0f / (g.jumpRidingTicks - 9) * 0.1f;
            }
        } else {
            g.jumpRidingTicks = 0;
            g.jumpRidingScale = 0f;
        }
        g.jumpHeld = held;
    }

    /**
     * Replay the driver's nether-portal overlay ramp for the spectator HUD.
     *
     * <p>The swirling full-screen portal texture is drawn by {@code Hud.extractCameraOverlays} from
     * {@code LocalPlayer.portalEffectIntensity}, which the driver's own client builds in
     * {@code handlePortalTransitionEffect} off its own portal collision — a purely local value that
     * never reaches anyone else, so a spectator watching the body walk into a portal saw nothing at
     * all. We rerun vanilla's ramp verbatim: <b>+0.0125</b> per tick inside (so a full fade takes 80
     * ticks, exactly the survival portal wait) and <b>−0.05</b> per tick outside, clamped to 0..1.</p>
     *
     * <p>"Inside this tick" can't be read off the server's own
     * {@code PortalProcessor.isInsidePortalThisTick()}: {@code Entity.handlePortal} consumes and
     * clears that flag during the entity tick, and this runs at END_SERVER_TICK. {@code portalTime}
     * is the durable form of the same fact — it rises on a tick spent inside and decays otherwise —
     * so a rise since last tick is the signal. A missing processor reads as 0, which is also what
     * happens the moment the body is teleported through (vanilla's client ramps down there too).</p>
     */
    private void updatePortalEffect(Group g, ServerPlayer driver) {
        int portalTime = driver.portalProcess != null ? driver.portalProcess.getPortalTime() : 0;
        boolean inside = portalTime > g.lastPortalTime;
        g.lastPortalTime = portalTime;
        float delta = inside ? 0.0125f : (g.portalIntensity > 0f ? -0.05f : 0f);
        g.portalIntensity = Mth.clamp(g.portalIntensity + delta, 0f, 1f);
    }

    /**
     * Replay the DRIVER'S CLIENT hand-cooldown tickers for the spectator HUD. The server's own
     * copies can't be streamed: vanilla resets them on every swing packet ({@code
     * ServerPlayer.swing}), so mining — a swing every tick — pinned the spectator's crosshair
     * indicator and first-person hand at zero while the driver's own hand stayed up. The
     * driver's client instead just counts both up each tick ({@code Player.tick}), resets both
     * on a held-item TYPE change (replicated below from {@code Player.tick}), and resets the
     * attack ticker on a real melee attack ({@code Player.onAttack}, hooked in PlayerMixin →
     * {@link #onDriverAttack}).
     */
    private void updateHandTickers(Group g, ServerPlayer driver) {
        g.replayAttackTicker++;
        g.replaySwapTicker++;
        // A standalone ABORT (no START followed) = the driver stopped mining mid-block, which
        // resets their client's whole hand cooldown — see onDriverBlockAction.
        if (g.pendingAbortTick >= 0 && driver.tickCount - g.pendingAbortTick > 1) {
            g.replayAttackTicker = 0;
            g.replaySwapTicker = 0;
            g.pendingAbortTick = -1;
        }
        ItemStack current = driver.getMainHandItem();
        if (!ItemStack.matches(g.lastMainHand, current)) {
            if (!ItemStack.isSameItem(g.lastMainHand, current)) {
                g.replayAttackTicker = 0;
                g.replaySwapTicker = 0;
            }
            g.lastMainHand = current.copy();
        }
    }

    /**
     * The driver landed a real melee attack — restart the replayed attack cooldown AND the
     * hand dip. That's exactly what the driver's own client does on an entity hit:
     * {@code MultiPlayerGameMode.attack} follows {@code player.attack} with a client-only
     * full {@code resetAttackStrengthTicker()}, so the held item dips on hits too.
     */
    public void onDriverAttack(ServerPlayer p) {
        Group g = groupOf(p.getUUID());
        if (g != null && g.running && p.getUUID().equals(g.currentDriver())) {
            g.replayAttackTicker = 0;
            g.replaySwapTicker = 0;
            g.lastAttackTick = p.tickCount; // marks the swing that trails this hit (see onDriverSwing)
        }
    }

    /**
     * A swing packet from the driver. On the driver's own client, a swing at AIR resets the
     * whole hand cooldown ({@code Minecraft.startAttack}'s MISS branch calls the full
     * {@code resetAttackStrengthTicker}) — and the swing packet is the only trace of a miss
     * the server ever sees. Rule out the other two swing sources and treat the rest as misses:
     * mining swings (the block-breaking tracker is live) and the swing that accompanies a
     * melee hit (its attack packet landed within the last tick and {@link #onDriverAttack}
     * already performed the full reset for it).
     */
    public void onDriverSwing(ServerPlayer p) {
        Group g = groupOf(p.getUUID());
        if (g == null || !g.running || !p.getUUID().equals(g.currentDriver())) return;
        if (((com.controlswap.mixin.ServerPlayerGameModeAccessor) p.gameMode)
                .controlswap$isDestroyingBlock()) return;
        if (p.tickCount - g.lastAttackTick <= 1) return;
        // Swings near a block-break action aren't misses either: after a block completes, the
        // client waits destroyDelay (5 ticks) before STARTing the next one but keeps swinging
        // the whole time, so anything inside that window is part of the mining streak.
        if (p.tickCount - g.lastMiningActionTick <= 7) return;
        // Nor is the arm-swing that follows a successful right-click interaction (stripping a
        // log, making a path, tilling, shearing, …) — those swing without any cooldown reset
        // on the driver's client.
        if (p.tickCount - g.lastUseTick <= 1) return;
        g.replayAttackTicker = 0;
        g.replaySwapTicker = 0;
    }

    /**
     * A right-click interaction from the driver (use item on a block / in the air / on an
     * entity). On success the client swings the arm but never touches the hand cooldown, so
     * timestamp it to exempt that swing from the air-miss rule above.
     */
    public void onDriverUse(ServerPlayer p) {
        Group g = groupOf(p.getUUID());
        if (g != null && g.running && p.getUUID().equals(g.currentDriver())) {
            g.lastUseTick = p.tickCount;
        }
    }

    /**
     * A block-break action from the driver. Timestamps it for the swing filter above, and
     * mirrors the one reset the driver's client really performs around mining: STOPPING
     * mid-block ({@code MultiPlayerGameMode.stopDestroyBlock} sends ABORT and calls the full
     * {@code resetAttackStrengthTicker}). An ABORT alone is ambiguous though — retargeting a
     * different block mid-mine also sends one (from {@code startDestroyBlock}, WITHOUT the
     * client reset), immediately followed by the new block's START. So the reset is deferred
     * a tick: a START on its heels cancels it (retarget, no dip — matching vanilla), a
     * standalone ABORT applies it in {@code updateHandTickers}. Finishing a block resets
     * nothing, also matching the driver's screen.
     */
    public void onDriverBlockAction(ServerPlayer p, ServerboundPlayerActionPacket.Action action) {
        Group g = groupOf(p.getUUID());
        if (g == null || !g.running || !p.getUUID().equals(g.currentDriver())) return;
        g.lastMiningActionTick = p.tickCount;
        if (action == ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK) {
            g.pendingAbortTick = p.tickCount;
        } else if (action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            g.pendingAbortTick = -1;
        }
    }

    private void sendHud(Group g, ServerPlayer driver, ServerPlayer spectator) {
        // Keep the spectator's server-side selected slot on the driver's. The inventory is
        // shared, so this makes the spectator "hold" the same weapon — the server then applies
        // the same attack-speed attribute modifier and syncs it to their client, which is the
        // divisor in the cooldown-indicator math. Without it the indicator's length would come
        // from whatever item sat in the spectator's own stale slot.
        int slot = driver.getInventory().getSelectedSlot();
        spectator.getInventory().setSelectedSlot(slot);
        float exhaustion = ((com.controlswap.mixin.FoodDataAccessor) driver.getFoodData()).controlswap$getExhaustion();
        SpectatorHudPayload payload = new SpectatorHudPayload(
                driver.getHealth(), driver.getMaxHealth(), driver.getAbsorptionAmount(),
                driver.getFoodData().getFoodLevel(), driver.getFoodData().getSaturationLevel(), exhaustion,
                driver.experienceLevel, driver.experienceProgress,
                driver.getAirSupply(), slot,
                g.replayAttackTicker, g.replaySwapTicker,
                g.jumpRidingScale,
                g.spectatorBlindness, driver.gameMode.getGameModeForPlayer().getId(),
                // Exact look angles. The vanilla entity tracker would give the spectator these
                // packed into a byte (1.40625° per step) every 2 ticks; the camera is locked to
                // the driver, so that quantization is the whole view. See the payload's javadoc.
                driver.getYRot(), driver.getXRot(),
                // And the body position, for the same 2-tick reason. This runs at END_SERVER_TICK,
                // after the entity ticks, so it's the authoritative post-tick position.
                driver.getX(), driver.getY(), driver.getZ(),
                rowingBoat(driver), driver.getSleepTimer(), !driver.isAlive(), g.portalIntensity);
        ServerPlayNetworking.send(spectator, payload);
    }

    /**
     * Push the body's sleep timer to the live driver when it changes. Their own client counts its own
     * copy up from 0 (it is never synced), which restarted the fade-to-black from fully bright on
     * every handoff into an already-sleeping body. See {@link BodySleepPayload}.
     */
    private void sendDriverSleep(Group g, ServerPlayer driver) {
        int sleep = driver.getSleepTimer();
        if (sleep == g.lastDriverSleep) return;
        g.lastDriverSleep = sleep;
        ServerPlayNetworking.send(driver, new BodySleepPayload(sleep));
    }

    /**
     * Close {@code p}'s open container, but only when there is something to close.
     *
     * <p>{@code ServerPlayer.closeContainer} sends {@code ClientboundContainerClosePacket}
     * unconditionally, and the client answers it with {@code LocalPlayer.clientSideCloseContainer} →
     * <b>{@code Gui.setScreen(null)}</b> — which tears down whatever screen is up, <em>including the
     * chat box</em>. Since a swap closes the outgoing driver's container purely to return a
     * cursor-held item to the shared inventory, firing it at someone who has no container open (the
     * normal case) did nothing but eat the sentence they were typing. Skip the packet unless a real
     * container is open, or an item is actually being carried on the cursor — which can only be true
     * with an inventory screen open, never with the chat.</p>
     */
    private static void closeContainerIfOpen(ServerPlayer p) {
        if (p.containerMenu != p.inventoryMenu || !p.containerMenu.getCarried().isEmpty()) {
            p.closeContainer();
        }
    }

    /**
     * Whether the driver's hands are busy rowing, i.e. whether the first-person hand should be
     * lowered off the bottom of the screen. This is {@code LocalPlayer.handsBusy}, rebuilt: that flag
     * is written in the driver's own {@code rideTick} from their movement keys and never leaves their
     * client, so a spectator's copy is always false and the held item stayed up mid-row. Both halves
     * of the vanilla condition ARE known server-side — the vehicle, and the movement input (synced as
     * {@code Input} on the player-input packet) — so the same test reproduces it exactly.
     */
    private static boolean rowingBoat(ServerPlayer driver) {
        if (!(driver.getControlledVehicle() instanceof AbstractBoat)) return false;
        Input in = driver.getLastClientInput();
        return in.left() || in.right() || in.forward() || in.backward();
    }

    public void swap(Group g) {
        if (g.order.isEmpty()) {
            g.running = false;
            return;
        }

        // Find who takes over first. If nobody is eligible (everyone offline or benched), pause
        // WITHOUT touching the current body — leaving the old driver in place rather than dropping
        // them into a driverless spectator limbo.
        ServerPlayer next = firstOnlineFrom(g, g.currentIndex + 1);
        if (next == null) {
            // No eligible driver. The tick loop retries every tick, so only announce on the edge.
            if (!g.paused) {
                broadcast(g, Component.literal("No active players: Controlswap paused.").withStyle(ChatFormatting.YELLOW));
                g.paused = true;
            }
            g.timer = g.currentPeriod(); // the driver doesn't change here — reset to THEIR period
            return;
        }
        g.paused = false; // an eligible driver is taking over — clear the paused edge

        ServerPlayer old = server.getPlayerList().getPlayer(g.currentDriver());
        List<Mob> aggro = null;
        Entity vehicle = null;
        BlockPos bed = null;
        int sleepCounter = 0;
        if (old != null) {
            aggro = collectAggro(old); // capture before the gamemode change clears mob targets
            vehicle = old.getVehicle(); // capture before SPECTATOR auto-dismounts them
            // Where the body was sleeping, and how long it had been asleep — both read BEFORE the
            // wake below, which clears the sleeping position and rewrites sleepCounter
            // (stopSleeping -> stopSleepInBed). Re-applied to the new driver after applyTo.
            bed = old.getSleepingPos().orElse(null);
            sleepCounter = ((PlayerSleepAccessor) old).controlswap$getSleepCounter();
            if (old.isSleeping()) old.stopSleeping(); // the outgoing player leaves the bed...
            closeContainerIfOpen(old); // return any cursor-held item to the shared inventory
            // Never snapshot a corpse. A driver forced off the wheel while on the respawn screen
            // (benched, or the sole eligible member logging back out) would otherwise write 0
            // health into the body and kill whoever takes over; keep the last live snapshot, and
            // leave their gamemode alone — onPlayerRespawn puts them in spectator on respawn.
            if (old.isAlive()) {
                g.body.captureFrom(old);   // non-inventory state; the inventory is already shared
                setMode(old, GameType.SPECTATOR); // old keeps viewing the shared body, now read-only
            }
        }
        // A driver who logged out while riding left their vehicle behind (PlayerListMixin kept it
        // alive instead of letting vanilla delete it). Inherit it so the new driver takes the seat.
        if (vehicle == null) vehicle = g.pendingVehicle;
        g.pendingVehicle = null;

        g.currentIndex = g.order.indexOf(next.getUUID());
        setMode(next, g.gamemode); // now drives the same shared body inventory, in the TEAM's gamemode
        ensureShared(g, next);
        boolean riding = vehicle != null && !vehicle.isRemoved();
        // When remounting, don't teleport the new driver to the body spot — mounting the
        // vehicle positions them, and a teleport would yank them off it.
        g.body.applyTo(next, server, !riding);
        if (riding) {
            if (next.isPassenger()) next.stopRiding();
            next.startRiding(vehicle, true, true); // keep riding the boat/horse/strider/etc.
        }
        // ...and the incoming one takes their place in it, so the BODY never gets out of bed. Must
        // run after applyTo, which sets the pose from a snapshot taken once the old driver was
        // already awake. startSleeping is the unvalidated form (startSleepInBed would re-run the
        // bed-obstructed / monsters-nearby / wrong-time checks) — right here, because the body was
        // already sleeping legitimately; we only re-check the bed still exists, since a swap can't
        // assume the block survived the turn. Carrying sleepCounter keeps the night-skip progress:
        // it needs 100 ticks, which a short swap period would otherwise restart forever.
        if (bed != null && next.level().getBlockState(bed).getBlock() instanceof BedBlock) {
            next.startSleeping(bed);
            ((PlayerSleepAccessor) next).controlswap$setSleepCounter(sleepCounter);
            // startSleeping (unlike startSleepInBed) doesn't refresh the level's sleeping tally.
            next.level().updateSleepingPlayerList();
            // ...and it moves the body with a bare setPos, which the applyTo teleport above is about
            // to undo. That teleport left an unacknowledged position pending on the connection, and
            // when the client's ack lands (a tick or more later) handleAcceptTeleportPacket absSnapTo's
            // the player back to it — the spot BESIDE the bed, since the capture was taken after the
            // outgoing driver had already been stood up out of it (stopSleepInBed moves them to
            // findStandUpPosition). The result was a body lying asleep on the floor next to the bed.
            // Re-issue the teleport at the bed itself so the pending position IS the bed: same
            // coordinates startSleeping just used (LivingEntity.setPosToBed).
            next.connection.teleport(bed.getX() + 0.5, bed.getY() + 0.6875, bed.getZ() + 0.5,
                    next.getYRot(), next.getXRot());
        }
        transferEnderPearls(old, next); // pearls teleport their owner — keep them on the body
        g.lastCooldownSig = -1L; // applyTo re-applied cooldowns (+ a vanilla packet to next) — force a resend to fix next's sweep
        // The carried sleep timer is usually the SAME number the outgoing driver was last sent, so
        // the change check would swallow it — and it is exactly the incoming driver, whose own client
        // starts counting from 0, who has to hear it. Force one.
        g.lastDriverSleep = -1;
        // The portal ramp itself carries (same body, same portal), but its "inside this tick" probe
        // is a rise in the DRIVER's portalTime, and the incoming one starts a fresh PortalProcessor
        // at 0 — leaving the old high-water mark would read as "left the portal" and fade the overlay
        // back out while the body is still standing in it.
        g.lastPortalTime = 0;
        g.timer = g.periodFor(next.getUUID()); // each turn runs the INCOMING driver's own length
        lockSpectators(g, next);
        if (aggro != null) transferAggro(aggro, old, next);
        claimTeamPets(g, next); // team pets follow the live body across the handoff
        // Fourth, higher ding, landing on the handoff itself. Sent from here rather than from the
        // countdown so it also fires for a swap that had no countdown (driver logged off / benched)
        // and, more importantly, so it marks the moment control ACTUALLY moved rather than a
        // predicted one — 'next' above is only a forecast until this point.
        if (old != null && old != next) ServerPlayNetworking.send(old, new SwapCountdownPayload(0));
        ServerPlayNetworking.send(next, new SwapCountdownPayload(0));
    }

    /**
     * Mobs near the old driver that are targeting or angry at them. Covers all three places a mob
     * can hold a grudge: the legacy {@code target} field, {@link NeutralMob} persistent anger
     * (endermen, wolves, zombified piglins, …) and brain memory (piglins, hoglins, wardens, …),
     * which is why brain mobs like gold-armour-provoked piglins were previously dropped on a swap.
     */
    private List<Mob> collectAggro(ServerPlayer old) {
        AABB box = old.getBoundingBox().inflate(48.0);
        return old.level().getEntitiesOfClass(Mob.class, box, m -> angryAt(m, old));
    }

    private static boolean angryAt(Mob m, ServerPlayer old) {
        if (m.getTarget() == old) return true;
        if (m instanceof NeutralMob nm) {
            EntityReference<LivingEntity> ref = nm.getPersistentAngerTarget();
            if (ref != null && old.getUUID().equals(ref.getUUID())) return true;
        }
        Brain<?> brain = m.getBrain();
        return brainTargets(brain, MemoryModuleType.ATTACK_TARGET, old)
                || brainTargets(brain, MemoryModuleType.AVOID_TARGET, old)
                || (brain.hasMemoryValue(MemoryModuleType.ANGRY_AT)
                        && old.getUUID().equals(brain.getMemory(MemoryModuleType.ANGRY_AT).get()));
    }

    // Brain.getMemory throws for a memory type the mob never registered (e.g. ATTACK_TARGET on a
    // plain zombie), so guard every read with hasMemoryValue, which is safe on unregistered types.
    private static boolean brainTargets(Brain<?> brain, MemoryModuleType<LivingEntity> mem, Entity old) {
        return brain.hasMemoryValue(mem) && brain.getMemory(mem).get() == old;
    }

    /** Move that aggro onto the new driver so mobs keep attacking the shared body. */
    private void transferAggro(List<Mob> mobs, ServerPlayer old, ServerPlayer next) {
        for (Mob m : mobs) {
            boolean targeting = m.getTarget() == old;
            if (m instanceof NeutralMob nm) {
                EntityReference<LivingEntity> ref = nm.getPersistentAngerTarget();
                if (ref != null && old.getUUID().equals(ref.getUUID())) {
                    nm.setPersistentAngerTarget(EntityReference.of((LivingEntity) next)); // keep remaining anger time
                    targeting = true;
                }
            }
            if (targeting) m.setTarget(next);

            // Brain mobs (piglins, hoglins, …) keep their grudge in memory, not in the fields above.
            Brain<?> brain = m.getBrain();
            redirectBrainTarget(brain, MemoryModuleType.ATTACK_TARGET, old, next);
            redirectBrainTarget(brain, MemoryModuleType.AVOID_TARGET, old, next);
            if (brain.hasMemoryValue(MemoryModuleType.ANGRY_AT)
                    && old.getUUID().equals(brain.getMemory(MemoryModuleType.ANGRY_AT).get())) {
                brain.setMemory(MemoryModuleType.ANGRY_AT, next.getUUID()); // persistent anger re-acquires next
            }
        }
    }

    private static void redirectBrainTarget(Brain<?> brain, MemoryModuleType<LivingEntity> mem,
                                            ServerPlayer old, ServerPlayer next) {
        if (brain.hasMemoryValue(mem) && brain.getMemory(mem).get() == old) brain.setMemory(mem, next);
    }

    /**
     * Shared pet ownership: a tamed mob (wolf/cat/parrot or any horse-family mount) owned by any
     * team member is handed to whoever currently drives, so it keeps following, defending and
     * obeying the live body across handoffs instead of sticking with the member who tamed it.
     *
     * <p>Ownership isn't proximity-bound, so this used to sweep every loaded entity in every
     * dimension on every swap — cost scaling with the world's entity count (item entities, farms)
     * rather than with the handful of pets. Instead each team keeps an index of its pets, fed by
     * {@link #onEntityLoad} as they stream in, and a swap only visits those. Two safety nets keep
     * the index from having to be exhaustive:</p>
     * <ul>
     *   <li>a bounded sweep around the body catches anything tamed since the last swap — while a
     *       game runs every member is camera-locked onto the driver, so a member can only tame
     *       something within a few blocks of it;</li>
     *   <li>{@code start} does one full sweep, so anything missed is picked up by restarting.</li>
     * </ul>
     */
    private void claimTeamPets(Group g, ServerPlayer driver) {
        if (driver == null) return;
        ServerLevel level = (ServerLevel) driver.level();
        for (var it = g.petIds.iterator(); it.hasNext(); ) {
            Entity pet = level.getEntityInAnyDimension(it.next());
            if (pet == null || pet.isRemoved()) {
                it.remove(); // unloaded or dead — onEntityLoad re-indexes it if it comes back
                continue;
            }
            claimPet(g, pet, driver);
        }
        // Freshly tamed pets aren't in the index yet; a bounded (spatially indexed) query around the
        // body finds them without touching the rest of the world.
        for (Mob m : level.getEntitiesOfClass(Mob.class, driver.getBoundingBox().inflate(32.0),
                m -> m instanceof OwnableEntity)) {
            claimPet(g, m, driver);
        }
    }

    /** Hand one pet to the driver if a team member owns it, and remember it for later swaps. */
    private void claimPet(Group g, Entity e, ServerPlayer driver) {
        if (!(e instanceof OwnableEntity owned)) return;
        EntityReference<LivingEntity> ref = owned.getOwnerReference();
        if (ref == null) return;
        UUID ownerId = ref.getUUID();
        if (ownerId == null || !g.order.contains(ownerId)) return;
        g.petIds.add(e.getUUID());
        if (driver.getUUID().equals(ownerId)) return; // already the driver's
        if (e instanceof TamableAnimal t) t.setOwner(driver);
        else if (e instanceof AbstractHorse h) h.setOwner(driver);
    }

    /** One exhaustive pass, on start only: seeds the index with pets already loaded anywhere. */
    private void sweepAllPets(Group g, ServerPlayer driver) {
        if (driver == null) return;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity e : level.getAllEntities()) claimPet(g, e, driver);
        }
    }

    /**
     * An entity entered a world (chunk load, spawn, dimension change). If a team member owns it,
     * index it for that team's swaps — and if the team is live, hand it straight to the driver so a
     * pet streaming in mid-turn doesn't spend the rest of the turn obeying a spectator.
     */
    public void onEntityLoad(Entity e) {
        if (!(e instanceof OwnableEntity owned)) return;
        EntityReference<LivingEntity> ref = owned.getOwnerReference();
        if (ref == null) return;
        UUID ownerId = ref.getUUID();
        if (ownerId == null) return;
        Group g = groupOf(ownerId);
        if (g == null) return;
        g.petIds.add(e.getUUID());
        if (!g.running) return;
        ServerPlayer driver = server.getPlayerList().getPlayer(g.currentDriver());
        if (driver != null) claimPet(g, e, driver);
    }

    // ------------------------------------------------------------ shared inventory
    /** Create the team's shared body storage as a deep copy of a player's inventory. */
    private void seedBody(Group g, ServerPlayer from) {
        SharedInv src = (SharedInv) from.getInventory();
        NonNullList<ItemStack> main = src.controlswap$items();
        g.bodyItems = NonNullList.withSize(main.size(), ItemStack.EMPTY);
        for (int i = 0; i < main.size(); i++) g.bodyItems.set(i, main.get(i).copy());

        EnumMap<EquipmentSlot, ItemStack> srcMap = ((EquipMap) (Object) src.controlswap$equipment()).controlswap$map();
        g.bodyMap = new EnumMap<>(EquipmentSlot.class);
        for (var e : srcMap.entrySet()) g.bodyMap.put(e.getKey(), e.getValue().copy());

        seedEnder(g, from);
    }

    /**
     * Create the team's shared ender chest as a deep copy of a player's. Also the migration path for
     * a team that predates ender sharing: back then every driver carried a copy of the body's ender
     * chest, so the current driver's is the body's.
     */
    private void seedEnder(Group g, ServerPlayer from) {
        var ec = from.getEnderChestInventory();
        g.bodyEnder = NonNullList.withSize(ec.getContainerSize(), ItemStack.EMPTY);
        for (int i = 0; i < ec.getContainerSize(); i++) g.bodyEnder.set(i, ec.getItem(i).copy());
    }

    /** Point a member's inventory at the team body and push it to their client. */
    private void shareMember(Group g, ServerPlayer p) {
        if (g.bodyItems == null || g.bodyMap == null) return;
        ((SharedInv) p.getInventory()).controlswap$shareWith(g.bodyItems, g.bodyMap);
        p.containerMenu.broadcastFullState();
        shareEnder(g, p);
    }

    /** Point a member's ender chest at the team's, if the team has one yet. Idempotent. */
    private void shareEnder(Group g, ServerPlayer p) {
        if (g.bodyEnder == null) return;
        ((SharedEnder) p.getEnderChestInventory()).controlswap$enderShareWith(g.bodyEnder);
    }

    /** Hand a member back their own inventory and ender chest. */
    private void unshareMember(ServerPlayer p) {
        ((SharedInv) p.getInventory()).controlswap$unshare();
        ((SharedEnder) p.getEnderChestInventory()).controlswap$enderUnshare();
    }

    /** Bind a member to the body only if it isn't already (mid-game joins / respawns). */
    private void ensureShared(Group g, ServerPlayer p) {
        if (g.bodyItems == null) return;
        if (!((SharedInv) p.getInventory()).controlswap$isShared()) shareMember(g, p);
        // Safety net for a member who bound before the team had an ender chest to bind to.
        else if (!((SharedEnder) p.getEnderChestInventory()).controlswap$enderShared()) shareEnder(g, p);
    }

    /** Mirror the driver's active effects onto a spectator (add / refresh / remove to match). */
    private void syncEffects(ServerPlayer driver, ServerPlayer spec) {
        for (MobEffectInstance e : driver.getActiveEffects()) {
            MobEffectInstance cur = spec.getEffect(e.getEffect());
            if (cur == null || cur.getAmplifier() != e.getAmplifier() || cur.getDuration() < e.getDuration() - 40) {
                spec.addEffect(new MobEffectInstance(e));
            }
        }
        for (MobEffectInstance e : new ArrayList<>(spec.getActiveEffects())) {
            var holder = e.getEffect();
            if (!driver.hasEffect(holder)) spec.removeEffect(holder);
        }
    }

    /** Move in-flight ender pearls from the old driver to the new one (pearls teleport their owner). */
    private void transferEnderPearls(ServerPlayer old, ServerPlayer next) {
        if (old == null || old == next) return;
        for (ThrownEnderpearl pearl : new ArrayList<>(old.getEnderPearls())) {
            old.deregisterEnderPearl(pearl);
            pearl.setOwner(next);
            next.registerEnderPearl(pearl);
        }
    }

    private void lockSpectators(Group g, ServerPlayer driver) {
        // The incoming driver may still be camera-locked onto the PREVIOUS driver from their stint as
        // a spectator (nothing reset it). For a non-spectator gamemode the client quietly drops the
        // lock when leaving spectator, but a SPECTATOR-gamemode team keeps it: the new driver would
        // stay watching the old driver (who is now locked back onto them) — a camera loop that reads
        // as the new driver jittering in place while the old one flies free. Re-point the driver's
        // camera at themselves so they control their own view. Free for non-spectator teams (no-op
        // when the camera is already self).
        driver.setCamera(driver);
        for (UUID u : g.order) {
            if (u.equals(driver.getUUID())) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p == null) continue;
            if (!p.isSpectator()) setMode(p, GameType.SPECTATOR);
            p.setCamera(driver);
            if (driver.isPassenger()) {
                p.connection.send(new ClientboundSetPassengersPacket(driver.getVehicle()));
            }
        }
    }

    // ---------------------------------------------------------------------- events
    /**
     * The live driver is being removed from the world (logout). If they were riding, vanilla is
     * about to save the vehicle onto their player data and delete it from the world ("the boat
     * disappears"). Dismount them first so vanilla leaves the vehicle in place, and stash it so the
     * next swap re-seats the incoming driver on it. Called from PlayerListMixin at the HEAD of
     * {@code PlayerList.remove}, before vanilla's save/remove-mount branch.
     */
    public void onDriverDisconnect(ServerPlayer p) {
        Group g = groupOf(p.getUUID());
        if (g == null || !g.running) return;
        if (!p.getUUID().equals(g.currentDriver())) return; // only the live body holds the vehicle
        // Snapshot the body as they leave: the swap this triggers (or a later restart-resume) hands
        // off their latest progress instead of the stale turn-start capture.
        if (p.isAlive()) g.body.captureFrom(p);
        Entity vehicle = p.getVehicle();
        if (vehicle == null || vehicle.isRemoved()) return;
        p.stopRiding();          // detach so vanilla's "remove player mount" branch is skipped
        g.pendingVehicle = vehicle; // the next driver inherits it on the swap this triggers next tick
    }

    /**
     * Mirror a single advancement criterion the driver just earned onto every other online member,
     * so the whole team shares one advancement progress. This is what keeps an advancement from
     * firing again (and re-announcing) for the next player after a swap — they already have it.
     * Called from {@code PlayerAdvancementsMixin} once the driver's own {@code award} succeeds; the
     * mixin guards these propagated awards so they don't re-announce or recurse.
     */
    public void shareAdvancementCriterion(Group g, ServerPlayer earner, AdvancementHolder advancement, String criterion) {
        for (UUID u : g.order) {
            if (u.equals(earner.getUUID())) continue;
            ServerPlayer m = server.getPlayerList().getPlayer(u);
            if (m != null) m.getAdvancements().award(advancement, criterion);
        }
    }

    public void onPlayerRespawn(ServerPlayer p) {
        Group g = groupOf(p.getUUID());
        if (g == null || !g.running) return;
        g.lastCooldownSig = -1L; // respawn rebuilds the client — resend the body's cooldowns
        g.lastDriverSleep = -1;  // ...and the body's sleep timer
        if (p.getUUID().equals(g.currentDriver())) {
            // The respawned driver is the live body again. Respawn rebuilds the player
            // entity (fresh inventory object), so re-seed the body from whatever vanilla
            // left them (keepInventory on -> kept items; off -> empty) and re-bind everyone.
            setMode(p, g.gamemode);
            seedBody(g, p);
            g.body.captureFrom(p);
            for (UUID u : g.order) {
                ServerPlayer m = server.getPlayerList().getPlayer(u);
                if (m != null) shareMember(g, m);
            }
            lockSpectators(g, p);
        } else {
            setMode(p, GameType.SPECTATOR);
            shareMember(g, p); // fresh post-respawn inventory object -> rebind to the body
            // Respawn rebuilds the client (camera reset to self); the per-tick camera re-assert in
            // enforce snaps the view back, and this window re-seats them if the driver is riding.
            g.reseatTicks.put(p.getUUID(), RESEAT_TICKS);
        }
    }

    // ---------------------------------------------------------------- shared respawn
    /**
     * Called from the ServerPlayer mixin whenever a member's respawn point changes (bed,
     * respawn anchor, /spawnpoint, …). The team shares one body, so it should share one
     * respawn point: copy the new point onto every teammate.
     */
    public void onRespawnConfigSet(ServerPlayer source) {
        if (propagatingRespawn) return; // we're the ones writing to teammates — don't recurse
        Group g = groupOf(source.getUUID());
        if (g == null || !g.running) return;
        shareRespawn(g, source);
    }

    /** Copy {@code source}'s respawn config onto every other online member of the group. */
    private void shareRespawn(Group g, ServerPlayer source) {
        if (propagatingRespawn) return;
        propagatingRespawn = true;
        try {
            for (UUID u : g.order) {
                if (u.equals(source.getUUID())) continue;
                ServerPlayer m = server.getPlayerList().getPlayer(u);
                if (m != null) m.setRespawnPosition(source.getRespawnConfig(), false);
            }
        } finally {
            propagatingRespawn = false;
        }
    }

    // --------------------------------------------------------------------- helpers
    private ServerPlayer firstOnlineFrom(Group g, int startIndex) {
        int n = g.order.size();
        for (int i = 0; i < n; i++) {
            UUID u = g.order.get(((startIndex % n) + n + i) % n);
            if (g.benched.contains(u)) continue; // benched member — never takes the wheel
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null && !awaitingRespawn(p)) return p;
        }
        return null;
    }

    /**
     * True while the player is sitting on the respawn screen — dead, but not yet respawned, so
     * their entity is still in the world with 0 health. Such a member is skipped by the rotation
     * ({@link #firstOnlineFrom}): handing them the body would put a corpse in the driver's seat,
     * so nobody could move it and the next driver would inherit 0 health. They rejoin the rotation
     * automatically once they click respawn.
     */
    private static boolean awaitingRespawn(ServerPlayer p) {
        return p != null && !p.isAlive();
    }

    // ---------------------------------------------------------- team-as-player selectors
    // With treatTeamAsPlayer on, EntityArgument resolutions treat each running team as one "player".
    // How depends on the COMMAND (resolved from the CommandContext in EntityArgumentMixin, which is
    // why these take a command name):
    //   COLLAPSE (default: give/tp/effect/kill/…) — every member, and the team name, resolve to the
    //             team's live driver (= the shared body); hidden spectators drop out. Typing a hidden
    //             member's NAME is an error, not a back door onto the body (isHiddenMemberName).
    //   EXPAND   (title/tellraw/playsound/particle/stopsound) — a member or the team name resolves to
    //             ALL online members, so client-side feedback reaches spectators too, not just the body.
    //   SUPPRESS (kick/msg/tell/w/spectate + Control Swap's own commands) — no remap; target the real
    //             individual(s) a selector names. Team names do not resolve for these.
    // Non-members and members of stopped teams always resolve to themselves (vanilla).

    // The mode table lives in TeamMode because the CLIENT needs the same answer for autofill.
    private static Mode modeFor(String command) {
        return TeamMode.forCommand(command);
    }

    private ServerPlayer driverOf(Group g) {
        return server.getPlayerList().getPlayer(g.currentDriver());
    }

    /**
     * True for a non-driver member of a RUNNING team — a camera-locked spectator that is not an
     * independently addressable player. {@code EntitySelectorMixin} drops these from the selector
     * candidate pool (before sort/limit/random), so a team is one candidate (its driver = the body):
     * {@code @a}/{@code @e}/{@code @r}/{@code /execute as @a}/{@code /team … @a} see one player per
     * team, and a random pick can't land on the same team twice. Their NAME doesn't reach them either
     * — that path skips the pool, so it's rejected separately in {@link #isHiddenMemberName}.
     */
    public boolean isNonDriverMember(Entity e) {
        if (!(e instanceof ServerPlayer p)) return false;
        Group g = groupOf(p.getUUID());
        return g != null && g.running && !p.getUUID().equals(g.currentDriver());
    }

    private List<ServerPlayer> onlineMembers(Group g) {
        List<ServerPlayer> list = new ArrayList<>();
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) list.add(p);
        }
        return list;
    }

    /** The running team with this exact name whose driver is online, or null. */
    private Group runningTeamByName(String name) {
        if (name == null) return null;
        Group g = group(name);
        return (g != null && g.running && driverOf(g) != null) ? g : null;
    }

    /**
     * Resolve a bare team NAME used as a target ({@code /give <team> …}). Returns the players it maps
     * to (driver for COLLAPSE, all members for EXPAND), or null if the name isn't a running team or the
     * command suppresses remapping. Called at the getter HEAD so it lands before the empty-result throw.
     */
    public List<ServerPlayer> teamNameTargets(String name, String command) {
        if (!treatTeamAsPlayer) return null;
        Mode mode = modeFor(command);
        if (mode == Mode.SUPPRESS) return null;
        Group g = runningTeamByName(name);
        if (g == null) return null;
        return mode == Mode.EXPAND ? onlineMembers(g) : List.of(driverOf(g));
    }

    /** Post-process a resolved player list: collapse members to the driver, or expand to all members. */
    public List<ServerPlayer> resolvePlayers(List<ServerPlayer> raw, String command) {
        if (!treatTeamAsPlayer) return raw;
        Mode mode = modeFor(command);
        if (mode == Mode.SUPPRESS || raw.isEmpty()) return raw;
        LinkedHashSet<ServerPlayer> out = new LinkedHashSet<>();
        for (ServerPlayer p : raw) {
            Group g = groupOf(p.getUUID());
            if (g == null || !g.running) {
                out.add(p); // non-member / stopped team — vanilla
            } else if (mode == Mode.EXPAND) {
                out.addAll(onlineMembers(g));
            } else {
                ServerPlayer body = driverOf(g);
                if (body != null) out.add(body);
            }
        }
        return new ArrayList<>(out);
    }

    /** Post-process a resolved entity list: player members collapse/expand; other entities pass through. */
    public List<Entity> resolveEntities(List<? extends Entity> raw, String command) {
        if (!treatTeamAsPlayer) return new ArrayList<>(raw);
        Mode mode = modeFor(command);
        if (mode == Mode.SUPPRESS) return new ArrayList<>(raw);
        LinkedHashSet<Entity> out = new LinkedHashSet<>();
        for (Entity e : raw) {
            if (e instanceof ServerPlayer p) {
                Group g = groupOf(p.getUUID());
                if (g != null && g.running) {
                    if (mode == Mode.EXPAND) out.addAll(onlineMembers(g));
                    else { ServerPlayer body = driverOf(g); if (body != null) out.add(body); }
                    continue;
                }
            }
            out.add(e);
        }
        return new ArrayList<>(out);
    }

    /** Single-player resolution: a running-team member collapses to the driver (EXPAND is multi-only). */
    public ServerPlayer resolveSinglePlayer(ServerPlayer raw, String command) {
        if (!treatTeamAsPlayer || raw == null || modeFor(command) == Mode.SUPPRESS) return raw;
        Group g = groupOf(raw.getUUID());
        if (g == null || !g.running) return raw;
        ServerPlayer body = driverOf(g);
        return body != null ? body : raw;
    }

    /** Single-entity resolution: only players get collapsed onto their team's driver. */
    public Entity resolveSingleEntity(Entity raw, String command) {
        return raw instanceof ServerPlayer p ? resolveSinglePlayer(p, command) : raw;
    }

    /** The team's live driver for a single-target team name ({@code /spectate <team>}), or null. */
    public ServerPlayer teamNameSingle(String name, String command) {
        List<ServerPlayer> targets = teamNameTargets(name, command);
        return (targets == null || targets.isEmpty()) ? null : targets.get(0);
    }

    // -------- autofill (EntityArgumentMixin.listSuggestions post-processes the real Suggestions) ----
    /** Whether a command's entity/player autofill should hide running-team members and offer team names. */
    public boolean suggestTeams(String command) {
        return treatTeamAsPlayer && modeFor(command) != Mode.SUPPRESS;
    }

    /**
     * True if a bare typed player NAME must be rejected outright: it belongs to ANY member of a running
     * team — the driver included — and the command isn't one that deliberately addresses real
     * individuals.
     *
     * <p>Team-as-player means the team is the only handle on the body. {@code @a} already yields one
     * player per team ({@link #isNonDriverMember}) and autofill offers only team names, so personal
     * names can't stay a parallel way in. The driver's name is rejected along with the rest: which
     * member is driving is an implementation detail that changes every period, so a command written
     * against it would silently retarget on the next swap.</p>
     *
     * <p>SUPPRESS commands (kick/msg/spectate/controlswap) remain the escape hatch for addressing a
     * real individual — which is also what keeps {@code /controlswap removeplayer <name>} working.</p>
     */
    public boolean isHiddenMemberName(String name, String command) {
        if (!treatTeamAsPlayer || name == null || modeFor(command) == Mode.SUPPRESS) return false;
        return isRunningTeamMemberName(name);
    }

    /** True if this online-player name belongs to a member of a running team (hide it from autofill). */
    public boolean isRunningTeamMemberName(String name) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p == null) return false;
        Group g = groupOf(p.getUUID());
        return g != null && g.running;
    }

    /** Seconds of level counting before a swap. The fourth, higher ding is sent by {@link #swap}. */
    private static final int COUNTDOWN_SECONDS = 3;

    /**
     * Beep the two players a swap is about to move control between: the outgoing driver hears the
     * "swap off" countdown, the incoming one hears "swap on". Nobody else is involved, so nobody else
     * is sent anything.
     *
     * <p>Called only on ticks where the timer actually moved, so a turn held on the respawn screen —
     * or held because the driver is the only eligible member — doesn't beep; the countdown then
     * resumes with the timer, staying in step with the boss bar. Whether the beep is audible is the
     * recipient's own setting, decided client-side.</p>
     *
     * @param next the member who would take over, never null (the caller only ticks the timer when
     *             there is one).
     */
    private void sendCountdown(Group g, ServerPlayer driver, ServerPlayer next) {
        if (g.timer % 20 != 0 || g.timer > COUNTDOWN_SECONDS * 20) return;

        int secondsLeft = g.timer / 20;
        ServerPlayNetworking.send(driver, new SwapCountdownPayload(secondsLeft));
        ServerPlayNetworking.send(next, new SwapCountdownPayload(secondsLeft));
    }

    // Signature of the last autofill picture pushed to clients; null forces a resend (fresh client).
    private String lastHintSig = null;

    /**
     * Push the hidden-name / team-name lists to every client when they change.
     *
     * <p>This has to be pushed because entity-argument autofill is built CLIENT-side: vanilla's
     * {@code EntityArgument} implements {@code listSuggestions} itself, so a client answers
     * {@code /give <tab>} from its own tab list without asking the server. Filtering it in the mixin
     * alone therefore only ever worked on the HOST, whose integrated server put a live
     * {@code GroupManager} in the same JVM; every remote client saw unfiltered vanilla names.
     *
     * <p>Cheap enough to check every tick (a handful of short strings) and that way it picks up every
     * cause of a change — start/stop, add/remove, bench, join/leave, the settings toggle — without a
     * call at each site.</p>
     */
    private void syncTeamHints() {
        List<String> teams = new ArrayList<>();
        List<String> members = new ArrayList<>();
        if (treatTeamAsPlayer) {
            for (Group g : groups.values()) {
                if (!g.running) continue;
                if (driverOf(g) != null) teams.add(g.name); // no driver online = no body to target
                for (ServerPlayer p : onlineMembers(g)) members.add(p.getGameProfile().name());
            }
        }
        String sig = teams + "|" + members;
        if (sig.equals(lastHintSig)) return;
        lastHintSig = sig;
        TeamHintsPayload payload = new TeamHintsPayload(teams, members);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(p, payload);
    }

    /** Names of running teams whose driver is online, to offer as autofill targets. */
    public List<String> runningTeamNames() {
        List<String> names = new ArrayList<>();
        for (Group g : groups.values()) {
            if (g.running && driverOf(g) != null) names.add(g.name);
        }
        return names;
    }

    /**
     * @param next the member who will ACTUALLY take over — the next ELIGIBLE one (skipping anyone
     *             disconnected, benched, or on the respawn screen), matching what swap() picks, or
     *             null when the driver is the sole eligible member. Resolved by the caller.
     */
    private void updateBossBar(Group g, ServerPlayer driver, ServerPlayer next,
                               boolean driverRespawning, boolean alone) {
        int secs = Math.max(0, g.timer / 20);
        // FACE_SLOT is two spaces reserved before each name; the client draws the player face
        // over them (BossHealthOverlayMixin), giving "<face><name>  ->  <face><name>  <time>s".
        String nextName = next != null ? name(next) : "—";
        // Both cases where the turn is HELD rather than counting down (see tick) say so in the slot
        // where the countdown normally sits, instead of showing a frozen timer as if it were live.
        Component tail = driverRespawning
                ? Component.literal("  respawning...").withStyle(ChatFormatting.RED)
                : alone
                ? Component.literal("  paused").withStyle(ChatFormatting.GRAY)
                : Component.literal("  " + secs + "s").withStyle(ChatFormatting.YELLOW);
        Component t = Component.literal(FACE_SLOT + name(driver))
                        .withStyle(driverRespawning ? ChatFormatting.RED : ChatFormatting.GREEN)
                .append(Component.literal("  ->  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(FACE_SLOT + nextName).withStyle(ChatFormatting.AQUA))
                .append(tail);
        g.bossBar.setName(t);
        g.bossBar.setVisible(true);
        // Fill up over the period (empty at the start of a turn, full just before the swap). Against
        // the CURRENT driver's period, so a member with a shorter turn still gets a full sweep.
        int period = g.currentPeriod();
        float frac = period <= 0 ? 0f : (float) (period - g.timer) / period;
        g.bossBar.setProgress(Math.max(0f, Math.min(1f, frac)));

        // Reconcile the bar's audience to EXACTLY this team's online members, so it is never
        // shown to other teams or non-participants. Add missing members; drop anyone shown it
        // who isn't (still) on the team.
        for (UUID u : g.order) {
            ServerPlayer pl = server.getPlayerList().getPlayer(u);
            if (pl != null && !g.bossBar.getPlayers().contains(pl)) g.bossBar.addPlayer(pl);
        }
        for (ServerPlayer viewer : new ArrayList<>(g.bossBar.getPlayers())) {
            if (!g.order.contains(viewer.getUUID())) g.bossBar.removePlayer(viewer);
        }

        // Tell members which faces to draw on this boss bar (driver + next). Resent twice a
        // second so newly-joined members and post-swap changes are picked up well within the
        // client's staleness window.
        if (hudTick % 10 == 0) sendBossFaces(g, driver, next);
    }

    private void sendBossFaces(Group g, ServerPlayer driver, ServerPlayer next) {
        UUID nextId = next != null ? next.getUUID() : driver.getUUID();
        BossFacesPayload payload = new BossFacesPayload(g.bossBar.getId(), driver.getUUID(), nextId);
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) ServerPlayNetworking.send(p, payload);
        }
    }

    private void broadcast(Group g, Component msg) {
        for (UUID u : g.order) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) p.sendSystemMessage(msg);
        }
    }

    private static String name(ServerPlayer p) {
        return p.getGameProfile().name();
    }

    /**
     * Best-effort display name for a member UUID. Prefers the live online name (and refreshes the
     * cache), then the cached name remembered from when they were last seen, then a short UUID.
     * The cache is what lets offline members still show their real names in the GUI and listings.
     */
    public String nameOf(UUID u) {
        ServerPlayer p = server.getPlayerList().getPlayer(u);
        if (p != null) {
            String n = p.getGameProfile().name();
            nameCache.put(u, n);
            return n;
        }
        return nameCache.getOrDefault(u, u.toString().substring(0, 8));
    }

    /** Remember a player's name so it's available after they go offline. */
    public void rememberName(ServerPlayer p) {
        if (p != null) nameCache.put(p.getUUID(), p.getGameProfile().name());
    }

    /** The persisted UUID→name cache (for ConfigStore). */
    public Map<UUID, String> nameCache() {
        return nameCache;
    }

    /** Benched members of a group, in rotation order, resolved to names. */
    public List<String> benchedNames(Group g) {
        List<String> names = new ArrayList<>();
        for (UUID u : g.order) if (g.benched.contains(u)) names.add(nameOf(u));
        return names;
    }
}
