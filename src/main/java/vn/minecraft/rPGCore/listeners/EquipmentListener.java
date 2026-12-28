package vn.minecraft.rPGCore.listeners;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil;
import vn.minecraft.rPGCore.player.PlayerManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

public class EquipmentListener implements Listener {

    private final PlayerManager playerManager;

    public EquipmentListener(PlayerManager playerManager) {
        this.playerManager = playerManager;
    }

    // 1. CHẶN MẶC GIÁP / ĐỠ KHIÊN BẰNG CHUỘT PHẢI KHI CẦM TRÊN TAY
    @EventHandler
    public void onRightClickEquip(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = event.getItem();
        if (item == null || (!isArmor(item.getType()) && item.getType() != Material.SHIELD)) return;

        Player player = event.getPlayer();
        if (!canPlayerUse(player, item)) {
            event.setCancelled(true);
            player.updateInventory();
        } else if (isArmor(item.getType())) {
            scheduleStatsUpdate(player);
        }
    }

    // 2. CHẶN ĐỔI TAY PHỤ BẰNG PHÍM F VÀ CẬP NHẬT CHỈ SỐ (vd: Round Shield offhand)
    @EventHandler(ignoreCancelled = true)
    public void onSwapOffhand(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!canPlayerUse(player, event.getOffHandItem()) || !canPlayerUse(player, event.getMainHandItem())) {
            event.setCancelled(true);
            return;
        }
        scheduleStatsUpdate(player);
    }

    // 3. CHẶN KÉO THẢ, SHIFT-CLICK, PHÍM SỐ VÀ PHÍM F TRONG INVENTORY
    @EventHandler(ignoreCancelled = true)
    public void onEquipItem(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        // Chặn Shift-Click (Mặc nhanh giáp)
        if (event.getClick() == ClickType.SHIFT_LEFT || event.getClick() == ClickType.SHIFT_RIGHT) {
            ItemStack clickedItem = event.getCurrentItem();
            if (clickedItem != null && isArmor(clickedItem.getType())) {
                if (!canPlayerUse(player, clickedItem)) {
                    event.setCancelled(true);
                    return;
                }
            }
        }

        // Chặn Kéo Thả hoặc Phím Số (1-9) trực tiếp vào ô Giáp
        if (event.getSlotType() == InventoryType.SlotType.ARMOR) {
            ItemStack cursorItem = event.getCursor();
            if (cursorItem != null && cursorItem.getType() != Material.AIR) {
                if (!canPlayerUse(player, cursorItem)) {
                    event.setCancelled(true);
                    return;
                }
            }
            if (event.getClick() == ClickType.NUMBER_KEY) {
                int hotbarButton = event.getHotbarButton();
                if (hotbarButton >= 0 && hotbarButton < 9) {
                    ItemStack hotbarItem = player.getInventory().getItem(hotbarButton);
                    if (hotbarItem != null && hotbarItem.getType() != Material.AIR && !canPlayerUse(player, hotbarItem)) {
                        event.setCancelled(true);
                        return;
                    }
                }
            }
        }

        // Chặn Kéo Thả hoặc Phím Số (1-9) trực tiếp vào ô tay phụ (slot 40)
        if (event.getClickedInventory() == player.getInventory() && event.getSlot() == 40) {
            ItemStack cursorItem = event.getCursor();
            if (cursorItem != null && cursorItem.getType() != Material.AIR) {
                if (!canPlayerUse(player, cursorItem)) {
                    event.setCancelled(true);
                    return;
                }
            }
            if (event.getClick() == ClickType.NUMBER_KEY) {
                int hotbarButton = event.getHotbarButton();
                if (hotbarButton >= 0 && hotbarButton < 9) {
                    ItemStack hotbarItem = player.getInventory().getItem(hotbarButton);
                    if (hotbarItem != null && hotbarItem.getType() != Material.AIR && !canPlayerUse(player, hotbarItem)) {
                        event.setCancelled(true);
                        return;
                    }
                }
            }
        }

        // Chặn nhấn phím F khi đang trỏ chuột vào món đồ trong túi
        if (event.getClick() == ClickType.SWAP_OFFHAND) {
            ItemStack current = event.getCurrentItem();
            if (current != null && current.getType() != Material.AIR && !canPlayerUse(player, current)) {
                event.setCancelled(true);
                return;
            }
        }

        // Chỉ quét lại chỉ số khi thao tác thực sự có thể làm thay đổi giáp, tay chính hoặc tay phụ
        if (mayChangeEquipment(event, player)) {
            scheduleStatsUpdate(player);
        }
    }

    // 4. KHI CUỘN CHUỘT ĐỔI VŨ KHÍ -> CẬP NHẬT CHỈ SỐ
    @EventHandler
    public void onWeaponSwap(PlayerItemHeldEvent event) {
        scheduleStatsUpdate(event.getPlayer());
    }

    private void scheduleStatsUpdate(Player player) {
        Bukkit.getScheduler().runTaskLater(RPGCore.getInstance(), () -> {
            if (!player.isOnline()) return;
            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer != null) rpgPlayer.updateEquipmentStats();
        }, 1L);
    }

    private boolean mayChangeEquipment(InventoryClickEvent event, Player player) {
        if (event.getSlotType() == InventoryType.SlotType.ARMOR) return true;
        if (event.getClickedInventory() == player.getInventory() && event.getSlot() == 40) return true;
        if (event.getClick() == ClickType.SWAP_OFFHAND) return true;

        int heldSlot = player.getInventory().getHeldItemSlot();
        if (event.getClickedInventory() == player.getInventory() && event.getSlot() == heldSlot) return true;

        ClickType click = event.getClick();
        if (click == ClickType.NUMBER_KEY && event.getHotbarButton() == heldSlot) return true;

        if (click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT) {
            ItemStack current = event.getCurrentItem();
            if (current == null || current.getType() == Material.AIR) return false;
            if (isArmor(current.getType())) return true;
            // Shift-click đồ vào túi khi tay chính đang trống có thể đẩy vào ô hotbar đang cầm
            return player.getInventory().getItemInMainHand().getType() == Material.AIR;
        }

        if (click == ClickType.DOUBLE_CLICK) {
            ItemStack cursor = event.getCursor();
            ItemStack mainHand = player.getInventory().getItemInMainHand();
            return cursor != null && mainHand.getType() != Material.AIR && cursor.isSimilar(mainHand);
        }

        return false;
    }

    // ==============================================
    // HÀM KIỂM TRA TỔNG HỢP: CLASS & LEVEL LOCK (PDC + FALLBACK LORE)
    // ==============================================
    public boolean canPlayerUse(Player player, ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return true;

        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        RPGClass currentClass = rpgPlayer != null ? rpgPlayer.getCurrentClass() : null;
        String pClassId = currentClass != null ? currentClass.getId() : "none";
        String pClassName = (currentClass != null && currentClass.getDisplayName() != null)
                ? ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', currentClass.getDisplayName()))
                : "None";

        if (!EquipmentTagUtil.canEquipForStats(pClassId, pClassName, item)) {
            sendWarning(player, "§c§l[!] §fBạn không thể sử dụng trang bị của Chức Nghiệp khác!");
            return false;
        }

        int reqLevel = EquipmentTagUtil.getReqLevel(item);
        if (player.getLevel() < reqLevel) {
            sendWarning(player, "§c§l[!] §fTrình độ của bạn chưa đủ! (Yêu cầu cấp " + reqLevel + ")");
            return false;
        }

        return true;
    }

    // ==============================================
    // HÀM GỬI CẢNH BÁO CHỐNG SPAM (2 TICK)
    // ==============================================
    private void sendWarning(Player player, String message) {
        if (!player.hasMetadata("Eq_Warn_Cooldown")) {
            player.sendMessage(message);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);

            player.setMetadata("Eq_Warn_Cooldown", new FixedMetadataValue(RPGCore.getInstance(), true));
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (player.hasMetadata("Eq_Warn_Cooldown")) {
                        player.removeMetadata("Eq_Warn_Cooldown", RPGCore.getInstance());
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), 2L);
        }
    }

    private boolean isArmor(Material m) {
        String n = m.name();
        return n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS");
    }
}