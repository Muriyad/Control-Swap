package com.controlswap.game;

import com.controlswap.mixin.CooldownInstanceAccessor;
import com.controlswap.mixin.FoodDataAccessor;
import com.controlswap.mixin.ItemCooldownsAccessor;
import com.controlswap.mixin.LivingEntityTickerAccessor;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The persistent state of one shared character. We capture this off whoever is
 * currently driving and re-apply it onto the next driver, so it looks like one
 * continuous body even though the underlying player entity rotates.
 */
public class SharedBodyState {
    public boolean initialized = false;

    // NOTE: the main inventory + equipment are NOT carried here anymore. They live in
    // the team's shared body storage (Group.bodyItems / Group.bodyMap) so spectators can
    // view the driver's inventory live. Only the ender chest and the non-inventory body
    // state below are snapshotted across a swap.
    public ItemStack[] enderChest = new ItemStack[0];

    public float health = 20f;
    public int foodLevel = 20;
    public float saturation = 5f;
    // Exhaustion (built up by sprinting/jumping/attacking; drains saturation then food) and the
    // once-a-second regen/starve tick timer — carried so hunger stays continuous across a handoff.
    public float exhaustion = 0f;
    public int foodTickTimer = 0;

    // Active item cooldowns (ender pearl, shield, chorus fruit, …). The cooldown belongs to the
    // shared body, so a swap right after using one can't dodge it. We keep the original total, not
    // just the remaining, so the next driver's cooldown resumes partway through its sweep instead
    // of restarting full (getCooldownPercent divides by endTime - startTime).
    public record Cooldown(int remaining, int total) {}
    public final Map<Identifier, Cooldown> itemCooldowns = new LinkedHashMap<>();

    public int xpLevel = 0;
    public float xpProgress = 0f;
    public int totalXp = 0;

    // The hotbar slot the driver had selected, carried so the next driver wields the same thing.
    public int selectedSlot = 0;

    public final List<MobEffectInstance> effects = new ArrayList<>();

    public int air = 300;
    public int fireTicks = 0;
    public int ticksFrozen = 0; // powder-snow freeze progress, so a swap doesn't reset the timer
    public float fallDistance = 0f;

    // The body's hand-cooldown tickers, carried so a swap right after an attack (or item
    // switch) can't be used to skip the cooldown — the next driver's attacks are damage-scaled
    // by the same timers the previous driver left behind.
    public int attackStrengthTicker = 100;
    public int itemSwapTicker = 100;

    // Movement / pose state so a swap mid-action looks continuous.
    public Pose pose = Pose.STANDING;
    public boolean fallFlying = false; // elytra gliding
    public boolean swimming = false;
    public boolean sneaking = false;
    // Creative/spectator free-flight state, carried so a swap keeps the body flying (or not) exactly
    // as it was — see applyTo for why this must be re-asserted after the gamemode change.
    public boolean flying = false;

    public ResourceKey<Level> dimension;
    public double x, y, z;
    public float yRot, xRot;
    public Vec3 velocity = Vec3.ZERO;

    public void captureFrom(ServerPlayer p) {
        var ec = p.getEnderChestInventory();
        enderChest = new ItemStack[ec.getContainerSize()];
        for (int i = 0; i < ec.getContainerSize(); i++) enderChest[i] = ec.getItem(i).copy();

        health = p.getHealth();
        FoodData food = p.getFoodData();
        foodLevel = food.getFoodLevel();
        saturation = food.getSaturationLevel();
        exhaustion = ((FoodDataAccessor) food).controlswap$getExhaustion();
        foodTickTimer = ((FoodDataAccessor) food).controlswap$getTickTimer();

        captureCooldowns(p);

        xpLevel = p.experienceLevel;
        xpProgress = p.experienceProgress;
        totalXp = p.totalExperience;

        selectedSlot = p.getInventory().getSelectedSlot();

        effects.clear();
        for (MobEffectInstance e : p.getActiveEffects()) effects.add(new MobEffectInstance(e));

        air = p.getAirSupply();
        fireTicks = p.getRemainingFireTicks();
        ticksFrozen = p.getTicksFrozen();
        fallDistance = (float) p.fallDistance;

        LivingEntityTickerAccessor tickers = (LivingEntityTickerAccessor) p;
        attackStrengthTicker = tickers.controlswap$getAttackStrengthTicker();
        itemSwapTicker = tickers.controlswap$getItemSwapTicker();

        pose = p.getPose();
        fallFlying = p.isFallFlying();
        swimming = p.isSwimming();
        sneaking = p.isShiftKeyDown();
        flying = p.getAbilities().flying;

        dimension = p.level().dimension();
        x = p.getX();
        y = p.getY();
        z = p.getZ();
        yRot = p.getYRot();
        xRot = p.getXRot();
        velocity = p.getDeltaMovement();

        initialized = true;
    }

    public void applyTo(ServerPlayer p, MinecraftServer server) {
        applyTo(p, server, true);
    }

