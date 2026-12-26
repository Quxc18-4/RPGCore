package vn.minecraft.rPGCore.skills.summoner;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonCombatService;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonEventListener;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonFlightController;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonSession;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class DragonSummonUltimateSkill implements ISkill {

    public static final String META_DRAGON_ULT = DragonConfig.META_DRAGON_ULT;

    private final JavaPlugin plugin;
    private static JavaPlugin pluginRef;
    private final ElementalDragonProfile profile = new ElementalDragonProfile();

    private static final Map<UUID, DragonSession> ACTIVE_SESSIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, DragonSession> LOCK_ID_TO_SESSION = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> PERSISTENT_COOLDOWNS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> COOLDOWN_NOTIFY_TASKS = new ConcurrentHashMap<>();
    private static boolean hooksRegistered = false;

    public DragonSummonUltimateSkill(JavaPlugin plugin) {
        this.plugin = plugin;
        pluginRef = plugin;
        Bukkit.getPluginManager().registerEvents(new DragonEventListener(plugin, ACTIVE_SESSIONS), plugin);
        registerGlobalHooks();
    }

    private static void registerGlobalHooks() {
        if (hooksRegistered) return;
        hooksRegistered = true;

        CombatManager.registerCombatModifier(new CombatManager.ICombatModifier() {
            @Override
            public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
                if (!(victim instanceof Player p)) return 0.0;
                DragonSession s = ACTIVE_SESSIONS.get(p.getUniqueId());
                if (s == null || s.isEnded()) return 0.0;
                return isMountedOnDragon(p) ? DragonConfig.MOUNTED_DAMAGE_REDUCTION : DragonConfig.getCombatDamageReduction(s.level());
            }
        });

        CombatManager.registerStatModifier((player, stats) -> {
            DragonSession s = ACTIVE_SESSIONS.get(player.getUniqueId());
            if (s == null || s.isEnded()) return;
            stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + DragonConfig.COMBAT_MOVE_SPEED_BONUS);
        });
    }

    @Override public String getId() { return DragonConfig.SKILL_ID; }
    @Override public String getName() { return "§6§l[TUYỆT KỸ TỐI THƯỢNG: THƯỢNG CỔ LONG VƯƠNG]"; }
    @Override public String getRequiredClass() { return "summoner"; }
    @Override public Material getIcon() { return Material.DRAGON_HEAD; }
    @Override public int getMaxLevel() { return 3; }
    @Override public int getUpgradeCost(int currentLevel) { return 2; }
    @Override public int getRequiredPlayerLevel() { return 50; }
    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }
    @Override public double getManaCost(int level) { return DragonConfig.BASE_MANA_REQUIRED; }
    @Override public long getCooldown(int level) { return DragonConfig.getCooldownMs(level); }
    @Override public void onServerDisable() { cleanupAll(); }

    @Override
    public List<String> getDescription(int level) {
        int dur = DragonConfig.getBaseDurationSeconds(level);
        int cdSec = (int) (getCooldown(level) / 1000L);
        int mini = DragonConfig.getBaseMiniCount(level);
        int baseMana = (int) DragonConfig.BASE_MANA_REQUIRED;
        int drPct = (int) Math.round(DragonConfig.getCombatDamageReduction(level) * 100);
        int moveBonus = (int) Math.round(DragonConfig.COMBAT_MOVE_SPEED_BONUS);
        int mountedDrPct = (int) Math.round(DragonConfig.MOUNTED_DAMAGE_REDUCTION * 100);
        int baPct = (int) Math.round(profile.getBaImpactMult(level) * 100);
        int poolPct = (int) Math.round(profile.getBaPoolTickMult(level) * 100);
        int bombPct = (int) Math.round(profile.getBombMult(level) * 100);
        int divePct = (int) Math.round(profile.getDiveMult(level) * 100);
        int rainPct = (int) Math.round(profile.getBombMult(level) * DragonConfig.SHIFT_RAIN_BOLT_BOMB_RATIO * 100);
        int subseqPct = (int) Math.round(DragonConfig.SHIFT_RAIN_SUBSEQUENT_MULT * 100);
        int maxEarlyPct = (int) Math.round(DragonConfig.MAX_EARLY_DETONATE_BONUS * 100);
        int rotSec = DragonConfig.ROTATION_ACTIVE_TICKS / 20;
        int subBaCd = (int) (DragonConfig.SUB_BA_CD_MS / 1000L);
        int subSkillCd = (int) (DragonConfig.SUB_SKILL_CD_MS / 1000L);
        int warnSec = DragonConfig.ASCEND_WARNING_TICKS / 20;
        String arrivalSec = String.format(Locale.ROOT, "%.1f", DragonConfig.ARRIVAL_TICKS_OUTDOOR / 20.0);
        String shiftSec = String.format(Locale.ROOT, "%.1f", DragonConfig.SHIFT_ANIM_TICKS / 20.0);
        String earlyPctPerSec = String.format(Locale.ROOT, "%.1f", DragonConfig.EARLY_DETONATE_BONUS_PER_SEC * 100.0);

        return Arrays.asList(
                "§6§o\"Khi khe nứt xé toạc bầu trời dưới đôi cánh cổ đại, mọi vương quốc đều phải quỳ gối...\"",
                "",
                "§7Thu hồi toàn bộ linh thú và dâng hiến trọn nguồn ma lực",
                "§7để xé rách không gian, triệu hồi Chúa Rồng giáng lâm",
                "§7— hoặc đánh thức bầy rồng con giữa lòng hang sâu.",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§f▪ Tiêu hao: §bKhóa toàn bộ Mana §8(Tối thiểu " + baseMana + ")",
                "§f▪ Thời gian: §a" + dur + " giây §8| §fHồi chiêu: §b" + cdSec + " giây §8(trước CDR)",
                "§f▪ Giáng lâm: §dXé khe nứt không gian §8(" + arrivalSec + "s ngoài trời, cộng bù riêng • thuần hiệu ứng)",
                "§f▪ Ngoài trời: §61 Chúa Rồng §8(+" + DragonConfig.OUTDOOR_BONUS_SECONDS_PER_STEP + "s mỗi " + (int) DragonConfig.OUTDOOR_BONUS_MANA_STEP + " Mana dư, không giới hạn)",
                "§f▪ Trong hang: §e" + mini + " Rồng Con §8(+1 con & +" + DragonConfig.INDOOR_BONUS_DURATION_SECONDS + "s mỗi " + (int) DragonConfig.INDOOR_BONUS_MANA_STEP + " Mana, tối đa " + DragonConfig.MAX_MINI_DRAGONS + ")",
                "§f▪ Buff chủ nhân: §a+" + drPct + "% Miễn thương §8| §a+" + moveBonus + "% Tốc chạy",
                "§f▪ Hơi thở: §c" + baPct + "% §fST phép + vùng §c" + poolPct + "%§f/0.5s §8(2 giây)",
                "§f▪ Liên Xạ (SubBA): §eCD " + subBaCd + "s §8(tối đa " + DragonConfig.MAX_SUB_BA_PER_ROTATION + " lần/" + rotSec + "s ngoài trời, tối đa " + DragonConfig.MAX_SBA_TARGETS + " mục tiêu Stack)",
                "",
                "§b§l❖ 6 CHIÊU THỨC NGUYÊN TỐ ❖",
                "§7Khởi đầu §angẫu nhiên 1 hệ§7; ngoài trời đổi hệ không lặp vòng sau §a" + rotSec + "s",
                "§7(§e" + shiftSec + "s§7 xoắn lên đỉnh vòm trời, tụ lõi nguyên tố xả §e" + DragonConfig.SHIFT_RAIN_BOLT_COUNT + " tia vòm §c" + rainPct + "% §7ST phép, tối đa §e" + DragonConfig.SHIFT_RAIN_MAX_HITS_PER_TARGET + " hit/mục tiêu§7, hit sau §c" + subseqPct + "% ST§7).",
                "§7Trong hang: mỗi rồng con bay tự do và giữ cố định §a1 nguyên tố riêng§7.",
                "§cHỏa §8(mưa thiên thạch) • §bBăng §8(quật đuôi gai băng) • §fGió §8(xoắn lốc)",
                "§6Đại Địa §8(sóng chấn địa) • §3Tâm Linh §8(trường lực đẩy lùi) • §eÁnh Sáng §8(thần quang)",
                "§7Hệ số nền: §c" + bombPct + "% §7ST phép §8(Special CD " + subSkillCd + "s, max " + DragonConfig.MAX_SPECIAL_PER_ROTATION + "/" + rotSec + "s).",
                "",
                "§4§l❖ ĐÒN HỦY DIỆT ❖",
                "§7Trong §a" + warnSec + " giây cuối§7, gầm báo hiệu rồi vút lên trời phát nổ",
                "§7bán kính §e8 block§7, gây §c" + divePct + "% §7ST phép và khóa cứng §e2 giây§7.",
                "§7Tái kích hoạt sớm để nổ ngay: §c+" + earlyPctPerSec + "% ST §7cho mỗi §e1s còn dư §8(tối đa +" + maxEarlyPct + "%)§7.",
                "",
                "§8▪ Shift+Chuột phải: Gọi hạ / Tiếp tục đánh",
                "§8▪ Chuột phải khi hạ thấp: Cưỡi (Click dừng/bay, 10 tim = 100% máu rồng, +" + mountedDrPct + "% Miễn thương)",
                "",
                "§8§o(Khế ước trói buộc bằng toàn bộ ma lực, kết thúc trong ngọn lửa hủy diệt)"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        UUID ownerId = player.getUniqueId();
        DragonSession active = ACTIVE_SESSIONS.get(ownerId);
        if (active != null && !active.isEnded()) {
            if (DragonConfig.ALLOW_EARLY_DETONATE) {
                active.enterAscendBurstWarning(true);
            } else {
                player.sendMessage("§6§l[Thượng Cổ Long Vương] §fKhông thể thu hồi cho tới khi Thiên Giáng kết thúc!");
            }
            return false;
        }
        if (!(rpgPlayer.getCurrentClass() instanceof SummonerClass sClass)) return false;

        String cdKey = "CD_" + getId();
        long now = System.currentTimeMillis();
        long metaEnd = DragonCombatService.readLong(player, cdKey);
        long memEnd = PERSISTENT_COOLDOWNS.getOrDefault(ownerId, 0L);
        long cdEnd = Math.max(metaEnd, memEnd);
        long cdLeft = cdEnd - now;
        if (cdLeft > 0) {
            if (metaEnd < cdEnd) {
                player.setMetadata(cdKey, new FixedMetadataValue(plugin, cdEnd));
            }
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", cdLeft / 1000.0) + "s)");
            return false;
        }
        player.removeMetadata(cdKey, plugin);
        PERSISTENT_COOLDOWNS.remove(ownerId);

        double maxMana = rpgPlayer.getTotalMaxResource();
        double avail = Math.min(maxMana, rpgPlayer.getCurrentResource() + sClass.previewRecalledPetMana(ownerId));
        if (avail < DragonConfig.BASE_MANA_REQUIRED) {
            player.sendMessage("§c§l[!] §fCần tối thiểu §b" + (int) DragonConfig.BASE_MANA_REQUIRED + " Mana §f(Hiện có + thú thu hồi: §e" + (int) avail + "§f)!");
            return false;
        }

        sClass.recallAllPetsForDragon(player);
        double excess = Math.max(0.0, avail - DragonConfig.BASE_MANA_REQUIRED);
        boolean openSky = DragonFlightController.hasOpenSky(player.getLocation());
        int durSec = DragonConfig.getBaseDurationSeconds(level);
        int miniCount = 1;

        if (openSky) {
            durSec += ((int) Math.floor(excess / DragonConfig.OUTDOOR_BONUS_MANA_STEP))
                    * DragonConfig.OUTDOOR_BONUS_SECONDS_PER_STEP;
        } else {
            int baseMini = DragonConfig.getBaseMiniCount(level);
            int maxAddable = Math.max(0, DragonConfig.MAX_MINI_DRAGONS - baseMini);
            int bonusMinis = Math.min(maxAddable, (int) Math.floor(excess / DragonConfig.INDOOR_BONUS_MANA_STEP));
            miniCount = baseMini + bonusMinis;
            durSec += bonusMinis * DragonConfig.INDOOR_BONUS_DURATION_SECONDS;
        }

        long arrivalBufferSec = openSky ? (long) Math.ceil(DragonConfig.ARRIVAL_TICKS_OUTDOOR / 20.0) : 0L;
        player.setMetadata(cdKey, new FixedMetadataValue(plugin, now + (durSec + arrivalBufferSec + 15L) * 1000L));
        DragonElement startElem = profile.pickStartingElement(player);
        DragonSession session = new DragonSession(
                plugin, profile, ACTIVE_SESSIONS, LOCK_ID_TO_SESSION,
                player, rpgPlayer, level, openSky, durSec, miniCount,
                maxMana, avail, excess, startElem,
                p -> applyPersistentCooldown(p, rpgPlayer, level), null
        );
        ACTIVE_SESSIONS.put(ownerId, session);
        if (!session.start(sClass)) {
            ACTIVE_SESSIONS.remove(ownerId);
            player.removeMetadata(cdKey, plugin);
            return false;
        }
        return true;
    }

    private void applyPersistentCooldown(Player player, RPGPlayer rpgOwner, int level) {
        UUID ownerId = player.getUniqueId();
        long baseCd = getCooldown(level);
        double cdrPct = (rpgOwner != null)
                ? Math.max(0.0, Math.min(80.0, rpgOwner.getTotalStatsMap().getOrDefault("Giảm hồi chiêu", 0.0)))
                : 0.0;
        long finalCd = Math.max(1_000L, (long) (baseCd * (1.0 - (cdrPct / 100.0))));
        long endAt = System.currentTimeMillis() + finalCd;

        PERSISTENT_COOLDOWNS.put(ownerId, endAt);
        String cdKey = "CD_" + getId();
        if (player.isOnline()) {
            player.setMetadata(cdKey, new FixedMetadataValue(plugin, endAt));
        }

        Integer oldTask = COOLDOWN_NOTIFY_TASKS.remove(ownerId);
        if (oldTask != null) Bukkit.getScheduler().cancelTask(oldTask);

        int taskId = new BukkitRunnable() {
            @Override
            public void run() {
                COOLDOWN_NOTIFY_TASKS.remove(ownerId);
                long stored = PERSISTENT_COOLDOWNS.getOrDefault(ownerId, 0L);
                if (stored > System.currentTimeMillis() + 500L) return;
                PERSISTENT_COOLDOWNS.remove(ownerId);
                Player online = Bukkit.getPlayer(ownerId);
                if (online != null && online.isOnline()) {
                    online.removeMetadata(cdKey, plugin);
                    online.sendMessage("§a§l[!] §fKỹ năng §eThượng Cổ Long Vương §fđã sẵn sàng!");
                }
            }
        }.runTaskLater(plugin, Math.max(1L, finalCd / 50L)).getTaskId();
        COOLDOWN_NOTIFY_TASKS.put(ownerId, taskId);
    }

    /** Đồng bộ lại metadata CD_ khi người chơi relog hoặc respawn. */
    public static void syncCooldownMeta(Player p) {
        if (p == null || pluginRef == null) return;
        UUID ownerId = p.getUniqueId();
        long end = PERSISTENT_COOLDOWNS.getOrDefault(ownerId, 0L);
        String cdKey = "CD_" + DragonConfig.SKILL_ID;
        if (end > System.currentTimeMillis()) {
            p.setMetadata(cdKey, new FixedMetadataValue(pluginRef, end));
        } else {
            PERSISTENT_COOLDOWNS.remove(ownerId);
            p.removeMetadata(cdKey, pluginRef);
        }
    }

    // Static hooks giữ nguyên chữ ký cho SummonerClass
    public static boolean isDragonActive(Player p) {
        DragonSession s = p != null ? ACTIVE_SESSIONS.get(p.getUniqueId()) : null;
        return s != null && !s.isEnded();
    }
    public static boolean isMountedOnDragon(Player p) {
        DragonSession s = p != null ? ACTIVE_SESSIONS.get(p.getUniqueId()) : null;
        return s != null && !s.isEnded() && s.isMountedState();
    }
    public static boolean isDragonLockEntity(UUID petId) { return petId != null && LOCK_ID_TO_SESSION.containsKey(petId); }
    public static boolean handleShiftRightClick(Player p) {
        DragonSession s = p != null ? ACTIVE_SESSIONS.get(p.getUniqueId()) : null;
        if (s == null || s.isEnded()) return false;
        s.toggleRecallHold();
        return true;
    }
    public static boolean tryMountNearbyDragon(Player p) {
        DragonSession s = p != null ? ACTIVE_SESSIONS.get(p.getUniqueId()) : null;
        if (s == null || s.isEnded()) return false;
        if (s.isMountedState()) return true;
        if (s.canMountNow()) { s.mountOwner(); return true; }
        return false;
    }
    public static void handleExternalUnregister(UUID lockPetId, SummonerClass sClass, RPGPlayer owner) {
        DragonSession s = LOCK_ID_TO_SESSION.get(lockPetId);
        if (s != null && !s.isEnded()) s.cleanup(false, false);
        if (sClass != null) sClass.unregisterDragonLock(lockPetId, owner, 0.0);
    }
    public static void forceCleanupForOwner(UUID ownerId, boolean startRealCd) {
        DragonSession s = ACTIVE_SESSIONS.get(ownerId);
        if (s != null && !s.isEnded()) s.cleanup(startRealCd, true);
    }
    public static void cleanupAll() {
        for (DragonSession s : new ArrayList<>(ACTIVE_SESSIONS.values())) s.cleanup(false, true);
        ACTIVE_SESSIONS.clear();
        LOCK_ID_TO_SESSION.clear();
        for (Integer taskId : COOLDOWN_NOTIFY_TASKS.values()) Bukkit.getScheduler().cancelTask(taskId);
        COOLDOWN_NOTIFY_TASKS.clear();
    }
}