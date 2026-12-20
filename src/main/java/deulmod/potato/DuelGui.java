package deulmod.potato;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

public class DuelGui {

    public static void openMainMenu(ServerPlayer player) {
        SimpleContainer container = new SimpleContainer(27);
        List<String> kits = DuelStorage.listKits();

        for (int i = 0; i < kits.size() && i < 9; i++) {
            String kit = kits.get(i);
            ItemStack rankedIcon = new ItemStack(Items.NETHERITE_SWORD);
            rankedIcon.set(DataComponents.CUSTOM_NAME, Component.literal("§6§lRanked: §e" + kit));
            container.setItem(i, rankedIcon);

            ItemStack unrankedIcon = new ItemStack(Items.DIAMOND_SWORD);
            unrankedIcon.set(DataComponents.CUSTOM_NAME, Component.literal("§b§lUnranked: §f" + kit));
            container.setItem(i + 9, unrankedIcon);

            ItemStack editIcon = new ItemStack(Items.ANVIL);
            editIcon.set(DataComponents.CUSTOM_NAME, Component.literal("§aEdit Kit Layout: §e" + kit));
            container.setItem(i + 18, editIcon);
        }

        player.openMenu(new SimpleMenuProvider((syncId, playerInv, p) -> new ChestMenu(MenuType.GENERIC_9x3, syncId, playerInv, container, 3) {
            @Override
            public void clicked(int slotId, int button, ClickType clickType, Player clicker) {
                if (slotId >= 0 && slotId < 27 && clicker instanceof ServerPlayer sp) {
                    int col = slotId % 9;
                    if (col < kits.size()) {
                        String chosenKit = kits.get(col);
                        sp.closeContainer();
                        if (slotId < 9) {
                            DuelManager.joinQueue(sp, chosenKit, true);
                        } else if (slotId < 18) {
                            DuelManager.joinQueue(sp, chosenKit, false);
                        } else {
                            openKitEditor(sp, chosenKit);
                        }
                    }
                }
            }

            @Override
            public ItemStack quickMoveStack(Player p, int index) {
                return ItemStack.EMPTY;
            }
        }, Component.literal("§8§lDuel Menu §7(Ranked / Unranked / Edit)")));
    }

    public static void openKitEditor(ServerPlayer player, String kitName) {
        if (DuelManager.isInDuel(player.getUUID())) {
            player.sendSystemMessage(Component.literal("§cYou cannot edit kits during a duel!"));
            return;
        }

        DuelStorage.saveInventoryBackup(player);
        DuelStorage.loadKit(kitName, player);

        SimpleContainer bar = new SimpleContainer(9);
        ItemStack saveBtn = new ItemStack(Items.LIME_CONCRETE);
        saveBtn.set(DataComponents.CUSTOM_NAME, Component.literal("§a§lSAVE KIT LAYOUT"));
        bar.setItem(3, saveBtn);

        ItemStack resetBtn = new ItemStack(Items.RED_CONCRETE);
        resetBtn.set(DataComponents.CUSTOM_NAME, Component.literal("§c§lRESET TO DEFAULT"));
        bar.setItem(5, resetBtn);

        player.openMenu(new SimpleMenuProvider((syncId, playerInv, p) -> new ChestMenu(MenuType.GENERIC_9x1, syncId, playerInv, bar, 1) {
            @Override
            public void clicked(int slotId, int button, ClickType clickType, Player clicker) {
                if (slotId >= 0 && slotId < 9 && clicker instanceof ServerPlayer sp) {
                    if (slotId == 3) {
                        ItemStack[] arranged = new ItemStack[sp.getInventory().getContainerSize()];
                        for (int i = 0; i < arranged.length; i++) {
                            arranged[i] = sp.getInventory().getItem(i).copy();
                        }
                        try {
                            DuelStorage.savePlayerKitLayout(sp.getUUID(), kitName, arranged);
                            sp.sendSystemMessage(Component.literal("§aSaved your custom layout for kit §b" + kitName + "§a!"));
                        } catch (Exception e) {
                            sp.sendSystemMessage(Component.literal("§cFailed to save layout: " + e.getMessage()));
                        }
                        sp.closeContainer();
                    } else if (slotId == 5) {
                        DuelStorage.deletePlayerKitLayout(sp.getUUID(), kitName);
                        sp.sendSystemMessage(Component.literal("§eReset kit §b" + kitName + " §eto server default."));
                        sp.closeContainer();
                    }
                    return;
                }
                super.clicked(slotId, button, clickType, clicker);
            }

            @Override
            public void removed(Player p) {
                super.removed(p);
                if (p instanceof ServerPlayer sp) {
                    DuelStorage.restoreInventoryBackup(sp);
                }
            }
        }, Component.literal("§8Arrange Inventory -> Click Save")));
    }
}
