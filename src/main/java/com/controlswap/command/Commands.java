package com.controlswap.command;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.controlswap.game.GroupManager;
import com.controlswap.gui.OrderGui;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class Commands {

    /** Tab-completes existing team names. */
    private static final SuggestionProvider<CommandSourceStack> TEAMS = (c, b) ->
            SharedSuggestionProvider.suggest(mgr().groups().stream().map(g -> g.name), b);

    /**
     * Tab-completes the valid team colors: the 16 named colors plus "pink", our friendly alias
     * for "light_purple" which {@link #create} maps to LIGHT_PURPLE.
     */
    private static final SuggestionProvider<CommandSourceStack> COLORS = (c, b) ->
            SharedSuggestionProvider.suggest(
                    Stream.concat(Group.colorNames().stream(), Stream.of("pink")), b);

    /** An admin subcommand: op level 2. Every {@code controlswap} subcommand is one. */
    private static LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        // COMMANDS_GAMEMASTER == op permission level 2.
        return literal(name).requires(s -> s.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER));
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(literal("controlswap")
                .then(admin("create")
                        .then(argument("team", StringArgumentType.word())
                                .executes(c -> create(c, "white"))
                                .then(argument("color", StringArgumentType.word()).suggests(COLORS)
                                        .executes(c -> create(c, StringArgumentType.getString(c, "color"))))))
                .then(admin("delete")
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(Commands::delete)))
                .then(admin("addplayer")
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .then(argument("players", EntityArgument.players())
                                        .executes(Commands::addPlayer))))
                .then(admin("removeplayer")
                        .then(argument("players", EntityArgument.players())
                                .executes(Commands::removePlayer)))
                .then(admin("bench")
                        // /controlswap bench — list who is currently benched.
                        .executes(Commands::benchList)
                        // /controlswap bench <players> <true|false> — bench AFK members from the rotation.
                        .then(argument("players", EntityArgument.players())
                                .then(argument("benched", BoolArgumentType.bool())
                                        .executes(Commands::bench))))
                .then(admin("order")
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(Commands::order)))
                .then(admin("start")
                        .executes(c -> {
                            mgr().startAll();
                            return msg(c, "Started all groups.");
                        })
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(Commands::startOne)))
                .then(admin("stop")
                        .executes(c -> {
                            mgr().stopAll();
                            return msg(c, "Stopped all groups.");
                        })
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(Commands::stopOne)))
                .then(admin("period")
                        // /controlswap period  — lists the default, every team's period, and any
                        // per-player overrides.
                        .executes(Commands::periodList)
                        // /controlswap period <ticks>  — sets the default + every team.
                        .then(argument("ticks", IntegerArgumentType.integer(20))
                                .executes(Commands::periodAll))
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                // /controlswap period <team> <ticks>  — sets one team.
                                .then(argument("ticks", IntegerArgumentType.integer(20))
                                        .executes(Commands::periodOne))
                                // /controlswap period <team> <players> <ticks>  — one player's own
                                // turn length, and 'reset' to put them back on the team's.
                                .then(argument("players", EntityArgument.players())
                                        .then(argument("ticks", IntegerArgumentType.integer(20))
                                                .executes(Commands::periodPlayer))
                                        .then(literal("reset")
                                                .executes(Commands::periodPlayerReset)))))
                .then(admin("blindness")
                        // /controlswap blindness <enabled>  — sets the default + every team.
                        .then(argument("enabled", BoolArgumentType.bool())
                                .executes(Commands::blindnessAll))
                        // /controlswap blindness <name> <enabled>  — sets one team.
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .then(argument("enabled", BoolArgumentType.bool())
                                        .executes(Commands::blindnessOne))))
                .then(admin("treatTeamAsPlayer")
                        // /controlswap treatTeamAsPlayer — reports the current setting.
                        .executes(Commands::treatTeamAsPlayerQuery)
                        // /controlswap treatTeamAsPlayer <true|false> — selectors resolve a team to its driver.
                        .then(argument("enabled", BoolArgumentType.bool())
                                .executes(Commands::treatTeamAsPlayer)))
        );
    }

    private static GroupManager mgr() {
        return ControlSwapMod.manager();
    }

    private static int create(CommandContext<CommandSourceStack> c, String color) {
        String name = StringArgumentType.getString(c, "team");
        if (mgr().group(name) != null) return msg(c, "Group already exists.");
        // "pink" is our alias for LIGHT_PURPLE (vanilla has no PINK color name).
        ChatFormatting f = color.equalsIgnoreCase("pink") ? ChatFormatting.LIGHT_PURPLE : Group.colorByName(color);
        mgr().createGroup(name, f == null ? ChatFormatting.WHITE : f);
        return msg(c, "Created group '" + name + "'.");
    }

    private static int delete(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "team");
        return msg(c, mgr().deleteGroup(name) ? "Deleted '" + name + "'." : "No such group.");
    }

    private static int addPlayer(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        // 'controlswap' is a SUPPRESS command (EntityArgumentMixin), so these resolve real individuals.
        Collection<ServerPlayer> players = EntityArgument.getPlayers(c, "players");
        int added = 0;
        for (ServerPlayer p : players) if (mgr().addPlayer(g, p.getUUID())) added++;
        return msg(c, "Added " + added + " player(s) to '" + g.name + "'. (now " + g.order.size() + ")");
    }

    private static int removePlayer(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Collection<ServerPlayer> players = EntityArgument.getPlayers(c, "players");
        int removed = 0;
        for (ServerPlayer p : players) if (mgr().removePlayer(p.getUUID())) removed++;
        int skipped = players.size() - removed;
        return msg(c, "Removed " + removed + " player(s)."
                + (skipped > 0 ? " (" + skipped + " weren't on a team)" : ""));
    }

    private static int bench(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Collection<ServerPlayer> players = EntityArgument.getPlayers(c, "players");
        boolean bench = BoolArgumentType.getBool(c, "benched");
        int n = 0;
        for (ServerPlayer p : players) if (mgr().setBenched(p, bench)) n++;
        if (n == 0) return msg(c, "None of those players are on a team.");
        return msg(c, (bench ? "Benched " : "Un-benched ") + n + " player(s) from the rotation.");
    }

    private static int benchList(CommandContext<CommandSourceStack> c) {
        StringBuilder sb = new StringBuilder("Benched players:");
        boolean any = false;
        for (Group g : mgr().groups()) {
            List<String> names = mgr().benchedNames(g);
            if (names.isEmpty()) continue;
            any = true;
            sb.append("\n - ").append(g.name).append(": ").append(String.join(", ", names));
        }
        if (!any) sb.append(" none.");
        final String out = sb.toString();
        c.getSource().sendSuccess(() -> Component.literal(out).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int order(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        ServerPlayer p = c.getSource().getPlayerOrException();
        OrderGui.open(p, g);
        return 1;
    }

    private static int startOne(CommandContext<CommandSourceStack> c) {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        mgr().start(g);
        return msg(c, "Started '" + g.name + "'.");
    }

    private static int stopOne(CommandContext<CommandSourceStack> c) {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        mgr().stop(g);
        return msg(c, "Stopped '" + g.name + "'.");
    }

    private static int periodAll(CommandContext<CommandSourceStack> c) {
        int ticks = IntegerArgumentType.getInteger(c, "ticks");
        mgr().setPeriodTicks(ticks);
        int overrides = 0;
        for (Group g : mgr().groups()) overrides += g.memberPeriods.size();
        return msg(c, "Swap period for all teams set to " + describe(ticks) + "."
                + (overrides > 0 ? " (" + overrides + " per-player override(s) still apply — see /controlswap period)" : ""));
    }

    private static int periodOne(CommandContext<CommandSourceStack> c) {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        int ticks = IntegerArgumentType.getInteger(c, "ticks");
        mgr().setPeriodTicks(g, ticks);
        return msg(c, "Swap period for '" + g.name + "' set to " + describe(ticks) + "."
                + (g.memberPeriods.isEmpty() ? "" : " (" + g.memberPeriods.size()
                        + " per-player override(s) still apply — see /controlswap period)"));
    }

    /** /controlswap period &lt;team&gt; &lt;players&gt; &lt;ticks&gt; — one member's own turn length. */
    private static int periodPlayer(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        int ticks = IntegerArgumentType.getInteger(c, "ticks");
        Collection<ServerPlayer> players = EntityArgument.getPlayers(c, "players");
        List<String> set = new ArrayList<>();
        int skipped = 0;
        for (ServerPlayer p : players) {
            if (!g.order.contains(p.getUUID())) {
                skipped++;
                continue;
            }
            mgr().setPeriodTicks(g, p.getUUID(), ticks);
            set.add(p.getGameProfile().name());
        }
        if (set.isEmpty()) return msg(c, "None of those players are on '" + g.name + "'.");
        return msg(c, "Swap period for " + String.join(", ", set) + " on '" + g.name + "' set to "
                + describe(ticks) + "." + (skipped > 0 ? " (" + skipped + " not on that team)" : ""));
    }

    /** /controlswap period &lt;team&gt; &lt;players&gt; reset — back to the team's period. */
    private static int periodPlayerReset(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        Collection<ServerPlayer> players = EntityArgument.getPlayers(c, "players");
        List<String> cleared = new ArrayList<>();
        for (ServerPlayer p : players) {
            if (mgr().clearPeriodTicks(g, p.getUUID())) cleared.add(p.getGameProfile().name());
        }
        if (cleared.isEmpty()) return msg(c, "None of those players had their own swap period on '" + g.name + "'.");
        return msg(c, String.join(", ", cleared) + " back on '" + g.name + "'s period of "
                + describe(g.periodTicks) + ".");
    }

    /** /controlswap period — the default, each team's period, and every per-player override. */
    private static int periodList(CommandContext<CommandSourceStack> c) {
        StringBuilder sb = new StringBuilder("Swap periods (default for new teams: "
                + describe(mgr().periodTicks()) + ")");
        for (Group g : mgr().groups()) {
            sb.append("\n - ").append(g.name).append(": ").append(describe(g.periodTicks));
            for (Map.Entry<UUID, Integer> e : g.memberPeriods.entrySet()) {
                sb.append("\n     ").append(mgr().nameOf(e.getKey())).append(": ").append(describe(e.getValue()));
            }
        }
        if (mgr().groups().isEmpty()) sb.append("\n - no teams.");
        final String out = sb.toString();
        c.getSource().sendSuccess(() -> Component.literal(out).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    /** "100 ticks (5s)" — ticks are what the command takes, seconds are what players think in. */
    private static String describe(int ticks) {
        String secs = ticks % 20 == 0 ? String.valueOf(ticks / 20) : String.valueOf(ticks / 20f);
        return ticks + " ticks (" + secs + "s)";
    }

    private static int blindnessAll(CommandContext<CommandSourceStack> c) {
        boolean enabled = BoolArgumentType.getBool(c, "enabled");
        mgr().setSpectatorBlindness(enabled);
        return msg(c, "Spectator blindness for all teams " + (enabled ? "enabled." : "disabled."));
    }

    private static int blindnessOne(CommandContext<CommandSourceStack> c) {
        Group g = mgr().group(StringArgumentType.getString(c, "team"));
        if (g == null) return msg(c, "No such group.");
        boolean enabled = BoolArgumentType.getBool(c, "enabled");
        mgr().setSpectatorBlindness(g, enabled);
        return msg(c, "Spectator blindness for '" + g.name + "' " + (enabled ? "enabled." : "disabled."));
    }

    private static int treatTeamAsPlayer(CommandContext<CommandSourceStack> c) {
        boolean enabled = BoolArgumentType.getBool(c, "enabled");
        mgr().setTreatTeamAsPlayer(enabled);
        return msg(c, "treatTeamAsPlayer: " + enabled);
    }

    private static int treatTeamAsPlayerQuery(CommandContext<CommandSourceStack> c) {
        return msg(c, "treatTeamAsPlayer is currently set to: " + mgr().treatTeamAsPlayer());
    }

    private static int msg(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }
}
