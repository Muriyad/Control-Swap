package com.controlswap.mixin;

import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code Player.sleepCounter} — how long the body has been asleep. Readable via {@code getSleepTimer()}
 * but not writable, and a swap has to carry it: it's what {@code isSleepingLongEnough()} tests (≥100
 * ticks) before the night can be skipped, so a handoff that reset it to 0 would make a team with a
 * swap period under ~5s unable to ever sleep through a night.
 *
 * <p>Declared on {@code Player}, not {@code LivingEntity} — the accessor must target the class that
 * declares the field.</p>
 */
@Mixin(Player.class)
public interface PlayerSleepAccessor {

    @Accessor("sleepCounter")
    int controlswap$getSleepCounter();

    @Accessor("sleepCounter")
    void controlswap$setSleepCounter(int value);
}
