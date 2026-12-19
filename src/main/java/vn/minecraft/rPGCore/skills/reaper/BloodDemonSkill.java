package vn.minecraft.rPGCore.skills.reaper;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.AbstractEnhancementSkill;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public class BloodDemonSkill extends AbstractEnhancementSkill {

    // Nguồn dữ liệu duy nhất dùng chung giữa BloodDemonSkill và ReaperClass
    private static final double[] BURN_RATES = {0.08, 0.12, 0.16};   // Lv1 -> Lv3: 8% / 12% / 16%
    private static final double[] MELEE_BUFFS = {0.50, 0.70, 0.90};  // Lv1 -> Lv3: 50% / 70% / 90%
    private static final double[] SKILL_BUFFS = {0.20, 0.325, 0.45}; // Lv1 -> Lv3: 20% / 32.5% / 45%

    public BloodDemonSkill(JavaPlugin plugin) {
        super(plugin);
    }

    public static double getBurnRate(int level) {
        return BURN_RATES[clampLevel(level) - 1];
    }

    public static double getMeleeBuff(int level) {
        return MELEE_BUFFS[clampLevel(level) - 1];
    }

    public static double getSkillBuff(int level) {
        return SKILL_BUFFS[clampLevel(level) - 1];
    }

    private static int clampLevel(int level) {
        return Math.max(1, Math.min(BURN_RATES.length, level));
    }

    private static String formatPercent(double ratio) {
        double pct = ratio * 100.0;
        return (pct == Math.floor(pct)) ? String.valueOf((int) pct) : String.valueOf(pct);
    }

    @Override public String getId() { return "reaper_blood_demon"; }
    @Override public String getName() { return "Huyết Quỷ"; }
    @Override public String getRequiredClass() { return "reaper"; }
    @Override public Material getIcon() { return Material.NETHER_WART; }

    @Override public int getMaxLevel() { return 3; }
    @Override public int getUpgradeCost(int currentLevel) { return 1; }
    @Override public int getRequiredPlayerLevel() { return 31; }
    public Map<String, Integer> getRequiredSkills() {
        return Map.of(
                "reaper_blood_strike", 10,
                "reaper_deaths_pact", 5,
                "reaper_blood_vitality", 8
        );
    }

    @Override
    public double getManaCost(int level) {
        double cost = 60.0;
        if (level >= 1) cost += 15.0;
        if (level >= 2) cost += 15.0;
        if (level >= 3) cost += 15.0;
        return cost; // Không tốn máu, chỉ tốn Stamina
    }

    @Override
    public long getCooldown(int level) {
        // Lv1: 35s | Lv2: 34s | Lv3: 33s (luôn > 30s)
        double cd = 36.0 - clampLevel(level);
        return (long) (cd * 1000);
    }

    @Override
    public List<String> getDescription(int level) { return getDescription(null, level); }

    @Override
    public List<String> getDescription(Player player, int level) {
        int displayLvl = clampLevel(level);

        String meleeBuff = formatPercent(getMeleeBuff(displayLvl));
        String skillBuff = formatPercent(getSkillBuff(displayLvl));
        String burnRate = formatPercent(getBurnRate(displayLvl));

        return List.of(
                "§7Đánh thức dòng máu ác quỷ chảy trong",
                "§7huyết quản, hóa thân thành Huyết Quỷ.",
                "",
                "§e[Kích Hoạt - Ác Quỷ Thức Tỉnh]",
                "§f- Yêu cầu đang §cTrong Giao Tranh§f và tối thiểu §a80% Máu Tối Đa§f.",
                "§f- Duy trì liên tục cho đến khi sinh lực chạm",
                "§f  ngưỡng §c33%§f hoặc rời khỏi giao tranh.",
                "",
                "§4[Nội Tại - Lời Nguyền Thiêu Đốt]",
                "§f- Thiêu đốt §c" + burnRate + "% Máu Tối Đa§f mỗi giây.",
                "",
                "§a[Nội Tại - Quyền Năng Huyết Quỷ]",
                "§f- Sát thương Đánh thường tăng §c" + meleeBuff + "%§f.",
                "§f- Sát thương Mọi Kỹ năng tăng §c" + skillBuff + "%§f."
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        if (level <= 0) return false;
        int safeLevel = clampLevel(level);

        String cdKey = "CD_" + getId();

        if (player.hasMetadata("BloodDemon_Active")) {
            player.sendMessage("§c§l[!] §fHuyết Quỷ đang hoạt động, không thể ngắt!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }

        if (player.hasMetadata(cdKey)) {
            if (System.currentTimeMillis() < player.getMetadata(cdKey).get(0).asLong()) {
                double timeLeft = (player.getMetadata(cdKey).get(0).asLong() - System.currentTimeMillis()) / 1000.0;
                player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", timeLeft) + "s)");
                return false;
            }
        }

        // Bắt buộc đang trong giao tranh mới được kích hoạt
        if (!rpgPlayer.isInCombat()) {
            player.sendMessage("§c§l[!] §fChỉ có thể kích hoạt Huyết Quỷ khi đang trong giao tranh!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }

        double cost = getManaCost(safeLevel);
        if (rpgPlayer.getCurrentResource() < cost) {
            player.sendMessage("§cKhông đủ Thể lực!");
            return false;
        }

        double maxHp = rpgPlayer.getTotalMaxHealth();
        if (player.getHealth() < maxHp * 0.80) {
            player.sendMessage("§c§l[!] §fCần tối thiểu §a80% Máu Tối Đa§f để Hóa Quỷ!");
            player.playSound(player.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 1.5f);
            return false;
        }

        rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - cost);

        double burnRate = getBurnRate(safeLevel);

        player.setMetadata("Reaper_BloodDemon_Level", new FixedMetadataValue(plugin, safeLevel));
        player.setMetadata("BloodDemon_Active", new FixedMetadataValue(plugin, true));

        player.sendMessage("§4§l[HUYẾT QUỶ] §fĐã đánh thức sức mạnh ác quỷ!");
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.2f);
        player.getWorld().spawnParticle(Particle.EXPLOSION, player.getLocation().add(0, 1, 0), 2);

        startDemonTask(player, rpgPlayer, safeLevel, burnRate);
        return true;
    }

    private void startDemonTask(Player player, RPGPlayer rpgPlayer, int level, double burnRate) {
        long taskId = System.currentTimeMillis();
        player.setMetadata("BloodDemon_Task", new FixedMetadataValue(plugin, taskId));

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                // Tự ngắt nếu out game, chết, bị ghi đè task hoặc rời khỏi giao tranh
                if (!player.isOnline() || player.isDead() || !rpgPlayer.isInCombat() ||
                        (player.hasMetadata("BloodDemon_Task") && player.getMetadata("BloodDemon_Task").get(0).asLong() != taskId)) {
                    endDemonState(player, rpgPlayer, level);
                    this.cancel();
                    return;
                }

                // Đọc Max HP thực tế mỗi tick để tránh lệch ngưỡng khi đổi đồ / mất buff
                AttributeInstance maxHpAttr = player.getAttribute(Attribute.MAX_HEALTH);
                double attrMaxHp = (maxHpAttr != null) ? maxHpAttr.getValue() : rpgPlayer.getTotalMaxHealth();
                double liveMaxHp = Math.min(rpgPlayer.getTotalMaxHealth(), attrMaxHp);

                if (liveMaxHp <= 0) {
                    endDemonState(player, rpgPlayer, level);
                    this.cancel();
                    return;
                }

                double currentHp = player.getHealth();
                double safeFloor = liveMaxHp * 0.33;

                if (currentHp <= safeFloor) {
                    endDemonState(player, rpgPlayer, level);
                    this.cancel();
                    return;
                }

                // Đổi ticks % 20 == 0 -> (ticks > 0 && ticks % 20 == 0) nếu không muốn vừa bấm là mất ngay 1.6 tim
                if (ticks > 0 && ticks % 20 == 0) {
                    double burnAmount = liveMaxHp * burnRate;
                    double newHp = Math.min(attrMaxHp, Math.max(safeFloor, currentHp - burnAmount));
                    player.setHealth(newHp);

                    // Đồng bộ BossBar NGAY sau khi đốt máu
                    vn.minecraft.rPGCore.RPGCore core = vn.minecraft.rPGCore.RPGCore.getInstance();
                    if (core != null && core.getBossBarManager() != null) {
                        core.getBossBarManager().updateBars(player, rpgPlayer);
                    }

                    player.getWorld().playSound(player.getLocation(), Sound.BLOCK_CAMPFIRE_CRACKLE, 0.5f, 1.5f);
                    player.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, player.getLocation().add(0, 1.2, 0), 3, 0.3, 0.3, 0.3, 0.1);

                    if (newHp <= safeFloor) {
                        endDemonState(player, rpgPlayer, level);
                        this.cancel();
                        return;
                    }
                }

                // VFX
                if (ticks % 2 == 0) {
                    player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add((Math.random() - 0.5), 1.0 + Math.random(), (Math.random() - 0.5)), 1, 0, 0, 0, 0, new Particle.DustOptions(Color.BLACK, 1.0f));
                    player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add((Math.random() - 0.5), 1.0 + Math.random(), (Math.random() - 0.5)), 1, 0, 0, 0, 0, new Particle.DustOptions(Color.MAROON, 1.2f));
                }

                ticks++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void endDemonState(Player player, RPGPlayer rpgPlayer, int level) {
        if (player.hasMetadata("BloodDemon_Active")) player.removeMetadata("BloodDemon_Active", plugin);
        if (player.hasMetadata("Reaper_BloodDemon_Level")) player.removeMetadata("Reaper_BloodDemon_Level", plugin);
        if (player.hasMetadata("BloodDemon_Task")) player.removeMetadata("BloodDemon_Task", plugin);

        if (player.isOnline() && !player.isDead()) {
            player.sendMessage("§8§o(Dòng máu ác quỷ đã ngủ yên, bắt đầu tính thời gian hồi chiêu...)");
            player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f);
        }

        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));
        String cdKey = "CD_" + getId();
        player.setMetadata(cdKey, new FixedMetadataValue(plugin, System.currentTimeMillis() + finalCd));

        if (player.isOnline()) {
            startCooldownNotifier(player, finalCd);
        }
    }
}