package com.controlswap.mixin;

import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Whether the player is currently breaking a block ({@code isDestroyingBlock} is private).
 * Used to tell mining swings apart from air-miss swings when replaying the driver's
 * hand-cooldown for the spectator HUD.
 */
@Mixin(ServerPlayerGameMode.class)
public interface ServerPlayerGameModeAccessor {

    @Accessor("isDestroyingBlock")
    boolean controlswap$isDestroyingBlock();
}
