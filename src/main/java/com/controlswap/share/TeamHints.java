package com.controlswap.share;

import java.util.List;
import java.util.Set;

/**
 * The client's copy of what {@code treatTeamAsPlayer} currently hides: the player names that are no
 * longer individually addressable, and the running team names to offer instead.
 *
 * <p>Needed because entity-argument autofill is built CLIENT-side — vanilla's {@code EntityArgument}
 * implements {@code listSuggestions} itself, so the client answers it locally from its own tab list
 * instead of asking the server. There is no {@code GroupManager} in a remote client's JVM, which is
 * why the filtering silently only ever worked for the host (whose integrated server shares the JVM).
 * The server pushes this instead ({@code TeamHintsPayload}).</p>
 *
 * <p>Read from the common {@code EntityArgumentMixin}, so this stays a plain holder with no
 * client-only types — and in {@code share}, never a {@code *.mixin} package.</p>
 */
public final class TeamHints {

    // Written on the netty/client thread, read on whichever thread builds suggestions.
    private static volatile List<String> teams = List.of();
    private static volatile Set<String> members = Set.of();

    public static void update(List<String> newTeams, List<String> newMembers) {
        teams = List.copyOf(newTeams);
        members = Set.copyOf(newMembers);
    }

    /** Disconnecting must drop these, or one world's teams would haunt the next one's autofill. */
    public static void clear() {
        teams = List.of();
        members = Set.of();
    }

    /** Nothing to rewrite when no team is running (or treatTeamAsPlayer is off — server sends empty). */
    public static boolean active() {
        return !teams.isEmpty() || !members.isEmpty();
    }

    public static List<String> teams() {
        return teams;
    }

    public static boolean hidden(String name) {
        return members.contains(name);
    }

    private TeamHints() {
    }
}
