package com.controlswap.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * <b>Debug build only.</b> Vanilla's own count of {@code ServerboundMovePlayerPacket}s received from
 * this connection — a monotonic counter bumped once per packet in {@code handleMovePlayer} and never
 * reset (verified in the 26.2 bytecode: one increment site, no store of 0).
 *
 * <p>The jitter tracer samples it once per server tick, so the per-tick delta answers the single most
 * important question about a stuttering spectator camera: <em>is the driver's own position/rotation
 * stream arriving one packet per server tick?</em> A driver client sends exactly one per client tick
 * ({@code LocalPlayer.sendPosition}), so a healthy stream reads 1,1,1,1. A 0,2,1,0,2 pattern means
 * the server is sampling a value that only moved every other tick — content jitter that no amount of
 * client-side smoothing on our end can undo, because the numbers we ship were already stale.</p>
 */
@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerAccessor {
    @Accessor("receivedMovePacketCount")
    int controlswap$receivedMovePacketCount();
}
