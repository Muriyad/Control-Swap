package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import net.minecraft.network.chat.Component;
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
}
