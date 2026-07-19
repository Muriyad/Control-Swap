package com.controlswap.client;

import com.controlswap.client.mixin.LivingEntityUseAccessor;
import com.controlswap.client.mixin.LocalPlayerJumpAccessor;
import com.controlswap.mixin.LivingEntityTickerAccessor;
import com.controlswap.net.BodyCooldownsPayload;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.SpectatorHudPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

@Environment(EnvType.CLIENT)
public class ControlSwapClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SpectatorHudPayload.TYPE,
                (payload, context) -> context.client().execute(() -> SpectatorHudState.update(payload)));

        ClientPlayNetworking.registerGlobalReceiver(BossFacesPayload.TYPE,
                (payload, context) -> context.client().execute(() -> BossFacesState.update(payload)));

        // The shared body's item cooldowns (pearl/shield/chorus), streamed to every team member so
        // they render on the HUD hotbar with the right partial sweep — invisible to spectators and
        // wrong after a swap by vanilla means alone. See applyBodyCooldowns / ItemCooldownsClientMixin.
        ClientPlayNetworking.registerGlobalReceiver(BodyCooldownsPayload.TYPE,
                (payload, context) -> context.client().execute(() -> applyBodyCooldowns(context.client(), payload)));

        // (Spectator blindness is rendered as real distance fog via FogRendererMixin, gated on
        // the `blind` flag in the HUD payload — see SpectatorHudState.blindActive().)

        // The spectator sees the REAL vanilla HUD: the render-path mixins (HudSurvivalUnlockMixin,
        // GameRendererHandMixin) unlock the survival hotbar/health/food/armor/air/crosshair/hand for
        // a Control Swap spectator and point them at the LOCAL player, and add-ons (AppleSkin, …) read
        // the local player too. Items + equipment already ride on it via the shared-inventory mixin;
        // here we mirror the driver's remaining, non-synced stats (health, food, saturation,
        // absorption, air, selected slot, swing) onto it each tick so every reader agrees. Display-only:
        // client-side these never tick damage/starvation, and the server re-asserts the spectator's
        // real values on swap, so nothing leaks server-side.
        ClientTickEvents.END_CLIENT_TICK.register(ControlSwapClient::mirrorDriverToLocal);
    }

    private static boolean wasSpectating;

    // Local reconstruction of the driver's item-use progress for the first-person animation — see
    // the use-animation block in mirrorDriverToLocal for why the driver entity's own value can't be
    // trusted for consecutive eating.
    private static boolean csWasUsing;
    private static int csUseRemaining;
    private static int csUseLastCount;
    private static net.minecraft.world.InteractionHand csUseHand;
    private static ItemStack csUseLastItem = ItemStack.EMPTY;

    private static void mirrorDriverToLocal(net.minecraft.client.Minecraft mc) {
        LocalPlayer lp = mc.player;
        if (!SpectatorHudState.spectating()) {
            // Handoff cleanup: the use-state mirror below writes straight into the local
            // player's flag byte and use fields, and nothing server-side resets them when
            // spectating ends — without this a player taking over mid-bow-draw/mid-eat would
            // keep the first-person hand raised until they used an item themselves.
            if (wasSpectating && lp != null) {
                lp.getEntityData().set(LivingEntityUseAccessor.controlswap$livingFlags(), (byte) 0);
                LivingEntityUseAccessor use = (LivingEntityUseAccessor) lp;
                use.controlswap$setUseItem(ItemStack.EMPTY);
                use.controlswap$setUseItemRemaining(0);
            }
            wasSpectating = false;
            csWasUsing = false;
            csUseRemaining = 0;
            csUseLastCount = 0;
            csUseLastItem = ItemStack.EMPTY;
            return;
        }
        wasSpectating = true;
        SpectatorHudPayload p = SpectatorHudState.current();
        if (lp == null || p == null) return;

        // Prefer reading the driver ENTITY (the camera target) over the payload wherever the value
        // is vanilla-synced entity data: health, max health (attribute), absorption and air update
        // every tick on the client, while the payload only arrives every 3. That per-tick freshness
        // is what drives the HUD's own animations — the heart damage-blink and the air-bubble pop
        // sequence both key off tick-granular changes and stall on 3-tick jumps. The payload stays
        // as the fallback for the gaps when the driver entity isn't loaded (dimension change).
        Entity cam = mc.getCameraEntity();
        Player driver = cam instanceof Player d && d != lp ? d : null;

        // Max health first (attribute) so the hearts show the right container count, then current
        // health. Clamp health above 0 so we never trip the client's death/dying handling on the
        // local player — the driver being at 0 is a fleeting pre-swap/respawn state anyway.
        float maxHealth = driver != null ? driver.getMaxHealth() : p.maxHealth();
        AttributeInstance maxHp = lp.getAttribute(Attributes.MAX_HEALTH);
        if (maxHp != null && maxHealth > 0) maxHp.setBaseValue(maxHealth);
        float prevHealth = lp.getHealth();
        float newHealth = Math.max(1.0f, driver != null ? driver.getHealth() : p.health());
        lp.setHealth(newHealth);
        lp.setAbsorptionAmount(driver != null ? driver.getAbsorptionAmount() : p.absorption());
        lp.setAirSupply(driver != null ? driver.getAirSupply() : p.air());

        // The heart blink only triggers while the HUD's player has invulnerability ticks at the
        // moment health changes. Damage covers itself: the driver entity's own invulnerableTime is
        // live on this client (the damage-event packet sets it and ticking counts it down). Heals
        // need the same trick vanilla plays on the driver's screen — LocalPlayer.hurtTo grants
        // EVERY server-sent heal 10 invulnerability ticks, which is what makes natural saturation
        // regen flash there — so grant the mirrored heal the same 10.
        int invuln = driver != null ? driver.invulnerableTime : 0;
        if (newHealth > prevHealth) invuln = Math.max(invuln, 10);
        lp.invulnerableTime = invuln;

        // Frozen heart tint: HeartType checks isFullyFrozen(), which reads the local player's own
        // ticksFrozen — spectators never freeze, so mirror the driver's (synced entity data).
        if (driver != null) lp.setTicksFrozen(driver.getTicksFrozen());

        // Fire screen overlay: ScreenEffectRenderer checks the LOCAL player's isOnFire(). The
        // driver's own screen lights up the instant they touch a fire block because their client
        // predicts it (BaseFireBlock.fireIgnite runs client-side on contact and ignites straight
        // away — the server's ~20-tick negative grace before the synced burn flag flips is
        // server-only). A spectator's local player runs no block effects at all (spectators are
        // noPhysics), so replicate both triggers: geometric fire/lava contact on the driver for
        // the instant onset, plus the synced burn flag for every other ignition source (fire
        // aspect, flint-and-steel, lingering burn). Re-armed each tick, cleared when both end.
        if (driver != null) {
            boolean lit = driver.isOnFire() || touchingFireOrLava(driver);
            lp.setRemainingFireTicks(lit ? 2 : 0);
        }

        FoodData fd = lp.getFoodData();
        fd.setFoodLevel(p.food());
        fd.setSaturation(p.saturation());
        // Exhaustion isn't synced for remote players, so add-on HUDs (AppleSkin) that read the
        // local player's exhaustion would otherwise show the spectator's own (0). Mirror the driver's.
        ((com.controlswap.mixin.FoodDataAccessor) fd).controlswap$setExhaustion(p.exhaustion());

        // The shared-inventory mixin already backs the local hotbar with the body items; only the
        // driver's selected-slot index is missing (a remote player's isn't synced), so set it here.
        lp.getInventory().setSelectedSlot(Mth.clamp(p.selectedSlot(), 0, 8));

        // Hand cooldowns: the crosshair attack indicator and the first-person dip divide these
        // tickers by the held item's attack delay, and neither is synced for remote players, so
        // replay them off the payload. Both self-increment on the local player's own tick, so a
        // lost packet just keeps the animation advancing; the next payload re-anchors it (and
        // carries the reset when the driver attacks or swaps items).
        LivingEntityTickerAccessor tickers = (LivingEntityTickerAccessor) lp;
        tickers.controlswap$setAttackStrengthTicker(p.attackTicker());
        tickers.controlswap$setItemSwapTicker(p.itemSwapTicker());

        // Mount jump bar fill: the charge is client-local on the driver, so the server replays
        // it from their synced jump input (GroupManager.updateJumpCharge) and streams the scale.
        ((LocalPlayerJumpAccessor) lp).controlswap$setJumpRidingScale(p.jumpScale());

        // XP: never synced for remote players — mirror from the payload, and mimic vanilla's
        // "show the XP bar for 100 ticks after it changes" by bumping the same start-tick field
        // the driver's own client bumps, so the XP/locator contextual bar swaps in step with the
        // driver's screen (the bar itself is unlocked in HudSurvivalUnlockMixin).
        if (lp.experienceLevel != p.xpLevel() || lp.experienceProgress != p.xpProgress()) {
            lp.experienceDisplayStartTick = lp.tickCount;
        }
        lp.experienceLevel = p.xpLevel();
        lp.experienceProgress = p.xpProgress();

        // Park the local body at the driver's spot. The server snaps a camera-locked spectator
        // onto the driver every tick but never tells the spectator's own client, so the
        // client-side body stayed wherever spectating began — underwater after a mid-drowning
        // handoff, which kept the underwater ambience loop and the bubble bar (both gated on the
        // LOCAL body's eye-in-water state) alive indefinitely; conversely the bubble-pop
        // animation, gated on the same state, could never play while the driver drowned. With
        // the body riding the driver, every position-derived reader — fluid-on-eyes, ambient
        // sound handlers, biome effects — tracks what the driver experiences. No movement
        // packets result: vanilla suppresses them while the camera is another entity.
        //
        // Also mirror the swing animation so the first-person hand (GameRendererHandMixin)
        // swings in step. The hand doesn't sway off the snapped rotation — sway is pinned to
        // zero in ItemInHandRendererMixin — and the spectator's own mouse-turn is blocked
        // (MouseHandlerMixin). Runs after the local player's own tick (END_CLIENT_TICK), so
        // these values win at render time.
        if (driver != null) {
            lp.snapTo(driver.getX(), driver.getY(), driver.getZ(), driver.getYRot(), driver.getXRot());

            // (View bobbing for the spectator is driven in AbstractClientPlayerBobMixin — the driver's
            // bob amplitude AND phase are both frozen as a RemotePlayer, so they're fed there.)

            // First-person use animations (bow draw, eating, drinking, shield, spyglass): the
            // driver's use flags ARE synced entity data (bit 1 = using, bit 2 = offhand — plus
            // the riptide-spin bit, mirrored for free), so copy the byte verbatim. The progress
            // (getUseItemRemainingTicks) is reconstructed locally below; the stack comes from the
            // local player's own hand — the shared inventory holds the identical item. All
            // display-only: consumption happens server-side on the driver.
            lp.getEntityData().set(LivingEntityUseAccessor.controlswap$livingFlags(),
                    driver.getEntityData().get(LivingEntityUseAccessor.controlswap$livingFlags()));
            LivingEntityUseAccessor use = (LivingEntityUseAccessor) lp;
            if (driver.isUsingItem()) {
                // The driver ENTITY's useItemRemaining is a client-side reconstruction keyed off the
                // rising edge of the synced using-item flag. When the driver eats consecutively
                // without releasing right-click, that flag never toggles off between foods, so the
                // reconstruction never restarts — its value drops to 0 and the first-person eating
                // bob freezes after the first bite. Reconstruct the countdown locally instead,
                // restarting it on a fresh use, a hand switch, or a consumption (the held stack
                // shrank while still using = one food finished and the next began).
                net.minecraft.world.InteractionHand hand = driver.getUsedItemHand();
                ItemStack handItem = lp.getItemInHand(hand);
                int count = handItem.getCount();
                // Restart the bob on: a fresh use (rising edge), a hand switch, a switch to a
                // different item (scrolling from one food to another between bites), or a
                // consumption of the same item (its stack shrank while still using = one food
                // finished and the next bite began).
                boolean restart = !csWasUsing || hand != csUseHand
                        || !ItemStack.isSameItem(handItem, csUseLastItem)
                        || count < csUseLastCount;
                if (restart) csUseRemaining = handItem.getUseDuration(lp);
                else csUseRemaining = Math.max(0, csUseRemaining - 1);
                use.controlswap$setUseItem(handItem);
                use.controlswap$setUseItemRemaining(csUseRemaining);
                csWasUsing = true;
                csUseHand = hand;
                csUseLastCount = count;
                csUseLastItem = handItem;
            } else {
                use.controlswap$setUseItem(ItemStack.EMPTY);
                use.controlswap$setUseItemRemaining(0);
                csWasUsing = false;
                csUseRemaining = 0;
                csUseLastCount = 0;
            }

            lp.swinging = driver.swinging;
            lp.swingingArm = driver.swingingArm;
            lp.swingTime = driver.swingTime;
            lp.oAttackAnim = driver.oAttackAnim;
            lp.attackAnim = driver.attackAnim;
        }
    }

    // Cooldown groups we've installed on the local player from the body payload, so we can remove
    // the ones that drop out of a later payload (expired / cleared) without touching the player's own.
    private static final Set<Identifier> csManagedCooldowns = new HashSet<>();

    /**
     * Install the shared body's cooldowns onto the local player with the correct partial sweep, and
     * drop any we previously installed that are no longer live. Fires for every team member (driver
     * and spectators); the spectator HUD renders the local player's hotbar, so this is what makes the
     * body's cooldowns visible there and correct after a swap.
     */
    private static void applyBodyCooldowns(net.minecraft.client.Minecraft mc, BodyCooldownsPayload payload) {
        LocalPlayer lp = mc.player;
        if (lp == null) return;
        ItemCooldowns cd = lp.getCooldowns();
        PartialCooldownWriter writer = (PartialCooldownWriter) cd;
        Set<Identifier> present = new HashSet<>();
        for (BodyCooldownsPayload.Entry e : payload.cooldowns()) {
            writer.controlswap$setPartialCooldown(e.group(), e.remaining(), e.total());
            present.add(e.group());
        }
        for (Identifier group : new ArrayList<>(csManagedCooldowns)) {
            if (!present.contains(group)) cd.removeCooldown(group);
        }
        csManagedCooldowns.clear();
        csManagedCooldowns.addAll(present);
    }

    /** The same contact test the driver's client predicts its fire overlay from. */
    private static boolean touchingFireOrLava(Player driver) {
        if (driver.isInLava()) return true;
        AABB box = driver.getBoundingBox().deflate(1.0E-4);
        return BlockPos.betweenClosedStream(box)
                .anyMatch(pos -> driver.level().getBlockState(pos).is(BlockTags.FIRE));
    }
}
