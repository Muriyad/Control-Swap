package com.controlswap.client;

import com.controlswap.ControlSwapMod;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;

@Environment(EnvType.CLIENT)
public class ControlSwapClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SpectatorHudPayload.TYPE,
                (payload, context) -> context.client().execute(() -> SpectatorHudState.update(payload)));

        ClientPlayNetworking.registerGlobalReceiver(BossFacesPayload.TYPE,
                (payload, context) -> context.client().execute(() -> BossFacesState.update(payload)));

        // (Spectator blindness is rendered as real distance fog via FogRendererMixin, gated on
        // the `blind` flag in the HUD payload — see SpectatorHudState.blindActive().)

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "spectator_hud"),
                new SpectatorHudElement());

        // The spectator's own inventory is now pointed at the team's shared body
        // (server-side), so vanilla's inventory screen already shows the live driver
        // inventory — read-only, because spectator gamemode rejects slot clicks.
        // No screen replacement needed; the always-on HUD overlay above stays for
        // hearts / hunger / armor / hotbar.
    }
}
