package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The death message for a body whose driver is currently on the respawn screen, so that team's
 * spectators can show the same death screen the driver is looking at.
 *
 * <p>Kept off {@link SpectatorHudPayload} on purpose: that one goes out every tick to every
 * spectator, and a serialized {@code Component} is far too heavy for that. The <em>state</em>
 * (driver dead / not dead) rides there as a single boolean and is what opens and closes the screen;
 * this only supplies the text. It is resent a few times a second while the body is dead rather than
 * once on the death itself, so a member who joins (or respawns, or changes dimension) mid-death gets
 * it too without any per-recipient bookkeeping — the state is rare and short-lived enough that the
 * repeat costs nothing.</p>
 */
public record DriverDeathPayload(Component cause) implements CustomPacketPayload {

    public static final Type<DriverDeathPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "driver_death"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DriverDeathPayload> CODEC =
            StreamCodec.of(DriverDeathPayload::encode, DriverDeathPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, DriverDeathPayload p) {
        ComponentSerialization.STREAM_CODEC.encode(buf, p.cause);
    }

    private static DriverDeathPayload decode(RegistryFriendlyByteBuf buf) {
        return new DriverDeathPayload(ComponentSerialization.STREAM_CODEC.decode(buf));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
