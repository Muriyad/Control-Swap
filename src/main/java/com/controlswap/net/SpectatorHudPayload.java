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
 *
 * <p>{@code yRot}/{@code xRot} are the driver's EXACT look angles. They are on the payload for
 * the same reason as everything else here — the vanilla value on a spectator's client is not
 * good enough. {@code ServerEntity.sendChanges} packs entity rotation into a single byte via
 * {@code Mth.packDegrees} (360/256 = <b>1.40625° per step</b>) and only ships it when the packed
 * value moves a whole step, on a tracker that runs every 2 ticks for players
 * ({@code EntityTypes.PLAYER.updateInterval(2)}). A camera locked to that stair-steps through
 * fine aim adjustments: a slow pan sends nothing until 1.4° has accumulated, then jumps. The
 * driver's own client sends full floats 20×/s, so the server has the exact value — it just has
 * no vanilla channel to forward it on. See {@code ControlSwapClient#mirrorDriverToLocal}.</p>
 *
 * <p>{@code x}/{@code y}/{@code z} ride along for the same reason, minus the precision problem —
 * vanilla's delta encoding is plenty precise (1/4096 of a block), it just only runs every 2 ticks.
 * The camera is the driver's eyes, so that 10 Hz is the whole sense of movement.</p>
 *
 * <p>{@code handsBusy} is the boat-rowing hand dip. Vanilla lowers both hands off the bottom of the
 * screen while a boat is being rowed, driven by {@code LocalPlayer.handsBusy} — a purely client-local
 * flag set from the driver's own movement input in {@code rideTick}, never synced. The server can
 * rebuild it exactly (the input IS synced, and the vehicle is known), so it does.</p>
 *
 * <p>{@code sleepTicks} is the driver's {@code Player.sleepCounter}, which drives vanilla's
 * fade-to-black sleep overlay ({@code Hud.extractSleepOverlay} reads the local player's
 * {@code getSleepTimer()}). It is server-only state, so a spectator's own is always 0 and their screen
 * never darkened while the body slept.</p>
 *
 * <p>{@code dead} is true while the driver is on the respawn screen. Spectators open a death screen of
 * their own for it (with the respawn button locked — it isn't their body to respawn); the message
 * comes separately on {@link DriverDeathPayload}.</p>
 *
 * <p>{@code portalIntensity} is the nether-portal overlay ramp (0..1), rebuilt server-side for the
 * same reason as {@code handsBusy}: {@code LocalPlayer.portalEffectIntensity} is computed on the
 * driver's own client from its own portal collision and never leaves it.</p>
 *
 * <p><b>Debug build.</b> The last three fields exist only for the jitter tracer
 * ({@code com.controlswap.debug.JitterDebug} / {@code com.controlswap.client.debug.ClientJitterDebug}).
 * {@code serverTick} is the server's own tick counter, so the client can tell a payload it never
 * received from one it received late; {@code serverNanos} is {@code System.nanoTime()} at the moment
 * the packet was built — an arbitrary epoch, but both instances run on the same machine and the same
 * clock source, so the <em>variation</em> in (arrival − send) is a true one-way delay jitter reading.
 * {@code debug} is the server-side tracer's on/off switch, pushed so the client starts and stops
 * tracing with {@code /controlswap debug}.</p>
 */
public record SpectatorHudPayload(
        float health, float maxHealth, float absorption,
        int food, float saturation, float exhaustion, int xpLevel, float xpProgress,
        int air, int selectedSlot, int attackTicker, int itemSwapTicker,
        float jumpScale, boolean blind, int gameMode,
        float yRot, float xRot,
        double x, double y, double z,
        boolean handsBusy, int sleepTicks, boolean dead, float portalIntensity,
        int serverTick, long serverNanos, boolean debug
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
        buf.writeFloat(p.yRot);
        buf.writeFloat(p.xRot);
        buf.writeDouble(p.x);
        buf.writeDouble(p.y);
        buf.writeDouble(p.z);
        buf.writeBoolean(p.handsBusy);
        buf.writeVarInt(p.sleepTicks);
        buf.writeBoolean(p.dead);
        buf.writeFloat(p.portalIntensity);
        buf.writeVarInt(p.serverTick);
        buf.writeLong(p.serverNanos);
        buf.writeBoolean(p.debug);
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
        float yRot = buf.readFloat();
        float xRot = buf.readFloat();
        double x = buf.readDouble();
        double y = buf.readDouble();
        double z = buf.readDouble();
        boolean handsBusy = buf.readBoolean();
        int sleepTicks = buf.readVarInt();
        boolean dead = buf.readBoolean();
        float portalIntensity = buf.readFloat();
        int serverTick = buf.readVarInt();
        long serverNanos = buf.readLong();
        boolean debug = buf.readBoolean();
        return new SpectatorHudPayload(health, maxHealth, absorption, food, saturation, exhaustion,
                xpLevel, xpProgress, air, selectedSlot, attackTicker, itemSwapTicker,
                jumpScale, blind, gameMode, yRot, xRot, x, y, z,
                handsBusy, sleepTicks, dead, portalIntensity, serverTick, serverNanos, debug);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
