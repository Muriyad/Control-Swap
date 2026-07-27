package com.controlswap.client;

import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;

/** Holds the most recent driver snapshot received from the server. */
@Environment(EnvType.CLIENT)
public final class SpectatorHudState {
    private static volatile SpectatorHudPayload latest;
    private static volatile long lastUpdateMs;

    private SpectatorHudState() {
    }

    public static void update(SpectatorHudPayload p) {
        latest = p;
        lastUpdateMs = System.currentTimeMillis();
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
