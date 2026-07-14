package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mutes the item-use "tick" effects (eating/drinking chew sound + particles) on the LOCAL player
 * while it's mirroring a Control Swap driver. We set the local player's use state every tick so the
 * first-person hand animates (ControlSwapClient#mirrorDriverToLocal), but that also makes its own
 * {@code updateUsingItem} fire {@code ItemStack.onUseTick} — and the driver entity, a normal remote
 * player, already plays those effects at the same spot, so the spectator heard the eating sound
 * doubled. Skipping the local player's copy leaves exactly one (the driver's). The dropped
 * {@code useItemRemaining} decrement doesn't matter: the mirror overwrites that value each tick.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityUseEffectMixin {

    @Inject(method = "updateUsingItem", at = @At("HEAD"), cancellable = true)
    private void controlswap$muteMirroredUseEffects(ItemStack stack, CallbackInfo ci) {
        if ((Object) this == Minecraft.getInstance().player && SpectatorHudState.spectating()) {
            ci.cancel();
        }
    }
}
