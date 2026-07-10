package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Unlocks the real vanilla survival HUD for a Control Swap spectator (the overhaul path).
 *
 * <p>Vanilla's {@code Hud.extractHotbarAndDecorations} gates the survival hotbar/health/food/armor/
 * air branch behind two render-time checks: {@code gameMode.getPlayerMode() == SPECTATOR} (→ draws
 * the spectator menu instead of the item hotbar) and {@code gameMode.canHurtPlayer()} (→ draws the
 * health/food/armor rows). Both of those extraction methods already read {@code getCameraPlayer()},
 * which for a camera-locked spectator resolves to the driver — so the moment we take the survival
 * branch, every bar shows the driver's live values with no per-field mirroring. Add-on HUD mods that
 * hook these same vanilla methods (AppleSkin, etc.) then render for spectators too, which the old
 * reconstructed {@link com.controlswap.client.SpectatorHudElement} could never allow.</p>
 *
 * <p>Both redirects are scoped to {@code extractHotbarAndDecorations} and are no-ops unless
 * {@link SpectatorHudState#renderNativeHud()} — so this only affects <em>rendering</em>, never the
 * real (still SPECTATOR) interaction/movement gamemode, and normal free spectators are untouched.</p>
 */
@Mixin(Hud.class)
public abstract class HudSurvivalUnlockMixin {

    @Redirect(method = "extractHotbarAndDecorations",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType controlswap$renderAsBody(MultiPlayerGameMode mode) {
        return SpectatorHudState.renderNativeHud() ? GameType.SURVIVAL : mode.getPlayerMode();
    }

    @Redirect(method = "extractHotbarAndDecorations",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;canHurtPlayer()Z"))
    private boolean controlswap$showHealthRows(MultiPlayerGameMode mode) {
        return SpectatorHudState.renderNativeHud() || mode.canHurtPlayer();
    }

    /**
     * Point the HUD's source player at the local spectator instead of the camera entity.
     *
     * <p>Vanilla's hotbar/health/food/armor/air extraction all read {@code getCameraPlayer()}, which
     * for a camera-locked spectator is the driver — a <em>remote</em> player whose food, saturation,
     * selected slot and inventory are never synced to other clients (only health/air/equipment are).
     * That's why those bars stuck at defaults. The local player already carries the driver's items and
     * equipment (the shared-inventory mixin points them at the team body) and we mirror the remaining
     * stats onto it each tick ({@code ControlSwapClient#mirrorDriverToLocal}), so reading the local
     * player gives one consistent source — and it's the very object AppleSkin and other HUD add-ons
     * read, so they finally agree with the bars.</p>
     */
    @Inject(method = "getCameraPlayer", at = @At("HEAD"), cancellable = true)
    private void controlswap$hudReadsLocalPlayer(CallbackInfoReturnable<Player> cir) {
        if (SpectatorHudState.renderNativeHud()) {
            cir.setReturnValue(Minecraft.getInstance().player);
        }
    }
}
