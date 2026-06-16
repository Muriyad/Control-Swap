package com.controlswap.client;

import com.controlswap.net.BossFacesPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Latest driver/next faces to draw on each Control Swap boss bar, keyed by bar id. */
@Environment(EnvType.CLIENT)
public final class BossFacesState {
    private static final long STALE_MS = 2000;

    public record Faces(UUID driver, UUID next, long received) {}

    private static final Map<UUID, Faces> BY_BAR = new ConcurrentHashMap<>();

    private BossFacesState() {
    }

    public static void update(BossFacesPayload p) {
        BY_BAR.put(p.barId(), new Faces(p.driver(), p.next(), System.currentTimeMillis()));
    }

    /** Returns the faces for a boss bar, or null if none/stale (so non-ours bars are untouched). */
    public static Faces get(UUID barId) {
        Faces f = BY_BAR.get(barId);
        if (f == null) return null;
        if (System.currentTimeMillis() - f.received() > STALE_MS) {
            BY_BAR.remove(barId);
            return null;
        }
        return f;
    }
}
