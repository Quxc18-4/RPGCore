package vn.minecraft.rPGCore.skills.reaper;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BloodSpiderLilySkill implements ISkill {

    private static final String SKILL_ID = "reaper_blood_spider_lily";
    private static final String META_ACTIVE_TASK = "Reaper_SpiderLily_Task";

    // Cấu hình pha bay - treo đỉnh - dậm (Kalpas feel)
    private static final double LEAP_VELOCITY_Y = 1.35;    // Đạt đỉnh ~9.9 block ở tick 13
    private static final double LEAP_FORWARD_SPEED = 0.25;
    private static final int LEAP_TICKS = 13;
    private static final int HOVER_TICKS = 5;              // Khựng 0.25s tại đỉnh để gồng lực
    private static final double SLAM_VELOCITY_Y = -2.20;
    private static final int MAX_SLAM_TICKS = 28;
    private static final int SAFE_FALL_TICKS = 75;         // 13 + 5 + 28 = 46 tick max -> dư 29 tick đệm

    // Cấu hình hình học cầu nổ & 8 cánh đao bỉ ngạn (mặt cắt tam giác 3D, xòe nhanh 0.4s)
    private static final double EXPLOSION_VISUAL_MAX_R = 2.4;
    private static final double EXPLOSION_HIT_RADIUS = 2.6;
    private static final double BLADE_ANCHOR_RADIUS = 2.75;  // Đủ xa để viền trong không cạ mặt cầu 2.4
    private static final double BLADE_BASE_Y = 0.48;         // Nâng nhẹ để đáy tam giác dày không cắm đất
    private static final double BLADE_LEN_START = 4.75;
    private static final double BLADE_LEN_END = 6.25;
    private static final double BLADE_HOOK_START = 0.40;
    private static final double BLADE_HOOK_END = 1.85;       // Mũi cuối uốn hất ngược lên rõ rệt
    private static final int BLADE_SWEEP_TICKS = 8;          // 0.4s (nhanh gấp 2.5 lần bản cũ)
    private static final int BLADE_SPAWN_DELAY_TICKS = 1;    // Bật cánh gần như tức thì khi cầu nổ
    private static final double BLADE_TRUE_DMG_RATIO = 0.70;
    private static final double SECOND_BLADE_DMG_RATIO = 0.10; // Cánh thứ 2 chỉ còn 10% ST
    private static final int MAX_BLADE_HITS_PER_VICTIM = 2;
    private static final int BLADE_COUNT = 8;
    private static final int BLADE_EDGE_SAMPLES = 15;        // Cân đối mật độ & hiệu năng (~376 hạt/khung)
    private static final double[] BLADE_HIT_SAMPLES = {0.15, 0.32, 0.50, 0.68, 0.85, 0.98};

    // Cấu hình lực hất văng xuyên tâm (vừa đủ văng 6-7m và khớp quỹ đạo cánh quét)
    private static final double KNOCKBACK_CENTER_STRENGTH = 1.15;
    private static final double KNOCKBACK_FALLOFF = 0.35;    // Rìa cầu vẫn đẩy 0.80
    private static final double KNOCKBACK_UPWARD_Y = 0.45;

    private final JavaPlugin plugin;

    public BloodSpiderLilySkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public String getId() { return SKILL_ID; }
    @Override public String getName() { return "Huyết Bỉ Ngạn"; }
    @Override public String getRequiredClass() { return "reaper"; }
    @Override public Material getIcon() { return Material.POPPY; }

    @Override public int getMaxLevel() { return 8; }
    @Override public int getRequiredPlayerLevel() { return 36; }
    @Override public boolean isPassiveSkill() { return false; }

    @Override
    public int getUpgradeCost(int currentLevel) {
        return currentLevel == 0 ? 2 : 1;
    }

    @Override
    public Map<String, Integer> getRequiredSkills() {
        return Map.of(
                "reaper_blood_prison", 4,
                "reaper_blood_demon", 1
        );
    }

    @Override
    public double getManaCost(int level) {
        int l = clampLevel(level);
        double cost = 30.0;
        if (l >= 3) cost += 5.0;
        if (l >= 6) cost += 5.0;
        return cost; // Lv1-2: 30 | Lv3-5: 35 | Lv6-8: 40
    }

    @Override
    public long getCooldown(int level) {
        double cd = 29.0 - clampLevel(level); // Lv1: 28s -> Lv8: 21s (luôn > 20s)
        return (long) (cd * 1000.0);
    }

    @Override
    public List<String> getDescription(int level) {
        return getDescription(null, level);
    }

    @Override
    public List<String> getDescription(Player player, int level) {
        int l = clampLevel(level);
        int drawPct = 8 + (l - 1);          // 8% -> 15% Max HP
        int missingPct = 5 + (l - 1);       // 5% -> 12% Máu đã mất (sau khi rút)
        int expDmg = 360 + (l - 1) * 50;    // 360% -> 710% ST Vũ Khí
        int bladeDmg = 240 + (l - 1) * 40;  // 240% -> 520% ST Vũ Khí

        return List.of(
                "§7Vọt cao lên không, tụ huyết khí rồi giáng",
                "§7mạnh xuống đất khai nở đóa Bỉ Ngạn đỏ thẫm.",
                "",
                "§e[Thi Triển - Huyết Hoa Giáng Thế]",
                "§f- Hiến tế §c" + drawPct + "% Máu Tối Đa§f khi bật nhảy.",
                "§f- Đáp đất tạo §ccầu nổ 4x4§f, gây §c" + expDmg + "% ST Vũ Khí§f,",
                "§f  §ehất văng§f kẻ địch ra ngoài và làm chậm §e35%§f (1.5s).",
                "§f- Kèm §eST Chuẩn§f = §c100% máu đã rút §f+ §c" + missingPct + "% máu đã mất§f.",
                "",
                "§4[Khai Nở - Bát Diệp Huyết Đao]",
                "§f- Từ rìa cầu nổ bật nở §c8 cánh đao máu§f ra 8 hướng (~9 block),",
                "§f  quét gập xuống sát đất rồi uốn cong mũi hất lên trên.",
                "§f- Gây §c" + bladeDmg + "% ST Vũ Khí§f, §e70% ST Chuẩn§f trên",
                "§f  và làm chậm §e25%§f (1 giây).",
                "§8§o(ST nổ và cánh hoa cộng dồn; cánh hoa thứ 2 chỉ còn 10% ST)"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        if (level <= 0) return false;
        int safeLevel = clampLevel(level);

        if (player.hasMetadata(META_ACTIVE_TASK)) {
            player.sendMessage("§c§l[!] §fBạn đang thi triển Huyết Bỉ Ngạn!");
            return false;
        }

        String cdKey = "CD_" + getId();
        if (player.hasMetadata(cdKey)) {
            long expire = player.getMetadata(cdKey).get(0).asLong();
            if (System.currentTimeMillis() < expire) {
                double timeLeft = (expire - System.currentTimeMillis()) / 1000.0;
                player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", timeLeft) + "s)");
                return false;
            }
        }

        double manaCost = getManaCost(safeLevel);
        if (rpgPlayer.getCurrentResource() < manaCost) {
            player.sendMessage("§cKhông đủ Thể lực!");
            return false;
        }

        AttributeInstance maxHpAttr = player.getAttribute(Attribute.MAX_HEALTH);
        double attrMaxHp = (maxHpAttr != null) ? maxHpAttr.getValue() : rpgPlayer.getTotalMaxHealth();
        double liveMaxHp = Math.min(rpgPlayer.getTotalMaxHealth(), attrMaxHp);
        if (liveMaxHp <= 0.0) return false;

        double drawRatio = 0.08 + (safeLevel - 1) * 0.01;
        double missingRatio = 0.05 + (safeLevel - 1) * 0.01;
        double drawnBlood = liveMaxHp * drawRatio;
        double currentHp = player.getHealth();

        if (currentHp <= drawnBlood + 1.0) {
            player.sendMessage("§c§l[!] §fKhông đủ Sinh lực để nở Huyết Bỉ Ngạn!");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return false;
        }

        World world = player.getWorld();
        if (world == null) return false;

        // Thanh toán Thể lực, Máu và đồng bộ BossBar ngay
        double remainingHp = Math.max(1.0, Math.min(attrMaxHp, currentHp - drawnBlood));
        rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - manaCost);
        player.setHealth(remainingHp);
        syncBossBar(player, rpgPlayer);

        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(safeLevel));
        player.setMetadata(cdKey, new FixedMetadataValue(plugin, System.currentTimeMillis() + finalCd));
        startCooldownNotifier(player, finalCd);

        // Chốt các biến effectively final cho BukkitRunnable
        final double missingAfterDraw = Math.max(0.0, liveMaxHp - remainingHp);
        final double centerTrueDmg = drawnBlood + (missingAfterDraw * missingRatio);
        final double bladeTrueDmg = centerTrueDmg * BLADE_TRUE_DMG_RATIO;
        final double explosionDmgMulti = 3.60 + (safeLevel - 1) * 0.50; // 360% -> 710%
        final double bladeDmgMulti = 2.40 + (safeLevel - 1) * 0.40;     // 240% -> 520%
        final boolean isDemonActive = player.hasMetadata("BloodDemon_Active");

        // Cấp miễn sát thương rơi tạm thời bằng StatusEffectManager
        StatusEffectManager.grantTemporarySafeFall(player, SAFE_FALL_TICKS);

        Vector horiz = player.getLocation().getDirection().setY(0);
        if (horiz.lengthSquared() > 1e-4) {
            horiz.normalize().multiply(LEAP_FORWARD_SPEED);
        } else {
            horiz.zero();
        }
        player.setVelocity(new Vector(horiz.getX(), LEAP_VELOCITY_Y, horiz.getZ()));

        world.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.1f);
        world.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.8f, 0.6f);
        world.spawnParticle(
                Particle.DUST,
                player.getLocation().add(0, 0.3, 0),
                24, 0.7, 0.25, 0.7, 0,
                new Particle.DustOptions(Color.fromRGB(200, 15, 25), 1.5f)
        );
        player.sendMessage("§4§l[HUYẾT BỈ NGẠN] §fHuyết hoa giáng thế!");

        startJumpHoverSlamTask(
                player, rpgPlayer, world,
                explosionDmgMulti, bladeDmgMulti,
                centerTrueDmg, bladeTrueDmg,
                isDemonActive
        );
        return true;
    }

    // ==========================================
    // GIAI ĐOẠN 1-3: BAY CAO (~9.9m) -> TREO ĐỈNH -> DẬM THIÊN THẠCH
    // ==========================================
    private void startJumpHoverSlamTask(Player player, RPGPlayer rpgPlayer, World startWorld,
                                        double explosionDmgMulti, double bladeDmgMulti,
                                        double centerTrueDmg, double bladeTrueDmg,
                                        boolean isDemonActive) {
        final long taskId = System.currentTimeMillis();
        player.setMetadata(META_ACTIVE_TASK, new FixedMetadataValue(plugin, taskId));

        final Particle.DustOptions leapDust = new Particle.DustOptions(Color.fromRGB(185, 10, 25), 1.3f);
        final Particle.DustOptions chargeDust = new Particle.DustOptions(
                isDemonActive ? Color.fromRGB(35, 0, 8) : Color.fromRGB(255, 65, 35), 1.5f
        );
        final Particle.DustOptions slamCore = new Particle.DustOptions(Color.fromRGB(255, 45, 25), 1.7f);
        final Particle.DustOptions slamShadow = new Particle.DustOptions(Color.fromRGB(45, 0, 10), 1.4f);

        new BukkitRunnable() {
            int phase = 0; // 0: Bay lên | 1: Treo gồng trên đỉnh | 2: Dậm xuống
            int phaseTicks = 0;
            int totalTicks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead() || !startWorld.equals(player.getWorld())
                        || !isTaskOwner(player, taskId) || totalTicks > 52) {
                    cleanupTaskFlag(player, taskId);
                    this.cancel();
                    return;
                }

                if (phase == 0) {
                    Location pLoc = player.getLocation();
                    startWorld.spawnParticle(Particle.DUST, pLoc.clone().add(0, 0.2, 0), 4, 0.3, 0.15, 0.3, 0, leapDust);
                    startWorld.spawnParticle(Particle.FLAME, pLoc.clone().add(0, 0.2, 0), 2, 0.2, 0.1, 0.2, 0.02);

                    boolean hitCeiling = !player.getEyeLocation().clone().add(0, 0.8, 0).getBlock().isPassable();
                    if (phaseTicks >= LEAP_TICKS || hitCeiling) {
                        phase = 1;
                        phaseTicks = 0;
                        player.setVelocity(new Vector(0, 0.04, 0));
                        startWorld.playSound(pLoc, Sound.ENTITY_WARDEN_HEARTBEAT, 1.1f, 1.4f);
                        startWorld.playSound(pLoc, Sound.ITEM_FIRECHARGE_USE, 0.9f, 0.6f);
                    }
                } else if (phase == 1) {
                    // Khựng lại trên đỉnh không trung + vòng huyết khí co tụ về người
                    player.setVelocity(new Vector(0, 0.04, 0));
                    Location center = player.getLocation().add(0, 1.0, 0);
                    double gatherR = Math.max(0.4, 2.2 - phaseTicks * 0.38);
                    for (int i = 0; i < 8; i++) {
                        double a = (2.0 * Math.PI * i / 8.0) + phaseTicks * 0.45;
                        Location ringPt = center.clone().add(Math.cos(a) * gatherR, Math.sin(a * 2) * 0.2, Math.sin(a) * gatherR);
                        startWorld.spawnParticle(Particle.DUST, ringPt, 1, 0, 0, 0, 0, chargeDust);
                    }

                    if (phaseTicks >= HOVER_TICKS) {
                        phase = 2;
                        phaseTicks = 0;
                        player.setVelocity(new Vector(0, SLAM_VELOCITY_Y, 0));
                        startWorld.playSound(player.getLocation(), Sound.ENTITY_WITHER_SHOOT, 1.0f, 0.55f);
                        startWorld.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.0f, 0.45f);
                    }
                } else {
                    Vector vel = player.getVelocity();
                    player.setVelocity(new Vector(vel.getX() * 0.25, SLAM_VELOCITY_Y, vel.getZ() * 0.25));

                    Location pLoc = player.getLocation();
                    startWorld.spawnParticle(Particle.DUST, pLoc.clone().add(0, 0.7, 0), 5, 0.3, 0.4, 0.3, 0, slamCore);
                    startWorld.spawnParticle(Particle.DUST, pLoc.clone().add(0, 1.3, 0), 4, 0.35, 0.4, 0.35, 0, slamShadow);
                    startWorld.spawnParticle(Particle.FLAME, pLoc.clone().add(0, 0.8, 0), 3, 0.25, 0.3, 0.25, 0.03);

                    Location feetCheck = pLoc.clone().subtract(0, 0.35, 0);
                    boolean landed = (phaseTicks >= 2 && (!feetCheck.getBlock().isPassable() || player.isOnGround()))
                            || phaseTicks >= MAX_SLAM_TICKS;

                    if (landed) {
                        final Location impactLoc = snapToNearbyGround(pLoc);
                        triggerSphericalExplosion(
                                player, rpgPlayer, startWorld, impactLoc,
                                explosionDmgMulti, centerTrueDmg, isDemonActive
                        );
                        startSphereShockwaveVfx(startWorld, impactLoc, isDemonActive);
                        startSpiderLilyBladesTask(
                                player, rpgPlayer, startWorld, impactLoc,
                                bladeDmgMulti, bladeTrueDmg, isDemonActive
                        );
                        cleanupTaskFlag(player, taskId);
                        this.cancel();
                        return;
                    }
                }

                phaseTicks++;
                totalTicks++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // GIAI ĐOẠN 4: CẦU NỔ 4x4 + HẤT VĂNG XUYÊN TÂM (ĐỘC LẬP VỚI CÁNH HOA)
    // ==========================================
    private void triggerSphericalExplosion(Player player, RPGPlayer rpgPlayer, World world, Location impactLoc,
                                           double dmgMulti, double trueDmg, boolean isDemonActive) {
        final Set<UUID> hitByExplosion = new HashSet<>();
        final Location sphereCenter = impactLoc.clone().add(0, 0.8, 0);

        world.playSound(impactLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.65f);
        world.playSound(impactLoc, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.9f, 1.4f);
        world.playSound(impactLoc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 0.5f);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, sphereCenter, 1);
        world.spawnParticle(Particle.BLOCK_CRUMBLE, impactLoc.clone().add(0, 0.4, 0), 65, 1.6, 0.6, 1.6, Material.REDSTONE_BLOCK.createBlockData());
        world.spawnParticle(Particle.CRIMSON_SPORE, sphereCenter, 45, 1.8, 1.0, 1.8, 0.06);
        world.spawnParticle(Particle.FLAME, sphereCenter, isDemonActive ? 35 : 22, 1.1, 0.8, 1.1, 0.12);

        double hitRadiusSq = EXPLOSION_HIT_RADIUS * EXPLOSION_HIT_RADIUS;
        for (Entity e : world.getNearbyEntities(sphereCenter, EXPLOSION_HIT_RADIUS, EXPLOSION_HIT_RADIUS, EXPLOSION_HIT_RADIUS)) {
            if (!(e instanceof LivingEntity victim) || e.equals(player) || !CombatManager.canTarget(player, e)) {
                continue;
            }
            Location victimCenter = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            if (victimCenter.distanceSquared(sphereCenter) > hitRadiusSq) {
                continue;
            }
            if (!hitByExplosion.add(victim.getUniqueId())) continue;

            // Sát thương + Slow + Hất văng đồng tâm ra ngoài bán kính cầu
            StatusEffectManager.applySlow(
                    victim,
                    StatusEffectManager.EffectSource.debuff(getId(), 1, player),
                    30, 0.35, 1
            );
            double physDmg = CombatManager.calculateDamage(player, rpgPlayer, victim, dmgMulti, 0.0, false, false);
            applySkillDamageSafely(player, victim, physDmg + trueDmg);

            if (victim.isValid() && !victim.isDead()) {
                applyRadialKnockback(impactLoc, victim);
            }
        }
    }

    // Hiệu ứng khối cầu nổ Fibonacci bung nở 3D từ tâm trong 4 tick
    private void startSphereShockwaveVfx(World world, Location impactLoc, boolean isDemonActive) {
        final Location sphereCenter = impactLoc.clone().add(0, 0.85, 0);
        final Particle.DustOptions moltenCore = new Particle.DustOptions(Color.fromRGB(255, 60, 30), 1.65f);
        final Particle.DustOptions bloodShell = new Particle.DustOptions(Color.fromRGB(165, 0, 22), 1.8f);
        final Particle.DustOptions charAccent = new Particle.DustOptions(
                isDemonActive ? Color.fromRGB(25, 0, 6) : Color.fromRGB(70, 0, 14), 1.55f
        );
        final double goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0));

        new BukkitRunnable() {
            int tick = 0;
            final int totalTicks = 4;

            @Override
            public void run() {
                if (tick >= totalTicks) {
                    this.cancel();
                    return;
                }
                double progress = (tick + 1.0) / totalTicks;
                double radius = 0.8 + (EXPLOSION_VISUAL_MAX_R - 0.8) * progress;
                int samples = (tick == 0) ? 32 : 48;

                for (int i = 0; i < samples; i++) {
                    double y = 1.0 - (i / (double) (samples - 1)) * 2.0;
                    double rAtY = Math.sqrt(Math.max(0.0, 1.0 - y * y));
                    double theta = goldenAngle * i + (tick * 0.35);

                    double x = Math.cos(theta) * rAtY * radius;
                    double z = Math.sin(theta) * rAtY * radius;
                    Location pt = sphereCenter.clone().add(x, y * radius, z);

                    // Bỏ qua các điểm cắm sâu quá 0.3 dưới mặt đất để cầu nổ trông tròn đầy trên sân
                    if (pt.getY() < impactLoc.getY() - 0.3) continue;

                    Particle.DustOptions dust = (tick == 0)
                            ? moltenCore
                            : ((i % 3 == 0) ? charAccent : bloodShell);
                    world.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, dust);
                }

                // Sóng xung kích phẳng trên mặt đất mở rộng cùng cầu nổ
                double ringR = radius + 0.2;
                for (int i = 0; i < 24; i++) {
                    double a = (2.0 * Math.PI * i) / 24.0;
                    Location ringPt = impactLoc.clone().add(Math.cos(a) * ringR, 0.2, Math.sin(a) * ringR);
                    world.spawnParticle(Particle.DUST, ringPt, 1, 0, 0, 0, 0, moltenCore);
                }

                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void applyRadialKnockback(Location impactLoc, LivingEntity victim) {
        Vector push = victim.getLocation().toVector().subtract(impactLoc.toVector());
        push.setY(0.0);

        double distSq = push.lengthSquared();
        if (distSq < 1e-4) {
            double randomAngle = Math.random() * 2.0 * Math.PI;
            push = new Vector(Math.cos(randomAngle), 0.0, Math.sin(randomAngle));
        } else {
            push.normalize();
        }

        double dist = Math.sqrt(distSq);
        double strength = KNOCKBACK_CENTER_STRENGTH
                - Math.min(KNOCKBACK_FALLOFF, (dist / EXPLOSION_HIT_RADIUS) * KNOCKBACK_FALLOFF);
        push.multiply(strength).setY(KNOCKBACK_UPWARD_Y);

        if (Double.isFinite(push.getX()) && Double.isFinite(push.getY()) && Double.isFinite(push.getZ())) {
            victim.setVelocity(StatusEffectManager.calculateResistedVelocity(victim, push));
        }
    }

    // ==========================================
    // GIAI ĐOẠN 5: 8 CÁNH ĐAO BỈ NGẠN (5 KHUNG NHANH 0.4s, MẶT CẮT TAM GIÁC 3D DÀY)
    // ==========================================
    private void startSpiderLilyBladesTask(Player player, RPGPlayer rpgPlayer, World world, Location origin,
                                           double bladeDmgMulti, double bladeTrueDmg,
                                           boolean isDemonActive) {
        // Theo dõi theo từng chỉ số cánh (0..7): tối đa 2 cánh khác nhau/mục tiêu (cánh 2 chỉ còn 10% ST)
        final Map<UUID, Set<Integer>> bladeHitsByVictim = new HashMap<>();
        final boolean[] bladeActive = new boolean[BLADE_COUNT];
        final Vector[] forwardDirs = new Vector[BLADE_COUNT];
        final Vector[] sideDirs = new Vector[BLADE_COUNT];

        for (int i = 0; i < BLADE_COUNT; i++) {
            double angle = i * (Math.PI / 4.0);
            forwardDirs[i] = new Vector(Math.cos(angle), 0.0, Math.sin(angle));
            sideDirs[i] = new Vector(-forwardDirs[i].getZ(), 0.0, forwardDirs[i].getX());
            bladeActive[i] = true;
        }

        // Hạt lớn (1.05f - 1.45f) + 3 đỉnh tam giác tạo khối cánh hoa dày và nổi rõ
        final Particle.DustTransition innerEdge = new Particle.DustTransition(
                Color.fromRGB(255, 35, 55), Color.fromRGB(55, 0, 12), 1.15f
        );
        final Particle.DustTransition outerEdge = new Particle.DustTransition(
                Color.fromRGB(190, 10, 28), Color.fromRGB(25, 0, 6), 1.10f
        );
        final Particle.DustTransition bladeCore = new Particle.DustTransition(
                isDemonActive ? Color.fromRGB(130, 5, 18) : Color.fromRGB(165, 8, 24),
                Color.fromRGB(30, 0, 8), 1.05f
        );
        final Particle.DustOptions bladeBase = new Particle.DustOptions(
                isDemonActive ? Color.fromRGB(45, 0, 10) : Color.fromRGB(95, 0, 18), 0.95f
        );
        final Particle.DustOptions tipGlow = new Particle.DustOptions(
                isDemonActive ? Color.fromRGB(255, 100, 40) : Color.fromRGB(255, 80, 95), 1.45f
        );

        final int lingerTicks = 5;

        new BukkitRunnable() {
            int flightTick = 0;
            int lingerCounter = 0;

            @Override
            public void run() {
                if (!player.isOnline()) {
                    this.cancel();
                    return;
                }

                if (flightTick <= BLADE_SWEEP_TICKS) {
                    if (flightTick == 0) {
                        world.playSound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.25f, 0.7f);
                        world.playSound(origin, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.85f, 1.55f);
                    }

                    double progress = flightTick / (double) BLADE_SWEEP_TICKS;
                    // 5 khung sắc nét ở tick 0, 2, 4, 6, 8 (tổng 0.4s)
                    boolean drawPose = (flightTick % 2 == 0);

                    for (int i = 0; i < BLADE_COUNT; i++) {
                        if (!bladeActive[i]) continue;

                        Location midCheck = computeBloomBladePoint(origin, forwardDirs[i], sideDirs[i], progress, 0.5, 0.0, 0.0);
                        if (!midCheck.clone().add(0, 0.45, 0).getBlock().isPassable()) {
                            bladeActive[i] = false;
                            spawnBladeImpactBurst(world, midCheck);
                            continue;
                        }

                        if (drawPose) {
                            renderTriangleBlade(
                                    world, origin, forwardDirs[i], sideDirs[i], progress,
                                    innerEdge, outerEdge, bladeCore, bladeBase, tipGlow
                            );
                        }

                        // Hitbox vẫn quét MỌI tick để không lọt quái giữa 2 khung vẽ
                        for (double uHit : BLADE_HIT_SAMPLES) {
                            Location hitLoc = computeBloomBladePoint(origin, forwardDirs[i], sideDirs[i], progress, uHit, 0.0, 0.0);
                            for (Entity e : world.getNearbyEntities(hitLoc, 0.75, 0.90, 0.75)) {
                                if (!(e instanceof LivingEntity victim) || e.equals(player) || !CombatManager.canTarget(player, e)) {
                                    continue;
                                }
                                UUID vid = victim.getUniqueId();
                                Set<Integer> hitSet = bladeHitsByVictim.computeIfAbsent(vid, k -> new HashSet<>());
                                // Chặn cùng 1 cánh quét lặp qua nhiều tick, đồng thời chặn quá 2 cánh khác nhau
                                if (hitSet.size() >= MAX_BLADE_HITS_PER_VICTIM || !hitSet.add(i)) {
                                    continue;
                                }

                                boolean isSecondBlade = (hitSet.size() == 2);
                                double bladeScale = isSecondBlade ? SECOND_BLADE_DMG_RATIO : 1.0;

                                if (!isSecondBlade) {
                                    StatusEffectManager.applySlow(
                                            victim,
                                            StatusEffectManager.EffectSource.debuff(getId(), 1, player),
                                            20, 0.25, 1
                                    );
                                }
                                double physDmg = CombatManager.calculateDamage(player, rpgPlayer, victim, bladeDmgMulti, 0.0, false, false);
                                applySkillDamageSafely(player, victim, (physDmg + bladeTrueDmg) * bladeScale);
                                world.playSound(
                                        victim.getLocation(),
                                        Sound.ENTITY_PLAYER_ATTACK_SWEEP,
                                        isSecondBlade ? 0.45f : 0.8f,
                                        isSecondBlade ? 1.85f : 1.45f
                                );
                            }
                        }

                        if (flightTick == BLADE_SWEEP_TICKS) {
                            Location bellyGround = computeBloomBladePoint(origin, forwardDirs[i], sideDirs[i], 1.0, 0.55, 0.0, 0.0);
                            Location tipLoc = computeBloomBladePoint(origin, forwardDirs[i], sideDirs[i], 1.0, 1.0, 0.0, 0.0);
                            spawnBladeImpactBurst(world, bellyGround);
                            world.spawnParticle(Particle.CRIMSON_SPORE, tipLoc, 6, 0.15, 0.15, 0.15, 0.03);
                            world.spawnParticle(Particle.FLAME, tipLoc, 3, 0.1, 0.1, 0.1, 0.04);
                        }
                    }

                    flightTick++;
                    return;
                }

                // Lưu ảnh mờ cánh hoa cuối cùng trước khi tan biến
                if (lingerCounter < lingerTicks) {
                    if (lingerCounter == 0 || lingerCounter == 3) {
                        for (int i = 0; i < BLADE_COUNT; i++) {
                            if (!bladeActive[i]) continue;
                            for (double u : new double[]{0.15, 0.35, 0.55, 0.75, 0.90, 1.0}) {
                                Location fadePt = computeBloomBladePoint(origin, forwardDirs[i], sideDirs[i], 1.0, u, 0.0, 0.0);
                                world.spawnParticle(Particle.DUST, fadePt, 1, 0.02, 0.02, 0.02, 0, bladeBase);
                            }
                        }
                    }
                    lingerCounter++;
                    return;
                }

                this.cancel();
            }
        }.runTaskTimer(plugin, BLADE_SPAWN_DELAY_TICKS, 1L);
    }

    // Dựng từng đốt cánh hoa thành mặt cắt tam giác 3D (1 sống trên + 2 mép đáy mở ngang + lõi giữa)
    private void renderTriangleBlade(World world, Location origin, Vector forward, Vector side, double progress,
                                     Particle.DustTransition innerEdge, Particle.DustTransition outerEdge,
                                     Particle.DustTransition bladeCore, Particle.DustOptions bladeBase,
                                     Particle.DustOptions tipGlow) {
        for (int s = 0; s < BLADE_EDGE_SAMPLES; s++) {
            double u = s / (double) (BLADE_EDGE_SAMPLES - 1);
            if (s == 0) {
                Location basePt = computeBloomBladePoint(origin, forward, side, progress, 0.0, 0.0, 0.0);
                world.spawnParticle(Particle.DUST, basePt, 1, 0, 0, 0, 0, bladeBase);
            } else if (s == BLADE_EDGE_SAMPLES - 1) {
                Location tipPt = computeBloomBladePoint(origin, forward, side, progress, 1.0, 0.0, 0.0);
                world.spawnParticle(Particle.DUST, tipPt, 1, 0, 0, 0, 0, tipGlow);
            } else {
                Location apexPt = computeBloomBladePoint(origin, forward, side, progress, u, 1.0, 0.0);
                Location leftBasePt = computeBloomBladePoint(origin, forward, side, progress, u, -1.0, -1.0);
                Location rightBasePt = computeBloomBladePoint(origin, forward, side, progress, u, -1.0, 1.0);

                world.spawnParticle(Particle.DUST_COLOR_TRANSITION, apexPt, 1, 0, 0, 0, 0, innerEdge);
                world.spawnParticle(Particle.DUST_COLOR_TRANSITION, leftBasePt, 1, 0, 0, 0, 0, outerEdge);
                world.spawnParticle(Particle.DUST_COLOR_TRANSITION, rightBasePt, 1, 0, 0, 0, 0, outerEdge);

                if (s % 2 == 0) {
                    Location corePt = computeBloomBladePoint(origin, forward, side, progress, u, -0.15, 0.0);
                    world.spawnParticle(Particle.DUST_COLOR_TRANSITION, corePt, 1, 0, 0, 0, 0, bladeCore);
                }
            }
        }
    }

    private Location computeBloomBladePoint(Location origin, Vector forward, Vector side,
                                            double progress, double u, double edgeSide, double lateralSide) {
        double theta = Math.toRadians(94.0 - (89.0 * progress));
        double bladeLen = BLADE_LEN_START * (1.0 - progress)
                + BLADE_LEN_END * progress
                - 0.45 * Math.sin(Math.PI * progress);
        double hook = BLADE_HOOK_START + ((BLADE_HOOK_END - BLADE_HOOK_START) * Math.pow(progress, 1.45));
        double maxHalfWidth = 0.34 + (0.14 * progress);    // Bề cao bụng cánh 0.68m -> 0.96m
        double maxLatHalfWidth = 0.20 + (0.12 * progress); // Độ rộng đáy tam giác 0.40m -> 0.64m

        double s = u * bladeLen;
        double nCenter = hook * Math.pow(u, 3.5);

        double halfWidth = 0.0;
        double latHalfWidth = 0.0;
        if (u <= 0.001) {
            halfWidth = 0.03;
        } else if (u < 0.999) {
            double profile = Math.sin(Math.PI * Math.pow(u, 0.80));
            halfWidth = maxHalfWidth * profile;
            latHalfWidth = maxLatHalfWidth * profile;
        }

        double nOffset = nCenter + (edgeSide * halfWidth);
        double latOffset = lateralSide * latHalfWidth;
        double tx = Math.cos(theta);
        double ty = Math.sin(theta);
        double nx = -ty;
        double ny = tx;

        double r = BLADE_ANCHOR_RADIUS + (s * tx) + (nOffset * nx);
        double y = Math.max(0.10, BLADE_BASE_Y + (s * ty) + (nOffset * ny));

        return origin.clone().add(
                forward.getX() * r + side.getX() * latOffset,
                y,
                forward.getZ() * r + side.getZ() * latOffset
        );
    }

    private void spawnBladeImpactBurst(World world, Location loc) {
        world.spawnParticle(Particle.BLOCK_CRUMBLE, loc, 10, 0.2, 0.2, 0.2, Material.REDSTONE_BLOCK.createBlockData());
        world.spawnParticle(Particle.CRIMSON_SPORE, loc, 8, 0.25, 0.2, 0.25, 0.03);
        world.spawnParticle(Particle.FLAME, loc, 4, 0.15, 0.15, 0.15, 0.04);
    }

    private Location snapToNearbyGround(Location loc) {
        Location check = loc.clone();
        for (int i = 0; i < 4; i++) {
            if (check.clone().subtract(0, 0.5, 0).getBlock().isPassable()) {
                check.subtract(0, 0.5, 0);
            } else {
                break;
            }
        }
        return check;
    }

    private void applySkillDamageSafely(Player attacker, LivingEntity victim, double totalDamage) {
        attacker.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
        try {
            CombatManager.applySkillDamage(attacker, victim, totalDamage);
        } finally {
            attacker.removeMetadata("Ghost_L_Blocker", plugin);
        }
    }

    private void syncBossBar(Player player, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (core != null && core.getBossBarManager() != null) {
            core.getBossBarManager().updateBars(player, rpgPlayer);
        }
    }

    private boolean isTaskOwner(Player player, long taskId) {
        return player.hasMetadata(META_ACTIVE_TASK)
                && player.getMetadata(META_ACTIVE_TASK).get(0).asLong() == taskId;
    }

    private void cleanupTaskFlag(Player player, long taskId) {
        if (player.isOnline() && isTaskOwner(player, taskId)) {
            player.removeMetadata(META_ACTIVE_TASK, plugin);
        }
    }

    private int clampLevel(int level) {
        return Math.max(1, Math.min(getMaxLevel(), level));
    }
}