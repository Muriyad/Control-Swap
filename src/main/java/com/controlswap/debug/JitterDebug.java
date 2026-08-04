package com.controlswap.debug;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.mixin.ServerGamePacketListenerAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * <b>Debug build only — the SERVER half of the jitter tracer.</b> Toggled with
 * {@code /controlswap debug <on|off>}; the switch rides out on the HUD payload so the client half
 * ({@code com.controlswap.client.debug.ClientJitterDebug}) starts and stops with it.
 *
 * <p>The spectator camera IS the driver entity, and the values that drive it travel
 * driver's client → server → spectator's client. A stutter can therefore be born in any of four
 * places, and this half measures the first two:</p>
 * <ol>
 *   <li><b>Driver → server.</b> {@code movePkts} is vanilla's own count of movement packets received
 *       from the driver in this server tick. A driver's client sends exactly one per client tick, so
 *       a healthy stream is 1,1,1,1. A 0,2,0,2 pattern means the server's sampled yaw/position only
 *       changes every other tick and then jumps double — <b>content</b> jitter, already baked into
 *       the numbers before we ship them, and invisible to any client-side smoothing.</li>
 *   <li><b>Server tick regularity.</b> {@code gapMs} is wall-clock time between consecutive
 *       END_SERVER_TICKs. Two Minecraft instances on one machine contend for CPU, and a server tick
 *       that runs late ships a payload late even on a perfect LAN.</li>
 * </ol>
 *
 * <p>The other two — transit and the client's own scheduling/easing — are measured on the client
 * side against {@code serverTick}/{@code serverNanos} from the payload.</p>
 *
 * <p><b>Reading the numbers.</b> {@code dYaw}/{@code dPos} are the per-tick deltas of the values we
 * actually put on the wire. {@code jerk} is the mean absolute change in that delta from one tick to
 * the next: while the driver pans or walks at a steady rate, a clean stream gives a near-constant
 * delta and hence a jerk near zero, while a bunched stream alternates 0, 2×, 0, 2× and gives a jerk
 * about equal to the delta itself. <b>jerk ≈ delta is the signature of the fault.</b></p>
 */
public final class JitterDebug {

    private JitterDebug() {
    }

    private static final int SUMMARY_TICKS = 100; // 5 s

    private static volatile boolean enabled;
    private static Writer csv;
    private static Path csvPath;

    private static long lastTickNanos;
    private static double lastGapMs; // the gap measured for the tick currently being sampled
    private static int windowTicks;
    private static final Stats gapMs = new Stats();
    private static final Stats msptMs = new Stats();
    private static final Map<String, GroupTrace> traces = new HashMap<>();

    /** Per-team rolling state — the previous sample each delta and jerk is measured against. */
    private static final class GroupTrace {
        int lastMovePkts = -1;
        float lastYaw, lastPitch;
        double lastX, lastY, lastZ;
        boolean primed;
        double prevDYaw, prevDPitch, prevDPos;

        final int[] movePktHist = new int[4]; // 0, 1, 2, 3+
        final Stats dYaw = new Stats();
        final Stats yawJerk = new Stats();
        final Stats dPos = new Stats();
        final Stats posJerk = new Stats();

        void resetWindow() {
            java.util.Arrays.fill(movePktHist, 0);
            dYaw.reset();
            yawJerk.reset();
            dPos.reset();
            posJerk.reset();
        }
    }

    public static boolean enabled() {
        return enabled;
    }

