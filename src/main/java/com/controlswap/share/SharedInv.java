package com.controlswap.share;

import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.EnumMap;

/**
 * Cast view of {@link net.minecraft.world.entity.player.Inventory} that lets the
 * game logic point a player's inventory at a team's single shared "body" storage,
 * or restore the player's own (stashed) storage. Implemented by {@code InventoryMixin}.
 *
 * <p>Sharing swaps only the backing collections — the 36-slot main {@code NonNullList}
 * and the equipment {@code EnumMap}. Each player keeps their own {@code Inventory} and
 * {@code PlayerEquipment} objects, so per-player behaviour (mainhand routing for the
 * live driver, rendering, attributes) is unchanged; only the contents are shared.
 */
public interface SharedInv {
    /** This inventory's current main 36-slot list (the body list while shared). */
    NonNullList<ItemStack> controlswap$items();

    /** This inventory's equipment object (its backing map is the body map while shared). */
    EntityEquipment controlswap$equipment();

    boolean controlswap$isShared();

    /**
     * Point this inventory at the shared body storage. The player's own storage is
     * stashed on the first call and handed back by {@link #controlswap$unshare()}.
     */
    void controlswap$shareWith(NonNullList<ItemStack> bodyItems, EnumMap<EquipmentSlot, ItemStack> bodyMap);

    /** Restore the player's own (stashed) storage and stop sharing. */
    void controlswap$unshare();

    /** Copy the live body contents into the stash, so a following unshare keeps the body. */
    void controlswap$keepBody();

    /** Temporarily restore the stash for disk serialization (no-op if not shared). */
    void controlswap$beginSaveGuard();

    /** Re-point at the body after serialization. */
    void controlswap$endSaveGuard();
}
