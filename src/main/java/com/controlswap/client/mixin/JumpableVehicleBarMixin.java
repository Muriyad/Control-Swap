package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.gui.contextualbar.JumpableVehicleBar;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.PlayerRideableJumping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * The jump bar caches its vehicle in the constructor (a fresh bar is built whenever the
 * contextual slot switches to JUMPABLE_VEHICLE) by asking the local player — who rides
 * nothing while spectating. Hand it the DRIVER's mount instead, so the bar's cooldown
 * tint reads the right animal. The fill itself reads the local player's mirrored charge.
 */
@Mixin(JumpableVehicleBar.class)
public abstract class JumpableVehicleBarMixin {

    @Redirect(method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;jumpableVehicle()Lnet/minecraft/world/entity/PlayerRideableJumping;"))
    private PlayerRideableJumping controlswap$vehicleFromDriver(LocalPlayer player) {
        return SpectatorHudState.spectating()
                ? SpectatorHudState.driverJumpableVehicle() : player.jumpableVehicle();
    }
}