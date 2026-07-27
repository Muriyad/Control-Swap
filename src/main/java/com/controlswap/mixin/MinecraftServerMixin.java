package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Piggyback the team body persistence on the server's own save. {@code saveEverything} is what
 * vanilla's periodic autosave, {@code /save-all}, and shutdown all funnel through, so hooking it
 * persists {@code controlswap_bodies.dat} on exactly the same cadence — no separate timer, and it's
 * covered by any manual save too. Vanilla never touches our custom file itself (the shared body is
 * not part of any player.dat — the save guard writes each player's own stash instead).
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {

    @Inject(method = "saveEverything", at = @At("HEAD"))
    private void controlswap$saveBodies(boolean suppressLog, boolean flush, boolean forced,
            CallbackInfoReturnable<Boolean> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onWorldSave();
    }
}
