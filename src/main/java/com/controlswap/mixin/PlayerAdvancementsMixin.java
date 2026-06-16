package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every team member shares one body (and one inventory), so inventory/recipe-style
 * advancements would fire for all of them at once and the announcement — which now reads
 * with the team name — would appear once per online member. We let only the current
 * driver earn (and therefore announce) advancements while a game is running.
 */
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementsMixin {
    @Shadow private ServerPlayer player;

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void controlswap$onlyDriverEarns(AdvancementHolder advancement, String criterion,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (player == null) return;
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return;
        Group g = m.groupOf(player.getUUID());
        if (g != null && g.running && !player.getUUID().equals(g.currentDriver())) {
            cir.setReturnValue(false);
        }
    }
}
