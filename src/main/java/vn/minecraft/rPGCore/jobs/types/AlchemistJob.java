package vn.minecraft.rPGCore.jobs.types;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.jobs.core.JobManager;
import vn.minecraft.rPGCore.jobs.core.PlayerJobData;
import vn.minecraft.rPGCore.jobs.core.RPGJob;
import vn.minecraft.rPGCore.jobs.gui.JobSelectionGUI;
import vn.minecraft.rPGCore.jobs.quests.AdvancedQuest;
import vn.minecraft.rPGCore.jobs.quests.QuestAction;
import vn.minecraft.rPGCore.jobs.quests.RPGQuest;
import vn.minecraft.rPGCore.managers.ItemManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class AlchemistJob extends RPGJob {

    private static final String SHOP_SEPARATOR = "§8§m------------------------";
    private static final Map<String, HerbTier> RARE_HERB_TIERS = createRareHerbTierMap();

    private enum HerbTier {
        RARE(4, 6),
        EPIC(10, 14),
        MYTHIC(22, 28),
        LEGENDARY(45, 55);

        final int minCost;
        final int maxCost;

        HerbTier(int minCost, int maxCost) {
            this.minCost = minCost;
            this.maxCost = maxCost;
        }

        int rollCost(Random rand) {
            return minCost + rand.nextInt(maxCost - minCost + 1);
        }
    }

    private static Map<String, HerbTier> createRareHerbTierMap() {
        Map<String, HerbTier> map = new LinkedHashMap<>();
        // RARE (4 - 6 Tinh chất)
        map.put("herb_frost_sprout", HerbTier.RARE);
        map.put("herb_sword_grass", HerbTier.RARE);
        // EPIC (10 - 14 Tinh chất)
        map.put("herb_phoenix_tear", HerbTier.EPIC);
        map.put("herb_prism_orchid", HerbTier.EPIC);
        // MYTHIC (22 - 28 Tinh chất)
        map.put("herb_ancient_blood_bud", HerbTier.MYTHIC);
        map.put("herb_magma_seed", HerbTier.MYTHIC);
        map.put("herb_earth_heart", HerbTier.MYTHIC);
        map.put("herb_abyss_algae", HerbTier.MYTHIC);
        // LEGENDARY (45 - 55 Tinh chất)
        map.put("herb_dark_lotus", HerbTier.LEGENDARY);
        map.put("herb_immortal_bloom", HerbTier.LEGENDARY);
        map.put("herb_yggdrasil_sprout", HerbTier.LEGENDARY);
        return Collections.unmodifiableMap(map);
    }

    private static int getRareHerbCost(String herbId, Random rand) {
        return RARE_HERB_TIERS.getOrDefault(herbId, HerbTier.EPIC).rollCost(rand);
    }

    private final Map<String, RPGQuest> questPool = new HashMap<>();

    public AlchemistJob() {
        super("ALCHEMIST", "Dược Sư");
        registerQuests();
    }

    private void registerQuests() {
        // DAILY QUESTS (NHIỆM VỤ NGÀY)
        questPool.put("DAILY_ALCH_1", new AdvancedQuest("DAILY_ALCH_1", "Thu Hoạch Đầu Mùa", "Thu thập thành công 10 cây Thảo dược bất kỳ ngoài tự nhiên.", 10, QuestAction.ALCH_HARVEST_ANY, null));
        questPool.put("DAILY_ALCH_2", new AdvancedQuest("DAILY_ALCH_2", "Dược Sư Kiên Trì", "Nấu thuốc thất bại (Ra thuốc [Kinh tởm]) 2 lần.", 2, QuestAction.BREW_FAIL, null));
        questPool.put("DAILY_ALCH_3", new AdvancedQuest("DAILY_ALCH_3", "Thử Nghiệm Dung Môi", "Tiến hành thực hiện nấu thuốc 5 lần (Bất kể thành bại).", 5, QuestAction.BREW_ANY, null));
        questPool.put("DAILY_ALCH_4", new AdvancedQuest("DAILY_ALCH_4", "Tay Nghề Thành Thục", "Nấu thuốc thành công xuất sắc 3 lần.", 3, QuestAction.BREW_SUCCESS, null));

        // WEEKLY QUESTS (NHIỆM VỤ TUẦN)
        questPool.put("WEEKLY_ALCH_1", new AdvancedQuest("WEEKLY_ALCH_1", "Thợ Săn Thảo Dược Quý", "Thu thập 15 cây Thảo dược có phẩm chất từ RARE trở lên.", 15, QuestAction.ALCH_HARVEST_RARE, null));
        questPool.put("WEEKLY_ALCH_2", new AdvancedQuest("WEEKLY_ALCH_2", "Đại Gia Tinh Chất", "Tìm thấy và tích lũy được 20 Tinh Chất Ma Lực.", 20, QuestAction.COLLECT_MANA_ESSENCE, null));
        questPool.put("WEEKLY_ALCH_3", new AdvancedQuest("WEEKLY_ALCH_3", "Đơn Hàng Hoàng Gia", "Chế tạo thành công 2 bình thuốc đạt phẩm chất [Hoàn hảo] hoặc [Cường hóa].", 2, QuestAction.BREW_PERFECT, null));
        questPool.put("WEEKLY_ALCH_4", new AdvancedQuest("WEEKLY_ALCH_4", "Bậc Thầy Nghiên Cứu", "Thực hiện nấu thuốc tổng cộng 25 lần (Bất kể thành bại).", 25, QuestAction.BREW_ANY, null));
        questPool.put("WEEKLY_ALCH_5", new AdvancedQuest("WEEKLY_ALCH_5", "Danh Y Đại Tài", "Nấu thuốc thành công đạt chuẩn thuộc tính dược liệu 15 lần.", 15, QuestAction.BREW_SUCCESS, null));
        questPool.put("WEEKLY_ALCH_6", new AdvancedQuest("WEEKLY_ALCH_6", "Học Hỏi Từ Sai Lầm", "Nấu thuốc thất bại làm nổ vạc tổng cộng 5 lần trong tuần.", 5, QuestAction.BREW_FAIL, null));
    }

    @Override
    public Map<String, RPGQuest> getQuests() {
        return questPool;
    }

    @Override
    public ItemStack getIcon(Player player) {
        ItemStack icon = new ItemStack(Material.BREWING_STAND);
        ItemMeta meta = icon.getItemMeta();
        if (meta != null) {
            meta.setDisplayName("§5§lNGHỀ DƯỢC SƯ");
            meta.setLore(getDescription(player));
            icon.setItemMeta(meta);
        }
        return icon;
    }

    @Override
    public List<String> getDescription(Player player) {
        PlayerJobData data = JobManager.getPlayerData(player);
        int level = data != null ? Math.max(0, data.getLevel("ALCHEMIST")) : 0;

        // Chỉ số động theo chốt 01/01/2027 (Mục 5.2 & Mục 6)
        double refundChance = Math.min(level * 0.4, 20.0);
        double statMultiplier = Math.min(100.0 + (Math.max(0, level - 1) * 1.0), 150.0);
        double successBonus = Math.min(level * 0.3, 15.0);
        double toxDecay = Math.min(level * 1.0, 50.0);
        double toxResist = Math.min(level * 0.5, 25.0);
        double overloadReduce = Math.min(level * 0.6, 30.0);
        double harvestBonus = Math.min(level * 0.6, 30.0);

        List<String> lore = new ArrayList<>();
        lore.add("§7Chuyên gia pha chế dược liệu, bậc thầy");
        lore.add("§7kiểm soát độc tố và tinh hoa ma lực.");
        lore.add("");
        lore.add("§fCấp độ hiện tại: §d" + level + "§8/§d" + maxLevel);
        lore.add("");
        lore.add("§a§lNỘI TẠI CƠ BẢN:");
        lore.add("§8▪ §fGiác Quan Tụ Linh: §e" + String.format("%.1f", refundChance) + "% §fcơ hội hoàn trả nguyên liệu.");
        lore.add("§8▪ §fDung Môi Thuần Khiết: §a" + String.format("%.0f", statMultiplier) + "% §fHiệu quả Dược liệu & §a+" + String.format("%.1f", successBonus) + "% §fTỉ lệ thành công.");
        lore.add("§8▪ §fĐề Kháng Kháng Sinh: §b+" + String.format("%.1f", toxDecay) + "% §fXả độc, §c-" + String.format("%.1f", toxResist) + "% §fĐộc nhận & §e-" + String.format("%.1f", overloadReduce) + "% §fPhạt quá tải.");
        lore.add("§8▪ §fThu Hoạch Đại Trà: §6" + String.format("%.1f", harvestBonus) + "% §fTỉ lệ nhận thêm 1 Thảo dược khi hái.");

        boolean hasUlt1 = data != null && data.hasUnlockedSkill("ALCHEMIST", "ALCH_ULT_1");
        boolean hasUlt2 = data != null && data.hasUnlockedSkill("ALCHEMIST", "ALCH_ULT_2");
        boolean hasUlt3 = data != null && data.hasUnlockedSkill("ALCHEMIST", "ALCH_ULT_3");

        if (hasUlt1 || hasUlt2 || hasUlt3) {
            lore.add("");
            lore.add("§d§lKỸ NĂNG TỐI THƯỢNG ĐÃ MỞ:");
            if (hasUlt1) lore.add("§8▪ §eNhà Pha Chế Đại Tài: §f+10% Tỉ lệ thành công, 33% cơ hội thuốc x2 sức mạnh.");
            if (hasUlt2) lore.add("§8▪ §eKháng Thể Độc Tố: §f+50% Xả độc, -35% độc nhận (Max: 65%), -15% phạt quá tải (Max: 50%).");
            if (hasUlt3) lore.add("§8▪ §eMẹ Thiên Nhiên: §f+50% Tỉ lệ rớt thêm thuốc, 15% bạo kích rớt x3.");
        }
        return lore;
    }

    // =========================================
    // SHOP DƯỢC SƯ
    // =========================================
    @Override
    public String getShopGUITitle() {
        return "§l§5CỬA HÀNG DƯỢC SƯ";
    }

    @Override
    public void openShop(Player player) {
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null) {
            player.sendMessage("§cDữ liệu nghề nghiệp chưa sẵn sàng!");
            return;
        }

        Inventory inv = Bukkit.createInventory(null, 54, getShopGUITitle());
        ItemManager im = RPGCore.getInstance().getItemManager();
        int jobLevel = Math.max(0, data.getLevel("ALCHEMIST"));

        ItemStack border = new ItemStack(Material.PURPLE_STAINED_GLASS_PANE);
        ItemMeta boMeta = border.getItemMeta();
        if (boMeta != null) {
            boMeta.setDisplayName(" ");
            border.setItemMeta(boMeta);
        }
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) inv.setItem(i, border);
        }

        // --- HÀNG 2 (Slot 10-16): ĐẠO CỤ ĐẶC QUYỀN (Mua bằng Tinh Chất) ---
        inv.setItem(10, createEssenceItem(im.buildItem("misc_job_change_card", 1), "ALCH_CHANGE", data, 1, 100, true, 1));
        inv.setItem(11, createEssenceItem(im.buildItem("alch_thermal_flask_water_empty", 1), "ALCH_FLASK", data, 5, 20, jobLevel >= 5, 5));
        inv.setItem(12, createEssenceItem(im.buildItem("alch_silver_spoon", 1), "ALCH_SPOON", data, 3, 50, jobLevel >= 15, 15));
        inv.setItem(13, createEssenceItem(im.buildItem("alch_magnifying_glass", 1), "ALCH_GLASS", data, 2, 40, jobLevel >= 20, 20));
        inv.setItem(14, createEssenceItem(im.buildItem("alch_lost_recipe", 1), "ALCH_RECIPE", data, 5, 150, jobLevel >= 30, 30));
        inv.setItem(15, createEssenceItem(im.buildItem("catalyst_purity", 1), "ALCH_CAT_PURITY", data, 10, 30, jobLevel >= 10, 10));
        inv.setItem(16, createEssenceItem(im.buildItem("catalyst_chaos", 1), "ALCH_CAT_CHAOS", data, 5, 60, jobLevel >= 40, 40));

        // --- HÀNG 3 & HÀNG 4: XOAY TUA THẢO DƯỢC RANDOM THEO THÁNG ---
        Calendar cal = Calendar.getInstance();
        Random shopRand = new Random(cal.get(Calendar.YEAR) * 100L + cal.get(Calendar.MONTH));

        List<String> rareHerbs = new ArrayList<>(RARE_HERB_TIERS.keySet());
        List<String> commonHerbs = new ArrayList<>(Arrays.asList(
                "herb_blood_grass", "herb_vitality_shroom", "herb_swift_maple", "herb_muscle_root",
                "herb_ruby_petal", "herb_mana_shroom", "herb_glow_bloom", "herb_blue_fern",
                "herb_stone_root", "herb_water_lung_moss", "herb_dry_vine", "herb_wolf_sand_seed"
        ));

        Collections.shuffle(rareHerbs, shopRand);
        Collections.shuffle(commonHerbs, shopRand);

        // --- HÀNG 3 (Slot 19-25): Thảo dược Rare+ (Mua bằng Tinh chất theo bậc phẩm chất) ---
        for (int i = 0; i < 7 && i < rareHerbs.size(); i++) {
            String herbId = rareHerbs.get(i);
            int cost = getRareHerbCost(herbId, shopRand);
            inv.setItem(19 + i, createEssenceItem(im.buildItem(herbId, 1), "ALCH_ROT_RARE_" + i, data, 5, cost, jobLevel >= 15, 15));
        }

        // --- HÀNG 4 (Slot 28-34): Thảo dược Phổ thông (Mua bằng Xu Đồng) ---
        for (int i = 0; i < 7 && i < commonHerbs.size(); i++) {
            int cost = 1000 + shopRand.nextInt(2001); // 1000 - 3000 Xu Đồng
            inv.setItem(28 + i, createCoinItem(im.buildItem(commonHerbs.get(i), 1), "ALCH_ROT_COM_" + i, data, 50, cost, jobLevel >= 5, 5));
        }

        // --- HÀNG 5 (Slot 37-42): HÀNG VANILLA & NƯỚC NỀN (Mua bằng Xu Đồng) ---
        inv.setItem(37, createCoinItem(new ItemStack(Material.CAULDRON), "ALCH_VAN_CAULDRON", data, 5, 40960, true, 1));
        inv.setItem(38, createCoinItem(new ItemStack(Material.GLASS_BOTTLE), "ALCH_VAN_BOTTLE", data, 64, 10, true, 1));
        inv.setItem(39, createCoinItem(im.buildItem("water_sweet", 1), "ALCH_WATER_SWEET", data, 20, 8192, true, 1));
        inv.setItem(40, createCoinItem(im.buildItem("water_tasteless", 1), "ALCH_WATER_TASTELESS", data, 20, 8192, true, 1));
        inv.setItem(41, createCoinItem(im.buildItem("water_salty", 1), "ALCH_WATER_SALTY", data, 20, 8192, true, 1));
        inv.setItem(42, createCoinItem(im.buildItem("water_cave", 1), "ALCH_WATER_CAVE", data, 20, 8192, jobLevel >= 10, 10));

        ItemStack back = new ItemStack(Material.RED_STAINED_GLASS_PANE);
        ItemMeta bMeta = back.getItemMeta();
        if (bMeta != null) {
            bMeta.setDisplayName("§c§l[!] QUAY LẠI HỒ SƠ");
            back.setItemMeta(bMeta);
        }
        inv.setItem(53, back);

        player.openInventory(inv);
    }

    private ItemStack createEssenceItem(ItemStack baseItem, String purchaseId, PlayerJobData data, int maxStock, int tokenCost, boolean isUnlocked, int reqLevel) {
        return createShopItem(baseItem, purchaseId, data, maxStock, tokenCost, "buy_essence_cost", "§b" + tokenCost + " Tinh Chất Ma Lực", isUnlocked, reqLevel);
    }

    private ItemStack createCoinItem(ItemStack baseItem, String purchaseId, PlayerJobData data, int maxStock, int coinCost, boolean isUnlocked, int reqLevel) {
        return createShopItem(baseItem, purchaseId, data, maxStock, coinCost, "buy_coin_cost", "§6" + coinCost + " Xu Đồng", isUnlocked, reqLevel);
    }

    private ItemStack createShopItem(
            ItemStack baseItem,
            String purchaseId,
            PlayerJobData data,
            int maxStock,
            int cost,
            String costPdcKey,
            String costLabel,
            boolean isUnlocked,
            int reqLevel
    ) {
        if (baseItem == null) return new ItemStack(Material.AIR);
        ItemStack item = baseItem.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        int currentBought = data.getPurchasedAmount(purchaseId);
        if (!isUnlocked) {
            meta.setDisplayName("§c§l🔒 CHƯA MỞ KHÓA"); meta.setLore(Arrays.asList("§7Yêu cầu Cấp độ Dược Sư: §d" + reqLevel)); item.setType(Material.BARRIER);
            meta.setDisplayName("§c§lCHƯA MỞ KHÓA");
            meta.setLore(Collections.singletonList("§7Yêu cầu Cấp độ Dược Sư: §d" + reqLevel));
            item.setType(Material.BARRIER);
        } else if (maxStock != 99 && maxStock != 999 && currentBought >= maxStock) {
            String rawName = meta.hasDisplayName() ? stripLegacyColors(meta.getDisplayName()) : item.getType().name();
            meta.setDisplayName("§8§m" + rawName);
            meta.setLore(Collections.singletonList("§c§lĐÃ HẾT HÀNG THÁNG NÀY"));
        } else {
            List<String> lore = (meta.hasLore() && meta.getLore() != null)
                    ? new ArrayList<>(meta.getLore())
                    : new ArrayList<>();
            lore.add("");
            lore.add(SHOP_SEPARATOR);
            lore.add("§fGiá: " + costLabel);
            if (maxStock < 90) {
                lore.add("§fGiới hạn mua: §a" + currentBought + "§8/§a" + maxStock + " §7(Tháng này)");
            }

            RPGCore plugin = RPGCore.getInstance();
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            pdc.set(new NamespacedKey(plugin, costPdcKey), PersistentDataType.INTEGER, cost);
            pdc.set(new NamespacedKey(plugin, "buy_id"), PersistentDataType.STRING, purchaseId);
            pdc.set(new NamespacedKey(plugin, "buy_max"), PersistentDataType.INTEGER, maxStock);
            meta.setLore(lore);
        }
        item.setItemMeta(meta);
        return item;
    }

    @Override
    public void handleShopClick(InventoryClickEvent event) {
        Player player = (Player) event.getWhoClicked();
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null) {
            player.sendMessage("§cDữ liệu nghề nghiệp chưa sẵn sàng!");
            return;
        }

        int slot = event.getRawSlot();
        if (slot == 53) {
            JobSelectionGUI.openStatusMenu(player);
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        ItemMeta meta = clicked.getItemMeta();
        if (meta == null) return;

        RPGCore plugin = RPGCore.getInstance();
        NamespacedKey buyIdKey = new NamespacedKey(plugin, "buy_id");
        NamespacedKey maxKey = new NamespacedKey(plugin, "buy_max");
        NamespacedKey essenceCostKey = new NamespacedKey(plugin, "buy_essence_cost");
        NamespacedKey coinCostKey = new NamespacedKey(plugin, "buy_coin_cost");

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String buyId = pdc.get(buyIdKey, PersistentDataType.STRING);
        if (buyId == null) return;

        int maxStock = pdc.getOrDefault(maxKey, PersistentDataType.INTEGER, 0);
        if (maxStock != 99 && maxStock != 999 && data.getPurchasedAmount(buyId) >= maxStock) {
            player.sendMessage("§cĐã đạt giới hạn mua sản phẩm này trong tháng!");
            return;
        }

        ItemManager im = plugin.getItemManager();
        ItemStack cleanReward = clicked.clone();
        cleanReward.setAmount(1);
        ItemMeta cleanMeta = cleanReward.getItemMeta();
        if (cleanMeta != null) {
            // Xóa sạch toàn bộ PDC shop khỏi vật phẩm trao tay
            PersistentDataContainer cleanPdc = cleanMeta.getPersistentDataContainer();
            cleanPdc.remove(buyIdKey);
            cleanPdc.remove(maxKey);
            cleanPdc.remove(essenceCostKey);
            cleanPdc.remove(coinCostKey);

            // Cắt đúng phần footer shop từ dòng SHOP_SEPARATOR trở xuống (không xóa bừa lore chứa "---")
            if (cleanMeta.hasLore() && cleanMeta.getLore() != null) {
                List<String> cleanLore = new ArrayList<>(cleanMeta.getLore());
                int sepIdx = cleanLore.lastIndexOf(SHOP_SEPARATOR);
                if (sepIdx >= 0) {
                    int cutStart = (sepIdx > 0 && cleanLore.get(sepIdx - 1).isEmpty()) ? sepIdx - 1 : sepIdx;
                    cleanLore.subList(cutStart, cleanLore.size()).clear();
                }
                cleanMeta.setLore(cleanLore.isEmpty() ? null : cleanLore);
            }
            cleanReward.setItemMeta(cleanMeta);
        }

        boolean paymentSuccess = false;
        if (pdc.has(essenceCostKey, PersistentDataType.INTEGER)) {
            int cost = pdc.getOrDefault(essenceCostKey, PersistentDataType.INTEGER, 0);
            ItemStack essenceCost = im.buildItem("essence_mana", 1);
            if (essenceCost != null && im.takeItem(player, essenceCost, cost)) {
                paymentSuccess = true;
            } else {
                player.sendMessage("§cKhông đủ " + cost + " Tinh Chất Ma Lực!");
            }
        } else if (pdc.has(coinCostKey, PersistentDataType.INTEGER)) {
            int cost = pdc.getOrDefault(coinCostKey, PersistentDataType.INTEGER, 0);
            if (plugin.getCurrencyManager().takePhysicalCurrency(player, cost)) {
                paymentSuccess = true;
            } else {
                player.sendMessage("§cBạn không có đủ " + cost + " Xu Đồng để mua vật phẩm này!");
            }
        }

        if (paymentSuccess) {
            data.addPurchase(buyId, 1);
            giveOrDrop(player, cleanReward);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.3f);
            openShop(player);
        } else {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        }
    }

    // =========================================
    // CÂY KỸ NĂNG DƯỢC SƯ
    // =========================================
    @Override
    public String getSkillTreeGUITitle() {
        return "§l§5CÂY KỸ NĂNG DƯỢC SƯ";
    }

    @Override
    public void openSkillTree(Player player) {
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || data.getLevel("ALCHEMIST") < 50) {
            player.sendMessage("§c§l(!) §cKỹ năng tối thượng chỉ mở khóa khi đạt Cấp 50!");
            player.closeInventory();
            return;
        }

        Inventory inv = Bukkit.createInventory(null, 45, getSkillTreeGUITitle());
        ItemStack glass = new ItemStack(Material.PURPLE_STAINED_GLASS_PANE);
        ItemMeta gMeta = glass.getItemMeta();
        if (gMeta != null) {
            gMeta.setDisplayName(" ");
            glass.setItemMeta(gMeta);
        }
        for (int i = 0; i < 45; i++) inv.setItem(i, glass);

        inv.setItem(13, createSkillIcon("ALCH_INFO", Material.BOOK, "§d§lTHÔNG TIN ĐIỂM JP", 0, data,
                "§fSố JP hiện có: §d" + data.getJobPoints("ALCHEMIST")));
        inv.setItem(29, createSkillIcon("ALCH_ULT_1", Material.BREWING_STAND, "§e§lNHÀ PHA CHẾ ĐẠI TÀI", 3, data,
                "§fCộng thêm 10% Tỉ lệ thành công.",
                "§fKhi nấu thuốc có 33% cơ hội",
                "§fx2 sức mạnh dược liệu (Đạt 200%)."));
        inv.setItem(31, createSkillIcon("ALCH_ULT_2", Material.FERMENTED_SPIDER_EYE, "§c§lKHÁNG THỂ ĐỘC TỐ", 3, data,
                "§f+50% tốc độ đào thải độc tố.",
                "§f-35% độc tính nhận vào (nhân, trần 65%).",
                "§f-15% ST & thời lượng phạt quá tải (trần 50%)."));
        inv.setItem(33, createSkillIcon("ALCH_ULT_3", Material.WHEAT_SEEDS, "§b§lMẸ THIÊN NHIÊN", 3, data,
                "§fCộng dồn nội tại: +50% cơ hội rớt",
                "§fthêm 1 thảo dược khi hái (tổng 80%).",
                "§fCó 15% cơ hội bạo kích rớt x3."));

        ItemStack back = new ItemStack(Material.RED_STAINED_GLASS_PANE);
        ItemMeta bMeta = back.getItemMeta();
        if (bMeta != null) {
            bMeta.setDisplayName("§c§l[!] QUAY LẠI HỒ SƠ");
            back.setItemMeta(bMeta);
        }
        inv.setItem(44, back);
        player.openInventory(inv);
    }

    private ItemStack createSkillIcon(String skillId, Material mat, String name, int jpCost, PlayerJobData data, String... desc) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.setDisplayName(name);
        List<String> lore = new ArrayList<>();
        lore.add("§7Nội tại Kỹ năng Tối thượng");
        lore.add("");
        for (String line : desc) lore.add("§8▪ " + line);
        lore.add("");
        if (!"ALCH_INFO".equals(skillId)) {
            if (data.hasUnlockedSkill("ALCHEMIST", skillId)) {
                lore.add("§a§l✔ ĐÃ KÍCH HOẠT VÀ ĐANG HOẠT ĐỘNG");
            } else {
                lore.add("§e§lCLICK ĐỂ HỌC KỸ NĂNG NÀY!");
                lore.add("§fTiêu hao: §d" + jpCost + " JP");
            }
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    @Override
    public void handleSkillTreeClick(InventoryClickEvent event) {
        Player player = (Player) event.getWhoClicked();
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null) return;

        int slot = event.getRawSlot();
        if (slot == 44) {
            JobSelectionGUI.openStatusMenu(player);
            return;
        }
        if (slot == 29) processSkillPurchase(player, data, "ALCH_ULT_1", 3);
        else if (slot == 31) processSkillPurchase(player, data, "ALCH_ULT_2", 3);
        else if (slot == 33) processSkillPurchase(player, data, "ALCH_ULT_3", 3);
    }

    private void processSkillPurchase(Player player, PlayerJobData data, String skillId, int cost) {
        if (data.hasUnlockedSkill("ALCHEMIST", skillId)) return;
        if (data.getJobPoints("ALCHEMIST") >= cost) {
            data.addJobPoints("ALCHEMIST", -cost);
            data.unlockSkill("ALCHEMIST", skillId);
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            openSkillTree(player);
        } else {
            player.sendMessage("§cBạn không có đủ " + cost + " JP để học kỹ năng này!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        }
    }

    // =========================================
    // TRẢ THƯỞNG NHIỆM VỤ DƯỢC SƯ (XỬ LÝ TRÀN TÚI)
    // =========================================
    @Override
    public List<String> getDailyRewardLore(int milestone) {
        if (milestone == 1 || milestone == 2) return Collections.singletonList("§b+1 Tinh Chất Ma Lực");
        return Collections.singletonList("§b+2 Tinh Chất Ma Lực");
    }

    @Override
    public List<String> getWeeklyRewardLore() {
        return Collections.singletonList("§b+15 Tinh Chất Ma Lực");
    }

    @Override
    public void giveDailyMilestoneReward(Player player, int milestone) {
        ItemManager im = RPGCore.getInstance().getItemManager();
        int essenceCount = (milestone == 1 || milestone == 2) ? 1 : 2;
        ItemStack essence = im.buildItem("essence_mana", essenceCount);
        if (essence != null) {
            giveOrDrop(player, essence);
        }
    }

    @Override
    public void giveWeeklyMilestoneReward(Player player) {
        ItemManager im = RPGCore.getInstance().getItemManager();
        ItemStack essence = im.buildItem("essence_mana", 15);
        if (essence != null) {
            giveOrDrop(player, essence);
        }
    }

    // =====================================================================
    // STATIC HELPERS CHO BREWING ENGINE & TOXICITY MANAGER (CHỐT 01/01/2027)
    // =====================================================================
    public static boolean hasUltimate(Player player, String ultId) {
        if (player == null || ultId == null) return false;
        PlayerJobData data = JobManager.getPlayerData(player);
        return data != null && data.hasUnlockedSkill("ALCHEMIST", ultId);
    }

    /** Hệ số nhân stats dược liệu: 0.5 (job khác), 1.0 -> 1.5 (Alchemist), 2.0 (bạo kích Ult 1). */
    public static double getStatMultiplier(Player player, boolean[] isCritEnhanced) {
        if (player == null) return 0.5;
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || !"ALCHEMIST".equals(data.getJobId())) return 0.5;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        double multiplier = Math.min(1.0 + (Math.max(0, level - 1) * 0.01), 1.50);

        if (hasUltimate(player, "ALCH_ULT_1") && Math.random() <= 0.33) {
            multiplier = 2.0;
            if (isCritEnhanced != null && isCritEnhanced.length > 0) {
                isCritEnhanced[0] = true;
            }
        }
        return Math.min(multiplier, 2.0);
    }

    /** Tỉ lệ thành công cộng thêm (tối đa +15% + 10% Ult 1). */
    public static double getSuccessRateBonus(Player player) {
        if (player == null) return 0.0;
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || !"ALCHEMIST".equals(data.getJobId())) return 0.0;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        double bonus = Math.min(level * 0.3, 15.0);
        if (hasUltimate(player, "ALCH_ULT_1")) bonus += 10.0;
        return bonus;
    }

    /** % tăng tốc độ xả độc (Nội tại +1.0%/Lv max +50% + Ult 2 +50% = +100% ở Lv 50). */
    public static double getToxDecayBonus(Player player) {
        if (player == null) return 0.0;
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || !"ALCHEMIST".equals(data.getJobId())) return 0.0;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        double bonus = Math.min(level * 1.0, 50.0);
        if (hasUltimate(player, "ALCH_ULT_2")) bonus += 50.0;
        return bonus;
    }

    /** % giảm độc tính nhận vào từ nội tại (-0.5%/Lv, tối đa 25% ở Lv 50). Ult 2 tính nhân riêng trong ToxicityManager. */
    public static double getToxResistance(Player player) {
        if (player == null) return 0.0;
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || !"ALCHEMIST".equals(data.getJobId())) return 0.0;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        return Math.min(level * 0.5, 25.0);
    }

    /** % giảm ST và thời lượng phạt quá tải (-0.6%/Lv max 30% + Ult 2 15% = 45%, khóa trần 50%). */
    public static double getOverloadPenaltyReduction(Player player) {
        if (player == null) return 0.0;
        PlayerJobData data = JobManager.getPlayerData(player);
        if (data == null || !"ALCHEMIST".equals(data.getJobId())) return 0.0;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        double reduction = Math.min(level * 0.6, 30.0);
        if (hasUltimate(player, "ALCH_ULT_2")) reduction += 15.0;
        return Math.min(reduction, 50.0);
    }

    private static void giveOrDrop(Player player, ItemStack item) {
        player.getInventory().addItem(item).values()
                .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
    }

    private static String stripLegacyColors(String input) {
        return input == null ? "" : input.replaceAll("§[0-9a-fk-orA-FK-OR]", "");
    }
}