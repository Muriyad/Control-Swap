package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.gui.components.spectator.SpectatorGui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the local player is an active Control Swap spectator (we're receiving the
 * driver HUD stream), suppress vanilla's spectator menu / hotbar entirely so the
 * "teleport to player" options never open. The server also blocks the teleport packet.
 */
@Mixin(SpectatorGui.class)
public abstract class SpectatorGuiMixin {

    @Inject(method = "onHotbarActionKeyPressed", at = @At("HEAD"), cancellable = true)
    private void controlswap$blockMenuOpen(CallbackInfo ci) {
        if (SpectatorHudState.current() != null) ci.cancel();
    }

    @Inject(method = "onHotbarSelected", at = @At("HEAD"), cancellable = true)
    private void controlswap$blockHotbarSelect(int slot, CallbackInfo ci) {
        if (SpectatorHudState.current() != null) ci.cancel();
    }
}
