package vn.minecraft.rPGCore.jobs.core;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.brewing.BrewingEngine;
import vn.minecraft.rPGCore.brewing.PotionData;
import vn.minecraft.rPGCore.database.MongoManager;
import vn.minecraft.rPGCore.jobs.quests.QuestAction;
import vn.minecraft.rPGCore.managers.ItemManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class JobManager {
    private static final Map<String, RPGJob> registeredJobs = new ConcurrentHashMap<>();
    private static final Map<UUID, PlayerJobData> playerData = new ConcurrentHashMap<>();

    // Lấy Collection từ MongoDB
    private static MongoCollection<Document> getCollection() {
        return MongoManager.getInstance().getDatabase().getCollection("player_jobs");
    }

    public static void registerJob(RPGJob job) {
        if (job == null || job.getId() == null) return;
        registeredJobs.put(job.getId().toUpperCase(), job);
    }

    public static Collection<RPGJob> getAllJobs() {
        return registeredJobs.values();
    }

    public static PlayerJobData getPlayerData(Player player) {
        if (player == null) return null;
        UUID uuid = player.getUniqueId();
        if (!playerData.containsKey(uuid)) {
            loadPlayerData(uuid);
        }
        return playerData.get(uuid);
    }

    public static RPGJob getPlayerJob(Player player) {
        PlayerJobData data = getPlayerData(player);
        if (data == null || data.getJobId() == null) return null;
        return registeredJobs.get(data.getJobId().toUpperCase());
    }

    public static int getPlayerJobLevel(Player player) {
        PlayerJobData data = getPlayerData(player);
        return data != null ? data.getLevel() : 0;
    }

    // ==========================================
    // CÔNG THỨC TÍNH EXP YÊU CẦU CỦA NGHỀ
    // ==========================================
    public static double getRequiredJobExp(int currentLevel) {
        return (Math.pow(currentLevel, 2) * 50) + 500;
    }

    // ==========================================
    // XỬ LÝ CỘNG EXP VÀ TỰ ĐỘNG THĂNG CẤP / NHẬN JP
    // ==========================================
    public static void addExp(Player player, double amount) {
        if (player == null || amount <= 0) return;
        PlayerJobData data = getPlayerData(player);
        RPGJob job = getPlayerJob(player);
        if (data == null || job == null) return;

        int currentLevel = data.getLevel();
        int maxLevel = job.getMaxLevel();

        double currentExp = data.getExp() + amount;
        data.setExp(job.getId(), currentExp);
        player.sendMessage("§a[Nghề Phụ] §fBạn vừa nhận được §e" + String.format("%.1f", amount) + " EXP §fnghề §b" + job.getName() + "§f!");

        boolean leveledUp = false;
        int jpGained = 0;
        double requiredExp = getRequiredJobExp(currentLevel);

        while (requiredExp > 0 && currentExp >= requiredExp) {
            currentExp -= requiredExp;
            if (currentLevel < maxLevel) {
                currentLevel++;
                leveledUp = true;
                requiredExp = getRequiredJobExp(currentLevel);
            } else {
                jpGained++;
                requiredExp = getRequiredJobExp(maxLevel);
            }
        }

        data.setExp(job.getId(), currentExp);

        if (leveledUp) {
            data.setLevel(job.getId(), currentLevel);
            player.sendMessage("");
            player.sendMessage("§e✨ §lCHÚC MỪNG! §fKỹ năng nghề §b" + job.getName() + " §fcủa bạn đã thăng lên §aCấp " + currentLevel + "§f!");
            player.sendMessage("§7(Sử dụng lệnh /job menu để xem các chỉ số mới)");
            player.sendMessage("");
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        }

        if (jpGained > 0) {
            data.addJobPoints(job.getId(), jpGained);
            player.sendMessage("");
            player.sendMessage("§d✨ §lĐỘT PHÁ TỐI THƯỢNG! §fBạn vừa nhận được §d+" + jpGained + " Điểm Kỹ Năng (JP) §fcho nghề §b" + job.getName() + "§f!");
            player.sendMessage("§7(Hãy mở Cây Kỹ Năng để học các nội tại ẩn)");
            player.sendMessage("");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.5f);
        }
    }

    // ==========================================
    // [MỚI]: HỆ THỐNG LƯU TRỮ MONGODB
    // ==========================================
    public static void loadPlayerData(UUID uuid) {
        if (uuid == null) return;
        Document doc = getCollection().find(Filters.eq("_id", uuid.toString())).first();
        PlayerJobData data = new PlayerJobData();

        if (doc != null) {
            data.setJobId(doc.getString("currentJob") != null ? doc.getString("currentJob") : "NONE");
            data.addBlacksmithScraps(getSafeInt(doc, "scraps", 0));

            Document levels = doc.get("levels", Document.class);
            if (levels != null) {
                for (String k : levels.keySet()) {
                    data.setLevel(k, getSafeInt(levels, k, 1));
                }
            }

            Document exps = doc.get("exps", Document.class);
            if (exps != null) {
                for (String k : exps.keySet()) {
                    data.setExp(k, getSafeDouble(exps, k, 0.0));
                }
            }

            Document qProgress = doc.get("questProgress", Document.class);
            if (qProgress != null) {
                for (String k : qProgress.keySet()) {
                    data.setQuestProgress(k, getSafeInt(qProgress, k, 0));
                }
            }

            Document qClaimed = doc.get("questClaimed", Document.class);
            if (qClaimed != null) {
                for (String k : qClaimed.keySet()) {
                    Object claimed = qClaimed.get(k);
                    if (claimed instanceof Boolean b) {
                        data.setQuestClaimed(k, b);
                    }
                }
            }

            Document jPoints = doc.get("jobPoints", Document.class);
            if (jPoints != null) {
                for (String k : jPoints.keySet()) {
                    data.setJobPoints(k, getSafeInt(jPoints, k, 0));
                }
            }

            Document uSkills = doc.get("unlockedSkills", Document.class);
            if (uSkills != null) {
                for (String k : uSkills.keySet()) {
                    List<String> skills = uSkills.getList(k, String.class);
                    if (skills != null) {
                        for (String s : skills) {
                            if (s != null) data.unlockSkill(k, s);
                        }
                    }
                }
            }

            Document sPurchases = doc.get("shopPurchases", Document.class);
            if (sPurchases != null) {
                for (String k : sPurchases.keySet()) {
                    data.getShopMonthlyPurchases().put(k, getSafeInt(sPurchases, k, 0));
                }
            }

            long now = System.currentTimeMillis();
            data.setLastMonthlyShopReset(getSafeLong(doc, "lastMonthlyShopReset", now));
            List<String> dailyList = doc.getList("activeDaily", String.class);
            List<String> weeklyList = doc.getList("activeWeekly", String.class);
            data.setActiveDailyQuests(dailyList != null ? new ArrayList<>(dailyList) : new ArrayList<>());
            data.setActiveWeeklyQuests(weeklyList != null ? new ArrayList<>(weeklyList) : new ArrayList<>());
            data.setDailyMilestone(getSafeInt(doc, "dailyMilestone", 0));
            data.setLastDailyReset(getSafeLong(doc, "lastDailyReset", now));
            data.setLastWeeklyReset(getSafeLong(doc, "lastWeeklyReset", now));
            data.setMerchantAccumulatedCoins(getSafeLong(doc, "merchantAccumulatedCoins", 0L));
        }

        playerData.put(uuid, data);
    }

    public static void savePlayerData(UUID uuid, boolean isAsync) {
        if (uuid == null) return;
        PlayerJobData data = playerData.get(uuid);
        if (data == null) return;

        List<String> dailySnapshot = data.getActiveDailyQuests() != null
                ? new ArrayList<>(data.getActiveDailyQuests()) : new ArrayList<>();
        List<String> weeklySnapshot = data.getActiveWeeklyQuests() != null
                ? new ArrayList<>(data.getActiveWeeklyQuests()) : new ArrayList<>();

        Document doc = new Document("_id", uuid.toString())
                .append("currentJob", data.getJobId())
                .append("scraps", data.getBlacksmithScraps())
                .append("levels", new Document(data.getJobLevelsMap()))
                .append("exps", new Document(data.getJobExpsMap()))
                .append("questProgress", new Document(data.getQuestProgressMap()))
                .append("questClaimed", new Document(data.getQuestClaimedMap()))
                .append("jobPoints", new Document(data.getJobPointsMap()))
                .append("unlockedSkills", new Document(data.getUnlockedSkillsMap()))
                .append("shopPurchases", new Document(data.getShopMonthlyPurchases()))
                .append("lastMonthlyShopReset", data.getLastMonthlyShopReset())
                .append("activeDaily", dailySnapshot)
                .append("activeWeekly", weeklySnapshot)
                .append("dailyMilestone", data.getDailyMilestone())
                .append("lastDailyReset", data.getLastDailyReset())
                .append("lastWeeklyReset", data.getLastWeeklyReset())
                .append("merchantAccumulatedCoins", data.getMerchantAccumulatedCoins());

        if (isAsync) {
            Bukkit.getScheduler().runTaskAsynchronously(RPGCore.getInstance(), () -> {
                try {
                    getCollection().replaceOne(Filters.eq("_id", uuid.toString()), doc, new ReplaceOptions().upsert(true));
                } catch (Exception e) {
                    RPGCore.getInstance().getLogger().severe("[RPGCore] Lỗi lưu dữ liệu Job bất đồng bộ cho UUID: " + uuid);
                    e.printStackTrace();
                }
            });
        } else {
            getCollection().replaceOne(Filters.eq("_id", uuid.toString()), doc, new ReplaceOptions().upsert(true));
        }
    }

    public static void saveAll(boolean isAsync) {
        for (UUID uuid : new ArrayList<>(playerData.keySet())) {
            savePlayerData(uuid, isAsync);
        }
    }

    private static int getSafeInt(Document doc, String key, int defaultValue) {
        Object val = doc.get(key);
        return (val instanceof Number n) ? n.intValue() : defaultValue;
    }

    private static long getSafeLong(Document doc, String key, long defaultValue) {
        Object val = doc.get(key);
        return (val instanceof Number n) ? n.longValue() : defaultValue;
    }

    private static double getSafeDouble(Document doc, String key, double defaultValue) {
        Object val = doc.get(key);
        return (val instanceof Number n) ? n.doubleValue() : defaultValue;
    }

    // ==========================================
    // TỰ ĐỘNG LƯU KHI NGƯỜI CHƠI THOÁT GAME
    // ==========================================
    public static class JobDataListener implements Listener {
        @EventHandler
        public void onJoin(PlayerJoinEvent event) {
            Player player = event.getPlayer();
            loadPlayerData(player.getUniqueId());

            Bukkit.getScheduler().runTaskLater(RPGCore.getInstance(), () -> {
                if (!player.isOnline()) return; // Chặn nạp lại vào RAM nếu thoát trong 1 giây đầu
                JobQuestManager.checkAndResetQuests(player);
            }, 20L);
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            UUID uuid = event.getPlayer().getUniqueId();
            savePlayerData(uuid, true);
            playerData.remove(uuid);
        }
    }

    /* =========================================
     * HOOK API DÀNH CHO CÁC CLASS BÊN NGOÀI
     * ========================================= */
    public static double getForgeBonus(Player player, int itemLevel) {
        RPGJob job = getPlayerJob(player);
        return (job != null) ? job.getForgeSuccessBonus(getPlayerJobLevel(player), itemLevel) : 0.0;
    }

    public static double getLineageBonus(Player player) {
        RPGJob job = getPlayerJob(player);
        return (job != null) ? job.getLineageStarBonus(getPlayerJobLevel(player)) : 0.0;
    }

    public static double getFreshnessBuff(Player player) {
        RPGJob job = getPlayerJob(player);
        return (job != null) ? job.getFreshnessMultiplier(getPlayerJobLevel(player)) : 1.0;
    }

    public static void processMerchantExp(Player player, long amount) {
        if (player == null || amount <= 0) return;
        PlayerJobData data = getPlayerData(player);
        if (data == null || data.getJobId() == null || !data.getJobId().equalsIgnoreCase("MERCHANT")) return;

        int level = Math.max(0, data.getLevel("MERCHANT"));
        double expPerCoin = 0.1 + (level * 0.002);
        double totalExp = amount * expPerCoin;
        addExp(player, totalExp);

        long currentAcc = data.getMerchantAccumulatedCoins();
        long totalCoins = currentAcc + amount;
        long goldUnits = totalCoins / 4096;
        long leftoverCoins = totalCoins % 4096;

        data.setMerchantAccumulatedCoins(leftoverCoins);

        if (goldUnits > 0) {
            double tokenDropChance = Math.min(level * 0.5, 25.0);
            double totalExpected = goldUnits * (tokenDropChance / 100.0);
            int tokens = (int) totalExpected;
            if (Math.random() < (totalExpected - tokens)) tokens++;

            if (tokens > 0) {
                ItemStack tokenItem = RPGCore.getInstance().getItemManager().buildItem("misc_merchant_token", tokens);
                if (tokenItem != null) {
                    HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(tokenItem);
                    for (ItemStack drop : leftOver.values()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), drop);
                    }
                    player.sendMessage("§e§l[Uy Tín Thương Trường] §fDòng tiền giao dịch đạt §6" + goldUnits + " Vàng§f, bạn nhận được §a+" + tokens + " Chứng Nhận Thương Nhân§f!");
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                }
            }
        }
    }

    public static void tryDropManaEssence(Player player, double baseChance) {
        if (player == null) return;
        PlayerJobData data = getPlayerData(player);
        if (data == null || data.getJobId() == null || !data.getJobId().equalsIgnoreCase("ALCHEMIST")) return;

        int level = Math.max(0, data.getLevel("ALCHEMIST"));
        double finalChance = baseChance + (level * 0.1);

        if (finalChance > 0 && Math.random() * 100.0 < finalChance) {
            ItemManager im = RPGCore.getInstance().getItemManager();
            ItemStack essenceItem = im.buildItem("essence_mana", 1);
            if (essenceItem != null) {
                HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(essenceItem);
                for (ItemStack drop : leftOver.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
                player.sendMessage("§b§l[Tinh Tế] §fTrong lúc làm việc, bạn đã tích tụ thành công §b+1 Tinh Chất Ma Lực§f!");
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
                JobQuestManager.handleAction(player, QuestAction.COLLECT_MANA_ESSENCE, 1);
            }
        }
    }

    public static void processAlchemistHarvestExp(Player player, String rarity) {
        if (player == null) return;
        PlayerJobData data = getPlayerData(player);
        if (data == null || data.getJobId() == null || !data.getJobId().equalsIgnoreCase("ALCHEMIST")) return;

        double baseExp = 15.0;
        double multiplier = 1.0;
        if (rarity != null) {
            switch (rarity.toUpperCase()) {
                case "COMMON" -> multiplier = 1.1;
                case "UNCOMMON" -> multiplier = 1.25;
                case "RARE" -> multiplier = 1.5;
                case "EPIC" -> multiplier = 1.75;
                case "MYTHIC" -> multiplier = 2.0;
                case "LEGENDARY" -> multiplier = 2.5;
                default -> multiplier = 1.0;
            }
        }
        addExp(player, baseExp * multiplier);
        JobQuestManager.handleAction(player, QuestAction.ALCH_HARVEST_ANY, 1);

        if (rarity != null && (rarity.equalsIgnoreCase("RARE")
                || rarity.equalsIgnoreCase("EPIC")
                || rarity.equalsIgnoreCase("MYTHIC")
                || rarity.equalsIgnoreCase("LEGENDARY"))) {
            JobQuestManager.handleAction(player, QuestAction.ALCH_HARVEST_RARE, 1);
        }
    }

    public static void processAlchemistBrewExp(Player player, PotionData result, List<ItemManager.ItemData> ingredients) {
        if (player == null || result == null) return;
        PlayerJobData data = getPlayerData(player);
        if (data == null || data.getJobId() == null || !data.getJobId().equalsIgnoreCase("ALCHEMIST")) return;

        double finalExp = 15.0;
        if (result.isRuined) {
            finalExp = 10.0;
            JobQuestManager.handleAction(player, QuestAction.BREW_FAIL, 1);
        } else {
            if (ingredients != null) {
                for (ItemManager.ItemData itemData : ingredients) {
                    if (itemData == null || itemData.rarity == null) continue;
                    switch (itemData.rarity) {
                        case COMMON -> finalExp += 2.0;
                        case UNCOMMON -> finalExp += 5.0;
                        case RARE -> finalExp += 10.0;
                        case EPIC -> finalExp += 20.0;
                        case MYTHIC -> finalExp += 40.0;
                        case LEGENDARY -> finalExp += 80.0;
                    }
                }
            }
            boolean isPerfect = result.flavorTags != null && result.flavorTags.stream()
                    .anyMatch(t -> t != null && t.contains("Cân Bằng Hoàn Hảo"));
            boolean isRefined = result.isEnhanced
                    || BrewingEngine.hasReachedMaxRebrew(result)
                    || (result.flavorTags != null && result.flavorTags.stream()
                    .anyMatch(t -> t != null && t.contains("Tinh Chiết")))
                    || (result.name != null && result.name.contains("Tinh Chiết"));
            double flavorBonus = 1.0;
            if (isPerfect) flavorBonus += 0.15;
            if (isRefined) flavorBonus += 0.15;
            finalExp *= flavorBonus;

            JobQuestManager.handleAction(player, QuestAction.BREW_SUCCESS, 1);
            if (isPerfect || isRefined) {
                JobQuestManager.handleAction(player, QuestAction.BREW_PERFECT, 1);
            }
        }
        JobQuestManager.handleAction(player, QuestAction.BREW_ANY, 1);
        addExp(player, Math.max(5.0, finalExp));
    }
}