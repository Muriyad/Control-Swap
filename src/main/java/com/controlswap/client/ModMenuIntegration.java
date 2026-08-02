package com.controlswap.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

/**
 * Puts a config button on Control Swap's ModMenu entry.
 *
 * <p>ModMenu is a {@code compileOnly} dependency and is NOT required: Fabric only loads an entrypoint
 * class when the mod owning that entrypoint key is present, so without ModMenu installed this class is
 * never touched and nothing here can fail to link. The {@code /controlswap countdown} command reaches
 * the same settings for players who don't have it.</p>
 */
@Environment(EnvType.CLIENT)
public class ModMenuIntegration implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return ControlSwapConfigScreen::new;
    }
}
