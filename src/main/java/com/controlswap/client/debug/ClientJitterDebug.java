package com.controlswap.client.debug;

import com.controlswap.ControlSwapMod;
import com.controlswap.client.SpectatorHudState;
import com.controlswap.debug.Stats;
import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * <b>Debug build only — the CLIENT half of the jitter tracer.</b> Armed and disarmed by the
 * {@code debug} flag on the HUD payload, i.e. by {@code /controlswap debug on|off} on the server, so
 * a capture covers both sides of the same window.
 *
 * <p>The spectator camera is the driver entity, and the numbers that steer it cross four stages.
 * The server half measures the first two (driver → server, and server tick regularity); this half
 * measures the last two, plus what our own smoothing then does with them:</p>
 * <ol>
 *   <li><b>Transit.</b> {@code owdMs} is (arrival − {@code serverNanos}). Both instances run on one
 *       machine off one clock source, so its absolute value is meaningless but its <em>spread</em>
 *       is genuine one-way delay jitter. {@code recvGapMs} is the gap between arrivals as seen on
 *       the netty thread — before anything of ours can distort it.</li>
 *   <li><b>Client scheduling.</b> {@code applyGapMs} is the same gap measured where the payload is
 *       actually consumed: the main thread, which drains {@code client.execute(…)} tasks once per
 *       <em>frame</em>. If {@code recvGapMs} is a tidy 50±2 while {@code applyGapMs} swings, the
 *       packets are fine and the render loop is what is bunching them — which then shows up as
 *       {@code arrivals} of 0 and 2 on alternating ticks.</li>
 *   <li><b>Our easing.</b> {@code dTgt*} is the per-tick change in the newest value off the wire;
 *       {@code dRnd*} is the change in what we actually wrote onto the driver entity. {@code lagScore}
 *       is the easing's own state. A tick with {@code arrivals == 0} that still shows
 *       {@code dRndYaw == 0}, followed by a tick with double the step, is the freeze-then-jump the
 *       easing exists to absorb — and means it is not absorbing it.</li>
 * </ol>
 *
 * <p>{@code rotDrift} and {@code posDrift} are the control: they compare what we wrote last time
 * against what the entity holds now, so a non-zero value means <em>something else</em> — the entity
 * tracker, the interpolation handler, another mod — is also writing to the driver between our
 * writes, which would fight us into a visible wobble.</p>
 *
 * <p>Everything here is display-side measurement only; nothing it records changes what is rendered.</p>
 */
@Environment(EnvType.CLIENT)
public final class ClientJitterDebug {

    private ClientJitterDebug() {
    }

    private static final int SUMMARY_TICKS = 100; // 5 s to the log
    private static final int HUD_TICKS = 20;      // 1 s to the action bar

    private static boolean enabled;
    private static Writer csv;
    private static Path csvPath;

    /** Arrivals stamped on the NETTY thread, drained on the main thread — see {@code applyGapMs}. */
    private record Arrival(int serverTick, long serverNanos, long recvNanos) {
    }

    private static final ConcurrentLinkedQueue<Arrival> inbox = new ConcurrentLinkedQueue<>();

    // Main-thread rolling state.
    private static long lastRecvNanos;
    private static long lastApplyNanos;
    private static long lastTickNanos;
    private static int lastServerTick = -1;
    private static int rowIndex;
    private static double lastOwdMs;
    private static double lastRecvGapMs;
    private static double lastApplyGapMs;
    private static int lastSeqGap;

    private static boolean primed;
    private static float prevTgtYaw, prevRndYaw;
    private static double prevTgtX, prevTgtZ, prevRndX, prevRndZ;
    private static double prevDTgtYaw, prevDRndYaw, prevDTgtPos, prevDRndPos;

    // What we last wrote onto the driver entity, so the next tick can tell whether anything else
    // moved it in the meantime.
    private static float wroteYaw, wrotePitch;
    private static boolean wroteRot;
    private static double wroteX, wroteY, wroteZ;
    private static boolean wroteBody;
    private static double pendingPosDrift;    // measured at the head of the driver's own tick
    private static double pendingRotDrift;    // measured at END_CLIENT_TICK, before our write
    private static boolean pendingInterpolating;

