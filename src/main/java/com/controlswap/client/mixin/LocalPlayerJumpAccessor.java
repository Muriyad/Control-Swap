package com.controlswap.client.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Write access to the mount-jump charge the HUD's jump bar renders from
 * ({@code getJumpRidingScale()} has no setter). A spectator's local player never charges it —
 * the driver's charge is replayed server-side from their synced jump input and mirrored on.
 */
@Mixin(LocalPlayer.class)
public interface LocalPlayerJumpAccessor {

    @Accessor("jumpRidingScale")
    void controlswap$setJumpRidingScale(float scale);
}