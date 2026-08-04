package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import com.controlswap.client.debug.ClientJitterDebug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Puts the spectated driver's body where the server says it is, at full rate.
 *
 * <p>Vanilla moves a remote player from {@code RemotePlayer.aiStep()} → {@code interpolate()},
 * easing over 3 steps toward a target the entity tracker only refreshes every 2 ticks
 * ({@code EntityTypes.PLAYER.updateInterval(2)}). For a mob across the field that is invisible; for
 * the entity that IS the spectator's camera it reads as soft, floaty movement. The exact position
 * rides the HUD payload every tick instead, so take it from there and skip the easing.</p>
 *
 * <p><b>Why HEAD of {@code tick()} and not the END_CLIENT_TICK mirror where everything else
 * lives.</b> {@code ClientLevel.tickNonPassenger} calls {@code setOldPosAndRot()} immediately
 * before {@code tick()}, so at this point {@code xo/yo/zo} hold last tick's applied position and
 * whatever we write becomes this tick's movement. That matters because the walk animations are
 * computed from that movement, inside this same tick — {@code calculateEntityAnimation} runs at the
 * end of {@code RemotePlayer.tick()}. Writing the position after the tick had finished (the
 * obvious place) left the entity's in-tick delta at exactly zero and stopped the arms and legs
 * dead. Rendering is unaffected either way: {@code Camera.alignWithEntity} lerps {@code xo} → the
 * live position with the frame's partial tick, and that runs long after the tick is over.</p>
 *
 * <p>The interpolation handler is stood down where we take over — otherwise it reads our write as
 * an entity-initiated delta, folds it into its own target behind a collision query, and keeps
 * writing a competing position. It re-arms itself the moment we stop, via the next tracker packet
 * through {@code moveOrInterpolateTo}.</p>
 *
 * <p>Display only, and only on a spectating teammate's client: this entity is a client-side ghost
 * that runs no authoritative physics, nothing here reaches the server, and the driver's own client
 * never receives the payload that feeds it.</p>
 */
@Mixin(RemotePlayer.class)
public abstract class RemotePlayerBodyMixin {

    @Inject(method = "tick", at = @At("HEAD"))
    private void controlswap$applyDriverBody(CallbackInfo ci) {
        RemotePlayer self = (RemotePlayer) (Object) this;
        Minecraft mc = Minecraft.getInstance();
        if (self != mc.getCameraEntity() || !SpectatorHudState.hasDriverView()
                || !SpectatorHudState.spectating()) {
            return;
        }
        // A passenger's position is derived from its vehicle every tick (rideTick ->
        // positionRider), so there is nothing here to drive — and the vehicle is still on the
        // 10 Hz tracker, so overriding the rider would only decouple it from the mount.
        if (self.isPassenger()) return;

        double x = SpectatorHudState.bodyX();
        double y = SpectatorHudState.bodyY();
        double z = SpectatorHudState.bodyZ();
        // Debug build: the entity's position at this point should still be exactly what we wrote a
        // tick ago (setOldPosAndRot has run, nothing else has). Any difference is another writer —
        // and whether the interpolation handler re-armed itself since the last cancel is worth
        // knowing on its own, so record that too. See ClientJitterDebug.
        ClientJitterDebug.onBodyWrite(self.getX(), self.getY(), self.getZ(), x, y, z,
                self.getInterpolation().hasActiveInterpolation());
        self.getInterpolation().cancel();
        self.setPos(x, y, z);
    }
}
