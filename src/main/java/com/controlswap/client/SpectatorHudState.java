package com.controlswap.client;

import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;

/** Holds the most recent driver snapshot received from the server. */
@Environment(EnvType.CLIENT)
public final class SpectatorHudState {
    private static volatile SpectatorHudPayload latest;
    private static volatile long lastUpdateMs;

    // --- Driver view easing (see advanceDriverView) --------------------------------------------
    // All main-thread only: payloads are handed over with client().execute(...), and the advance
    // runs from START_CLIENT_TICK.
    private static float targetYaw, targetPitch;   // newest exact angles off the wire
    private static float renderYaw, renderPitch;   // what actually gets written to the driver
    private static double targetX, targetY, targetZ;
    private static double renderX, renderY, renderZ;
    private static boolean primed;
    private static int arrivals;                   // payloads received since the last tick
    private static int lastArrivals;               // debug build: what the last advance consumed
    private static int lagScore;

    // Walk speed, in blocks per tick, measured payload-to-payload rather than tick-to-tick — see
    // driverSpeed().
    private static double walkSpeed;
    private static double lastPayloadX, lastPayloadZ;
    private static boolean haveLastPayload;

    /** How far behind we let the score climb, i.e. the longest eased recovery (ticks). */
    private static final int LAG_MAX = 10;
    /** Fraction of the remaining error closed per tick while catching up. */
    private static final float LAG_ALPHA = 0.45f;

    private SpectatorHudState() {
    }

    public static void update(SpectatorHudPayload p) {
        latest = p;
        lastUpdateMs = System.currentTimeMillis();
        targetYaw = p.yRot();
        targetPitch = p.xRot();
        targetX = p.x();
        targetY = p.y();
        targetZ = p.z();
        arrivals++;

        // Walk speed for the animations. Measured between consecutive PAYLOADS, not between
        // client ticks: the server emits exactly one per server tick, so this is the driver's
        // true per-tick ground speed no matter how the packets bunch up in transit. Deriving it
        // from the entity's own per-tick delta instead is what made the bob jitter — that delta
        // is zero on a tick that received nothing and doubles on the tick that catches up. The
        // stream is TCP, so no sample is ever skipped and no smoothing is needed on top.
        if (haveLastPayload) {
            double dx = p.x() - lastPayloadX;
            double dz = p.z() - lastPayloadZ;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            walkSpeed = horiz < 1.0 ? horiz : 0.0; // a jump that big is a teleport, not a stride
        }
        lastPayloadX = p.x();
        lastPayloadZ = p.z();
        haveLastPayload = true;
    }

    /** Returns the snapshot, or null if none has arrived recently (i.e. not spectating). */
    public static SpectatorHudPayload current() {
        if (latest == null || System.currentTimeMillis() - lastUpdateMs > 600) return null;
        return latest;
    }

