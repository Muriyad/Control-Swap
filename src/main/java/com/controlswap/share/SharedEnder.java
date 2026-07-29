package com.controlswap.share;

import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;

/**
 * Cast view of a player's {@link net.minecraft.world.inventory.PlayerEnderChestContainer} that lets
 * the game logic point it at a team's single shared ender chest, or restore the player's own
 * (stashed) one. Implemented by {@code SimpleContainerMixin} — the backing list is declared on
 * {@link net.minecraft.world.SimpleContainer}, so that is where the mixin has to live.
 *
 * <p>Same approach as {@link SharedInv}: only the backing {@code NonNullList} is swapped, never the
 * container object, so the ender chest block's open/close bookkeeping is untouched.</p>
 *
 * <p>This exists to make a swap copy <em>nothing</em>. The previous design re-applied all 27 slots
 * onto each incoming driver, which marked the container dirty every swap even when the contents
 * were identical — and anything listening for that pays the cost (ShulkerBoxTooltip caches the
 * ender chest to disk with a blocking gzipped-NBT write on the client's render thread, ~160ms).</p>
 */
public interface SharedEnder {
    boolean controlswap$enderShared();

    /**
     * Point this container at the shared body ender chest. The player's own is stashed on the first
     * call and handed back by {@link #controlswap$enderUnshare()}.
     */
    void controlswap$enderShareWith(NonNullList<ItemStack> bodyEnder);

    /** Restore the player's own (stashed) ender chest and stop sharing. */
    void controlswap$enderUnshare();

    /** Temporarily restore the stash for disk serialization (no-op if not shared). */
    void controlswap$enderBeginSaveGuard();

    /** Re-point at the body after serialization. */
    void controlswap$enderEndSaveGuard();
}
