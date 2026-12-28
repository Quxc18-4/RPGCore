package vn.minecraft.rPGCore.skills.summoner;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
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
// [TẠM TẮT RỒNG CON]
// import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonFlightController;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonSession;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class DragonSummonUltimateSkill implements ISkill {

    public static final String META_DRAGON_ULT = DragonConfig.META_DRAGON_ULT;

    // [KIỂM TRA KHÔNG GIAN] Căn theo sải cánh/đuôi Long Vương (trái/phải 5.4b, đuôi 5.8b)
    // MAX_AXIS_SCAN = MIN_DRAGON_DIAMETER để không bị chặn nhầm khi đứng sát 1 bức tường
    private static final int MIN_DRAGON_CEILING_HEIGHT = 12;
    private static final int MIN_DRAGON_DIAMETER = 14;
    private static final int MAX_AXIS_SCAN = MIN_DRAGON_DIAMETER;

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
        // [TẠM TẮT RỒNG CON]
        // int mini = DragonConfig.getBaseMiniCount(level);
        int drPct = (int) Math.round(DragonConfig.getCombatDamageReduction(level) * 100);
        int mountedDrPct = (int) Math.round(DragonConfig.MOUNTED_DAMAGE_REDUCTION * 100);
        int baPct = (int) Math.round(profile.getBaImpactMult(level) * 100);
        int poolPct = (int) Math.round(profile.getBaPoolTickMult(level) * 100);
        int bombPct = (int) Math.round(profile.getBombMult(level) * 100);
        int divePct = (int) Math.round(profile.getDiveMult(level) * 100);
        int rainPct = (int) Math.round(profile.getBombMult(level) * DragonConfig.SHIFT_RAIN_BOLT_BOMB_RATIO * 100);
        // [TẠM TẮT RỒNG CON]
        // int overcapPct = (int) Math.round(DragonConfig.INDOOR_OVERCAP_DMG_BONUS * 100);
        int maxEarlyPct = (int) Math.round(DragonConfig.MAX_EARLY_DETONATE_BONUS * 100);
        int rotSec = DragonConfig.ROTATION_ACTIVE_TICKS / 20;
        int warnSec = DragonConfig.ASCEND_WARNING_TICKS / 20;
        String earlyPctPerSec = String.format(Locale.ROOT, "%.1f", DragonConfig.EARLY_DETONATE_BONUS_PER_SEC * 100.0);

        return Arrays.asList(
                "§6§o\"Khi thiên khung rạn vỡ, vạn linh đều quỳ gối trước uy nghiêm cổ long...\"",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§7Thu hồi toàn bộ linh thú và dâng trọn nguồn ma lực",
                "§7để đánh thức huyết mạch Thánh Long giữa chiến trường.",
                "",
                "§f▪ Thời gian duy trì: §a" + dur + " giây §8| §fChuyển Hóa Mana: §eTăng thời gian & ST",
                "§f▪ Miễn thương: §a+" + drPct + "% §8| §fĐòn bắn thường: §c" + baPct + "% §fST Phép §8(+" + poolPct + "%/0.5s)",
                "",
                "§8[Triệu Hồi - Thượng Cổ Long Vương]:",
                "§7- Triệu hồi §61 Thượng Cổ Long Vương §7giáng lâm dưới vòm trời.",
                "§7- Mỗi §b" + (int) DragonConfig.OUTDOOR_BONUS_MANA_STEP + " Mana dư§7: kéo dài thêm §a+" + DragonConfig.OUTDOOR_BONUS_SECONDS_PER_STEP + " giây§7.",
                "§7- Yêu cầu không gian tối thiểu: cao §e" + MIN_DRAGON_CEILING_HEIGHT + " §7& rộng §e" + MIN_DRAGON_DIAMETER + "×" + MIN_DRAGON_DIAMETER + " §7block.",
                // [TẠM TẮT RỒNG CON]
                // "",
                // "§8[Triệu Hồi - Tiểu Long Vương]:",
                // "§7- Nơi Hang Tối, triệu hồi §e" + mini + " Tiểu Long Vương §7(tối đa §e" + DragonConfig.MAX_MINI_DRAGONS + "§7).",
                // "§7- Mỗi §b" + (int) DragonConfig.INDOOR_BONUS_MANA_STEP + " Mana§7: thêm §e+1 con §7& §a+" + DragonConfig.INDOOR_BONUS_DURATION_SECONDS + " giây §8(đủ giới hạn: §c+" + overcapPct + "% ST§8).",
                "",
                "§b§l❖ PHƯỚC LÀNH CỦA THÁNH LONG ❖",
                "§7Mỗi §a" + rotSec + "s§7, Thượng Cổ Long Vương chuyển hệ và giáng §e" + DragonConfig.SHIFT_RAIN_BOLT_COUNT + " tia §c" + rainPct + "% §fST Phép§7.",
                // [TẠM TẮT RỒNG CON]
                // "§7Mỗi Tiểu Long Vương nắm giữ cố định §a1 nguyên tố§7 riêng.",
                "§cHỏa: §7Thiên Hỏa Lưu Tinh §c" + bombPct + "% ST Phép §8| §bBăng: §7Hàn Băng Phi Kích §c" + bombPct + "% ST Phép",
                "§fGió: §7Cuồng Phong Hỗn Độn §c" + bombPct + "% ST Phép §8| §6Đại Địa: §7Đại Địa Rung Chấn §c" + bombPct + "% ST Phép",
                "§3Tâm Linh: §7Điều Khiển Linh Hồn §c" + bombPct + "% ST Phép §8| §eÁnh Sáng: §7Thánh Quang Phán Quyết §c" + bombPct + "% ST Phép",
                "",
                "§4§l❖ THỜI KHẮC SỤP ĐỔ CỦA THÁNH LONG ❖",
                "§7Trong §a" + warnSec + "s cuối§7, vút lên trời rồi phát nổ §c" + divePct + "% §fST Phép",
                "§7trong bán kính §e8 block §7và trói chân §e2 giây§7.",
                "§7Tái kích hoạt để bộc phát sớm: §c+" + earlyPctPerSec + "% ST §7mỗi §e1s còn lại §8(tối đa +" + maxEarlyPct + "%)§7.",
                "",
                "§8▪ §7Shift + Chuột phải để hạ/bay | Chuột phải khi hạ để ngự long §a(+" + mountedDrPct + "% Miễn thương)",
                "",
                "§6§o(Đôi cánh cổ đại khép lại giữa tàn tro, nhưng phước lành của Thánh Long sẽ mãi bất diệt)"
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

        // Chặn trước khi kiểm tra Mana / thu hồi pet / gắn CD nếu hang quá hẹp hoặc trần quá thấp
        String spaceError = checkDragonSummonSpace(player.getLocation());
        if (spaceError != null) {
            player.sendMessage(spaceError);
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
            return false;
        }

        double maxMana = rpgPlayer.getTotalMaxResource();
        double avail = Math.min(maxMana, rpgPlayer.getCurrentResource() + sClass.previewRecalledPetMana(ownerId));
        if (avail < DragonConfig.BASE_MANA_REQUIRED) {
            player.sendMessage("§c§l[!] §fCần tối thiểu §b" + (int) DragonConfig.BASE_MANA_REQUIRED + " Mana §f(Hiện có + thú thu hồi: §e" + (int) avail + "§f)!");
            return false;
        }

        sClass.recallAllPetsForDragon(player);
        double excess = Math.max(0.0, avail - DragonConfig.BASE_MANA_REQUIRED);
        // [TẠM TẮT RỒNG CON] Qua kiểm tra không gian thì luôn triệu hồi Thượng Cổ Long Vương
        // boolean openSky = DragonFlightController.hasOpenSky(player.getLocation());
        boolean openSky = true;
        int durSec = DragonConfig.getBaseDurationSeconds(level);
        int miniCount = 1;

        if (openSky) {
            durSec += ((int) Math.floor(excess / DragonConfig.OUTDOOR_BONUS_MANA_STEP))
                    * DragonConfig.OUTDOOR_BONUS_SECONDS_PER_STEP;
        }
        // [TẠM TẮT RỒNG CON]
        /*
        else {
            int baseMini = DragonConfig.getBaseMiniCount(level);
            int totalSteps = (int) Math.floor(excess / DragonConfig.INDOOR_BONUS_MANA_STEP);
            int maxAddable = Math.max(0, DragonConfig.MAX_MINI_DRAGONS - baseMini);
            int bonusMinis = Math.min(maxAddable, totalSteps);
            miniCount = baseMini + bonusMinis;
            durSec += totalSteps * DragonConfig.INDOOR_BONUS_DURATION_SECONDS;
        }
        */

        long arrivalBufferSec = (long) Math.ceil(DragonConfig.ARRIVAL_TICKS_OUTDOOR / 20.0);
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

    /**
     * Kiểm tra không gian triệu hồi Long Vương.
     * Trả về null nếu đủ rộng; trả về thông báo lỗi nếu bị kẹt hang/trần thấp.
     */
    public static String checkDragonSummonSpace(Location origin) {
        World world = (origin != null) ? origin.getWorld() : null;
        if (world == null) return "§cKhông xác định được vị trí triệu hồi!";

        int cx = origin.getBlockX();
        int cy = origin.getBlockY();
        int cz = origin.getBlockZ();
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight() - 1;

        // 1. Chiều cao trần phía trên người chơi
        for (int dy = 1; dy <= MIN_DRAGON_CEILING_HEIGHT; dy++) {
            int y = cy + dy;
            if (y < minY) continue;
            if (y > maxY) break; // Trên đỉnh world = trời thoáng
            if (isSolidWallOrRoof(world.getBlockAt(cx, y, cz))) {
                return "§cTrần hang quá thấp! Cần tối thiểu " + MIN_DRAGON_CEILING_HEIGHT + " block chiều cao để gọi Long Vương.";
            }
        }

        // 2. Bề rộng ngang ở 2 tầng bay (+3 và +6 block so với chân người chơi)
        int[] checkHeights = {3, 6};
        int minDiagSteps = (int) Math.floor(MIN_DRAGON_DIAMETER / Math.sqrt(2.0)); // 9 bước chéo

        for (int dy : checkHeights) {
            int y = cy + dy;
            if (y < minY) continue;
            if (y > maxY) break;

            if (isSolidWallOrRoof(world.getBlockAt(cx, y, cz))) {
                return "§cKhông gian quá hẹp để triệu hồi Long Vương!";
            }

            int spanX = countOpenRay(world, cx, y, cz, -1, 0) + countOpenRay(world, cx, y, cz, 1, 0) + 1;
            int spanZ = countOpenRay(world, cx, y, cz, 0, -1) + countOpenRay(world, cx, y, cz, 0, 1) + 1;
            if (spanX < MIN_DRAGON_DIAMETER || spanZ < MIN_DRAGON_DIAMETER) {
                return "§cHang quá hẹp! Cần khoảng trống ngang tối thiểu " + MIN_DRAGON_DIAMETER + "×" + MIN_DRAGON_DIAMETER + " block để gọi Long Vương.";
            }

            int diagA = countOpenRay(world, cx, y, cz, 1, 1) + countOpenRay(world, cx, y, cz, -1, -1) + 1;
            int diagB = countOpenRay(world, cx, y, cz, 1, -1) + countOpenRay(world, cx, y, cz, -1, 1) + 1;
            if (diagA < minDiagSteps || diagB < minDiagSteps) {
                return "§cHang quá hẹp để Long Vương sải cánh!";
            }
        }

        return null;
    }

    private static int countOpenRay(World world, int startX, int y, int startZ, int stepX, int stepZ) {
        int open = 0;
        for (int i = 1; i <= MAX_AXIS_SCAN; i++) {
            Block b = world.getBlockAt(startX + stepX * i, y, startZ + stepZ * i);
            if (isSolidWallOrRoof(b)) break;
            open++;
        }
        return open;
    }

    private static boolean isSolidWallOrRoof(Block block) {
        return block.getType().isSolid() && !Tag.LEAVES.isTagged(block.getType());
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