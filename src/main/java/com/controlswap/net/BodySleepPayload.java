package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The shared body's sleep timer, sent to the <b>live driver</b>.
 *
 * <p>{@code Player.sleepCounter} is server-only state — it is never synced, and each client simply
 * counts its own up from 0 while it believes it is in a bed. That is fine for vanilla, where you can
 * only ever be in a bed you climbed into yourself, but a Control Swap handoff puts the incoming driver
 * into a bed the <em>body</em> has already been asleep in for a while: the server carries the counter
 * across the swap, their client does not, so the fade-to-black restarted from fully bright on every
 * handoff.</p>
 *
 * <p>Sent whenever the value changes, which while asleep is every tick until it caps at 100 — one
 * varint, so cheaper than reasoning about when it matters. A swap forces a resend
 * ({@code Group.lastDriverSleep = -1}) because the carried value is usually <em>identical</em> to the
 * one already sent to the previous driver, and it is precisely the new driver who has never seen it.</p>
 *
 * <p>Spectators get the same number on {@link SpectatorHudPayload#sleepTicks()} instead — they need it
 * mirrored onto their local player for the very same overlay, but they already have a per-tick packet
 * to carry it.</p>
 */
public record BodySleepPayload(int ticks) implements CustomPacketPayload {

    public static final Type<BodySleepPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "body_sleep"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BodySleepPayload> CODEC =
            StreamCodec.of(BodySleepPayload::encode, BodySleepPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, BodySleepPayload p) {
        buf.writeVarInt(p.ticks);
    }

    private static BodySleepPayload decode(RegistryFriendlyByteBuf buf) {
        return new BodySleepPayload(buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