    /**
     * @param teleport when false, the body's position is NOT applied — used when the new
     *                 driver is about to mount the body's vehicle, which positions them.
     */
    public void applyTo(ServerPlayer p, MinecraftServer server, boolean teleport) {
        // Position / dimension first so everything else lands in the right place.
        if (teleport) {
            ServerLevel target = dimension != null ? server.getLevel(dimension) : p.level();
            if (target == null) target = p.level();
            p.teleportTo(target, x, y, z, Set.<Relative>of(), yRot, xRot, false);
        }

        var ec = p.getEnderChestInventory();
        for (int i = 0; i < ec.getContainerSize(); i++) {
            ec.setItem(i, (i < enderChest.length && enderChest[i] != null) ? enderChest[i].copy() : ItemStack.EMPTY);
        }

        p.setHealth(health);
        FoodData food = p.getFoodData();
        food.setFoodLevel(foodLevel);
        food.setSaturation(saturation);
        ((FoodDataAccessor) food).controlswap$setExhaustion(exhaustion);
        ((FoodDataAccessor) food).controlswap$setTickTimer(foodTickTimer);

        applyCooldowns(p);

        // Set the fields, then nudge the client XP bar (ServerPlayer resyncs when totalExperience changes).
        p.experienceLevel = xpLevel;
        p.experienceProgress = xpProgress;
        p.totalExperience = totalXp;
        p.setExperienceLevels(xpLevel);

        // Carry the held hotbar slot so the handoff keeps the same item in hand. The slot is
        // client-authoritative, so we must also tell the new driver's client to switch — without
        // this the server holds the right slot but the player visually keeps their old one.
        if (selectedSlot >= 0 && selectedSlot < Inventory.getSelectionSize()) {
            p.getInventory().setSelectedSlot(selectedSlot);
            p.connection.send(new ClientboundSetHeldSlotPacket(selectedSlot));
        }

        p.removeAllEffects();
        for (MobEffectInstance e : effects) p.addEffect(new MobEffectInstance(e));

        p.setAirSupply(air);
        p.setRemainingFireTicks(fireTicks);
        p.setTicksFrozen(ticksFrozen);
        p.fallDistance = fallDistance;

        LivingEntityTickerAccessor tickers = (LivingEntityTickerAccessor) p;
        tickers.controlswap$setAttackStrengthTicker(attackStrengthTicker);
        tickers.controlswap$setItemSwapTicker(itemSwapTicker);

        p.setDeltaMovement(velocity);
        p.hurtMarked = true;

        // Carry the movement/pose state so a swap mid-glide/swim/crawl is seamless. Sprinting is
        // deliberately NOT carried: it's a client-authoritative input flag, so forcing the server
        // flag true on a new driver whose client isn't sprinting leaves it stuck on (the client
        // never sends a "stop", since from its view it never started) — spectators then keep seeing
        // sprint particles and the body gets the sprint speed boost. The new driver's client asserts
        // its own sprint state within a tick.
        p.setShiftKeyDown(sneaking);
        p.setSwimming(swimming);
        if (fallFlying) p.startFallFlying(); else p.stopFallFlying();
        if (pose != null) p.setPose(pose);

        // Carry the body's free-flight state. A swap runs the incoming driver through
        // GameType.updatePlayerAbilities for the team's gamemode, and CREATIVE deliberately leaves
        // `flying` untouched — so an incoming driver who was just a SPECTATOR (forced flying=true)
        // would keep floating even when the body wasn't flying. Re-assert the captured value:
        // survival/adventure can't fly (mayfly=false → false), a spectator driver stays flying, and a
        // creative driver flies iff the body was. onUpdateAbilities syncs it to their client.
        Abilities ab = p.getAbilities();
        ab.flying = ab.mayfly && (flying || p.isSpectator());
        p.onUpdateAbilities();

        p.getInventory().setChanged();
    }

    /** Snapshot the player's live item cooldowns, keeping each one's remaining ticks and original total. */
    @SuppressWarnings("unchecked")
    private void captureCooldowns(ServerPlayer p) {
        itemCooldowns.clear();
        ItemCooldownsAccessor cd = (ItemCooldownsAccessor) p.getCooldowns();
        int now = cd.controlswap$tickCount();
        Map<Identifier, Object> map = (Map<Identifier, Object>) cd.controlswap$cooldowns();
        for (Map.Entry<Identifier, Object> e : map.entrySet()) {
            CooldownInstanceAccessor inst = (CooldownInstanceAccessor) e.getValue();
            int remaining = inst.controlswap$endTime() - now;
            int total = inst.controlswap$endTime() - inst.controlswap$startTime();
            if (remaining > 0 && total > 0) itemCooldowns.put(e.getKey(), new Cooldown(remaining, total));
        }
    }

    /**
     * Clear the player's cooldowns and re-apply the body's snapshot, preserving each cooldown's
     * ORIGINAL total (not just the remaining) so its sweep resumes partway instead of restarting
     * full. addCooldown always stores {@code (tickCount, tickCount + duration)}, so we briefly shift
     * tickCount back by the already-elapsed portion around the call: with duration = total, the
     * stored window becomes {@code (now - elapsed, now + remaining)} — right total, right remaining.
     * (ServerItemCooldowns still syncs a vanilla cooldown packet to the new driver's own client;
     * BodyCooldownsPayload corrects that client's sweep next tick.)
     */
    @SuppressWarnings("unchecked")
    private void applyCooldowns(ServerPlayer p) {
        ItemCooldowns cd = p.getCooldowns();
        ItemCooldownsAccessor acc = (ItemCooldownsAccessor) cd;
        Map<Identifier, Object> map = (Map<Identifier, Object>) acc.controlswap$cooldowns();
        for (Identifier id : new ArrayList<>(map.keySet())) cd.removeCooldown(id);
        for (Map.Entry<Identifier, Cooldown> e : itemCooldowns.entrySet()) {
            int remaining = e.getValue().remaining();
            int total = e.getValue().total();
            int elapsed = Math.max(0, total - remaining);
            int now = acc.controlswap$tickCount();
            acc.controlswap$setTickCount(now - elapsed);
            cd.addCooldown(e.getKey(), total);
            acc.controlswap$setTickCount(now);
        }
    }
}
