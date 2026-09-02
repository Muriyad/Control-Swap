package com.controlswap.game;

import com.controlswap.ControlSwapMod;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Persists group definitions and settings to a JSON file in the world folder.
 * Live game state (running flag, remaining timer, body state, shared inventory)
 * lives in {@link BodyStore}'s NBT file instead — a game running at shutdown is
 * restored suspended and resumes when the first member logs on. Who exactly was
 * driving is deliberately not persisted: the first member back takes the wheel.
 *
 * We use a plain JSON file rather than the SavedData API because that API's
 * serialization shape changes frequently between Minecraft versions. The swap
 * period (team-wide and per-member) and spectator-darkness toggle live here too
 * (26.1 removed the custom game-rule registration API we would otherwise have used).
 */
public class ConfigStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static class GroupData {
        public String name;
        public String color;
        // Per-team overrides. Boxed + nullable so configs written before these existed
        // fall back to the top-level defaults on load (migration).
        public Integer periodTicks;
        public Boolean spectatorBlindness;
        // Per-member turn lengths (UUID string -> ticks). Null/absent in older configs.
        public Map<String, Integer> memberPeriods = new LinkedHashMap<>();
        // The team's gamemode (what the driver plays in). Null in older configs -> SURVIVAL.
        public String gamemode;
        public List<String> order = new ArrayList<>();
        public List<String> benched = new ArrayList<>();
    }

    public static class SaveData {
        public int periodTicks = 600;
        public boolean spectatorBlindness = false;
        // Boxed so a config written before this key existed loads as the default (true) rather than false.
        public Boolean treatTeamAsPlayer;
        public List<GroupData> groups = new ArrayList<>();
        // UUID string → last-seen player name, so offline members still show real names.
        public Map<String, String> names = new LinkedHashMap<>();
    }

    /** In-memory result of a load: live Group objects plus settings. */
    public static class State {
        public final Map<String, Group> groups = new LinkedHashMap<>();
        public int periodTicks = 600;
        public boolean spectatorBlindness = false;
        public boolean treatTeamAsPlayer = true;
        public final Map<UUID, String> names = new LinkedHashMap<>();
    }

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("controlswap.json");
    }

    public static State load(MinecraftServer server) {
        State state = new State();
        Path path = file(server);
        if (!Files.exists(path)) return state;
        try {
            SaveData data = GSON.fromJson(Files.readString(path), SaveData.class);
            if (data == null) return state;
            state.periodTicks = data.periodTicks;
            state.spectatorBlindness = data.spectatorBlindness;
            state.treatTeamAsPlayer = data.treatTeamAsPlayer == null || data.treatTeamAsPlayer; // default on
            if (data.groups != null) {
                for (GroupData gd : data.groups) {
                    ChatFormatting c = gd.color == null ? ChatFormatting.WHITE : Group.colorByName(gd.color);
                    Group g = new Group(gd.name, c == null ? ChatFormatting.WHITE : c);
                    // Per-team settings fall back to the top-level defaults for older configs.
                    g.periodTicks = Math.max(20, gd.periodTicks != null ? gd.periodTicks : data.periodTicks);
                    g.spectatorBlindness = gd.spectatorBlindness != null ? gd.spectatorBlindness : data.spectatorBlindness;
                    if (gd.gamemode != null) {
                        try {
                            g.gamemode = GameType.valueOf(gd.gamemode.toUpperCase(Locale.ROOT));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    for (String s : gd.order) {
                        try {
                            g.order.add(UUID.fromString(s));
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                    if (gd.memberPeriods != null) {
                        for (Map.Entry<String, Integer> e : gd.memberPeriods.entrySet()) {
                            if (e.getValue() == null) continue;
                            try {
                                g.memberPeriods.put(UUID.fromString(e.getKey()), Math.max(20, e.getValue()));
                            } catch (IllegalArgumentException ignored) {
                            }
                        }
                    }
                    if (gd.benched != null) {
                        for (String s : gd.benched) {
                            try {
                                g.benched.add(UUID.fromString(s));
                            } catch (IllegalArgumentException ignored) {
                            }
                        }
                    }
                    state.groups.put(gd.name.toLowerCase(Locale.ROOT), g);
                }
            }
            if (data.names != null) {
                for (Map.Entry<String, String> e : data.names.entrySet()) {
                    try {
                        state.names.put(UUID.fromString(e.getKey()), e.getValue());
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to load controlswap.json", e);
        }
        return state;
    }

    public static void save(MinecraftServer server, Map<String, Group> groups, int periodTicks,
                            boolean blindness, boolean treatTeamAsPlayer, Map<UUID, String> nameCache) {
        SaveData data = new SaveData();
        data.periodTicks = periodTicks;
        data.spectatorBlindness = blindness;
        data.treatTeamAsPlayer = treatTeamAsPlayer;
        for (Group g : groups.values()) {
            GroupData gd = new GroupData();
            gd.name = g.name;
            gd.color = Group.colorName(g.color);
            gd.periodTicks = g.periodTicks;
            gd.spectatorBlindness = g.spectatorBlindness;
            gd.gamemode = g.gamemode.name().toLowerCase(Locale.ROOT);
            for (Map.Entry<UUID, Integer> e : g.memberPeriods.entrySet()) {
                gd.memberPeriods.put(e.getKey().toString(), e.getValue());
            }
            for (UUID u : g.order) gd.order.add(u.toString());
            for (UUID u : g.benched) gd.benched.add(u.toString());
            data.groups.add(gd);
        }
        if (nameCache != null) {
            for (Map.Entry<UUID, String> e : nameCache.entrySet()) data.names.put(e.getKey().toString(), e.getValue());
        }
        try {
            Files.writeString(file(server), GSON.toJson(data));
        } catch (IOException e) {
            ControlSwapMod.LOGGER.error("Failed to save controlswap.json", e);
        }
    }
}
