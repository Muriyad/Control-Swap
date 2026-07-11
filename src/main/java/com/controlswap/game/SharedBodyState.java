package com.controlswap.game;

import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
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

    // Movement / pose state so a swap mid-action looks continuous.
    public Pose pose = Pose.STANDING;
    public boolean fallFlying = false; // elytra gliding
    public boolean swimming = false;
    public boolean sneaking = false;

    public ResourceKey<Level> dimension;
    public double x, y, z;
    public float yRot, xRot;
    public Vec3 velocity = Vec3.ZERO;

    public void captureFrom(ServerPlayer p) {
        var ec = p.getEnderChestInventory();
        enderChest = new ItemStack[ec.getContainerSize()];
        for (int i = 0; i < ec.getContainerSize(); i++) enderChest[i] = ec.getItem(i).copy();

        health = p.getHealth();
        foodLevel = p.getFoodData().getFoodLevel();
        saturation = p.getFoodData().getSaturationLevel();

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

        pose = p.getPose();
        fallFlying = p.isFallFlying();
        swimming = p.isSwimming();
        sneaking = p.isShiftKeyDown();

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
        p.getFoodData().setFoodLevel(foodLevel);
        p.getFoodData().setSaturation(saturation);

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

        p.getInventory().setChanged();
    }
}
