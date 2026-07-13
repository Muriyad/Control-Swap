package com.controlswap.mixin;

import net.minecraft.world.item.ItemCooldowns;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * Exposes {@link ItemCooldowns}' private backing map and internal tick counter so a swap can
 * snapshot the driver's active item cooldowns (ender pearl, shield, chorus fruit, …) and re-apply
 * them to the next driver — the cooldown belongs to the shared body, not the player wielding it.
 *
 * <p>There is no public way to enumerate the cooldowns; each entry's expiry is a private
 * {@code CooldownInstance} record read via {@link CooldownInstanceAccessor}. The map value type is
 * package-private, so this is typed as a raw {@link Map} and the values are cast onto that accessor
 * interface (the same cast-an-interface-onto-a-hidden-type trick used for the shared inventory).</p>
 */
@Mixin(ItemCooldowns.class)
public interface ItemCooldownsAccessor {

    @SuppressWarnings("rawtypes")
    @Accessor("cooldowns")
    Map controlswap$cooldowns();

    @Accessor("tickCount")
    int controlswap$tickCount();

    @Accessor("tickCount")
    void controlswap$setTickCount(int tickCount);
}
