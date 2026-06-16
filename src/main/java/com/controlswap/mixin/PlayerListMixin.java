package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Two server-side tweaks on the player list:
 *
 * <ul>
 *   <li><b>Join/leave names</b> — the "X joined the game" / "...renamed" messages are built from
 *       {@code getDisplayName()}, which PlayerMixin rewrites to the team name while a game runs.
 *       Those notices should name the actual player, so redirect the calls to {@code getName()}
 *       (the real name, which we don't override). Both join variants in {@code placeNewPlayer}
 *       are covered.</li>
 *   <li><b>Driver disconnect</b> — when the live driver logs out while riding (boat/horse/…),
 *       vanilla {@code remove} saves their ridden vehicle onto their player data and deletes it
 *       from the world (the "boat disappears" behaviour). We hook the HEAD of {@code remove},
 *       before that branch, so the manager can dismount the driver and stash the vehicle for the
 *       next driver to inherit — leaving the boat in the world.</li>
 * </ul>
 */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {

    @Redirect(
            method = "placeNewPlayer",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerPlayer;getDisplayName()Lnet/minecraft/network/chat/Component;"))
    private Component controlswap$joinUsesRealName(ServerPlayer player) {
        return player.getName();
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private void controlswap$onDisconnect(ServerPlayer player, CallbackInfo ci) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onDriverDisconnect(player);
    }
}
