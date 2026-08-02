package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Makes the first-person arm render for a Control Swap spectator, wearing the DRIVER's skin.
 *
 * <p>Two problems with the vanilla arm while spectating: the bare-hand arm is skipped entirely
 * because the local player is invisible (spectators always are), and every visual attribute —
 * skin texture, slim/wide arm model, sleeve visibility — is read from the local player, so even
 * when drawn it would wear the spectator's skin rather than the body they're watching. We redirect
 * the invisibility gate and the three skin reads in {@code renderPlayerArm} to the camera player
 * (the driver), so the spectator sees exactly the arm the driver sees — including honest
 * invisibility when the driver drank the potion.</p>
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {

    /** The player the first-person arm should represent: the driver while spectating, else self. */
    @Unique
    private static AbstractClientPlayer controlswap$armSource(AbstractClientPlayer self) {
        if (SpectatorHudState.spectating()
                && Minecraft.getInstance().getCameraEntity() instanceof AbstractClientPlayer driver) {
            return driver;
        }
        return self;
    }

    @Redirect(method = "submitArmWithItem",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/AbstractClientPlayer;isInvisible()Z"))
    private boolean controlswap$armInvisibility(AbstractClientPlayer player) {
        return controlswap$armSource(player).isInvisible();
    }

    /**
     * Pin the hand sway to zero while spectating. Vanilla sways the first-person hand by the gap
     * between the local player's per-frame view rotation and its smoothed {@code xBob}/{@code yBob}
     * trail — but a spectator's local rotation has multiple writers (the per-tick driver mirror, the
     * server's spectator-teleport packets, and the spectator's own mouse), none frame-smooth, so that
     * gap oscillated and the hand wandered across the screen as the driver turned. Returning the
     * smoothed value from the rotation reads makes the gap identically zero: the hand sits rigidly in
     * camera space.
     *
     * <p>This carries the whole load now — it is why the mouse can be left unblocked (so freelook
     * mods still receive their deltas) without the hand sliding around.</p>
     */
    @Redirect(method = "submitHandsWithItems",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;getViewXRot(F)F"))
    private float controlswap$pinSwayX(LocalPlayer player, float partialTick) {
        if (SpectatorHudState.spectating()) return Mth.lerp(partialTick, player.xBobO, player.xBob);
        return player.getViewXRot(partialTick);
    }

    @Redirect(method = "submitHandsWithItems",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;getViewYRot(F)F"))
    private float controlswap$pinSwayY(LocalPlayer player, float partialTick) {
        if (SpectatorHudState.spectating()) return Mth.lerp(partialTick, player.yBobO, player.yBob);
        return player.getViewYRot(partialTick);
    }

    /**
     * Dip the hands off the bottom of the screen while the driver rows a boat, as vanilla does for
     * the rower themselves.
     *
     * <p>{@code ItemInHandRenderer.tick} drives both hand heights toward 0 whenever
     * {@code LocalPlayer.isHandsBusy()} — a flag the driver's client sets in its own {@code rideTick}
     * from its movement keys while riding a boat. It is client-local and never synced, so a
     * spectator's local player reports false and the driver's item stayed held up mid-row. The server
     * reconstructs the same condition for the driver (it has both the vehicle and the synced input)
     * and streams it on the HUD payload; feeding it in here makes the hands drop and rise on exactly
     * the vanilla ramp, since only the input to vanilla's own animation changed.</p>
     */
    @Redirect(method = "tick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;isHandsBusy()Z"))
    private boolean controlswap$driverHandsBusy(LocalPlayer player) {
        if (SpectatorHudState.spectating()) return SpectatorHudState.driverHandsBusy();
        return player.isHandsBusy();
    }

    @Redirect(method = "renderPlayerArm",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;getPlayerRenderer(Lnet/minecraft/client/player/AbstractClientPlayer;)Lnet/minecraft/client/renderer/entity/player/AvatarRenderer;"))
    private AvatarRenderer<?> controlswap$armModel(EntityRenderDispatcher dispatcher, AbstractClientPlayer player) {
        return dispatcher.getPlayerRenderer(controlswap$armSource(player));
    }

    @Redirect(method = "renderPlayerArm",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/AbstractClientPlayer;getSkin()Lnet/minecraft/world/entity/player/PlayerSkin;"))
    private PlayerSkin controlswap$armSkin(AbstractClientPlayer player) {
        return controlswap$armSource(player).getSkin();
    }

    @Redirect(method = "renderPlayerArm",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/AbstractClientPlayer;isModelPartShown(Lnet/minecraft/world/entity/player/PlayerModelPart;)Z"))
    private boolean controlswap$armSleeve(AbstractClientPlayer player, PlayerModelPart part) {
        return controlswap$armSource(player).isModelPartShown(part);
    }
}
