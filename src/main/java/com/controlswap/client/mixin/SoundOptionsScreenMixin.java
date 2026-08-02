package com.controlswap.client.mixin;

import com.controlswap.client.ControlSwapOptions;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/**
 * Adds the "Control Swap" volume slider to the vanilla audio settings, beside the per-category ones.
 *
 * <p>Appends to {@code getAllSoundOptionsExceptMaster()} rather than touching {@code addOptions} or the
 * screen's {@code list} field: that array is handed straight to {@code list.addSmall(...)}, so one extra
 * element lands in the same two-column grid as Music/Blocks/Players with no layout code of our own.</p>
 *
 * <p>The slider is not backed by a {@link net.minecraft.sounds.SoundSource} — that's a plain enum, not a
 * registry — so it scales the sound's own volume instead. See {@code ControlSwapOptions}.</p>
 */
@Mixin(SoundOptionsScreen.class)
public abstract class SoundOptionsScreenMixin {

    @Inject(method = "getAllSoundOptionsExceptMaster", at = @At("RETURN"), cancellable = true)
    private void controlswap$addVolumeSlider(CallbackInfoReturnable<OptionInstance<?>[]> cir) {
        OptionInstance<?>[] vanilla = cir.getReturnValue();
        OptionInstance<?>[] all = Arrays.copyOf(vanilla, vanilla.length + 1);
        all[vanilla.length] = ControlSwapOptions.volume();
        cir.setReturnValue(all);
    }
}
