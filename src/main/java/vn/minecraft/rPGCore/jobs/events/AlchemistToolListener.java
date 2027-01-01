package vn.minecraft.rPGCore.jobs.events;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.ItemManager;

import java.util.HashMap;
import java.util.Locale;

public class AlchemistToolListener implements Listener {

    private static final String EMPTY_FLASK_ID = "alch_thermal_flask_water_empty";
    private static final String FLASK_PREFIX = "alch_thermal_flask_water_";
    private static final int CAVE_MAX_Y = 50;

    private final ItemManager itemManager;

    public AlchemistToolListener(ItemManager itemManager) {
        this.itemManager = itemManager;
    }

    @EventHandler
    public void onFlaskFill(PlayerInteractEvent event) {
        // Chỉ nhận click chuột phải từ tay chính để tránh double-fire với offhand
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack handItem = player.getInventory().getItemInMainHand();
        if (handItem.getType() == Material.AIR) return;

        String id = itemManager.getItemId(handItem);
        if (!EMPTY_FLASK_ID.equals(id)) return;

        // Bắt đúng block nước nguồn người chơi đang nhìn vào
        Block target = player.getTargetBlockExact(5, FluidCollisionMode.SOURCE_ONLY);
        if (target == null || target.getType() != Material.WATER) return;
        if (target.getBlockData() instanceof Levelled levelled && levelled.getLevel() != 0) return;

        event.setCancelled(true);

        String filledId = resolveWaterFlaskId(target);
        ItemStack filledFlask = itemManager.buildItem(filledId, 1);
        if (filledFlask == null) {
            RPGCore.getInstance().getLogger().warning("[AlchemistToolListener] Không tìm thấy item ID: " + filledId);
            player.sendMessage("§cLỗi cấu hình vật phẩm bình nước (" + filledId + "). Vui lòng báo Admin!");
            return;
        }

        // Chỉ trừ bình rỗng sau khi buildItem thành công
        if (handItem.getAmount() > 1) {
            handItem.setAmount(handItem.getAmount() - 1);
        } else {
            player.getInventory().setItemInMainHand(null);
        }

        HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(filledFlask);
        for (ItemStack drop : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }

        player.playSound(player.getLocation(), Sound.ITEM_BOTTLE_FILL, 1.0f, 1.0f);
        player.sendMessage("§b§l[!] §fBạn đã nạp đầy §e" + getWaterDisplayName(filledId) + " §fvào Bình Sứ Cách Nhiệt.");
    }

    /**
     * Tạm khóa uống trực tiếp bình sứ cách nhiệt nguyên liệu (đặc biệt alch_thermal_flask_water_sweet đang là HONEY_BOTTLE)
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPreventRawFlaskConsume(PlayerItemConsumeEvent event) {
        ItemStack item = event.getItem();
        if (item == null || item.getType() == Material.AIR) return;

        String id = itemManager.getItemId(item);
        if (id != null && id.startsWith(FLASK_PREFIX)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cBình sứ cách nhiệt dùng để pha chế thuốc, không thể uống trực tiếp!");
        }
    }

    private String resolveWaterFlaskId(Block waterBlock) {
        String biomeKey = waterBlock.getBiome().getKey().getKey().toLowerCase(Locale.ROOT);

        // Ưu tiên Biển/Bờ biển trước Hang động để đáy đại dương sâu (Y < 50) vẫn ra Nước Mặn
        if (biomeKey.contains("ocean") || biomeKey.contains("beach") || biomeKey.contains("stony_shore")) {
            return "alch_thermal_flask_water_salty";
        }
        if (waterBlock.getY() < CAVE_MAX_Y || biomeKey.contains("cave") || biomeKey.equals("deep_dark")) {
            return "alch_thermal_flask_water_cave";
        }
        if (biomeKey.contains("river")) {
            return "alch_thermal_flask_water_sweet";
        }
        return "alch_thermal_flask_water_tasteless";
    }

    private String getWaterDisplayName(String filledId) {
        return switch (filledId) {
            case "alch_thermal_flask_water_salty" -> "Nước Mặn (Biển)";
            case "alch_thermal_flask_water_cave" -> "Nước Hang Động";
            case "alch_thermal_flask_water_sweet" -> "Nước Ngọt (Sông)";
            default -> "Nước Vô Vị (Hồ)";
        };
    }
}