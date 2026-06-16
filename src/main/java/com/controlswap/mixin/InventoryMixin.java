package com.controlswap.mixin;

import com.controlswap.share.EquipMap;
import com.controlswap.share.SharedInv;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.EnumMap;

/**
 * Lets a player's inventory point at a team's single shared "body" storage instead
 * of its own. While shared, the driver edits the body live and spectators (read-only
 * via spectator gamemode) see the same backing collections — so vanilla's own
 * inventory screen and HUD render the live driver inventory with no packets.
 *
 * <p>We only swap the backing collections, never the {@code Inventory} or
 * {@code PlayerEquipment} objects themselves, so all per-player behaviour is intact.
 */
@Mixin(Inventory.class)
public abstract class InventoryMixin implements SharedInv {
    @Shadow @Final @Mutable private NonNullList<ItemStack> items;
    @Shadow @Final private EntityEquipment equipment;

    @Unique private boolean controlswap$shared;
    @Unique private boolean controlswap$guarded;
    // The player's own storage, set aside while sharing.
    @Unique private NonNullList<ItemStack> controlswap$stashItems;
    @Unique private EnumMap<EquipmentSlot, ItemStack> controlswap$stashMap;
    // The team body storage we are pointing at (remembered across a save-guard).
    @Unique private NonNullList<ItemStack> controlswap$bodyItems;
    @Unique private EnumMap<EquipmentSlot, ItemStack> controlswap$bodyMap;

    @Unique
    private EquipMap controlswap$equip() {
        return (EquipMap) (Object) this.equipment;
    }

    @Override
    public NonNullList<ItemStack> controlswap$items() {
        return this.items;
    }

    @Override
    public EntityEquipment controlswap$equipment() {
        return this.equipment;
    }

    @Override
    public boolean controlswap$isShared() {
        return controlswap$shared;
    }

    @Override
    public void controlswap$shareWith(NonNullList<ItemStack> bodyItems, EnumMap<EquipmentSlot, ItemStack> bodyMap) {
        if (controlswap$guarded) {
            // Mid-save: just update what we will restore to afterwards.
            controlswap$bodyItems = bodyItems;
            controlswap$bodyMap = bodyMap;
            return;
        }
        if (!controlswap$shared) {
            controlswap$stashItems = this.items;
            controlswap$stashMap = controlswap$equip().controlswap$map();
            controlswap$shared = true;
        }
        controlswap$bodyItems = bodyItems;
        controlswap$bodyMap = bodyMap;
        this.items = bodyItems;
        controlswap$equip().controlswap$setMap(bodyMap);
    }

    @Override
    public void controlswap$unshare() {
        if (!controlswap$shared) return;
        if (controlswap$guarded) {
            // Already restored to stash for saving; just drop the sharing state.
            controlswap$guarded = false;
        } else {
            this.items = controlswap$stashItems;
            controlswap$equip().controlswap$setMap(controlswap$stashMap);
        }
        controlswap$shared = false;
        controlswap$stashItems = null;
        controlswap$stashMap = null;
        controlswap$bodyItems = null;
        controlswap$bodyMap = null;
    }

    @Override
    public void controlswap$keepBody() {
        if (!controlswap$shared || controlswap$stashItems == null || controlswap$bodyItems == null) return;
        int n = Math.min(controlswap$stashItems.size(), controlswap$bodyItems.size());
        for (int i = 0; i < controlswap$stashItems.size(); i++) {
            controlswap$stashItems.set(i, i < n ? controlswap$bodyItems.get(i).copy() : ItemStack.EMPTY);
        }
        controlswap$stashMap.clear();
        for (var e : controlswap$bodyMap.entrySet()) controlswap$stashMap.put(e.getKey(), e.getValue().copy());
    }

    @Override
    public void controlswap$beginSaveGuard() {
        if (!controlswap$shared || controlswap$guarded) return;
        this.items = controlswap$stashItems;
        controlswap$equip().controlswap$setMap(controlswap$stashMap);
        controlswap$guarded = true;
    }

    @Override
    public void controlswap$endSaveGuard() {
        if (!controlswap$guarded) return;
        this.items = controlswap$bodyItems;
        controlswap$equip().controlswap$setMap(controlswap$bodyMap);
        controlswap$guarded = false;
    }
}
