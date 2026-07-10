package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Snapshot of the current driver's body, sent from the server to that team's
 * spectating clients so the companion client mod can render their HUD
 * (health/hunger/armor/xp, air, hotbar + offhand, and full inventory).
 */
public record SpectatorHudPayload(
        float health, float maxHealth, float absorption,
        int armor, int food, float saturation, int xpLevel, float xpProgress,
        int air, int maxAir, int selectedSlot,
        ItemStack offhand, List<ItemStack> items,
        boolean blind,
        // Status flags that recolor the hearts (poison/wither/frozen, priority in that order)
        // and the hunger bar (hunger effect), mirroring the driver's own vanilla HUD.
        boolean poison, boolean wither, boolean frozen, boolean hunger
) implements CustomPacketPayload {

    public static final Type<SpectatorHudPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "spectator_hud"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SpectatorHudPayload> CODEC =
            StreamCodec.of(SpectatorHudPayload::encode, SpectatorHudPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SpectatorHudPayload p) {
        buf.writeFloat(p.health);
        buf.writeFloat(p.maxHealth);
        buf.writeFloat(p.absorption);
        buf.writeVarInt(p.armor);
        buf.writeVarInt(p.food);
        buf.writeFloat(p.saturation);
        buf.writeVarInt(p.xpLevel);
        buf.writeFloat(p.xpProgress);
        buf.writeVarInt(p.air);
        buf.writeVarInt(p.maxAir);
        buf.writeVarInt(p.selectedSlot);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.offhand);
        buf.writeVarInt(p.items.size());
        for (ItemStack s : p.items) ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, s);
        buf.writeBoolean(p.blind);
        buf.writeBoolean(p.poison);
        buf.writeBoolean(p.wither);
        buf.writeBoolean(p.frozen);
        buf.writeBoolean(p.hunger);
    }

    private static SpectatorHudPayload decode(RegistryFriendlyByteBuf buf) {
        float health = buf.readFloat();
        float maxHealth = buf.readFloat();
        float absorption = buf.readFloat();
        int armor = buf.readVarInt();
        int food = buf.readVarInt();
        float saturation = buf.readFloat();
        int xpLevel = buf.readVarInt();
        float xpProgress = buf.readFloat();
        int air = buf.readVarInt();
        int maxAir = buf.readVarInt();
        int selectedSlot = buf.readVarInt();
        ItemStack offhand = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        int n = buf.readVarInt();
        List<ItemStack> items = new ArrayList<>(n);
        for (int i = 0; i < n; i++) items.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
        boolean blind = buf.readBoolean();
        boolean poison = buf.readBoolean();
        boolean wither = buf.readBoolean();
        boolean frozen = buf.readBoolean();
        boolean hunger = buf.readBoolean();
        return new SpectatorHudPayload(health, maxHealth, absorption, armor, food, saturation, xpLevel, xpProgress,
                air, maxAir, selectedSlot, offhand, items, blind, poison, wither, frozen, hunger);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
