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

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * A server-side double-chest GUI (works with a vanilla client) for reordering a group's
 * rotation. Members are grouped into up to three stacked sections, each a labelled glass-pane
 * header followed by a row of heads:
 * <ul>
 *   <li><b>Active</b> — online members in the rotation; left-click a head to move it earlier,
 *       right-click to move it later. Only these are interactive.</li>
 *   <li><b>Offline</b> — members still in the rotation but logged off (shown only when any exist).</li>
 *   <li><b>Benched</b> — members removed via {@code /controlswap bench} (shown only when any exist).</li>
 * </ul>
 * Each row holds 9 heads; when a section has more it shows 7 with ◀ / ▶ arrows on the ends that
 * scroll the row (the arrows appear only when there's more to see in that direction). Changes apply
 * live.
 */
public class OrderGui {

    private static final int ROW = 9;

    public static void open(ServerPlayer viewer, Group group) {
        SimpleContainer container = new SimpleContainer(54);
        viewer.openMenu(new SimpleMenuProvider(
                (id, inv, p) -> new OrderMenu(id, inv, container, group, (ServerPlayer) p),
                Component.literal("Order: " + group.name)
                        .withStyle(group.color == null ? ChatFormatting.WHITE : group.color)
        ));
    }

    public static class OrderMenu extends ChestMenu {
        private enum Category { ACTIVE, OFFLINE, BENCHED }

        private final SimpleContainer container;
        private final Group group;
        private final ServerPlayer viewer;

        // Per-section horizontal scroll offsets (first visible index into each category's list).
        private int activeOffset = 0;
        private int offlineOffset = 0;
        private int benchedOffset = 0;

        // Rebuilt each render: container slot → action.
        private final Map<Integer, Integer> activeSlotPos = new HashMap<>(); // slot → index in activeFull
        private final Map<Integer, Runnable> arrowActions = new HashMap<>();   // slot → scroll action
        private List<Integer> activeFull = new ArrayList<>();                  // order indices, online & not benched

        public OrderMenu(int id, Inventory playerInv, SimpleContainer container, Group group, ServerPlayer viewer) {
            super(MenuType.GENERIC_9x6, id, playerInv, container, 6);
            this.container = container;
            this.group = group;
            this.viewer = viewer;
            rebuild();
        }

        private boolean online(UUID u) {
            MinecraftServer srv = viewer.level().getServer();
            return srv != null && srv.getPlayerList().getPlayer(u) != null;
        }

        /** Resolve a member's name via the manager's cache so offline members still read properly. */
        private String name(UUID uuid) {
            return ControlSwapMod.manager().nameOf(uuid);
        }

        private void rebuild() {
            for (int i = 0; i < container.getContainerSize(); i++) container.setItem(i, ItemStack.EMPTY);
            activeSlotPos.clear();
            arrowActions.clear();

            // Categorise members (preserving rotation order within each bucket).
            activeFull = new ArrayList<>();
            List<Integer> offline = new ArrayList<>();
            List<Integer> benched = new ArrayList<>();
            for (int i = 0; i < group.order.size(); i++) {
                UUID u = group.order.get(i);
                if (group.benched.contains(u)) benched.add(i);
                else if (online(u)) activeFull.add(i);
                else offline.add(i);
            }

            int row = 0;
            header(row * ROW, Component.literal("Active  (left-click: earlier, right-click: later)")
                    .withStyle(ChatFormatting.GREEN));
            renderRow((row + 1) * ROW, activeFull, activeOffset, v -> activeOffset = v, Category.ACTIVE);
            row += 2;

            // Offline and benched sections appear only when populated.
            if (!offline.isEmpty()) {
                header(row * ROW, Component.literal("Offline").withStyle(ChatFormatting.GRAY));
                renderRow((row + 1) * ROW, offline, offlineOffset, v -> offlineOffset = v, Category.OFFLINE);
                row += 2;
            }
            if (!benched.isEmpty()) {
                header(row * ROW, Component.literal("Benched").withStyle(ChatFormatting.RED));
                renderRow((row + 1) * ROW, benched, benchedOffset, v -> benchedOffset = v, Category.BENCHED);
                row += 2;
            }

            broadcastChanges();
        }

        /** Fill a 9-slot header row with gray panes, every one carrying the (always-set) label. */
        private void header(int rowStart, Component label) {
            for (int i = rowStart; i < rowStart + ROW; i++) {
                ItemStack pane = new ItemStack(Items.STAINED_GLASS_PANE.gray());
                pane.set(DataComponents.CUSTOM_NAME, label);
                container.setItem(i, pane);
            }
        }

        /**
         * Render one category's heads into a row, scrolled by {@code offset}. With 9 or fewer members
         * the whole row is heads; with more, 7 heads show between ◀ / ▶ arrows that page the window by
         * one (each arrow present only when there's more in that direction).
         */
        private void renderRow(int rowStart, List<Integer> orderIdx, int offset, IntConsumer setOffset, Category cat) {
            boolean scroll = orderIdx.size() > ROW;
            int capacity = scroll ? ROW - 2 : ROW;       // reserve both ends for arrows when scrolling
            int maxOffset = Math.max(0, orderIdx.size() - capacity);
            int off = Math.min(Math.max(0, offset), maxOffset);
            if (off != offset) setOffset.accept(off);    // clamp the persisted offset
            int firstSlot = rowStart + (scroll ? 1 : 0);

            for (int k = 0; k < capacity; k++) {
                int idx = off + k;
                if (idx >= orderIdx.size()) break;
                UUID u = group.order.get(orderIdx.get(idx));
                int slot = firstSlot + k;
                Component label = switch (cat) {
                    case ACTIVE -> Component.literal("#" + (idx + 1) + "  " + name(u)).withStyle(ChatFormatting.WHITE);
                    case OFFLINE -> Component.literal(name(u) + "  (offline)").withStyle(ChatFormatting.DARK_GRAY);
                    case BENCHED -> Component.literal(name(u) + "  (benched)").withStyle(ChatFormatting.GRAY);
                };
                container.setItem(slot, head(u, label));
                if (cat == Category.ACTIVE) activeSlotPos.put(slot, idx);
            }

            if (scroll) {
                final int cur = off;
                if (cur > 0) {
                    container.setItem(rowStart, arrow(Component.literal("◀  Scroll left").withStyle(ChatFormatting.YELLOW)));
                    arrowActions.put(rowStart, () -> setOffset.accept(cur - 1));
                }
                if (cur + capacity < orderIdx.size()) {
                    container.setItem(rowStart + ROW - 1, arrow(Component.literal("Scroll right  ▶").withStyle(ChatFormatting.YELLOW)));
                    arrowActions.put(rowStart + ROW - 1, () -> setOffset.accept(cur + 1));
                }
            }
        }

        private ItemStack arrow(Component name) {
            ItemStack a = new ItemStack(Items.ARROW);
            a.set(DataComponents.CUSTOM_NAME, name);
            return a;
        }

        private ItemStack head(UUID uuid, Component name) {
            ItemStack head = new ItemStack(Items.PLAYER_HEAD);
            MinecraftServer srv = viewer.level().getServer();
            ServerPlayer p = srv != null ? srv.getPlayerList().getPlayer(uuid) : null;
            GameProfile profile = p != null ? p.getGameProfile() : new GameProfile(uuid, name(uuid));
            head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile));
            head.set(DataComponents.CUSTOM_NAME, name);
            return head;
        }

        @Override
        public void clicked(int slotId, int button, ContainerInput input, Player player) {
            // Scroll arrows first, then active-rotation heads. Everything else (headers, offline/
            // benched heads, player inventory) is swallowed so no items can be moved.
            Runnable scroll = arrowActions.get(slotId);
            if (scroll != null) {
                scroll.run();
                rebuild();
                return;
            }
            Integer pos = activeSlotPos.get(slotId);
            if (pos == null) return;

            // Remember who is actually driving by UUID — reordering the list must not change which
            // player drives, or the live driver would be demoted to a spectator (and the player now
            // at currentIndex, still a spectator, treated as driver), leaving the team stuck.
            UUID driverId = group.running ? group.currentDriver() : null;
            if (button == 0 && pos > 0) {
                Collections.swap(group.order, activeFull.get(pos), activeFull.get(pos - 1));
            } else if (button == 1 && pos < activeFull.size() - 1) {
                Collections.swap(group.order, activeFull.get(pos), activeFull.get(pos + 1));
            }
            if (driverId != null) {
                int idx = group.order.indexOf(driverId);
                if (idx >= 0) group.currentIndex = idx;
            }
            ControlSwapMod.manager().save();
            rebuild();
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }
}
