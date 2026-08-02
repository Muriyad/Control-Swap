package com.controlswap.share;

import java.util.Set;

/**
 * How {@code treatTeamAsPlayer} remaps a command's targets, keyed by the command's root literal.
 *
 * <p>Lives here rather than in {@code GroupManager} because BOTH sides need it: the server applies the
 * mode when resolving targets, and the client applies it when building autofill (entity-argument
 * suggestions are computed client-side — see {@code EntityArgumentMixin}). A client that disagreed with
 * the server would hide names for commands that still work, so the table has to be one table.</p>
 *
 * <p>Plain class in {@code share}, not {@code mixin} — a non-mixin class in a {@code *.mixin} package
 * fails to class-load.</p>
 */
public final class TeamMode {

    public enum Mode {
        /** Default (give/tp/effect/kill/…): members and the team name resolve to the live driver. */
        COLLAPSE,
        /** Per-client feedback: resolve to ALL online members so spectators get it too. */
        EXPAND,
        /** No remap — target the real individual(s). Team names do not resolve. */
        SUPPRESS
    }

    // Commands that must keep targeting the real individual (never the team-collapsed driver).
    private static final Set<String> SUPPRESS_COMMANDS =
            Set.of("kick", "msg", "tell", "w", "teammsg", "spectate", "controlswap");
    // Display/feedback commands whose targets should be EVERY member (spectators are camera-locked but
    // titles/chat/sounds/particles render per-client, so collapsing to the driver would skip them).
    private static final Set<String> EXPAND_COMMANDS =
            Set.of("title", "tellraw", "playsound", "particle", "stopsound");

    public static Mode forCommand(String command) {
        if (command == null) return Mode.COLLAPSE;
        if (SUPPRESS_COMMANDS.contains(command)) return Mode.SUPPRESS;
        if (EXPAND_COMMANDS.contains(command)) return Mode.EXPAND;
        return Mode.COLLAPSE;
    }

    private TeamMode() {
    }
}
