package com.controlswap.client;

import net.minecraft.resources.Identifier;

/**
 * Cast onto the local player's {@code ItemCooldowns} to install a cooldown that is already partway
 * elapsed — used to mirror the shared body's cooldowns onto the spectator/new-driver HUD with the
 * correct remaining/total sweep. Implemented by {@code ItemCooldownsClientMixin}.
 *
 * <p>Lives in the regular client package (not {@code .mixin}): it's a plain duck-type interface the
 * mixin implements, and Mixin refuses to let non-mixin classes in a mixin package be referenced
 * directly — same reason {@code SharedInv}/{@code EquipMap} live under {@code com.controlswap.share}.</p>
 */
public interface PartialCooldownWriter {

    /** Install {@code group} as a cooldown with {@code remaining} ticks left of an original {@code total}. */
    void controlswap$setPartialCooldown(Identifier group, int remaining, int total);
}
