package com.controlswap.net;

import com.controlswap.ControlSwapMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Per-tick snapshot of the current driver's stats, sent from the server to that team's
 * spectating clients. The client mirrors these onto the local player so the real vanilla
 * HUD (unlocked for spectators by the render mixins) and add-on HUD mods read live values.
 *
 * <p>Only carries what is NOT already on the spectator's client by vanilla means: food,
 * saturation, XP, the selected hotbar slot and the two hand-cooldown tickers (attack
 * strength + item swap) are never synced for remote players. Health/absorption/air ride
 * along purely as a fallback for the gaps when the driver entity isn't loaded client-side
 * (dimension change) — when it is, the client prefers the entity's own synced data, which
 * updates every tick. Items and equipment need no packet at all: the shared-inventory
 * mixin points the spectator's own inventory at the team body server-side.</p>
 *
 * <p>{@code gameMode} is the team's gamemode ({@link net.minecraft.world.level.GameType#getId()}) —
 * the gamemode the driver is actually in. The spectator's HUD renders as that gamemode
 * ({@code HudSurvivalUnlockMixin}) instead of always survival, so a creative body hides the
 * hearts/hunger/XP and a spectator body shows the spectator HUD.</p>
 */
public record SpectatorHudPayload(
        float health, float maxHealth, float absorption,
        int food, float saturation, float exhaustion, int xpLevel, float xpProgress,
        int air, int selectedSlot, int attackTicker, int itemSwapTicker,
        float jumpScale, boolean blind, int gameMode
) implements CustomPacketPayload {

    public static final Type<SpectatorHudPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "spectator_hud"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SpectatorHudPayload> CODEC =
            StreamCodec.of(SpectatorHudPayload::encode, SpectatorHudPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SpectatorHudPayload p) {
        buf.writeFloat(p.health);
        buf.writeFloat(p.maxHealth);
        buf.writeFloat(p.absorption);
        buf.writeVarInt(p.food);
        buf.writeFloat(p.saturation);
        buf.writeFloat(p.exhaustion);
        buf.writeVarInt(p.xpLevel);
        buf.writeFloat(p.xpProgress);
        buf.writeVarInt(p.air);
        buf.writeVarInt(p.selectedSlot);
        buf.writeVarInt(p.attackTicker);
        buf.writeVarInt(p.itemSwapTicker);
        buf.writeFloat(p.jumpScale);
        buf.writeBoolean(p.blind);
        buf.writeVarInt(p.gameMode);
    }

    private static SpectatorHudPayload decode(RegistryFriendlyByteBuf buf) {
        float health = buf.readFloat();
        float maxHealth = buf.readFloat();
        float absorption = buf.readFloat();
        int food = buf.readVarInt();
        float saturation = buf.readFloat();
        float exhaustion = buf.readFloat();
        int xpLevel = buf.readVarInt();
        float xpProgress = buf.readFloat();
        int air = buf.readVarInt();
        int selectedSlot = buf.readVarInt();
        int attackTicker = buf.readVarInt();
        int itemSwapTicker = buf.readVarInt();
        float jumpScale = buf.readFloat();
        boolean blind = buf.readBoolean();
        int gameMode = buf.readVarInt();
        return new SpectatorHudPayload(health, maxHealth, absorption, food, saturation, exhaustion,
                xpLevel, xpProgress, air, selectedSlot, attackTicker, itemSwapTicker,
                jumpScale, blind, gameMode);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
