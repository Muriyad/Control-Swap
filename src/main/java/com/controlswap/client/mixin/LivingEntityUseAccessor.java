package com.controlswap.client.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the use-item internals needed to mirror the driver's item use onto the local
 * player for first-person animations (bow draw, eating, shield raise, spyglass).
 *
 * <p>{@code isUsingItem()}/{@code getUsedItemHand()} read the shared living-entity flag
 * byte (synced entity data — that's how third-person use poses show on remote players),
 * while the first-person renderer's progress reads the {@code useItem}/{@code useItemRemaining}
 * fields. {@code startUsingItem} only sets the flag server-side, so a client-side mirror has
 * to write the flag byte and the two fields directly.</p>
 */
@Mixin(LivingEntity.class)
public interface LivingEntityUseAccessor {

    @Accessor("DATA_LIVING_ENTITY_FLAGS")
    static EntityDataAccessor<Byte> controlswap$livingFlags() {
        throw new AssertionError("mixin accessor not applied");
    }

    @Accessor("useItem")
    void controlswap$setUseItem(ItemStack stack);

    @Accessor("useItemRemaining")
    void controlswap$setUseItemRemaining(int ticks);
}
