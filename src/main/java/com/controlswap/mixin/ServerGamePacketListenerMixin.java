package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.ChatNameContext;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import com.controlswap.gui.OrderGui;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The vanilla spectator menu's "teleport to player" sends a
 * {@link ServerboundTeleportToEntityPacket}. While a participant is a camera-locked
 * Control Swap spectator they must stay on the driver, so we drop that packet here.
 * This also covers modified clients that bypass the client-side menu suppression.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleTeleportToEntityPacket", at = @At("HEAD"), cancellable = true)
    private void controlswap$blockSpectatorTeleport(ServerboundTeleportToEntityPacket packet, CallbackInfo ci) {
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return;
        Group g = m.groupOf(player.getUUID());
        if (g != null && g.running && player.isSpectator()) {
            ci.cancel();
        }
    }

    /**
     * A swing packet from a driver feeds the spectator HUD's hand-cooldown replay: on the
     * driver's own client an air-miss swing resets the whole cooldown ({@code
     * Minecraft.startAttack}, MISS branch), and this packet is the only trace of it the server
     * gets. Anchored on the actual {@code swing} call so it only fires on the main thread
     * (handleAnimate's off-thread pass re-schedules before reaching it) and only for packets
     * that pass vanilla's validation. GroupManager rules out the swings that must NOT reset:
     * mining and the swing trailing a melee hit.
     */
    @Inject(method = "handleAnimate",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;swing(Lnet/minecraft/world/InteractionHand;)V"))
    private void controlswap$driverSwung(ServerboundSwingPacket packet, CallbackInfo ci) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onDriverSwing(player);
    }

    /**
     * The "X left the game" message uses {@code getDisplayName()}, which PlayerMixin rewrites
     * to the team name while a game runs. Join/leave notices should name the actual player, so
     * redirect to {@code getName()} (the real player name, which we don't override).
     */
    @Redirect(
            method = "removePlayerFromWorld",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;getDisplayName()Lnet/minecraft/network/chat/Component;"))
    private Component controlswap$leaveUsesRealName(ServerPlayer p) {
        return p.getName();
    }

    /**
     * Player chat binds its sender name from {@code player.getDisplayName()} (via
     * {@code ChatType.bind(CHAT, player)}), which PlayerMixin rewrites to the team name during a
     * game. Chat should stay per-player, so we flag the broadcast window and PlayerMixin leaves the
     * real (team-coloured) player name in place for its duration. Death/advancement messages are
     * built elsewhere and still read with the team name.
     */
    @Inject(method = "broadcastChatMessage", at = @At("HEAD"))
    private void controlswap$chatUsesRealName(PlayerChatMessage message, CallbackInfo ci) {
        ChatNameContext.begin();
    }

    @Inject(method = "broadcastChatMessage", at = @At("RETURN"))
    private void controlswap$chatNameDone(PlayerChatMessage message, CallbackInfo ci) {
        ChatNameContext.end();
    }

    /**
     * Control Swap spectators are in SPECTATOR mode, but vanilla {@code handleContainerClick} bails
     * out before {@code clicked()} for any spectator — so they can't use the {@code /controlswap order}
     * chest GUI. This redirects that single spectator check to report "not a spectator" only while the
     * open menu is our order GUI, letting their clicks through. Every other container is unaffected.
     */
    @Redirect(method = "handleContainerClick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
    private boolean controlswap$allowSpectatorOrderGui(ServerPlayer p) {
        if (p.containerMenu instanceof OrderGui.OrderMenu) return false;
        return p.isSpectator();
    }
}
