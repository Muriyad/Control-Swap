package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Makes advancements team-shared.
 *
 * <p>A team shares one body and one inventory, so without this an inventory/recipe-style
 * advancement would fire for every member, and after a swap the next driver — who never "earned" it
 * — would re-trigger and re-announce the same advancement. So:</p>
 * <ul>
 *   <li>While a game runs, only the current driver may earn an advancement criterion (others are
 *       cancelled at HEAD).</li>
 *   <li>Each criterion the driver earns is immediately mirrored onto every teammate
 *       ({@link GroupManager#shareAdvancementCriterion}), so the whole team's advancement progress
 *       stays in lockstep and nobody re-earns it after a swap.</li>
 *   <li>Those mirrored awards are flagged so they neither re-announce in chat nor recurse — leaving
 *       exactly one announcement (the driver's, which reads with the team name via PlayerMixin).</li>
 * </ul>
 */
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementsMixin {
    @Shadow private ServerPlayer player;

    // True on the current thread while we're copying a driver's advancement onto teammates. Their
    // award() calls observe this to skip the driver-only gate (HEAD), the chat announcement
    // (the display() redirect below), and the re-propagation (RETURN).
    private static final ThreadLocal<Boolean> PROPAGATING = ThreadLocal.withInitial(() -> false);

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void controlswap$onlyDriverEarns(AdvancementHolder advancement, String criterion,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (PROPAGATING.get()) return; // a mirrored award — always allowed
        if (player == null) return;
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return;
        Group g = m.groupOf(player.getUUID());
        if (g != null && g.running && !player.getUUID().equals(g.currentDriver())) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "award", at = @At("RETURN"))
    private void controlswap$shareWithTeam(AdvancementHolder advancement, String criterion,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (PROPAGATING.get()) return;       // don't re-propagate a mirrored award
        if (!cir.getReturnValueZ()) return;  // nothing actually changed
        if (player == null) return;
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return;
        Group g = m.groupOf(player.getUUID());
        if (g == null || !g.running) return;
        if (!player.getUUID().equals(g.currentDriver())) return; // only the driver's progress is shared
        PROPAGATING.set(true);
        try {
            m.shareAdvancementCriterion(g, player, advancement, criterion);
        } finally {
            PROPAGATING.set(false);
        }
    }

    /**
     * The chat announcement is built from {@code advancement.display().ifPresent(...)} inside
     * {@code award}. While mirroring onto teammates we return an empty display so that branch is
     * skipped — the advancement still completes silently for them (rewards/toast unaffected), and
     * only the driver's own award announces it once.
     */
    @Redirect(method = "award",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/advancements/Advancement;display()Ljava/util/Optional;"))
    private Optional<DisplayInfo> controlswap$silenceMirroredAnnouncement(Advancement advancement) {
        if (PROPAGATING.get()) return Optional.empty();
        return advancement.display();
    }
}
