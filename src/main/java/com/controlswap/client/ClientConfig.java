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
 * Per-player client settings, in {@code config/controlswap-client.json}.
 *
 * <p>These are deliberately CLIENT-side and not part of the server's {@code controlswap.json}: a
 * countdown beep is a personal accessibility/preference thing, so two players on the same team should
 * be able to disagree. The {@code /controlswap countdown} command exists for players without ModMenu
 * and works by asking this client to change the value (see {@code CountdownSettingPayload}) rather
 * than by keeping a second copy server-side — one source of truth.</p>
 */
@Environment(EnvType.CLIENT)
public final class ClientConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** The serialized shape. Boxed so a key missing from an older file keeps the default below. */
    private static class Data {
        Boolean swapOnCountdown;
        Boolean swapOffCountdown;
        Double volume;
    }

    private static boolean swapOnCountdown = true;
    private static boolean swapOffCountdown = true;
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
            if (d.swapOnCountdown != null) swapOnCountdown = d.swapOnCountdown;
            if (d.swapOffCountdown != null) swapOffCountdown = d.swapOffCountdown;
            if (d.volume != null) volume = Math.clamp(d.volume, 0.0, 1.0);
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to load controlswap-client.json", e);
        }
    }

    public static void save() {
        Data d = new Data();
        d.swapOnCountdown = swapOnCountdown;
        d.swapOffCountdown = swapOffCountdown;
        d.volume = volume;
        try {
            Path path = file();
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(d));
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to save controlswap-client.json", e);
        }
    }

    public static boolean swapOnCountdown() {
        return swapOnCountdown;
    }

    public static boolean swapOffCountdown() {
        return swapOffCountdown;
    }

    /** The "Control Swap" slider in the vanilla audio options, 0..1. */
    public static double volume() {
        return volume;
    }

    public static void setSwapOnCountdown(boolean value) {
        swapOnCountdown = value;
        save();
    }

    public static void setSwapOffCountdown(boolean value) {
        swapOffCountdown = value;
        save();
    }

    public static void setVolume(double value) {
        volume = Math.clamp(value, 0.0, 1.0);
        save();
    }

    private ClientConfig() {
    }
}
