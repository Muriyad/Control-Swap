package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Server-side tweaks to a participant's player-list (tab) entry plus shared respawn.
 *
 * <ul>
 *   <li><b>Shared respawn</b> — the team controls one body, so whichever member is driving when
 *       it dies should respawn at the same place. When any member's respawn point changes we copy
 *       it onto every teammate via {@link GroupManager#onRespawnConfigSet} (guarded against the
 *       re-entrant writes it triggers on the teammates).</li>
 *   <li><b>Tab list</b> — while a game runs, a participant's tab name is their real name tinted
 *       with the team color ({@code getTabListDisplayName}), and their tab sort key encodes the
 *       team color ({@code getTabListOrder}) so teams group together. Both work on vanilla
 *       clients; the modded client additionally makes each team fully contiguous
 *       (PlayerTabOverlayMixin).</li>
 * </ul>
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {

    @Inject(method = "setRespawnPosition", at = @At("TAIL"))
    private void controlswap$shareRespawn(CallbackInfo ci) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onRespawnConfigSet((ServerPlayer) (Object) this);
    }

    /**
     * An actual gamemode change (returns true). If it wasn't the mod's own rotation bookkeeping
     * and it landed on a running team's driver, it is the TEAM's gamemode now (adventure maps
     * putting the body in adventure/spectator, an admin /gamemode) — record it so later drivers
     * inherit it. See {@link GroupManager#onGameModeChange}.
     */
    @Inject(method = "setGameMode", at = @At("RETURN"))
    private void controlswap$gameModeChanged(GameType mode, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue()) return;
        GroupManager m = ControlSwapMod.manager();
        if (m != null) m.onGameModeChange((ServerPlayer) (Object) this, mode);
    }

    @Inject(method = "getTabListDisplayName", at = @At("HEAD"), cancellable = true)
    private void controlswap$tabName(CallbackInfoReturnable<Component> cir) {
        Group g = memberGroup();
        if (g != null) {
            ServerPlayer self = (ServerPlayer) (Object) this;
            cir.setReturnValue(self.getName().copy()
                    .withStyle(g.color == null ? ChatFormatting.WHITE : g.color));
        }
    }

    @Inject(method = "getTabListOrder", at = @At("HEAD"), cancellable = true)
    private void controlswap$tabOrder(CallbackInfoReturnable<Integer> cir) {
        Group g = memberGroup();
        if (g != null) {
            // Color id 0..15 -> 1..16, so participants sort by team color and never collide with
            // non-participants (whose default order stays 0). ChatFormatting's color constants are
            // declared BLACK..WHITE, so ordinal() gives the same 0..15 the removed getId() did.
            int id = g.color == null ? 0 : g.color.ordinal();
            cir.setReturnValue(id + 1);
        }
    }

    /** The team this player belongs to (regardless of whether a game is running), or null. */
    private Group memberGroup() {
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return null;
        return m.groupOf(((ServerPlayer) (Object) this).getUUID());
    }
}
