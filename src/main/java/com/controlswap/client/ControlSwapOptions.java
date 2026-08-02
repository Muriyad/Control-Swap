package com.controlswap.client;

import com.controlswap.ControlSwapMod;
import com.controlswap.net.SwapCountdownPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

/**
 * The three client settings as vanilla {@link OptionInstance}s, plus the countdown playback itself.
 *
 * <p>Built here rather than in the screens so the volume slider is one object shared by both places it
 * appears: appended to the vanilla audio options (SoundOptionsScreenMixin) and shown on the ModMenu
 * config screen.</p>
 */
@Environment(EnvType.CLIENT)
public final class ControlSwapOptions {

    /**
     * Played under {@code MASTER} rather than {@code UI} on purpose. {@code Options
     * .getFinalSoundSourceVolume} multiplies every other category BY master, so anything but MASTER
     * would put a second vanilla slider in series with ours; under MASTER the only two faders are the
     * master one and "Control Swap". (This is also why we don't add a real {@code SoundSource}: that
     * enum isn't a registry, and extending it is far more fragile than owning the multiply.)
     */
    private static final SoundSource SOURCE = SoundSource.MASTER;

    /**
     * Our own sound event ({@code assets/controlswap/sounds.json}), pointing at the vanilla note-block
     * pling file. Playing {@code block.note_block.pling} directly would put "Note Block Plays" in the
     * closed captions; an event with no {@code subtitle} key produces none at all —
     * {@code SubtitleOverlay.onPlaySound} returns immediately when the subtitle is null. Resolved
     * straight from sounds.json by the client's sound manager, so no registry entry is involved.
     */
    private static final Identifier DING =
            Identifier.fromNamespaceAndPath(ControlSwapMod.MOD_ID, "swap_ding");

    // Three level counts, then a higher one landing on the swap itself.
    private static final float PITCH_COUNT = 1.0f;
    private static final float PITCH_SWAP = 1.5f;

    public static void playCountdown(SwapCountdownPayload payload) {
        if (payload.swapOn() ? !ClientConfig.swapOnCountdown() : !ClientConfig.swapOffCountdown()) return;
        float volume = (float) ClientConfig.volume();
        if (volume <= 0.0f) return;

        float pitch = payload.secondsLeft() <= 0 ? PITCH_SWAP : PITCH_COUNT;
        // Replicates SimpleSoundInstance.forUI (non-attenuated, at the listener) but under MASTER.
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(
                DING, SOURCE, volume, pitch,
                SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE,
                0.0, 0.0, 0.0, true));
    }

    /** The "Control Swap" slider added to the vanilla audio options. */
    public static OptionInstance<Double> volume() {
        return new OptionInstance<>(
                "options.controlswap.volume",
                OptionInstance.noTooltip(),
                ControlSwapOptions::volumeLabel,
                OptionInstance.UnitDouble.INSTANCE,
                ClientConfig.volume(),
                ClientConfig::setVolume);
    }

    public static OptionInstance<Boolean> swapOnCountdown() {
        return OptionInstance.createBoolean("options.controlswap.swapOnCountdown",
                ClientConfig.swapOnCountdown(), ClientConfig::setSwapOnCountdown);
    }

    public static OptionInstance<Boolean> swapOffCountdown() {
        return OptionInstance.createBoolean("options.controlswap.swapOffCountdown",
                ClientConfig.swapOffCountdown(), ClientConfig::setSwapOffCountdown);
    }

    /**
     * Vanilla's volume-slider caption: "OFF" at zero, otherwise a percentage. Re-derived rather than
     * called through — {@code Options.percentValueLabel} is private, so only the key it formats is.
     *
     * <p>"options.percent_value" is {@code "%s: %s%%"} — it takes the CAPTION as well as the number and
     * is the whole label, not just the value half. Passing it only the number leaves a placeholder
     * unfilled, and the component then renders as its own raw format string.</p>
     */
    private static Component volumeLabel(Component caption, Double value) {
        return value <= 0.0
                ? Options.genericValueLabel(caption, CommonComponents.OPTION_OFF)
                : Component.translatable("options.percent_value", caption, (int) (value * 100.0));
    }

    private ControlSwapOptions() {
    }
}
