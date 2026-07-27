package com.controlswap.mixin;

import net.minecraft.commands.arguments.selector.EntitySelector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the bare name a non-{@code @} selector was built from (null for {@code @}-selectors and
 * UUID selectors). {@code EntityArgumentMixin} matches it against team names so a team name can be
 * used as a command target.
 */
@Mixin(EntitySelector.class)
public interface EntitySelectorAccessor {
    @Accessor("playerName")
    String controlswap$playerName();
}
