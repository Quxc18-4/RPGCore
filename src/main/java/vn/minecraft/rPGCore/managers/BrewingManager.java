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
import org.bukkit.inventory.EquipmentSlot;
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
import vn.minecraft.rPGCore.managers.effect.EffectModels.CustomEffectType;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public class BrewingManager implements Listener {

    // ===== CẤU HÌNH ĐỢT 2.1 =====
    private static final boolean TWIN_CLONE_RETURNS_GLASS = false; // false: bản sao [Song Sinh — Bản Sao] không hoàn vỏ

    private static final long CONSUMED_GUARD_TTL_MS = 60_000L;
    private static final String THERMAL_FLASK_EMPTY_ID = "alch_thermal_flask_water_empty";
    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("§[0-9a-fk-orA-FK-OR]");

    // Đồng bộ alias cũ giống BrewingEngine (để đọc bình cũ trong MongoDB không bị lệch key)
    private static final Map<String, String> EFFECT_ALIASES = Map.of(
            "JUMP", "JUMP_BOOST",
            "SLOW", "SLOWNESS",
            "FAST_DIGGING", "HASTE",
            "SLOW_DIGGING", "MINING_FATIGUE",
            "INCREASE_DAMAGE", "STRENGTH",
            "HEAL", "INSTANT_HEALTH",
            "HARM", "INSTANT_DAMAGE",
            "CONFUSION", "NAUSEA",
            "DAMAGE_RESISTANCE", "RESISTANCE"
    );

    private static final Set<String> VANILLA_DEBUFF_KEYS = Set.of(
            "SLOWNESS", "HUNGER", "LEVITATION", "BAD_OMEN", "RAID_OMEN", "TRIAL_OMEN"
    );

    private static final Set<String> SECRET_RECIPE_NAMES = Set.of(
            "Thần Dược Bất Tử",
            "Thuốc Hồi Sinh",
            "Thánh Thủy Tinh Khiết",
            "Độc Tử Thần",
            "Thuốc Hồi Máu Toàn Phần",
            "Bình Ma Lực Tối Thượng",
            "Thuốc Bão Gió",
            "Thuốc Giáp Sắt",
            "Thuốc Cuồng Chiến",
            "Thuốc Ảo Ảnh"
    );

    private static final Map<String, String> LEGACY_SECRET_NAME_MAP = Map.of(
            "Giọt Lệ Niết Bàn", "Thuốc Hồi Sinh",
            "Thần Dược Hồi Sinh Cơ", "Thuốc Hồi Máu Toàn Phần",
            "Cuồng Phong Dược", "Thuốc Bão Gió",
            "Thiết Giáp Tinh Trạch", "Thuốc Giáp Sắt",
            "Huyết Sát Dược", "Thuốc Cuồng Chiến",
            "Phúc Lộc Dược", "Thuốc Ảo Ảnh"
    );

    private static final Map<String, String> PE_NAMES = createPotionEffectNames();

    private final JavaPlugin plugin;
    private final ItemManager itemManager;
    private final BrewingEngine engine;
    private final MongoCollection<Document> collection;

    private final NamespacedKey ALCH_USES_KEY;
    private final NamespacedKey POTION_UUID_KEY;
    private final NamespacedKey POTION_RUINED_KEY;
    private final NamespacedKey POTION_ENHANCED_KEY;
    private final NamespacedKey POTION_THERMAL_KEY;
    private final NamespacedKey POTION_NO_RETURN_KEY;

    public static final String GUI_NAME = "§5§lVạc Pha Chế Thần Bí";

    private final int[] HERB_SLOTS = {10, 11, 12, 19, 20, 21};
    private final int[] SPICE_SLOTS = {37, 38, 39};
    private final int WATER_SLOT = 23;
    private final int SOLVENT_SLOT = 25;
    private final int BUTTON_SLOT = 41;
    private final int OUTPUT_SLOT = 43;

    private final Map<UUID, Long> clickCooldowns = new ConcurrentHashMap<>();
    private final Map<String, PotionData> pendingPotions = new ConcurrentHashMap<>();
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
        this.POTION_THERMAL_KEY = new NamespacedKey(plugin, "potion_thermal");
        this.POTION_NO_RETURN_KEY = new NamespacedKey(plugin, "potion_no_return");

        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private static Map<String, String> createPotionEffectNames() {
        Map<String, String> names = new HashMap<>();
        // Fallback cho các hiệu ứng vanilla / movement không nằm trong EffectModels.CustomEffectType
        names.put("WATER_BREATHING", "Thở Dưới Nước");
        names.put("JUMP_BOOST", "Bật Nhảy");
        names.put("FIRE_RESISTANCE", "Kháng Lửa");
        names.put("INVISIBILITY", "Tàng Hình");
        names.put("SLOWNESS", "Làm Chậm");
        names.put("NIGHT_VISION", "Nhìn Trong Đêm");
        names.put("HUNGER", "Đói Khát");
        names.put("ABSORPTION", "Hấp Thụ");
        names.put("SATURATION", "No Nê");
        names.put("GLOWING", "Phát Sáng");
        names.put("LEVITATION", "Lơ Lửng");
        names.put("SLOW_FALLING", "Rơi Chậm");
        names.put("CONDUIT_POWER", "Phước Lành Biển Sâu");
        names.put("DOLPHINS_GRACE", "Lướt Sóng");
        names.put("BAD_OMEN", "Điềm Gở");
        names.put("HERO_OF_THE_VILLAGE", "Anh Hùng Làng");
        names.put("RAID_OMEN", "Điềm Đột Kích");
        names.put("TRIAL_OMEN", "Điềm Thử Thách");

        // Đồng bộ tên tiếng Việt trực tiếp từ EffectModels.CustomEffectType (21 hiệu ứng RPG)
        for (CustomEffectType type : CustomEffectType.values()) {
            names.put(type.name(), type.getDisplayName());
        }
        return Collections.unmodifiableMap(names);
    }

    private static String normalizeEffectKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) return "";
        String upper = rawKey.trim().toUpperCase(Locale.ROOT);
        return EFFECT_ALIASES.getOrDefault(upper, upper);
    }

    private static String resolveEffectName(String rawKey) {
        String normalized = normalizeEffectKey(rawKey);
        if (normalized.isEmpty()) return rawKey != null ? rawKey.trim() : "";
        return PE_NAMES.getOrDefault(normalized, rawKey != null ? rawKey.trim() : normalized);
    }

    private static boolean isBuffEffect(String normalizedKey) {
        for (CustomEffectType type : CustomEffectType.values()) {
            if (type.name().equals(normalizedKey)) {
                return type.isBuff();
            }
        }
        return !VANILLA_DEBUFF_KEYS.contains(normalizedKey);
    }

    private static String stripLegacyColors(String text) {
        if (text == null || text.isEmpty()) return "";
        return LEGACY_COLOR_PATTERN.matcher(text).replaceAll("");
    }

    private List<String> getVisibleSpecialEffects(PotionData data) {
        List<String> result = new ArrayList<>();
        if (data == null || data.specialEffects == null) return result;
        for (String spec : data.specialEffects) {
            if (spec != null && !spec.isBlank() && !"THERMAL_FLASK".equals(spec)) {
                result.add(spec);
            }
        }
        return result;
    }

    private Map<String, Integer> parseEffectLevelsFromData(PotionData data) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (data == null || data.potionEffects == null) return map;
        for (String pe : data.potionEffects) {
            if (pe == null || pe.isBlank()) continue;
            String[] parts = pe.split(":");
            String key = normalizeEffectKey(parts[0]);
            if (key.isEmpty()) continue;
            int lvl = 1;
            if (parts.length > 1) {
                try {
                    lvl = Math.max(1, Integer.parseInt(parts[1].trim()));
                } catch (NumberFormatException ignored) {
                    lvl = 1;
                }
            }
            map.put(key, Math.max(map.getOrDefault(key, 0), lvl));
        }
        return map;
    }

    private int getMaxEffectLevelInPotion(PotionData data) {
        int max = 0;
        for (int lvl : parseEffectLevelsFromData(data).values()) {
            if (lvl > max) max = lvl;
        }
        return max;
    }

    private String matchSecretRecipeName(String rawName) {
        if (rawName == null || rawName.isBlank()) return null;
        for (String name : SECRET_RECIPE_NAMES) {
            if (rawName.contains(name)) return name;
        }
        for (Map.Entry<String, String> entry : LEGACY_SECRET_NAME_MAP.entrySet()) {
            if (rawName.contains(entry.getKey())) return entry.getValue();
        }
        return null;
    }

    private String normalizePotionName(PotionData data) {
        if (data == null) return "§aThuốc Hỗn Hợp";
        if (data.isRuined) return "§8Dược Phẩm Phế Thải";

        String rawName = stripLegacyColors(data.name).trim();
        boolean isRebrewed = BrewingEngine.hasReachedMaxRebrew(data)
                || rawName.contains("Tinh Chiết")
                || rawName.contains("Cường Hóa");

        // 1. Ưu tiên tuyệt đối 10 SecretRecipe cố định
        String secretName = matchSecretRecipeName(rawName);
        if (secretName != null) {
            if (rawName.contains("Pha Loãng")) return "§f" + secretName + " Pha Loãng";
            if (rawName.contains("Thượng Hạng")) return "§5§l" + secretName + " Thượng Hạng";
            if (isRebrewed) return "§d§l" + secretName + " Tinh Chiết";
            if (rawName.contains("Cô Đặc")) return "§6" + secretName + " Cô Đặc";
            return "§6" + secretName;
        }

        // 2. Xác định baseName theo Mục 11.2
        Map<String, Integer> parsedEffects = parseEffectLevelsFromData(data);
        List<String> visibleSpecials = getVisibleSpecialEffects(data);
        boolean hasCustomStats = data.customStats != null && !data.customStats.isEmpty();
        int maxEffLvl = 0;
        boolean allDebuffs = !parsedEffects.isEmpty();
        boolean onlyHealEffects = !parsedEffects.isEmpty();
        for (Map.Entry<String, Integer> e : parsedEffects.entrySet()) {
            String key = e.getKey();
            if (e.getValue() > maxEffLvl) maxEffLvl = e.getValue();
            if (isBuffEffect(key)) allDebuffs = false;
            if (!"REGENERATION".equals(key) && !"INSTANT_HEALTH".equals(key)) onlyHealEffects = false;
        }

        boolean hasAnyHealStat = false;
        boolean hasAnyManaStat = false;
        boolean hasOtherCustomStat = false;
        if (hasCustomStats) {
            for (String statKey : data.customStats.keySet()) {
                if (statKey == null) continue;
                String lower = statKey.toLowerCase(Locale.ROOT);
                if (lower.contains("năng lượng") || lower.contains("mana")) {
                    hasAnyManaStat = true;
                } else if (lower.contains("hồi máu") || lower.contains("hồi phục")) {
                    hasAnyHealStat = true;
                } else {
                    hasOtherCustomStat = true;
                }
            }
        }

        String baseName;
        if (parsedEffects.size() == 1 && !hasCustomStats && visibleSpecials.isEmpty() && !data.isManaPotion) {
            Map.Entry<String, Integer> single = parsedEffects.entrySet().iterator().next();
            String key = single.getKey();
            int lvl = single.getValue();
            String effName = resolveEffectName(key);
            baseName = (isBuffEffect(key) ? "Thuốc " : "Độc Dược ") + effName;
            if (lvl >= 2) baseName += " " + getRomanNumeral(lvl);
        } else if (visibleSpecials.isEmpty() && !data.isManaPotion && !hasOtherCustomStat && !hasAnyManaStat
                && ((hasAnyHealStat && parsedEffects.isEmpty())
                || (onlyHealEffects && !hasOtherCustomStat && !hasAnyManaStat))) {
            baseName = "Thuốc Hồi Phục";
            if (maxEffLvl >= 2) baseName += " " + getRomanNumeral(maxEffLvl);
        } else if (visibleSpecials.isEmpty() && !hasOtherCustomStat && !hasAnyHealStat && parsedEffects.isEmpty()
                && (data.isManaPotion || hasAnyManaStat)) {
            baseName = "Bình Ma Lực";
        } else if (hasCustomStats && parsedEffects.isEmpty() && visibleSpecials.isEmpty()) {
            baseName = "Thuốc Tăng Cường";
        } else if (parsedEffects.size() >= 2 && allDebuffs && !hasCustomStats && visibleSpecials.isEmpty()) {
            baseName = "Độc Dược Hỗn Hợp";
            if (maxEffLvl >= 2) baseName += " " + getRomanNumeral(maxEffLvl);
        } else {
            baseName = "Thuốc Hỗn Hợp";
            if (maxEffLvl >= 2) baseName += " " + getRomanNumeral(maxEffLvl);
        }

        // 3. Chọn tối đa 1 hậu tố phẩm chất theo thứ tự ưu tiên Mục 11.3
        if (rawName.contains("Pha Loãng")) return "§f" + baseName + " Pha Loãng";
        if (rawName.contains("Thượng Hạng")) return "§5§l" + baseName + " Thượng Hạng";
        if (isRebrewed) return "§d§l" + baseName + " Tinh Chiết";
        if (rawName.contains("Cô Đặc")) return "§6" + baseName + " Cô Đặc";
        if (rawName.contains("Tinh Khiết")) return "§e" + baseName + " Tinh Khiết";
        return (maxEffLvl >= 2 ? "§d§l" : "§a") + baseName;
    }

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

    private boolean isCustomPotionItem(ItemStack item) {
        return item != null
                && item.getType() == Material.POTION
                && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(POTION_UUID_KEY, PersistentDataType.STRING);
    }

    private String getPotionUuid(ItemStack item) {
        if (!isCustomPotionItem(item)) return null;
        return item.getItemMeta().getPersistentDataContainer().get(POTION_UUID_KEY, PersistentDataType.STRING);
    }

    private boolean isThermalFlaskWaterId(String id) {
        return id != null
                && id.startsWith("alch_thermal_flask_water_")
                && !id.equals(THERMAL_FLASK_EMPTY_ID);
    }

    private boolean isWaterBaseId(String id) {
        return id != null && (id.startsWith("water_") || isThermalFlaskWaterId(id));
    }

    private boolean isHerbSlot(int slot) {
        for (int s : HERB_SLOTS) {
            if (s == slot) return true;
        }
        return false;
    }

    private boolean isSpiceSlot(int slot) {
        for (int s : SPICE_SLOTS) {
            if (s == slot) return true;
        }
        return false;
    }

    private boolean isBlockedRuinedTag(String tag) {
        if (tag == null) return true;
        String lower = tag.toLowerCase(Locale.ROOT);
        return lower.contains("cân bằng")
                || lower.contains("hoàn hảo")
                || lower.contains("cường hóa")
                || lower.contains("tinh chiết")
                || lower.contains("hiệu ứng bậc")
                || lower.contains("tiến hóa")
                || lower.contains("thượng hạng")
                || lower.contains("vị gắt")
                || lower.contains("thất truyền")
                || lower.contains("song sinh")
                || lower.contains("bản sao")
                || lower.contains("huyết tế")
                || lower.contains("lan tỏa")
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
        if (event.getHand() != EquipmentSlot.HAND) return;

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

        inv.setItem(9, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§e§lThảo Dược / Thuốc Đã Điều Chế",
                "§7Đặt tối đa 6 Thảo dược (1→I, 2→II, 4→III, 8→IV),",
                "§7hoặc đặt §d1 bình thuốc đã điều chế §7để gộp cộng dồn điểm."));
        inv.setItem(36, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§d§lChất Điều Vị",
                "§7Đặt tối đa 3 loại gia vị/thảo mộc khử vị."));
        inv.setItem(14, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§b§lNước Nền / Bình Gốc",
                "§7Đặt Nước / Bình Sứ (có nước) hoặc thuốc đã điều chế",
                "§7(§dTinh Chiết §7tối đa 1 lần, hoặc gộp thêm điểm hiệu ứng)."));
        inv.setItem(16, createPane(Material.YELLOW_STAINED_GLASS_PANE, "§c§lDung Môi Buff",
                "§7Bỏ chất xúc tác vào ô bên dưới để tăng tỉ lệ."));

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

    private static class CauldronInputs {
        ItemStack waterSlotItem;
        String waterId;
        boolean waterIsThermal;
        boolean waterIsValidBaseWater;
        boolean waterIsCustomPotion;
        ItemData waterData;

        final List<ItemData> mainHerbs = new ArrayList<>();
        final List<ItemData> flavorHerbs = new ArrayList<>();
        final List<ItemData> solvents = new ArrayList<>();
        final List<ItemData> legacyCombined = new ArrayList<>();

        ItemStack catalystPotionItem;
        int catalystSlot = -1;
        int herbPotionCount = 0;

        boolean isFusionAttempt() {
            return waterIsCustomPotion && catalystPotionItem != null;
        }
    }

    private CauldronInputs extractInputs(Inventory inv) {
        CauldronInputs in = new CauldronInputs();
        in.waterSlotItem = inv.getItem(WATER_SLOT);
        if (in.waterSlotItem != null && in.waterSlotItem.getType() != Material.AIR) {
            in.waterId = itemManager.getItemId(in.waterSlotItem);
            in.waterIsThermal = isThermalFlaskWaterId(in.waterId);
            in.waterIsValidBaseWater = isWaterBaseId(in.waterId);
            in.waterIsCustomPotion = isCustomPotionItem(in.waterSlotItem);
            if (in.waterIsValidBaseWater) {
                in.waterData = itemManager.getItemData(in.waterId);
                if (in.waterData != null) in.legacyCombined.add(in.waterData);
            }
        }

        for (int s : HERB_SLOTS) {
            ItemStack item = inv.getItem(s);
            if (item == null || item.getType() == Material.AIR) continue;
            if (isCustomPotionItem(item)) {
                in.herbPotionCount++;
                if (in.catalystPotionItem == null) {
                    in.catalystPotionItem = item;
                    in.catalystSlot = s;
                }
                continue;
            }
            String id = itemManager.getItemId(item);
            ItemData d = id != null ? itemManager.getItemData(id) : null;
            if (d != null) {
                in.mainHerbs.add(d);
                in.legacyCombined.add(d);
            }
        }

        for (int s : SPICE_SLOTS) {
            ItemStack item = inv.getItem(s);
            if (item == null || item.getType() == Material.AIR) continue;
            String id = itemManager.getItemId(item);
            ItemData original = id != null ? itemManager.getItemData(id) : null;
            if (original != null) {
                ItemData spiceClone = new ItemData(
                        original.id, original.rarity, ItemManager.Category.SPICE,
                        original.points, original.material, original.name, original.effect,
                        original.description.toArray(new String[0])
                );
                in.flavorHerbs.add(spiceClone);
                in.legacyCombined.add(spiceClone);
            }
        }

        ItemStack solvItem = inv.getItem(SOLVENT_SLOT);
        if (solvItem != null && solvItem.getType() != Material.AIR) {
            String id = itemManager.getItemId(solvItem);
            ItemData d = id != null ? itemManager.getItemData(id) : null;
            if (d != null) {
                in.solvents.add(d);
                in.legacyCombined.add(d);
            }
        }

        return in;
    }

    private void updateBrewButton(Inventory inv, Player player) {
        CauldronInputs in = extractInputs(inv);

        // Chế độ preview GỘP 2 bình thuốc đã điều chế (cộng dồn điểm)
        if (in.isFusionAttempt()) {
            if (in.herbPotionCount > 1 || !in.mainHerbs.isEmpty() || !in.flavorHerbs.isEmpty() || !in.solvents.isEmpty()) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ KHÔNG THỂ GỘP ]",
                        "§cChỉ đặt đúng 2 bình thuốc (gỡ hết thảo dược/gia vị/dung môi)."));
                return;
            }

            String baseUuid = getPotionUuid(in.waterSlotItem);
            String catUuid = getPotionUuid(in.catalystPotionItem);
            if (baseUuid == null || catUuid == null || baseUuid.equals(catUuid)) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ KHÔNG THỂ GỘP ]",
                        "§cĐịnh danh 2 bình thuốc không hợp lệ hoặc trùng nhau."));
                return;
            }

            PotionData basePreview = loadPotionFromDB(baseUuid);
            PotionData catPreview = loadPotionFromDB(catUuid);
            if (isTwinCloneData(basePreview) || isTwinCloneData(catPreview)) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ KHÔNG THỂ GỘP ]",
                        "§cBình §5[Song Sinh — Bản Sao] §ckhông thể pha chế hoặc gộp tiếp."));
                return;
            }
            String err = engine.validateFusion(basePreview, catPreview);
            if (err != null) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ KHÔNG THỂ GỘP ]", err));
                return;
            }

            double rate = engine.getFusionSuccessRate(basePreview, catPreview, player);
            String rateColor = rate >= 80 ? "§a" : (rate >= 40 ? "§e" : "§c");
            List<String> lore = new ArrayList<>();
            lore.add("§fClick để gộp 2 bình thuốc đã điều chế (cộng dồn điểm)!");
            lore.add("");
            Map<String, Integer> effMap = engine.extractEffectLevels(basePreview);
            for (Map.Entry<String, Integer> entry : effMap.entrySet()) {
                String key = normalizeEffectKey(entry.getKey());
                String effName = resolveEffectName(key);
                int cur = entry.getValue();
                int maxLvl = BrewingEngine.getMaxEffectLevel(key);
                int sumPts = engine.extractEffectPoints(basePreview, key) + engine.extractEffectPoints(catPreview, key);
                int next = Math.min(maxLvl, Math.max(cur, BrewingEngine.calculateLevelFromPoints(sumPts, maxLvl)));
                if (cur >= maxLvl) {
                    lore.add("§7 - §b" + effName + " " + getRomanNumeral(cur) + " §8(Đã tối đa)");
                } else if (next > cur) {
                    int req = BrewingEngine.getRequiredPointsForLevel(next);
                    lore.add("§7 - §b" + effName + " " + getRomanNumeral(cur) + " §f→ §a" + getRomanNumeral(next)
                            + " §8(" + sumPts + "/" + req + " điểm)");
                } else {
                    int reqNext = BrewingEngine.getRequiredPointsForLevel(cur + 1);
                    lore.add("§7 - §b" + effName + " " + getRomanNumeral(cur)
                            + " §8(" + sumPts + "/" + reqNext + " điểm → Bậc " + getRomanNumeral(cur + 1) + ")");
                }
            }
            lore.add("");
            lore.add("§7Tỉ lệ thành công: " + rateColor + String.format("%.1f", rate) + "%");

            inv.setItem(BUTTON_SLOT, createPane(Material.MAGENTA_STAINED_GLASS_PANE, "§d§l[ GỘP DƯỢC LỰC ]",
                    lore.toArray(new String[0])));
            return;
        }

        // Chế độ preview nấu thuốc / Tinh Chiết
        boolean isEnhancing = in.waterIsCustomPotion;
        if (isEnhancing) {
            String baseUuid = getPotionUuid(in.waterSlotItem);
            PotionData basePreview = baseUuid != null ? loadPotionFromDB(baseUuid) : null;
            if (isTwinCloneData(basePreview)) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ KHÔNG THỂ TÁI NẤU ]",
                        "§cBình §5[Song Sinh — Bản Sao] §ckhông thể đưa lại vào vạc."));
                return;
            }
            if (basePreview != null && BrewingEngine.hasReachedMaxRebrew(basePreview)) {
                inv.setItem(BUTTON_SLOT, createPane(Material.RED_STAINED_GLASS_PANE, "§c§l[ ĐÃ TINH CHIẾT ]",
                        "§cBình này đã §d[Tinh Chiết]§c!",
                        "§7Hãy gộp thêm 1 bình thuốc đã điều chế trong vạc để cộng dồn điểm."));
                return;
            }
        }

        double successRate = engine.getSuccessRate(in.mainHerbs, in.flavorHerbs, in.solvents, player, isEnhancing);
        String rateColor = successRate >= 80 ? "§a" : (successRate >= 40 ? "§e" : "§c");

        List<String> lore = new ArrayList<>();
        lore.add("§fClick vào đây để luyện dược!");

        if (!in.mainHerbs.isEmpty()) {
            Map<String, Integer> addedPoints = new LinkedHashMap<>();
            for (ItemData herb : in.mainHerbs) {
                int pts = BrewingEngine.getHerbEffectPoints(herb);
                for (String rawKey : BrewingEngine.extractHerbEffectKeys(herb)) {
                    String key = normalizeEffectKey(rawKey);
                    if (!key.isEmpty()) {
                        addedPoints.put(key, addedPoints.getOrDefault(key, 0) + pts);
                    }
                }
            }

            if (!addedPoints.isEmpty()) {
                List<String> evoLines = new ArrayList<>();
                if (isEnhancing) {
                    String baseUuid = getPotionUuid(in.waterSlotItem);
                    PotionData basePreview = baseUuid != null ? loadPotionFromDB(baseUuid) : null;
                    if (basePreview != null && !basePreview.isRuined) {
                        Map<String, Integer> baseEffects = engine.extractEffectLevels(basePreview);
                        for (Map.Entry<String, Integer> entry : addedPoints.entrySet()) {
                            String key = entry.getKey();
                            int added = entry.getValue();
                            int maxLvl = BrewingEngine.getMaxEffectLevel(key);
                            String effName = resolveEffectName(key);

                            if (baseEffects.containsKey(key)) {
                                int cur = baseEffects.get(key);
                                if (cur >= maxLvl) {
                                    evoLines.add("§7 - §b" + effName + " " + getRomanNumeral(cur) + " §8(Đã tối đa)");
                                } else {
                                    int basePts = engine.extractEffectPoints(basePreview, key);
                                    int totalPts = basePts + added;
                                    int newLvl = Math.max(cur, BrewingEngine.calculateLevelFromPoints(totalPts, maxLvl));
                                    if (newLvl > cur) {
                                        int req = BrewingEngine.getRequiredPointsForLevel(newLvl);
                                        evoLines.add("§7 - §b" + effName + " " + getRomanNumeral(cur) + " §f→ §a" + getRomanNumeral(newLvl)
                                                + " §8(" + totalPts + "/" + req + " điểm)");
                                    } else {
                                        int reqNext = BrewingEngine.getRequiredPointsForLevel(cur + 1);
                                        evoLines.add("§7 - §b" + effName + " " + getRomanNumeral(cur)
                                                + " §8(" + totalPts + "/" + reqNext + " điểm → Bậc " + getRomanNumeral(cur + 1) + ")");
                                    }
                                }
                            } else {
                                int newLvl = BrewingEngine.calculateLevelFromPoints(added, maxLvl);
                                if (maxLvl > 1 && newLvl < maxLvl) {
                                    int reqNext = BrewingEngine.getRequiredPointsForLevel(newLvl + 1);
                                    evoLines.add("§7 - §a+ " + effName + " " + getRomanNumeral(newLvl)
                                            + " §8(" + added + "/" + reqNext + " điểm → Bậc " + getRomanNumeral(newLvl + 1) + ")");
                                } else {
                                    evoLines.add("§7 - §a+ " + effName + (newLvl > 1 ? " " + getRomanNumeral(newLvl) : ""));
                                }
                            }
                        }
                        if (!evoLines.isEmpty()) {
                            evoLines.add("§e* Lưu ý: đây là lượt §dTinh Chiết §eduy nhất của bình này.");
                        }
                    }
                } else if (in.waterIsValidBaseWater) {
                    for (Map.Entry<String, Integer> entry : addedPoints.entrySet()) {
                        String key = entry.getKey();
                        int added = entry.getValue();
                        int maxLvl = BrewingEngine.getMaxEffectLevel(key);
                        int newLvl = BrewingEngine.calculateLevelFromPoints(added, maxLvl);
                        String effName = resolveEffectName(key);
                        if (maxLvl > 1 && newLvl < maxLvl) {
                            int reqNext = BrewingEngine.getRequiredPointsForLevel(newLvl + 1);
                            String color = newLvl >= 2 ? "§a" : "§b";
                            evoLines.add("§7 - " + color + effName + " " + getRomanNumeral(newLvl)
                                    + " §8(" + added + "/" + reqNext + " điểm → Bậc " + getRomanNumeral(newLvl + 1) + ")");
                        } else {
                            evoLines.add("§7 - §b" + effName + (newLvl > 1 ? " " + getRomanNumeral(newLvl) : ""));
                        }
                    }
                }

                if (!evoLines.isEmpty()) {
                    lore.add("");
                    lore.addAll(evoLines);
                }
            }
        }

        lore.add("");
        lore.add("§7Tỉ lệ thành công: " + rateColor + String.format("%.1f", successRate) + "%");

        ItemStack brewBtn = createPane(Material.PURPLE_STAINED_GLASS_PANE, "§d§l[ NẤU THUỐC ]",
                lore.toArray(new String[0]));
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
                || event.getAction() == InventoryAction.COLLECT_TO_CURSOR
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
            boolean cursorIsPotion = isCustomPotionItem(cursor);

            if (slot == WATER_SLOT) {
                if (THERMAL_FLASK_EMPTY_ID.equals(cursorId)) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cBình sứ đang rỗng! Hãy múc nước trước khi đặt vào ô này.");
                    player.updateInventory();
                    return;
                }

                boolean isWater = isWaterBaseId(cursorId);
                if (!isWater && !cursorIsPotion) {
                    event.setCancelled(true);
                    player.sendMessage("§c§l[!] §cChỉ được đặt Nước, Bình Sứ (có nước) hoặc Bình Thuốc vào ô này!");
                    player.updateInventory();
                    return;
                }
                if (cursorIsPotion) {
                    if (cursor.getAmount() > 1) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cChỉ được đặt 1 bình thuốc vào ô Nước Nền!");
                        player.updateInventory();
                        return;
                    }
                    int isRuined = cursor.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_RUINED_KEY, PersistentDataType.INTEGER, 0);
                    if (isRuined == 1) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cKhông thể đưa Dược Phẩm Phế Thải vào vạc!");
                        player.updateInventory();
                        return;
                    }
                    if (isTwinCloneItem(cursor)) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cBình thuốc §5[Song Sinh — Bản Sao] §ckhông thể đưa lại vào vạc để pha chế tiếp!");
                        player.updateInventory();
                        return;
                    }
                }
            } else if (isHerbSlot(slot)) {
                if (cursorIsPotion) {
                    if (cursor.getAmount() > 1) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cChỉ được đặt 1 bình thuốc để gộp dược lực!");
                        player.updateInventory();
                        return;
                    }
                    int isRuined = cursor.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_RUINED_KEY, PersistentDataType.INTEGER, 0);
                    if (isRuined == 1) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cKhông thể gộp Dược Phẩm Phế Thải!");
                        player.updateInventory();
                        return;
                    }
                    if (isTwinCloneItem(cursor)) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cBình thuốc §5[Song Sinh — Bản Sao] §ckhông thể dùng để gộp dược lực!");
                        player.updateInventory();
                        return;
                    }
                    for (int otherSlot : HERB_SLOTS) {
                        if (otherSlot == slot) continue;
                        ItemStack other = inv.getItem(otherSlot);
                        if (other != null && other.getType() != Material.AIR) {
                            event.setCancelled(true);
                            player.sendMessage("§c§l[!] §cKhi gộp dược lực, khu vực này chỉ đặt duy nhất 1 bình thuốc đã điều chế!");
                            player.updateInventory();
                            return;
                        }
                    }
                } else {
                    if (data == null || data.category != ItemManager.Category.HERB || data.id.startsWith("herb_solvent_")) {
                        event.setCancelled(true);
                        player.sendMessage("§c§l[!] §cÔ này chỉ dành cho Thảo Dược Chính (hoặc 1 bình thuốc khi Gộp)!");
                        player.updateInventory();
                        return;
                    }
                    for (int otherSlot : HERB_SLOTS) {
                        if (otherSlot == slot) continue;
                        ItemStack other = inv.getItem(otherSlot);
                        if (isCustomPotionItem(other)) {
                            event.setCancelled(true);
                            player.sendMessage("§c§l[!] §cKhông thể trộn Thảo dược chung với bình thuốc đang đặt để Gộp!");
                            player.updateInventory();
                            return;
                        }
                    }
                }
            } else if (isSpiceSlot(slot)) {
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

        CauldronInputs in = extractInputs(inv);
        if (in.waterSlotItem == null || in.waterSlotItem.getType() == Material.AIR) {
            player.sendMessage("§c§l[!] §cKhông có Nước Nền thì vạc sẽ cháy đen mất!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        if (THERMAL_FLASK_EMPTY_ID.equals(in.waterId)) {
            player.sendMessage("§c§l[!] §cBình sứ đang rỗng! Hãy múc nước trước khi nấu.");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        // NHÁNH 1: GỘP 2 BÌNH THUỐC ĐÃ ĐIỀU CHẾ (CỘNG DỒN ĐIỂM)
        if (in.isFusionAttempt()) {
            handleBinaryFusion(inv, player, in);
            return;
        }

        if (in.catalystPotionItem != null) {
            player.sendMessage("§c§l[!] §cĐể gộp dược lực, ô Nước Nền cũng phải là một bình thuốc đã điều chế!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        // NHÁNH 2: NẤU THUỐC MỚI / TINH CHIẾT VÀO BÌNH SẴN CÓ (TỐI ĐA 1 LẦN/BÌNH)
        if (in.waterIsValidBaseWater && in.mainHerbs.isEmpty()) {
            player.sendMessage("§c§l[!] §cVui lòng bỏ ít nhất 1 Thảo dược!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        if (in.waterIsCustomPotion && in.mainHerbs.isEmpty() && in.flavorHerbs.isEmpty() && in.solvents.isEmpty()) {
            player.sendMessage("§c§l[!] §cHãy bỏ thêm Thảo dược để §dTinh Chiết§c, hoặc 1 bình thuốc đã điều chế để gộp điểm!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        PotionData basePotion = null;
        boolean basePdcThermal = false;
        if (!in.waterIsValidBaseWater) {
            String oldUuid = getPotionUuid(in.waterSlotItem);
            if (oldUuid == null || oldUuid.isBlank()) {
                player.sendMessage("§c§l[!] §cVật phẩm trong ô Nước Nền không hợp lệ!");
                return;
            }
            basePdcThermal = in.waterSlotItem.getItemMeta().getPersistentDataContainer()
                    .getOrDefault(POTION_THERMAL_KEY, PersistentDataType.INTEGER, 0) == 1;

            PotionData preview = loadPotionFromDB(oldUuid);
            if (preview == null) {
                player.sendMessage("§c§l[!] §cBình thuốc này đã hết hạn, bị lỗi hoặc đã được sử dụng!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (preview.isRuined) {
                player.sendMessage("§c§l[!] §cKhông thể dùng Dược Phẩm Phế Thải để nấu tiếp!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (isTwinCloneData(preview)) {
                player.sendMessage("§c§l[!] §cBình thuốc §5[Song Sinh — Bản Sao] §ckhông thể đưa lại vào vạc để pha chế tiếp!");
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
                return;
            }
            if (BrewingEngine.hasReachedMaxRebrew(preview)) {
                player.sendMessage("§c§l[!] §cBình thuốc này đã §d[Tinh Chiết]§c! Hãy gộp 2 bình thuốc đã điều chế để cộng dồn điểm.");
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

        boolean isThermalBacked = in.waterIsThermal
                || basePdcThermal
                || BrewingEngine.isPotionThermal(basePotion);

        PotionData resultData = engine.evaluate(in.mainHerbs, in.flavorHerbs, in.solvents, in.waterData, player, basePotion);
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
            resultData.specialEffects.clear();
            resultData.name = "§8Dược Phẩm Phế Thải";
            // Giữ cờ bình sứ lên lọ thuốc hỏng — người chơi uống để thu hồi vỏ bình
            resultData.isThermalFlask = isThermalBacked;
            resultData.noBottleReturn = false;
            resultData.flavorTags.removeIf(this::isBlockedRuinedTag);
        } else {
            resultData.noBottleReturn = false;
            if (isThermalBacked) {
                resultData.isThermalFlask = true;
                if (!resultData.specialEffects.contains("THERMAL_FLASK")) {
                    resultData.specialEffects.add("THERMAL_FLASK");
                }
            }
        }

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
            resultData.name = normalizePotionName(resultData);
            savePotionToDB(resultData);
        }

        Bukkit.getPluginManager().callEvent(new vn.minecraft.rPGCore.api.events.PlayerActionTrackEvent(player, "BREW", 1));
        vn.minecraft.rPGCore.jobs.core.JobManager.processAlchemistBrewExp(player, resultData, in.legacyCombined);

        consumeItemSafe(inv, WATER_SLOT);
        for (int s : HERB_SLOTS) consumeItemSafe(inv, s);
        for (int s : SPICE_SLOTS) consumeItemSafe(inv, s);
        consumeItemSafe(inv, SOLVENT_SLOT);

        if (resultData.isRuined) {
            if (isThermalBacked) {
                player.sendMessage("§b§l[Bình Sứ] §fDung dịch hỏng vẫn nằm trong §eBình Sứ Cách Nhiệt §f— hãy uống để thu hồi vỏ bình.");
            }
            player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 0.5f);
            player.getWorld().spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, player.getLocation().add(0, 1, 0), 10, 0.2, 0.2, 0.2, 0);
        } else {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
            player.getWorld().spawnParticle(Particle.WITCH, player.getLocation().add(0, 1, 0), 20, 0.3, 0.3, 0.3, 0);
        }

        inv.setItem(OUTPUT_SLOT, buildPotionItem(resultData));

        // [Song Sinh]: bản sao không giữ bình sứ và không hoàn vỏ khi uống
        boolean hasTwinTrigger = resultData.flavorTags.stream()
                .anyMatch(t -> t != null && t.contains("Song Sinh") && !t.toLowerCase(Locale.ROOT).contains("bản sao"));
        if (!resultData.isRuined && hasTwinTrigger) {
            PotionData twinData = copyPotionData(resultData, UUID.randomUUID().toString());
            twinData.isThermalFlask = false;
            twinData.specialEffects.remove("THERMAL_FLASK");
            twinData.noBottleReturn = !TWIN_CLONE_RETURNS_GLASS;
            twinData.flavorTags.removeIf(t -> t == null
                    || t.contains("Song Sinh")
                    || t.toLowerCase(Locale.ROOT).contains("bản sao")
                    || t.toLowerCase(Locale.ROOT).contains("không hoàn vỏ")
                    || t.toLowerCase(Locale.ROOT).contains("bình sứ"));
            twinData.flavorTags.add("§5[Song Sinh — Bản Sao]");
            savePotionToDB(twinData);
            giveOrDrop(player, buildPotionItem(twinData));
            player.sendMessage("§d§l[Song Sinh] §fBình thuốc thứ 2 đã được chuyển vào túi đồ (không sao chép Bình Sứ)!");
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> updateBrewButton(inv, player), 1L);
    }

    private void handleBinaryFusion(Inventory inv, Player player, CauldronInputs in) {
        if (in.herbPotionCount > 1 || !in.mainHerbs.isEmpty() || !in.flavorHerbs.isEmpty() || !in.solvents.isEmpty()) {
            player.sendMessage("§c§l[!] §cKhi gộp dược lực 2 bình thuốc, chỉ đặt đúng 2 bình thuốc (gỡ hết thảo dược/gia vị/dung môi)!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        String baseUuid = getPotionUuid(in.waterSlotItem);
        String catUuid = getPotionUuid(in.catalystPotionItem);
        if (baseUuid == null || catUuid == null || baseUuid.equals(catUuid)) {
            player.sendMessage("§c§l[!] §cHai bình thuốc không hợp lệ hoặc đang trùng định danh!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        PotionData basePreview = loadPotionFromDB(baseUuid);
        PotionData catPreview = loadPotionFromDB(catUuid);
        if (isTwinCloneData(basePreview) || isTwinCloneData(catPreview)) {
            player.sendMessage("§c§l[!] §cBình thuốc §5[Song Sinh — Bản Sao] §ckhông thể dùng để gộp dược lực!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        String err = engine.validateFusion(basePreview, catPreview);
        if (err != null) {
            player.sendMessage(err);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }

        PotionData basePotion = consumePotionAtomic(baseUuid);
        if (basePotion == null) {
            player.sendMessage("§c§l[!] §cBình thuốc gốc vừa được sử dụng ở thao tác khác!");
            return;
        }
        PotionData catalystPotion = consumePotionAtomic(catUuid);
        if (catalystPotion == null) {
            savePotionToDB(basePotion);
            player.sendMessage("§c§l[!] §cBình thuốc gộp vừa được sử dụng ở thao tác khác!");
            return;
        }

        PotionData resultData = engine.evaluateFusion(basePotion, catalystPotion, player);
        if (resultData == null) {
            savePotionToDB(basePotion);
            savePotionToDB(catalystPotion);
            player.sendMessage("§c§l[!] §cKhông thể gộp dược lực hai bình thuốc này!");
            return;
        }

        ensurePotionLists(resultData);
        boolean baseThermal = BrewingEngine.isPotionThermal(basePotion)
                || in.waterSlotItem.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_THERMAL_KEY, PersistentDataType.INTEGER, 0) == 1;
        boolean catThermal = BrewingEngine.isPotionThermal(catalystPotion)
                || in.catalystPotionItem.getItemMeta().getPersistentDataContainer().getOrDefault(POTION_THERMAL_KEY, PersistentDataType.INTEGER, 0) == 1;

        int thermalCount = (baseThermal ? 1 : 0) + (catThermal ? 1 : 0);

        if (resultData.isRuined) {
            resultData.customStats.clear();
            resultData.potionEffects.clear();
            resultData.specialEffects.clear();
            resultData.name = "§8Dược Phẩm Phế Thải";
            // 1 vỏ gắn thẳng vào lọ hỏng (uống để nhận lại), 1 vỏ dư hoàn ngay bên dưới
            resultData.isThermalFlask = thermalCount >= 1;
            resultData.noBottleReturn = false;
            resultData.flavorTags.removeIf(this::isBlockedRuinedTag);
        } else {
            resultData.noBottleReturn = false;
            if (thermalCount >= 1) {
                resultData.isThermalFlask = true;
                if (!resultData.specialEffects.contains("THERMAL_FLASK")) {
                    resultData.specialEffects.add("THERMAL_FLASK");
                }
            }
            int spoonSlot = findSpoonSlot(player);
            if (spoonSlot != -1 && !resultData.customStats.isEmpty()) {
                for (String stat : new ArrayList<>(resultData.customStats.keySet())) {
                    Double val = resultData.customStats.get(stat);
                    if (val != null) resultData.customStats.put(stat, val * 1.05);
                }
                reduceToolDurability(player, spoonSlot, 30);
            }
            resultData.name = normalizePotionName(resultData);
            savePotionToDB(resultData);
        }

        consumeItemSafe(inv, WATER_SLOT);
        consumeItemSafe(inv, in.catalystSlot);

        // Bảo toàn tuyệt đối 2 vỏ vào = 1 vỏ gắn thành phẩm (kể cả khi hỏng) + 1 vỏ dư hoàn ngay
        if (thermalCount == 2) {
            ItemStack emptyFlask = itemManager.buildItem(THERMAL_FLASK_EMPTY_ID, 1);
            giveOrDrop(player, emptyFlask != null ? emptyFlask : new ItemStack(Material.GLASS_BOTTLE));
            player.sendMessage("§b§l[Bình Sứ] §fĐã hoàn trả 1 Bình Sứ rỗng dư ra khi gộp dược lực!");
        } else {
            giveOrDrop(player, new ItemStack(Material.GLASS_BOTTLE));
        }

        if (resultData.isRuined) {
            if (thermalCount >= 1) {
                player.sendMessage("§b§l[Bình Sứ] §fDung dịch hỏng giữ lại 1 §eBình Sứ Cách Nhiệt §f— hãy uống để thu hồi vỏ bình.");
            }
            player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 0.5f);
            player.getWorld().spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, player.getLocation().add(0, 1, 0), 10, 0.2, 0.2, 0.2, 0);
        } else {
            player.playSound(player.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.8f, 1.3f);
            player.getWorld().spawnParticle(Particle.WITCH, player.getLocation().add(0, 1, 0), 25, 0.4, 0.4, 0.4, 0);
            int maxEffLvl = getMaxEffectLevelInPotion(resultData);
            String tierText = maxEffLvl >= 2 ? " §7(Bậc " + getRomanNumeral(maxEffLvl) + ")" : "";
            player.sendMessage("§d§l[Gộp Dược Lực] §fGộp thành công §e" + resultData.name + tierText + "§f!");
        }

        Bukkit.getPluginManager().callEvent(new vn.minecraft.rPGCore.api.events.PlayerActionTrackEvent(player, "BREW", 1));
        vn.minecraft.rPGCore.jobs.core.JobManager.processAlchemistBrewExp(player, resultData, in.legacyCombined);

        inv.setItem(OUTPUT_SLOT, buildPotionItem(resultData));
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

        ensurePotionLists(data);
        boolean isThermal = BrewingEngine.isPotionThermal(data);
        String displayName = normalizePotionName(data);
        List<String> visibleSpecials = getVisibleSpecialEffects(data);
        Map<String, Integer> parsedEffects = parseEffectLevelsFromData(data);
        int maxEffLvl = 0;
        for (int lvl : parsedEffects.values()) {
            if (lvl > maxEffLvl) maxEffLvl = lvl;
        }

        meta.setColor(Color.fromRGB(clampColor(data.colorR), clampColor(data.colorG), clampColor(data.colorB)));
        meta.setDisplayName(displayName);

        meta.getPersistentDataContainer().set(POTION_UUID_KEY, PersistentDataType.STRING, data.potionUuid);
        meta.getPersistentDataContainer().set(POTION_RUINED_KEY, PersistentDataType.INTEGER, data.isRuined ? 1 : 0);
        meta.getPersistentDataContainer().set(POTION_ENHANCED_KEY, PersistentDataType.INTEGER, data.isEnhanced ? 1 : 0);
        meta.getPersistentDataContainer().set(POTION_THERMAL_KEY, PersistentDataType.INTEGER, isThermal ? 1 : 0);
        meta.getPersistentDataContainer().set(POTION_NO_RETURN_KEY, PersistentDataType.INTEGER, data.noBottleReturn ? 1 : 0);

        List<String> lore = new ArrayList<>();
        lore.add("§8[ Phân loại: Dược Phẩm ]");
        lore.add("");

        // 3 cụm hashtag đáy lore chuẩn hóa theo Mục 11.4 (LinkedHashSet chống trùng & giữ thứ tự)
        LinkedHashSet<String> cluster1 = new LinkedHashSet<>(); // Phẩm chất & Trạng thái nấu
        LinkedHashSet<String> cluster2 = new LinkedHashSet<>(); // Dung môi & Bí phương
        LinkedHashSet<String> cluster3 = new LinkedHashSet<>(); // Vật chứa & Ràng buộc
        List<String> extraNotes = new ArrayList<>();

        if (data.isRuined) {
            lore.add("§7Mùi vị kinh khủng, dung môi phản ứng tệ...");
            cluster1.add("§c[Kinh tởm]");
            if (data.noBottleReturn && !isThermal) {
                cluster2.add("§c[Không Hoàn Vỏ]");
            }
            if (isThermal) {
                cluster3.add("§b[Đựng trong Bình Sứ]");
            }
            if (data.isBound) {
                cluster3.add("§8[Đã Khóa]");
            }
            for (String rawTag : data.flavorTags) {
                if (rawTag == null || rawTag.trim().isEmpty()) continue;
                String tag = rawTag.trim();
                if (isBlockedRuinedTag(tag)) continue;
                String lower = tag.toLowerCase(Locale.ROOT);
                if (lower.contains("không hoàn vỏ") || lower.contains("bình sứ") || lower.contains("đã khóa")) continue;
                if (!extraNotes.contains(tag)) extraNotes.add(tag);
            }
        } else {
            // Chuẩn hóa Cụm 1 từ dữ liệu
            boolean hasPerfectBalance = data.flavorTags.stream()
                    .anyMatch(t -> t != null && (t.contains("Cân Bằng Hoàn Hảo") || t.contains("Hoàn hảo")));
            if (hasPerfectBalance || (data.toxicityPoints <= 5.0 && !data.customStats.isEmpty() && data.durationMinutes >= 15)) {
                cluster1.add("§a[Cân Bằng Hoàn Hảo]");
            }
            if (BrewingEngine.hasReachedMaxRebrew(data)) {
                cluster1.add("§d[Tinh Chiết]");
            }
            if (maxEffLvl >= 2) {
                cluster1.add("§d[Hiệu Ứng Bậc " + getRomanNumeral(maxEffLvl) + "]");
            }

            // Phân loại các tag trong flavorTags về đúng cụm (chống trùng / bỏ tag cũ)
            for (String rawTag : data.flavorTags) {
                if (rawTag == null || rawTag.trim().isEmpty()) continue;
                String tag = rawTag.trim();
                String lower = tag.toLowerCase(Locale.ROOT);

                if (lower.contains("cân bằng hoàn hảo") || lower.contains("hoàn hảo")) {
                    cluster1.add("§a[Cân Bằng Hoàn Hảo]");
                } else if (lower.contains("tinh chiết") || lower.contains("bồi thảo dược")) {
                    cluster1.add("§d[Tinh Chiết]");
                } else if (lower.contains("cường hóa") || lower.contains("hiệu ứng bậc") || lower.contains("tiến hóa")) {
                    // Đã chuyển sang §d[Tinh Chiết] hoặc §d[Hiệu Ứng Bậc II/III/IV] ở trên
                } else if (lower.contains("thượng hạng")) {
                    // Không lặp tag [Thượng Hạng] nếu tên đã có (Mục 11.3)
                    if (!stripLegacyColors(displayName).contains("Thượng Hạng")) {
                        cluster1.add("§5[Thượng Hạng]");
                    }
                } else if (lower.contains("vị gắt")) {
                    cluster1.add("§c[Vị Gắt]");
                } else if (lower.contains("thất truyền")) {
                    cluster2.add("§6[Phương Thuốc Thất Truyền]");
                } else if (lower.contains("huyết tế")) {
                    cluster2.add("§4[Huyết Tế]");
                } else if (lower.contains("lan tỏa")) {
                    cluster2.add("§b[Lan Tỏa]");
                } else if (lower.contains("bản sao")) {
                    cluster2.add("§5[Song Sinh — Bản Sao]");
                } else if (lower.contains("song sinh")) {
                    cluster2.add("§d[Song Sinh]");
                } else if (lower.contains("không hoàn vỏ")) {
                    cluster2.add("§c[Không Hoàn Vỏ]");
                } else if (lower.contains("bình sứ") || lower.contains("đã khóa")) {
                    // Render thống nhất qua cờ isThermal / isBound ở Cụm 3
                } else if (!extraNotes.contains(tag)) {
                    extraNotes.add(tag);
                }
            }

            // Cụm 2: cờ không hoàn vỏ áp dụng cả cho bản sao Song Sinh lẫn bình hỏng
            if (data.noBottleReturn && !isThermal) {
                cluster2.add("§c[Không Hoàn Vỏ]");
            }

            // Cụm 3: vật chứa & ràng buộc
            if (isThermal) {
                cluster3.add("§b[Đựng trong Bình Sứ]");
            }
            if (data.isBound) {
                cluster3.add("§8[Đã Khóa]");
            }

            // Thông tin chung
            lore.add("§f§lThông tin chung:");
            boolean hasDuration = false;
            boolean hasInstant = !visibleSpecials.isEmpty();
            for (String peKey : parsedEffects.keySet()) {
                if ("INSTANT_HEALTH".equals(peKey) || "INSTANT_DAMAGE".equals(peKey)) hasInstant = true;
                else hasDuration = true;
            }
            for (String stat : data.customStats.keySet()) {
                if (stat != null && stat.toLowerCase(Locale.ROOT).contains("tức thì")) hasInstant = true;
                else hasDuration = true;
            }

            if (hasDuration && hasInstant) lore.add("§7 - Hiệu lực: §a" + data.durationMinutes + " Phút §8(& §6Tức thì§8)");
            else if (hasDuration) lore.add("§7 - Hiệu lực: §a" + data.durationMinutes + " Phút");
            else lore.add("§7 - Hiệu lực: §6Tức thì");

            if (data.toxicityPoints > 0) lore.add("§7 - Độc tính (Sốc): §c" + String.format("%.1f", data.toxicityPoints) + " Điểm");
            lore.add("");

            if (!data.customStats.isEmpty() || !visibleSpecials.isEmpty()) {
                lore.add("§f§lThuộc Tính Dược Liệu:");
                for (String spec : visibleSpecials) {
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

            if (!parsedEffects.isEmpty()) {
                lore.add("§f§lHiệu Ứng Thể Chất:");
                for (Map.Entry<String, Integer> entry : parsedEffects.entrySet()) {
                    String key = entry.getKey();
                    int lvl = entry.getValue();
                    String name = resolveEffectName(key);
                    String levelText = lvl > 1 ? " " + getRomanNumeral(lvl) : "";

                    int maxLvl = BrewingEngine.getMaxEffectLevel(key);
                    String progressText = "";
                    if (maxLvl > 1 && lvl < maxLvl) {
                        int pts = engine.extractEffectPoints(data, key);
                        int nextReq = BrewingEngine.getRequiredPointsForLevel(lvl + 1);
                        progressText = " §8(" + pts + "/" + nextReq + " điểm → Bậc " + getRomanNumeral(lvl + 1) + ")";
                    }
                    lore.add("§f- §bNhận hiệu ứng " + name + levelText + progressText);
                }
            }
        }

        List<String> tagSection = new ArrayList<>(extraNotes);
        if (!cluster1.isEmpty()) tagSection.add(String.join(" ", cluster1));
        if (!cluster2.isEmpty()) tagSection.add(String.join(" ", cluster2));
        if (!cluster3.isEmpty()) tagSection.add(String.join(" ", cluster3));

        if (!tagSection.isEmpty()) {
            lore.add("");
            lore.addAll(tagSection);
        }

        meta.setLore(lore);

        if (!data.isRuined && (data.isEnhanced || !visibleSpecials.isEmpty()
                || (displayName.contains("§6") || displayName.contains("§c") || displayName.contains("§d") || displayName.contains("§5")))) {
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
        Document herbMetaDoc = new Document();
        if (data.sourceHerbMeta != null) {
            for (Map.Entry<String, String> entry : data.sourceHerbMeta.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    herbMetaDoc.append(entry.getKey(), entry.getValue());
                }
            }
        }
        return new Document("_id", data.potionUuid)
                .append("name", data.name)
                .append("durationMinutes", data.durationMinutes)
                .append("toxicityPoints", data.toxicityPoints)
                .append("isRuined", data.isRuined)
                .append("isManaPotion", data.isManaPotion)
                .append("isEnhanced", data.isEnhanced)
                .append("enhanceTier", data.enhanceTier)
                .append("isBound", data.isBound)
                .append("isThermalFlask", data.isThermalFlask)
                .append("noBottleReturn", data.noBottleReturn)
                .append("colorR", data.colorR)
                .append("colorG", data.colorG)
                .append("colorB", data.colorB)
                .append("flavorTags", new ArrayList<>(data.flavorTags))
                .append("specialEffects", new ArrayList<>(data.specialEffects))
                .append("potionEffects", new ArrayList<>(data.potionEffects))
                .append("customStats", new Document(data.customStats))
                .append("sourceHerbMeta", herbMetaDoc);
    }

    private PotionData parsePotionDocument(String uuid, Document config) {
        PotionData data = new PotionData(uuid);
        data.name = config.getString("name");
        data.durationMinutes = getIntSafe(config, "durationMinutes", 10);
        data.toxicityPoints = getDoubleSafe(config, "toxicityPoints", 0.0);
        data.isRuined = Boolean.TRUE.equals(config.getBoolean("isRuined", false));
        data.isManaPotion = Boolean.TRUE.equals(config.getBoolean("isManaPotion", false));
        data.isEnhanced = Boolean.TRUE.equals(config.getBoolean("isEnhanced", false));
        data.enhanceTier = getIntSafe(config, "enhanceTier", 0);
        data.isBound = Boolean.TRUE.equals(config.getBoolean("isBound", false));
        data.noBottleReturn = Boolean.TRUE.equals(config.getBoolean("noBottleReturn", false));
        data.colorR = clampColor(getIntSafe(config, "colorR", 50));
        data.colorG = clampColor(getIntSafe(config, "colorG", 50));
        data.colorB = clampColor(getIntSafe(config, "colorB", 200));

        List<String> flavors = config.getList("flavorTags", String.class);
        data.flavorTags = flavors != null ? new ArrayList<>(flavors) : new ArrayList<>();

        List<String> specials = config.getList("specialEffects", String.class);
        data.specialEffects = specials != null ? new ArrayList<>(specials) : new ArrayList<>();

        boolean explicitThermal = Boolean.TRUE.equals(config.getBoolean("isThermalFlask", false));
        data.isThermalFlask = explicitThermal || data.specialEffects.contains("THERMAL_FLASK");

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

        if (data.sourceHerbMeta == null) data.sourceHerbMeta = new HashMap<>();
        Object rawHerbMeta = config.get("sourceHerbMeta");
        if (rawHerbMeta instanceof Document herbMetaDoc) {
            for (String key : herbMetaDoc.keySet()) {
                Object val = herbMetaDoc.get(key);
                if (val != null) data.sourceHerbMeta.put(key, String.valueOf(val));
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
        copy.enhanceTier = src.enhanceTier;
        copy.isBound = src.isBound;
        copy.isThermalFlask = src.isThermalFlask;
        copy.noBottleReturn = src.noBottleReturn;
        copy.colorR = src.colorR;
        copy.colorG = src.colorG;
        copy.colorB = src.colorB;
        copy.flavorTags = src.flavorTags != null ? new ArrayList<>(src.flavorTags) : new ArrayList<>();
        copy.specialEffects = src.specialEffects != null ? new ArrayList<>(src.specialEffects) : new ArrayList<>();
        copy.potionEffects = src.potionEffects != null ? new ArrayList<>(src.potionEffects) : new ArrayList<>();
        if (copy.customStats == null) copy.customStats = new HashMap<>();
        if (src.customStats != null) copy.customStats.putAll(src.customStats);
        if (copy.sourceHerbMeta == null) copy.sourceHerbMeta = new HashMap<>();
        if (src.sourceHerbMeta != null) copy.sourceHerbMeta.putAll(src.sourceHerbMeta);
        return copy;
    }

    private void ensurePotionLists(PotionData data) {
        if (data.flavorTags == null) data.flavorTags = new ArrayList<>();
        if (data.specialEffects == null) data.specialEffects = new ArrayList<>();
        if (data.potionEffects == null) data.potionEffects = new ArrayList<>();
        if (data.customStats == null) data.customStats = new HashMap<>();
        if (data.sourceHerbMeta == null) data.sourceHerbMeta = new HashMap<>();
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
    private boolean isTwinCloneItem(ItemStack item) {
        if (!isCustomPotionItem(item)) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        if (meta.getPersistentDataContainer().getOrDefault(POTION_NO_RETURN_KEY, PersistentDataType.INTEGER, 0) == 1) {
            return true;
        }
        return meta.hasLore() && meta.getLore() != null
                && meta.getLore().stream().anyMatch(l -> l != null && l.toLowerCase(Locale.ROOT).contains("bản sao"));
    }

    private boolean isTwinCloneData(PotionData data) {
        if (data == null) return false;
        if (data.noBottleReturn) return true;
        return data.flavorTags != null && data.flavorTags.stream()
                .anyMatch(t -> t != null && t.toLowerCase(Locale.ROOT).contains("bản sao"));
    }
}