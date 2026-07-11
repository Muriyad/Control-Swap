package com.controlswap.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the two hand-cooldown tickers vanilla keeps protected — declared on
 * {@link LivingEntity} as of 26.2 (they used to live on Player): {@code attackStrengthTicker}
 * (drives the crosshair attack indicator and the post-attack hand dip) and
 * {@code itemSwapTicker} (drives the not-ready dip after switching items). Neither is synced
 * for remote players, so the server reads the driver's to stream them in the spectator HUD
 * payload, and the spectator's client writes them onto the local player — the object the HUD
 * and first-person hand read — to replay the driver's timing.
 */
@Mixin(LivingEntity.class)
public interface LivingEntityTickerAccessor {

    @Accessor("attackStrengthTicker")
    int controlswap$getAttackStrengthTicker();

    @Accessor("attackStrengthTicker")
    void controlswap$setAttackStrengthTicker(int ticks);

    @Accessor("itemSwapTicker")
    int controlswap$getItemSwapTicker();

    @Accessor("itemSwapTicker")
    void controlswap$setItemSwapTicker(int ticks);
}