    /**
     * Turn tracing on or off. Opens/closes the CSV and clears the rolling state, so each capture is
     * a clean window — start it, reproduce the stutter for ten or twenty seconds, stop it.
     *
     * @return a human-readable status line for the command to echo.
     */
    public static synchronized String setEnabled(MinecraftServer server, boolean on) {
        if (on == enabled) return on ? "Jitter tracing already on (" + csvPath + ")." : "Jitter tracing already off.";
        if (on) {
            traces.clear();
            gapMs.reset();
            msptMs.reset();
            windowTicks = 0;
            lastTickNanos = 0;
            try {
                Path dir = server.getServerDirectory().resolve("logs");
                Files.createDirectories(dir);
                String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                csvPath = dir.resolve("controlswap-jitter-server-" + stamp + ".csv");
                csv = Files.newBufferedWriter(csvPath, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                csv.write("tick,gapMs,msptMs,team,driver,movePkts,yaw,dYaw,pitch,dPitch,"
                        + "x,y,z,dPos,onGround,riding,sprinting\n");
            } catch (IOException e) {
                ControlSwapMod.LOGGER.warn("[CS-DEBUG] could not open the server jitter CSV", e);
                csv = null;
            }
            enabled = true;
            ControlSwapMod.LOGGER.info("[CS-DEBUG] server jitter tracing ON -> {}", csvPath);
            return "Jitter tracing ON. Reproduce the stutter, then run /controlswap debug off. "
                    + "Writing " + csvPath;
        }
        enabled = false;
        logSummary();
        close();
        ControlSwapMod.LOGGER.info("[CS-DEBUG] server jitter tracing OFF");
        return "Jitter tracing OFF. Summary in the server log; CSV at " + csvPath;
    }

    public static synchronized void close() {
        if (csv != null) {
            try {
                csv.close();
            } catch (IOException ignored) {
                // nothing useful to do while shutting down
            }
            csv = null;
        }
    }

    /** Once per server tick, at the head of the group loop. */
    public static void beginTick(MinecraftServer server) {
        if (!enabled) return;
        long now = System.nanoTime();
        lastGapMs = lastTickNanos == 0 ? 0.0 : (now - lastTickNanos) / 1_000_000.0;
        if (lastTickNanos != 0) gapMs.add(lastGapMs);
        lastTickNanos = now;
        msptMs.add(server.getAverageTickTimeNanos() / 1_000_000.0);
        windowTicks++;
    }

    /** Once per running team per tick, with the exact values {@code sendHud} is about to ship. */
    public static void sample(int tick, Group g, ServerPlayer driver) {
        if (!enabled) return;
        GroupTrace t = traces.computeIfAbsent(g.name, k -> new GroupTrace());

        int count = ((ServerGamePacketListenerAccessor) driver.connection).controlswap$receivedMovePacketCount();
        int movePkts = t.lastMovePkts < 0 ? -1 : count - t.lastMovePkts;
        t.lastMovePkts = count;
        if (movePkts >= 0) t.movePktHist[Math.min(3, movePkts)]++;

        float yaw = driver.getYRot();
        float pitch = driver.getXRot();
        double x = driver.getX();
        double y = driver.getY();
        double z = driver.getZ();

        double dYaw = 0;
        double dPitch = 0;
        double dPos = 0;
        if (t.primed) {
            dYaw = Mth.degreesDifferenceAbs(t.lastYaw, yaw);
            dPitch = Math.abs(pitch - t.lastPitch);
            double dx = x - t.lastX;
            double dz = z - t.lastZ;
            dPos = Math.sqrt(dx * dx + dz * dz);
            // Only score jerk on ticks where something is actually happening — a standing-still
            // driver would otherwise flood the average with zeroes and hide the stutter.
            if (dYaw > 0.01 || t.prevDYaw > 0.01) {
                t.dYaw.add(dYaw);
                t.yawJerk.add(Math.abs(dYaw - t.prevDYaw));
            }
            if (dPos > 0.001 || t.prevDPos > 0.001) {
                t.dPos.add(dPos);
                t.posJerk.add(Math.abs(dPos - t.prevDPos));
            }
            t.prevDYaw = dYaw;
            t.prevDPitch = dPitch;
            t.prevDPos = dPos;
        }
        t.lastYaw = yaw;
        t.lastPitch = pitch;
        t.lastX = x;
        t.lastY = y;
        t.lastZ = z;
        t.primed = true;

        write(String.format("%d,%.3f,%.3f,%s,%s,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.5f,%d,%d,%d%n",
                tick, lastGapMs, msptMs.max(),
                g.name, driver.getGameProfile().name(), movePkts,
                yaw, dYaw, pitch, dPitch, x, y, z, dPos,
                driver.onGround() ? 1 : 0, driver.isPassenger() ? 1 : 0, driver.isSprinting() ? 1 : 0));
    }

    /** Called at the end of the group loop; emits a summary every {@link #SUMMARY_TICKS}. */
    public static void endTick() {
        if (!enabled) return;
        if (windowTicks < SUMMARY_TICKS) return;
        logSummary();
        gapMs.reset();
        msptMs.reset();
        for (GroupTrace t : traces.values()) t.resetWindow();
        windowTicks = 0;
        flush();
    }

    private static void logSummary() {
        if (windowTicks == 0) return;
        ControlSwapMod.LOGGER.info("[CS-DEBUG][server] {} ticks | tickGap {} ms | mspt {} ms",
                windowTicks, gapMs.fmt(2), msptMs.fmt(2));
        for (Map.Entry<String, GroupTrace> e : traces.entrySet()) {
            GroupTrace t = e.getValue();
            ControlSwapMod.LOGGER.info(
                    "[CS-DEBUG][server]   team={} movePkts/tick 0:{} 1:{} 2:{} 3+:{} | "
                            + "dYaw {} deg, jerk {} | dPos {} bl, jerk {}",
                    e.getKey(), t.movePktHist[0], t.movePktHist[1], t.movePktHist[2], t.movePktHist[3],
                    t.dYaw.fmt(3), t.yawJerk.fmt(3), t.dPos.fmt(4), t.posJerk.fmt(4));
        }
    }

    /** One-line status for the command with no argument. */
    public static String status() {
        if (!enabled) return "Jitter tracing is OFF. /controlswap debug on to start a capture.";
        StringBuilder sb = new StringBuilder("Jitter tracing ON (" + windowTicks + " ticks in this window). ");
        sb.append(String.format("tickGap %s ms.", gapMs.fmt(2)));
        for (Map.Entry<String, GroupTrace> e : traces.entrySet()) {
            GroupTrace t = e.getValue();
            sb.append(String.format(" [%s movePkts 0:%d 1:%d 2:%d 3+:%d, dYaw %.2f jerk %.2f]",
                    e.getKey(), t.movePktHist[0], t.movePktHist[1], t.movePktHist[2], t.movePktHist[3],
                    t.dYaw.mean(), t.yawJerk.mean()));
        }
        return sb.toString();
    }

    private static synchronized void write(String line) {
        if (csv == null) return;
        try {
            csv.write(line);
        } catch (IOException e) {
            ControlSwapMod.LOGGER.warn("[CS-DEBUG] jitter CSV write failed; tracing stopped", e);
            close();
        }
    }

    private static synchronized void flush() {
        if (csv == null) return;
        try {
            csv.flush();
        } catch (IOException ignored) {
            // a failed flush is reported by the next write
        }
    }
}
