package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Team-as-player at the candidate-pool level: drop non-driver members of running teams from a
 * selector's gathered list BEFORE vanilla sorts/limits/randomises it. {@code sortAndLimit} is the
 * shared choke point for the multi-target paths ({@code @a}/{@code @e}/{@code @r}/{@code @p}/
 * {@code @e[limit=…]}, and {@code ScoreHolderArgument}'s {@code @}-forms → {@code /team … @a}); the
 * {@code @s}, name, and UUID paths never reach it, so a spectator is still targetable by their own
 * name (which collapses to the driver via the getter — see {@code EntityArgumentMixin}).
 *
 * <p>Why here and not the getter RETURN: random/limit is applied INSIDE {@code findPlayers}/{@code
 * findEntities}, so a 3-member team would otherwise be 3× as likely to be picked by {@code @r} before
 * the getter could collapse it. Filtering the pool first makes each team exactly one candidate.</p>
 */
@Mixin(EntitySelector.class)
public abstract class EntitySelectorMixin {

    @Inject(method = "sortAndLimit", at = @At("HEAD"))
    private void controlswap$excludeSpectators(Vec3 pos, List<? extends Entity> list,
            CallbackInfoReturnable<List<? extends Entity>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null && m.treatTeamAsPlayer()) list.removeIf(m::isNonDriverMember);
    }
}
