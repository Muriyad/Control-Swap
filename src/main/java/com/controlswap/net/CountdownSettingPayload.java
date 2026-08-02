package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * {@code /controlswap countdown} reaching back to the client that ran it.
 *
 * <p>The countdown toggles live in the client's own config (that's what ModMenu edits), so the command
 * can't just write them server-side — it would create a second copy that the two could disagree about.
 * Instead the server asks the client to set the value and reports the same value back in chat. That's
 * sound because the command always states an explicit {@code true}/{@code false}: there's no toggle to
 * resolve, so the server already knows the outcome without reading the client's current state.</p>
 */
public record CountdownSettingPayload(Which which, boolean value) implements CustomPacketPayload {

    public enum Which { SWAP_ON, SWAP_OFF }

    private static final Which[] VALUES = Which.values();

    public static final Type<CountdownSettingPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "countdown_setting"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CountdownSettingPayload> CODEC =
            StreamCodec.of(CountdownSettingPayload::encode, CountdownSettingPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, CountdownSettingPayload p) {
        buf.writeVarInt(p.which.ordinal());
        buf.writeBoolean(p.value);
    }

    private static CountdownSettingPayload decode(RegistryFriendlyByteBuf buf) {
        int ordinal = buf.readVarInt();
        Which which = ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : Which.SWAP_ON;
        return new CountdownSettingPayload(which, buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
