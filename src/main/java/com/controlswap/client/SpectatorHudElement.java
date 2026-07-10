package com.controlswap.client;

import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Renders the driver's HUD for a spectating teammate using the real vanilla GUI
 * sprites — hotbar, hearts, hunger and armor — so it looks like the normal HUD.
 * When the inventory toggle is on, also draws the driver's full inventory using
 * the vanilla inventory texture. Everything is re-read every frame so it stays
 * live (unlike a Screen, whose content did not update reliably in 26.1).
 */
@Environment(EnvType.CLIENT)
public class SpectatorHudElement implements HudElement {
    private static final Identifier HOTBAR = vanilla("hud/hotbar");
    private static final Identifier HOTBAR_SELECTION = vanilla("hud/hotbar_selection");
    private static final Identifier HEART_CONTAINER = vanilla("hud/heart/container");
    private static final Identifier HEART_FULL = vanilla("hud/heart/full");
    private static final Identifier HEART_HALF = vanilla("hud/heart/half");
    // Effect-tinted hearts (mirror vanilla's HeartType): poison > wither > frozen.
    private static final Identifier HEART_POISON_FULL = vanilla("hud/heart/poisoned_full");
    private static final Identifier HEART_POISON_HALF = vanilla("hud/heart/poisoned_half");
    private static final Identifier HEART_WITHER_FULL = vanilla("hud/heart/withered_full");
    private static final Identifier HEART_WITHER_HALF = vanilla("hud/heart/withered_half");
    private static final Identifier HEART_FROZEN_FULL = vanilla("hud/heart/frozen_full");
    private static final Identifier HEART_FROZEN_HALF = vanilla("hud/heart/frozen_half");
    private static final Identifier ABSORB_FULL = vanilla("hud/heart/absorbing_full");
    private static final Identifier ABSORB_HALF = vanilla("hud/heart/absorbing_half");
    private static final Identifier FOOD_EMPTY = vanilla("hud/food_empty");
    private static final Identifier FOOD_FULL = vanilla("hud/food_full");
    private static final Identifier FOOD_HALF = vanilla("hud/food_half");
    // Hunger-effect food sprites (shown while the driver has the Hunger effect).
    private static final Identifier FOOD_HUNGER_EMPTY = vanilla("hud/food_empty_hunger");
    private static final Identifier FOOD_HUNGER_FULL = vanilla("hud/food_full_hunger");
    private static final Identifier FOOD_HUNGER_HALF = vanilla("hud/food_half_hunger");
    private static final Identifier ARMOR_EMPTY = vanilla("hud/armor_empty");
    private static final Identifier ARMOR_FULL = vanilla("hud/armor_full");
    private static final Identifier ARMOR_HALF = vanilla("hud/armor_half");
    private static final Identifier AIR_FULL = vanilla("hud/air");
    private static final Identifier AIR_BURSTING = vanilla("hud/air_bursting");
    private static final Identifier XP_BACKGROUND = vanilla("hud/experience_bar_background");
    private static final Identifier XP_PROGRESS = vanilla("hud/experience_bar_progress");
    private static final Identifier OFFHAND_LEFT = vanilla("hud/hotbar_offhand_left");

