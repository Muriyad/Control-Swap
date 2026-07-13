package com.controlswap.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads the expiry tick off {@code ItemCooldowns.CooldownInstance} — a package-private record we
 * can't name in our source. Targeted by string and cast onto the map values from
 * {@link ItemCooldownsAccessor} to compute a cooldown's remaining ticks
 * ({@code endTime - ItemCooldowns.tickCount}) when snapshotting the body across a swap.
 */
@Mixin(targets = "net.minecraft.world.item.ItemCooldowns$CooldownInstance")
public interface CooldownInstanceAccessor {

    @Accessor("startTime")
    int controlswap$startTime();

    @Accessor("endTime")
    int controlswap$endTime();
}
