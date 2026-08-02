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
 * real ground speed. Everyone else — including the spectator's own local player and every
 * non-camera player — keeps vanilla behaviour.</p>
 *
 * <p>That speed comes from {@link SpectatorHudState#driverSpeed()}, measured between server
 * payloads, and NOT from the entity's own per-tick position delta as this once did. The delta
 * stopped being a usable clock once the body was written straight from the server
 * ({@code RemotePlayerBodyMixin}): it reads zero on a tick that received nothing and double on the
 * tick that catches up, which the bob amplitude — literally the delta — turned into a violent
 * shudder. Same quantity, sampled where the packets can't distort it.</p>
 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerBobMixin {

    @Inject(method = "updateBob", at = @At("HEAD"), cancellable = true)
    private void controlswap$driverViewBob(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        AbstractClientPlayer self = (AbstractClientPlayer) (Object) this;
        if (mc.player == null || self != mc.getCameraEntity() || !SpectatorHudState.spectating()) {
            return; // not the spectated driver — leave vanilla bob to run
        }

        float horiz = (float) SpectatorHudState.driverSpeed();
        // Phase advances with movement every tick regardless of ground state, matching vanilla's
        // LocalPlayer (addWalkedDistance(length(dx,dz) * 0.6)) — it's invisible while the
        // amplitude is 0, so landings resume smoothly.
        float step = horiz * 0.6f;
        // Amplitude only on the ground, not dying, not swimming — vanilla's exact updateBob
        // condition. So: no bob mid-air (fixes sprint-jump jitter) or while swimming (water), and
        // it scales with speed up to 0.1 (smaller when crawling). onGround/isSwimming are synced
        // entity state, reliable for the remote driver.
        float target = self.onGround() && !self.isDeadOrDying() && !self.isSwimming()
                ? Math.min(0.1f, horiz)
                : 0f;

        self.avatarState().addWalkDistance(step); // advance the bob phase
        self.avatarState().updateBob(target);     // ease the bob amplitude (vanilla's own smoothing)
        ci.cancel();
    }
}
