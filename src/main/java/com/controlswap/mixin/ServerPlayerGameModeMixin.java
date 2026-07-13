package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feeds the driver's block-break actions (start / finish / abort) into the spectator HUD's
 * hand-cooldown replay — see {@link GroupManager#onDriverBlockAction}. Runs on the main
 * thread (vanilla funnels the validated packet here).
 */
@Mixin(ServerPlayerGameMode.class)
public abstract class ServerPlayerGameModeMixin {

    @Shadow @Final protected ServerPlayer player;

    @Inject(method = "handleBlockBreakAction", at = @At("HEAD"))
    private void controlswap$driverBlockAction(BlockPos pos, ServerboundPlayerActionPacket.Action action,
            Direction face, int maxBuildHeight, int sequence, CallbackInfo ci) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onDriverBlockAction(player, action);
    }

    /**
     * Right-click item uses (on a block: stripping, tilling, pathing, placing; or in the air:
     * throwing) swing the arm on success without any cooldown reset — flag them so the swing
     * filter doesn't misread the swing as an air-miss attack.
     */
    @Inject(method = {"useItemOn", "useItem"}, at = @At("HEAD"))
    private void controlswap$driverUsedItem(CallbackInfoReturnable<net.minecraft.world.InteractionResult> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onDriverUse(player);
    }
}
