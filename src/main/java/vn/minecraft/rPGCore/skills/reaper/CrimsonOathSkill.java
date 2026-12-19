package vn.minecraft.rPGCore.skills.reaper;

import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CrimsonOathSkill implements ISkill {

    // Metadata keys đồng bộ với RPGCore (giữ nguyên để không phá liên kết ReaperClass/Listener)
    public static final String META_IS_CASTING = "Is_Casting";
    public static final String META_GHOST_BLOCKER = "Ghost_L_Blocker";

    public static final String META_IMMORTAL_UNTIL = "Reaper_CrimsonOath_ImmortalUntil";
    public static final String META_LIFESTEAL_BOOST_UNTIL = "Reaper_CrimsonOath_LifestealBoostUntil";

    // Hằng số nhịp pha
    private static final double JUMP_VELOCITY_Y = 1.25;      // Đạt đỉnh ~8 block sau 10 tick
    private static final int APEX_TICK = 10;                 // Bắt đầu khóa lơ lửng
    private static final int DRAIN_START_TICK = 2;           // Bắt đầu nhịp âm thanh hiến tế
    private static final int DRAIN_INTERVAL_TICKS = 2;       // 10 nhịp x 2 tick = 20 tick
    private static final int DRAIN_STEPS = 10;
    private static final int PHASE1_END_TICK = 22;           // Hạ HP về 1.0 duy nhất 1 lần (hết giật màn hình)

    private static final int SUMMON_DRAW_TICKS = 12;         // Vẽ dần 2 vầng trăng khổng lồ (0.6s)
    private static final int SUMMON_TOTAL_TICKS = 20;        // Giữ sáng thêm 0.4s trước khi thả rơi

    private static final int SECOND_MOON_LAUNCH_TICK = 18;   // Trăng 2 thả sau Trăng 1 đúng 0.9s
    private static final int DIVE_START_TICK = 34;           // Chờ Trăng 2 gần chạm đất rồi đích thân lao theo
    private static final int AIR_ANTI_HEAL_TICKS = 130;      // Dự phòng 6.5s chặn hồi máu khi bay

    // Kích thước & vị trí 2 Vầng Trăng Máu khổng lồ
    private static final double MOON_SIDE_OFFSET = 3.85;
    private static final double MOON_UP_OFFSET = 2.05;
    private static final double MOON_BACK_OFFSET = 0.50;
    private static final double MOON_RADIUS = 2.65;          // Đường kính ~5.3 block
    private static final double MOON_THICKNESS = 0.95;

    private static final double MAX_AIM_RANGE = 22.0;
    private static final double ZONE_RADIUS = 6.0;           // Bãi gai bán kính 6m (đường kính 12m)
    private static final double ZONE_TARGET_PAD = 0.25;
    private static final int ZONE_DURATION_TICKS = 102;      // Đủ 5 nhịp DoT tại t = 20, 40, 60, 80, 100
    private static final int ZONE_DOT_INTERVAL = 20;         // Đúng 1 lần / 1 giây

    private static final long POST_LAND_BUFF_MS = 5000L;     // 5s duy trì ≥1 HP + +50% Hút máu
    private static final long POST_LAND_BUFF_TICKS = 100L;

    private static final Map<UUID, Long> ACTIVE_CAST_IDS = new ConcurrentHashMap<>();
    private static final Map<UUID, AntiHealSnapshot> ANTI_HEAL_SNAPSHOTS = new ConcurrentHashMap<>();

    // Bảng màu chung & bảng màu hạt lớn dành riêng cho 2 Vầng Trăng Máu
    private static final Particle.DustOptions CRIMSON_CORE = new Particle.DustOptions(Color.fromRGB(255, 115, 135), 1.4f);
    private static final Particle.DustOptions CRIMSON_BRIGHT = new Particle.DustOptions(Color.fromRGB(235, 20, 55), 1.55f);
    private static final Particle.DustOptions CRIMSON_DARK = new Particle.DustOptions(Color.fromRGB(130, 0, 18), 1.65f);
    private static final Particle.DustOptions BLOOD_BLACK = new Particle.DustOptions(Color.fromRGB(16, 4, 9), 1.75f);

    private static final Particle.DustOptions MOON_CORE = new Particle.DustOptions(Color.fromRGB(255, 130, 150), 2.0f);
    private static final Particle.DustOptions MOON_BRIGHT = new Particle.DustOptions(Color.fromRGB(235, 18, 52), 2.2f);
    private static final Particle.DustOptions MOON_DARK = new Particle.DustOptions(Color.fromRGB(130, 0, 18), 2.3f);
    private static final Particle.DustOptions MOON_BLACK = new Particle.DustOptions(Color.fromRGB(16, 4, 9), 2.4f);

    private static final Particle.DustOptions AIM_RED_FAINT = new Particle.DustOptions(Color.fromRGB(215, 35, 55), 1.1f);
    private static final BlockData BLOOD_BLOCK_DATA = Material.REDSTONE_BLOCK.createBlockData();

    private final JavaPlugin plugin;

    public CrimsonOathSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public String getId() { return "reaper_crimson_oath"; }
    @Override public String getName() { return "§4§l[TUYỆT KỸ TỐI THƯỢNG: THỜI KHẮC MẶT TRĂNG SỤP ĐỔ]"; }
    @Override public String getRequiredClass() { return "reaper"; }
    @Override public Material getIcon() { return Material.WITHER_ROSE; }

    @Override public int getMaxLevel() { return 3; }
    @Override public int getUpgradeCost(int currentLevel) { return 2; }

    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }
    @Override public int getRequiredPlayerLevel() { return 50; }

    @Override public double getManaCost(int level) { return 150.0 + (level * 40.0); }
    @Override public long getCooldown(int level) { return 45000L - ((level - 1) * 4000L); }

    private static double getMoonDmgMultiplier(int level) {
        if (level >= 3) return 6.00;
        if (level == 2) return 3.50;
        return 1.75;
    }

    private static double getExplosionBurstMultiplier(int level) {
        if (level >= 3) return 18.50;
        if (level == 2) return 9.00;
        return 3.50;
    }

    private static double getZoneDotMultiplier(int level) {
        if (level >= 3) return 1.70;
        if (level == 2) return 0.90;
        return 0.40;
    }

    private static double getSlowPercent(int level) {
        if (level >= 3) return 0.55;
        if (level == 2) return 0.45;
        return 0.35;
    }

    @Override
    public List<String> getDescription(int level) {
        int moonPct = (int) (getMoonDmgMultiplier(level) * 100);
        int burstPct = (int) (getExplosionBurstMultiplier(level) * 100);
        int dotPct = (int) (getZoneDotMultiplier(level) * 100);
        int slowPct = (int) (getSlowPercent(level) * 100);

        return Arrays.asList(
                "§4§o\"Khi ánh trăng sụp đổ, bóng tối sẽ nuốt chửng tất cả...\"",
                "",
                "§7Hiến tế sinh mệnh xuống §c1 HP§7, thả §c2 Vầng Trăng Máu",
                "§7rồi lao xuống đất tạo ra rừng gai huyết dịch.",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§f▪ Song Nguyệt (x2): §c" + moonPct + "% §fSát thương",
                "§f▪ Vụ nổ: §c" + burstPct + "% §fST + §5100% HP hiến tế",
                "§f▪ Bãi gai (5s): §c" + dotPct + "% §fST/giây §7| Chậm §b" + slowPct + "%",
                "",
                "§4§l❂ HUYẾT THỆ: DƯ CHẤN ❂",
                "§7Trong §a5 giây §7sau khi đáp, nhận §d+50% Hút máu",
                "§7và sinh mệnh không tụt dưới §c1 HP§7.",
                "",
                "§8§o(Đánh đổi máu để đoạt lại sinh mệnh từ kẻ thù)"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        if (player.hasMetadata(META_IS_CASTING)) {
            player.sendMessage("§cBạn đang thi triển một kỹ năng khác!");
            return false;
        }

        if (!handleCostAndCooldown(player, rpgPlayer, level)) {
            return false;
        }
        applyGlobalCooldown(player, rpgPlayer, level);

        final UUID playerId = player.getUniqueId();
        final int safeLevel = Math.max(1, Math.min(getMaxLevel(), level));
        final long now = System.currentTimeMillis();
        final long castId = now;
        final MoonTracker moonTracker = new MoonTracker();
        ACTIVE_CAST_IDS.put(playerId, castId);

        // ==========================================
        // PHA 1: BẬT NHẢY CAO + CHẶN HỒI MÁU IM LẶNG + HIẾN TẾ KHÔNG GIẬT MÀN HÌNH
        // ==========================================
        final double startHp = player.getHealth();
        final double sacrificedHp = Math.max(0.0, startHp - 1.0);

        player.setMetadata(META_IS_CASTING, new FixedMetadataValue(plugin, true));
        player.setMetadata(META_IMMORTAL_UNTIL, new FixedMetadataValue(plugin, now + 15000L));

        applyAirAntiHealSilent(player, castId, AIR_ANTI_HEAL_TICKS);
        StatusEffectManager.grantTemporarySafeFall(player, 280);

        player.sendMessage("§4§l[!] TUYỆT KỸ TỐI THƯỢNG: THỜI KHẮC MẶT TRĂNG SỤP ĐỔ!");
        player.setFallDistance(0f);
        player.setVelocity(new Vector(0, JUMP_VELOCITY_Y, 0));

        World startWorld = player.getWorld();
        startWorld.playSound(player.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1.3f, 0.78f);
        startWorld.playSound(player.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.0f, 0.6f);

        final int totalHoverTicks = (PHASE1_END_TICK - APEX_TICK) + SUMMON_TOTAL_TICKS + DIVE_START_TICK + 16;

        new BukkitRunnable() {
            int tick = 0;
            int drainStep = 0;

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    abortCastCleanup(player, playerId, castId);
                    this.cancel();
                    return;
                }

                if (tick == APEX_TICK) {
                    player.setVelocity(new Vector(0, 0, 0));
                    player.setFallDistance(0f);
                    StatusEffectManager.applyCustomHover(player, totalHoverTicks, 0.0f, true, false);
                } else if (tick > APEX_TICK) {
                    holdHover(player);
                }

                if (tick >= DRAIN_START_TICK && drainStep < DRAIN_STEPS && (tick - DRAIN_START_TICK) % DRAIN_INTERVAL_TICKS == 0) {
                    drainStep++;
                    double progress = (double) drainStep / DRAIN_STEPS;
                    float pitch = 0.6f + (float) (progress * 0.9f);
                    player.getWorld().playSound(player.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.8f, pitch);
                    if (drainStep % 2 == 0) {
                        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_PHANTOM_BITE, 0.5f, pitch + 0.3f);
                    }
                }

                spawnBloodDrainVfx(player, tick, (double) drainStep / DRAIN_STEPS);

                if (tick >= APEX_TICK && tick % 2 == 0) {
                    drawAimReticle(resolveAimPoint(player, MAX_AIM_RANGE));
                }

                if (tick >= PHASE1_END_TICK) {
                    if (player.getHealth() > 1.0) {
                        player.setHealth(1.0);
                    }
                    summonTwoBloodMoons(player, rpgPlayer, safeLevel, sacrificedHp, castId, moonTracker);
                    this.cancel();
                    return;
                }

                tick++;
            }
        }.runTaskTimer(plugin, 0L, 1L);

        return true;
    }

    // ==========================================
    // PHA 2: NGƯNG TỤ 2 VẦNG TRĂNG MÁU KHỔNG LỒ
    // ==========================================
    private void summonTwoBloodMoons(Player player, RPGPlayer rpgPlayer, int level,
                                     double sacrificedHp, long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = player.getWorld();

        Location coreLoc = player.getLocation().add(0, 3.0, 0);
        world.spawnParticle(Particle.DUST, coreLoc, 45, 1.0, 0.7, 1.0, 0, MOON_BRIGHT);
        world.spawnParticle(Particle.DUST, coreLoc, 30, 1.2, 0.8, 1.2, 0, MOON_BLACK);
        world.playSound(coreLoc, Sound.ENTITY_WITHER_SPAWN, 0.8f, 1.45f);
        world.playSound(coreLoc, Sound.BLOCK_CONDUIT_ACTIVATE, 1.1f, 0.55f);

        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    abortCastCleanup(player, playerId, castId);
                    this.cancel();
                    return;
                }

                holdHover(player);

                double drawProgress = Math.min(1.0, (double) (t + 1) / SUMMON_DRAW_TICKS);
                drawHoveringMoons(player, drawProgress, true, true, 1.0);
                if (t % 2 == 0) {
                    drawAimReticle(resolveAimPoint(player, MAX_AIM_RANGE));
                }

                if (t == 6) {
                    player.getWorld().playSound(player.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.65f, 1.4f);
                }

                if (t >= SUMMON_TOTAL_TICKS) {
                    launchTwoBloodMoonsSequentially(player, rpgPlayer, level, sacrificedHp, castId, moonTracker);
                    this.cancel();
                    return;
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // PHA 3: THẢ 2 VẦNG TRĂNG & LAO XUỐNG ĐÚNG THEO HƯỚNG ĐANG NHÌN
    // ==========================================
    private void launchTwoBloodMoonsSequentially(Player player, RPGPlayer rpgPlayer, int level,
                                                 double sacrificedHp, long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final double moonDmgMulti = getMoonDmgMultiplier(level);

        new BukkitRunnable() {
            int t = 0;
            boolean leftAlive = true;
            boolean rightAlive = true;

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    abortCastCleanup(player, playerId, castId);
                    this.cancel();
                    return;
                }

                holdHover(player);

                // Luôn lấy lại hướng nhìn hiện tại thay vì khóa cứng sau Trăng 2
                Location currentAim = resolveAimPoint(player, MAX_AIM_RANGE);
                if (t % 2 == 0) {
                    drawAimReticle(currentAim);
                }

                // T = 0: Tách và thả Trăng Trái theo hướng đang nhìn tại t = 0
                if (t == 0 && leftAlive) {
                    leftAlive = false;
                    Vector[] basis = getHorizontalBasis(player);
                    Location leftOrigin = getShoulderMoonLocation(player, -MOON_SIDE_OFFSET, MOON_UP_OFFSET);
                    launchDroppingBloodMoon(player, rpgPlayer, leftOrigin, currentAim,
                            basis[1], new Vector(0, 1, 0), -1.0,
                            moonDmgMulti, 4.5, 0.72f, castId, moonTracker);
                }

                // Giữ Trăng Phải lơ lửng sáng dần chờ tới lượt rơi
                if (rightAlive && t > 0 && t < SECOND_MOON_LAUNCH_TICK) {
                    double pulseScale = 1.02 + (0.10 * ((double) t / SECOND_MOON_LAUNCH_TICK));
                    drawHoveringMoons(player, 1.0, false, true, pulseScale);
                }

                // T = 18: Tách và thả Trăng Phải theo hướng đang nhìn tại t = 18
                if (t == SECOND_MOON_LAUNCH_TICK && rightAlive) {
                    rightAlive = false;
                    Vector[] basis = getHorizontalBasis(player);
                    Location rightOrigin = getShoulderMoonLocation(player, MOON_SIDE_OFFSET, MOON_UP_OFFSET);
                    launchDroppingBloodMoon(player, rpgPlayer, rightOrigin, currentAim,
                            basis[1], new Vector(0, 1, 0), 1.0,
                            moonDmgMulti, 5.0, 0.56f, castId, moonTracker);
                }

                // T = 34: Lấy lại hướng nhìn MỚI NHẤT ngay lúc đáp
                if (t >= DIVE_START_TICK) {
                    Location diveTarget = resolveAimPoint(player, MAX_AIM_RANGE);
                    StatusEffectManager.removeCustomHover(player, true);
                    diveToImpact(player, rpgPlayer, level, sacrificedHp, diveTarget, castId, moonTracker);
                    this.cancel();
                    return;
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void launchDroppingBloodMoon(Player player, RPGPlayer rpgPlayer, Location startLoc,
                                         Location targetLoc, Vector fixedRight, Vector fixedUp, double sideSign,
                                         double dmgMulti, double blastRadius, float soundPitch,
                                         long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = startLoc.getWorld();
        if (world == null) return;

        Vector toTarget = targetLoc.toVector().subtract(startLoc.toVector());
        double rawDist = Math.max(1.0, toTarget.length());
        Vector dir = toTarget.normalize();

        RayTraceResult wallCheck = world.rayTraceBlocks(startLoc, dir, rawDist, FluidCollisionMode.NEVER, true);
        final double finalDist = (wallCheck != null && wallCheck.getHitBlock() != null)
                ? Math.max(0.8, wallCheck.getHitPosition().distance(startLoc.toVector()) - 0.5)
                : rawDist;
        final Location impactLoc = snapToGround(startLoc.clone().add(dir.clone().multiply(finalDist)), 3.5);

        final double speedPerTick = Math.max(1.15, finalDist / 13.5);
        final Set<UUID> hitSet = new HashSet<>();

        world.playSound(startLoc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.5f, soundPitch);
        world.playSound(startLoc, Sound.ENTITY_WITHER_SHOOT, 1.2f, soundPitch);
        world.playSound(startLoc, Sound.ITEM_TRIDENT_THROW, 1.15f, soundPitch - 0.1f);

        new BukkitRunnable() {
            double traveled = 0.0;

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    this.cancel();
                    return;
                }

                double next = Math.min(traveled + speedPerTick, finalDist);

                for (double d = traveled; d <= next; d += 1.2) {
                    Location scanPos = startLoc.clone().add(dir.clone().multiply(d));
                    double hitRadius = MOON_RADIUS + 0.25;
                    for (Entity e : world.getNearbyEntities(scanPos, hitRadius, hitRadius, hitRadius)) {
                        if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                            LivingEntity target = (LivingEntity) e;
                            if (hitSet.add(target.getUniqueId())) {
                                double dmg = CombatManager.calculateDamage(
                                        player, rpgPlayer, target, dmgMulti, 40.0, 0.0, 0.0, false, false
                                );
                                applyDamageSafely(player, target, dmg, moonTracker);
                                world.spawnParticle(Particle.SWEEP_ATTACK, target.getLocation().add(0, 1.1, 0), 2, 0.4, 0.2, 0.4, 0);
                                world.spawnParticle(Particle.CRIT, target.getLocation().add(0, 1.1, 0), 10, 0.35, 0.4, 0.35, 0.1);
                                world.spawnParticle(Particle.DUST, target.getLocation().add(0, 1.1, 0), 14, 0.4, 0.45, 0.4, 0, MOON_BRIGHT);
                            }
                        }
                    }
                }

                Location currentPos = startLoc.clone().add(dir.clone().multiply(next));
                double travelRatio = next / Math.max(1.0, finalDist);
                double dynamicScale = 1.0 + (0.12 * travelRatio);
                drawCrescentSilhouette(world, currentPos, fixedRight, fixedUp, sideSign,
                        MOON_RADIUS * dynamicScale, MOON_THICKNESS * dynamicScale, 1.0);

                for (double back = 1.1; back <= 3.3; back += 1.1) {
                    if (next - back >= 0.0) {
                        Location tail = startLoc.clone().add(dir.clone().multiply(next - back));
                        world.spawnParticle(Particle.DUST, tail, 4, 0.85, 0.85, 0.85, 0,
                                (back < 2.0) ? CRIMSON_BRIGHT : MOON_BLACK);
                        world.spawnParticle(Particle.CRIMSON_SPORE, tail, 2, 0.9, 0.9, 0.9, 0.01);
                    }
                }

                traveled = next;
                if (traveled >= finalDist) {
                    triggerMoonBlast(player, rpgPlayer, impactLoc, fixedRight, dmgMulti, blastRadius, hitSet, moonTracker);
                    this.cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void triggerMoonBlast(Player player, RPGPlayer rpgPlayer, Location center, Vector slashRight,
                                  double dmgMulti, double radius, Set<UUID> alreadyHitSet,
                                  MoonTracker moonTracker) {
        World world = center.getWorld();
        if (world == null) return;

        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.35f, 0.65f);
        world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.45f, 1.55f);
        world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.5f, 0.50f);
        world.playSound(center, Sound.ITEM_TRIDENT_HIT_GROUND, 1.4f, 0.50f);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center.clone().add(0, 0.5, 0), 1);
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.25, 0), 48, radius * 0.48, 0.35, radius * 0.48, 0.14, BLOOD_BLOCK_DATA);
        world.spawnParticle(Particle.LAVA, center.clone().add(0, 0.4, 0), 14, radius * 0.35, 0.3, radius * 0.35, 0.05);
        world.spawnParticle(Particle.CRIMSON_SPORE, center.clone().add(0, 0.6, 0), 30, radius * 0.55, 0.45, radius * 0.55, 0.03);

        for (double y = 0.2; y <= 5.2; y += 0.35) {
            world.spawnParticle(Particle.DUST, center.clone().add(0, y, 0), 3, 0.28, 0.15, 0.28, 0,
                    (y < 2.2) ? MOON_CORE : MOON_BRIGHT);
        }
        Vector slashPerp = new Vector(-slashRight.getZ(), 0, slashRight.getX()).normalize();
        for (double s = -radius * 1.1; s <= radius * 1.1; s += 0.32) {
            Location scar1 = center.clone().add(slashRight.clone().multiply(s)).add(0, 0.28, 0);
            Location scar2 = center.clone().add(slashPerp.clone().multiply(s * 0.72)).add(0, 0.28, 0);
            world.spawnParticle(Particle.DUST, scar1, 1, 0.08, 0.06, 0.08, 0,
                    (Math.abs(s) < radius * 0.45) ? MOON_CORE : MOON_BRIGHT);
            world.spawnParticle(Particle.DUST, scar2, 1, 0.08, 0.06, 0.08, 0, MOON_BLACK);
        }

        final int chunkX = center.getBlockX() >> 4;
        final int chunkZ = center.getBlockZ() >> 4;
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= 8 || !world.isChunkLoaded(chunkX, chunkZ)) {
                    this.cancel();
                    return;
                }
                double waveR = radius * (0.28 + (0.125 * t));
                double waveY = 0.25 + (t * 0.22);
                int points = 26 + (t * 2);
                for (int i = 0; i < points; i++) {
                    double angle = i * (2.0 * Math.PI / points);
                    Location pt = center.clone().add(Math.cos(angle) * waveR, waveY, Math.sin(angle) * waveR);
                    world.spawnParticle(Particle.DUST, pt, 1, 0.05, 0.08, 0.05, 0,
                            (t <= 2) ? MOON_CORE : (i % 2 == 0 ? MOON_BRIGHT : MOON_BLACK));
                }
                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);

        for (Entity e : world.getNearbyEntities(center, radius, 3.2, radius)) {
            if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                LivingEntity target = (LivingEntity) e;
                if (!isWithinCircleXZ(center, target.getLocation(), radius + ZONE_TARGET_PAD)) continue;
                if (!alreadyHitSet.add(target.getUniqueId())) continue;

                double dmg = CombatManager.calculateDamage(
                        player, rpgPlayer, target, dmgMulti, 40.0, 0.0, 0.0, false, false
                );
                applyDamageSafely(player, target, dmg, moonTracker);
                world.spawnParticle(Particle.CRIT, target.getLocation().add(0, 1.0, 0), 8, 0.3, 0.35, 0.3, 0.08);
                world.spawnParticle(Particle.DUST, target.getLocation().add(0, 1.0, 0), 12, 0.35, 0.35, 0.35, 0, MOON_DARK);
            }
        }
    }

    // ==========================================
    // PHA 4: LAO XUỐNG ĐIỂM ĐANG NHÌN + RỪNG GAI MÁU (88 GAI)
    // ==========================================
    private void diveToImpact(Player player, RPGPlayer rpgPlayer, int level,
                              double sacrificedHp, Location dashDest, long castId,
                              MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = player.getWorld();
        StatusEffectManager.grantTemporarySafeFall(player, 100);

        double startDist = player.getLocation().distance(dashDest);
        final int dynamicDashTicks = Math.max(5, Math.min(10, (int) Math.ceil(startDist / 3.0)));

        world.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.35f, 1.65f);
        world.playSound(player.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1.15f, 0.52f);

        new BukkitRunnable() {
            int step = 0;
            Location lastPos = player.getLocation().clone();

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    abortCastCleanup(player, playerId, castId);
                    this.cancel();
                    return;
                }

                Location currentPos = player.getLocation();
                drawAfterimageTrail(lastPos.clone().add(0, 0.9, 0), currentPos.clone().add(0, 0.9, 0));
                lastPos = currentPos.clone();

                Vector remaining = dashDest.toVector().subtract(currentPos.toVector());
                double distLeft = remaining.length();
                int ticksLeft = Math.max(1, dynamicDashTicks - step);

                if (distLeft <= 1.35 || step >= dynamicDashTicks || (step >= 2 && player.isOnGround())) {
                    player.setVelocity(new Vector(0, -0.08, 0));
                    player.setFallDistance(0f);

                    Location groundImpact = snapToGround(currentPos, 6.0);
                    triggerImpactAndPostBuffs(player, rpgPlayer, level, sacrificedHp, groundImpact, castId, moonTracker);
                    this.cancel();
                    return;
                }

                Vector moveDir = remaining.clone().normalize();
                double stepSpeed = Math.min(distLeft / ticksLeft, 3.6);

                RayTraceResult blockHit = world.rayTraceBlocks(
                        currentPos.clone().add(0, 0.9, 0), moveDir, stepSpeed + 0.4, FluidCollisionMode.NEVER, true
                );
                if (blockHit != null && blockHit.getHitBlock() != null) {
                    player.setVelocity(new Vector(0, -0.08, 0));
                    player.setFallDistance(0f);

                    Location groundImpact = snapToGround(currentPos, 6.0);
                    triggerImpactAndPostBuffs(player, rpgPlayer, level, sacrificedHp, groundImpact, castId, moonTracker);
                    this.cancel();
                    return;
                }

                player.setVelocity(moveDir.multiply(stepSpeed));
                player.setFallDistance(0f);
                step++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // PHA 5: GỠ ANTI-HEAL + BẬT HIỆU ỨNG 5S (CHAT TEXT) + XẢ HIT TRĂNG VÀO POOL
    // ==========================================
    private void triggerImpactAndPostBuffs(Player player, RPGPlayer rpgPlayer, int level,
                                           double sacrificedHp, Location impactCenter, long castId,
                                           MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = impactCenter.getWorld();
        if (world == null) {
            abortCastCleanup(player, playerId, castId);
            return;
        }

        player.removeMetadata(META_IS_CASTING, plugin);
        player.setFallDistance(0f);

        // 1. Gỡ Vết Thương Sâu im lặng do chính chiêu này đặt
        releaseAirAntiHeal(player, castId);

        // 2. Chốt 5.0s giữ ≥1 HP + +50% Hút máu (gửi 1 dòng text thay cho action bar, bỏ chữ "Bất Tử")
        final long now = System.currentTimeMillis();
        player.setMetadata(META_IMMORTAL_UNTIL, new FixedMetadataValue(plugin, now + POST_LAND_BUFF_MS));
        player.setMetadata(META_LIFESTEAL_BOOST_UNTIL, new FixedMetadataValue(plugin, now + POST_LAND_BUFF_MS));
        player.sendMessage("§4[!] §c" + String.format("%.1fs", POST_LAND_BUFF_MS / 1000.0) + " §8| §d+50% Hút máu");

        // 3. Đổ từng hit của 2 Vầng Trăng Máu đã lưu lúc đang bay vào Lifesteal_Pool
        if (moonTracker != null) {
            moonTracker.landed = true;
            for (double hitDmg : moonTracker.pendingHits) {
                CombatManager.applyLifeSteal(player, rpgPlayer, hitDmg, 0.0, false, true);
            }
            moonTracker.pendingHits.clear();
        }

        world.playSound(impactCenter, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.9f, 1.2f);
        world.playSound(impactCenter, Sound.ENTITY_WITHER_BREAK_BLOCK, 1.25f, 0.65f);
        world.playSound(impactCenter, Sound.BLOCK_POINTED_DRIPSTONE_LAND, 1.6f, 0.48f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, impactCenter.clone().add(0, 0.5, 0), 1);
        world.spawnParticle(Particle.BLOCK, impactCenter.clone().add(0, 0.35, 0), 80, 4.6, 0.45, 4.6, 0.12, BLOOD_BLOCK_DATA);

        final List<SpikeAnchor> waveInner = new ArrayList<>();
        final List<SpikeAnchor> waveMid = new ArrayList<>();
        final List<SpikeAnchor> waveOuter = new ArrayList<>();
        buildOrganicSpikeField(impactCenter, waveInner, waveMid, waveOuter);

        final int chunkX = impactCenter.getBlockX() >> 4;
        final int chunkZ = impactCenter.getBlockZ() >> 4;
        renderSpikeWave(world, waveInner, 1.0, false);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    renderSpikeWave(world, waveMid, 1.0, false);
                }
            }
        }.runTaskLater(plugin, 1L);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    renderSpikeWave(world, waveOuter, 1.0, false);
                }
            }
        }.runTaskLater(plugin, 2L);

        final double burstMulti = getExplosionBurstMultiplier(level);
        final double slowPct = getSlowPercent(level);
        final Set<UUID> burstHitTargets = new HashSet<>();
        boolean hitAny = false;

        for (Entity e : world.getNearbyEntities(impactCenter, ZONE_RADIUS, 3.5, ZONE_RADIUS)) {
            if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                LivingEntity target = (LivingEntity) e;
                if (!isWithinCircleXZ(impactCenter, target.getLocation(), ZONE_RADIUS + ZONE_TARGET_PAD)) continue;
                if (!burstHitTargets.add(target.getUniqueId())) continue;

                double weaponDmg = CombatManager.calculateDamage(
                        player, rpgPlayer, target, burstMulti, 50.0, 0.0, 0.0, false, false
                );
                applyDamageSafely(player, target, weaponDmg + sacrificedHp);

                StatusEffectManager.applySlow(target, 45, slowPct, 1);
                drawBloodSpike(target.getLocation(), new Vector(0, 1, 0), 3.6, 0.52, world, false);
                hitAny = true;
            }
        }

        if (hitAny) {
            world.playSound(impactCenter, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.4f, 0.65f);
        }

        final double dotMulti = getZoneDotMultiplier(level);
        final List<SpikeAnchor> allSpikes = new ArrayList<>(waveInner);
        allSpikes.addAll(waveMid);
        allSpikes.addAll(waveOuter);

        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= ZONE_DURATION_TICKS || !player.isOnline()) {
                    world.spawnParticle(Particle.DUST, impactCenter.clone().add(0, 0.5, 0), 48, 4.4, 0.4, 4.4, 0, BLOOD_BLACK);
                    this.cancel();
                    return;
                }

                if (t >= 3 && t % 3 == 0 && world.isChunkLoaded(chunkX, chunkZ)) {
                    int batch = (t / 3) % 3;
                    for (int i = batch; i < allSpikes.size(); i += 3) {
                        SpikeAnchor a = allSpikes.get(i);
                        drawBloodSpike(a.base, a.dir, a.height * 0.85, a.radius * 0.9, world, true);
                    }
                    for (int k = 0; k < 6; k++) {
                        double r = Math.sqrt(Math.random()) * ZONE_RADIUS;
                        double angle = Math.random() * 2.0 * Math.PI;
                        Location mist = impactCenter.clone().add(Math.cos(angle) * r, 0.25 + Math.random() * 0.9, Math.sin(angle) * r);
                        world.spawnParticle(Particle.CRIMSON_SPORE, mist, 1, 0.15, 0.15, 0.15, 0.01);
                    }
                }

                if (t > 0 && t % ZONE_DOT_INTERVAL == 0) {
                    for (Entity e : world.getNearbyEntities(impactCenter, ZONE_RADIUS, 2.8, ZONE_RADIUS)) {
                        if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                            LivingEntity target = (LivingEntity) e;
                            if (!isWithinCircleXZ(impactCenter, target.getLocation(), ZONE_RADIUS + ZONE_TARGET_PAD)) continue;

                            double dotDmg = CombatManager.calculateDamage(
                                    player, rpgPlayer, target, dotMulti, 25.0, 0.0, 0.0, false, false
                            );
                            applyDamageSafely(player, target, dotDmg);
                            StatusEffectManager.applySlow(target, 26, slowPct * 0.75, 0);
                            world.spawnParticle(Particle.DUST, target.getLocation().add(0, 0.55, 0), 7, 0.25, 0.3, 0.25, 0, CRIMSON_BRIGHT);
                        }
                    }
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);

        // Task duy trì aura & dọn trạng thái sau 5.0s (không dùng action bar)
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead() || !isSameCast(playerId, castId)) {
                    cleanupPostBuffMetadataIfOwner(player, playerId, castId);
                    this.cancel();
                    return;
                }

                if (t >= POST_LAND_BUFF_TICKS) {
                    cleanupPostBuffMetadataIfOwner(player, playerId, castId);
                    player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.9f, 0.6f);
                    player.sendMessage("§8[!] Trạng thái §4Thời Khắc Mặt Trăng Sụp Đổ §8đã kết thúc.");
                    this.cancel();
                    return;
                }

                if (t % 3 == 0) {
                    Location pLoc = player.getLocation();
                    World pw = pLoc.getWorld();
                    if (pw != null) {
                        pw.spawnParticle(Particle.DUST, pLoc.clone().add(0, 1.0, 0), 6, 0.45, 0.65, 0.45, 0,
                                (t % 6 == 0) ? CRIMSON_BRIGHT : BLOOD_BLACK);
                        double angle = t * 0.45;
                        Location halo = pLoc.clone().add(Math.cos(angle) * 0.85, 1.9, Math.sin(angle) * 0.85);
                        pw.spawnParticle(Particle.DUST, halo, 1, 0, 0, 0, 0, CRIMSON_CORE);
                    }
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // API CHO REAPERCLASS & LISTENER
    // ==========================================
    public static boolean isImmortal(Player player) {
        long until = getMetaLong(player, META_IMMORTAL_UNTIL, 0L);
        return System.currentTimeMillis() < until;
    }

    public static boolean isLifestealBoostActive(Player player) {
        long until = getMetaLong(player, META_LIFESTEAL_BOOST_UNTIL, 0L);
        return System.currentTimeMillis() < until;
    }

    public static double clampIncomingDamage(Player player, double incomingDamage) {
        if (!isImmortal(player)) return incomingDamage;
        double currentHp = player.getHealth();
        if (currentHp <= 1.0) return 0.0;
        return Math.min(incomingDamage, Math.max(0.0, currentHp - 1.0));
    }

    public static void clearPlayerState(Player player, JavaPlugin plugin) {
        UUID id = player.getUniqueId();
        Long activeCast = ACTIVE_CAST_IDS.remove(id);
        if (activeCast != null) {
            releaseAirAntiHeal(player, activeCast);
        } else {
            ANTI_HEAL_SNAPSHOTS.remove(id);
        }

        if (player.hasMetadata(META_IS_CASTING)) player.removeMetadata(META_IS_CASTING, plugin);
        if (player.hasMetadata(META_IMMORTAL_UNTIL)) player.removeMetadata(META_IMMORTAL_UNTIL, plugin);
        if (player.hasMetadata(META_LIFESTEAL_BOOST_UNTIL)) player.removeMetadata(META_LIFESTEAL_BOOST_UNTIL, plugin);
        StatusEffectManager.removeCustomHover(player, false);
    }

    // ==========================================
    // HỖ TRỢ ANTI-HEAL IM LẶNG
    // ==========================================
    private void applyAirAntiHealSilent(Player player, long castId, int durationTicks) {
        long now = System.currentTimeMillis();
        long desiredExpire = now + (durationTicks * 50L);
        long existingExpire = getMetaLong(player, StatusEffectManager.META_ANTI_HEAL, 0L);

        if (existingExpire >= desiredExpire) {
            return;
        }

        RPGCore core = RPGCore.getInstance();
        player.setMetadata(StatusEffectManager.META_ANTI_HEAL, new FixedMetadataValue(core, desiredExpire));
        long restoreExpire = (existingExpire > now) ? existingExpire : 0L;
        ANTI_HEAL_SNAPSHOTS.put(player.getUniqueId(), new AntiHealSnapshot(castId, desiredExpire, restoreExpire));
    }

    private static void releaseAirAntiHeal(Player player, long castId) {
        UUID id = player.getUniqueId();
        AntiHealSnapshot snap = ANTI_HEAL_SNAPSHOTS.get(id);
        if (snap == null || snap.castId != castId) return;
        ANTI_HEAL_SNAPSHOTS.remove(id);

        long currentExpire = getMetaLong(player, StatusEffectManager.META_ANTI_HEAL, 0L);
        if (currentExpire != snap.appliedExpire) return;

        RPGCore core = RPGCore.getInstance();
        if (snap.previousExpire > System.currentTimeMillis()) {
            player.setMetadata(StatusEffectManager.META_ANTI_HEAL, new FixedMetadataValue(core, snap.previousExpire));
        } else {
            player.removeMetadata(StatusEffectManager.META_ANTI_HEAL, core);
        }
    }

    // ==========================================
    // HỖ TRỢ NỘI BỘ (META, HOVER, DAMAGE, RAYCAST, VFX)
    // ==========================================
    private static long getMetaLong(Player player, String key, long fallback) {
        if (player == null || !player.hasMetadata(key)) return fallback;
        List<MetadataValue> values = player.getMetadata(key);
        if (values.isEmpty()) return fallback;
        return values.get(0).asLong();
    }

    private void holdHover(Player player) {
        if (player.getVelocity().lengthSquared() > 0.002) {
            player.setVelocity(new Vector(0, 0, 0));
        }
        player.setFallDistance(0f);
    }

    private void applyDamageSafely(Player attacker, LivingEntity target, double finalDamage) {
        applyDamageSafely(attacker, target, finalDamage, null);
    }

    private void applyDamageSafely(Player attacker, LivingEntity target, double finalDamage, MoonTracker moonTracker) {
        boolean recordMoon = (moonTracker != null && !moonTracker.landed && StatusEffectManager.isHealingBlocked(attacker));
        attacker.setMetadata(META_GHOST_BLOCKER, new FixedMetadataValue(plugin, true));
        try {
            CombatManager.applySkillDamage(attacker, target, finalDamage);
        } finally {
            attacker.removeMetadata(META_GHOST_BLOCKER, plugin);
        }
        if (recordMoon && finalDamage > 0) {
            moonTracker.pendingHits.add(finalDamage);
        }
    }

    private boolean isWithinCircleXZ(Location center, Location target, double radius) {
        double dx = target.getX() - center.getX();
        double dz = target.getZ() - center.getZ();
        return (dx * dx) + (dz * dz) <= (radius * radius);
    }

    private boolean isValidCast(Player player, UUID playerId, long castId) {
        return player.isOnline() && !player.isDead() && isSameCast(playerId, castId);
    }

    private boolean isSameCast(UUID playerId, long castId) {
        Long active = ACTIVE_CAST_IDS.get(playerId);
        return active != null && active == castId;
    }

    private void abortCastCleanup(Player player, UUID playerId, long castId) {
        if (isSameCast(playerId, castId)) {
            ACTIVE_CAST_IDS.remove(playerId);
            releaseAirAntiHeal(player, castId);
            if (player.hasMetadata(META_IS_CASTING)) player.removeMetadata(META_IS_CASTING, plugin);
            if (player.hasMetadata(META_IMMORTAL_UNTIL)) player.removeMetadata(META_IMMORTAL_UNTIL, plugin);
            if (player.hasMetadata(META_LIFESTEAL_BOOST_UNTIL)) player.removeMetadata(META_LIFESTEAL_BOOST_UNTIL, plugin);
        }
        StatusEffectManager.removeCustomHover(player, false);
    }

    private void cleanupPostBuffMetadataIfOwner(Player player, UUID playerId, long castId) {
        if (isSameCast(playerId, castId)) {
            ACTIVE_CAST_IDS.remove(playerId);
            if (player.hasMetadata(META_IMMORTAL_UNTIL)) player.removeMetadata(META_IMMORTAL_UNTIL, plugin);
            if (player.hasMetadata(META_LIFESTEAL_BOOST_UNTIL)) player.removeMetadata(META_LIFESTEAL_BOOST_UNTIL, plugin);
        }
    }

    // Dò cả block lẫn mục tiêu sống theo hướng đang nhìn hiện tại
    private Location resolveAimPoint(Player player, double maxRange) {
        World world = player.getWorld();
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();

        RayTraceResult hit = world.rayTrace(
                eye, dir, maxRange, FluidCollisionMode.NEVER, true, 0.6,
                e -> e instanceof LivingEntity && !e.isDead() && CombatManager.canTarget(player, e)
        );

        Location rawPoint;
        if (hit != null && hit.getHitEntity() != null) {
            rawPoint = hit.getHitEntity().getLocation();
        } else if (hit != null && hit.getHitBlock() != null) {
            rawPoint = hit.getHitPosition().toLocation(world).subtract(dir.clone().multiply(0.6));
        } else {
            rawPoint = eye.clone().add(dir.clone().multiply(maxRange));
        }

        return snapToGround(rawPoint, 18.0);
    }

    private Location snapToGround(Location loc, double maxDownDist) {
        World world = loc.getWorld();
        if (world == null) return loc;
        RayTraceResult down = world.rayTraceBlocks(
                loc.clone().add(0, 1.0, 0), new Vector(0, -1, 0), maxDownDist + 1.0, FluidCollisionMode.NEVER, true
        );
        if (down != null && down.getHitBlock() != null) {
            return down.getHitPosition().toLocation(world).add(0, 0.1, 0);
        }
        return loc.clone();
    }

    private void spawnBloodDrainVfx(Player player, int tick, double drainRatio) {
        World w = player.getWorld();
        Location base = player.getLocation().add(0, 0.8, 0);
        Location core = player.getLocation().add(0, 3.0, 0);

        for (int i = 0; i < 3; i++) {
            double angle = (tick * 0.48) + (i * (2.0 * Math.PI / 3.0));
            double r = 1.45 - (0.35 * drainRatio);
            Location stream = base.clone().add(Math.cos(angle) * r, (tick % 6) * 0.32, Math.sin(angle) * r);
            w.spawnParticle(Particle.DUST, stream, 1, 0, 0, 0, 0, (i == 0) ? CRIMSON_BRIGHT : CRIMSON_DARK);
        }
        int coreParticles = 3 + (int) (drainRatio * 7);
        w.spawnParticle(Particle.DUST, core, coreParticles, 0.22 + (drainRatio * 0.18), 0.2, 0.22 + (drainRatio * 0.18), 0,
                drainRatio > 0.7 ? MOON_CORE : MOON_BRIGHT);
    }

    // Tính trực tiếp từ Yaw để không bị nhảy về (0, 0, 1) khi cúi đầu nhìn thẳng xuống đất
    private Vector[] getHorizontalBasis(Player player) {
        double yawRad = Math.toRadians(player.getEyeLocation().getYaw());
        Vector forward = new Vector(-Math.sin(yawRad), 0.0, Math.cos(yawRad)).normalize();
        Vector right = new Vector(-forward.getZ(), 0.0, forward.getX()).normalize();
        return new Vector[]{forward, right};
    }

    private Location getShoulderMoonLocation(Player player, double sideOffset, double upOffset) {
        Vector[] basis = getHorizontalBasis(player);
        return player.getEyeLocation()
                .add(basis[1].clone().multiply(sideOffset))
                .add(0, upOffset, 0)
                .subtract(basis[0].clone().multiply(MOON_BACK_OFFSET));
    }

    private void drawHoveringMoons(Player player, double progress, boolean showLeft, boolean showRight, double scale) {
        World world = player.getWorld();
        Vector[] basis = getHorizontalBasis(player);
        Vector up = new Vector(0, 1, 0);

        if (showLeft) {
            Location centerL = getShoulderMoonLocation(player, -MOON_SIDE_OFFSET, MOON_UP_OFFSET);
            drawCrescentSilhouette(world, centerL, basis[1], up, -1.0,
                    MOON_RADIUS * scale, MOON_THICKNESS * scale, progress);
        }
        if (showRight) {
            Location centerR = getShoulderMoonLocation(player, MOON_SIDE_OFFSET, MOON_UP_OFFSET);
            drawCrescentSilhouette(world, centerR, basis[1], up, 1.0,
                    MOON_RADIUS * scale, MOON_THICKNESS * scale, progress);
        }
    }

    private void drawCrescentSilhouette(World world, Location center, Vector right, Vector up,
                                        double sideSign, double radius, double maxThickness, double progress) {
        double maxHalfAngle = Math.toRadians(115.0);
        double endAngle = -maxHalfAngle + (2.0 * maxHalfAngle * progress);

        for (double a = -maxHalfAngle; a <= endAngle; a += 0.15) {
            double norm = a / maxHalfAngle;
            double taper = Math.max(0.0, Math.cos(norm * (Math.PI / 2.0)));
            double thickness = maxThickness * taper;

            double outerX = Math.cos(a) * radius * sideSign;
            double outerY = Math.sin(a) * radius;
            Location outer = center.clone().add(right.clone().multiply(outerX)).add(up.clone().multiply(outerY));
            world.spawnParticle(Particle.DUST, outer, 1, 0, 0, 0, 0, MOON_CORE);

            if (thickness > 0.12) {
                double innerX = (Math.cos(a) * radius - thickness) * sideSign;
                Location inner = center.clone().add(right.clone().multiply(innerX)).add(up.clone().multiply(outerY));
                world.spawnParticle(Particle.DUST, inner, 1, 0, 0, 0, 0, MOON_BLACK);

                double midX = (Math.cos(a) * radius - (thickness * 0.48)) * sideSign;
                Location mid = center.clone().add(right.clone().multiply(midX)).add(up.clone().multiply(outerY));
                world.spawnParticle(Particle.DUST, mid, 1, 0, 0, 0, 0, MOON_BRIGHT);
            }
        }
    }

    private void drawAimReticle(Location center) {
        World w = center.getWorld();
        if (w == null) return;
        for (double s = -2.2; s <= 2.2; s += 0.55) {
            w.spawnParticle(Particle.DUST, center.clone().add(s, 0.22, 0), 1, 0, 0, 0, 0, AIM_RED_FAINT);
            w.spawnParticle(Particle.DUST, center.clone().add(0, 0.22, s), 1, 0, 0, 0, 0, AIM_RED_FAINT);
        }
        for (double y = 0.25; y <= 1.85; y += 0.5) {
            w.spawnParticle(Particle.DUST, center.clone().add(0, y, 0), 1, 0, 0, 0, 0, CRIMSON_CORE);
        }
    }

    private void drawAfterimageTrail(Location from, Location to) {
        World w = from.getWorld();
        if (w == null) return;
        Vector diff = to.toVector().subtract(from.toVector());
        double len = diff.length();
        if (len < 0.05) return;
        Vector dir = diff.normalize();
        for (double d = 0; d <= len; d += 0.38) {
            Location pt = from.clone().add(dir.clone().multiply(d));
            w.spawnParticle(Particle.DUST, pt, 2, 0.25, 0.5, 0.25, 0,
                    (d % 0.76 < 0.38) ? CRIMSON_BRIGHT : BLOOD_BLACK);
        }
    }

    private void buildOrganicSpikeField(Location center, List<SpikeAnchor> inner,
                                        List<SpikeAnchor> mid, List<SpikeAnchor> outer) {
        inner.add(new SpikeAnchor(snapToGround(center, 2.0), new Vector(0, 1, 0), 5.4, 0.68));

        final int totalSpikes = 87;
        final double goldenAngle = 2.399963229728653;

        for (int i = 0; i < totalSpikes; i++) {
            double frac = (double) (i + 1) / totalSpikes;
            double baseR = Math.sqrt(frac) * (ZONE_RADIUS - 0.15);
            double r = Math.max(0.45, Math.min(ZONE_RADIUS + 0.2, baseR + (Math.random() - 0.5) * 0.85));
            double angle = (i * goldenAngle) + (Math.random() - 0.5) * 0.45;

            Location base = snapToGround(
                    center.clone().add(Math.cos(angle) * r, 1.2, Math.sin(angle) * r), 3.5
            );
            double tilt = 0.10 + ((r / ZONE_RADIUS) * 0.36) + (Math.random() * 0.14);
            Vector dir = new Vector(Math.cos(angle) * tilt, 1.0, Math.sin(angle) * tilt).normalize();
            double height = 2.0 + ((1.0 - (r / ZONE_RADIUS)) * 2.4) + (Math.random() * 1.4);
            double thickness = 0.28 + ((1.0 - (r / ZONE_RADIUS)) * 0.24) + (Math.random() * 0.08);

            SpikeAnchor anchor = new SpikeAnchor(base, dir, height, thickness);
            if (r < 2.2) {
                inner.add(anchor);
            } else if (r < 4.2) {
                mid.add(anchor);
            } else {
                outer.add(anchor);
            }
        }
    }

    private void renderSpikeWave(World world, List<SpikeAnchor> spikes, double heightScale, boolean lightMode) {
        for (SpikeAnchor s : spikes) {
            drawBloodSpike(s.base, s.dir, s.height * heightScale, s.radius, world, lightMode);
        }
    }

    private void drawBloodSpike(Location base, Vector dir, double height, double radius,
                                World world, boolean lightMode) {
        Vector safeUp = (Math.abs(dir.getY()) > 0.9) ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector ortho1 = dir.clone().crossProduct(safeUp).normalize();
        Vector ortho2 = dir.clone().crossProduct(ortho1).normalize();

        double step = lightMode ? 0.30 : 0.22;
        int edges = lightMode ? 2 : 3;

        for (double t = 0.0; t <= 1.0; t += step) {
            Location core = base.clone().add(dir.clone().multiply(height * t));
            world.spawnParticle(Particle.DUST, core, 1, 0, 0, 0, 0, (t > 0.65) ? CRIMSON_BRIGHT : CRIMSON_DARK);

            double curR = radius * (1.0 - t);
            if (curR > 0.09) {
                for (int k = 0; k < edges; k++) {
                    double a = k * (2.0 * Math.PI / edges);
                    Location edge = core.clone()
                            .add(ortho1.clone().multiply(Math.cos(a) * curR))
                            .add(ortho2.clone().multiply(Math.sin(a) * curR));
                    world.spawnParticle(Particle.DUST, edge, 1, 0, 0, 0, 0, BLOOD_BLACK);
                }
            }
        }
    }

    private static class MoonTracker {
        boolean landed = false;
        final List<Double> pendingHits = new ArrayList<>();
    }

    private static class AntiHealSnapshot {
        final long castId;
        final long appliedExpire;
        final long previousExpire;

        AntiHealSnapshot(long castId, long appliedExpire, long previousExpire) {
            this.castId = castId;
            this.appliedExpire = appliedExpire;
            this.previousExpire = previousExpire;
        }
    }

    private static class SpikeAnchor {
        final Location base;
        final Vector dir;
        final double height;
        final double radius;

        SpikeAnchor(Location base, Vector dir, double height, double radius) {
            this.base = base;
            this.dir = dir;
            this.height = height;
            this.radius = radius;
        }
    }
}