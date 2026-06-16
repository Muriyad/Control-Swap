package com.controlswap.gui;

import com.controlswap.ControlSwapMod;
import com.controlswap.game.Group;
import com.mojang.authlib.GameProfile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.UUID;

/**
 * A server-side chest GUI (works with a vanilla client) for reordering a group's
 * rotation. The top row shows player heads in rotation order; left-click moves a
 * head earlier, right-click moves it later. Changes apply live.
 */
public class OrderGui {

    public static void open(ServerPlayer viewer, Group group) {
        SimpleContainer container = new SimpleContainer(27);
        viewer.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new OrderMenu(id, inv, container, group, (ServerPlayer) p),
                Component.literal("Order: " + group.name)
                        .withStyle(group.color == null ? ChatFormatting.WHITE : group.color)
        ));
    }

    public static class OrderMenu extends ChestMenu {
        private final SimpleContainer container;
        private final Group group;
        private final ServerPlayer viewer;

        public OrderMenu(int id, Inventory playerInv, SimpleContainer container, Group group, ServerPlayer viewer) {
            super(MenuType.GENERIC_9x3, id, playerInv, container, 3);
            this.container = container;
            this.group = group;
            this.viewer = viewer;
            rebuild();
        }

        private void rebuild() {
            for (int i = 0; i < container.getContainerSize(); i++) container.setItem(i, ItemStack.EMPTY);
            for (int i = 0; i < group.order.size() && i < 9; i++) {
                container.setItem(i, head(group.order.get(i), i));
            }
            ItemStack hint = new ItemStack(Items.PAPER);
            hint.set(DataComponents.CUSTOM_NAME,
                    Component.literal("Left-click = earlier  |  Right-click = later")
                            .withStyle(ChatFormatting.YELLOW));
            container.setItem(22, hint);
            broadcastChanges();
        }

        private ItemStack head(UUID uuid, int index) {
            ItemStack head = new ItemStack(Items.PLAYER_HEAD);
            MinecraftServer srv = viewer.level().getServer();
            ServerPlayer p = srv != null ? srv.getPlayerList().getPlayer(uuid) : null;
            String pname = p != null ? p.getGameProfile().name() : uuid.toString().substring(0, 8);
            GameProfile profile = p != null ? p.getGameProfile() : new GameProfile(uuid, pname);
            head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile));
            head.set(DataComponents.CUSTOM_NAME,
                    Component.literal("#" + (index + 1) + "  " + pname).withStyle(ChatFormatting.WHITE));
            return head;
        }

        @Override
        public void clicked(int slotId, int button, ContainerInput input, Player player) {
            // Only the head row is interactive. Everything else is swallowed so no
            // items can be inserted or removed (this GUI never touches real items).
            int count = Math.min(9, group.order.size());
            if (slotId >= 0 && slotId < count) {
                // Remember who is actually driving by UUID — reordering the list must not
                // change which player drives, or the live driver would be demoted to a
                // spectator (and the player now at currentIndex, still a spectator, would be
                // treated as driver), leaving the whole team stuck as spectators.
                UUID driverId = group.running ? group.currentDriver() : null;
                if (button == 0 && slotId > 0) {
                    Collections.swap(group.order, slotId, slotId - 1);
                } else if (button == 1 && slotId < group.order.size() - 1) {
                    Collections.swap(group.order, slotId, slotId + 1);
                }
                if (driverId != null) {
                    int idx = group.order.indexOf(driverId);
                    if (idx >= 0) group.currentIndex = idx;
                }
                ControlSwapMod.manager().save();
                rebuild();
            }
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }
}
