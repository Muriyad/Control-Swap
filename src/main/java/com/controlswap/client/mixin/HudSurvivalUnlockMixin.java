package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PlayerRideableJumping;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Renders the real vanilla HUD for a Control Swap spectator, as the BODY's gamemode.
 *
 * <p>Vanilla's {@code Hud.extractHotbarAndDecorations}/{@code extractCrosshair} gate the
 * hotbar/health/food/armor/air/crosshair/XP behind render-time checks that read the LOCAL player's
 * gamemode — {@code getPlayerMode()} (→ the spectator menu instead of the item hotbar),
 * {@code canHurtPlayer()} (→ the health/food/armor rows) and {@code hasExperience()} (→ the XP bar).
 * The local player is a SPECTATOR, so vanilla would draw the spectator HUD. We instead answer these
 * as if the local player were in the DRIVER's gamemode ({@link SpectatorHudState#driverGameMode()}):
 * a survival/adventure body draws the full HUD, a creative body hides hearts/hunger/XP, and a
 * spectator body shows the (empty) spectator HUD — matching what the driver sees. Their source player
 * ({@code getCameraPlayer()}) is pointed at the LOCAL player — whose items/equipment ride on the team
 * body via the shared-inventory mixin and whose remaining stats we mirror each tick
 * ({@code ControlSwapClient#mirrorDriverToLocal}). Reading one consistent local player is also what
 * lets add-on HUD mods (AppleSkin, etc.) — which read {@code mc.player} — render for spectators and
 * agree with the bars. (The block-selection outline is handled separately in
 * {@code GameRendererBlockOutlineMixin} — vanilla can't gate it per-gamemode on its own.)</p>
 *
 * <p>Everything is scoped to those render methods and a no-op unless
 * {@link SpectatorHudState#spectating()}, so this only affects <em>rendering</em>, never the real
 * (still SPECTATOR) interaction/movement gamemode, and normal free spectators are untouched.</p>
 */
@Mixin(Hud.class)
public abstract class HudSurvivalUnlockMixin {

    @Redirect(method = "extractHotbarAndDecorations",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType controlswap$renderAsBody(MultiPlayerGameMode mode) {
        return SpectatorHudState.spectating() ? SpectatorHudState.driverGameMode() : mode.getPlayerMode();
    }

    @Redirect(method = "extractHotbarAndDecorations",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;canHurtPlayer()Z"))
    private boolean controlswap$showHealthRows(MultiPlayerGameMode mode) {
        // Health/food/armor rows follow the body's gamemode: shown for survival/adventure, hidden for
        // creative/spectator. (Vanilla canHurtPlayer() == localPlayerMode.isSurvival().)
        return SpectatorHudState.spectating() ? SpectatorHudState.driverGameMode().isSurvival() : mode.canHurtPlayer();
    }

    /**
     * Draw the crosshair for a Control Swap spectator. Vanilla's {@code extractCrosshair} skips the
     * crosshair in SPECTATOR mode (unless it's over an interactable), so flip that same gamemode
     * check to survival. The attack-strength indicator beneath it reads the local player's ticker,
     * which {@code ControlSwapClient#mirrorDriverToLocal} replays from the driver.
     */
    @Redirect(method = "extractCrosshair",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType controlswap$crosshairAsBody(MultiPlayerGameMode mode) {
        // As the body's gamemode: crosshair for survival/creative/adventure, none for a spectator body.
        return SpectatorHudState.spectating() ? SpectatorHudState.driverGameMode() : mode.getPlayerMode();
    }

    /**
     * Unlock the XP side of the contextual info bar (XP ↔ locator ↔ vehicle-jump slot). Vanilla
     * gates it on {@code hasExperience()} — {@code localPlayerMode.isSurvival()}, false for a
     * spectator — in both the state chooser ({@code nextContextualInfoState}) and the render pass
     * (which also draws the level number). With the local player's XP mirrored from the driver
     * (including the "prioritize XP for 100 ticks after a change" start tick), the bar then swaps
     * between XP and locator exactly like the driver's own screen.
     */
    @Redirect(method = {"extractHotbarAndDecorations", "nextContextualInfoState"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;hasExperience()Z"))
    private boolean controlswap$xpBarAsBody(MultiPlayerGameMode mode) {
        // XP bar follows the body's gamemode: survival/adventure only, hidden for creative/spectator.
        // (Vanilla hasExperience() == localPlayerMode.isSurvival().)
        return SpectatorHudState.spectating() ? SpectatorHudState.driverGameMode().isSurvival() : mode.hasExperience();
    }

    /**
     * Mount jump bar: the contextual-slot chooser and its prioritizer ask the LOCAL player for a
     * jumpable mount — a spectator rides nothing, so the bar never appeared. Answer with the
     * DRIVER's mount. The charge fill riding on {@code getJumpRidingScale()} is mirrored from the
     * payload (the server replays it off the driver's synced jump input), so the bar charges and
     * releases in step with the driver's screen.
     */
    @Redirect(method = {"nextContextualInfoState", "willPrioritizeJumpInfo"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;jumpableVehicle()Lnet/minecraft/world/entity/PlayerRideableJumping;"))
    private PlayerRideableJumping controlswap$jumpBarVehicle(LocalPlayer player) {
        return SpectatorHudState.spectating()
                ? SpectatorHudState.driverJumpableVehicle() : player.jumpableVehicle();
    }

    /**
     * Mount health bar: vanilla asks the camera player (redirected to the LOCAL player below) for
     * its vehicle, and a spectator rides nothing — so the driver's horse/strider hearts never
     * showed (and the food bar wasn't swapped out for them, unlike on the driver's screen). Answer
     * with the DRIVER's vehicle instead: it's a tracked entity on this client, and its health and
     * max-health ride on vanilla entity/attribute sync, so the hearts are live.
     */
    @Inject(method = "getPlayerVehicleWithHealth", at = @At("HEAD"), cancellable = true)
    private void controlswap$mountHealthFromDriver(CallbackInfoReturnable<LivingEntity> cir) {
        Minecraft mc = Minecraft.getInstance();
        if (SpectatorHudState.spectating()
                && mc.getCameraEntity() instanceof Player driver && driver != mc.player) {
            cir.setReturnValue(driver.getVehicle() instanceof LivingEntity mount ? mount : null);
        }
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
        if (SpectatorHudState.spectating()) {
            cir.setReturnValue(Minecraft.getInstance().player);
        }
    }
}
