package vn.minecraft.rPGCore.managers;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.brewing.BrewingEngine;
import vn.minecraft.rPGCore.brewing.PotionData;
import vn.minecraft.rPGCore.database.MongoManager;
import vn.minecraft.rPGCore.managers.ItemManager.ItemData;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class BrewingManager implements Listener {

    private static final long CONSUMED_GUARD_TTL_MS = 60_000L;
    private static final String THERMAL_FLASK_EMPTY_ID = "alch_thermal_flask_water_empty";
    private static final Map<String, String> PE_NAMES = createPotionEffectNames();

    private final JavaPlugin plugin;
    private final ItemManager itemManager;
    private final BrewingEngine engine;
    private final MongoCollection<Document> collection;

    private final NamespacedKey ALCH_USES_KEY;
    private final NamespacedKey POTION_UUID_KEY;
    private final NamespacedKey POTION_RUINED_KEY;
    private final NamespacedKey POTION_ENHANCED_KEY;

    public static final String GUI_NAME = "§5§lVạc Pha Chế Thần Bí";

    private final int[] HERB_SLOTS = {10, 11, 12, 19, 20, 21};
    private final int[] SPICE_SLOTS = {37, 38, 39};
    private final int WATER_SLOT = 23;
    private final int SOLVENT_SLOT = 25;
    private final int BUTTON_SLOT = 41;
    private final int OUTPUT_SLOT = 43;

    private final Map<UUID, Long> clickCooldowns = new ConcurrentHashMap<>();
    // Cache chống race giữa lúc vừa savePotionToDB async và lúc uống ngay sau đó
    private final Map<String, PotionData> pendingPotions = new ConcurrentHashMap<>();
    // Guard chặn dupe/hồi sinh document khi task save async vẫn đang chạy
    private final Map<String, Long> consumedUuids = new ConcurrentHashMap<>();

    public BrewingManager(JavaPlugin plugin, ItemManager itemManager) {
        this.plugin = plugin;
        this.itemManager = itemManager;
        this.engine = new BrewingEngine();
        this.collection = MongoManager.getInstance().getDatabase().getCollection("potions");

        this.ALCH_USES_KEY = new NamespacedKey(plugin, "alch_uses");
        this.POTION_UUID_KEY = new NamespacedKey(plugin, "potion_uuid");
        this.POTION_RUINED_KEY = new NamespacedKey(plugin, "potion_ruined");
        this.POTION_ENHANCED_KEY = new NamespacedKey(plugin, "potion_enhanced");

        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private static Map<String, String> createPotionEffectNames() {
        Map<String, String> names = new HashMap<>();
        names.put("WATER_BREATHING", "Thở Dưới Nước");
        names.put("JUMP_BOOST", "Nhảy Cao");
        names.put("JUMP", "Nhảy Cao");
        names.put("FIRE_RESISTANCE", "Kháng Lửa");
        names.put("INVISIBILITY", "Tàng Hình");
        names.put("SPEED", "Tốc Độ");
        names.put("SLOWNESS", "Làm Chậm");
        names.put("SLOW", "Làm Chậm");
        names.put("HASTE", "Nhanh Nhẹn");
        names.put("FAST_DIGGING", "Nhanh Nhẹn");
        names.put("MINING_FATIGUE", "Mệt Mỏi");
        names.put("SLOW_DIGGING", "Mệt Mỏi");
        names.put("STRENGTH", "Sức Mạnh");
        names.put("INCREASE_DAMAGE", "Sức Mạnh");
        names.put("INSTANT_HEALTH", "Hồi Máu");
        names.put("HEAL", "Hồi Máu");
        names.put("INSTANT_DAMAGE", "Sát Thương");
        names.put("HARM", "Sát Thương");
        names.put("NAUSEA", "Buồn Nôn");
        names.put("CONFUSION", "Buồn Nôn");
        names.put("REGENERATION", "Hồi Sinh Lực");
        names.put("RESISTANCE", "Kháng Cự");
        names.put("DAMAGE_RESISTANCE", "Kháng Cự");
        names.put("BLINDNESS", "Mù Lòa");
        names.put("DARKNESS", "Bóng Tối");
        names.put("NIGHT_VISION", "Nhìn Trong Đêm");
        names.put("HUNGER", "Đói Khát");
        names.put("WEAKNESS", "Yếu Ớt");
        names.put("POISON", "Trúng Độc");
        names.put("WITHER", "Khô Héo");
        names.put("HEALTH_BOOST", "Tăng Máu");
        names.put("ABSORPTION", "Hấp Thụ");
        names.put("SATURATION", "No Nê");
        names.put("GLOWING", "Phát Sáng");
        names.put("LEVITATION", "Lơ Lửng");
        names.put("LUCK", "May Mắn");
        names.put("UNLUCK", "Xui Xẻo");
        names.put("SLOW_FALLING", "Rơi Chậm");
        names.put("CONDUIT_POWER", "Sức Mạnh Vỏ Ốc");
        names.put("DOLPHINS_GRACE", "Duyên Dáng");
        names.put("BAD_OMEN", "Điềm Gở");
        names.put("HERO_OF_THE_VILLAGE", "Anh Hùng Làng");
        names.put("RAID_OMEN", "Điềm Đột Kích");
        names.put("TRIAL_OMEN", "Điềm Thử Thách");
        names.put("INFESTED", "Ký Sinh");
        names.put("OOZING", "Rỉ Nhựa");
        names.put("WEAVING", "Tơ Nhện");
        names.put("WIND_CHARGED", "Tích Phong");
        return Collections.unmodifiableMap(names);
    }

    // --- HÀM HELPER: TRỪ ĐỘ BỀN AN TOÀN (KHÔNG XÓA CẢ STACK) ---
    private void reduceToolDurability(Player player, int invSlot, int maxUses) {
        ItemStack item = player.getInventory().getItem(invSlot);
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return;

        if (item.getAmount() > 1) {
            ItemStack remaining = item.clone();
            remaining.setAmount(item.getAmount() - 1);
            player.getInventory().setItem(invSlot, remaining);

            ItemStack single = item.clone();
            single.setAmount(1);
            ItemStack damaged = applyDurabilityUse(player, single, maxUses);
            if (damaged != null) {
                giveOrDrop(player, damaged);
            }
        } else {
            ItemStack damaged = applyDurabilityUse(player, item, maxUses);
            player.getInventory().setItem(invSlot, damaged);
        }
    }

    private ItemStack applyDurabilityUse(Player player, ItemStack singleItem, int maxUses) {
        ItemMeta meta = singleItem.getItemMeta();
        if (meta == null) return singleItem;

        int uses = meta.getPersistentDataContainer().getOrDefault(ALCH_USES_KEY, PersistentDataType.INTEGER, 0) + 1;
        if (uses >= maxUses) {
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
            player.sendMessage("§c§l[!] §cMuôi Trộn Bạc Cổ của bạn đã vỡ nát sau thời gian dài sử dụng!");
            return null;
        }
        meta.getPersistentDataContainer().set(ALCH_USES_KEY, PersistentDataType.INTEGER, uses);
        List<String> lore = (meta.hasLore() && meta.getLore() != null)
                ? new ArrayList<>(meta.getLore())
                : new ArrayList<>();
        lore.removeIf(l -> l.contains("Độ bền:"));
        lore.add("§fĐộ bền: §a" + (maxUses - uses) + "§8/§a" + maxUses);
        meta.setLore(lore);
        singleItem.setItemMeta(meta);
        return singleItem;
    }

    private boolean isThermalFlaskWaterId(String id) {
        return id != null
                && id.startsWith("alch_thermal_flask_water_")
                && !id.equals(THERMAL_FLASK_EMPTY_ID);
    }

    private boolean isWaterBaseId(String id) {
        return id != null && (id.startsWith("water_") || isThermalFlaskWaterId(id));
    }

    private boolean isBlockedRuinedTag(String tag) {
        if (tag == null) return true;
        String lower = tag.toLowerCase(Locale.ROOT);
        return tag.contains("Cân Bằng")
                || tag.contains("Hoàn Hảo")
                || tag.contains("Cường Hóa")
                || tag.contains("Song Sinh")
                || tag.contains("Huyết Tế")
                || tag.contains("Lan Tỏa")
                || lower.contains("kinh tởm");
    }

    private void giveOrDrop(Player player, ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return;
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
        for (ItemStack drop : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        clickCooldowns.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onBrewingStandClick(PlayerInteractEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;

        if (event.getAction().isRightClick() && event.hasBlock() && event.getClickedBlock().getType() == Material.BREWING_STAND) {
            event.setCancelled(true);
            Player player = event.getPlayer();

            Bukkit.getScheduler().runTaskLater(plugin, player::updateInventory, 1L);

            long now = System.currentTimeMillis();
            if (clickCooldowns.getOrDefault(player.getUniqueId(), 0L) > now) return;
            clickCooldowns.put(player.getUniqueId(), now + 200L);

            player.playSound(player.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 1f, 1f);
            openBrewingGUI(player);
        }
    }

    @EventHandler
    public void onBrewingInventoryDrag(InventoryDragEvent event) {
        if (!event.getView().getTitle().equals(GUI_NAME)) return;

        Bukkit.getScheduler().runTaskLater(plugin, () -> ((Player) event.getWhoClicked()).updateInventory(), 1L);

        for (int slot : event.getRawSlots()) {
            if (slot < 54) {
                event.setCancelled(true);
                return;
            }
        }
    }

    private void openBrewingGUI(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, GUI_NAME);

        ItemStack bg = createPane(Material.BLACK_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, bg);

        for (int s : HERB_SLOTS) inv.setItem(s, null);
        for (int s : SPICE_SLOTS) inv.setItem(s, null);
        inv.setItem(WATER_SLOT, null);
        inv.setItem(SOLVENT_SLOT, null);
        inv.setItem(OUTPUT_SLOT, null);

        inv.setItem(9, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§e§lThảo Dược Chính", "§7Đặt tối đa 6 loại thảo dược vào các ô bên phải."));
        inv.setItem(36, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§d§lChất Điều Vị", "§7Đặt tối đa 3 loại gia vị/thảo mộc khử vị."));
        inv.setItem(14, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§b§lNước Nền", "§7Đặt Nước, Bình Sứ (có nước) hoặc Thuốc muốn Cường hóa."));
        inv.setItem(16, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§c§lDung Môi Buff", "§7Bỏ chất xúc tác vào ô bên dưới để tăng tỉ lệ."));

        updateBrewButton(inv, player);
        player.openInventory(inv);
    }

    private ItemStack createPane(Material mat, String name, String... loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (loreLines.length > 0) meta.setLore(Arrays.asList(loreLines));
            item.setItemMeta(meta);
        }
        return item;
    }

    private void updateBrewButton(Inventory inv, Player player) {
        List<ItemData> ingredients = new ArrayList<>();
        boolean isEnhancing = false;

        ItemStack waterItem = inv.getItem(WATER_SLOT);
        if (waterItem != null && waterItem.getType() != Material.AIR) {
            String wId = itemManager.getItemId(waterItem);
            if (isWaterBaseId(wId)) {
                ItemData waterData = itemManager.getItemData(wId);
                if (waterData != null) ingredients.add(waterData);
            } else {
                isEnhancing = true;
            }
        }

        for (int s : HERB_SLOTS) {
            ItemStack i = inv.getItem(s);
            if (i != null && i.getType() != Material.AIR) {
                String id = itemManager.getItemId(i);
                ItemData d = id != null ? itemManager.getItemData(id) : null;
                if (d != null) ingredients.add(d);
            }
        }

        for (int s : SPICE_SLOTS) {
            ItemStack i = inv.getItem(s);
            if (i != null && i.getType() != Material.AIR) {
                String id = itemManager.getItemId(i);
                ItemData original = id != null ? itemManager.getItemData(id) : null;
                if (original != null) {
                    ItemData spiceClone = new ItemData(
                            original.id, original.rarity, ItemManager.Category.SPICE,
                            original.points, original.material, original.name, original.effect,
                            original.description.toArray(new String[0])
                    );
                    ingredients.add(spiceClone);
                }
            }
        }

        ItemStack solvItem = inv.getItem(SOLVENT_SLOT);
        if (solvItem != null && solvItem.getType() != Material.AIR) {
            String id = itemManager.getItemId(solvItem);
            ItemData d = id != null ? itemManager.getItemData(id) : null;
            if (d != null) ingredients.add(d);
        }

        // Giữ overload tương thích ngược tới khi xác nhận chữ ký mới của BrewingEngine.java
        double successRate = engine.getSuccessRate(ingredients, player, isEnhancing);
        String rateColor = successRate >= 80 ? "§a" : (successRate >= 40 ? "§e" : "§c");

        ItemStack brewBtn = createPane(Material.PURPLE_STAINED_GLASS_PANE, "§d§l[ NẤU THUỐC ]",
                "§fClick vào đây để luyện dược!", "", "§7Tỉ lệ thành công: " + rateColor + String.format("%.1f", successRate) + "%");
        inv.setItem(BUTTON_SLOT, brewBtn);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!event.getView().getTitle().equals(GUI_NAME)) return;
        Inventory inv = event.getInventory();
        Player player = (Player) event.getPlayer();

        int[] safeSlots = {10, 11, 12, 19, 20, 21, 37, 38, 39, 23, 25, 43};
        for (int s : safeSlots) {
            ItemStack item = inv.getItem(s);
            if (item != null && item.getType() != Material.AIR) {
                giveOrDrop(player, item);
                inv.setItem(s, null);
            }
        }
    }

    @EventHandler
    public void onBrewingInventoryClick(InventoryClickEvent event) {
        if (!event.getView().getTitle().equals(GUI_NAME)) return;

        Player player = (Player) event.getWhoClicked();
        Bukkit.getScheduler().runTaskLater(plugin, player::updateInventory, 1L);

        if (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || event.getClick().isKeyboardClick()
                || event.getClick() == ClickType.DOUBLE_CLICK) {
            event.setCancelled(true);
            player.updateInventory();
            return;
        }

        int slot = event.getRawSlot();
        if (slot < 0 || slot >= 54) return;

        ItemStack clicked = event.getCurrentItem();
        if (clicked != null && clicked.getType().name().endsWith("GLASS_PANE") && slot != BUTTON_SLOT) {
            event.setCancelled(true);
            player.updateInventory();
            return;
        }

        Inventory inv = event.getInventory();
        ItemStack cursor = event.getCursor();

        if (cursor != null && cursor.getType() != Material.AIR) {
            if (slot == OUTPUT_SLOT) {
                event.setCancelled(true);
                player.sendMessage("§c§l[!] §cKhông thể đặt vật phẩm vào ô thành phẩm!");
                player.updateInventory();
                return;
            }

            String cursorId = itemManager.getItemId(cursor);
            ItemData data = cursorId != null ? itemManager.getItemData(cursorId) : null;

            if (slot == WATER_SLOT) {
                if (THERMAL_FLASK_EMPTY_ID.equals(cursorId)) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cBình sứ đang rỗng! Hãy múc nước trước khi đặt vào ô này.");
                    player.updateInventory();
                    return;
                }

                boolean isWater = isWaterBaseId(cursorId);
                boolean isCustomPotion = cursor.hasItemMeta()
                        && cursor.getItemMeta().getPersistentDataContainer().has(POTION_UUID_KEY, PersistentDataType.STRING);

                if (!isWater && !isCustomPotion) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cChỉ được đặt Nước, Bình Sứ (có nước) hoặc Thuốc vào ô này!");
                    player.updateInventory();
                    return;
                }
                if (isCustomPotion) {
                    int isRuined = cursor.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_RUINED_KEY, PersistentDataType.INTEGER, 0);
                    int isEnhanced = cursor.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_ENHANCED_KEY, PersistentDataType.INTEGER, 0);

                    if (isRuined == 1 || isEnhanced == 1) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cThuốc bị lỗi, hỏng hoặc đã được Cường Hóa!");
                        player.updateInventory();
                        return;
                    }
                }
            } else if (slot == 10 || slot == 11 || slot == 12 || slot == 19 || slot == 20 || slot == 21) {
                if (data == null || data.category != ItemManager.Category.HERB || data.id.startsWith("herb_solvent_")) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cÔ này chỉ dành riêng cho Thảo Dược Chính!");
                    player.updateInventory();
                    return;
                }
            } else if (slot == 37 || slot == 38 || slot == 39) {
                if (data == null || (data.category != ItemManager.Category.SPICE && data.category != ItemManager.Category.HERB) || data.id.startsWith("herb_solvent_")) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cÔ này chỉ dành cho Gia vị hoặc Thảo mộc khử vị!");
                    player.updateInventory();
                    return;
                }
            } else if (slot == SOLVENT_SLOT) {
                if (data == null || !data.id.startsWith("herb_solvent_")) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cÔ này chỉ dành riêng cho Dung Môi!");
                    player.updateInventory();
                    return;
                }
            } else if (slot != BUTTON_SLOT) {
                event.setCancelled(true);
                player.updateInventory();
                return;
            }
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> updateBrewButton(inv, player), 1L);

        if (slot == BUTTON_SLOT) {
            event.setCancelled(true);
            player.updateInventory();
            handleBrewClick(inv, player);
        }
    }

    private void handleBrewClick(Inventory inv, Player player) {
        ItemStack existingOutput = inv.getItem(OUTPUT_SLOT);
        if (existingOutput != null && existingOutput.getType() != Material.AIR) {
            if (player.getInventory().firstEmpty() == -1) {
                player.sendMessage("§c§l[!] §cTúi đồ của bạn đã đầy!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            player.getInventory().addItem(existingOutput);
            inv.setItem(OUTPUT_SLOT, null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 1f);
        }

        ItemStack waterItem = inv.getItem(WATER_SLOT);
        if (waterItem == null || waterItem.getType() == Material.AIR) {
            player.sendMessage("§c§l[!] §cKhông có Nước Nền thì vạc sẽ cháy đen mất!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        List<ItemData> ingredients = new ArrayList<>();
        String waterId = itemManager.getItemId(waterItem);
        boolean isThermalFlask = isThermalFlaskWaterId(waterId);
        boolean isWater = isWaterBaseId(waterId);

        if (THERMAL_FLASK_EMPTY_ID.equals(waterId)) {
            player.sendMessage("§c§l[!] §cBình sứ đang rỗng! Hãy múc nước trước khi nấu.");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        boolean hasHerb = false;
        for (int s : HERB_SLOTS) {
            ItemStack item = inv.getItem(s);
            if (item != null && item.getType() != Material.AIR) {
                String id = itemManager.getItemId(item);
                ItemData d = id != null ? itemManager.getItemData(id) : null;
                if (d != null) {
                    ingredients.add(d);
                    hasHerb = true;
                }
            }
        }

        if (isWater && !hasHerb) {
            player.sendMessage("§c§l[!] §cVui lòng bỏ ít nhất 1 Thảo dược!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        PotionData basePotion = null;
        if (isWater) {
            ItemData waterData = itemManager.getItemData(waterId);
            if (waterData != null) ingredients.add(waterData);
        } else {
            if (!waterItem.hasItemMeta()) {
                player.sendMessage("§c§l[!] §cVật phẩm trong ô Nước Nền không hợp lệ!");
                return;
            }
            String oldUuid = waterItem.getItemMeta().getPersistentDataContainer().get(POTION_UUID_KEY, PersistentDataType.STRING);
            if (oldUuid == null || oldUuid.isBlank()) {
                player.sendMessage("§c§l[!] §cKhông tìm thấy định danh của bình thuốc cần cường hóa!");
                return;
            }

            // Đọc kiểm tra trước (không xóa nếu bị hỏng/đã cường hóa), sau đó mới consume atomic
            PotionData preview = loadPotionFromDB(oldUuid);
            if (preview == null) {
                player.sendMessage("§c§l[!] §cBình thuốc này đã hết hạn, bị lỗi hoặc đã được sử dụng!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (preview.isRuined || preview.isEnhanced) {
                player.sendMessage("§c§l[!] §cThuốc bị lỗi, hỏng hoặc đã được Cường Hóa!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }

            basePotion = consumePotionAtomic(oldUuid);
            if (basePotion == null) {
                player.sendMessage("§c§l[!] §cBình thuốc này vừa được sử dụng ở thao tác khác!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
        }

        for (int s : SPICE_SLOTS) {
            ItemStack item = inv.getItem(s);
            if (item != null && item.getType() != Material.AIR) {
                String id = itemManager.getItemId(item);
                ItemData original = id != null ? itemManager.getItemData(id) : null;
                if (original != null) {
                    ItemData spiceClone = new ItemData(
                            original.id, original.rarity, ItemManager.Category.SPICE,
                            original.points, original.material, original.name, original.effect,
                            original.description.toArray(new String[0])
                    );
                    ingredients.add(spiceClone);
                }
            }
        }

        ItemStack solvItem = inv.getItem(SOLVENT_SLOT);
        if (solvItem != null && solvItem.getType() != Material.AIR) {
            String id = itemManager.getItemId(solvItem);
            ItemData d = id != null ? itemManager.getItemData(id) : null;
            if (d != null) ingredients.add(d);
        }

        // Giữ overload tương thích ngược tới khi xác nhận chữ ký mới của BrewingEngine.java
        PotionData resultData = engine.evaluate(ingredients, player, basePotion);
        if (resultData == null) {
            player.sendMessage("§c§l[!] §cKhông thể tính toán công thức thuốc lúc này!");
            if (basePotion != null) savePotionToDB(basePotion);
            return;
        }

        ensurePotionLists(resultData);
        if (resultData.potionUuid == null || resultData.potionUuid.isBlank()) {
            resultData.potionUuid = UUID.randomUUID().toString();
        }

        if (resultData.isRuined) {
            resultData.customStats.clear();
            resultData.potionEffects.clear();
            resultData.specialEffects.removeIf(e -> !"THERMAL_FLASK".equals(e));
            resultData.flavorTags.removeIf(this::isBlockedRuinedTag);
        }

        // Chỉ gắn cờ THERMAL_FLASK nếu BrewingEngine chưa gắn — KHÔNG nhân thêm 0.8 tránh giảm kép (0.8 * 0.8)
        if (isThermalFlask && !resultData.specialEffects.contains("THERMAL_FLASK")) {
            resultData.specialEffects.add("THERMAL_FLASK");
        }

        // Muôi Trộn Bạc Cổ: chỉ cộng hiệu quả và trừ độ bền khi thuốc KHÔNG hỏng và có customStats
        int spoonSlot = findSpoonSlot(player);
        if (spoonSlot != -1 && !resultData.isRuined && !resultData.customStats.isEmpty()) {
            for (String stat : new ArrayList<>(resultData.customStats.keySet())) {
                Double val = resultData.customStats.get(stat);
                if (val != null) {
                    resultData.customStats.put(stat, val * 1.05);
                }
            }
            reduceToolDurability(player, spoonSlot, 30);
        }

        if (!resultData.isRuined) {
            savePotionToDB(resultData);
        }

        Bukkit.getPluginManager().callEvent(new vn.minecraft.rPGCore.api.events.PlayerActionTrackEvent(player, "BREW", 1));
        vn.minecraft.rPGCore.jobs.core.JobManager.processAlchemistBrewExp(player, resultData, ingredients);

        // Trừ nguyên liệu an toàn (TODO Đợt 4: nối AlchemistJob getter cho Nội tại 1 Giác Quan Tụ Linh)
        consumeItemSafe(inv, WATER_SLOT);
        // Thuốc hỏng trả vỏ bình sứ ngay tại đây (PotionListener nhánh RUINED_KEY trả GLASS_BOTTLE).
        // Thuốc thành công giữ cờ THERMAL_FLASK để PotionListener trả đúng 1 vỏ bình sứ khi uống — chống dupe!
        if (isThermalFlask && resultData.isRuined) {
            ItemStack emptyFlask = itemManager.buildItem(THERMAL_FLASK_EMPTY_ID, 1);
            giveOrDrop(player, emptyFlask);
        }

        for (int s : HERB_SLOTS) consumeItemSafe(inv, s);
        for (int s : SPICE_SLOTS) consumeItemSafe(inv, s);
        consumeItemSafe(inv, SOLVENT_SLOT);

        if (resultData.isRuined) {
            player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 0.5f);
            player.getWorld().spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, player.getLocation().add(0, 1, 0), 10, 0.2, 0.2, 0.2, 0);
        } else {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
            player.getWorld().spawnParticle(Particle.WITCH, player.getLocation().add(0, 1, 0), 20, 0.3, 0.3, 0.3, 0);
        }

        ItemStack outputItem = buildPotionItem(resultData);
        inv.setItem(OUTPUT_SLOT, outputItem);

        // [Song Sinh]: sinh UUID thứ 2 độc lập & lưu DB riêng (không stack chung 1 UUID)
        if (!resultData.isRuined && resultData.flavorTags.contains("§d[Song Sinh]")) {
            PotionData twinData = copyPotionData(resultData, UUID.randomUUID().toString());
            savePotionToDB(twinData);
            giveOrDrop(player, buildPotionItem(twinData));
            player.sendMessage("§d§l[Song Sinh] §fBình thuốc thứ 2 đã được chuyển vào túi đồ (hoặc rơi dưới chân nếu đầy)!");
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> updateBrewButton(inv, player), 1L);
    }

    private int findSpoonSlot(Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() != Material.AIR && "alch_silver_spoon".equals(itemManager.getItemId(item))) {
                return i;
            }
        }
        return -1;
    }

    private ItemStack buildPotionItem(PotionData data) {
        ItemStack item = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) item.getItemMeta();
        if (meta == null) return item;

        meta.setColor(Color.fromRGB(clampColor(data.colorR), clampColor(data.colorG), clampColor(data.colorB)));
        meta.setDisplayName(data.name);

        meta.getPersistentDataContainer().set(POTION_UUID_KEY, PersistentDataType.STRING, data.potionUuid);
        meta.getPersistentDataContainer().set(POTION_RUINED_KEY, PersistentDataType.INTEGER, data.isRuined ? 1 : 0);
        meta.getPersistentDataContainer().set(POTION_ENHANCED_KEY, PersistentDataType.INTEGER, data.isEnhanced ? 1 : 0);

        List<String> lore = new ArrayList<>();
        lore.add("§8[ Phân loại: Dược Phẩm ]");
        lore.add("");

        List<String> bottomTags = new ArrayList<>();
        if (data.specialEffects.contains("THERMAL_FLASK") && !data.isRuined) {
            bottomTags.add("§b[Đựng trong Bình Sứ]");
        }

        if (data.isRuined) {
            lore.add("§7Mùi vị kinh khủng, dung môi phản ứng tệ...");
            bottomTags.add("§c[Kinh tởm]");
        } else {
            if (data.isEnhanced && (data.name == null || (!data.name.contains("Cường Hóa") && !data.name.contains("Siêu Cấp")))) {
                bottomTags.add("§d[Cường hóa]");
            }
            boolean hasPerfectBalance = data.flavorTags.stream().anyMatch(t -> t != null && t.contains("Cân Bằng Hoàn Hảo"));
            if ((hasPerfectBalance || data.toxicityPoints <= 5.0) && !data.customStats.isEmpty() && data.durationMinutes >= 15) {
                bottomTags.add("§a[Hoàn hảo]");
            }

            lore.add("§f§lThông tin chung:");
            boolean hasDuration = !data.potionEffects.isEmpty();
            boolean hasInstant = !data.specialEffects.isEmpty();
            for (String stat : data.customStats.keySet()) {
                if (!stat.contains("tức thì")) hasDuration = true;
                else hasInstant = true;
            }

            if (hasDuration && hasInstant) lore.add("§7 - Hiệu lực: §a" + data.durationMinutes + " Phút §8(& §6Tức thì§8)");
            else if (hasDuration) lore.add("§7 - Hiệu lực: §a" + data.durationMinutes + " Phút");
            else lore.add("§7 - Hiệu lực: §6Tức thì");

            if (data.toxicityPoints > 0) lore.add("§7 - Độc tính (Sốc): §c" + String.format("%.1f", data.toxicityPoints) + " Điểm");
            lore.add("");

            if (!data.customStats.isEmpty() || !data.specialEffects.isEmpty()) {
                lore.add("§f§lThuộc Tính Dược Liệu:");
                for (String spec : data.specialEffects) {
                    if ("THERMAL_FLASK".equals(spec)) continue;
                    if ("IMMORTAL".equals(spec) || "BẤT_TỬ".equals(spec)) lore.add("§f ➥ §eMiễn nhiễm tử vong trong 10s");
                    if ("CLEANSE".equals(spec) || "THANH_TẨY".equals(spec)) lore.add("§f ➥ §bXóa toàn bộ trạng thái xấu & Độc tính");
                    if ("EXECUTE_POISON".equals(spec)) lore.add("§f ➥ §5Độc Kết Liễu < 5% HP");
                    if ("RESURRECTION".equals(spec)) lore.add("§f ➥ §dHồi sinh tại chỗ khi chết");
                }

                for (Map.Entry<String, Double> entry : data.customStats.entrySet()) {
                    String cleanStat = entry.getKey().replace(" (%)", "").trim();
                    boolean isFlat = cleanStat.equalsIgnoreCase("Máu tối đa");
                    String sign = isFlat ? "" : "%";
                    lore.add("§f- §7" + cleanStat + ": §a+" + String.format("%.1f", entry.getValue()) + sign);
                }
            }

            if (!data.potionEffects.isEmpty()) {
                lore.add("§f§lHiệu Ứng Thể Chất:");
                for (String pe : data.potionEffects) {
                    if (pe == null || pe.isBlank()) continue;
                    String[] parts = pe.split(":");
                    String key = parts[0].trim().toUpperCase(Locale.ROOT);
                    String name = PE_NAMES.getOrDefault(key, parts[0].trim());
                    String levelText = "";
                    if (parts.length > 1) {
                        try {
                            int lvl = Integer.parseInt(parts[1].trim());
                            if (lvl > 1) levelText = " " + getRomanNumeral(lvl);
                        } catch (NumberFormatException ignored) {
                            // Giữ nguyên không có hậu tố cấp nếu chuỗi lỗi định dạng
                        }
                    }
                    lore.add("§f- §bNhận hiệu ứng " + name + levelText);
                }
            }
        }

        List<String> cleanTags = new ArrayList<>();
        for (String t : data.flavorTags) {
            if (t != null && !t.trim().isEmpty()) {
                String tag = t.trim();
                if (data.isRuined && isBlockedRuinedTag(tag)) continue;
                if (!cleanTags.contains(tag)) cleanTags.add(tag);
            }
        }

        if (!cleanTags.isEmpty() || !bottomTags.isEmpty()) {
            lore.add("");
            if (!cleanTags.isEmpty()) lore.addAll(cleanTags);
            if (!bottomTags.isEmpty()) lore.add(String.join(" ", bottomTags));
        }

        meta.setLore(lore);

        if (!data.isRuined && (data.isEnhanced || !data.specialEffects.isEmpty()
                || (data.name != null && (data.name.contains("§6") || data.name.contains("§c") || data.name.contains("§d"))))) {
            org.bukkit.enchantments.Enchantment unbreaking = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("unbreaking"));
            if (unbreaking != null) meta.addEnchant(unbreaking, 1, true);
        }
        meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP, ItemFlag.HIDE_ENCHANTS);
        item.setItemMeta(meta);
        return item;
    }

    // ==========================================
    // BỘ HÀM TƯƠNG TÁC MONGODB AN TOÀN / ATOMIC
    // ==========================================
    public void savePotionToDB(PotionData data) {
        if (data == null || data.potionUuid == null || data.potionUuid.isBlank()) return;
        ensurePotionLists(data);
        pruneConsumedCache();

        String uuid = data.potionUuid;
        consumedUuids.remove(uuid);
        PotionData snapshot = copyPotionData(data, uuid);
        Document doc = buildPotionDocument(snapshot);
        pendingPotions.put(uuid, snapshot);

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (consumedUuids.containsKey(uuid)) {
                pendingPotions.remove(uuid, snapshot);
                return;
            }
            try {
                collection.replaceOne(Filters.eq("_id", uuid), doc, new ReplaceOptions().upsert(true));
                // Nếu bị tiêu thụ trong lúc đang ghi mạng -> xóa ngay để không hồi sinh document
                if (consumedUuids.containsKey(uuid)) {
                    collection.deleteOne(Filters.eq("_id", uuid));
                }
            } catch (Exception e) {
                plugin.getLogger().severe("[BrewingManager] Lỗi lưu potion " + uuid + ": " + e.getMessage());
            } finally {
                pendingPotions.remove(uuid, snapshot);
            }
        });
    }

    public PotionData loadPotionFromDB(String uuid) {
        if (uuid == null || uuid.isBlank()) return null;
        if (consumedUuids.containsKey(uuid)) return null;

        PotionData pending = pendingPotions.get(uuid);
        if (pending != null) return copyPotionData(pending, uuid);

        try {
            Document config = collection.find(Filters.eq("_id", uuid)).first();
            return config != null ? parsePotionDocument(uuid, config) : null;
        } catch (Exception e) {
            plugin.getLogger().severe("[BrewingManager] Lỗi đọc potion " + uuid + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Tiêu thụ 1 bình thuốc theo kiểu atomic (findOneAndDelete) — chặn dupe tuyệt đối khi uống/cường hóa.
     */
    public PotionData consumePotionAtomic(String uuid) {
        if (uuid == null || uuid.isBlank()) return null;
        pruneConsumedCache();

        long now = System.currentTimeMillis();
        if (consumedUuids.putIfAbsent(uuid, now) != null) {
            return null;
        }

        PotionData pending = pendingPotions.remove(uuid);
        if (pending != null) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    collection.deleteOne(Filters.eq("_id", uuid));
                } catch (Exception e) {
                    plugin.getLogger().severe("[BrewingManager] Lỗi xóa pending potion " + uuid + ": " + e.getMessage());
                }
            });
            return copyPotionData(pending, uuid);
        }

        try {
            Document doc = collection.findOneAndDelete(Filters.eq("_id", uuid));
            return doc != null ? parsePotionDocument(uuid, doc) : null;
        } catch (Exception e) {
            consumedUuids.remove(uuid);
            plugin.getLogger().severe("[BrewingManager] Lỗi consumePotionAtomic " + uuid + ": " + e.getMessage());
            return null;
        }
    }

    public void deletePotionFromDB(String uuid) {
        if (uuid == null || uuid.isBlank()) return;
        consumedUuids.put(uuid, System.currentTimeMillis());
        pendingPotions.remove(uuid);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                collection.deleteOne(Filters.eq("_id", uuid));
            } catch (Exception e) {
                plugin.getLogger().severe("[BrewingManager] Lỗi xóa potion " + uuid + ": " + e.getMessage());
            }
        });
    }

    private Document buildPotionDocument(PotionData data) {
        return new Document("_id", data.potionUuid)
                .append("name", data.name)
                .append("durationMinutes", data.durationMinutes)
                .append("toxicityPoints", data.toxicityPoints)
                .append("isRuined", data.isRuined)
                .append("isManaPotion", data.isManaPotion)
                .append("isEnhanced", data.isEnhanced)
                .append("colorR", data.colorR)
                .append("colorG", data.colorG)
                .append("colorB", data.colorB)
                .append("flavorTags", new ArrayList<>(data.flavorTags))
                .append("specialEffects", new ArrayList<>(data.specialEffects))
                .append("potionEffects", new ArrayList<>(data.potionEffects))
                .append("customStats", new Document(data.customStats));
    }

    private PotionData parsePotionDocument(String uuid, Document config) {
        PotionData data = new PotionData(uuid);
        data.name = config.getString("name");
        data.durationMinutes = getIntSafe(config, "durationMinutes", 10);
        data.toxicityPoints = getDoubleSafe(config, "toxicityPoints", 0.0);
        data.isRuined = Boolean.TRUE.equals(config.getBoolean("isRuined", false));
        data.isManaPotion = Boolean.TRUE.equals(config.getBoolean("isManaPotion", false));
        data.isEnhanced = Boolean.TRUE.equals(config.getBoolean("isEnhanced", false));
        data.colorR = clampColor(getIntSafe(config, "colorR", 50));
        data.colorG = clampColor(getIntSafe(config, "colorG", 50));
        data.colorB = clampColor(getIntSafe(config, "colorB", 200));

        List<String> flavors = config.getList("flavorTags", String.class);
        data.flavorTags = flavors != null ? new ArrayList<>(flavors) : new ArrayList<>();

        List<String> specials = config.getList("specialEffects", String.class);
        data.specialEffects = specials != null ? new ArrayList<>(specials) : new ArrayList<>();

        List<String> effects = config.getList("potionEffects", String.class);
        data.potionEffects = effects != null ? new ArrayList<>(effects) : new ArrayList<>();

        if (data.customStats == null) data.customStats = new HashMap<>();
        Object rawStats = config.get("customStats");
        if (rawStats instanceof Document statsDoc) {
            for (String key : statsDoc.keySet()) {
                Number n = statsDoc.get(key, Number.class);
                if (n != null && Double.isFinite(n.doubleValue())) {
                    data.customStats.put(key, n.doubleValue());
                }
            }
        }
        return data;
    }

    private PotionData copyPotionData(PotionData src, String newUuid) {
        PotionData copy = new PotionData(newUuid);
        copy.name = src.name;
        copy.durationMinutes = src.durationMinutes;
        copy.toxicityPoints = src.toxicityPoints;
        copy.isRuined = src.isRuined;
        copy.isManaPotion = src.isManaPotion;
        copy.isEnhanced = src.isEnhanced;
        copy.colorR = src.colorR;
        copy.colorG = src.colorG;
        copy.colorB = src.colorB;
        copy.flavorTags = src.flavorTags != null ? new ArrayList<>(src.flavorTags) : new ArrayList<>();
        copy.specialEffects = src.specialEffects != null ? new ArrayList<>(src.specialEffects) : new ArrayList<>();
        copy.potionEffects = src.potionEffects != null ? new ArrayList<>(src.potionEffects) : new ArrayList<>();
        if (copy.customStats == null) copy.customStats = new HashMap<>();
        if (src.customStats != null) copy.customStats.putAll(src.customStats);
        return copy;
    }

    private void ensurePotionLists(PotionData data) {
        if (data.flavorTags == null) data.flavorTags = new ArrayList<>();
        if (data.specialEffects == null) data.specialEffects = new ArrayList<>();
        if (data.potionEffects == null) data.potionEffects = new ArrayList<>();
        if (data.customStats == null) data.customStats = new HashMap<>();
    }

    private void pruneConsumedCache() {
        if (consumedUuids.size() <= 256) return;
        long cutoff = System.currentTimeMillis() - CONSUMED_GUARD_TTL_MS;
        consumedUuids.entrySet().removeIf(entry -> entry.getValue() < cutoff);
    }

    private int getIntSafe(Document doc, String key, int def) {
        Number n = doc.get(key, Number.class);
        return n != null ? n.intValue() : def;
    }

    private double getDoubleSafe(Document doc, String key, double def) {
        Number n = doc.get(key, Number.class);
        return (n != null && Double.isFinite(n.doubleValue())) ? n.doubleValue() : def;
    }

    private int clampColor(int c) {
        return Math.max(0, Math.min(255, c));
    }

    private String getRomanNumeral(int level) {
        String[] romans = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        if (level > 0 && level <= 10) return romans[level];
        return String.valueOf(level);
    }

    private void consumeItemSafe(Inventory inv, int slot) {
        ItemStack item = inv.getItem(slot);
        if (item != null && item.getType() != Material.AIR) {
            if (item.getAmount() > 1) {
                item.setAmount(item.getAmount() - 1);
            } else {
                inv.setItem(slot, null);
            }
        }
    }
}