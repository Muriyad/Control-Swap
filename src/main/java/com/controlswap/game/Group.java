package com.controlswap.game;

import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;

/** One team controlling one shared character. */
public class Group {
    public final String name;
    public ChatFormatting color;
    public final List<UUID> order = new ArrayList<>(); // rotation order; also the membership list
    public int currentIndex = 0;                        // index in 'order' of the current driver
    public int timer = 0;                               // ticks remaining until the next swap
    public boolean running = false;

    // Per-team settings (seeded from the manager defaults when the group is created).
    public int periodTicks = 600;                       // this team's turn length
    public boolean spectatorBlindness = false;          // this team's spectator-blindness toggle
    public final SharedBodyState body = new SharedBodyState();
    public final ServerBossEvent bossBar;

    // The team's single shared inventory, live for the duration of a running game.
    // Every member's inventory is pointed at these collections; the driver edits
    // them and spectators view them read-only. Null while the group is stopped.
    public NonNullList<ItemStack> bodyItems;
    public EnumMap<EquipmentSlot, ItemStack> bodyMap;

    // Entity id of the driver's vehicle as last broadcast to spectators (-1 = none). Lets us
    // re-seat spectators only when the driver mounts/dismounts, not every tick — re-seating a
    // horse-family mount each tick made the spectator camera's pitch snap (jitter). Runtime only.
    public transient int lastVehicleId = -1;

    // Vehicle the driver was riding when they logged out, captured at disconnect (PlayerListMixin)
    // before vanilla would delete it with the player. The next swap re-seats the new driver on it
    // so the body keeps the boat/horse instead of it vanishing. Cleared once consumed. Runtime only.
    public transient Entity pendingVehicle = null;

    public Group(String name, ChatFormatting color) {
        this.name = name;
        this.color = color;
        this.bossBar = new ServerBossEvent(UUID.randomUUID(), Component.literal(name), toBarColor(color), BossEvent.BossBarOverlay.PROGRESS);
    }

    public UUID currentDriver() {
        if (order.isEmpty()) return null;
        if (currentIndex >= order.size()) currentIndex = 0;
        return order.get(currentIndex);
    }

    public UUID nextDriver() {
        if (order.isEmpty()) return null;
        return order.get((currentIndex + 1) % order.size());
    }

    public static BossEvent.BossBarColor toBarColor(ChatFormatting f) {
        if (f == null) return BossEvent.BossBarColor.WHITE;
        return switch (f) {
            case RED, DARK_RED -> BossEvent.BossBarColor.RED;
            case BLUE, DARK_BLUE, AQUA, DARK_AQUA -> BossEvent.BossBarColor.BLUE;
            case GREEN, DARK_GREEN -> BossEvent.BossBarColor.GREEN;
            case YELLOW, GOLD -> BossEvent.BossBarColor.YELLOW;
            case LIGHT_PURPLE, DARK_PURPLE -> BossEvent.BossBarColor.PURPLE;
            case WHITE, GRAY, DARK_GRAY -> BossEvent.BossBarColor.WHITE;
            default -> BossEvent.BossBarColor.PINK;
        };
    }
}
