package vn.minecraft.rPGCore.listeners;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import vn.minecraft.rPGCore.managers.ItemManager;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class WaterFetchListener implements Listener {

    private static final String EMPTY_FLASK_ID = "alch_thermal_flask_water_empty";
    private static final String FLASK_PREFIX = "alch_thermal_flask_water_";
    private static final int CAVE_MAX_Y = 50;
    private static final long FILL_COOLDOWN_MS = 500L;

    // Dùng static để chặn double-fire ngay cả khi listener vô tình bị đăng ký trùng
    private static final Map<UUID, Long> FILL_COOLDOWNS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> LAST_FILL_TICKS = new ConcurrentHashMap<>();

    private final ItemManager itemManager;

    public WaterFetchListener(ItemManager itemManager) {
        this.itemManager = itemManager;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        FILL_COOLDOWNS.remove(uuid);
        LAST_FILL_TICKS.remove(uuid);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onFillBottle(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        // Không dùng ignoreCancelled = true vì RIGHT_CLICK_AIR mặc định đặt useInteractedBlock = DENY
        if (event.useItemInHand() == Event.Result.DENY) return;

        Player player = event.getPlayer();

        // Chặn thao tác tay phụ nếu đang cầm bình sứ để không lọt sang vanilla
        if (event.getHand() != EquipmentSlot.HAND) {
            if (event.getHand() == EquipmentSlot.OFF_HAND) {
                ItemStack offItem = player.getInventory().getItemInOffHand();
                if (offItem.getType() != Material.AIR) {
                    String offId = itemManager.getItemId(offItem);
                    if (offId != null && offId.startsWith(FLASK_PREFIX)) {
                        cancelInteract(event);
                    }
                }
            }
            return;
        }

        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getType() == Material.AIR) return;

        boolean isVanillaBottle = item.getType() == Material.GLASS_BOTTLE;
        boolean isThermalFlask = EMPTY_FLASK_ID.equals(itemManager.getItemId(item));
        if (!isVanillaBottle && !isThermalFlask) return;

        // Bỏ qua passable block (rong biển, cỏ nước...) để không trượt sang vanilla GLASS_BOTTLE
        RayTraceResult trace = player.getWorld().rayTraceBlocks(
                player.getEyeLocation(),
                player.getEyeLocation().getDirection(),
                5.0,
                FluidCollisionMode.SOURCE_ONLY,
                true
        );
        if (trace == null || trace.getHitBlock() == null) return;

        Block targetBlock = trace.getHitBlock();
        if (targetBlock.getType() == Material.WATER_CAULDRON) {
            if (isThermalFlask) {
                cancelInteract(event);
                player.sendMessage("§cKhông thể múc nước từ vạc bằng Bình Sứ Cách Nhiệt!");
            }
            return;
        }
        if (targetBlock.getType() != Material.WATER) return;
        if (targetBlock.getBlockData() instanceof Levelled levelled && levelled.getLevel() != 0) return;

        // Hủy event vanilla NGAY TRƯỚC khi kiểm tra cooldown để gói tin kép không lọt qua
        cancelInteract(event);

        UUID uuid = player.getUniqueId();
        int currentTick = Bukkit.getCurrentTick();
        long now = System.currentTimeMillis();
        Integer lastTick = LAST_FILL_TICKS.get(uuid);
        if ((lastTick != null && lastTick == currentTick) || FILL_COOLDOWNS.getOrDefault(uuid, 0L) > now) {
            return;
        }
        LAST_FILL_TICKS.put(uuid, currentTick);
        FILL_COOLDOWNS.put(uuid, now + FILL_COOLDOWN_MS);

        String waterId = resolveWaterId(targetBlock, isThermalFlask);
        ItemStack waterItem = itemManager.buildItem(waterId, 1);

        if (waterItem == null) {
            player.sendMessage("§c§l[Lỗi Hệ Thống] §fLoại nước §e'" + waterId + "' §fchưa được đăng ký trong ItemManager!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        if (item.getAmount() > 1) {
            item.setAmount(item.getAmount() - 1);
            player.getInventory().setItemInMainHand(item);
        } else {
            player.getInventory().setItemInMainHand(null);
        }

        HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(waterItem);
        for (ItemStack drop : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }

        player.updateInventory();
        player.playSound(player.getLocation(), Sound.ITEM_BOTTLE_FILL, 1f, 1f);
        if (isThermalFlask) {
            player.sendMessage("§b§l[!] §fBạn đã nạp đầy §e" + getWaterDisplayName(waterId) + " §fvào Bình Sứ Cách Nhiệt.");
        }
    }

    private void cancelInteract(PlayerInteractEvent event) {
        event.setCancelled(true);
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
    }

    private String resolveWaterId(Block waterBlock, boolean isThermalFlask) {
        String biomeName = waterBlock.getBiome().getKey().getKey().toUpperCase(Locale.ROOT);
        String prefix = isThermalFlask ? "alch_thermal_flask_water_" : "water_";

        // Ưu tiên Biển/Bờ biển trước Hang động để đáy đại dương sâu (Y < 50) vẫn ra Nước Mặn
        if (biomeName.contains("OCEAN") || biomeName.contains("BEACH") || biomeName.contains("STONY_SHORE")) {
            return prefix + "salty";
        }
        if (waterBlock.getY() < CAVE_MAX_Y
                || biomeName.contains("CAVE")
                || biomeName.contains("DEEP_DARK")
                || biomeName.contains("DRIPSTONE")) {
            return prefix + "cave";
        }
        if (biomeName.contains("RIVER")) {
            return prefix + "sweet";
        }
        return prefix + "tasteless";
    }

    private String getWaterDisplayName(String waterId) {
        return switch (waterId) {
            case "alch_thermal_flask_water_salty" -> "Nước Mặn (Biển)";
            case "alch_thermal_flask_water_cave" -> "Nước Hang Động";
            case "alch_thermal_flask_water_sweet" -> "Nước Ngọt (Sông)";
            default -> "Nước Vô Vị (Hồ)";
        };
    }
}