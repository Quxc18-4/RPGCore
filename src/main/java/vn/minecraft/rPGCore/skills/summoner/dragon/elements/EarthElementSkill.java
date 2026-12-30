package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class EarthElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int PULLBACK_END_TICK = 16;   // 0.00 -> 0.80s: lùi ngược + nâng cao lấy đà
    private static final int IMPACT_TICK = 28;         // 0.80 -> 1.40s: lao thẳng đường chéo cắm xuống tâm
    private static final int HOLD_END_TICK = 34;       // 1.40 -> 1.70s: đè lực rung chấn trên hố va chạm
    private static final int FINISH_TICK = 52;         // 1.70 -> 2.60s: kéo cánh vút chéo sang bờ đối diện

    // Quỹ đạo lao chéo
    private static final double PULLBACK_DIST = 5.0;
    private static final double PULLBACK_RISE = 4.2;
    private static final double SLAM_HEAD_OFFSET = 2.0; // lùi thân nhẹ để đầu rồng đập đúng tâm
    private static final double SLAM_HEIGHT = 2.0;
    private static final double RECOVER_OUT_DIST = 18.0;

    // Cân bằng sát thương (áp Thuế AoE + Thuế CC: 0.95 + 0.30 + 0.20 = 1.45x bombMult)
    private static final double[] WAVE_MULTS = {0.95, 0.30, 0.20};
    private static final double[] OUTDOOR_WAVE_RADII = {5.5, 8.0, 10.5};
    private static final double[] INDOOR_WAVE_RADII = {3.8, 5.6, 7.2};
    private static final long WAVE_INTERVAL_TICKS = 8L;

    // Sóng đẩy văng & khống chế
    private static final double KNOCKBACK_RADIUS_OUTDOOR = 7.0;
    private static final double KNOCKBACK_RADIUS_INDOOR = 4.8;
    private static final double WAVE0_KB_HORIZ_OUT = 1.25;
    private static final double WAVE0_KB_VERT_OUT = 0.62;
    private static final double WAVE0_KB_HORIZ_IN = 0.62;
    private static final double WAVE0_KB_VERT_IN = 0.38;
    private static final int WAVE0_SLOW_TICKS = 40;      // 2.0s (-50% tốc chạy Player / Slow III trên mob, amp=2)
    private static final double WAVE0_SLOW_PERCENT = 0.50; // < 1.0 để tránh khóa nhảy JUMP_BOOST 250

    private static final Color EARTH_BROWN = Color.fromRGB(115, 82, 52);
    private static final Color EARTH_AMBER = Color.fromRGB(196, 146, 72);

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location groundCenter;
        final Location startPos;
        final Location pullBackPos;
        final Location slamPos;
        final Location recoverPos;
        final Vector diveFlatDir;
        final float divePitchDeg;

        boolean impacted = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location groundCenter, Location startPos,
                  Location pullBackPos, Location slamPos, Location recoverPos,
                  Vector diveFlatDir, float divePitchDeg) {
            this.world = world;
            this.elem = elem;
            this.groundCenter = groundCenter;
            this.startPos = startPos;
            this.pullBackPos = pullBackPos;
            this.slamPos = slamPos;
            this.recoverPos = recoverPos;
            this.diveFlatDir = diveFlatDir;
            this.divePitchDeg = divePitchDeg;
        }
    }

    private static final class RubblePiece {
        final BlockDisplay bd;
        final Location pos;
        final Vector vel;
        final float baseSize;
        float rx, ry, rz;
        final float spinX, spinY;
        boolean bounced = false;
        int settledAge = 0;

        RubblePiece(BlockDisplay bd, Location pos, Vector vel, float baseSize,
                    float rx, float ry, float rz, float spinX, float spinY) {
            this.bd = bd;
            this.pos = pos;
            this.vel = vel;
            this.baseSize = baseSize;
            this.rx = rx;
            this.ry = ry;
            this.rz = rz;
            this.spinX = spinX;
            this.spinY = spinY;
        }
    }

    @Override public ElemKind kind() { return ElemKind.EARTH; }
    @Override public String displayName() { return "Đại Địa Rung Chấn"; }
    @Override public double telegraphRadius() { return KNOCKBACK_RADIUS_OUTDOOR; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        // Giữ nguyên điểm hiện tại trên viền orbit để lùi lấy đà rồi lao chéo thẳng về tâm
        if (ctx.currentPos() != null) {
            Location cur = ctx.currentPos();
            return new Location(g.getWorld(), cur.getX(), Math.min(maxY, cur.getY()), cur.getZ(), 0f, 0f);
        }
        Vector flatDir = normalizeFlat(dir);
        Location fallback = g.clone().subtract(flatDir.clone().multiply(DragonConfig.ORBIT_RADIUS));
        return new Location(g.getWorld(), fallback.getX(), Math.min(maxY, g.getY() + 17.0), fallback.getZ(), 0f, 0f);
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) {
        if (ctx.currentPos() == null || ctx.skillTargetCenter() == null) return normalizeFlat(ctx.skillDir());
        Vector toCenter = ctx.skillTargetCenter().toVector().subtract(ctx.currentPos().toVector());
        return toCenter.lengthSquared() > 1e-4 ? toCenter.normalize() : normalizeFlat(ctx.skillDir());
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        World w = ctx.world();
        if (w == null) { ctx.finishSkill(); return; }
        UUID ownerId = ctx.owner().getUniqueId();

        if (execTick == 1) {
            CastState prev = ACTIVE_CASTS.remove(ownerId);
            if (prev != null) prev.finished = true;

            CastState created = createCastState(ctx, w);
            ACTIVE_CASTS.put(ownerId, created);
            startCleanupWatcher(ctx, ownerId, created);

            playRangeSound(w, created.startPos, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.85f, 0.62f, 80.0);
            playRangeSound(w, created.startPos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.78f, 0.70f, 80.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        Color mainCol = DragonConfig.primaryColor(state.elem);
        Color secCol = DragonConfig.secondaryColor(state.elem);
        BlockData rockData = getSafeGroundData(ctx, w, state.groundCenter, Material.DEEPSLATE);

        // PHA 1: Lùi lại lấy đà + nâng cao nhẹ, vẽ đường chéo khóa mục tiêu
        if (execTick <= PULLBACK_END_TICK) {
            double u = execTick / (double) PULLBACK_END_TICK;
            double ease = 1.0 - Math.pow(1.0 - u, 2.2);
            Location pos = ctx.flight().lerpLocation(state.startPos, state.pullBackPos, ease);
            float pitch = (float) (14.0 + 10.0 * ease);
            ctx.moveMainWithPitch(pos, state.diveFlatDir, pitch, 0.45f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            if (execTick % 2 == 0) {
                renderDiveTelegraph(ctx, w, pos, state.groundCenter, state.elem);
                w.spawnParticle(Particle.BLOCK, pos.clone().add(0, -0.5, 0), 3, 1.4, 0.8, 1.4, 0.08, rockData, true);
                spawnDustForced(w, pos, execTick % 4 == 0 ? mainCol : EARTH_AMBER, 1.75f);
            }
            if (execTick == 10) {
                playRangeSound(w, pos, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.58f, 0.58f, 80.0);
                playRangeSound(w, state.groundCenter, Sound.BLOCK_DEEPSLATE_STEP, 0.72f, 0.52f, 65.0);
            }
            return;
        }

        // PHA 2: Lao thẳng theo đường chéo cắm xuống tâm vòng
        if (execTick <= IMPACT_TICK) {
            if (execTick == PULLBACK_END_TICK + 1) {
                playRangeSound(w, state.pullBackPos, Sound.ENTITY_RAVAGER_ROAR, 0.82f, 0.62f, 82.0);
                playRangeSound(w, state.pullBackPos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.88f, 0.60f, 82.0);
            }
            int diveLen = Math.max(1, IMPACT_TICK - PULLBACK_END_TICK);
            double t = (execTick - PULLBACK_END_TICK) / (double) diveLen;
            double accel = Math.pow(t, 1.85);
            Location pos = ctx.flight().lerpLocation(state.pullBackPos, state.slamPos, accel);

            if (t < 0.90) {
                double localSafeY = ctx.flight().findGroundY(w, pos.getX(), pos.getY() + 3.0, pos.getZ()) + 2.0;
                if (pos.getY() < localSafeY) pos.setY(localSafeY);
            }

            ctx.moveMainWithPitch(pos, state.diveFlatDir, state.divePitchDeg, 0.16f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            // Vệt đất đá ép gió dọc đường lao chéo
            w.spawnParticle(Particle.BLOCK, pos, 6, 0.95, 0.75, 0.95, 0.16, rockData, true);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pos, 3, 0.65, 0.55, 0.65, 0.03, null, true);
            spawnDustForced(w, pos, execTick % 2 == 0 ? mainCol : secCol, 2.35f);

            if (execTick >= IMPACT_TICK && !state.impacted) {
                state.impacted = true;
                triggerEarthSlam(ctx, state.groundCenter, ctx.bombMult(), state.elem, false);
            }
            return;
        }

        // PHA 3: Dừng cắm chấn địa nhẹ tại tâm trước khi bật lên
        if (execTick <= HOLD_END_TICK) {
            int h = execTick - IMPACT_TICK;
            double settle = Math.sin((h / (double) Math.max(1, HOLD_END_TICK - IMPACT_TICK)) * Math.PI);
            Location hold = state.slamPos.clone().add(0, settle * 0.55, 0);
            float pitch = (float) (-26.0 + (h * 4.5));
            ctx.moveMainWithPitch(hold, state.diveFlatDir, pitch, 0.34f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);
            if (h % 2 == 0) {
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, state.groundCenter.clone().add(0, 0.6, 0),
                        5, 2.8, 0.4, 2.8, 0.05, null, true);
            }
            return;
        }

        // PHA 4: Đập cánh vút chéo thoát ly thẳng sang phía bờ đối diện của orbit
        int recLen = Math.max(1, FINISH_TICK - HOLD_END_TICK);
        double u = Math.min(1.0, (execTick - HOLD_END_TICK) / (double) recLen);
        double smooth = u * u * (3.0 - 2.0 * u);
        Location pos = ctx.flight().lerpLocation(state.slamPos, state.recoverPos, smooth);
        float pitch = (float) (28.0 - 22.0 * u);
        ctx.moveMainWithPitch(pos, state.diveFlatDir, pitch, 0.50f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), u < 0.45);

        if (execTick == HOLD_END_TICK + 1) {
            playRangeSound(w, pos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.85f, 0.78f, 76.0);
        }

        if (execTick >= FINISH_TICK) {
            state.finished = true;
            ACTIVE_CASTS.remove(ownerId, state);
            ctx.finishSkill();
        }
    }

    private CastState createCastState(DragonContext ctx, World w) {
        Location rawCenter = ctx.skillTargetCenter();
        double gY = ctx.flight().findGroundY(w, rawCenter.getX(), rawCenter.getY() + 3.0, rawCenter.getZ());
        Location groundCenter = new Location(w, rawCenter.getX(), gY, rawCenter.getZ(), 0f, 0f);

        Location rawStart = ctx.skillStagingPos();
        Location startPos = new Location(w, rawStart.getX(), rawStart.getY(), rawStart.getZ(), 0f, 0f);

        Vector awayRaw = startPos.toVector().subtract(groundCenter.toVector()).setY(0);
        Vector awayFlat = (awayRaw.lengthSquared() > 1e-2)
                ? awayRaw.normalize()
                : normalizeFlat(ctx.skillDir()).multiply(-1.0);
        Vector diveFlatDir = awayFlat.clone().multiply(-1.0);

        double maxY = w.getMaxHeight() - 6.0;
        Location pullBackPos = startPos.clone()
                .add(awayFlat.clone().multiply(PULLBACK_DIST))
                .add(0, PULLBACK_RISE, 0);
        pullBackPos.setY(Math.min(maxY, pullBackPos.getY()));

        Location slamPos = groundCenter.clone()
                .add(awayFlat.clone().multiply(SLAM_HEAD_OFFSET))
                .add(0, SLAM_HEIGHT, 0);

        double recX = groundCenter.getX() + diveFlatDir.getX() * RECOVER_OUT_DIST;
        double recZ = groundCenter.getZ() + diveFlatDir.getZ() * RECOVER_OUT_DIST;
        double recGround = ctx.flight().findGroundY(w, recX, gY + 6.0, recZ);
        double recY = Math.min(maxY, Math.max(startPos.getY(), recGround + 14.0));
        Location recoverPos = new Location(w, recX, recY, recZ, 0f, 0f);

        Vector diveVec = slamPos.toVector().subtract(pullBackPos.toVector());
        double horiz = Math.hypot(diveVec.getX(), diveVec.getZ());
        float divePitchDeg = (float) Math.max(-68.0, Math.min(-18.0,
                Math.toDegrees(Math.atan2(diveVec.getY(), Math.max(1e-4, horiz)))));

        return new CastState(w, ctx.elem(), groundCenter, startPos, pullBackPos, slamPos, recoverPos,
                diveFlatDir, divePitchDeg);
    }

    private void triggerEarthSlam(DragonContext ctx, Location center, double baseMult, DragonElement elem, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;

        // Âm thanh địa chấn trầm nặng
        double range = mini ? 38.0 : 85.0;
        playRangeSound(w, center, Sound.ENTITY_GENERIC_EXPLODE, mini ? 0.78f : 0.98f, mini ? 0.68f : 0.52f, range);
        playRangeSound(w, center, Sound.BLOCK_DEEPSLATE_BREAK, mini ? 0.85f : 1.0f, 0.55f, range);
        playRangeSound(w, center, Sound.BLOCK_ANVIL_LAND, mini ? 0.42f : 0.62f, 0.48f, range);
        if (!mini) {
            playRangeSound(w, center, Sound.ENTITY_RAVAGER_ROAR, 0.72f, 0.54f, range);
        }

        w.spawnParticle(mini ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER,
                center.clone().add(0, 0.7, 0), 1, 0, 0, 0, 0, null, true);

        // 3 lớp hiệu ứng đất đá crumble (thuần visual, không phá địa hình)
        spawnCraterRim(ctx, center, mini ? 6 : 12, mini ? 2.1 : 3.2, mini ? 26 : 40, mini);
        spawnFlyingRubble(ctx, center, mini ? 6 : 14, mini);
        spawnRadialFissures(ctx, center, elem, mini ? 4 : 6, mini ? 5.2 : 8.8);

        // 3 đợt sóng chấn động bám địa hình + đẩy văng & làm chậm
        spawnQuakeWaves(ctx, center, baseMult, elem, mini);
    }

    private void spawnQuakeWaves(DragonContext ctx, Location center, double baseMult, DragonElement elem, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;
        BlockData rock = getSafeGroundData(ctx, w, center, Material.DEEPSLATE);
        double[] radii = mini ? INDOOR_WAVE_RADII : OUTDOOR_WAVE_RADII;
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);

        ctx.trackTask(new BukkitRunnable() {
            int wave = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world()) || wave >= WAVE_MULTS.length) {
                    cancel();
                    return;
                }
                double r = radii[wave];
                int pts = (mini ? 16 : 22) + wave * 8;
                for (int i = 0; i < pts; i++) {
                    double a = (2.0 * Math.PI * i) / pts;
                    double rx = center.getX() + Math.cos(a) * r;
                    double rz = center.getZ() + Math.sin(a) * r;
                    double ry = ctx.flight().findGroundY(w, rx, center.getY() + 4.5, rz);
                    Location p = new Location(w, rx, ry + 0.35, rz);
                    BlockData localBlock = getSafeGroundData(ctx, w, p, Material.DEEPSLATE);
                    w.spawnParticle(Particle.BLOCK, p, wave == 0 ? 4 : 3, 0.28, 0.48, 0.28, 0.22, localBlock, true);
                    spawnDustForced(w, p, (i % 2 == 0) ? mainCol : secCol, (float) (2.1 - wave * 0.25));
                    if (i % 3 == 0) {
                        w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, p, 1, 0.25, 0.25, 0.25, 0.04, null, true);
                    }
                }

                if (wave == 1) {
                    spawnCraterRim(ctx, center, mini ? 4 : 10, mini ? 3.8 : 6.0, mini ? 18 : 26, true);
                    playRangeSound(w, center, Sound.BLOCK_DEEPSLATE_BREAK, mini ? 0.60f : 0.78f, 0.68f, mini ? 36.0 : 75.0);
                } else if (wave == 2) {
                    playRangeSound(w, center, Sound.BLOCK_GRAVEL_BREAK, mini ? 0.55f : 0.72f, 0.58f, mini ? 36.0 : 75.0);
                }

                ctx.vfx().spawnHeavyImpact(w, center, elem, (wave == 0 ? 1.55 : 0.90) * (mini ? 0.78 : 1.0), mini, false);
                List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center, r, baseMult * WAVE_MULTS[wave],
                        elem, false, null, 1, 1.0);

                if (wave == 0) {
                    double kbRadius = mini ? KNOCKBACK_RADIUS_INDOOR : KNOCKBACK_RADIUS_OUTDOOR;
                    applyQuakeKnockback(ctx, center, kbRadius, mini);
                    for (LivingEntity le : hit) {
                        if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
                        StatusEffectManager.applySlow(
                                le,
                                StatusEffectManager.EffectSource.debuff("summoner_dragon_earth", ctx.level(), ctx.owner()),
                                WAVE0_SLOW_TICKS, WAVE0_SLOW_PERCENT, 2
                        );
                    }
                } else if (wave == 1) {
                    // Dư chấn làm khựng & nảy nhẹ (tôn trọng đủ 3 lớp kháng CC)
                    for (LivingEntity le : hit) {
                        if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
                        double resistMult = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
                        if (resistMult <= 0.01) continue;
                        Vector away = le.getLocation().toVector().subtract(center.toVector()).setY(0);
                        if (away.lengthSquared() > 1e-4) away.normalize().multiply(0.35 * resistMult);
                        Vector cur = le.getVelocity();
                        double damp = 1.0 - 0.5 * resistMult;
                        le.setVelocity(new Vector(cur.getX() * damp + away.getX(),
                                Math.max(cur.getY(), 0.24 * resistMult),
                                cur.getZ() * damp + away.getZ()));
                    }
                }
                w.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.4, 0), wave == 0 ? 18 : 10,
                        r * 0.45, 0.35, r * 0.45, 0.18, rock, true);
                wave++;
            }
        }.runTaskTimer(ctx.plugin(), 0L, WAVE_INTERVAL_TICKS));
    }

    private void applyQuakeKnockback(DragonContext ctx, Location center, double radius, boolean mini) {
        double baseHoriz = mini ? WAVE0_KB_HORIZ_IN : WAVE0_KB_HORIZ_OUT;
        double baseVert = mini ? WAVE0_KB_VERT_IN : WAVE0_KB_VERT_OUT;
        for (LivingEntity le : ctx.combat().getNearbyEnemies(ctx.owner(), center, radius)) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
            double resistMult = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resistMult <= 0.01) continue;

            Vector away = le.getLocation().toVector().subtract(center.toVector()).setY(0);
            double dist = away.length();
            if (dist < 1e-3) {
                double a = ctx.rng().nextDouble() * Math.PI * 2.0;
                away = new Vector(Math.cos(a), 0, Math.sin(a));
                dist = 0.0;
            } else {
                away.multiply(1.0 / dist);
            }

            double falloff = 1.0 - 0.35 * Math.min(1.0, dist / radius);
            double horiz = baseHoriz * falloff * resistMult;
            double vert = baseVert * (0.85 + 0.15 * falloff) * resistMult;

            Vector cur = le.getVelocity();
            double keep = 1.0 - resistMult;
            le.setVelocity(new Vector(
                    cur.getX() * keep + away.getX() * horiz,
                    Math.max(cur.getY(), vert),
                    cur.getZ() * keep + away.getZ() * horiz
            ));
        }
    }

    /** Lớp 1: Vòng mảng đất đá trồi nghiêng tỏa quanh tâm hố va chạm rồi sụt dần xuống đất. */
    private void spawnCraterRim(DragonContext ctx, Location center, int count, double baseRadius,
                                int lifeTicks, boolean smallWave) {
        World w = center.getWorld();
        if (w == null) return;

        final List<BlockDisplay> slabs = new ArrayList<>(count);
        final double[] groundYs = new double[count];
        final double[] xs = new double[count];
        final double[] zs = new double[count];
        final float[] yaws = new float[count];
        final float[] tilts = new float[count];
        final float[] widths = new float[count];
        final float[] heights = new float[count];
        final float[] depths = new float[count];

        double offsetAng = ctx.rng().nextDouble() * Math.PI * 2.0;
        for (int i = 0; i < count; i++) {
            double ang = offsetAng + (Math.PI * 2.0 * i) / count + (ctx.rng().nextDouble() - 0.5) * 0.22;
            double r = baseRadius + (ctx.rng().nextDouble() - 0.5) * (smallWave ? 0.6 : 1.1);
            double x = center.getX() + Math.cos(ang) * r;
            double z = center.getZ() + Math.sin(ang) * r;
            double gy = ctx.flight().findGroundY(w, x, center.getY() + 4.5, z);
            Location spawn = new Location(w, x, gy - 0.45, z, 0f, 0f);

            BlockData mat = getSafeGroundData(ctx, w, spawn, Material.DEEPSLATE);
            float wd = (smallWave ? 0.95f : 1.55f) + ctx.rng().nextFloat() * 0.40f;
            float ht = (smallWave ? 0.36f : 0.55f) + ctx.rng().nextFloat() * 0.18f;
            float dp = (smallWave ? 0.90f : 1.40f) + ctx.rng().nextFloat() * 0.35f;
            float yaw = (float) Math.atan2(Math.cos(ang), Math.sin(ang));
            // Xoay âm quanh trục local X -> mép ngoài (+Z) hất lên cao, mép trong cắm vào hố
            float tilt = -(float) Math.toRadians((smallWave ? 24.0 : 38.0) + ctx.rng().nextDouble() * 20.0);

            xs[i] = x;
            zs[i] = z;
            groundYs[i] = gy;
            yaws[i] = yaw;
            tilts[i] = tilt;
            widths[i] = wd;
            heights[i] = ht;
            depths[i] = dp;

            BlockDisplay bd = spawnCleanDisplay(ctx, w, spawn, mat);
            applyBoxTransform(bd, wd, ht, dp, yaw, tilt, 0f, 0.05f);
            slabs.add(bd);
        }

        ctx.trackTask(new BukkitRunnable() {
            int age = 0;

            private void cleanupAll() {
                for (BlockDisplay bd : slabs) {
                    if (bd != null && bd.isValid()) bd.remove();
                }
                slabs.clear();
            }

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world()) || age > lifeTicks) {
                    cleanupAll();
                    cancel();
                    return;
                }
                double rise;
                float scaleFrac;
                if (age <= 4) {
                    double p = age / 4.0;
                    rise = 1.0 - Math.pow(1.0 - p, 2.0);
                    scaleFrac = (float) (0.25 + 0.75 * rise);
                } else if (age <= lifeTicks - 12) {
                    rise = 1.0 + 0.04 * Math.sin(age * 0.9);
                    scaleFrac = 1.0f;
                } else {
                    double cp = Math.min(1.0, (age - (lifeTicks - 12)) / 12.0);
                    rise = 1.0 - cp * 1.15;
                    scaleFrac = (float) Math.max(0.05, 1.0 - cp * 0.90);
                }

                double maxLift = smallWave ? 0.42 : 0.78;
                for (int i = 0; i < slabs.size(); i++) {
                    BlockDisplay bd = slabs.get(i);
                    if (bd == null || !bd.isValid()) continue;
                    double y = groundYs[i] - 0.35 + maxLift * rise;
                    bd.teleport(new Location(w, xs[i], y, zs[i], 0f, 0f));
                    bd.setRotation(0f, 0f);
                    applyBoxTransform(bd, widths[i], heights[i], depths[i], yaws[i], tilts[i], 0f, scaleFrac);
                }
                age += 2;
                if (age > lifeTicks) {
                    cleanupAll();
                    cancel();
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 2L));
    }

    /** Lớp 2: Đá vụn văng lên cao theo trọng lực, nảy 1 lần trên mặt đất thật rồi vỡ vụn. */
    private void spawnFlyingRubble(DragonContext ctx, Location center, int count, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;
        Material[] palette = {Material.DEEPSLATE, Material.COBBLESTONE, Material.COARSE_DIRT, Material.BASALT};
        BlockData groundData = getSafeGroundData(ctx, w, center, Material.DEEPSLATE);

        final List<RubblePiece> pieces = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double ang = ctx.rng().nextDouble() * Math.PI * 2.0;
            double spawnR = (mini ? 0.6 : 1.1) + ctx.rng().nextDouble() * 1.2;
            Location start = new Location(w,
                    center.getX() + Math.cos(ang) * spawnR,
                    center.getY() + 0.5,
                    center.getZ() + Math.sin(ang) * spawnR, 0f, 0f);
            BlockData mat = (i % 2 == 0) ? groundData : palette[ctx.rng().nextInt(palette.length)].createBlockData();

            float size = (mini ? 0.28f : 0.38f) + ctx.rng().nextFloat() * (mini ? 0.22f : 0.34f);
            double horizSpd = (mini ? 0.22 : 0.30) + ctx.rng().nextDouble() * (mini ? 0.28 : 0.42);
            double vertSpd = (mini ? 0.38 : 0.50) + ctx.rng().nextDouble() * (mini ? 0.26 : 0.38);
            Vector vel = new Vector(Math.cos(ang) * horizSpd, vertSpd, Math.sin(ang) * horizSpd);

            BlockDisplay bd = spawnCleanDisplay(ctx, w, start, mat);
            applyBoxTransform(bd, size, size * 0.9f, size * 1.1f, 0f, 0f, 0f, 1.0f);
            pieces.add(new RubblePiece(bd, start, vel, size,
                    ctx.rng().nextFloat() * 6.28f, ctx.rng().nextFloat() * 6.28f, ctx.rng().nextFloat() * 6.28f,
                    (ctx.rng().nextFloat() - 0.5f) * 0.45f, (ctx.rng().nextFloat() - 0.5f) * 0.45f));
        }

        final int maxLife = mini ? 24 : 36;
        ctx.trackTask(new BukkitRunnable() {
            int age = 0;

            private void cleanupAll() {
                for (RubblePiece rp : pieces) {
                    if (rp.bd != null && rp.bd.isValid()) {
                        w.spawnParticle(Particle.BLOCK, rp.pos, 4, 0.15, 0.15, 0.15, 0.08,
                                rp.bd.getBlock(), true);
                        rp.bd.remove();
                    }
                }
                pieces.clear();
            }

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world()) || age >= maxLife) {
                    cleanupAll();
                    cancel();
                    return;
                }
                age++;
                for (RubblePiece rp : pieces) {
                    if (rp.bd == null || !rp.bd.isValid()) continue;
                    rp.vel.setY(rp.vel.getY() - 0.085);
                    rp.pos.add(rp.vel);

                    double gy = ctx.flight().findGroundY(w, rp.pos.getX(), rp.pos.getY() + 1.5, rp.pos.getZ());
                    double floorY = gy + rp.baseSize * 0.35;
                    if (rp.pos.getY() <= floorY && rp.vel.getY() < 0) {
                        rp.pos.setY(floorY);
                        if (!rp.bounced) {
                            rp.bounced = true;
                            rp.vel.setY(-rp.vel.getY() * 0.36);
                            rp.vel.setX(rp.vel.getX() * 0.55);
                            rp.vel.setZ(rp.vel.getZ() * 0.55);
                            w.spawnParticle(Particle.BLOCK, rp.pos, 4, 0.16, 0.1, 0.16, 0.10,
                                    rp.bd.getBlock(), true);
                        } else {
                            rp.vel.zero();
                            rp.settledAge++;
                        }
                    }

                    if (!rp.bounced) {
                        rp.rx += rp.spinX;
                        rp.ry += rp.spinY;
                        if (age % 2 == 0) {
                            w.spawnParticle(Particle.BLOCK, rp.pos, 1, 0.08, 0.08, 0.08, 0.04,
                                    rp.bd.getBlock(), true);
                        }
                    } else if (rp.vel.lengthSquared() > 0.005) {
                        rp.rx += rp.spinX * 0.4f;
                    } else {
                        rp.settledAge++;
                    }

                    float shrink = 1.0f;
                    if (age > maxLife - 8) {
                        shrink = Math.max(0.05f, (maxLife - age) / 8.0f);
                    } else if (rp.settledAge > 5) {
                        shrink = Math.max(0.05f, 1.0f - (rp.settledAge - 5) / 8.0f);
                    }

                    rp.bd.teleport(new Location(w, rp.pos.getX(), rp.pos.getY(), rp.pos.getZ(), 0f, 0f));
                    rp.bd.setRotation(0f, 0f);
                    applyBoxTransform(rp.bd, rp.baseSize, rp.baseSize * 0.9f, rp.baseSize * 1.1f,
                            rp.ry, rp.rx, rp.rz, shrink);
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }

    /** Lớp 3: Các vết nứt đất tỏa tia từ tâm kèm khói bụi sập xuống. */
    private void spawnRadialFissures(DragonContext ctx, Location center, DragonElement elem,
                                     int rayCount, double maxLen) {
        World w = center.getWorld();
        if (w == null) return;
        double baseAng = ctx.rng().nextDouble() * Math.PI * 2.0;
        double[] angles = new double[rayCount];
        double[] jitters = new double[rayCount];
        for (int i = 0; i < rayCount; i++) {
            angles[i] = baseAng + (Math.PI * 2.0 * i) / rayCount + (ctx.rng().nextDouble() - 0.5) * 0.35;
            jitters[i] = (ctx.rng().nextDouble() - 0.5) * 1.4;
        }
        Color mainCol = DragonConfig.primaryColor(elem);

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world()) || t > 14) {
                    cancel();
                    return;
                }
                double reach = Math.min(1.0, (t + 2) / 6.0) * maxLen;
                for (int i = 0; i < rayCount; i++) {
                    double a = angles[i];
                    Vector dir = new Vector(Math.cos(a), 0, Math.sin(a));
                    Vector side = new Vector(-dir.getZ(), 0, dir.getX());
                    for (double d = 1.2; d <= reach; d += 1.35) {
                        double zig = Math.sin(d * 1.4 + jitters[i]) * 0.42;
                        double x = center.getX() + dir.getX() * d + side.getX() * zig;
                        double z = center.getZ() + dir.getZ() * d + side.getZ() * zig;
                        double y = ctx.flight().findGroundY(w, x, center.getY() + 4.5, z) + 0.22;
                        Location pt = new Location(w, x, y, z);
                        BlockData localBlock = getSafeGroundData(ctx, w, pt, Material.DEEPSLATE);
                        spawnDustForced(w, pt, EARTH_BROWN, 1.55f);
                        if (t <= 6) {
                            w.spawnParticle(Particle.BLOCK, pt, 1, 0.12, 0.25, 0.12, 0.10, localBlock, true);
                        }
                        if (((int) d + t) % 3 == 0) {
                            spawnDustForced(w, pt, mainCol, 1.3f);
                        }
                    }
                }
                t += 2;
            }
        }.runTaskTimer(ctx.plugin(), 0L, 2L));
    }

    private void renderDiveTelegraph(DragonContext ctx, World w, Location dragonPos, Location center, DragonElement elem) {
        Color mainCol = DragonConfig.primaryColor(elem);
        // Đường chéo báo hướng lao thẳng từ vị trí lùi lấy đà tới tâm chấn
        for (int i = 1; i <= 9; i++) {
            Location pt = ctx.flight().lerpLocation(dragonPos, center, i / 10.0);
            spawnDustForced(w, pt, (i % 2 == 0) ? EARTH_AMBER : mainCol, 1.45f);
        }
        // Vòng tròn cảnh báo tại tâm đập + viền sóng đẩy văng
        int pts = 16;
        for (int i = 0; i < pts; i++) {
            double a = (Math.PI * 2.0 * i) / pts;
            double x = center.getX() + Math.cos(a) * OUTDOOR_WAVE_RADII[0];
            double z = center.getZ() + Math.sin(a) * OUTDOOR_WAVE_RADII[0];
            double y = ctx.flight().findGroundY(w, x, center.getY() + 4.5, z) + 0.28;
            spawnDustForced(w, new Location(w, x, y, z), (i % 2 == 0) ? mainCol : EARTH_BROWN, 1.55f);
        }
    }

    private BlockDisplay spawnCleanDisplay(DragonContext ctx, World w, Location loc, BlockData data) {
        Location clean = new Location(w, loc.getX(), loc.getY(), loc.getZ(), 0f, 0f);
        BlockDisplay bd = w.spawn(clean, BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setRotation(0f, 0f);
            d.setBillboard(Display.Billboard.FIXED);
            d.setPersistent(false);
            d.setTeleportDuration(1);
            d.setShadowRadius(0.0f);
            d.setShadowStrength(0.0f);
            d.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(ctx.plugin(), ctx.owner().getUniqueId().toString()));
        });
        ctx.trackTempEntity(bd);
        return bd;
    }

    private static void applyBoxTransform(BlockDisplay bd, float sx, float sy, float sz,
                                          float yawRad, float pitchRad, float rollRad, float scaleFrac) {
        float fx = Math.max(0.02f, sx * scaleFrac);
        float fy = Math.max(0.02f, sy * scaleFrac);
        float fz = Math.max(0.02f, sz * scaleFrac);
        Quaternionf rot = new Quaternionf().rotateY(yawRad).rotateX(pitchRad).rotateZ(rollRad);
        Vector3f trans = rot.transform(new Vector3f(-fx * 0.5f, -fy * 0.5f, -fz * 0.5f));
        bd.setInterpolationDelay(0);
        bd.setInterpolationDuration(1);
        bd.setTransformation(new Transformation(trans, rot, new Vector3f(fx, fy, fz), new Quaternionf()));
    }

    private BlockData getSafeGroundData(DragonContext ctx, World w, Location loc, Material fallback) {
        BlockData data = ctx.vfx().getGroundBlockData(w, loc, fallback);
        if (data == null || data.getMaterial().isAir() || data.getMaterial().name().contains("WATER")
                || data.getMaterial().name().contains("LAVA")) {
            return fallback.createBlockData();
        }
        return data;
    }

    private void spawnDustForced(World w, Location loc, Color col, float size) {
        w.spawnParticle(Particle.DUST, loc, 1, 0.08, 0.08, 0.08, 0.0,
                new Particle.DustOptions(col, size), true);
    }

    private static Vector normalizeFlat(Vector v) {
        Vector flat = (v != null) ? v.clone().setY(0) : new Vector(0, 0, 1);
        return flat.lengthSquared() > 1e-4 ? flat.normalize() : new Vector(0, 0, 1);
    }

    private void startCleanupWatcher(DragonContext ctx, UUID ownerId, CastState state) {
        ctx.trackTask(new BukkitRunnable() {
            @Override
            public void run() {
                if (state.finished) {
                    cancel();
                    return;
                }
                state.missedTicks++;
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || state.missedTicks >= 4) {
                    state.finished = true;
                    ACTIVE_CASTS.remove(ownerId, state);
                    cancel();
                }
            }
        }.runTaskTimer(ctx.plugin(), 1L, 1L));
    }

    private void playRangeSound(World w, Location sourceLoc, Sound sound, float baseVol, float pitch, double maxRange) {
        for (Player p : w.getPlayers()) {
            double dist = p.getLocation().distance(sourceLoc);
            if (dist > maxRange) continue;
            float falloff = (float) Math.max(0.30, 1.0 - (dist / maxRange) * 0.65);
            float gain = Math.min(1.0f, baseVol * falloff);
            p.playSound(p.getLocation(), sound, SoundCategory.MASTER, gain, pitch);
        }
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        World w = ctx.world();
        if (w == null) return;
        Location raw = ctx.skillTargetCenter();
        double gy = ctx.flight().findGroundY(w, raw.getX(), raw.getY() + 2.5, raw.getZ());
        Location center = new Location(w, raw.getX(), gy, raw.getZ(), 0f, 0f);
        triggerEarthSlam(ctx, center, ctx.bombMult() * ctx.indoorSwarmMult(), ctx.elem(), true);
    }

    @Override public boolean supportsIndoorSingle() { return true; }

    @Override
    public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        World w = ctx.world();
        if (w == null) return;
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * countScale;
        Location raw = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 3.0, 0, (ctx.rng().nextDouble() - 0.5) * 3.0);
        double gy = ctx.flight().findGroundY(w, raw.getX(), ctx.skillTargetCenter().getY() + 2.5, raw.getZ());
        Location center = new Location(w, raw.getX(), gy, raw.getZ(), 0f, 0f);
        triggerEarthSlam(ctx, center, scaled, elem, true);
    }
}