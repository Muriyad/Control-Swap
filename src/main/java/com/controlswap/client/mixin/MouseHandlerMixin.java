package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops the mouse from turning the local player while camera-locked to the driver.
 *
 * <p>The camera ignores the local player's rotation during a Control Swap spectate (it follows the
 * driver), but vanilla still lets the mouse spin the invisible local body — and the first-person
 * hand sways off that rotation ({@code xBob}/{@code yBob}), so the driver's held item slid around
 * the screen with the spectator's mouse. With the turn blocked, the local rotation comes solely
 * from the per-tick driver mirror ({@code ControlSwapClient#mirrorDriverToLocal}), so the hand
 * sways with the driver's view exactly as it does on the driver's own screen.</p>
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void controlswap$noTurnWhileLocked(CallbackInfo ci) {
        if (SpectatorHudState.spectating()) ci.cancel();
    }
}
