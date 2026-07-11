package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Shows the first-person screen overlays (fire at the bottom of the screen, the underwater
 * tint) for a Control Swap spectator. Vanilla's {@code ScreenEffectRenderer.submit} skips
 * both behind a {@code player.isSpectator()} gate — sensible for a free-flying ghost, wrong
 * for a spectator locked to the driver's eyes. Flip just that check while spectating: the
 * fire state rides on the local player (mirrored from the driver's synced burn flag in
 * {@code ControlSwapClient#mirrorDriverToLocal}) and the water check reads the local
 * player's eye-in-fluid state, which tracks the driver via the per-tick position snap.
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {

    @Redirect(method = "submit",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;isSpectator()Z"))
    private boolean controlswap$overlaysAsBody(LocalPlayer player) {
        return !SpectatorHudState.spectating() && player.isSpectator();
    }
}
