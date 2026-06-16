package com.controlswap.client.mixin;

import com.controlswap.client.BossFacesState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * Draws each player's face immediately before their name on a Control Swap boss bar, giving
 * "{@code <face><driver>  ->  <face><next>  <time>s}". The server reserves two spaces before
 * each name (FACE_SLOT) and centres the text; we measure the prefix up to each name and draw
 * the face over its reserved gap. The server tells us which players via {@link BossFacesState};
 * we only touch bars whose id we recognise, so other boss bars render normally.
 */
@Mixin(net.minecraft.client.gui.components.BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin {

    private static final int FACE = 8;
    private static final int GAP = 4; // space between the face and the name

    @Inject(
            method = "extractBar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IILnet/minecraft/world/BossEvent;)V",
            at = @At("TAIL"))
    private void controlswap$drawFaces(GuiGraphicsExtractor g, int x, int y, BossEvent event, CallbackInfo ci) {
        BossFacesState.Faces faces = BossFacesState.get(event.getId());
        if (faces == null) return;

        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        String full = event.getName().getString();
        int nameX = g.guiWidth() / 2 - font.width(event.getName()) / 2; // left edge of the centred text
        int faceY = y - 9; // same baseline vanilla uses for the name text

        String driverName = resolveName(mc, faces.driver());
        int afterDriver = drawFaceBeforeName(g, mc, font, faces.driver(), driverName, full, 0, nameX, faceY);
        drawFaceBeforeName(g, mc, font, faces.next(), resolveName(mc, faces.next()), full, afterDriver, nameX, faceY);
    }

    /**
     * Draws {@code id}'s face flush to the left of {@code name}'s first occurrence at/after
     * {@code from}. Returns the index just past that name (so the next search skips it).
     */
    private static int drawFaceBeforeName(GuiGraphicsExtractor g, Minecraft mc, Font font, UUID id,
                                          String name, String full, int from, int nameX, int faceY) {
        if (name == null || name.isEmpty()) return from;
        int idx = full.indexOf(name, from);
        if (idx < 0) return from;
        int x = nameX + font.width(full.substring(0, idx)) - FACE - GAP; // face, then GAP, then name
        drawFace(g, mc, id, x, faceY);
        return idx + name.length();
    }

    private static String resolveName(Minecraft mc, UUID id) {
        if (id == null) return null;
        ClientPacketListener conn = mc.getConnection();
        PlayerInfo info = conn != null ? conn.getPlayerInfo(id) : null;
        return info != null ? info.getProfile().name() : null;
    }

    private static void drawFace(GuiGraphicsExtractor g, Minecraft mc, UUID id, int x, int y) {
        if (id == null) return;
        ClientPacketListener conn = mc.getConnection();
        PlayerInfo info = conn != null ? conn.getPlayerInfo(id) : null;
        PlayerSkin skin = info != null ? info.getSkin() : DefaultPlayerSkin.get(id);
        PlayerFaceExtractor.extractRenderState(g, skin, x, y, FACE);
    }
}
