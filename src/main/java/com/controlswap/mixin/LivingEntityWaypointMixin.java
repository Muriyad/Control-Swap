package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Hides a team's shared-body locator waypoint from its own members.
 *
 * <p>A control-swap team is one shared, co-located body: the live driver transmits a locator
 * waypoint and the non-driving members are spectators (who don't transmit). Vanilla would draw
 * the driver's waypoint on the locator bar of his own teammates — right on top of them, since
 * they're co-located — which is meaningless. So when the source of a waypoint is a player on the
 * same running team as the receiver, we return no connection: the team sees nothing for its own
 * body, but every <em>other</em> team still shows up as a single waypoint (its driver).</p>
 *
 * <p>{@code LivingEntity.makeWaypointConnectionWith} is the per-receiver gate the server's
 * waypoint manager uses; returning {@link Optional#empty()} drops the connection entirely.</p>
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityWaypointMixin {

    @Inject(method = "makeWaypointConnectionWith", at = @At("HEAD"), cancellable = true)
    private void controlswap$hideOwnTeamWaypoint(ServerPlayer receiver,
            CallbackInfoReturnable<Optional<WaypointTransmitter.Connection>> cir) {
        if (!((Object) this instanceof ServerPlayer source)) return;
        GroupManager m = ControlSwapMod.manager();
        if (m != null && m.hidesWaypointFrom(source.getUUID(), receiver.getUUID())) {
            cir.setReturnValue(Optional.empty());
        }
    }
}
