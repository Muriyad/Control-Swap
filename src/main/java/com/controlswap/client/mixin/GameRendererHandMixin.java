package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Renders the driver's first-person hand + held item for a Control Swap spectator.
 *
 * <p>{@code GameRenderer.renderItemInHand} early-returns in SPECTATOR mode, so the hand never shows.
 * We answer that render-time gamemode check as the <b>body's</b> gamemode while spectating. The hand
 * renderer reads the <em>local</em> player's held items — which already point at the team body via the
 * shared-inventory mixin, so it draws the driver's actual item — and the driver's swing state is
 * mirrored onto the local player each tick ({@code ControlSwapClient#mirrorDriverToLocal}) so the arm
 * swings in step.</p>
 *
 * <p>Answering with the body's mode rather than a flat SURVIVAL is what keeps a <b>spectator body</b>
 * honest: when the driver themself is in spectator mode they see no hand and no offhand, and now
 * neither do the people watching them. It's the same rule {@code HudSurvivalUnlockMixin} and
 * {@code GameRendererBlockOutlineMixin} already follow — everything renders as the body's mode.</p>
 *
 * <p>Scoped to {@code renderItemInHand} and gated on {@link SpectatorHudState#spectating()}, so it
 * only affects rendering (the player stays a real spectator) and normal spectators are untouched.</p>
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererHandMixin {

    @Redirect(method = "renderItemInHand",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType controlswap$handAsBody(MultiPlayerGameMode mode) {
        return SpectatorHudState.spectating() ? SpectatorHudState.driverGameMode() : mode.getPlayerMode();
    }
}
