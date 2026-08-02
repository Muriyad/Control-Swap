package com.controlswap.mixin;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.GroupManager;
import com.controlswap.share.TeamHints;
import com.controlswap.share.TeamMode;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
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
import java.util.function.Predicate;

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
 * resolves to no vanilla player — must be substituted before that). A bare name for a HIDDEN member is
 * rejected there too, with vanilla's own not-found error: {@code @a} skips those members and autofill
 * hides them, so the name mustn't be a back door — see {@link GroupManager#isHiddenMemberName}. Member
 * collapse/expansion is done at RETURN on the real resolved list, which now only ever sees the driver,
 * a non-member, or a stopped team. The {@code Optional} getters take their own injector because an
 * empty result is not an error for them: they return nothing rather than throwing.</p>
 */
@Mixin(EntityArgument.class)
public abstract class EntityArgumentMixin {

    @Inject(method = "getPlayers", at = @At("HEAD"), cancellable = true)
    private static void controlswap$playersHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<ServerPlayer>> cir) throws CommandSyntaxException {
        // Team name first, so a team sharing a member's name still resolves to the body.
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) {
            cir.setReturnValue(team);
            return;
        }
        if (controlswap$hiddenName(context, name)) throw EntityArgument.NO_PLAYERS_FOUND.create();
    }

    // The Optional variants exist so an empty result isn't an error — hand back nothing, don't throw.
    @Inject(method = "getOptionalPlayers", at = @At("HEAD"), cancellable = true)
    private static void controlswap$optionalPlayersHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<ServerPlayer>> cir) {
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) cir.setReturnValue(team);
        else if (controlswap$hiddenName(context, name)) cir.setReturnValue(List.of());
    }

    @Inject(method = {"getPlayers", "getOptionalPlayers"}, at = @At("RETURN"), cancellable = true)
    private static void controlswap$playersReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<ServerPlayer>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolvePlayers(new ArrayList<>(cir.getReturnValue()), controlswap$root(context)));
    }

    @Inject(method = "getEntities", at = @At("HEAD"), cancellable = true)
    private static void controlswap$entitiesHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<? extends Entity>> cir) throws CommandSyntaxException {
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) {
            cir.setReturnValue(new ArrayList<Entity>(team));
            return;
        }
        if (controlswap$hiddenName(context, name)) throw EntityArgument.NO_ENTITIES_FOUND.create();
    }

    @Inject(method = "getOptionalEntities", at = @At("HEAD"), cancellable = true)
    private static void controlswap$optionalEntitiesHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<? extends Entity>> cir) {
        List<ServerPlayer> team = controlswap$teamTargets(context, name);
        if (team != null) cir.setReturnValue(new ArrayList<Entity>(team));
        else if (controlswap$hiddenName(context, name)) cir.setReturnValue(List.of());
    }

    @Inject(method = {"getEntities", "getOptionalEntities"}, at = @At("RETURN"), cancellable = true)
    private static void controlswap$entitiesReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Collection<? extends Entity>> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveEntities(new ArrayList<>(cir.getReturnValue()), controlswap$root(context)));
    }

    @Inject(method = "getPlayer", at = @At("HEAD"), cancellable = true)
    private static void controlswap$playerHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<ServerPlayer> cir) throws CommandSyntaxException {
        ServerPlayer team = controlswap$teamSingle(context, name);
        if (team != null) {
            cir.setReturnValue(team);
            return;
        }
        if (controlswap$hiddenName(context, name)) throw EntityArgument.NO_PLAYERS_FOUND.create();
    }

    @Inject(method = "getPlayer", at = @At("RETURN"), cancellable = true)
    private static void controlswap$playerReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<ServerPlayer> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveSinglePlayer(cir.getReturnValue(), controlswap$root(context)));
    }

    @Inject(method = "getEntity", at = @At("HEAD"), cancellable = true)
    private static void controlswap$entityHead(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Entity> cir) throws CommandSyntaxException {
        ServerPlayer team = controlswap$teamSingle(context, name);
        if (team != null) {
            cir.setReturnValue(team);
            return;
        }
        if (controlswap$hiddenName(context, name)) throw EntityArgument.NO_ENTITIES_FOUND.create();
    }

    @Inject(method = "getEntity", at = @At("RETURN"), cancellable = true)
    private static void controlswap$entityReturn(CommandContext<CommandSourceStack> context, String name,
            CallbackInfoReturnable<Entity> cir) {
        GroupManager m = ControlSwapMod.manager();
        if (m != null) cir.setReturnValue(m.resolveSingleEntity(cir.getReturnValue(), controlswap$root(context)));
    }

    /**
     * Autofill: for a COLLAPSE/EXPAND command's target argument, hide running-team members and offer
     * team names instead. We post-process the actual resolved {@code Suggestions} (rather than the
     * upstream {@code getOnlinePlayerNames} list) so the rewrite lands regardless of how they were built.
     *
     * <p>Suggestions are computed wherever the command tree lives, and for {@code EntityArgument} that
     * is the CLIENT: it implements {@code listSuggestions} itself, so a client answers {@code /give
     * <tab>} locally off its own tab list and never asks the server. A remote client has no
     * {@code GroupManager}, which is why reading the manager here quietly worked for the HOST alone
     * (integrated server, same JVM) and did nothing for everyone else. So the client branch reads the
     * pushed {@link TeamHints} instead — same command-mode table on both sides ({@link TeamMode}), so
     * {@code /msg} and friends keep suggesting real names on every screen.</p>
     */
    @Inject(method = "listSuggestions", at = @At("RETURN"), cancellable = true)
    private void controlswap$suggest(CommandContext<?> context, SuggestionsBuilder builder,
            CallbackInfoReturnable<CompletableFuture<Suggestions>> cir) {
        String command = controlswap$root(context);
        if (TeamMode.forCommand(command) == TeamMode.Mode.SUPPRESS) return;

        Predicate<String> hidden;
        List<String> teams;
        if (context.getSource() instanceof CommandSourceStack) { // server-side tree: use live state
            GroupManager m = ControlSwapMod.manager();
            if (m == null || !m.suggestTeams(command)) return;
            hidden = m::isRunningTeamMemberName;
            teams = m.runningTeamNames();
        } else { // client-side tree (the usual case): use what the server pushed
            if (!TeamHints.active()) return;
            hidden = TeamHints::hidden;
            teams = TeamHints.teams();
        }
        cir.setReturnValue(cir.getReturnValue()
                .thenApply(original -> controlswap$withTeams(original, builder, hidden, teams)));
    }

    private static Suggestions controlswap$withTeams(Suggestions original, SuggestionsBuilder builder,
            Predicate<String> hidden, List<String> teams) {
        SuggestionsBuilder rebuilt = builder.restart();
        for (Suggestion s : original.getList()) {
            if (hidden.test(s.getText())) continue; // hide members; keep @-selectors + others
            if (s.getTooltip() != null) rebuilt.suggest(s.getText(), s.getTooltip());
            else rebuilt.suggest(s.getText());
        }
        String remaining = rebuilt.getRemaining().toLowerCase(Locale.ROOT);
        for (String team : teams) {
            if (team.toLowerCase(Locale.ROOT).startsWith(remaining)) rebuilt.suggest(team);
        }
        return rebuilt.build();
    }

    // ------------------------------------------------------------------ helpers
    private static String controlswap$root(CommandContext<?> context) {
        var nodes = context.getNodes();
        return nodes.isEmpty() ? null : nodes.get(0).getNode().getName();
    }

    /**
     * True if the argument is a bare NAME for a member team-as-player hides, so the getter must
     * report nothing found instead of quietly retargeting the body — see
     * {@link GroupManager#isHiddenMemberName}.
     */
    private static boolean controlswap$hiddenName(CommandContext<CommandSourceStack> context, String arg) {
        GroupManager m = ControlSwapMod.manager();
        return m != null && m.isHiddenMemberName(controlswap$name(context, arg), controlswap$root(context));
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