    // Summary window.
    private static int windowTicks;
    private static int hudCountdown;
    private static final int[] arrivalHist = new int[4]; // 0, 1, 2, 3+
    private static final Stats tickGap = new Stats();
    private static final Stats recvGap = new Stats();
    private static final Stats applyGap = new Stats();
    private static final Stats owd = new Stats();
    private static final Stats frameMs = new Stats();
    private static final Stats tgtYawJerk = new Stats();
    private static final Stats rndYawJerk = new Stats();
    private static final Stats tgtPosJerk = new Stats();
    private static final Stats rndPosJerk = new Stats();
    private static final Stats dRndYaw = new Stats();
    private static final Stats dRndPos = new Stats();
    private static final Stats lagScore = new Stats();
    private static final Stats rotDrift = new Stats();
    private static final Stats posDrift = new Stats();

    /**
     * Called on the NETTY thread the instant the packet is decoded, before it is handed to the main
     * thread. Timing it here is the whole point: {@code client.execute(…)} defers to the render loop,
     * so a timestamp taken inside that lambda measures the client's scheduling, not the network.
     */
    public static void onNetworkReceive(SpectatorHudPayload p, long recvNanos) {
        if (!p.debug()) return;
        inbox.add(new Arrival(p.serverTick(), p.serverNanos(), recvNanos));
    }

    /** Called on the main thread, where {@code SpectatorHudState} actually takes the payload. */
    public static void onApply(SpectatorHudPayload p) {
        if (p.debug() && !enabled) start();
        if (!p.debug() && enabled) stop();
        if (!enabled) return;

        long now = System.nanoTime();
        lastApplyGapMs = lastApplyNanos == 0 ? 0 : (now - lastApplyNanos) / 1_000_000.0;
        lastApplyNanos = now;

        lastSeqGap = lastServerTick < 0 ? 1 : p.serverTick() - lastServerTick;
        lastServerTick = p.serverTick();

        // Match this payload to its netty-side arrival stamp. The queue is drained rather than
        // searched: they are in order, and anything left over belongs to a payload the main thread
        // has not reached yet.
        Arrival a;
        while ((a = inbox.poll()) != null) {
            lastOwdMs = (a.recvNanos() - a.serverNanos()) / 1_000_000.0;
            lastRecvGapMs = lastRecvNanos == 0 ? 0 : (a.recvNanos() - lastRecvNanos) / 1_000_000.0;
            lastRecvNanos = a.recvNanos();
            if (a.serverTick() == p.serverTick()) break;
        }
    }

    /** Record the position {@code RemotePlayerBodyMixin} is about to install, and what it replaces. */
    public static void onBodyWrite(double curX, double curY, double curZ,
                                   double newX, double newY, double newZ, boolean interpolating) {
        if (!enabled) return;
        pendingInterpolating = interpolating;
        pendingPosDrift = wroteBody ? dist(curX, curY, curZ, wroteX, wroteY, wroteZ) : 0;
        wroteX = newX;
        wroteY = newY;
        wroteZ = newZ;
        wroteBody = true;
    }

    /**
     * Record the look angles the mirror is about to install, and how far the entity's own had moved
     * since we last set them (i.e. how much someone else wrote in between).
     */
    public static void onRotWrite(float curYaw, float curPitch, float newYaw, float newPitch) {
        if (!enabled) return;
        pendingRotDrift = wroteRot
                ? Mth.degreesDifferenceAbs(curYaw, wroteYaw) + Math.abs(curPitch - wrotePitch)
                : 0;
        rotDrift.add(pendingRotDrift);
        wroteYaw = newYaw;
        wrotePitch = newPitch;
        wroteRot = true;
    }