    private static Identifier vanilla(String path) {
        return Identifier.withDefaultNamespace(path);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
        // Overhaul path: when the real vanilla HUD is unlocked for spectators, it draws everything
        // (reading the driver via getCameraPlayer), so this reconstruction stays fully off to avoid
        // double-drawing. Flip SpectatorHudState.NATIVE_HUD to fall back here for A/B comparison.
        if (SpectatorHudState.NATIVE_HUD) return;
        SpectatorHudPayload p = SpectatorHudState.current();
        if (p == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.player.isSpectator()) return;

        Font font = mc.font;
        int sw = g.guiWidth();
        int sh = g.guiHeight();
        List<ItemStack> items = p.items();

        int left = sw / 2 - 91;

        // --- hotbar ---
        int barY = sh - 22;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, left, barY, 182, 22);
        int slotSel = p.selectedSlot();
        if (slotSel >= 0 && slotSel < 9) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR_SELECTION, left - 1 + slotSel * 20, barY - 1, 24, 23);
        }
        for (int i = 0; i < 9 && i < items.size(); i++) {
            int x = left + 3 + i * 20;
            int y = sh - 19;
            g.item(items.get(i), x, y);
            g.itemDecorations(font, items.get(i), x, y);
        }

        // --- offhand (left of the hotbar) ---
        ItemStack offhand = p.offhand();
        if (offhand != null && !offhand.isEmpty()) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, OFFHAND_LEFT, left - 29, barY - 1, 29, 24);
            g.item(offhand, left - 26, sh - 19);
            g.itemDecorations(font, offhand, left - 26, sh - 19);
        }

        // --- experience bar + level ---
        // This shares the vanilla "contextual bar" slot with the locator bar. To stay vanilla-like
        // we only draw the driver's XP bar when that slot isn't showing the locator bar — i.e. when
        // there are no other teams to locate, or the driver just picked up XP (a brief priority
        // window). Otherwise we leave the slot to the vanilla locator bar (see GuiContextualBarMixin).
        if (SpectatorHudState.showXpBar()) {
            int xpY = sh - 29;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, XP_BACKGROUND, left, xpY, 182, 5);
            int xpFill = (int) (p.xpProgress() * 183.0f);
            if (xpFill > 0) {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, XP_PROGRESS, 182, 5, 0, 0, left, xpY, xpFill, 5);
            }
            if (p.xpLevel() > 0) {
                String lvl = Integer.toString(p.xpLevel());
                int lx = sw / 2 - font.width(lvl) / 2;
                int ly = xpY - 7;
                g.text(font, lvl, lx + 1, ly, 0xFF000000);
                g.text(font, lvl, lx - 1, ly, 0xFF000000);
                g.text(font, lvl, lx, ly + 1, 0xFF000000);
                g.text(font, lvl, lx, ly - 1, 0xFF000000);
                g.text(font, lvl, lx, ly, 0xFF80FF20);
            }
        }

        // --- health (hearts) ---
        int baseY = sh - 39;
        int health = (int) Math.ceil(p.health());
        int maxHealth = Math.max(health, Math.round(p.maxHealth()));
        int absorb = Math.round(p.absorption());
        // Pick the heart tint from the driver's status (vanilla priority: poison > wither > frozen).
        Identifier heartFull = HEART_FULL, heartHalf = HEART_HALF;
        if (p.poison()) { heartFull = HEART_POISON_FULL; heartHalf = HEART_POISON_HALF; }
        else if (p.wither()) { heartFull = HEART_WITHER_FULL; heartHalf = HEART_WITHER_HALF; }
        else if (p.frozen()) { heartFull = HEART_FROZEN_FULL; heartHalf = HEART_FROZEN_HALF; }
        int containers = Math.max(1, (int) Math.ceil(maxHealth / 2.0));
        for (int i = 0; i < containers; i++) {
            int x = left + (i % 10) * 8;
            int y = baseY - (i / 10) * 10;
            sprite(g, HEART_CONTAINER, x, y);
            int hp = health - i * 2;
            if (hp >= 2) sprite(g, heartFull, x, y);
            else if (hp == 1) sprite(g, heartHalf, x, y);
        }
        int absContainers = (int) Math.ceil(absorb / 2.0);
        for (int i = 0; i < absContainers; i++) {
            int idx = containers + i;
            int x = left + (idx % 10) * 8;
            int y = baseY - (idx / 10) * 10;
            sprite(g, HEART_CONTAINER, x, y); // border behind the absorption heart (vanilla draws this too)
            int a = absorb - i * 2;
            if (a >= 2) sprite(g, ABSORB_FULL, x, y);
            else if (a == 1) sprite(g, ABSORB_HALF, x, y);
        }

        // --- hunger (right side, filled right-to-left) ---
        // When the driver rides a mount with health (horse, etc.) vanilla draws the mount's
        // health bar here (it reads the camera entity, which is the driver), so we must NOT
        // also draw hunger — matching vanilla, where mount health replaces the hunger bar.
        int right = sw / 2 + 91;
        boolean mountHealthShown = mc.getCameraEntity() != null
                && mc.getCameraEntity().getVehicle() instanceof LivingEntity v && v.showVehicleHealth();
        if (!mountHealthShown) {
            // The Hunger effect swaps in the "rotten" food sprites, like vanilla.
            Identifier foodEmpty = p.hunger() ? FOOD_HUNGER_EMPTY : FOOD_EMPTY;
            Identifier foodFull = p.hunger() ? FOOD_HUNGER_FULL : FOOD_FULL;
            Identifier foodHalf = p.hunger() ? FOOD_HUNGER_HALF : FOOD_HALF;
            int food = p.food();
            for (int i = 0; i < 10; i++) {
                int x = right - 9 - i * 8;
                sprite(g, foodEmpty, x, baseY);
                int f = food - i * 2;
                if (f >= 2) sprite(g, foodFull, x, baseY);
                else if (f == 1) sprite(g, foodHalf, x, baseY);
            }
        }

        // --- armor (above hearts) ---
        int armor = p.armor();
        if (armor > 0) {
            int armorY = baseY - 10;
            for (int i = 0; i < 10; i++) {
                int x = left + i * 8;
                int a = armor - i * 2;
                if (a >= 2) sprite(g, ARMOR_FULL, x, armorY);
                else if (a == 1) sprite(g, ARMOR_HALF, x, armorY);
                else sprite(g, ARMOR_EMPTY, x, armorY);
            }
        }

        // --- air bubbles (right side, only while losing air) ---
        int air = p.air();
        int maxAir = p.maxAir();
        if (maxAir > 0 && air < maxAir && air >= 0) {
            int bubbleY = baseY - 10;
            int full = (int) Math.ceil((double) (air - 2) * 10.0 / maxAir);
            int total = (int) Math.ceil((double) air * 10.0 / maxAir);
            for (int i = 0; i < 10; i++) {
                int x = right - 8 - i * 8;
                if (i < full) sprite(g, AIR_FULL, x, bubbleY);
                else if (i < total) sprite(g, AIR_BURSTING, x, bubbleY);
            }
        }
    }

    private static void sprite(GuiGraphicsExtractor g, Identifier id, int x, int y) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, id, x, y, 9, 9);
    }
}
