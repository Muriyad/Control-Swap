package com.controlswap.client.mixin;

import com.controlswap.client.PartialCooldownWriter;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Lets the client install a partially-elapsed item cooldown on the local player, so the Control
 * Swap HUD can render the shared body's cooldowns (ender pearl/shield/chorus/…) with the correct
 * remaining/total sweep — for spectators (who never receive the driver's cooldowns) and for the
 * new driver right after a swap (whose inherited cooldown would otherwise restart from full,
 * because the vanilla cooldown packet only carries a duration).
 */
@Mixin(ItemCooldowns.class)
public abstract class ItemCooldownsClientMixin implements PartialCooldownWriter {

    @Shadow
    private int tickCount;

    @Shadow
    public abstract void addCooldown(Identifier group, int duration);

    @Override
    public void controlswap$setPartialCooldown(Identifier group, int remaining, int total) {
        int elapsed = Math.max(0, total - remaining);
        // addCooldown stores CooldownInstance(tickCount, tickCount + duration). Shifting tickCount
        // back by the already-elapsed portion makes the stored window span the ORIGINAL total
        // (start = now - elapsed, end = now + remaining), so the item-overlay sweep reads
        // remaining/total instead of a fresh full one. Restored immediately so nothing else sees it.
        this.tickCount -= elapsed;
        addCooldown(group, total);
        this.tickCount += elapsed;
    }
}
