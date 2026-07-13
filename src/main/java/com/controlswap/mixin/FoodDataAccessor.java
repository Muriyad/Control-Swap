package com.controlswap.mixin;

import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@link FoodData}'s private {@code exhaustionLevel} and {@code tickTimer}, which have no
 * getters. Carried across a swap so the shared body keeps a continuous hunger cadence — without it
 * the exhaustion built up by the outgoing driver (sprinting, jumping, attacking) is dropped, so the
 * food bar never drains after a handoff; and the tick timer (the once-a-second regen/starve clock)
 * would reset to 0 on every swap.
 */
@Mixin(FoodData.class)
public interface FoodDataAccessor {

    @Accessor("exhaustionLevel")
    float controlswap$getExhaustion();

    @Accessor("exhaustionLevel")
    void controlswap$setExhaustion(float exhaustion);

    @Accessor("tickTimer")
    int controlswap$getTickTimer();

    @Accessor("tickTimer")
    void controlswap$setTickTimer(int tickTimer);
}
