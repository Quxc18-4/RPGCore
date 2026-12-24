package vn.minecraft.rPGCore.skills.summoner;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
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
    private final ElementalDragonProfile profile = new ElementalDragonProfile();

    private static final Map<UUID, DragonSession> ACTIVE_SESSIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, DragonSession> LOCK_ID_TO_SESSION = new ConcurrentHashMap<>();
    private static boolean hooksRegistered = false;

    public DragonSummonUltimateSkill(JavaPlugin plugin) {
        this.plugin = plugin;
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
    @Override public long getCooldown(int level) { return (50L - (level * 5L)) * 1000L; }
    @Override public void onServerDisable() { cleanupAll(); }

    @Override
    public List<String> getDescription(int level) {
        int dur = DragonConfig.getBaseDurationSeconds(level);
        int cdSec = (int) (getCooldown(level) / 1000L);
        int mini = DragonConfig.getBaseMiniCount(level);
        int drPct = (int) Math.round(DragonConfig.getCombatDamageReduction(level) * 100);
        int baPct = (int) Math.round(profile.getBaImpactMult(level) * 100);
        int poolPct = (int) Math.round(profile.getBaPoolTickMult(level) * 100);
        int bombPct = (int) Math.round(profile.getBombMult(level) * 100);
        int divePct = (int) Math.round(profile.getDiveMult(level) * 100);

        return Arrays.asList(
                "§6§o\"Khi bầu trời rực cháy dưới đôi cánh cổ đại, mọi vương quốc đều phải quỳ gối...\"",
                "",
                "§7Thu hồi toàn bộ linh thú và dâng hiến trọn nguồn ma lực",
                "§7để phá vỡ phong ấn cổ, triệu hồi Chúa Rồng từ tầng mây",
                "§7— hoặc đánh thức bầy rồng con giữa lòng hang sâu.",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§f▪ Tiêu hao: §bKhóa toàn bộ Mana §8(Tối thiểu 350)",
                "§f▪ Thời gian: §a" + dur + " giây §8| §fHồi chiêu: §b" + cdSec + " giây §8(Sau khi phát nổ)",
                "§f▪ Ngoài trời: §61 Chúa Rồng §8(+5s mỗi 200 Mana dư, tối đa +30s)",
                "§f▪ Trong hang: §e" + mini + " Rồng Con §8(+1 con mỗi 250 Mana dư, tối đa 10)",
                "§f▪ Buff chủ nhân: §a+" + drPct + "% Miễn thương §8| §a+15% Tốc chạy",
                "§f▪ Hơi thở: §c" + baPct + "% §fST phép + vùng §c" + poolPct + "%§f/0.5s §8(2 giây)",
                "§f▪ Đòn thứ 3: §eVọt lên gập đầu xả chùm tối đa 6 mục tiêu Stack",
                "",
                "§b§l❖ 6 CHIÊU THỨC NGUYÊN TỐ ❖",
                "§7Xoay hệ mỗi §a5 giây §7hoặc khi thi triển tuyệt kỹ phụ (§aCD 8s§7):",
                "§cHỏa §8(mưa thiên thạch) • §bBăng §8(quật đuôi gai băng) • §fGió §8(xoắn lốc)",
                "§6Đại Địa §8(sóng chấn địa) • §3Tâm Linh §8(trường lực đẩy lùi) • §eÁnh Sáng §8(thần quang)",
                "§7Hệ số nền: §c" + bombPct + "% §7ST phép §8(có cân bằng AoE & khống chế).",
                "",
                "§4§l❖ ĐÒN HỦY DIỆT ❖",
                "§7Trong §a3 giây cuối§7, gầm báo hiệu rồi vút lên trời phát nổ",
                "§7bán kính §e8 block§7, gây §c" + divePct + "% §7ST phép và khóa cứng §e2 giây§7.",
                "",
                "§8▪ Shift+Chuột phải: Gọi hạ / Tiếp tục đánh (Không thể hủy sớm)",
                "§8▪ Chuột phải khi hạ thấp: Cưỡi (Click để dừng/bay, +30% Miễn thương)",
                "",
                "§8§o(Khế ước trói buộc bằng toàn bộ ma lực, kết thúc trong ngọn lửa hủy diệt)"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        UUID ownerId = player.getUniqueId();
        DragonSession active = ACTIVE_SESSIONS.get(ownerId);
        if (active != null && !active.isEnded()) {
            if (DragonConfig.ALLOW_EARLY_DETONATE) active.enterAscendBurstWarning();
            else player.sendMessage("§6§l[Thượng Cổ Long Vương] §fKhông thể thu hồi cho tới khi Thiên Giáng kết thúc!");
            return false;
        }
        if (!(rpgPlayer.getCurrentClass() instanceof SummonerClass sClass)) return false;

        String cdKey = "CD_" + getId();
        long cdLeft = DragonCombatService.readLong(player, cdKey) - System.currentTimeMillis();
        if (cdLeft > 0) {
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", cdLeft / 1000.0) + "s)");
            return false;
        }
        player.removeMetadata(cdKey, plugin);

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
            durSec += Math.min(DragonConfig.MAX_OUTDOOR_BONUS_SECONDS,
                    ((int) Math.floor(excess / DragonConfig.OUTDOOR_BONUS_MANA_STEP)) * DragonConfig.OUTDOOR_BONUS_SECONDS_PER_STEP);
        } else {
            miniCount = Math.min(DragonConfig.MAX_MINI_DRAGONS, DragonConfig.getBaseMiniCount(level) + (int) Math.floor(excess / DragonConfig.INDOOR_BONUS_MANA_STEP));
        }

        player.setMetadata(cdKey, new FixedMetadataValue(plugin, System.currentTimeMillis() + (durSec + 15L) * 1000L));
        DragonElement startElem = profile.pickStartingElement(player);
        DragonSession session = new DragonSession(
                plugin, profile, ACTIVE_SESSIONS, LOCK_ID_TO_SESSION,
                player, rpgPlayer, level, openSky, durSec, miniCount,
                maxMana, avail, excess, startElem,
                p -> applyGlobalCooldown(p, rpgPlayer, level), null
        );
        ACTIVE_SESSIONS.put(ownerId, session);
        if (!session.start(sClass)) {
            ACTIVE_SESSIONS.remove(ownerId);
            player.removeMetadata(cdKey, plugin);
            return false;
        }
        return true;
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
    }
}