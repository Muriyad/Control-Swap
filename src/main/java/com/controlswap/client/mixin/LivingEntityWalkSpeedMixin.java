package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Feeds the spectated driver's limb swing a speed that packet timing can't stutter.
 *
 * <p>{@code LivingEntity.calculateEntityAnimation} takes the entity's own per-tick position delta
 * ({@code Mth.length(getX() - xo, …)}) as the walk speed, then hands it to
 * {@code updateWalkAnimation}. That works for an entity vanilla moves smoothly, but the driver's
 * body is now written straight from the server's position ({@code RemotePlayerBodyMixin}), and
 * those writes are only as regular as the packets: zero movement on a tick that received nothing,
 * double on the tick that catches up. Left alone the arms and legs twitch in time with the network
 * rather than with the walk.</p>
 *
 * <p>So redirect just the speed — everything around it (the passenger/dead check, the {@code
 * stop()} branch, the ×4 clamp inside {@code updateWalkAnimation}) is vanilla's and stays. The
 * replacement is {@link SpectatorHudState#driverSpeed()}, the same quantity measured between
 * server payloads instead of between client ticks.</p>
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityWalkSpeedMixin {

    @Redirect(
            method = "calculateEntityAnimation",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;length(DDD)D"))
    private double controlswap$driverWalkSpeed(double dx, double dy, double dz) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) this == mc.getCameraEntity() && SpectatorHudState.spectating()) {
            return SpectatorHudState.driverSpeed();
        }
        return Mth.length(dx, dy, dz);
    }
}
