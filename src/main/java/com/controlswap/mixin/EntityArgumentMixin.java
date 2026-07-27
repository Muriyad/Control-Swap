package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * The one place team-as-player remapping happens. Every vanilla command resolves entity/player
 * targets through {@link EntityArgument}'s static getters, and those getters carry the
 * {@link CommandContext} — the only spot where BOTH the resolved targets AND the command doing the
 * resolving are known. So we post-process each getter here, with the command name driving the mode
 * ({@link GroupManager} COLLAPSE / EXPAND / SUPPRESS). This also fixes the two things that made a
 * blanket {@code getOnlinePlayerNames} override wrong: it's per-command, and Control Swap's own
 * commands ({@code controlswap} is SUPPRESS) resolve real individuals and keep {@code @}-selector
 * autofill.
 *
 * <p>Team NAMES are handled at HEAD (the getter throws on an empty result, so a team name — which
 * resolves to no vanilla player — must be substituted before that). Member collapse/expansion is done
 * at RETURN on the real resolved list. {@code getPlayers}/{@code getEntities} pair with their
 * {@code Optional} variants (identical signatures) under one injector each.</p>
 */
@Mixin(EntityArgument.class)
public abstract class EntityArgumentMixin {

    @Inject(method = {"getPlayers", "getOptionalPlayers"}, at = @At("HEAD"), cancellable = true)
    private static void controlswap$playersHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<ServerPlayer>> cir) {
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) cir.setReturnValue(team);
    }

    @Inject(method = {"getPlayers", "getOptionalPlayers"}, at = @At("RETURN"), cancellable = true)
    private static void controlswap$playersReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<ServerPlayer>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolvePlayers(new ArrayList<>(cir.getReturnValue()), controlswap$root(context)));
    }

    @Inject(method = {"getEntities", "getOptionalEntities"}, at = @At("HEAD"), cancellable = true)
    private static void controlswap$entitiesHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<? extends Entity>> cir) {
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) cir.setReturnValue(new ArrayList<Entity>(team));
    }

    @Inject(method = {"getEntities", "getOptionalEntities"}, at = @At("RETURN"), cancellable = true)
    private static void controlswap$entitiesReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<? extends Entity>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveEntities(new ArrayList<>(cir.getReturnValue()), controlswap$root(context)));
    }

    @Inject(method = "getPlayer", at = @At("HEAD"), cancellable = true)
    private static void controlswap$playerHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<ServerPlayer> cir) {
        ServerPlayer team = controlswap$teamSingle(context, name);
        if (team != null) cir.setReturnValue(team);
    }

    @Inject(method = "getPlayer", at = @At("RETURN"), cancellable = true)
    private static void controlswap$playerReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<ServerPlayer> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveSinglePlayer(cir.getReturnValue(), controlswap$root(context)));
    }

    @Inject(method = "getEntity", at = @At("HEAD"), cancellable = true)
    private static void controlswap$entityHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Entity> cir) {
        ServerPlayer team = controlswap$teamSingle(context, name);
        if (team != null) cir.setReturnValue(team);
    }

    @Inject(method = "getEntity", at = @At("RETURN"), cancellable = true)
    private static void controlswap$entityReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Entity> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveSingleEntity(cir.getReturnValue(), controlswap$root(context)));
    }

    // Autofill: for a COLLAPSE/EXPAND command's target argument, hide running-team members and offer
    // team names instead. We post-process the actual resolved Suggestions (rather than the upstream
    // getOnlinePlayerNames list) so the rewrite is reliable regardless of how they were built.
    @Inject(method = "listSuggestions", at = @At("RETURN"), cancellable = true)
    private void controlswap$suggest(CommandContext<?> context, SuggestionsBuilder builder,
            CallbackInfoReturnable<CompletableFuture<Suggestions>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m == null || !m.suggestTeams(controlswap$root(context))) return;
        cir.setReturnValue(cir.getReturnValue().thenApply(original -> controlswap$withTeams(m, original, builder)));
    }

    private static Suggestions controlswap$withTeams(GroupManager m, Suggestions original, SuggestionsBuilder builder) {
        SuggestionsBuilder rebuilt = builder.restart();
        for (Suggestion s : original.getList()) {
            if (m.isRunningTeamMemberName(s.getText())) continue; // hide members; keep @-selectors + others
            if (s.getTooltip() != null) rebuilt.suggest(s.getText(), s.getTooltip());
            else rebuilt.suggest(s.getText());
        }
        String remaining = rebuilt.getRemaining().toLowerCase(Locale.ROOT);
        for (String team : m.runningTeamNames()) {
            if (team.toLowerCase(Locale.ROOT).startsWith(remaining)) rebuilt.suggest(team);
        }
        return rebuilt.build();
    }

    // ------------------------------------------------------------------ helpers
    private static String controlswap$root(CommandContext<?> context) {
        var nodes = context.getNodes();
        return nodes.isEmpty() ? null : nodes.get(0).getNode().getName();
    }

    /** The player name a bare (non-@) selector was built from, or null. */
    private static String controlswap$name(CommandContext<CommandSourceStack> context, String arg) {
        EntitySelector sel = context.getArgument(arg, EntitySelector.class);
        return ((EntitySelectorAccessor) sel).controlswap$playerName();
    }

    /** Team-name targets (driver, or all members) for a multi getter, or null if not a team name. */
    private static List<ServerPlayer> controlswap$teamTargets(CommandContext<CommandSourceStack> context, String arg) {
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return null;
        String name = controlswap$name(context, arg);
        return name == null ? null : m.teamNameTargets(name, controlswap$root(context));
    }

    /** Team-name target (driver) for a single getter, or null if not a team name. */
    private static ServerPlayer controlswap$teamSingle(CommandContext<CommandSourceStack> context, String arg) {
        GroupManager m = ControlSwapMod.manager();
        if (m == null) return null;
        String name = controlswap$name(context, arg);
        return name == null ? null : m.teamNameSingle(name, controlswap$root(context));
    }
}
