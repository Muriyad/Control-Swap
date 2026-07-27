package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Block-selection outline per the BODY's gamemode for a Control Swap spectator — matching what the
 * driver's own client renders.
 *
 * <p>Vanilla's {@code GameRenderer.shouldRenderBlockOutline} keys its restricted-build logic off the
 * LOCAL player's {@code getPlayerMode()} — {@code SPECTATOR} on the viewer's client — so an adventure
 * body takes the wrong branch (the spectator "block has a container menu" check) instead of the
 * adventure item predicate the driver's client uses. (The outer {@code mayBuild} gate reads the camera
 * entity = the driver, but as an unsynced {@code RemotePlayer} field it's the default {@code true}, so
 * vanilla just returns {@code true} and draws the box regardless.) Net effect: a spectator always saw
 * the outline, even in adventure with an item that can't touch the block.
 *
 * <p>Re-decide it here, keyed on the driver's real gamemode ({@link SpectatorHudState#driverGameMode()}):
 * <ul>
 *   <li><b>survival / creative</b> — leave vanilla alone; it draws the box for the targeted block, which
 *       is right (those modes break/place freely and the driver sees it too);</li>
 *   <li><b>adventure</b> — show the box only when the body's held item can break or place on the block
 *       ({@code canBreakBlockInAdventureMode}/{@code canPlaceOnBlockInAdventureMode}) — exactly vanilla
 *       adventure. The local player's hotbar mirrors the body (shared inventory + mirrored selected
 *       slot), so its main-hand item is what the driver holds;</li>
 *   <li><b>spectator</b> — vanilla spectator: only blocks with an interactable menu (chests, …).</li>
 * </ul>
 * Scoped to {@link SpectatorHudState#spectating()}, so free spectators and non-spectators are untouched.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererBlockOutlineMixin {

    @Inject(method = "shouldRenderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void controlswap$outlinePerGamemode(CallbackInfoReturnable<Boolean> cir) {
        if (!SpectatorHudState.spectating()) return;
        GameType mode = SpectatorHudState.driverGameMode();
        // Survival/creative render the outline for the targeted block just like vanilla — leave them.
        if (mode != GameType.ADVENTURE && mode != GameType.SPECTATOR) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gui.hud.isHidden()) {
            cir.setReturnValue(false);
            return;
        }
        HitResult hit = mc.hitResult;
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
            cir.setReturnValue(false);
            return;
        }
        BlockPos pos = ((BlockHitResult) hit).getBlockPos();
        if (mode == GameType.SPECTATOR) {
            // Vanilla spectator: outline only on blocks that open a menu (chests, furnaces, …).
            cir.setReturnValue(mc.level.getBlockState(pos).getMenuProvider(mc.level, pos) != null);
            return;
        }
        // Adventure: outline only when the held item can break or place on this exact block.
        BlockInWorld block = new BlockInWorld(mc.level, pos, false);
        ItemStack held = mc.player.getMainHandItem();
        cir.setReturnValue(!held.isEmpty()
                && (held.canBreakBlockInAdventureMode(block) || held.canPlaceOnBlockInAdventureMode(block)));
    }
}
