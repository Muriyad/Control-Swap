package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Pushes the autofill picture to every client: {@code teams} = running teams whose driver is online
 * (offer these as targets), {@code members} = online member names that are no longer individually
 * addressable (hide these). Both empty when {@code treatTeamAsPlayer} is off, which is how the client
 * learns the feature is disabled without a separate flag.
 *
 * <p>Sent to all players, not just members: anyone typing {@code /give <tab>} needs the same list, and
 * a client builds those suggestions locally. See {@link com.controlswap.share.TeamHints}.</p>
 */
public record TeamHintsPayload(List<String> teams, List<String> members) implements CustomPacketPayload {

    public static final Type<TeamHintsPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "team_hints"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TeamHintsPayload> CODEC =
            StreamCodec.of(TeamHintsPayload::encode, TeamHintsPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, TeamHintsPayload p) {
        writeNames(buf, p.teams);
        writeNames(buf, p.members);
    }

    private static TeamHintsPayload decode(RegistryFriendlyByteBuf buf) {
        return new TeamHintsPayload(readNames(buf), readNames(buf));
    }

    private static void writeNames(RegistryFriendlyByteBuf buf, List<String> names) {
        buf.writeVarInt(names.size());
        for (String n : names) buf.writeUtf(n);
    }

    private static List<String> readNames(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        List<String> names = new ArrayList<>(size);
        for (int i = 0; i < size; i++) names.add(buf.readUtf());
        return names;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
