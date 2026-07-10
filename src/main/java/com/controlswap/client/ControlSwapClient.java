package com.controlswap.client;

import com.controlswap.ControlSwapMod;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodData;
import net.minecraft.util.Mth;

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

        // Overhaul bridge: HudSurvivalUnlockMixin points the vanilla HUD at the LOCAL spectator, and
        // add-ons (AppleSkin, …) read the local player too. Items + equipment already ride on it via
        // the shared-inventory mixin; here we mirror the driver's remaining, non-synced stats (health,
        // food, saturation, absorption, air, selected slot) onto it each tick so every reader agrees.
        // Display-only: client-side these never tick damage/starvation, and the server re-asserts the
        // spectator's real values on swap, so nothing leaks server-side.
        ClientTickEvents.END_CLIENT_TICK.register(ControlSwapClient::mirrorDriverToLocal);

        // The spectator's own inventory is now pointed at the team's shared body
        // (server-side), so vanilla's inventory screen already shows the live driver
        // inventory — read-only, because spectator gamemode rejects slot clicks.
        // No screen replacement needed; the always-on HUD overlay above stays for
        // hearts / hunger / armor / hotbar.
    }

    private static void mirrorDriverToLocal(net.minecraft.client.Minecraft mc) {
        if (!SpectatorHudState.renderNativeHud()) return;
        LocalPlayer lp = mc.player;
        SpectatorHudPayload p = SpectatorHudState.current();
        if (lp == null || p == null) return;

        // Max health first (attribute) so the hearts show the right container count, then current
        // health. Clamp health above 0 so we never trip the client's death/dying handling on the
        // local player — the driver being at 0 is a fleeting pre-swap/respawn state anyway.
        AttributeInstance maxHp = lp.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp != null && p.maxHealth() > 0) maxHp.setBaseValue(p.maxHealth());
        lp.setHealth(Math.max(1.0f, p.health()));
        lp.setAbsorptionAmount(p.absorption());
        lp.setAirSupply(p.air());

        FoodData fd = lp.getFoodData();
        fd.setFoodLevel(p.food());
        fd.setSaturation(p.saturation());

        // The shared-inventory mixin already backs the local hotbar with the body items; only the
        // driver's selected-slot index is missing (a remote player's isn't synced), so set it here.
        lp.getInventory().setSelectedSlot(Mth.clamp(p.selectedSlot(), 0, 8));
    }
}
