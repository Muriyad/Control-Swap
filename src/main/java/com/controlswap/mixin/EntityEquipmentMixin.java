package com.controlswap.mixin;

import com.controlswap.share.EquipMap;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

import java.util.EnumMap;

/**
 * Exposes the private, final backing {@code EnumMap} of every {@link EntityEquipment}
 * (including {@code PlayerEquipment}, which inherits it) so the team's shared armor /
 * offhand map can be swapped in and out. See {@link EquipMap}.
 */
@Mixin(EntityEquipment.class)
public abstract class EntityEquipmentMixin implements EquipMap {
    @Shadow @Final @Mutable private EnumMap<EquipmentSlot, ItemStack> items;

    @Override
    public EnumMap<EquipmentSlot, ItemStack> controlswap$map() {
        return this.items;
    }

    @Override
    public void controlswap$setMap(EnumMap<EquipmentSlot, ItemStack> map) {
        this.items = map;
    }
}
