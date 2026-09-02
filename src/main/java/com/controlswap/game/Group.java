package com.controlswap.game;

import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.scores.TeamColor;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** One team controlling one shared character. */
public class Group {
    public final String name;
    public ChatFormatting color;
    public final List<UUID> order = new ArrayList<>(); // rotation order; also the membership list
    // Members benched from the rotation (e.g. AFK): still on the team and still spectators, but
    // never picked as driver. Toggled with /controlswap bench <player> <true|false>. Persisted.
    public final Set<UUID> benched = new HashSet<>();
    public int currentIndex = 0;                        // index in 'order' of the current driver
    public int timer = 0;                               // ticks remaining until the next swap
    public boolean running = false;
    public transient boolean paused = false;            // running but no eligible driver (edge-tracked, runtime only)
    // A running game restored from disk after a server restart: suspended until the first unbenched
    // member logs on, who takes the wheel with the persisted body state + remaining timer. Runtime only.
    public transient boolean resuming = false;

    // Per-team settings (seeded from the manager defaults when the group is created).
    public int periodTicks = 600;                       // this team's turn length
    // Per-MEMBER turn lengths, in ticks: a member listed here drives for their own period instead of
    // the team's (e.g. one player gets 5s while the rest get 30s). Absent = use periodTicks. The
    // timer is seeded from the INCOMING driver's period at each handoff, so a turn always runs the
    // length of whoever is holding the wheel. Persisted.
    public final Map<UUID, Integer> memberPeriods = new HashMap<>();
    public boolean spectatorBlindness = false;          // this team's spectator-blindness toggle
    // The TEAM's gamemode — what the live driver plays in (non-drivers are always SPECTATOR while
    // running). When something external (/gamemode, an adventure map's command blocks) changes the
    // driver's mode, it's recorded here so the next driver inherits it across swaps. Persisted.
    public GameType gamemode = GameType.SURVIVAL;
    public final SharedBodyState body = new SharedBodyState();
    public final ServerBossEvent bossBar;

    // The team's single shared inventory, live for the duration of a running game.
    // Every member's inventory is pointed at these collections; the driver edits
    // them and spectators view them read-only. Null while the group is stopped.
    public NonNullList<ItemStack> bodyItems;
    public EnumMap<EquipmentSlot, ItemStack> bodyMap;

    // The team's single shared ender chest, bound the same way. Shared rather than copied on each
    // handoff so a swap touches nothing: re-applying identical slots still marks the container
    // dirty, and listeners pay for it (ShulkerBoxTooltip writes a cache file to disk on the
    // receiving client's render thread). Null for a team that predates ender sharing until its
    // next start seeds it from the driver.
    public NonNullList<ItemStack> bodyEnder;

    // Entity UUIDs of this team's pets, so a swap re-owns them without sweeping the world. Runtime
    // only: rebuilt as pets stream in (GroupManager.onEntityLoad) and by the full sweep on start.
    public final Set<UUID> petIds = new HashSet<>();

    // Entity id of the driver's vehicle as last broadcast to spectators (-1 = none). Lets us
    // re-seat spectators only when the driver mounts/dismounts, not every tick — re-seating a
    // horse-family mount each tick made the spectator camera's pitch snap (jitter). Runtime only.
    public transient int lastVehicleId = -1;

    // Server-side replay of the driver's mount-jump charge, streamed to spectators in the HUD
    // payload. The charge itself is client-local on the driver (only the release reaches the
    // server), but the held jump key is input-synced, so GroupManager reruns the vanilla charge
    // formula off it each tick. Runtime only.
    public transient boolean jumpHeld = false;
    public transient int jumpRidingTicks = 0;
    public transient float jumpRidingScale = 0f;

    // Server-side replay of the driver's CLIENT hand-cooldown tickers (crosshair attack
    // indicator + first-person hand dip), streamed to spectators. The server's own tickers
    // can't be used: vanilla zeroes them on EVERY swing packet (ServerPlayer.swing), so mining
    // pinned the spectator's hand down. The driver's client only resets on a real melee attack
    // (attack ticker) or a held-item type change (both) — GroupManager replays exactly that.
    // Runtime only.
    public transient int replayAttackTicker = 100;
    public transient int replaySwapTicker = 100;
    public transient ItemStack lastMainHand = ItemStack.EMPTY;
    public transient int lastAttackTick = -100; // driver.tickCount of the last melee hit
    public transient int lastMiningActionTick = -100; // driver.tickCount of the last block-break action
    public transient int pendingAbortTick = -1; // ABORT seen, waiting to see if a START follows (retarget)
    public transient int lastUseTick = -100; // driver.tickCount of the last right-click interaction

    // Whether the driver was on the respawn screen last tick, so the death message behind the
    // spectators' death screen (DriverDeathPayload) is sent on the death itself and not only on the
    // periodic resend. Runtime only.
    public transient boolean driverWasDead = false;

    // Body sleep timer as last pushed to the live driver (BodySleepPayload). sleepCounter is
    // server-only, so a driver taking over a body that is already asleep would otherwise restart the
    // fade-to-black from bright. -1 forces a resend (a swap: the carried value usually EQUALS what
    // the previous driver was last sent, and it's the new one who has never seen it). Runtime only.
    public transient int lastDriverSleep = -1;

    // Server-side replay of the driver's nether-portal overlay ramp, streamed to spectators.
    // LocalPlayer.portalEffectIntensity is computed on the driver's own client from its own portal
    // collision and never synced, so we rerun the same +0.0125/-0.05 per-tick ramp here.
    // lastPortalTime is the driver's PortalProcessor.getPortalTime() as of last tick: it only RISES
    // on a tick the entity was actually inside the portal, which is the "inside this tick" signal
    // the server's own copy of the flag can't give us (handlePortal consumes it during the entity
    // tick, long before END_SERVER_TICK). Runtime only.
    public transient float portalIntensity = 0f;
    public transient int lastPortalTime = 0;

