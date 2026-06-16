package com.controlswap.share;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.EnumMap;

/**
 * Cast view of {@link net.minecraft.world.entity.EntityEquipment} that exposes its
 * private backing {@code EnumMap} so we can point several players' equipment at one
 * shared armor/offhand map. Implemented by {@code EntityEquipmentMixin}.
 */
public interface EquipMap {
    EnumMap<EquipmentSlot, ItemStack> controlswap$map();

    void controlswap$setMap(EnumMap<EquipmentSlot, ItemStack> map);
}
