package com.controlswap.game;

import com.controlswap.ControlSwapMod;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Persists each team's shared body inventory (the 36 main slots + the equipment map) to a
 * compressed NBT file in the world folder, so the team keeps one continuous inventory across
 * a server restart. Team <em>definitions</em> and settings live in the JSON {@link ConfigStore};
 * the inventory needs real ItemStack serialization, which is why it gets its own NBT file.
 *
 * <p>Also persisted per team: the {@code running} flag, the remaining swap {@code timer}, and the
 * full non-inventory body state ({@link SharedBodyState} — health/food/xp/effects/cooldowns/ender
 * chest/position). A game that was running at shutdown is restored as <b>suspended</b>
 * ({@code Group.resuming}): it resumes the moment the first unbenched member logs on, who takes the
 * wheel with this exact body state and the timer that was remaining.</p>
 */
public final class BodyStore {
    private BodyStore() {}

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("controlswap_bodies.dat");
    }

    /** Write every team that currently has a shared inventory. Teams without one are omitted. */
    public static void save(MinecraftServer server, Map<String, Group> groups) {
        RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag root = new CompoundTag();
        CompoundTag teams = new CompoundTag();
        for (Group g : groups.values()) {
            if (g.bodyItems == null || g.bodyMap == null) continue;
            teams.put(g.name.toLowerCase(Locale.ROOT), encodeBody(ops, g));
        }
        root.put("teams", teams);
        try {
            NbtIo.writeCompressed(root, file(server));
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to save controlswap_bodies.dat", e);
        }
    }

    /** Populate {@code g.bodyItems}/{@code g.bodyMap} for any group with a saved inventory. */
    public static void load(MinecraftServer server, Map<String, Group> groups) {
        Path path = file(server);
        if (!Files.exists(path)) return;
        RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        try {
            CompoundTag root = NbtIo.readCompressed(path, net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            if (root == null) return;
            CompoundTag teams = root.getCompoundOrEmpty("teams");
            for (Group g : groups.values()) {
                String key = g.name.toLowerCase(Locale.ROOT);
                CompoundTag body = teams.getCompoundOrEmpty(key);
                if (!body.isEmpty()) decodeBody(ops, g, body);
            }
        } catch (Exception e) {
            ControlSwapMod.LOGGER.error("Failed to load controlswap_bodies.dat", e);
        }
    }

    private static CompoundTag encodeBody(RegistryOps<Tag> ops, Group g) {
        CompoundTag body = new CompoundTag();
        body.putInt("size", g.bodyItems.size());
        ListTag items = new ListTag();
        for (int i = 0; i < g.bodyItems.size(); i++) {
            ItemStack stack = g.bodyItems.get(i);
            if (stack.isEmpty()) continue;
            CompoundTag entry = new CompoundTag();
            entry.putInt("slot", i);
            entry.put("item", ItemStack.CODEC.encodeStart(ops, stack).getOrThrow());
            items.add(entry);
        }
        body.put("items", items);

        CompoundTag equip = new CompoundTag();
        for (Map.Entry<EquipmentSlot, ItemStack> e : g.bodyMap.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            equip.put(e.getKey().getSerializedName(), ItemStack.CODEC.encodeStart(ops, e.getValue()).getOrThrow());
        }
        body.put("equipment", equip);

        if (g.bodyEnder != null) {
            body.putInt("enderSize", g.bodyEnder.size());
            ListTag ender = new ListTag();
            for (int i = 0; i < g.bodyEnder.size(); i++) {
                ItemStack stack = g.bodyEnder.get(i);
                if (stack.isEmpty()) continue;
                CompoundTag entry = new CompoundTag();
                entry.putInt("slot", i);
                entry.put("item", ItemStack.CODEC.encodeStart(ops, stack).getOrThrow());
                ender.add(entry);
            }
            body.put("enderItems", ender);
        }

        // Live game state, so a running game survives a restart as a suspended one.
        body.putBoolean("running", g.running);
        body.putInt("timer", g.timer);
        if (g.pendingVehicleId != null) body.putString("vehicle", g.pendingVehicleId.toString());
        if (g.body.initialized) body.put("state", encodeState(ops, g.body));
        return body;
    }

    private static CompoundTag encodeState(RegistryOps<Tag> ops, SharedBodyState s) {
        CompoundTag t = new CompoundTag();
        t.putFloat("health", s.health);
        t.putInt("food", s.foodLevel);
        t.putFloat("saturation", s.saturation);
        t.putFloat("exhaustion", s.exhaustion);
        t.putInt("foodTickTimer", s.foodTickTimer);
        t.putInt("xpLevel", s.xpLevel);
        t.putFloat("xpProgress", s.xpProgress);
        t.putInt("totalXp", s.totalXp);
        t.putInt("selectedSlot", s.selectedSlot);
        t.putInt("air", s.air);
        t.putInt("fire", s.fireTicks);
        t.putInt("frozen", s.ticksFrozen);
        t.putFloat("fallDistance", s.fallDistance);
        t.putInt("attackTicker", s.attackStrengthTicker);
        t.putInt("swapTicker", s.itemSwapTicker);
        t.putString("pose", (s.pose == null ? Pose.STANDING : s.pose).name());
        t.putBoolean("fallFlying", s.fallFlying);
        t.putBoolean("swimming", s.swimming);
        if (s.dimension != null) t.putString("dimension", s.dimension.identifier().toString());
        t.putDouble("x", s.x);
        t.putDouble("y", s.y);
        t.putDouble("z", s.z);
        t.putFloat("yRot", s.yRot);
        t.putFloat("xRot", s.xRot);
        t.putDouble("vx", s.velocity.x);
        t.putDouble("vy", s.velocity.y);
        t.putDouble("vz", s.velocity.z);

        ListTag cooldowns = new ListTag();
        for (Map.Entry<Identifier, SharedBodyState.Cooldown> e : s.itemCooldowns.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", e.getKey().toString());
            entry.putInt("remaining", e.getValue().remaining());
            entry.putInt("total", e.getValue().total());
            cooldowns.add(entry);
        }
        t.put("cooldowns", cooldowns);

        ListTag effects = new ListTag();
        for (MobEffectInstance e : s.effects) {
            MobEffectInstance.CODEC.encodeStart(ops, e).result().ifPresent(effects::add);
        }
        t.put("effects", effects);
        return t;
    }

    private static void decodeBody(RegistryOps<Tag> ops, Group g, CompoundTag body) {
        int size = body.getIntOr("size", 36); // 36 = main inventory size; falls back if unwritten
        NonNullList<ItemStack> list = NonNullList.withSize(size, ItemStack.EMPTY);
        ListTag items = body.getListOrEmpty("items");
        for (int i = 0; i < items.size(); i++) {
            CompoundTag entry = items.getCompoundOrEmpty(i);
            int slot = entry.getIntOr("slot", -1);
            if (slot < 0 || slot >= size) continue;
            Tag itemTag = entry.get("item");
            if (itemTag == null) continue;
            ItemStack.CODEC.parse(ops, itemTag).result().ifPresent(s -> list.set(slot, s));
        }
        g.bodyItems = list;

        EnumMap<EquipmentSlot, ItemStack> map = new EnumMap<>(EquipmentSlot.class);
        CompoundTag equip = body.getCompoundOrEmpty("equipment");
        for (String slotName : equip.keySet()) {
            EquipmentSlot slot = EquipmentSlot.byName(slotName);
            if (slot == null) continue;
            Tag itemTag = equip.get(slotName);
            if (itemTag == null) continue;
            ItemStack.CODEC.parse(ops, itemTag).result().ifPresent(s -> map.put(slot, s));
        }
        g.bodyMap = map;

        // The shared ender chest. Absent for a team saved before ender sharing — it stays null until
        // the next start seeds one from the driver.
        if (body.contains("enderItems")) {
            g.bodyEnder = decodeEnder(ops, body.getListOrEmpty("enderItems"), body.getIntOr("enderSize", 27));
        }

        // A game that was running at shutdown comes back suspended: running, holding its remaining
        // timer, waiting for the first unbenched member to log on (GroupManager.resumeGame).
        if (body.getBooleanOr("running", false)) {
            g.running = true;
            g.resuming = true;
            // Who was driving isn't persisted, so the saved timer is sanity-checked against the
            // LONGEST turn anyone on the team can get; GroupManager.resumeGame then narrows it to the
            // period of whoever actually takes the wheel.
            int cap = g.maxPeriodTicks();
            int timer = body.getIntOr("timer", g.periodTicks);
            g.timer = (timer <= 0 || timer > cap) ? g.periodTicks : timer;
            String vehicle = body.getStringOr("vehicle", "");
            if (!vehicle.isEmpty()) {
                try {
                    g.pendingVehicleId = java.util.UUID.fromString(vehicle);
                } catch (IllegalArgumentException ignored) {
                }
            }
            CompoundTag state = body.getCompoundOrEmpty("state");
            if (!state.isEmpty()) decodeState(ops, g.body, state);
        }
    }

    private static NonNullList<ItemStack> decodeEnder(RegistryOps<Tag> ops, ListTag ender, int size) {
        int slots = size <= 0 ? 27 : size; // 27 = ender chest size
        NonNullList<ItemStack> list = NonNullList.withSize(slots, ItemStack.EMPTY);
        for (int i = 0; i < ender.size(); i++) {
            CompoundTag entry = ender.getCompoundOrEmpty(i);
            int slot = entry.getIntOr("slot", -1);
            if (slot < 0 || slot >= slots) continue;
            Tag itemTag = entry.get("item");
            if (itemTag == null) continue;
            ItemStack.CODEC.parse(ops, itemTag).result().ifPresent(s -> list.set(slot, s));
        }
        return list;
    }

    private static void decodeState(RegistryOps<Tag> ops, SharedBodyState s, CompoundTag t) {
        s.health = t.getFloatOr("health", 20f);
        s.foodLevel = t.getIntOr("food", 20);
        s.saturation = t.getFloatOr("saturation", 5f);
        s.exhaustion = t.getFloatOr("exhaustion", 0f);
        s.foodTickTimer = t.getIntOr("foodTickTimer", 0);
        s.xpLevel = t.getIntOr("xpLevel", 0);
        s.xpProgress = t.getFloatOr("xpProgress", 0f);
        s.totalXp = t.getIntOr("totalXp", 0);
        s.selectedSlot = t.getIntOr("selectedSlot", 0);
        s.air = t.getIntOr("air", 300);
        s.fireTicks = t.getIntOr("fire", 0);
        s.ticksFrozen = t.getIntOr("frozen", 0);
        s.fallDistance = t.getFloatOr("fallDistance", 0f);
        s.attackStrengthTicker = t.getIntOr("attackTicker", 100);
        s.itemSwapTicker = t.getIntOr("swapTicker", 100);
        try {
            s.pose = Pose.valueOf(t.getStringOr("pose", Pose.STANDING.name()));
        } catch (IllegalArgumentException e) {
            s.pose = Pose.STANDING;
        }
        s.fallFlying = t.getBooleanOr("fallFlying", false);
        s.swimming = t.getBooleanOr("swimming", false);
        Identifier dim = Identifier.tryParse(t.getStringOr("dimension", ""));
        s.dimension = dim == null ? null : ResourceKey.create(Registries.DIMENSION, dim);
        s.x = t.getDoubleOr("x", 0);
        s.y = t.getDoubleOr("y", 0);
        s.z = t.getDoubleOr("z", 0);
        s.yRot = t.getFloatOr("yRot", 0f);
        s.xRot = t.getFloatOr("xRot", 0f);
        s.velocity = new Vec3(t.getDoubleOr("vx", 0), t.getDoubleOr("vy", 0), t.getDoubleOr("vz", 0));

        s.itemCooldowns.clear();
        ListTag cooldowns = t.getListOrEmpty("cooldowns");
        for (int i = 0; i < cooldowns.size(); i++) {
            CompoundTag entry = cooldowns.getCompoundOrEmpty(i);
            Identifier id = Identifier.tryParse(entry.getStringOr("id", ""));
            int remaining = entry.getIntOr("remaining", 0);
            int total = entry.getIntOr("total", 0);
            if (id != null && remaining > 0 && total > 0) {
                s.itemCooldowns.put(id, new SharedBodyState.Cooldown(remaining, total));
            }
        }

        s.effects.clear();
        ListTag effects = t.getListOrEmpty("effects");
        for (int i = 0; i < effects.size(); i++) {
            MobEffectInstance.CODEC.parse(ops, effects.get(i)).result().ifPresent(s.effects::add);
        }
        s.initialized = true;
    }
}
