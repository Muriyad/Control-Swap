package com.controlswap.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;

/**
 * The ModMenu config screen. Extends {@link OptionsSubScreen} so it inherits the vanilla options
 * layout, scrolling list and Done button rather than reimplementing them — the settings then look and
 * behave exactly like the ones in the audio menu, which is where the volume slider also lives.
 */
@Environment(EnvType.CLIENT)
public class ControlSwapConfigScreen extends OptionsSubScreen {

    public ControlSwapConfigScreen(Screen lastScreen) {
        super(lastScreen, Minecraft.getInstance().options, Component.translatable("options.controlswap.title"));
    }

    @Override
    protected void addOptions() {
        this.list.addSmall(ControlSwapOptions.swapOnCountdown(), ControlSwapOptions.swapOffCountdown());
        this.list.addBig(ControlSwapOptions.volume());
    }
}
