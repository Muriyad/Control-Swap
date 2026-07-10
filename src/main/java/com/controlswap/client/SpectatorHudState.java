package com.controlswap.client;

import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;

/** Holds the most recent driver snapshot received from the server. */
@Environment(EnvType.CLIENT)
public final class SpectatorHudState {
    private static volatile SpectatorHudPayload latest;
    private static volatile long lastUpdateMs;

    // Brief window after the driver's XP changes during which the XP bar takes the contextual-bar
    // slot ahead of the locator bar — mirroring vanilla's experienceDisplayStartTick + 100 ticks (~5s).
    private static final long XP_WINDOW_MS = 5000;
    private static volatile long xpChangedMs = Long.MIN_VALUE;

    // Prototype toggle for the HUD overhaul. When true, a Control Swap spectator gets the REAL
    // vanilla HUD: HudSurvivalUnlockMixin flips the render-time gamemode checks so vanilla draws the
    // survival hotbar/health/food/armor/air branch, which already reads getCameraPlayer() — the
    // driver — so every bar shows the driver's live values, and third-party HUD mods (AppleSkin, …)
    // that hook the same vanilla methods come along for free. When false, we fall back to the old
    // reconstructed SpectatorHudElement. Kept as a hard switch so the two can be A/B compared and the
    // overhaul rolled back instantly during the prototype.
    public static final boolean NATIVE_HUD = true;

    private SpectatorHudState() {
    }

    /** True while we should be driving the real vanilla HUD for this spectator (overhaul path). */
    public static boolean renderNativeHud() {
        return NATIVE_HUD && spectating();
    }

    public static void update(SpectatorHudPayload p) {
        SpectatorHudPayload prev = latest;
        latest = p;
        lastUpdateMs = System.currentTimeMillis();
        // Detect the driver gaining (or otherwise changing) XP, to prioritize the XP bar briefly.
        if (prev != null && (p.xpLevel() != prev.xpLevel()
                || Math.abs(p.xpProgress() - prev.xpProgress()) > 1.0e-4f)) {
            xpChangedMs = lastUpdateMs;
        }
    }

    /** Returns the snapshot, or null if none has arrived recently (i.e. not spectating). */
    public static SpectatorHudPayload current() {
        if (latest == null || System.currentTimeMillis() - lastUpdateMs > 600) return null;
        return latest;
    }

    /** True while the local player is an active Control Swap spectator (a driver snapshot is live). */
    public static boolean spectating() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.isSpectator() && current() != null;
    }

    /** The driver changed XP within the last {@link #XP_WINDOW_MS} (vanilla's XP-priority window). */
    private static boolean xpRecentlyChanged() {
        return System.currentTimeMillis() - xpChangedMs < XP_WINDOW_MS;
    }

    /** Whether the client locator bar currently has any waypoints to show (i.e. other teams). */
    private static boolean locatorHasWaypoints() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.player.connection == null) return false;
        return mc.player.connection.getWaypointManager().hasWaypoints();
    }

    /**
     * Whether our spectator XP bar should own the contextual-bar slot: either there are no other
     * teams on the locator bar, or the driver just picked up XP. Matches the slot vanilla would
     * otherwise leave to the locator bar.
     */
    public static boolean showXpBar() {
        return spectating() && (!locatorHasWaypoints() || xpRecentlyChanged());
    }

    /** Whether to suppress the vanilla locator bar so the XP bar can take the slot (XP-pickup window). */
    public static boolean suppressLocator() {
        return spectating() && locatorHasWaypoints() && xpRecentlyChanged();
    }

    /** True when the local player is an active Control Swap spectator whose driver flagged blindness. */
    public static boolean blindActive() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isSpectator()) return false;
        SpectatorHudPayload p = current();
        return p != null && p.blind();
    }
}
