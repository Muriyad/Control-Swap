package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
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

    /**
     * Let a running spectator open an ender chest, the way vanilla already lets them open a regular
     * one. Vanilla's spectator branch of {@code useItemOn} answers a right-click with
     * {@code BlockState.getMenuProvider(level, pos)}, and an ender chest has none — its menu is
     * built from the <em>player's</em> own container, so {@code EnderChestBlockEntity} implements
     * only {@code LidBlockEntity}, never {@code MenuProvider}. That makes the ender chest the one
     * container a spectator can't look inside; for a Control Swap team, whose ender chest is the
     * shared body's, that is the one they most want to see.
     *
     * <p>Replicates {@code EnderChestBlock.useWithoutItem} minus its side effects: no
     * {@code OPEN_ENDERCHEST} stat and no {@code PiglinAi.angerNearbyPiglins}, because a spectator is
     * looking, not acting. Editing stays blocked — vanilla rejects container clicks from spectators
     * server-side, exactly as for the shared main inventory. Vanilla's own {@code startOpen}
     * spectator check keeps the lid shut and silent, so nothing ghost-opens for everyone else.</p>
     */
    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void controlswap$spectatorEnderChest(ServerPlayer p, Level level, ItemStack stack,
            InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m == null || !p.isSpectator() || !m.isNonDriverMember(p)) return;

        BlockPos pos = hit.getBlockPos();
        if (!(level.getBlockState(pos).getBlock() instanceof EnderChestBlock)) return;
        if (!(level.getBlockEntity(pos) instanceof EnderChestBlockEntity chest)) return;

        PlayerEnderChestContainer container = p.getEnderChestInventory();
        if (container == null) return;
        // Vanilla won't open a chest with a solid block on top; match that rather than bypass it.
        if (level.getBlockState(pos.above()).isRedstoneConductor(level, pos.above())) {
            cir.setReturnValue(InteractionResult.SUCCESS);
            return;
        }

        container.setActiveChest(chest); // menu's stillValid + close-on-walk-away read this
        // EnderChestBlock.CONTAINER_TITLE is private; this is the key it holds (verified in en_us.json).
        p.openMenu(new SimpleMenuProvider(
                (id, inv, opener) -> ChestMenu.threeRows(id, inv, container),
                Component.translatable("container.enderchest")));
        cir.setReturnValue(InteractionResult.SUCCESS);
    }
}
