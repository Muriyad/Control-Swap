package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * One beep of the pre-swap countdown, sent to the two players a swap is about to move control between.
 * {@code secondsLeft} counts 3 → 2 → 1 and then <b>0 on the swap tick</b>, which is the higher-pitched
 * fourth ding that lands as control actually changes hands.
 *
 * <p>Sent per beep rather than as a single "countdown starts now" so the client never has to run its
 * own clock: the server's timer is the one that can stall (it holds while the driver sits on the
 * respawn screen, or while they're the only eligible member), and a client-side countdown would drift
 * out of step with the boss bar.</p>
 *
 * <p>How loud the beep is — including silent — is the CLIENT's call, from the "Control Swap" slider in
 * the vanilla audio options. The server tracks no per-player audio preferences.</p>
 */
public record SwapCountdownPayload(int secondsLeft) implements CustomPacketPayload {

    public static final Type<SwapCountdownPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "swap_countdown"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SwapCountdownPayload> CODEC =
            StreamCodec.of(SwapCountdownPayload::encode, SwapCountdownPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SwapCountdownPayload p) {
        buf.writeVarInt(p.secondsLeft);
    }

    private static SwapCountdownPayload decode(RegistryFriendlyByteBuf buf) {
        return new SwapCountdownPayload(buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
