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

    // --- Driver view playout (see advanceDriverView) --------------------------------------------
    // All main-thread only: payloads are handed over with client().execute(...), and the advance
    // runs from START_CLIENT_TICK.

    /**
     * The last few samples off the wire. Only the two either side of the playout point are ever
     * read, so this only has to outlast {@link #MAX_DELAY} plus room for a burst.
     */
    private static final int BUFFER = 8;
    private static final float[] sampleYaw = new float[BUFFER];
    private static final float[] samplePitch = new float[BUFFER];
    private static final double[] sampleX = new double[BUFFER];
    private static final double[] sampleY = new double[BUFFER];
    private static final double[] sampleZ = new double[BUFFER];
    private static final double[] sampleSpeed = new double[BUFFER];

    /** Index of the newest sample, counting from the start of this spectating stint. */
    private static long head = -1;
    /** Where the camera sits on that same index line. Fractional — that is what makes it smooth. */
    private static double playout;
    /** Samples consumed per client tick, smoothed. Nominally 1.0; see the clock recovery below. */
    private static double rate = 1.0;
    private static int arrivals;                   // payloads received since the last tick
    private static boolean primed;

    private static float renderYaw, renderPitch;   // what actually gets written to the driver
    private static double renderX, renderY, renderZ, renderSpeed;

    /** How far behind the newest sample the playout point is held, in server ticks. */
    private static final double DELAY = 1.0;
    /** Cap on the backlog, so a stall's catch-up can't sweep the camera through a whole turn. */
    private static final double MAX_DELAY = 4.0;
    /** Per-tick fraction of the delay error corrected — the position half of the clock recovery. */
    private static final double CORRECTION = 0.05;
    /** Smoothing on the rate estimate (~50 ticks), and the range it is allowed to reach. */
    private static final double RATE_SMOOTHING = 0.02;
    private static final double RATE_MIN = 0.75;   // a 15 TPS server
    private static final double RATE_MAX = 1.25;   // a client running catch-up ticks

    private SpectatorHudState() {
    }

    public static void update(SpectatorHudPayload p) {
        latest = p;
        lastUpdateMs = System.currentTimeMillis();

        // Walk speed for the animations, measured between consecutive PAYLOADS rather than between
        // client ticks: the server emits exactly one per server tick, so this is the driver's true
        // per-tick ground speed no matter how the packets bunch up in transit. It is stored with
        // the sample it belongs to, so the playout below hands the animations the speed from the
        // same moment as the position they are animating — deriving it from the entity's own
        // per-tick delta instead is what used to make the bob shudder.
        double speed = 0.0;
        if (head >= 0) {
            int prev = slot(head);
            double dx = p.x() - sampleX[prev];
            double dz = p.z() - sampleZ[prev];
            double horiz = Math.sqrt(dx * dx + dz * dz);
            speed = horiz < 1.0 ? horiz : 0.0; // a jump that big is a teleport, not a stride
        }

        int i = slot(++head);
        sampleYaw[i] = p.yRot();
        samplePitch[i] = p.xRot();
        sampleX[i] = p.x();
        sampleY[i] = p.y();
        sampleZ[i] = p.z();
        sampleSpeed[i] = speed;
        arrivals++;
    }

    private static int slot(long index) {
        return (int) (index % BUFFER);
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
     * <p><b>The problem this solves.</b> The server emits exactly one payload per server tick, and
     * TCP delivers every one of them in order — but they do not <em>land</em> one per client tick.
     * The client's tick boundary and the payload's arrival are two independent 20 Hz clocks, and
     * when the arrival happens to fall <em>on</em> the boundary, a couple of milliseconds of jitter
     * in either clock flips it from one side to the other. Writing the newest value straight onto
     * the driver then renders a tick with no arrival as <b>no movement at all</b> and the next tick
     * as <b>double</b> movement. Measured on a two-instance LAN setup: the joining client sat
     * comfortably mid-tick and saw that on 1.8% of ticks, while the host's arrival sat on the
     * boundary and saw 23% dead-stopped ticks and 23% doubled ones — a hard stutter about ten times
     * a second, for the whole session. It is a phase offset, decided by luck at startup and stable
     * for as long as the process lives; it is not lag, and no amount of "catch up when behind"
     * helps, because the stream is never behind. (An earlier attempt did exactly that and, as the
     * trace showed, contributed literally nothing: rendered jerk equalled target jerk to three
     * decimals on every measurement window.)</p>
     *
     * <p><b>The fix: play the stream out on our own clock.</b> Samples are buffered and the camera
     * reads a <em>fractional</em> position on the sample-index line, held {@link #DELAY} sample
     * behind the newest arrival and advanced once per client tick. Because the samples are one
     * server tick apart by construction, sampling that line at a steady rate produces steady motion
     * no matter when the packets actually turn up — a tick with no arrival still advances through
     * the gap between the two samples it already holds, and a tick with two arrivals still advances
     * by one. The cost is a fixed one-tick (50 ms) delay, which is what buys the tick of slack the
     * phase error needs. Vanilla's {@code InterpolationHandler}, which this whole subsystem replaced
     * for its 1.4° quantization, spends 3 ticks on the same job.</p>
     *
     * <p><b>Clock recovery.</b> Two corrections keep the playout point where it belongs. The
     * positional one pulls it back toward {@code head - DELAY} by {@link #CORRECTION} of the error
     * each tick, absorbing ordinary drift. The rate one matters more than it looks: a proportional
     * correction alone cannot cancel a <em>rate</em> mismatch, so a server ticking below 20 TPS
     * would leave the playout point pinned against the newest sample and hand back the exact
     * stutter this exists to remove. So the advance per tick is a smoothed estimate of samples
     * actually received per tick, clamped to a sane band ({@link #RATE_MIN}…{@link #RATE_MAX}) so a
     * stall can't drag it to zero.</p>
     *
     * <p>Both ends are clamped: never past the newest sample (that would be extrapolation — inventing
     * a turn the driver never made), and never more than {@link #MAX_DELAY} behind, so recovering
     * from a stall can't sweep the camera through everything that happened during it. Holding still
     * degrades well: with nothing new arriving the playout point pins to the newest sample and the
     * camera glides to a stop rather than locking dead mid-turn.</p>
     *
     * <p>Position and angles ride the same playout point — they arrive in the same packets, so they
     * were mis-phased on exactly the same ticks. So does the walk speed the animations read
     * ({@link #driverSpeed()}), which keeps the legs in step with the body they belong to.</p>
     */
    public static void advanceDriverView() {
        if (head < 1) return; // need two samples before there is anything to interpolate between

        if (!primed) {
            playout = head - DELAY;
            primed = true;
        } else {
            // Rate first: how many samples a client tick is really worth. Converges on 1.0 for a
            // healthy 20 TPS server (an alternating 0, 2, 0, 2 arrival pattern averages to exactly
            // that) and on the true ratio for anything else.
            rate = Mth.clamp(rate + (arrivals - rate) * RATE_SMOOTHING, RATE_MIN, RATE_MAX);
            playout += rate;
            playout += (head - DELAY - playout) * CORRECTION;
        }
        arrivals = 0;
        playout = Mth.clamp(playout, Math.max(0.0, head - MAX_DELAY), (double) head);

        long index = (long) Math.floor(playout);
        float alpha = (float) (playout - index);
        boolean atHead = index >= head; // nothing newer to interpolate towards — hold
        int a = slot(index);
        int b = atHead ? a : slot(index + 1);

        renderYaw = Mth.rotLerp(alpha, sampleYaw[a], sampleYaw[b]);
        renderPitch = Mth.rotLerp(alpha, samplePitch[a], samplePitch[b]);
        renderX = Mth.lerp(alpha, sampleX[a], sampleX[b]);
        renderY = Mth.lerp(alpha, sampleY[a], sampleY[b]);
        renderZ = Mth.lerp(alpha, sampleZ[a], sampleZ[b]);
        // The motion being played out right now is the step INTO the sample ahead. Pinned at the
        // newest sample there is no step, and the body on screen is genuinely standing still, so
        // the limbs and the view bob should stop with it.
        renderSpeed = atHead ? 0.0 : sampleSpeed[b];
    }

    /**
     * Drop the buffered stream so the next {@link #advanceDriverView()} starts a fresh playout. For
     * genuine discontinuities — a handoff to a different driver, a dimension change, the end of a
     * spectating stint — where interpolating across the gap would sweep the camera through a turn
     * that never happened, and where the first position delta of the new driver isn't a stride.
     */
    public static void resetDriverView() {
        head = -1;
        playout = 0.0;
        rate = 1.0;
        arrivals = 0;
        primed = false;
        renderSpeed = 0.0;
    }

    /**
     * True once the playout has a sample either side of its read point, i.e. the values below mean
     * something. False for the first tick or two of a stint (and after every {@link
     * #resetDriverView()}), which is why the callers that write onto the driver entity are gated on
     * it — writing an unprimed value would flick the camera to the previous driver's aim.
     */
    public static boolean hasDriverView() {
        return primed;
    }

    /** The driver's yaw for this tick. Valid after {@link #advanceDriverView()}. */
    public static float lookYaw() {
        return renderYaw;
    }

    /** The driver's pitch for this tick. Valid after {@link #advanceDriverView()}. */
    public static float lookPitch() {
        return renderPitch;
    }

    /** The driver's body position for this tick. Valid after {@link #advanceDriverView()}. */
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
     * between server payloads so packet bunching can't turn it into a stutter, and taken from the
     * playout point so it describes the same moment as the body position being rendered. Drives both
     * limb swing ({@code LivingEntityWalkSpeedMixin}) and view bob ({@code AbstractClientPlayerBobMixin}).
     */
    public static double driverSpeed() {
        return renderSpeed;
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