    /**
     * True while the local player is an active Control Swap spectator (a driver snapshot is live).
     * This is the single gate for the native-HUD overhaul: when it holds, the render-path mixins
     * unlock the real vanilla HUD/hand/crosshair and we mirror the driver's state onto the local
     * player ({@code ControlSwapClient#mirrorDriverToLocal}); otherwise everything is vanilla.
     */
    public static boolean spectating() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isSpectator() && current() != null;
    }

    /**
     * Advance the driver's look angles and body position by one client tick. Call exactly once per
     * tick, from START_CLIENT_TICK — the body write happens inside the driver entity's own tick
     * (see {@code RemotePlayerBodyMixin}), which is over before END_CLIENT_TICK runs, so advancing
     * at the end would hand that write a tick-stale value.
     *
     * <p>The server emits one payload per server tick, but they do not <em>arrive</em> one per
     * client tick: under lag they bunch up. A tick with no arrival re-wrote the same angle (camera
     * frozen) and the following tick applied the whole accumulated delta at once (camera snapped) —
     * freeze-freeze-<b>jump</b>. Vanilla never showed this because {@code InterpolationHandler}
     * spreads every update over 3 ticks; writing the exact angle straight through took the
     * precision and dropped the shock absorber with it.</p>
     *
     * <p>So ease toward the newest angle instead of assigning it, with the easing switched off
     * whenever the stream is actually healthy. {@code lagScore} rises on a tick that received
     * nothing and decays on a tick that did, so:</p>
     * <ul>
     *   <li>steady stream → score pinned at 0 → {@code alpha == 1}, i.e. <b>exactly</b> the
     *       assign-through behaviour, no added latency;</li>
     *   <li>an isolated miss (client/server tick phases drifting past each other, which happens on
     *       a perfectly good connection) → one eased tick, then straight back to 0;</li>
     *   <li>a real stall → the score climbs while it lasts and decays one per recovered tick, so
     *       the catch-up is spread over about as many ticks as were missed.</li>
     * </ul>
     *
     * <p>Holding also degrades nicely: with no fresh data the ease converges on the last known
     * angle, so the camera glides to a stop rather than locking dead mid-turn.</p>
     *
     * <p>Position rides the same score and the same alpha — it arrives in the same packets, so it
     * stutters on exactly the same ticks — and easing it costs the walk animations nothing, since
     * they read {@link #driverSpeed()} rather than the entity's per-tick delta. There is
     * deliberately <b>no distance guard</b> on it: a real discontinuity (dimension change, a
     * handoff) comes with a change of driver entity, which {@code resetDriverView} already snaps,
     * and a healthy stream sits at {@code lagScore == 0} where the assignment is direct anyway.</p>
     */
    public static void advanceDriverView() {
        if (arrivals == 0) lagScore = Math.min(LAG_MAX, lagScore + 1);
        else lagScore = Math.max(0, lagScore - 1);
        lastArrivals = arrivals; // debug build only
        arrivals = 0;

        if (!primed || lagScore == 0) {
            renderYaw = targetYaw;
            renderPitch = targetPitch;
            renderX = targetX;
            renderY = targetY;
            renderZ = targetZ;
            primed = true;
            return;
        }
        renderYaw = Mth.rotLerp(LAG_ALPHA, renderYaw, targetYaw);
        renderPitch = Mth.rotLerp(LAG_ALPHA, renderPitch, targetPitch);
        renderX += (targetX - renderX) * LAG_ALPHA;
        renderY += (targetY - renderY) * LAG_ALPHA;
        renderZ += (targetZ - renderZ) * LAG_ALPHA;
    }

    /**
     * Drop the eased angles so the next {@link #advanceDriverView()} snaps, and forget the walk
     * speed's previous sample. For genuine discontinuities — a handoff to a different driver, a
     * dimension change, the end of a spectating stint — where easing across the gap would sweep
     * the camera through a turn that never happened, and where the first position delta of the
     * new driver isn't a stride.
     */
    public static void resetDriverView() {
        primed = false;
        lagScore = 0;
        arrivals = 0;
        walkSpeed = 0.0;
        haveLastPayload = false;
    }

    // --- Debug build: read-only windows onto the easing, for ClientJitterDebug -------------------
    // The whole diagnosis hangs on being able to compare the newest value off the wire against what
    // the easing actually rendered, so both sides of every pair are exposed. Nothing writes here.

    /** How many payloads the most recent {@link #advanceDriverView()} had to work with. */
    public static int debugArrivals() {
        return lastArrivals;
    }

    /** The easing's lag score: 0 means it is assigning straight through (no smoothing at all). */
    public static int debugLagScore() {
        return lagScore;
    }

    public static float debugTargetYaw() {
        return targetYaw;
    }

    public static float debugTargetPitch() {
        return targetPitch;
    }

    public static double debugTargetX() {
        return targetX;
    }

    public static double debugTargetZ() {
        return targetZ;
    }

    /** True once a driver snapshot has been applied, i.e. the values below mean something. */
    public static boolean hasDriverView() {
        return primed;
    }

    /** The driver's yaw for this tick, eased. Valid after {@link #advanceDriverView()}. */
    public static float lookYaw() {
        return renderYaw;
    }

    /** The driver's pitch for this tick, eased. Valid after {@link #advanceDriverView()}. */
    public static float lookPitch() {
        return renderPitch;
    }

    /** The driver's body position for this tick, eased. Valid after {@link #advanceDriverView()}. */
    public static double bodyX() {
        return renderX;
    }

    public static double bodyY() {
        return renderY;
    }

    public static double bodyZ() {
        return renderZ;
    }

    /**
     * The driver's horizontal ground speed in blocks per tick, as the walk animations want it —
     * the same quantity vanilla derives from an entity's own per-tick position delta, but measured
     * between server payloads so packet bunching can't turn it into a stutter. Drives both limb
     * swing ({@code LivingEntityWalkSpeedMixin}) and view bob ({@code AbstractClientPlayerBobMixin}).
     */
    public static double driverSpeed() {
        return walkSpeed;
    }

    /**
     * The team's gamemode — the one the driver is actually in — for the current snapshot, defaulting
     * to SURVIVAL when none is live. The spectator HUD renders as this gamemode instead of always
     * survival ({@code HudSurvivalUnlockMixin}): a creative body hides hearts/hunger/XP, a spectator
     * body shows the (empty) spectator HUD, survival/adventure keep the full HUD. Also drives the
     * block-selection outline ({@code GameRendererBlockOutlineMixin}).
     */
    public static GameType driverGameMode() {
        SpectatorHudPayload p = current();
        if (p == null) return GameType.SURVIVAL;
        GameType mode = GameType.byId(p.gameMode());
        return mode != null ? mode : GameType.SURVIVAL;
    }

    /**
     * True while the driver is rowing a boat, i.e. while the first-person hand should be dipped off
     * the bottom of the screen. Vanilla drives that from {@code LocalPlayer.handsBusy}, which is set
     * from the local player's own input and so is permanently false on a spectator's client — the
     * server rebuilds it for the driver and streams it ({@code GroupManager.rowingBoat}).
     */
    public static boolean driverHandsBusy() {
        SpectatorHudPayload p = current();
        return p != null && p.handsBusy();
    }

    /**
     * The driver's sleep timer ({@code Player.sleepCounter}), 0 when awake. Mirrored onto the local
     * player each tick so vanilla's own fade-to-black sleep overlay renders for the spectator too —
     * it reads {@code mc.player.getSleepTimer()}, and a spectator's is always 0.
     */
    public static int driverSleepTicks() {
        SpectatorHudPayload p = current();
        return p == null ? 0 : p.sleepTicks();
    }

    /** True while the driver is dead and sitting on the respawn screen (the team's turn is held). */
    public static boolean driverDead() {
        SpectatorHudPayload p = current();
        return p != null && p.dead();
    }

    /**
     * The driver's nether-portal overlay ramp, 0..1 — vanilla's
     * {@code LocalPlayer.portalEffectIntensity}, which is built on the driver's own client from its
     * own portal collision and never synced, so the server replays it
     * ({@code GroupManager.updatePortalEffect}) and it is mirrored onto the local player.
     */
    public static float driverPortalIntensity() {
        SpectatorHudPayload p = current();
        return p == null ? 0f : p.portalIntensity();
    }

    /** True when the local player is an active Control Swap spectator whose driver flagged blindness. */
    public static boolean blindActive() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isSpectator()) return false;
        SpectatorHudPayload p = current();
        return p != null && p.blind();
    }

    /**
     * The DRIVER's jumpable mount (horse/camel/…), or null. The HUD's jump-bar checks ask the
     * local player, who rides nothing while spectating — the mixins reroute them here.
     */
    public static PlayerRideableJumping driverJumpableVehicle() {
        Minecraft mc = Minecraft.getInstance();
        return spectating()
                && mc.getCameraEntity() instanceof Player driver && driver != mc.player
                && driver.getVehicle() instanceof PlayerRideableJumping jumpable
                ? jumpable : null;
    }
}
