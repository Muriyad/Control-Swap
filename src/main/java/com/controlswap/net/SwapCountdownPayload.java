package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * One beep of the pre-swap countdown. {@code swapOn} distinguishes the two recipients: the member
 * about to TAKE the wheel gets {@code true}, the driver about to lose it gets {@code false} — it
 * selects which of the two client toggles gates the beep, nothing about the sound itself.
 * {@code secondsLeft} counts 3 → 2 → 1 and then **0 on the swap tick**, which is the higher-pitched
 * fourth ding that lands as control actually changes hands.
 *
 * <p>Sent per beep rather than as a single "countdown starts now" so the client never has to run its
 * own clock: the server's timer is the one that can stall (it holds while the driver sits on the
 * respawn screen), and a client-side countdown would drift out of step with the boss bar.</p>
 *
 * <p>Whether the beep actually plays is the CLIENT's call ({@code ClientConfig}) — the server doesn't
 * track per-player audio preferences.</p>
 */
public record SwapCountdownPayload(boolean swapOn, int secondsLeft) implements CustomPacketPayload {

    public static final Type<SwapCountdownPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "swap_countdown"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SwapCountdownPayload> CODEC =
            StreamCodec.of(SwapCountdownPayload::encode, SwapCountdownPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SwapCountdownPayload p) {
        buf.writeBoolean(p.swapOn);
        buf.writeVarInt(p.secondsLeft);
    }

    private static SwapCountdownPayload decode(RegistryFriendlyByteBuf buf) {
        return new SwapCountdownPayload(buf.readBoolean(), buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
