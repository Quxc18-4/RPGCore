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
    private static final int PHASE1_END_TICK = 22;           // Hạ HP về 1.0 duy nhất 1 lần

    private static final int SUMMON_DRAW_TICKS = 14;         // Bung dần 2 vầng trăng từ chính giữa ra (0.7s)
    private static final int SUMMON_TOTAL_TICKS = 18;        // Giữ rõ dáng thêm 4 tick rồi tách phóng

    private static final int SECOND_MOON_LAUNCH_TICK = 10;   // Trăng phải phóng sau trăng trái 0.5s
    private static final int MOON_FLIGHT_TICKS = 11;         // Quỹ đạo vòng cung gọn & nhanh (0.55s)
    private static final double FLIGHT_MIN_DRAW_DIST = 3.2;  // Khoảng cách tối thiểu giữa 2 ảnh trăng (chống bết ống)
    private static final int DIVE_START_TICK = 24;           // Chờ vầng thứ 2 chạm đất (10+11=21) rồi lao theo
    private static final int AIR_ANTI_HEAL_TICKS = 130;      // Dự phòng 6.5s chặn hồi máu khi bay

    // Kích thước Song Nguyệt Huyết Dực (khi treo sau lưng - cố định góc)
    private static final double MOON_SIDE_OFFSET = 3.65;
    private static final double MOON_UP_OFFSET = 0.85;
    private static final double MOON_BACK_OFFSET = 0.45;
    private static final double MOON_RADIUS = 2.90;
    private static final double MOON_THICKNESS = 1.72;
    private static final double MOON_HALF_ANGLE_RAD = Math.toRadians(100.0);
    private static final double MOON_HOVER_TILT_RAD = Math.toRadians(58.0);
    private static final double ECLIPSE_HALO_RADIUS = 1.10;

    // Kích thước Trăng Máu khi bay (đủ dày để nhận diện rõ, đủ gọn để tách khoảng đẹp)
    private static final double FLIGHT_RADIUS = 2.65;
    private static final double FLIGHT_THICKNESS = 1.18;
    private static final double FLIGHT_HALF_ANGLE_RAD = Math.toRadians(92.0);

    // Vùng rừng gai máu Particle 3D (đường kính 19m)
    private static final double MAX_AIM_RANGE = 22.0;
    private static final double ZONE_RADIUS = 9.5;
    private static final double ZONE_TARGET_PAD = 0.25;
    private static final int ZONE_DURATION_TICKS = 102;      // Đủ 5 nhịp DoT tại t = 20, 40, 60, 80, 100
    private static final int ZONE_DOT_INTERVAL = 20;         // Đúng 1 lần / 1 giây

    private static final long POST_LAND_BUFF_MS = 5000L;     // 5s Bất Tử + +50% Hút máu
    private static final long POST_LAND_BUFF_TICKS = 100L;

    private static final Map<UUID, Long> ACTIVE_CAST_IDS = new ConcurrentHashMap<>();
    private static final Map<UUID, AntiHealSnapshot> ANTI_HEAL_SNAPSHOTS = new ConcurrentHashMap<>();

    // Bảng màu Song Nguyệt khi treo (đặc mịn, mũi sáng sắc nét không bị đen tù)
    private static final Particle.DustOptions MOON_CORE = new Particle.DustOptions(Color.fromRGB(255, 138, 160), 1.32f);
    private static final Particle.DustOptions MOON_BRIGHT = new Particle.DustOptions(Color.fromRGB(235, 18, 52), 1.48f);
    private static final Particle.DustOptions MOON_DARK = new Particle.DustOptions(Color.fromRGB(135, 0, 22), 1.56f);
    private static final Particle.DustOptions MOON_BLACK = new Particle.DustOptions(Color.fromRGB(20, 4, 12), 1.50f);

    // Bảng màu Trăng Máu khi bay (size vừa phải -> tan sạch, không bết thành ống sâu)
    private static final Particle.DustOptions FLIGHT_CORE = new Particle.DustOptions(Color.fromRGB(255, 148, 168), 1.12f);
    private static final Particle.DustOptions FLIGHT_BRIGHT = new Particle.DustOptions(Color.fromRGB(238, 22, 56), 1.24f);
    private static final Particle.DustOptions FLIGHT_DARK = new Particle.DustOptions(Color.fromRGB(138, 0, 22), 1.30f);
    private static final Particle.DustOptions FLIGHT_BLACK = new Particle.DustOptions(Color.fromRGB(18, 4, 11), 1.26f);

    // Bảng màu Gai Huyết Dịch 3D (đế đậm vững chãi -> thân đỏ rực -> mũi hồng sắc nét)
    private static final Particle.DustOptions SPIKE_BLACK = new Particle.DustOptions(Color.fromRGB(22, 4, 12), 1.55f);
    private static final Particle.DustOptions SPIKE_DARK = new Particle.DustOptions(Color.fromRGB(130, 0, 22), 1.45f);
    private static final Particle.DustOptions SPIKE_CRIMSON = new Particle.DustOptions(Color.fromRGB(220, 18, 48), 1.25f);
    private static final Particle.DustOptions SPIKE_BRIGHT = new Particle.DustOptions(Color.fromRGB(255, 55, 80), 1.05f);
    private static final Particle.DustOptions SPIKE_CORE = new Particle.DustOptions(Color.fromRGB(255, 165, 180), 0.85f);

    private static final Particle.DustOptions AIM_RED_FAINT = new Particle.DustOptions(Color.fromRGB(215, 35, 55), 1.0f);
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
                "§4§o\"Khi ánh trăng sụp đổ, bóng tối sẽ nuốt trọn tất cả...\"",
                "",
                "§7Hiến tế sinh mệnh để triệu hồi hai vầng trăng máu",
                "§7rơi xuống từ tầng không, sau đó đích thân lao theo",
                "§7xé toạc mặt đất bằng rừng gai huyết dịch.",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§f▪ Hai vầng trăng: §c" + moonPct + "% §fSát thương mỗi vầng",
                "§f▪ Vụ nổ giáng hạ: §c" + burstPct + "% §fSát thương + §5100% HP hiến tế",
                "§f  §8(Lượng máu hiến tế được chuyển thành Sát thương chuẩn)",
                "",
                "§4§l❂ RỪNG GAI HUYẾT DỊCH ❂",
                "§7Vùng gai tồn tại trong §a5 giây§7, liên tục gây",
                "§c" + dotPct + "% §7Sát thương mỗi giây và làm chậm §b" + slowPct + "% §7kẻ địch.",
                "",
                "§c§l❂ DƯ CHẤN TRĂNG MÁU ❂",
                "§7Khoảnh khắc đáp đất, người chơi rơi vào trạng thái",
                "§eBất Tử §7và nhận §d+50% Hút máu §7trong §a5 giây§7.",
                "",
                "§8§o(Đứng giữa ranh giới sinh tử để đoạt lại máu từ kẻ thù)"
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
        // PHA 1: BẬT NHẢY CAO + CHẶN HỒI MÁU IM LẶNG + HIẾN TẾ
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

                if (tick % 2 == 0) {
                    spawnBloodDrainVfx(player, tick, (double) drainStep / DRAIN_STEPS);
                    if (tick >= APEX_TICK) {
                        drawAimReticle(resolveAimPoint(player, MAX_AIM_RANGE));
                    }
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
    // PHA 2: SONG NGUYỆT HUYẾT DỰC CỐ ĐỊNH + ẤN NGUYỆT THỰC (BUNG TỪ CHÍNH GIỮA RA 2 ĐẦU)
    // ==========================================
    private void summonTwoBloodMoons(Player player, RPGPlayer rpgPlayer, int level,
                                     double sacrificedHp, long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = player.getWorld();

        // Khóa cố định tâm và hướng ngay thời điểm triệu hồi (quay chuột ngắm không làm xoay đôi trăng)
        final Vector[] basis = getHorizontalBasis(player);
        final MoonFrame lockedFrame = new MoonFrame(
                player.getEyeLocation().clone(),
                basis[0].clone(),
                basis[1].clone()
        );

        Location coreLoc = lockedFrame.anchor.clone().add(0, 0.35, 0);
        world.spawnParticle(Particle.DUST, coreLoc, 26, 0.9, 0.55, 0.9, 0, MOON_BRIGHT);
        world.spawnParticle(Particle.DUST, coreLoc, 16, 1.0, 0.65, 1.0, 0, MOON_BLACK);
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

                // Vẽ cách 2 tick/lần (t = 0, 2, ..., 18) -> vừa mịn đặc khối, vừa tan nhanh khi rời lưng
                if (t % 2 == 0) {
                    double drawProgress = Math.min(1.0, (double) (t + 2) / SUMMON_DRAW_TICKS);
                    drawLockedMoonsAndHalo(world, lockedFrame, drawProgress, true, true, true, 1.0);
                    drawAimReticle(resolveAimPoint(player, MAX_AIM_RANGE));
                }

                if (t == 7) {
                    world.playSound(lockedFrame.anchor, Sound.ITEM_TRIDENT_THUNDER, 0.65f, 1.4f);
                }

                if (t >= SUMMON_TOTAL_TICKS) {
                    launchTwoBloodMoonsSequentially(player, rpgPlayer, level, sacrificedHp, lockedFrame, castId, moonTracker);
                    this.cancel();
                    return;
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // PHA 3: PHÓNG TỪ CHÍNH 2 VẦNG TRĂNG ĐÃ VẼ THEO VÒNG CUNG BEZIER (CẮT QUÃNG RÕ NÉT)
    // ==========================================
    private void launchTwoBloodMoonsSequentially(Player player, RPGPlayer rpgPlayer, int level,
                                                 double sacrificedHp, MoonFrame lockedFrame,
                                                 long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = lockedFrame.anchor.getWorld();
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

                Location currentAim = resolveAimPoint(player, MAX_AIM_RANGE);
                if (t % 2 == 0) {
                    drawAimReticle(currentAim);
                }

                // T = 0: Trăng Trái tách thẳng khỏi vị trí cố định và quét vòng cung trái
                if (t == 0 && leftAlive) {
                    leftAlive = false;
                    MoonVisualState leftState = getLockedMoonState(lockedFrame, -1.0);
                    launchCurvedBloodMoon(player, rpgPlayer, leftState, currentAim,
                            lockedFrame.forward, lockedFrame.right.clone().multiply(-1.0), 1.0,
                            moonDmgMulti, 4.5, 0.72f, castId, moonTracker);
                }

                // Duy trì duy nhất Trăng Phải + vòng nguyệt thực nhẹ cho tới khi nó tách đi
                if (rightAlive && t > 0 && t < SECOND_MOON_LAUNCH_TICK && t % 2 == 0 && world != null) {
                    double pulseScale = 1.0 + (0.06 * ((double) t / SECOND_MOON_LAUNCH_TICK));
                    drawLockedMoonsAndHalo(world, lockedFrame, 1.0, false, true, true, pulseScale);
                }

                // T = 10: Trăng Phải tách thẳng khỏi vị trí cố định và quét vòng cung phải
                if (t == SECOND_MOON_LAUNCH_TICK && rightAlive) {
                    rightAlive = false;
                    MoonVisualState rightState = getLockedMoonState(lockedFrame, 1.0);
                    launchCurvedBloodMoon(player, rpgPlayer, rightState, currentAim,
                            lockedFrame.forward, lockedFrame.right.clone(), 1.06,
                            moonDmgMulti, 5.0, 0.56f, castId, moonTracker);
                }

                // T = 24: Chốt điểm nhìn mới nhất rồi lao xuống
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

    private void launchCurvedBloodMoon(Player player, RPGPlayer rpgPlayer, MoonVisualState startState,
                                       Location targetLoc, Vector flatForward, Vector sideDir, double startScale,
                                       double dmgMulti, double blastRadius, float soundPitch,
                                       long castId, MoonTracker moonTracker) {
        final UUID playerId = player.getUniqueId();
        final World world = startState.center.getWorld();
        if (world == null) return;

        final Vector p0 = startState.center.toVector();
        final Vector p3 = targetLoc.toVector();
        double dist = Math.max(4.0, p3.distance(p0));
        double outWidth = Math.max(5.5, Math.min(9.0, dist * 0.46));
        double verticalDrop = Math.max(0.0, p0.getY() - p3.getY());

        final Vector p1 = p0.clone()
                .add(sideDir.clone().multiply(outWidth * 0.72))
                .add(new Vector(0, -Math.max(1.8, verticalDrop * 0.35), 0))
                .add(flatForward.clone().multiply(dist * 0.14));

        final Vector p2 = p3.clone()
                .add(sideDir.clone().multiply(outWidth * 0.90))
                .add(new Vector(0, Math.max(1.5, verticalDrop * 0.25), 0))
                .add(flatForward.clone().multiply(-dist * 0.16));

        // Bắt đầu từ đúng góc lưỡi liềm lúc treo, xoay mượt theo tiếp tuyến đường cong
        final Vector[] orientation = new Vector[]{startState.front.clone(), startState.span.clone()};
        final Set<UUID> hitSet = new HashSet<>();

        world.playSound(startState.center, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.5f, soundPitch);
        world.playSound(startState.center, Sound.ENTITY_WITHER_SHOOT, 1.2f, soundPitch);
        world.playSound(startState.center, Sound.ITEM_TRIDENT_THROW, 1.15f, soundPitch - 0.1f);

        new BukkitRunnable() {
            int step = 0;
            Location prevPos = startState.center.clone();
            Location lastDrawnPos = startState.center.clone();

            @Override
            public void run() {
                if (!isValidCast(player, playerId, castId)) {
                    this.cancel();
                    return;
                }

                step++;
                double rawT = Math.min(1.0, (double) step / MOON_FLIGHT_TICKS);
                double u = Math.pow(rawT, 1.15);

                Location currentPos = evalCubicBezier(world, p0, p1, p2, p3, u);

                boolean hitWall = false;
                Location blastPoint = currentPos;
                Vector segVec = currentPos.toVector().subtract(prevPos.toVector());
                double segLen = segVec.length();
                if (u >= 0.28 && u < 0.94 && segLen > 0.05) {
                    RayTraceResult blockHit = world.rayTraceBlocks(
                            prevPos, segVec.clone().normalize(), segLen, FluidCollisionMode.NEVER, true
                    );
                    if (blockHit != null && blockHit.getHitBlock() != null) {
                        hitWall = true;
                        blastPoint = blockHit.getHitPosition().toLocation(world);
                    }
                }

                // Hitbox quét mịn dọc toàn bộ đoạn cong
                int samples = Math.max(1, (int) Math.ceil(segLen / 1.15));
                double hitRadius = FLIGHT_RADIUS + 0.35;
                for (int s = 1; s <= samples; s++) {
                    double frac = (double) s / samples;
                    Location scanPos = prevPos.clone().add(segVec.clone().multiply(frac));
                    for (Entity e : world.getNearbyEntities(scanPos, hitRadius, hitRadius, hitRadius)) {
                        if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                            LivingEntity target = (LivingEntity) e;
                            if (hitSet.add(target.getUniqueId())) {
                                double dmg = CombatManager.calculateDamage(
                                        player, rpgPlayer, target, dmgMulti, 0.0, 0.0, 0.0, false, false
                                );
                                applyDamageSafely(player, target, dmg, moonTracker);
                                world.spawnParticle(Particle.SWEEP_ATTACK, target.getLocation().add(0, 1.1, 0), 2, 0.4, 0.2, 0.4, 0);
                                world.spawnParticle(Particle.CRIT, target.getLocation().add(0, 1.1, 0), 9, 0.35, 0.4, 0.35, 0.1);
                            }
                        }
                    }
                }

                // Xoay nhẹ hướng mũi cong theo tiếp tuyến bằng quay tối thiểu Rodrigues
                Vector tangent = evalCubicBezierTangent(p0, p1, p2, p3, u);
                if (tangent.lengthSquared() > 1e-6) {
                    tangent.normalize();
                    double alignBlend = Math.min(1.0, u / 0.28);
                    Vector desiredFront = orientation[0].clone().multiply(1.0 - alignBlend)
                            .add(tangent.clone().multiply(alignBlend));
                    if (desiredFront.lengthSquared() > 1e-6) {
                        alignBasisMinimal(orientation, desiredFront.normalize());
                    }
                }

                // CHÌA KHÓA GIẢM TRACE MÀ VẪN ĐẸP: chỉ vẽ khung trăng đặc khi đã di chuyển >= 3.2 block
                if (!hitWall && rawT < 1.0 && currentPos.distance(lastDrawnPos) >= FLIGHT_MIN_DRAW_DIST) {
                    double dynamicScale = startScale + (0.06 * rawT);
                    drawCrescentFilled(world, currentPos, orientation[0], orientation[1],
                            FLIGHT_RADIUS * dynamicScale, FLIGHT_THICKNESS * dynamicScale, 1.0, true);
                    // Điểm bào tử huyết mỏng ở mũi dẫn đường tạo cảm giác tốc độ mà không gây bết bụi
                    Location edgeLead = currentPos.clone().add(orientation[0].clone().multiply(FLIGHT_RADIUS * 0.85));
                    world.spawnParticle(Particle.CRIMSON_SPORE, edgeLead, 2, 0.55, 0.55, 0.55, 0.01);
                    lastDrawnPos = currentPos.clone();
                }

                prevPos = currentPos;

                if (hitWall || rawT >= 1.0) {
                    Vector slashAxis = new Vector(orientation[1].getX(), 0.0, orientation[1].getZ());
                    if (slashAxis.lengthSquared() < 0.01) {
                        slashAxis = new Vector(sideDir.getX(), 0.0, sideDir.getZ());
                    }
                    if (slashAxis.lengthSquared() < 0.01) {
                        slashAxis = new Vector(1.0, 0.0, 0.0);
                    }
                    Location finalImpact = snapToGround(blastPoint, 3.5);
                    triggerMoonBlast(player, rpgPlayer, finalImpact, slashAxis.normalize(),
                            dmgMulti, blastRadius, hitSet, moonTracker);
                    this.cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void triggerMoonBlast(Player player, RPGPlayer rpgPlayer, Location center, Vector slashAxis,
                                  double dmgMulti, double radius, Set<UUID> alreadyHitSet,
                                  MoonTracker moonTracker) {
        World world = center.getWorld();
        if (world == null) return;

        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.35f, 0.65f);
        world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.45f, 1.55f);
        world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.5f, 0.50f);
        world.playSound(center, Sound.ITEM_TRIDENT_HIT_GROUND, 1.4f, 0.50f);

        world.spawnParticle(Particle.EXPLOSION_EMITTER, center.clone().add(0, 0.5, 0), 1);
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.25, 0), 46, radius * 0.46, 0.35, radius * 0.46, 0.14, BLOOD_BLOCK_DATA);
        world.spawnParticle(Particle.CRIMSON_SPORE, center.clone().add(0, 0.55, 0), 22, radius * 0.5, 0.4, radius * 0.5, 0.02);

        for (double y = 0.25; y <= 4.4; y += 0.42) {
            world.spawnParticle(Particle.DUST, center.clone().add(0, y, 0), 2, 0.24, 0.12, 0.24, 0,
                    (y < 1.8) ? FLIGHT_CORE : FLIGHT_BRIGHT);
        }
        Vector slashPerp = new Vector(-slashAxis.getZ(), 0, slashAxis.getX()).normalize();
        for (double s = -radius * 1.1; s <= radius * 1.1; s += 0.36) {
            Location scar1 = center.clone().add(slashAxis.clone().multiply(s)).add(0, 0.26, 0);
            Location scar2 = center.clone().add(slashPerp.clone().multiply(s * 0.72)).add(0, 0.26, 0);
            world.spawnParticle(Particle.DUST, scar1, 1, 0.06, 0.05, 0.06, 0,
                    (Math.abs(s) < radius * 0.42) ? FLIGHT_CORE : FLIGHT_BRIGHT);
            world.spawnParticle(Particle.DUST, scar2, 1, 0.06, 0.05, 0.06, 0, FLIGHT_BLACK);
        }

        final int chunkX = center.getBlockX() >> 4;
        final int chunkZ = center.getBlockZ() >> 4;
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t >= 7 || !world.isChunkLoaded(chunkX, chunkZ)) {
                    this.cancel();
                    return;
                }
                double waveR = radius * (0.28 + (0.13 * t));
                int points = 24 + (t * 2);
                for (int i = 0; i < points; i++) {
                    double angle = i * (2.0 * Math.PI / points);
                    Location pt = center.clone().add(Math.cos(angle) * waveR, 0.25 + (t * 0.18), Math.sin(angle) * waveR);
                    world.spawnParticle(Particle.DUST, pt, 1, 0.04, 0.05, 0.04, 0,
                            (t <= 1) ? FLIGHT_CORE : (i % 2 == 0 ? FLIGHT_BRIGHT : FLIGHT_BLACK));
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
                        player, rpgPlayer, target, dmgMulti, 0.0, 0.0, 0.0, false, false
                );
                applyDamageSafely(player, target, dmg, moonTracker);
                world.spawnParticle(Particle.CRIT, target.getLocation().add(0, 1.0, 0), 8, 0.3, 0.35, 0.3, 0.08);
            }
        }
    }

    // ==========================================
    // PHA 4: LAO XUỐNG ĐIỂM ĐANG NHÌN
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
    // PHA 5: RỪNG GAI MÁU PARTICLE NÓN 3D ĐA GIÁC (28 GAI DÀY, ĐƯỜNG KÍNH 19M)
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

        releaseAirAntiHeal(player, castId);

        final long now = System.currentTimeMillis();
        player.setMetadata(META_IMMORTAL_UNTIL, new FixedMetadataValue(plugin, now + POST_LAND_BUFF_MS));
        player.setMetadata(META_LIFESTEAL_BOOST_UNTIL, new FixedMetadataValue(plugin, now + POST_LAND_BUFF_MS));
        player.sendMessage("§4§l[!] §7Huyết Thệ: §c" + String.format("%.1fs", POST_LAND_BUFF_MS / 1000.0) + " §8| §d+50% Hút máu");

        if (moonTracker != null) {
            moonTracker.landed = true;
            for (double hitDmg : moonTracker.pendingHits) {
                CombatManager.applyLifeSteal(player, rpgPlayer, hitDmg, 0.0, false, true);
            }
            moonTracker.pendingHits.clear();
        }

        double burstSpread = ZONE_RADIUS * 0.72;
        world.playSound(impactCenter, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.9f, 1.2f);
        world.playSound(impactCenter, Sound.ENTITY_WITHER_BREAK_BLOCK, 1.25f, 0.65f);
        world.playSound(impactCenter, Sound.BLOCK_POINTED_DRIPSTONE_LAND, 1.6f, 0.48f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, impactCenter.clone().add(0, 0.5, 0), 1);
        world.spawnParticle(Particle.BLOCK, impactCenter.clone().add(0, 0.35, 0), 95, burstSpread, 0.45, burstSpread, 0.12, BLOOD_BLOCK_DATA);
        drawBoundaryRing(world, impactCenter, ZONE_RADIUS, 44, false);

        final List<SpikeAnchor> waveInner = new ArrayList<>();
        final List<SpikeAnchor> waveMid = new ArrayList<>();
        final List<SpikeAnchor> waveOuter = new ArrayList<>();
        buildOrganicSpikeField(impactCenter, waveInner, waveMid, waveOuter);

        final int chunkX = impactCenter.getBlockX() >> 4;
        final int chunkZ = impactCenter.getBlockZ() >> 4;

        // Hoạt ảnh trồi 3 đợt sóng dày dần (0.55 -> 1.0)
        renderSpikeWave(world, waveInner, 0.55);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    renderSpikeWave(world, waveInner, 1.0);
                    renderSpikeWave(world, waveMid, 0.55);
                }
            }
        }.runTaskLater(plugin, 1L);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    renderSpikeWave(world, waveMid, 1.0);
                    renderSpikeWave(world, waveOuter, 0.55);
                }
            }
        }.runTaskLater(plugin, 2L);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    renderSpikeWave(world, waveOuter, 1.0);
                }
            }
        }.runTaskLater(plugin, 3L);

        // Vụ nổ giáng hạ + gai nón 3D đâm thẳng dưới chân mục tiêu trúng đòn
        final double burstMulti = getExplosionBurstMultiplier(level);
        final double slowPct = getSlowPercent(level);
        final Set<UUID> burstHitTargets = new HashSet<>();
        boolean hitAny = false;

        for (Entity e : world.getNearbyEntities(impactCenter, ZONE_RADIUS, 3.5, ZONE_RADIUS)) {
            if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                LivingEntity target = (LivingEntity) e;
                if (!isWithinCircleXZ(impactCenter, target.getLocation(), ZONE_RADIUS + ZONE_TARGET_PAD)) continue;
                if (!burstHitTargets.add(target.getUniqueId())) continue;

                // Sát thương vũ khí vật lý thường (xuyên giáp = 0.0%) + 100% HP hiến tế (Sát thương chuẩn)
                double weaponDmg = CombatManager.calculateDamage(
                        player, rpgPlayer, target, burstMulti, 0.0, 0.0, 0.0, false, false
                );
                applyDamageSafely(player, target, weaponDmg + sacrificedHp);

                StatusEffectManager.applySlow(target, 45, slowPct, 1);
                drawBloodSpike(snapToGround(target.getLocation(), 2.0), new Vector(0, 1, 0),
                        4.2, 0.68, false, Math.random() * Math.PI, world);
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
                    world.spawnParticle(Particle.DUST, impactCenter.clone().add(0, 0.5, 0), 50, burstSpread, 0.4, burstSpread, 0, SPIKE_BLACK);
                    this.cancel();
                    return;
                }

                // Duy trì nguyên khối nón 3D dày (không giảm xuống dạng cọc 2 cạnh): xoay vòng 4 nhóm, 2 tick/lần
                if (t >= 5 && t % 2 == 0 && world.isChunkLoaded(chunkX, chunkZ)) {
                    int batch = (t / 2) % 4;
                    for (int i = batch; i < allSpikes.size(); i += 4) {
                        SpikeAnchor a = allSpikes.get(i);
                        drawBloodSpike(a.base, a.dir, a.height, a.baseRadius, a.isBossCenter, a.facetOffset, world);
                    }
                    if (t % 6 == 0) {
                        drawBoundaryRing(world, impactCenter, ZONE_RADIUS, 32, true);
                    }
                    for (int k = 0; k < 6; k++) {
                        double r = Math.sqrt(Math.random()) * ZONE_RADIUS;
                        double angle = Math.random() * 2.0 * Math.PI;
                        Location mist = impactCenter.clone().add(Math.cos(angle) * r, 0.3 + Math.random() * 1.1, Math.sin(angle) * r);
                        world.spawnParticle(Particle.CRIMSON_SPORE, mist, 1, 0.15, 0.15, 0.15, 0.01);
                    }
                }

                if (t > 0 && t % ZONE_DOT_INTERVAL == 0) {
                    for (Entity e : world.getNearbyEntities(impactCenter, ZONE_RADIUS, 2.8, ZONE_RADIUS)) {
                        if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                            LivingEntity target = (LivingEntity) e;
                            if (!isWithinCircleXZ(impactCenter, target.getLocation(), ZONE_RADIUS + ZONE_TARGET_PAD)) continue;

                            double dotDmg = CombatManager.calculateDamage(
                                    player, rpgPlayer, target, dotMulti, 0.0, 0.0, 0.0, false, false
                            );
                            applyDamageSafely(player, target, dotDmg);
                            StatusEffectManager.applySlow(target, 26, slowPct * 0.75, 0);
                            world.spawnParticle(Particle.DUST, target.getLocation().add(0, 0.55, 0), 7, 0.25, 0.3, 0.25, 0, SPIKE_BRIGHT);
                        }
                    }
                }

                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);

        // Task duy trì aura nhẹ quanh người trong 5s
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

                if (t % 4 == 0) {
                    Location pLoc = player.getLocation();
                    World pw = pLoc.getWorld();
                    if (pw != null) {
                        pw.spawnParticle(Particle.DUST, pLoc.clone().add(0, 1.0, 0), 4, 0.4, 0.6, 0.4, 0,
                                (t % 8 == 0) ? MOON_BRIGHT : MOON_BLACK);
                        double angle = t * 0.42;
                        Location halo = pLoc.clone().add(Math.cos(angle) * 0.85, 1.9, Math.sin(angle) * 0.85);
                        pw.spawnParticle(Particle.DUST, halo, 1, 0, 0, 0, 0, MOON_CORE);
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
    // HỖ TRỢ NỘI BỘ (META, HOVER, DAMAGE, SONG NGUYỆT, BEZIER, GAI 3D)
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
            return down.getHitPosition().toLocation(world).add(0, 0.08, 0);
        }
        return loc.clone();
    }

    private void spawnBloodDrainVfx(Player player, int tick, double drainRatio) {
        World w = player.getWorld();
        Location base = player.getLocation().add(0, 0.8, 0);
        Location core = player.getLocation().add(0, 2.35, 0);

        for (int i = 0; i < 3; i++) {
            double angle = (tick * 0.48) + (i * (2.0 * Math.PI / 3.0));
            double r = 1.4 - (0.32 * drainRatio);
            Location stream = base.clone().add(Math.cos(angle) * r, (tick % 6) * 0.28, Math.sin(angle) * r);
            w.spawnParticle(Particle.DUST, stream, 1, 0, 0, 0, 0, (i == 0) ? FLIGHT_BRIGHT : FLIGHT_DARK);
        }
        int coreParticles = 2 + (int) (drainRatio * 5);
        w.spawnParticle(Particle.DUST, core, coreParticles, 0.20, 0.18, 0.20, 0,
                drainRatio > 0.7 ? MOON_CORE : MOON_BRIGHT);
    }

    private Vector[] getHorizontalBasis(Player player) {
        double yawRad = Math.toRadians(player.getEyeLocation().getYaw());
        Vector forward = new Vector(-Math.sin(yawRad), 0.0, Math.cos(yawRad)).normalize();
        Vector right = new Vector(-forward.getZ(), 0.0, forward.getX()).normalize();
        return new Vector[]{forward, right};
    }

    // ==========================================
    // SONG NGUYỆT HUYẾT DỰC CỐ ĐỊNH + VÒNG NGUYỆT THỰC
    // ==========================================
    private MoonVisualState getLockedMoonState(MoonFrame frame, double sideSign) {
        Vector sideDir = frame.right.clone().multiply(sideSign);
        Vector up = new Vector(0, 1, 0);

        Location center = frame.anchor.clone()
                .add(sideDir.clone().multiply(MOON_SIDE_OFFSET))
                .add(0, MOON_UP_OFFSET, 0)
                .subtract(frame.forward.clone().multiply(MOON_BACK_OFFSET));

        // Bụng lưỡi liềm cong chếch xuống-ngoài, 2 mũi sừng vút lên ôm sau lưng như đôi cánh trăng
        double c = Math.cos(MOON_HOVER_TILT_RAD);
        double s = Math.sin(MOON_HOVER_TILT_RAD);
        Vector front = sideDir.clone().multiply(c).add(up.clone().multiply(-s)).normalize();
        Vector span = sideDir.clone().multiply(s).add(up.clone().multiply(c)).normalize();

        return new MoonVisualState(center, front, span);
    }

    private void drawLockedMoonsAndHalo(World world, MoonFrame frame, double progress,
                                        boolean showLeft, boolean showRight, boolean showHalo, double scale) {
        if (showHalo) {
            drawEclipseHalo(world, frame, progress);
        }
        if (showLeft) {
            MoonVisualState left = getLockedMoonState(frame, -1.0);
            drawCrescentFilled(world, left.center, left.front, left.span,
                    MOON_RADIUS * scale, MOON_THICKNESS * scale, progress, false);
        }
        if (showRight) {
            MoonVisualState right = getLockedMoonState(frame, 1.0);
            drawCrescentFilled(world, right.center, right.front, right.span,
                    MOON_RADIUS * scale, MOON_THICKNESS * scale, progress, false);
        }
    }

    // Ấn vòng Nguyệt Thực mảnh nối 2 gốc trăng phía sau lưng
    private void drawEclipseHalo(World world, MoonFrame frame, double progress) {
        Location center = frame.anchor.clone()
                .add(0, 0.35, 0)
                .subtract(frame.forward.clone().multiply(0.75));
        int points = 20;
        int drawCount = Math.max(4, (int) Math.round(points * progress));
        for (int i = 0; i < drawCount; i++) {
            double angle = (i * (2.0 * Math.PI / points)) + (Math.PI / 2.0);
            Location pt = center.clone()
                    .add(frame.right.clone().multiply(Math.cos(angle) * ECLIPSE_HALO_RADIUS))
                    .add(0, Math.sin(angle) * ECLIPSE_HALO_RADIUS, 0);
            Particle.DustOptions color = (i % 5 == 0) ? FLIGHT_CORE : ((i % 2 == 0) ? FLIGHT_BRIGHT : FLIGHT_BLACK);
            world.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, color);
        }
    }

    // Vẽ bung đối xứng từ CHÍNH GIỮA (absA = 0) lan ra 2 đầu sừng, mũi nhọn luôn sáng rực
    private void drawCrescentFilled(World world, Location center, Vector front, Vector span,
                                    double radius, double maxThickness, double progress, boolean isFlight) {
        double maxAngle = isFlight ? FLIGHT_HALF_ANGLE_RAD : MOON_HALF_ANGLE_RAD;
        double currentHalfAngle = maxAngle * progress;
        double angleStep = isFlight ? 0.11 : 0.105;

        for (double absA = 0.0; absA <= currentHalfAngle + 1e-6; absA += angleStep) {
            renderCrescentRay(world, center, front, span, radius, maxThickness, maxAngle, absA, isFlight);
            if (absA > 1e-6) {
                renderCrescentRay(world, center, front, span, radius, maxThickness, maxAngle, -absA, isFlight);
            }
        }
    }

    private void renderCrescentRay(World world, Location center, Vector front, Vector span,
                                   double radius, double maxThickness, double maxAngle, double a, boolean isFlight) {
        double norm = a / maxAngle;
        double taper = Math.max(0.0, Math.cos(norm * (Math.PI / 2.0)));
        double thickness = maxThickness * Math.pow(taper, 0.58);

        double outerF = Math.cos(a) * radius;
        double outerS = Math.sin(a) * radius;

        double layerStep = isFlight ? 0.27 : 0.25;
        int layers = Math.max(1, (int) Math.ceil(thickness / layerStep) + 1);

        Particle.DustOptions cCore   = isFlight ? FLIGHT_CORE   : MOON_CORE;
        Particle.DustOptions cBright = isFlight ? FLIGHT_BRIGHT : MOON_BRIGHT;
        Particle.DustOptions cDark   = isFlight ? FLIGHT_DARK   : MOON_DARK;
        Particle.DustOptions cBlack  = isFlight ? FLIGHT_BLACK  : MOON_BLACK;

        for (int l = 0; l < layers; l++) {
            double frac = (layers == 1) ? 0.0 : (double) l / (layers - 1);
            double offset = thickness * frac;

            Location pt = center.clone()
                    .add(front.clone().multiply(outerF - offset))
                    .add(span.clone().multiply(outerS));

            Particle.DustOptions color;
            if (layers <= 2) {
                // Giữ 2 đầu sừng sáng sắc nét, tránh hạt đen nuốt mất mũi nhọn
                color = (l == 0) ? cCore : cBright;
            } else if (frac <= 0.16) {
                color = cCore;
            } else if (frac <= 0.58) {
                color = cBright;
            } else if (frac <= 0.84) {
                color = cDark;
            } else {
                color = cBlack;
            }
            world.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, color);
        }
    }

    // ==========================================
    // RỪNG GAI MÁU PARTICLE NÓN ĐA GIÁC 3D (DÀY, ĐẸP & NHÌN RÕ MỌI GÓC)
    // ==========================================
    private void buildOrganicSpikeField(Location center, List<SpikeAnchor> inner,
                                        List<SpikeAnchor> mid, List<SpikeAnchor> outer) {
        // 1 Đại trụ gai trung tâm (6.2m, bán kính đáy 1.15m)
        inner.add(new SpikeAnchor(snapToGround(center, 2.0), new Vector(0, 1, 0), 6.2, 1.15, 0.0, true));

        // 27 gai lớn tỏa thoáng trong đường kính 19m (tổng 28 gai ~ 3.2m khoảng cách trung bình)
        final int totalSpikes = 27;
        final double goldenAngle = 2.399963229728653;
        final double innerLimit = ZONE_RADIUS * 0.36;
        final double midLimit = ZONE_RADIUS * 0.70;

        for (int i = 0; i < totalSpikes; i++) {
            double frac = (double) (i + 1) / totalSpikes;
            double baseR = Math.sqrt(frac) * (ZONE_RADIUS - 0.6);
            double r = Math.max(1.55, Math.min(ZONE_RADIUS - 0.25, baseR + (Math.random() - 0.5) * 0.9));
            double angle = (i * goldenAngle) + (Math.random() - 0.5) * 0.42;

            Location base = snapToGround(
                    center.clone().add(Math.cos(angle) * r, 1.2, Math.sin(angle) * r), 3.5
            );
            double tilt = 0.08 + ((r / ZONE_RADIUS) * 0.32) + (Math.random() * 0.12);
            Vector dir = new Vector(Math.cos(angle) * tilt, 1.0, Math.sin(angle) * tilt).normalize();
            double height = 2.7 + ((1.0 - (r / ZONE_RADIUS)) * 2.1) + (Math.random() * 0.7);
            double baseRadius = 0.58 + ((1.0 - (r / ZONE_RADIUS)) * 0.27) + (Math.random() * 0.06);
            double facetOffset = Math.random() * Math.PI * 2.0;

            SpikeAnchor anchor = new SpikeAnchor(base, dir, height, baseRadius, facetOffset, false);
            if (r < innerLimit) {
                inner.add(anchor);
            } else if (r < midLimit) {
                mid.add(anchor);
            } else {
                outer.add(anchor);
            }
        }
    }

    private void renderSpikeWave(World world, List<SpikeAnchor> spikes, double heightScale) {
        for (SpikeAnchor s : spikes) {
            drawBloodSpike(s.base, s.dir, s.height * heightScale, s.baseRadius, s.isBossCenter, s.facetOffset, world);
        }
    }

    private void drawBloodSpike(Location base, Vector dir, double height, double baseRadius,
                                boolean isBossCenter, double facetOffset, World world) {
        Vector safeUp = (Math.abs(dir.getY()) > 0.9) ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector ortho1 = dir.clone().crossProduct(safeUp).normalize();
        Vector ortho2 = dir.clone().crossProduct(ortho1).normalize();

        // Mật độ vòng tự giãn theo chiều cao để gai không bị sọc ngang
        int rings = Math.max(7, (int) Math.ceil(height / 0.34));

        for (int r = 0; r <= rings; r++) {
            double t = (double) r / rings;
            double curR = baseRadius * Math.pow(1.0 - t, 0.86);
            Location centerPt = base.clone().add(dir.clone().multiply(height * t));

            if (t > 0.88 || curR < 0.14) {
                world.spawnParticle(Particle.DUST, centerPt, 1, 0, 0, 0, 0,
                        (t > 0.92) ? SPIKE_CORE : SPIKE_BRIGHT);
                continue;
            }

            if (isBossCenter && r % 2 == 0) {
                world.spawnParticle(Particle.DUST, centerPt, 1, 0.08, 0.06, 0.08, 0,
                        (t < 0.45) ? SPIKE_CRIMSON : SPIKE_BRIGHT);
            }

            // Hình chóp đa giác dày thực sự: 5 cạnh đáy -> 4 cạnh giữa -> 3 cạnh gần đỉnh
            int sides = (t < 0.30) ? 5 : ((t < 0.68) ? 4 : 3);
            for (int k = 0; k < sides; k++) {
                double a = facetOffset + (k * (2.0 * Math.PI / sides));
                Location rim = centerPt.clone()
                        .add(ortho1.clone().multiply(Math.cos(a) * curR))
                        .add(ortho2.clone().multiply(Math.sin(a) * curR));

                Particle.DustOptions color;
                if (t <= 0.25) {
                    color = (k % 2 == 0) ? SPIKE_BLACK : SPIKE_DARK;
                } else if (t <= 0.65) {
                    color = SPIKE_CRIMSON;
                } else {
                    color = SPIKE_BRIGHT;
                }
                world.spawnParticle(Particle.DUST, rim, 1, 0, 0, 0, 0, color);
            }
        }
    }

    // ==========================================
    // TOÁN HỌC BEZIER & QUAY TỐI THIỂU RODRIGUES
    // ==========================================
    private Location evalCubicBezier(World world, Vector p0, Vector p1, Vector p2, Vector p3, double u) {
        double inv = 1.0 - u;
        double b0 = inv * inv * inv;
        double b1 = 3.0 * inv * inv * u;
        double b2 = 3.0 * inv * u * u;
        double b3 = u * u * u;

        double x = (b0 * p0.getX()) + (b1 * p1.getX()) + (b2 * p2.getX()) + (b3 * p3.getX());
        double y = (b0 * p0.getY()) + (b1 * p1.getY()) + (b2 * p2.getY()) + (b3 * p3.getY());
        double z = (b0 * p0.getZ()) + (b1 * p1.getZ()) + (b2 * p2.getZ()) + (b3 * p3.getZ());
        return new Location(world, x, y, z);
    }

    private Vector evalCubicBezierTangent(Vector p0, Vector p1, Vector p2, Vector p3, double u) {
        double inv = 1.0 - u;
        Vector d01 = p1.clone().subtract(p0).multiply(3.0 * inv * inv);
        Vector d12 = p2.clone().subtract(p1).multiply(6.0 * inv * u);
        Vector d23 = p3.clone().subtract(p2).multiply(3.0 * u * u);
        return d01.add(d12).add(d23);
    }

    private Vector rotateAroundAxis(Vector v, Vector unitAxis, double angleRad) {
        double cos = Math.cos(angleRad);
        double sin = Math.sin(angleRad);
        Vector term1 = v.clone().multiply(cos);
        Vector term2 = unitAxis.clone().crossProduct(v).multiply(sin);
        Vector term3 = unitAxis.clone().multiply(unitAxis.dot(v) * (1.0 - cos));
        return term1.add(term2).add(term3);
    }

    private void alignBasisMinimal(Vector[] basisOut, Vector newFront) {
        Vector curFront = basisOut[0];
        Vector curSpan = basisOut[1];
        double dot = Math.max(-1.0, Math.min(1.0, curFront.dot(newFront)));
        if (dot > 0.9995) {
            basisOut[0] = newFront;
            return;
        }
        if (dot < -0.9995) {
            basisOut[0] = newFront;
            basisOut[1] = curSpan.clone().multiply(-1.0);
            return;
        }
        Vector axis = curFront.clone().crossProduct(newFront).normalize();
        double angle = Math.acos(dot);
        basisOut[0] = newFront;
        Vector rotatedSpan = rotateAroundAxis(curSpan, axis, angle);
        rotatedSpan.subtract(newFront.clone().multiply(rotatedSpan.dot(newFront)));
        if (rotatedSpan.lengthSquared() > 1e-6) {
            basisOut[1] = rotatedSpan.normalize();
        }
    }

    private void drawBoundaryRing(World world, Location center, double radius, int points, boolean subtle) {
        for (int i = 0; i < points; i++) {
            double angle = i * (2.0 * Math.PI / points);
            Location pt = center.clone().add(Math.cos(angle) * radius, 0.25, Math.sin(angle) * radius);
            Particle.DustOptions color = subtle
                    ? ((i % 2 == 0) ? SPIKE_DARK : SPIKE_BLACK)
                    : ((i % 2 == 0) ? FLIGHT_BRIGHT : FLIGHT_BLACK);
            world.spawnParticle(Particle.DUST, pt, 1, 0.05, 0.06, 0.05, 0, color);
        }
    }

    private void drawAimReticle(Location center) {
        World w = center.getWorld();
        if (w == null) return;
        for (double s = -2.4; s <= 2.4; s += 0.8) {
            w.spawnParticle(Particle.DUST, center.clone().add(s, 0.22, 0), 1, 0, 0, 0, 0, AIM_RED_FAINT);
            w.spawnParticle(Particle.DUST, center.clone().add(0, 0.22, s), 1, 0, 0, 0, 0, AIM_RED_FAINT);
        }
        for (double y = 0.25; y <= 1.75; y += 0.5) {
            w.spawnParticle(Particle.DUST, center.clone().add(0, y, 0), 1, 0, 0, 0, 0, MOON_CORE);
        }
    }

    private void drawAfterimageTrail(Location from, Location to) {
        World w = from.getWorld();
        if (w == null) return;
        Vector diff = to.toVector().subtract(from.toVector());
        double len = diff.length();
        if (len < 0.05) return;
        Vector dir = diff.normalize();
        for (double d = 0; d <= len; d += 0.48) {
            Location pt = from.clone().add(dir.clone().multiply(d));
            w.spawnParticle(Particle.DUST, pt, 1, 0.18, 0.35, 0.18, 0,
                    (d % 0.96 < 0.48) ? FLIGHT_BRIGHT : FLIGHT_BLACK);
        }
    }

    private static class MoonFrame {
        final Location anchor;
        final Vector forward;
        final Vector right;

        MoonFrame(Location anchor, Vector forward, Vector right) {
            this.anchor = anchor;
            this.forward = forward;
            this.right = right;
        }
    }

    private static class MoonVisualState {
        final Location center;
        final Vector front;
        final Vector span;

        MoonVisualState(Location center, Vector front, Vector span) {
            this.center = center;
            this.front = front;
            this.span = span;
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
        final double baseRadius;
        final double facetOffset;
        final boolean isBossCenter;

        SpikeAnchor(Location base, Vector dir, double height, double baseRadius,
                    double facetOffset, boolean isBossCenter) {
            this.base = base;
            this.dir = dir;
            this.height = height;
            this.baseRadius = baseRadius;
            this.facetOffset = facetOffset;
            this.isBossCenter = isBossCenter;
        }
    }
}