    /**
     * One row per client tick, from START_CLIENT_TICK immediately after
     * {@code SpectatorHudState.advanceDriverView()} — so the eased values in it are the ones this
     * tick will actually render with.
     */
    public static void onClientTick(Minecraft mc) {
        if (!enabled || !SpectatorHudState.spectating()) return;
        long now = System.nanoTime();
        double gap = lastTickNanos == 0 ? 0 : (now - lastTickNanos) / 1_000_000.0;
        lastTickNanos = now;
        if (gap > 0) tickGap.add(gap);

        int arrivals = SpectatorHudState.debugArrivals();
        arrivalHist[Math.min(3, arrivals)]++;
        if (arrivals > 0) {
            recvGap.add(lastRecvGapMs);
            applyGap.add(lastApplyGapMs);
            owd.add(lastOwdMs);
        }
        frameMs.add(mc.getFrameTimeNs() / 1_000_000.0);
        lagScore.add(SpectatorHudState.debugLagScore());
        posDrift.add(pendingPosDrift);

        float tgtYaw = SpectatorHudState.debugTargetYaw();
        float tgtPitch = SpectatorHudState.debugTargetPitch();
        float rndYaw = SpectatorHudState.lookYaw();
        float rndPitch = SpectatorHudState.lookPitch();
        double tgtX = SpectatorHudState.debugTargetX();
        double tgtZ = SpectatorHudState.debugTargetZ();
        double rndX = SpectatorHudState.bodyX();
        double rndZ = SpectatorHudState.bodyZ();

        double dTgtYaw = 0, dRnd = 0, dTgtPos = 0, dRndP = 0;
        if (primed) {
            dTgtYaw = Mth.degreesDifferenceAbs(prevTgtYaw, tgtYaw);
            dRnd = Mth.degreesDifferenceAbs(prevRndYaw, rndYaw);
            dTgtPos = Math.hypot(tgtX - prevTgtX, tgtZ - prevTgtZ);
            dRndP = Math.hypot(rndX - prevRndX, rndZ - prevRndZ);
            // Score irregularity only while the driver is actually turning/moving; a stationary
            // body would otherwise bury the signal under a run of zeroes.
            if (dTgtYaw > 0.01 || prevDTgtYaw > 0.01) {
                tgtYawJerk.add(Math.abs(dTgtYaw - prevDTgtYaw));
                rndYawJerk.add(Math.abs(dRnd - prevDRndYaw));
                dRndYaw.add(dRnd);
            }
            if (dTgtPos > 0.001 || prevDTgtPos > 0.001) {
                tgtPosJerk.add(Math.abs(dTgtPos - prevDTgtPos));
                rndPosJerk.add(Math.abs(dRndP - prevDRndPos));
                dRndPos.add(dRndP);
            }
            prevDTgtYaw = dTgtYaw;
            prevDRndYaw = dRnd;
            prevDTgtPos = dTgtPos;
            prevDRndPos = dRndP;
        }
        prevTgtYaw = tgtYaw;
        prevRndYaw = rndYaw;
        prevTgtX = tgtX;
        prevTgtZ = tgtZ;
        prevRndX = rndX;
        prevRndZ = rndZ;
        primed = true;

        boolean riding = mc.getCameraEntity() != null && mc.getCameraEntity().isPassenger();
        write(String.format(
                "%d,%.3f,%d,%.3f,%d,%d,%d,%.3f,%.3f,%.3f,%d,"
                        + "%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f,%d,%d%n",
                rowIndex++, gap, mc.getFps(), mc.getFrameTimeNs() / 1_000_000.0,
                arrivals, lastServerTick, lastSeqGap, lastRecvGapMs, lastApplyGapMs, lastOwdMs,
                SpectatorHudState.debugLagScore(),
                tgtYaw, dTgtYaw, rndYaw, dRnd, tgtPitch, rndPitch,
                dTgtPos, dRndP, SpectatorHudState.driverSpeed(),
                pendingRotDrift, pendingPosDrift,
                pendingInterpolating ? 1 : 0, riding ? 1 : 0));

        pendingPosDrift = 0;
        pendingInterpolating = false;

        if (++windowTicks >= SUMMARY_TICKS) {
            logSummary();
            resetWindow();
        }
        if (--hudCountdown <= 0) {
            hudCountdown = HUD_TICKS;
            mc.gui.hud.setOverlayMessage(Component.literal(hudLine()), false);
        }
    }

    private static String hudLine() {
        return String.format("arr %d/%d/%d/%d  recv %.0f±%.0f  apply %.0f±%.0f  lag %.1f  "
                        + "jerk tgt %.2f rnd %.2f  drift %.2f/%.3f",
                arrivalHist[0], arrivalHist[1], arrivalHist[2], arrivalHist[3],
                recvGap.mean(), recvGap.sd(), applyGap.mean(), applyGap.sd(), lagScore.mean(),
                tgtYawJerk.mean(), rndYawJerk.mean(), rotDrift.max(), posDrift.max());
    }

