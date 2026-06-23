package com.controlswap.game;

/**
 * Marks the brief window, on the server thread, while a player chat message is being broadcast.
 *
 * <p>While a game runs, {@code PlayerMixin} rewrites a participant's {@code getDisplayName()} to the
 * team name so vanilla death/advancement messages read with the team. Chat is built the same way
 * ({@code ChatType.bind(CHAT, player)} → {@code player.getDisplayName()}), which would make chat
 * show the team name too. We don't want that — chat should be per-player. So
 * {@code ServerGamePacketListenerMixin} sets this flag around {@code broadcastChatMessage} and
 * {@code PlayerMixin} leaves the real (vanilla) display name in place while it's set.</p>
 */
public final class ChatNameContext {
    private static final ThreadLocal<Boolean> BROADCASTING = ThreadLocal.withInitial(() -> false);

    private ChatNameContext() {
    }

    public static void begin() {
        BROADCASTING.set(true);
    }

    public static void end() {
        BROADCASTING.set(false);
    }

    public static boolean active() {
        return BROADCASTING.get();
    }
}
