package com.controlswap.client.mixin;

import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sorts the tab list primarily by the server-sent {@code tabListOrder} (which encodes the Control
 * Swap team color, see ServerPlayerMixin), so each team's members are fully contiguous and teams
 * appear in color order. Within a team, the driver (survival) comes before the spectating members,
 * then names sort case-insensitively. When no game is running every order is 0, so this collapses
 * to vanilla's "spectators last, then by name".
 *
 * <p>We re-sort the <em>returned list</em> at RETURN rather than redirecting the internal
 * {@code Stream.sorted(...)} call. Other clients (notably Lunar Client) redirect that exact call to
 * sort/hide NPCs; a competing {@code @Redirect} on it removes the call site and crashes their
 * injection at startup. Post-processing the result list coexists with them and still applies our
 * ordering on top.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {

    @Inject(method = "getPlayerInfos", at = @At("RETURN"), cancellable = true)
    private void controlswap$sortByTeam(CallbackInfoReturnable<List<PlayerInfo>> cir) {
        List<PlayerInfo> infos = cir.getReturnValue();
        if (infos == null || infos.size() < 2) return;
        List<PlayerInfo> sorted = new ArrayList<>(infos);
        sorted.sort(Comparator
                .comparingInt(PlayerInfo::getTabListOrder)
                .thenComparingInt((PlayerInfo p) -> p.getGameMode() == GameType.SPECTATOR ? 1 : 0)
                .thenComparing(p -> p.getProfile().name(), String.CASE_INSENSITIVE_ORDER));
        cir.setReturnValue(sorted);
    }
}
