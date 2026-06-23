package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.waypoints.ClientWaypointManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Lets the spectator XP bar briefly take the contextual-bar slot from the locator bar when the
 * driver picks up XP, matching vanilla (where a recent XP change prioritizes the XP bar over the
 * locator bar for ~5s).
 *
 * <p>A Control Swap spectator is in SPECTATOR mode, so vanilla's {@code Hud.nextContextualInfoState}
 * never picks EXPERIENCE for them — it shows the locator bar whenever waypoints exist. We render
 * the driver's XP bar ourselves ({@link SpectatorHudState#showXpBar()}); to hand it the slot during
 * the XP-pickup window we make vanilla see "no waypoints" for that span, so it leaves the slot
 * empty instead of drawing the locator bar over our XP bar.</p>
 *
 * <p>This redirects only the single {@code hasWaypoints()} call inside {@code nextContextualInfoState}
 * and is a no-op for non-spectators, so it doesn't disturb the normal locator bar.</p>
 */
@Mixin(Hud.class)
public abstract class GuiContextualBarMixin {

    @Redirect(method = "nextContextualInfoState",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/waypoints/ClientWaypointManager;hasWaypoints()Z"))
    private boolean controlswap$suppressLocatorDuringXp(ClientWaypointManager manager) {
        return manager.hasWaypoints() && !SpectatorHudState.suppressLocator();
    }
}