    private static void logSummary() {
        ControlSwapMod.LOGGER.info(
                "[CS-DEBUG][client] {} ticks | clientTickGap {} ms | frame {} ms | arrivals/tick 0:{} 1:{} 2:{} 3+:{}",
                windowTicks, tickGap.fmt(2), frameMs.fmt(2),
                arrivalHist[0], arrivalHist[1], arrivalHist[2], arrivalHist[3]);
        ControlSwapMod.LOGGER.info(
                "[CS-DEBUG][client]   recvGap {} ms | applyGap {} ms | owd {} ms | lagScore {}",
                recvGap.fmt(2), applyGap.fmt(2), owd.fmt(2), lagScore.fmt(2));
        ControlSwapMod.LOGGER.info(
                "[CS-DEBUG][client]   yaw: step {} deg, jerk target {} -> rendered {} | "
                        + "pos: step {} bl, jerk target {} -> rendered {}",
                dRndYaw.fmt(3), tgtYawJerk.fmt(3), rndYawJerk.fmt(3),
                dRndPos.fmt(4), tgtPosJerk.fmt(4), rndPosJerk.fmt(4));
        ControlSwapMod.LOGGER.info(
                "[CS-DEBUG][client]   foreign writes: rotDrift {} deg | posDrift {} bl",
                rotDrift.fmt(3), posDrift.fmt(4));
    }

    private static void resetWindow() {
        windowTicks = 0;
        java.util.Arrays.fill(arrivalHist, 0);
        for (Stats s : new Stats[]{tickGap, recvGap, applyGap, owd, frameMs, tgtYawJerk, rndYawJerk,
                tgtPosJerk, rndPosJerk, dRndYaw, dRndPos, lagScore, rotDrift, posDrift}) {
            s.reset();
        }
        flush();
    }

    private static synchronized void start() {
        try {
            Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("logs");
            Files.createDirectories(dir);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            csvPath = dir.resolve("controlswap-jitter-client-" + stamp + ".csv");
            csv = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            csv.write("row,tickGapMs,fps,frameMs,arrivals,seq,seqGap,recvGapMs,applyGapMs,owdMs,"
                    + "lagScore,tgtYaw,dTgtYaw,rndYaw,dRndYaw,tgtPitch,rndPitch,"
                    + "dTgtPos,dRndPos,speed,rotDrift,posDrift,interpolating,riding\n");
        } catch (IOException e) {
            ControlSwapMod.LOGGER.warn("[CS-DEBUG] could not open the client jitter CSV", e);
            csv = null;
        }
        primed = false;
        wroteRot = false;
        wroteBody = false;
        rowIndex = 0;
        lastRecvNanos = 0;
        lastApplyNanos = 0;
        lastTickNanos = 0;
        lastServerTick = -1;
        inbox.clear();
        resetWindow();
        enabled = true;
        ControlSwapMod.LOGGER.info("[CS-DEBUG] client jitter tracing ON -> {}", csvPath);
    }

    /** Close an in-flight capture when the connection drops (no more payloads will arrive). */
    public static void onDisconnect() {
        if (enabled) stop();
    }

    private static synchronized void stop() {
        if (windowTicks > 0) logSummary();
        enabled = false;
        inbox.clear();
        if (csv != null) {
            try {
                csv.close();
            } catch (IOException ignored) {
                // nothing useful to do here
            }
            csv = null;
        }
        ControlSwapMod.LOGGER.info("[CS-DEBUG] client jitter tracing OFF -> {}", csvPath);
    }

    private static synchronized void write(String line) {
        if (csv == null) return;
        try {
            csv.write(line);
        } catch (IOException e) {
            ControlSwapMod.LOGGER.warn("[CS-DEBUG] client jitter CSV write failed; tracing stopped", e);
            stop();
        }
    }

    private static synchronized void flush() {
        if (csv == null) return;
        try {
            csv.flush();
        } catch (IOException ignored) {
            // reported by the next write
        }
    }

    private static double dist(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
