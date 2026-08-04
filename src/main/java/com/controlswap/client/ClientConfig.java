package com.controlswap.client;

import com.controlswap.ControlSwapMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Backing store for the "Control Swap" volume slider, in {@code config/controlswap-client.json}.
 *
 * <p>Client-side and not part of the server's {@code controlswap.json}: how loud the swap countdown is
 * (including silent) is a personal preference, so two players on the same team can disagree. It needs a
 * file of its own because the slider is not a real {@link net.minecraft.sounds.SoundSource} — that's a
 * plain enum rather than a registry — so vanilla's {@code options.txt} has nowhere to put it.</p>
 */
@Environment(EnvType.CLIENT)
public final class ClientConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** The serialized shape. Boxed so a key missing from an older file keeps the default below. */
    private static class Data {
        Double volume;
    }

    private static double volume = 1.0;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("controlswap-client.json");
    }

    public static void load() {
        Path path = file();
        if (!Files.exists(path)) return;
        try {
            Data d = GSON.fromJson(Files.readString(path), Data.class);
            if (d == null) return;
            if (d.volume != null) volume = Math.clamp(d.volume, 0.0, 1.0);
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to load controlswap-client.json", e);
        }
    }

    public static void save() {
        Data d = new Data();
        d.volume = volume;
        try {
            Path path = file();
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(d));
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to save controlswap-client.json", e);
        }
    }

    /** The "Control Swap" slider in the vanilla audio options, 0..1. Zero silences the countdown. */
    public static double volume() {
        return volume;
    }

    public static void setVolume(double value) {
        volume = Math.clamp(value, 0.0, 1.0);
        save();
    }

    private ClientConfig() {
    }
}