    // Signature of the body's item-cooldown SET (groups + their totals) as last streamed to members.
    // We only resend BodyCooldownsPayload when this changes — a cooldown added/removed — and let each
    // client tick its own ItemCooldowns down between updates (vanilla's own send-once-then-simulate
    // model). -1 forces a resend (e.g. after a swap re-applies cooldowns). Runtime only.
    public transient long lastCooldownSig = 0L;

    // Vehicle the driver was riding when they logged out, captured at disconnect (PlayerListMixin)
    // before vanilla would delete it with the player. The next swap re-seats the new driver on it
    // so the body keeps the boat/horse instead of it vanishing. Cleared once consumed. Runtime only.
    public transient Entity pendingVehicle = null;

    // UUID of the vehicle the driver was riding when the server suspended a running game, captured
    // in BodyStore. The vehicle is left in the world (a loose entity), so on restart-resume the new
    // driver re-mounts it by UUID. Persisted in controlswap_bodies.dat, not the JSON config.
    public transient UUID pendingVehicleId = null;
    // Ticks left to keep retrying that re-mount: the resume teleport force-loads the chunk, but the
    // vehicle entity can stream in a tick or two later, so we retry until it resolves. Runtime only.
    public transient int resumeMountTicks = 0;

    // Spectator UUID → ticks remaining to keep re-seating them on the driver's vehicle. After a
    // dimension change / reconnect / respawn the spectator's client rebuilds its world (camera reset
    // to self) and hasn't loaded the driver's vehicle yet, so a single ClientboundSetPassengersPacket
    // is dropped and the body shows up un-mounted at a stale position. We re-send it each tick of this
    // window so the body re-seats once the (new) vehicle streams in. Gated to transitions so normal
    // mounts keep the one-shot send that avoids horse-rotation jitter. Runtime only.
    public final transient Map<UUID, Integer> reseatTicks = new HashMap<>();

    public Group(String name, ChatFormatting color) {
        this.name = name;
        this.color = color;
        this.bossBar = new ServerBossEvent(UUID.randomUUID(), Component.literal(name), toBarColor(color), BossEvent.BossBarOverlay.PROGRESS);
    }

    public UUID currentDriver() {
        if (order.isEmpty()) return null;
        if (currentIndex >= order.size()) currentIndex = 0;
        return order.get(currentIndex);
    }

    /** Turn length for one member: their own override if they have one, else the team's period. */
    public int periodFor(UUID member) {
        Integer own = member == null ? null : memberPeriods.get(member);
        return own != null ? own : periodTicks;
    }

    /** Turn length of the CURRENT driver — the period {@link #timer} is counting down from. */
    public int currentPeriod() {
        return periodFor(currentDriver());
    }

    /** The longest turn any member of this team could get; the upper bound for a restored timer. */
    public int maxPeriodTicks() {
        int max = periodTicks;
        for (int v : memberPeriods.values()) max = Math.max(max, v);
        return max;
    }

    public UUID nextDriver() {
        if (order.isEmpty()) return null;
        return order.get((currentIndex + 1) % order.size());
    }

    // ---- Color bridges (26.2 split ChatFormatting's metadata out into world.scores.TeamColor) ----
    // The mod keeps team colors as ChatFormatting because text styling still takes it
    // (Component.withStyle(ChatFormatting)), but scoreboard teams now want an Optional<TeamColor>
    // and ChatFormatting lost its name/id/lookup accessors. These four helpers bridge the gap.

    /** Lowercase names of the 16 selectable team colors, for command autocomplete + parsing. */
    public static List<String> colorNames() {
        return TeamColor.VALUES.stream().map(TeamColor::getSerializedName).toList();
    }

    /** A color name ("white", "light_purple", …) to its ChatFormatting, or null if not a color. */
    public static ChatFormatting colorByName(String name) {
        if (name == null) return null;
        TeamColor tc = TeamColor.byName(name.toLowerCase(Locale.ROOT));
        return tc == null ? null : ChatFormatting.valueOf(tc.getSerializedName().toUpperCase(Locale.ROOT));
    }

    /** A ChatFormatting color to its lowercase name (for config persistence); null -> "white". */
    public static String colorName(ChatFormatting f) {
        return (f == null ? ChatFormatting.WHITE : f).name().toLowerCase(Locale.ROOT);
    }

    /** A ChatFormatting color to the scoreboard team's Optional<TeamColor> (empty if unmappable). */
    public static Optional<TeamColor> teamColor(ChatFormatting f) {
        if (f == null) return Optional.empty();
        return Optional.ofNullable(TeamColor.byName(f.name().toLowerCase(Locale.ROOT)));
    }

    public static BossEvent.BossBarColor toBarColor(ChatFormatting f) {
        if (f == null) return BossEvent.BossBarColor.WHITE;
        return switch (f) {
            case RED, DARK_RED -> BossEvent.BossBarColor.RED;
            case BLUE, DARK_BLUE, AQUA, DARK_AQUA -> BossEvent.BossBarColor.BLUE;
            case GREEN, DARK_GREEN -> BossEvent.BossBarColor.GREEN;
            case YELLOW, GOLD -> BossEvent.BossBarColor.YELLOW;
            case LIGHT_PURPLE, DARK_PURPLE -> BossEvent.BossBarColor.PURPLE;
            case WHITE, GRAY, DARK_GRAY -> BossEvent.BossBarColor.WHITE;
            default -> BossEvent.BossBarColor.PINK;
        };
    }
}
