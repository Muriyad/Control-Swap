package com.controlswap.client.mixin;

import com.controlswap.client.SpectatorHudState;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Gives Control Swap spectators a real blindness-style fog: you can see what's close but the
 * world fades to black a few blocks out. The vanilla blindness fog reads the camera entity
 * (here the driver, who isn't blind), so it never fires for the spectator. We instead rewrite
 * the computed fog after the fact whenever the local spectator's driver flagged blindness,
 * matching the distances vanilla's {@code BlindnessFogEnvironment} uses at full strength.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {

    @Inject(method = "setupFog", at = @At("RETURN"))
    private void controlswap$blindFog(Camera camera, int renderDistance, DeltaTracker delta,
                                      float partialTick, ClientLevel level,
                                      CallbackInfoReturnable<FogData> cir) {
        if (!SpectatorHudState.blindActive()) return;
        FogData data = cir.getReturnValue();
        float fog = 5.0f; // vanilla's fully-applied blindness fog distance
        data.environmentalStart = fog * 0.25f;
        data.environmentalEnd = fog;
        data.skyEnd = fog * 0.8f;
        data.cloudEnd = fog * 0.8f;
        data.color.set(0.0f, 0.0f, 0.0f, 1.0f); // black void beyond the fog
    }
}
