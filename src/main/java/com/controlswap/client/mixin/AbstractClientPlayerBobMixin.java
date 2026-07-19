package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Makes the spectator's locked camera bob with the driver's walk.
 *
 * <p>{@code GameRenderer.bobView} already reads the CAMERA entity (the driver) and honors the
 * spectator's own {@code bobView} option, so the render path cooperates. The problem is the source
 * data: the driver is a {@link net.minecraft.client.player.RemotePlayer}, which never runs
 * {@code move()}, so vanilla leaves BOTH halves of its view-bob frozen — the amplitude
 * ({@code ClientAvatarState.bob}, which {@code updateBob} keys off {@code onGround} + a ~0
 * {@code getDeltaMovement()}) and the phase ({@code walkDist}, only ever advanced by
 * {@code addWalkedDistance}, which isn't called for remote players). So the camera never sways.</p>
 *
 * <p>For the spectated driver only, we replace {@code updateBob} and drive both from the driver's
 * real per-tick position delta. Everyone else — including the spectator's own local player and
 * every non-camera player — keeps vanilla behaviour.</p>
 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerBobMixin {

    @Unique
    private Vec3 controlswap$bobPrevPos;

    @Inject(method = "updateBob", at = @At("HEAD"), cancellable = true)
    private void controlswap$driverViewBob(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        AbstractClientPlayer self = (AbstractClientPlayer) (Object) this;
        if (mc.player == null || self != mc.getCameraEntity() || !SpectatorHudState.spectating()) {
            controlswap$bobPrevPos = null; // not the spectated driver — leave vanilla bob to run
            return;
        }

        Vec3 pos = self.position();
        float step = 0f;
        float target = 0f;
        if (controlswap$bobPrevPos != null) {
            Vec3 d = pos.subtract(controlswap$bobPrevPos);
            double horiz = d.horizontalDistance();
            if (horiz < 1.0) { // ignore teleport / portal / swap position jumps
                // Phase advances with movement every tick regardless of ground state, matching
                // vanilla's LocalPlayer (addWalkedDistance(length(dx,dz) * 0.6)) — it's invisible
                // while the amplitude is 0, so landings resume smoothly.
                step = (float) (horiz * 0.6);
                // Amplitude only on the ground, not dying, not swimming — vanilla's exact updateBob
                // condition. So: no bob mid-air (fixes sprint-jump jitter) or while swimming (water),
                // and it scales with speed up to 0.1 (smaller when crawling). onGround/isSwimming are
                // synced entity state, reliable for the remote driver.
                if (self.onGround() && !self.isDeadOrDying() && !self.isSwimming()) {
                    target = (float) Math.min(0.1, horiz);
                }
            }
        }
        controlswap$bobPrevPos = pos;

        self.avatarState().addWalkDistance(step); // advance the bob phase
        self.avatarState().updateBob(target);     // ease the bob amplitude (vanilla's own smoothing)
        ci.cancel();
    }
}
