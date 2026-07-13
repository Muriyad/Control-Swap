package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * The shared body's active item cooldowns (ender pearl, shield, chorus fruit, …), sent from the
 * server to every team member — spectators and the driver alike.
 *
 * <p>Two things vanilla can't do here: a spectator's own client never receives the driver's
 * cooldowns (they aren't entity data — the server only {@code ClientboundCooldownPacket}s them to
 * the player who owns them), so cooldowns are invisible on the spectator HUD; and that packet
 * carries only a {@code duration}, so a cooldown handed to the next driver on a swap restarts its
 * sweep from full instead of resuming partway. This payload carries each cooldown's
 * {@code remaining} AND original {@code total} so the client can reconstruct the correct partial
 * sweep on the local player (whose hotbar the spectator HUD renders).</p>
 */
public record BodyCooldownsPayload(List<Entry> cooldowns) implements CustomPacketPayload {

    /** One active cooldown: its group id, ticks left, and the original full duration. */
    public record Entry(Identifier group, int remaining, int total) {
    }

    public static final Type<BodyCooldownsPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "body_cooldowns"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BodyCooldownsPayload> CODEC =
            StreamCodec.of(BodyCooldownsPayload::encode, BodyCooldownsPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, BodyCooldownsPayload p) {
        buf.writeVarInt(p.cooldowns.size());
        for (Entry e : p.cooldowns) {
            buf.writeIdentifier(e.group());
            buf.writeVarInt(e.remaining());
            buf.writeVarInt(e.total());
        }
    }

    private static BodyCooldownsPayload decode(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        List<Entry> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Identifier group = buf.readIdentifier();
            int remaining = buf.readVarInt();
            int total = buf.readVarInt();
            list.add(new Entry(group, remaining, total));
        }
        return new BodyCooldownsPayload(list);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
