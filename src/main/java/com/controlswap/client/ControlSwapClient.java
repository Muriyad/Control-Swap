package com.controlswap.client;

import com.controlswap.client.debug.ClientJitterDebug;
import com.controlswap.client.mixin.LivingEntityUseAccessor;
import com.controlswap.client.mixin.LocalPlayerJumpAccessor;
import com.controlswap.mixin.LivingEntityTickerAccessor;
import com.controlswap.mixin.PlayerSleepAccessor;
import com.controlswap.net.BodyCooldownsPayload;
import com.controlswap.net.BodySleepPayload;
import com.controlswap.net.BossFacesPayload;
import com.controlswap.net.DriverDeathPayload;
import com.controlswap.net.SpectatorHudPayload;
import com.controlswap.net.SwapCountdownPayload;
import com.controlswap.net.TeamHintsPayload;
import com.controlswap.share.TeamHints;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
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
        ClientConfig.load();

        ClientPlayNetworking.registerGlobalReceiver(SpectatorHudPayload.TYPE, (payload, context) -> {
            // Debug build: stamp the arrival HERE, on the netty thread. context.client().execute()
            // defers to the render loop, so a timestamp taken inside the lambda below would measure
            // the client's own scheduling rather than the network — and telling those two apart is
            // the point of the trace.
            ClientJitterDebug.onNetworkReceive(payload, System.nanoTime());
            context.client().execute(() -> {
                ClientJitterDebug.onApply(payload);
                SpectatorHudState.update(payload);
            });
        });

        ClientPlayNetworking.registerGlobalReceiver(BossFacesPayload.TYPE,
                (payload, context) -> context.client().execute(() -> BossFacesState.update(payload)));

        // The shared body's item cooldowns (pearl/shield/chorus), streamed to every team member so
        // they render on the HUD hotbar with the right partial sweep — invisible to spectators and
        // wrong after a swap by vanilla means alone. See applyBodyCooldowns / ItemCooldownsClientMixin.
        ClientPlayNetworking.registerGlobalReceiver(BodyCooldownsPayload.TYPE,
                (payload, context) -> context.client().execute(() -> applyBodyCooldowns(context.client(), payload)));

        // Which player names treatTeamAsPlayer hides from command autofill, and which team names to
        // offer instead. Entity-argument suggestions are computed on THIS side (the client answers
        // /give <tab> from its own tab list, never asking the server), so the server has to tell us —
        // see TeamHints. Cleared on disconnect so one world's teams don't leak into the next.
        ClientPlayNetworking.registerGlobalReceiver(TeamHintsPayload.TYPE,
                (payload, context) -> TeamHints.update(payload.teams(), payload.members()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            TeamHints.clear();
            ClientJitterDebug.onDisconnect(); // debug build: close an in-flight capture
        });

        // The death message for a body whose driver is on the respawn screen — the text for the
        // spectator death screen opened in updateDeathScreen. Resent while the body is dead, so a
        // late joiner gets it too; the open/close state itself rides on the HUD payload.
        ClientPlayNetworking.registerGlobalReceiver(DriverDeathPayload.TYPE,
                (payload, context) -> context.client().execute(() -> csDeathCause = payload.cause()));

        // The body's sleep timer, for the DRIVER. sleepCounter is server-only and every client counts
        // its own up from 0, so taking over a body that has already been asleep for a while restarted
        // the fade-to-black from fully bright. Spectators get the same number on the HUD payload.
        ClientPlayNetworking.registerGlobalReceiver(BodySleepPayload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    LocalPlayer lp = context.client().player;
                    if (lp != null) ((PlayerSleepAccessor) lp).controlswap$setSleepCounter(payload.ticks());
                }));

        // One beep of the pre-swap countdown. How loud it is — including silent — is decided HERE, not
        // server-side: the "Control Swap" slider in the vanilla audio options is a personal setting, so
        // the server just sends the beep to the two players involved.
        ClientPlayNetworking.registerGlobalReceiver(SwapCountdownPayload.TYPE,
                (payload, context) -> context.client().execute(() -> ControlSwapOptions.playCountdown(payload)));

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

        // Open/close the spectator's own death screen with the body's death. Registered after the
        // mirror so it reads the state that tick's payload just installed.
        ClientTickEvents.END_CLIENT_TICK.register(ControlSwapClient::updateDeathScreen);

        // The driver's eased view is advanced at the START of the tick, not the end: the body
        // write happens inside the driver entity's own tick (RemotePlayerBodyMixin), which is long
        // over by END_CLIENT_TICK, so advancing there would feed that write a tick-stale position.
        ClientTickEvents.START_CLIENT_TICK.register(ControlSwapClient::advanceDriverView);
    }

    /** Once per client tick, before the entities tick. See SpectatorHudState#advanceDriverView. */
    private static void advanceDriverView(net.minecraft.client.Minecraft mc) {
        if (!SpectatorHudState.spectating()) {
            SpectatorHudState.resetDriverView();
            csLookDriverId = -1;
            return;
        }
        // Reset on a change of driver: the easing must not sweep between two different players'
        // aim, or across the gap between where they stand.
        Entity cam = mc.getCameraEntity();
        int driverId = cam instanceof Player d && d != mc.player ? d.getId() : -1;
        if (driverId != csLookDriverId) {
            SpectatorHudState.resetDriverView();
            csLookDriverId = driverId;
        }
        SpectatorHudState.advanceDriverView();
        // Debug build: one trace row per tick, taken here so the eased values in it are exactly the
        // ones this tick will render with.
        ClientJitterDebug.onClientTick(mc);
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

    // Whose look angles the easing in SpectatorHudState is currently tracking, so a handoff to a
    // different driver snaps instead of sweeping the camera across the two players' aim.
    private static int csLookDriverId = -1;

    // Last portal ramp value we wrote onto the local player, kept so the next tick has a correct
    // "previous" for vanilla's partial-tick lerp — the field itself is not safe to read back, since
    // the local player's own tick rewrites it every tick.
    private static float csPortalIntensity;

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
                // Same reason for the two mirrored screen overlays below — both are written straight
                // onto the local player and nothing server-side resets them when spectating ends.
                //
                // The sleep timer is cleared ONLY if the local player isn't in a bed: the usual way a
                // stint ends is a handoff, and if the body is asleep the incoming driver is now in
                // that bed with the carried timer (BodySleepPayload) already installed. Zeroing it
                // here would wipe exactly the value the swap went to the trouble of carrying, and
                // their client would fade in again from bright.
                if (!lp.isSleeping()) ((PlayerSleepAccessor) lp).controlswap$setSleepCounter(0);
                lp.portalEffectIntensity = 0f;
                lp.oPortalEffectIntensity = 0f;
            }
            wasSpectating = false;
            csWasUsing = false;
            csUseRemaining = 0;
            csUseLastCount = 0;
            csUseLastItem = ItemStack.EMPTY;
            csPortalIntensity = 0f;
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

        // (The driver's eased view was advanced at START_CLIENT_TICK — see advanceDriverView.)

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

        // Sleep fade-to-black. Hud.extractSleepOverlay dims the whole screen from the LOCAL player's
        // getSleepTimer(), which for a spectator is always 0 — so the body could climb into a bed and
        // the people watching through its eyes saw nothing happen. sleepCounter is server-only state
        // (never synced for remote players), so mirror the driver's straight onto the local player and
        // vanilla draws the ramp itself. Both directions come free: the same counter keeps running up
        // to 110 after waking, which is what fades the screen back in.
        ((PlayerSleepAccessor) lp).controlswap$setSleepCounter(p.sleepTicks());

        // Nether-portal overlay. Hud.extractCameraOverlays lerps the LOCAL player's
        // oPortalEffectIntensity -> portalEffectIntensity and blits the portal sprite over the whole
        // screen; both are built in LocalPlayer.handlePortalTransitionEffect from that client's OWN
        // portal collision, which a camera-locked spectator never has (their body is snapped onto the
        // driver rather than moved into the blocks). The server replays the ramp instead. We keep our
        // own previous value rather than reading the field back, because the local player's own tick
        // has already dragged it down by vanilla's -0.05 "leaving a portal" step before we get here.
        float portal = p.portalIntensity();
        lp.oPortalEffectIntensity = csPortalIntensity;
        lp.portalEffectIntensity = portal;
        // Vanilla plays this once, on the rising edge off zero, on the client that enters the portal.
        if (portal > 0f && csPortalIntensity == 0f) {
            mc.getSoundManager().play(SimpleSoundInstance.forLocalAmbience(
                    SoundEvents.PORTAL_TRIGGER, lp.getRandom().nextFloat() * 0.4f + 0.8f, 0.25f));
        }
        csPortalIntensity = portal;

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
        // swings in step. Runs after the local player's own tick (END_CLIENT_TICK), so these
        // values win at render time.
        //
        // The spectator's mouse is deliberately NOT blocked, so between ticks their own rotation
        // drifts off the driver's before this snaps it back. Nothing on screen reads it: the
        // camera takes its rotation from the driver ENTITY, and the first-person hand's sway is
        // pinned to zero in ItemInHandRendererMixin rather than derived from the local rotation.
        // Nothing reaches the server either — LocalPlayer.sendPosition is gated on
        // isControlledCamera(), which is false while the camera is the driver.
        //
        // We used to cancel MouseHandler.turnPlayer here (for a hand-sway problem the pinning
        // above now handles). That killed the delta before LocalPlayer.turn, which is where
        // freelook mods hook — leaving it alone is what makes them work while spectating.
        if (driver != null) {
            // Exact look angles onto the driver entity, replacing what the tracker gave us.
            // Vanilla ships entity rotation packed into a byte (1.40625° per step) on a 2-tick
            // interval, then smooths it over 3 InterpolationHandler steps — fine for a mob across
            // the field, but this entity IS the spectator's camera (Camera.alignWithEntity reads
            // getViewYRot/getViewXRot off it), so fine aim adjustments stair-stepped and lagged.
            //
            // No prev-value bookkeeping needed: ClientLevel.tickNonPassenger calls
            // setOldPosAndRot() BEFORE each entity's tick, so yRotO/xRotO capture the precise
            // value we wrote last tick and vanilla's own partial-tick lerp smooths across the
            // tick at framerate. And running at END_CLIENT_TICK puts this after
            // ClientLevel.tickEntities (where interpolation writes the packed value) and before
            // any rendering, so nothing on screen ever reads the quantized angle.
            //
            // Display-only, and only on a spectator's client: the driver's own client never gets
            // this payload, and a spectator sends nothing back (LocalPlayer.sendPosition is gated
            // on isControlledCamera(), false while the camera is the driver).
            //
            // The angles come from SpectatorHudState's easing rather than straight off the payload:
            // assigning the newest value each tick is right only while packets actually arrive one
            // per tick, and jitters badly when they don't. See advanceDriverView.
            //
            // (The BODY position is applied elsewhere — RemotePlayerBodyMixin, at the head of the
            // driver entity's own tick. It has to land inside that tick because the walk animations
            // are computed from the movement it produces; angles have no such constraint, since
            // nothing derives an animation from them and Camera.alignWithEntity reads yRotO/yRot
            // after the tick is over.)
            // Debug build: read the entity's angles BEFORE overwriting them. They should still be
            // exactly what we wrote last tick — anything else means the tracker, the interpolation
            // handler or another mod is writing to the driver between our writes, which would fight
            // us into a wobble no amount of easing could explain.
            ClientJitterDebug.onRotWrite(driver.getYRot(), driver.getXRot(),
                    SpectatorHudState.lookYaw(), SpectatorHudState.lookPitch());

            driver.setYRot(SpectatorHudState.lookYaw());
            driver.setXRot(SpectatorHudState.lookPitch());
            driver.setYHeadRot(SpectatorHudState.lookYaw()); // head with the view in third person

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

    // The body's last death message, off DriverDeathPayload — the text for the screen below. Null
    // until one arrives (DeathScreen takes a nullable cause and simply omits the line).
    private static Component csDeathCause;
    // Whether the death screen currently up is OURS, so we only ever close one we opened.
    private static boolean csDeathScreenOpen;

    /**
     * Show the spectator the body's death screen, with the respawn button locked ({@code
     * DeathScreenMixin}).
     *
     * <p>When the driver dies the team's turn is held until they click through their own respawn
     * screen, and everyone else keeps looking through the corpse's eyes with no hint of why the game
     * stopped. Vanilla can't do this by itself: the death screen is opened from
     * {@code ClientboundPlayerCombatKillPacket}, which is sent only to the player who died. So the
     * server flags the state on the HUD payload and we open the real screen here — same widget, same
     * death message, same look — and close it again when the body comes back.</p>
     *
     * <p>Respawning stays the driver's to do, hence the locked button; see {@code DeathScreenMixin}.
     * The screen is only ever ours to close, hence the flag: a spectator can't die, so any death
     * screen while spectating is one of these, but the flag also survives the case where the player
     * left via the title-screen button.</p>
     */
    private static void updateDeathScreen(net.minecraft.client.Minecraft mc) {
        boolean want = SpectatorHudState.spectating() && SpectatorHudState.driverDead();
        if (want) {
            // Wait for the message before opening: DeathScreen bakes it in at construction, and the
            // two packets can land a client tick apart. The server sends the message on the death
            // edge, so this costs at most a tick, and pairing the screen with the cause is what lets
            // the cause be dropped on close (never showing the PREVIOUS death's line).
            if (!csDeathScreenOpen && mc.player != null && csDeathCause != null) {
                boolean hardcore = mc.level != null && mc.level.getLevelData().isHardcore();
                mc.gui.setScreen(new DeathScreen(csDeathCause, hardcore, mc.player));
                csDeathScreenOpen = true;
            }
        } else {
            if (csDeathScreenOpen && mc.gui.screen() instanceof DeathScreen) mc.gui.setScreen(null);
            csDeathScreenOpen = false;
            csDeathCause = null;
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
