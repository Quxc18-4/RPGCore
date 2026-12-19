package vn.minecraft.rPGCore.skills.reaper;

import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager.AntiHealResult;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ReaperMortalWoundSkill implements ISkill {

    public static final String SKILL_ID = "reaper_mortal_wound";
    private static final String MARK_META_PREFIX = "Reaper_Wound_Mark_";

    private static final long BASE_MARK_MS = 2000L;
    private static final long MARK_PER_LEVEL_MS = 500L;       // +0.5s mỗi cấp
    private static final long BASE_ANTIHEAL_MS = 2000L;
    private static final long ANTIHEAL_PER_LEVEL_MS = 750L;   // +0.75s mỗi cấp
    private static final long MAX_TOTAL_ANTIHEAL_MS = 8000L;  // Trần cứng 8s
    private static final long IMMUNITY_MS = 12000L;           // Miễn nhiễm 12s sau khi hết
    private static final int MAX_REFRESHES = 1;               // Tối đa tái kích hoạt thêm 1 lần

    private final JavaPlugin plugin;

    public ReaperMortalWoundSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public String getId() { return SKILL_ID; }
    @Override public String getName() { return "Dấu Ấn Tử Thương"; }
    @Override public String getRequiredClass() { return "reaper"; }
    @Override public Material getIcon() { return Material.WITHER_ROSE; }

    @Override public boolean isPassiveSkill() { return true; } // Đánh dấu là Nội Tại

    @Override public int getMaxLevel() { return 5; }
    @Override public int getRequiredPlayerLevel() { return 26; }

    @Override
    public int getUpgradeCost(int currentLevel) {
        // Mở khóa lần đầu tốn 2 SP, các cấp sau tốn 1 SP
        return currentLevel == 0 ? 2 : 1;
    }

    @Override
    public Map<String, Integer> getRequiredSkills() {
        return Map.of("reaper_blood_strike", 10);
    }

    @Override public double getManaCost(int level) { return 0.0; }
    @Override public long getCooldown(int level) { return 0L; }

    @Override
    public List<String> getDescription(int level) { return getDescription(null, level); }

    @Override
    public List<String> getDescription(Player player, int level) {
        int displayLvl = Math.max(1, level);
        double markSec = getMarkDurationMs(displayLvl) / 1000.0;
        double woundSec = getAntiHealDurationMs(displayLvl) / 1000.0;

        return List.of(
                "§7Đòn chí mạng khắc lên mục tiêu một",
                "§7ấn ký nguyền rủa cắt đứt sinh lực.",
                "",
                "§4[Nội Tại - Dấu Ấn Tử Thương]",
                "§f- Đòn đánh/kỹ năng chí mạng khắc §cDấu Ấn §f(§e" + formatSec(markSec) + "s§f).",
                "§f  §8§o(Tách riêng theo từng người đánh)",
                "§f- Chí mạng lần nữa lên mục tiêu có dấu ấn sẽ tiêu thụ",
                "§f  ấn và gây §4Vết Thương Sâu §ftrong §c" + formatSec(woundSec) + "s§f.",
                "§f- §4Vết Thương Sâu: §fKhóa hoàn toàn hồi phục thông thường.",
                "§f- Có thể tái kích hoạt thêm tối đa §e1 lần§f (tổng tối đa §e8s§f).",
                "§8§o(Sau khi kết thúc, mục tiêu miễn nhiễm 12s)"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        // Kỹ năng nội tại — kích hoạt tự động qua CombatManager.ICombatModifier#onCriticalHit
        return false;
    }

    public static long getMarkDurationMs(int level) {
        int lvl = Math.max(1, level);
        return BASE_MARK_MS + ((lvl - 1) * MARK_PER_LEVEL_MS);
    }

    public static long getAntiHealDurationMs(int level) {
        int lvl = Math.max(1, level);
        return BASE_ANTIHEAL_MS + ((lvl - 1) * ANTIHEAL_PER_LEVEL_MS);
    }

    public static void handleCriticalHit(Player attacker, LivingEntity target, int level) {
        if (level <= 0 || attacker == null || target == null || target.isDead()) return;
        if (!CombatManager.canTarget(attacker, target)) return;

        // Không khắc ấn rác nếu mục tiêu đang miễn nhiễm 12s hoặc đã hết lượt tái kích hoạt
        if (StatusEffectManager.isAntiHealImmune(target)) return;
        if (StatusEffectManager.isAntiHealRefreshCapped(target, MAX_REFRESHES)) return;

        RPGCore core = RPGCore.getInstance();
        String markKey = MARK_META_PREFIX + attacker.getUniqueId();
        long now = System.currentTimeMillis();

        // Kiểm tra dấu ấn của riêng attacker còn hạn hay không
        boolean hasValidMark = false;
        if (target.hasMetadata(markKey)) {
            long markExpire = target.getMetadata(markKey).get(0).asLong();
            if (now < markExpire) {
                hasValidMark = true;
            } else {
                target.removeMetadata(markKey, core);
            }
        }

        if (!hasValidMark) {
            // Đòn chí mạng 1: khắc Dấu Ấn riêng
            long markExpire = now + getMarkDurationMs(level);
            target.setMetadata(markKey, new FixedMetadataValue(core, markExpire));
            target.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, target.getLocation().add(0, 1.4, 0), 4, 0.3, 0.3, 0.3, 0.05);
            attacker.playSound(attacker.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.35f, 1.8f);
            return;
        }

        // Đòn chí mạng 2: tiêu thụ Dấu Ấn để gây hoặc tái kích hoạt Vết Thương Sâu
        target.removeMetadata(markKey, core);
        int antiHealTicks = (int) (getAntiHealDurationMs(level) / 50L);

        AntiHealResult result = StatusEffectManager.tryApplyOrRefreshAntiHeal(
                target, antiHealTicks, MAX_REFRESHES, MAX_TOTAL_ANTIHEAL_MS, IMMUNITY_MS
        );

        if (result == AntiHealResult.APPLIED) {
            target.getWorld().spawnParticle(Particle.SQUID_INK, target.getLocation().add(0, 1.2, 0), 12, 0.4, 0.4, 0.4, 0.08);
            attacker.playSound(attacker.getLocation(), Sound.ENTITY_WITHER_HURT, 0.5f, 1.4f);
            attacker.sendMessage("§4§l[TỬ THƯƠNG] §fĐã khắc §4Vết Thương Sâu §flên mục tiêu!");
        } else if (result == AntiHealResult.REFRESHED) {
            target.getWorld().spawnParticle(Particle.SQUID_INK, target.getLocation().add(0, 1.2, 0), 18, 0.4, 0.4, 0.4, 0.12);
            attacker.playSound(attacker.getLocation(), Sound.ENTITY_WITHER_HURT, 0.6f, 1.1f);
            attacker.sendMessage("§4§l[TỬ THƯƠNG] §fĐã §ctái kích hoạt §4Vết Thương Sâu§f!");
        }
    }

    private static String formatSec(double value) {
        String s = String.format(Locale.US, "%.2f", value);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}