package com.controlswap.mixin;

import com.controlswap.share.SharedEnder;
import net.minecraft.core.NonNullList;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Lets a player's ender chest point at a team's single shared ender chest instead of its own, so a
 * handoff copies nothing at all (see {@link SharedEnder}).
 *
 * <p>Targets {@code SimpleContainer} rather than {@code PlayerEnderChestContainer} because that is
 * where the {@code items} list is declared — a mixin cannot shadow a private field it inherits.
 * The unique fields therefore ride along on every SimpleContainer (villager/horse/chest-boat
 * inventories), which is a few null references each; only ender chests are ever cast to
 * {@code SharedEnder}.</p>
 */
@Mixin(SimpleContainer.class)
public abstract class SimpleContainerMixin implements SharedEnder {
    @Shadow @Final @Mutable private NonNullList<ItemStack> items;

    @Unique private boolean controlswap$enderShared;
    @Unique private boolean controlswap$enderGuarded;
    @Unique private NonNullList<ItemStack> controlswap$enderStash; // the player's own, set aside
    @Unique private NonNullList<ItemStack> controlswap$enderBody;  // what we point at (kept across a save-guard)

    @Override
    public boolean controlswap$enderShared() {
        return controlswap$enderShared;
    }

    @Override
    public void controlswap$enderShareWith(NonNullList<ItemStack> bodyEnder) {
        if (controlswap$enderGuarded) {
            // Mid-save: just update what we will restore to afterwards.
            controlswap$enderBody = bodyEnder;
            return;
        }
        if (!controlswap$enderShared) {
            controlswap$enderStash = this.items;
            controlswap$enderShared = true;
        }
        controlswap$enderBody = bodyEnder;
        this.items = bodyEnder;
    }

    @Override
    public void controlswap$enderUnshare() {
        if (!controlswap$enderShared) return;
        if (controlswap$enderGuarded) {
            // Already restored to the stash for saving; just drop the sharing state.
            controlswap$enderGuarded = false;
        } else {
            this.items = controlswap$enderStash;
        }
        controlswap$enderShared = false;
        controlswap$enderStash = null;
        controlswap$enderBody = null;
    }

    @Override
    public void controlswap$enderBeginSaveGuard() {
        if (!controlswap$enderShared || controlswap$enderGuarded) return;
        this.items = controlswap$enderStash;
        controlswap$enderGuarded = true;
    }

    @Override
    public void controlswap$enderEndSaveGuard() {
        if (!controlswap$enderGuarded) return;
        this.items = controlswap$enderBody;
        controlswap$enderGuarded = false;
    }
}
