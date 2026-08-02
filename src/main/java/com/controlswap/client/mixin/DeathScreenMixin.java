package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DeathScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Keeps the Respawn button locked on the death screen a Control Swap <em>spectator</em> is shown.
 *
 * <p>When the body dies, its team's turn is held until the driver clicks through their own respawn
 * screen ({@code GroupManager.tick}), and the spectators — who are looking through that body's eyes —
 * used to just sit staring at a corpse with no indication of what had happened. So
 * {@code ControlSwapClient} opens a real {@link DeathScreen} for them, carrying the same death message
 * (streamed on {@code DriverDeathPayload}), and closes it when the driver comes back.</p>
 *
 * <p>Respawning, though, is the driver's call: it is their body, and nothing a spectator clicks could
 * perform it. Rather than invent a disabled-looking widget, we reuse the state vanilla already puts
 * that button in for the first 20 ticks after any death — {@code init} builds the buttons inactive and
 * {@code tick} flips them on at {@code delayTicker == 20}. Re-asserting the inactive flag after every
 * such flip leaves the button greyed and unclickable for as long as the spectator is watching, with
 * exactly the look players already know.</p>
 *
 * <p>Only the respawn button is held down; {@code exitToTitleButton} is deliberately left alone so a
 * spectator is never trapped on the screen by a driver who wanders off (the death screen ignores
 * Escape).</p>
 */
@Mixin(DeathScreen.class)
public abstract class DeathScreenMixin {

    @Shadow @Final private List<Button> exitButtons;

    @Shadow private Button exitToTitleButton;

    @Inject(method = "setButtonsActive", at = @At("TAIL"))
    private void controlswap$keepRespawnLocked(boolean active, CallbackInfo ci) {
        if (!active || !SpectatorHudState.spectating()) return;
        for (Button b : exitButtons) {
            if (b != exitToTitleButton) b.active = false;
        }
    }
}
