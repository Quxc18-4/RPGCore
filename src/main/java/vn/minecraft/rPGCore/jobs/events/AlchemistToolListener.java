package vn.minecraft.rPGCore.jobs.events;

import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.managers.ItemManager;

public class AlchemistToolListener implements Listener {

    private static final String FLASK_PREFIX = "alch_thermal_flask_water_";

    private final ItemManager itemManager;

    public AlchemistToolListener(ItemManager itemManager) {
        this.itemManager = itemManager;
    }

    /**
     * Tạm khóa uống trực tiếp bình sứ cách nhiệt nguyên liệu
     * (đặc biệt alch_thermal_flask_water_sweet đang là HONEY_BOTTLE).
     * Logic múc nước đã gom duy nhất về WaterFetchListener.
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
}