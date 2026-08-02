package com.controlswap;

import com.controlswap.command.Commands;
import com.controlswap.game.GroupManager;
import com.controlswap.net.BodyCooldownsPayload;
import com.controlswap.net.BodySleepPayload;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.CountdownSettingPayload;
import com.controlswap.net.DriverDeathPayload;
import com.controlswap.net.SpectatorHudPayload;
import com.controlswap.net.SwapCountdownPayload;
import com.controlswap.net.TeamHintsPayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ControlSwapMod implements ModInitializer {
    public static final String MOD_ID = "controlswap";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static GroupManager manager;

    public static GroupManager manager() {
        return manager;
    }

    @Override
    public void onInitialize() {
        // Register the spectator-HUD payload so the server can send it and clients receive it.
        PayloadTypeRegistry.clientboundPlay().register(SpectatorHudPayload.TYPE, SpectatorHudPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BossFacesPayload.TYPE, BossFacesPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(BodyCooldownsPayload.TYPE, BodyCooldownsPayload.CODEC);
        // Command autofill is built client-side, so the names treatTeamAsPlayer hides must be pushed.
        PayloadTypeRegistry.clientboundPlay().register(TeamHintsPayload.TYPE, TeamHintsPayload.CODEC);
        // Pre-swap countdown beeps, and the command's remote-control of the client's countdown toggles.
        PayloadTypeRegistry.clientboundPlay().register(SwapCountdownPayload.TYPE, SwapCountdownPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CountdownSettingPayload.TYPE, CountdownSettingPayload.CODEC);
        // The death message behind the spectator death screen (the dead/not-dead state itself rides
        // on the per-tick HUD payload).
        PayloadTypeRegistry.clientboundPlay().register(DriverDeathPayload.TYPE, DriverDeathPayload.CODEC);
        // The body's sleep timer, for the DRIVER's own client (spectators get it on the HUD payload).
        PayloadTypeRegistry.clientboundPlay().register(BodySleepPayload.TYPE, BodySleepPayload.CODEC);

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            manager = new GroupManager(server);
            manager.load();
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) manager.onServerStopping(); // stop games, then persist the shared inventories
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });

        // Death messages are left to vanilla; PlayerMixin swaps in the team name.

        // After respawn the player entity is rebuilt — re-bind the body and spectator cameras.
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (manager != null) manager.onPlayerRespawn(newPlayer);
        });

        // Index team-owned pets as they stream in, so a swap re-owns them from that index instead
        // of sweeping every loaded entity in every dimension.
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (manager != null) manager.onEntityLoad(entity);
        });

        // On (re)connect, re-apply the player's team color (scoreboard team) and tab entry.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (manager != null) manager.onPlayerJoin(handler.player);
        });

        // Dimension changes are reconciled every tick in GroupManager.enforce(), so no
        // separate world-change event hook is needed (and Fabric's was removed in 26.1).

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                Commands.register(dispatcher));

        LOGGER.info("Control Swap initialized (Minecraft 26.2).");
    }
}
