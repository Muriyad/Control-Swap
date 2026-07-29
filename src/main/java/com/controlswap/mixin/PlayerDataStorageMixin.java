package com.controlswap.mixin;

import com.controlswap.share.SharedEnder;
import com.controlswap.share.SharedInv;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While a player's inventory is pointed at a team's shared body, vanilla would
 * serialize the borrowed body items into that player's {@code player.dat} — duplicating
 * them across every team member on the next load. Around the save we temporarily put
 * each player's own stashed inventory back, so only their real items hit disk.
 */
@Mixin(PlayerDataStorage.class)
public abstract class PlayerDataStorageMixin {

    @Inject(method = "save", at = @At("HEAD"))
    private void controlswap$stashForSave(Player player, CallbackInfo ci) {
        ((SharedInv) player.getInventory()).controlswap$beginSaveGuard();
        ((SharedEnder) player.getEnderChestInventory()).controlswap$enderBeginSaveGuard();
    }

    @Inject(method = "save", at = @At("TAIL"))
    private void controlswap$restoreAfterSave(Player player, CallbackInfo ci) {
        ((SharedInv) player.getInventory()).controlswap$endSaveGuard();
        ((SharedEnder) player.getEnderChestInventory()).controlswap$enderEndSaveGuard();
    }
}
