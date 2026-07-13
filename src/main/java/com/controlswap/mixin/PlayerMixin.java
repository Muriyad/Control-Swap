package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.ChatNameContext;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While a game is running, a participant's display name becomes their team name.
 * Because vanilla death messages and advancement broadcasts are both built from
 * {@code getDisplayName()}, this makes those messages read with the team name
 * instead of the player's name — with the normal vanilla wording/formatting.
 */
@Mixin(Player.class)
public abstract class PlayerMixin {

    /**
     * Right-click on an entity (feeding, shearing, leashing, …) — swings the arm on success
     * without a cooldown reset; flagged so the spectator HUD's swing filter ignores it.
     */
    @Inject(method = "interactOn", at = @At("HEAD"))
    private void controlswap$driverInteracted(CallbackInfoReturnable<net.minecraft.world.InteractionResult> cir) {
        if ((Object) this instanceof ServerPlayer sp) {
            GroupManager m = ControlSwapMod.manager();
            if (m != null) m.onDriverUse(sp);
        }
    }

    /**
     * A real melee attack landed — the one signal the spectator HUD's attack-cooldown replay
     * can't get from state alone, because the server-side ticker is also zeroed by plain swing
     * packets (mining). {@code onAttack} fires only from {@code Player.attack}, on both sides;
     * the server-side firing on a current driver restarts the replayed cooldown.
     */
    @Inject(method = "onAttack", at = @At("HEAD"))
    private void controlswap$driverAttacked(CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer sp) {
            GroupManager m = ControlSwapMod.manager();
            if (m != null) m.onDriverAttack(sp);
        }
    }

    @Inject(method = "getDisplayName", at = @At("HEAD"), cancellable = true)
    private void controlswap$teamDisplayName(CallbackInfoReturnable<Component> cir) {
        Player self = (Player) (Object) this;
        if (self.level().isClientSide()) return;
        // Chat is bound from getDisplayName() too, but chat should stay per-player — leave the real
        // name during the chat-broadcast window (death/advancement messages still get the team name).
        if (ChatNameContext.active()) return;
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return;
        Group g = m.groupOf(self.getUUID());
        if (g != null && g.running) {
            cir.setReturnValue(Component.literal(g.name)
                    .withStyle(g.color == null ? ChatFormatting.WHITE : g.color));
        }
    }
}
