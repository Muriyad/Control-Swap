package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/**
 * Tells a team's clients which players to draw as faces on their boss bar: the current
 * driver and the next driver, keyed by the boss bar's id so the client mixin can match
 * the right bar. Sent to every group member (driver included, since the driver sees the
 * bar too but receives no spectator HUD stream).
 */
public record BossFacesPayload(UUID barId, UUID driver, UUID next) implements CustomPacketPayload {

    public static final Type<BossFacesPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "boss_faces"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BossFacesPayload> CODEC =
            StreamCodec.of(BossFacesPayload::encode, BossFacesPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, BossFacesPayload p) {
        UUIDUtil.STREAM_CODEC.encode(buf, p.barId);
        UUIDUtil.STREAM_CODEC.encode(buf, p.driver);
        UUIDUtil.STREAM_CODEC.encode(buf, p.next);
    }

    private static BossFacesPayload decode(RegistryFriendlyByteBuf buf) {
        UUID barId = UUIDUtil.STREAM_CODEC.decode(buf);
        UUID driver = UUIDUtil.STREAM_CODEC.decode(buf);
        UUID next = UUIDUtil.STREAM_CODEC.decode(buf);
        return new BossFacesPayload(barId, driver, next);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
