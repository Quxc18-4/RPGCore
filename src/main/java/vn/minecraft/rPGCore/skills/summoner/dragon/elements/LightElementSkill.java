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
import org.bukkit.potion.PotionEffectType;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class LightElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int CHARGE_END_TICK = 18;      // 0.0 -> 0.90s: hạ thấp sát rìa orbit, ngoái trái tụ sét
    private static final int SWEEP_END_TICK = 52;       // 0.90 -> 2.60s: quét full orbit -60° -> +60°
    private static final int FINISH_TICK = 64;          // 2.60 -> 3.20s: nổ dây chuyền 2 dải mid/far rồi về orbit

    // Bố cục đứng ngay viền DragonConfig.ORBIT_RADIUS, tia cắt trọn đường tròn
    private static final double DRAGON_HOVER_HEIGHT = 2.8;
    private static final double MOUTH_FORWARD_OFFSET = 3.8;
    private static final double MOUTH_Y_OFFSET = 0.0;
    private static final double SWEEP_HALF_ANGLE_RAD = Math.toRadians(60.0);
    private static final int SCORCH_NODE_COUNT = 10;

    // Kích thước chùm tia (chuẩn King Ghidorah, vỏ ngoài > 2 block)
    private static final float CORE_THICKNESS = 1.05f;
    private static final float SHELL_THICKNESS = 2.05f;
    private static final float MINI_CORE_THICKNESS = 0.52f;
    private static final float MINI_SHELL_THICKNESS = 1.05f;

    // Cân bằng sát thương (trần đơn mục tiêu = 1.00 + 0.65 = 1.65x bombMult)
    private static final double SWEEP_DAMAGE_MULT = 1.00;
    private static final double SWEEP_SAMPLE_RADIUS = 3.2;
    private static final double ERUPTION_DAMAGE_MULT = 0.65;
    private static final double ERUPTION_RADIUS = 3.6;
    private static final int GLOW_DURATION_TICKS = 80; // 4s đánh dấu mục tiêu trúng tia

    private static final Color GOLD_BRIGHT = Color.fromRGB(255, 232, 90);
    private static final Color GOLD_DEEP = Color.fromRGB(255, 180, 35);

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location groundCenter;
        final Vector baseFlatDir;
        final double orbitRadius;
        final List<Location> scorchNodes = new ArrayList<>(SCORCH_NODE_COUNT);
        final List<Location> farScorchNodes = new ArrayList<>(SCORCH_NODE_COUNT);
        final Map<UUID, Integer> sweepHits = new HashMap<>();
        final Map<UUID, Integer> eruptionHits = new HashMap<>();
        final Set<UUID> sweepMarked = new HashSet<>();

        BlockDisplay coreBeam;
        BlockDisplay shellBeam;
        final Quaternionf prevCoreRot = new Quaternionf(0f, 0f, 0f, 0f);
        final Quaternionf prevShellRot = new Quaternionf(0f, 0f, 0f, 0f);
        int nextEruptIdx = 0;
        boolean beamClosed = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location groundCenter, Vector baseFlatDir, double orbitRadius) {
            this.world = world;
            this.elem = elem;
            this.groundCenter = groundCenter;
            this.baseFlatDir = baseFlatDir;
            this.orbitRadius = orbitRadius;
        }

        void removeBeams() {
            if (coreBeam != null && coreBeam.isValid()) coreBeam.remove();
            if (shellBeam != null && shellBeam.isValid()) shellBeam.remove();
            coreBeam = null;
            shellBeam = null;
        }
    }

    @Override public ElemKind kind() { return ElemKind.LIGHT; }
    @Override public String displayName() { return "Thánh Quang Phán Quyết"; }
    @Override public double telegraphRadius() { return DragonConfig.ORBIT_RADIUS; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        Vector flatDir = normalizeFlat(dir);
        Location p = g.clone().subtract(flatDir.clone().multiply(DragonConfig.ORBIT_RADIUS));
        double localGround = ctx.flight().findGroundY(g.getWorld(), p.getX(), g.getY() + 6.0, p.getZ());
        double targetY = Math.max(g.getY() + DRAGON_HOVER_HEIGHT, localGround + 2.0);
        return new Location(g.getWorld(), p.getX(), Math.min(maxY, targetY), p.getZ(), 0f, 0f);
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) {
        return normalizeFlat(ctx.skillDir());
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        World w = ctx.world();
        if (w == null) { ctx.finishSkill(); return; }
        UUID ownerId = ctx.owner().getUniqueId();

        if (execTick == 1) {
            CastState prev = ACTIVE_CASTS.remove(ownerId);
            if (prev != null) {
                prev.finished = true;
                prev.removeBeams();
            }
            Location rawCenter = ctx.skillTargetCenter();
            double gY = ctx.flight().findGroundY(w, rawCenter.getX(), rawCenter.getY() + 2.5, rawCenter.getZ());
            Location center = new Location(w, rawCenter.getX(), gY, rawCenter.getZ(), 0f, 0f);
            Vector baseDir = normalizeFlat(ctx.skillDir());

            CastState created = new CastState(w, ctx.elem(), center, baseDir, DragonConfig.ORBIT_RADIUS);
            ACTIVE_CASTS.put(ownerId, created);
            startCleanupWatcher(ctx, ownerId, created);

            playRangeSound(w, ctx.skillStagingPos(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.78f, 1.15f, 80.0);
            playRangeSound(w, ctx.skillStagingPos(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.85f, 0.90f, 80.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        Location hover = ctx.skillStagingPos().clone().add(0, Math.sin(execTick * 0.24) * 0.22, 0);
        Color mainCol = DragonConfig.primaryColor(state.elem);

        // PHA 1: Hạ thấp ngoái đầu sang trái, tụ sét vàng quanh cổ/miệng + vẽ vùng quét báo hiệu
        if (execTick <= CHARGE_END_TICK) {
            double p = execTick / (double) CHARGE_END_TICK;
            double ease = p * p * (3.0 - 2.0 * p);
            double aimAngle = -SWEEP_HALF_ANGLE_RAD * ease;
            Vector aimFlat = rotateFlatY(state.baseFlatDir, aimAngle);
            Location mouth = hover.clone().add(aimFlat.clone().multiply(MOUTH_FORWARD_OFFSET)).add(0, MOUTH_Y_OFFSET, 0);

            float pitch = (float) (-14.0 - 5.0 * ease);
            ctx.moveMainWithPitch(hover, aimFlat, pitch, 0.28f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick >= 10);

            // Hạt điện tụ về họng rồng
            int chargeCount = 4 + (int) (p * 10);
            for (int i = 0; i < chargeCount; i++) {
                double spread = (1.6 - 1.1 * p);
                Location sparkPos = mouth.clone().add(
                        (ctx.rng().nextDouble() - 0.5) * spread * 2.0,
                        (ctx.rng().nextDouble() - 0.5) * spread * 1.4,
                        (ctx.rng().nextDouble() - 0.5) * spread * 2.0);
                w.spawnParticle(Particle.ELECTRIC_SPARK, sparkPos, 1, 0, 0, 0, 0.05, null, true);
                if (i % 2 == 0) {
                    spawnDust(w, sparkPos, (i % 4 == 0) ? GOLD_BRIGHT : mainCol, (float) (1.2 + 0.9 * p));
                }
            }
            if (execTick % 2 == 0) {
                w.spawnParticle(Particle.END_ROD, mouth, 2, 0.22, 0.22, 0.22, 0.04, null, true);
                renderSweepTelegraph(ctx, w, hover, state.groundCenter, state.baseFlatDir, state.orbitRadius, mainCol);
            }
            if (execTick == 12) {
                playRangeSound(w, mouth, Sound.BLOCK_BEACON_ACTIVATE, 0.85f, 1.35f, 80.0);
            }
            return;
        }

        // PHA 2: Gravity Beam quét liên tục từ -60° sang +60° across floor
        if (execTick <= SWEEP_END_TICK) {
            int sweepStep = execTick - CHARGE_END_TICK;
            int sweepLen = Math.max(1, SWEEP_END_TICK - CHARGE_END_TICK);
            double u = Math.min(1.0, sweepStep / (double) sweepLen);
            // Ease nhẹ ở đầu/cuối để chùm tia có trọng lượng của quái thú khổng lồ
            double sweepFrac = 0.78 * u + 0.22 * (u * u * (3.0 - 2.0 * u));
            double angle = -SWEEP_HALF_ANGLE_RAD + (SWEEP_HALF_ANGLE_RAD * 2.0) * sweepFrac;
            Vector sweepFlat = rotateFlatY(state.baseFlatDir, angle);
            Location mouth = hover.clone().add(sweepFlat.clone().multiply(MOUTH_FORWARD_OFFSET)).add(0, MOUTH_Y_OFFSET, 0);

            double rimDist = intersectOrbitRimDistance(mouth, sweepFlat, state.groundCenter, state.orbitRadius);
            double endX = mouth.getX() + sweepFlat.getX() * rimDist;
            double endZ = mouth.getZ() + sweepFlat.getZ() * rimDist;
            double endY = ctx.flight().findGroundY(w, endX, state.groundCenter.getY() + 8.0, endZ);
            Location beamTarget = new Location(w, endX, endY + 0.60, endZ, 0f, 0f);

            Vector raw = beamTarget.toVector().subtract(mouth.toVector());
            double fullLen = Math.max(3.0, raw.length());
            Vector beamDir = raw.clone().multiply(1.0 / fullLen);

            double horiz = Math.hypot(beamDir.getX(), beamDir.getZ());
            float pitch = (float) Math.max(-35.0, Math.min(15.0, Math.toDegrees(Math.atan2(beamDir.getY(), Math.max(1e-4, horiz)))));
            ctx.moveMainWithPitch(hover, sweepFlat, pitch, 0.22f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            // Phóng dài nhanh ở 3 tick đầu, thu mỏng ở 2 tick cuối
            double lenScale = (sweepStep <= 3) ? (0.30 + 0.70 * (sweepStep / 3.0)) : 1.0;
            float pulse = (sweepStep <= 3)
                    ? 1.25f
                    : (sweepStep >= sweepLen - 1) ? 0.35f : (1.0f + 0.08f * (float) Math.sin(execTick * 1.4));
            float drawLen = (float) (fullLen * lenScale);

            if (sweepStep == 1) {
                state.coreBeam = spawnBeamSegment(ctx, w, mouth, Material.WHITE_CONCRETE,
                        beamDir, drawLen, CORE_THICKNESS * pulse, execTick * 0.45f, state.prevCoreRot);
                state.shellBeam = spawnBeamSegment(ctx, w, mouth, Material.YELLOW_STAINED_GLASS,
                        beamDir, drawLen, SHELL_THICKNESS * pulse, -execTick * 0.68f, state.prevShellRot);
                playRangeSound(w, mouth, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.85f, 1.35f, 85.0);
                playRangeSound(w, mouth, Sound.ENTITY_GUARDIAN_ATTACK, 0.90f, 0.65f, 85.0);
                playRangeSound(w, mouth, Sound.ENTITY_GENERIC_EXPLODE, 0.72f, 1.15f, 80.0);
            } else {
                if (state.coreBeam != null && state.coreBeam.isValid()) {
                    updateBeamSegment(state.coreBeam, mouth, beamDir, drawLen,
                            CORE_THICKNESS * pulse, execTick * 0.45f, state.prevCoreRot);
                }
                if (state.shellBeam != null && state.shellBeam.isValid()) {
                    updateBeamSegment(state.shellBeam, mouth, beamDir, drawLen,
                            SHELL_THICKNESS * pulse, -execTick * 0.68f, state.prevShellRot);
                }
            }

            // Chớp năng lượng tại miệng rồng để đầu tia nối liền khối
            w.spawnParticle(Particle.END_ROD, mouth, 4, 0.45, 0.45, 0.45, 0.08, null, true);
            w.spawnParticle(Particle.ELECTRIC_SPARK, mouth, 5, 0.7, 0.6, 0.7, 0.14, null, true);
            spawnDust(w, mouth, GOLD_BRIGHT, 3.0f);

            // Vòng sét vàng xoắn quanh vỏ tia dày + nổ cày đất rộng hơn
            renderBeamLightning(ctx, w, mouth, beamDir, drawLen, mainCol, execTick, false);
            BlockData debris = ctx.vfx().getGroundBlockData(w, beamTarget, Material.GOLD_BLOCK);
            w.spawnParticle(Particle.EXPLOSION, beamTarget, 1, 0.35, 0.2, 0.35, 0, null, true);
            w.spawnParticle(Particle.BLOCK, beamTarget, 10, 0.85, 0.45, 0.85, 0.25, debris, true);
            w.spawnParticle(Particle.ELECTRIC_SPARK, beamTarget, 12, 1.0, 0.65, 1.0, 0.28, null, true);
            w.spawnParticle(Particle.FLAME, beamTarget, 6, 0.75, 0.35, 0.75, 0.08, null, true);

            if (sweepStep % 7 == 0) {
                playRangeSound(w, beamTarget, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.68f, 1.20f, 78.0);
                playRangeSound(w, mouth, Sound.ENTITY_GUARDIAN_ATTACK, 0.72f, 0.72f, 78.0);
            }

            // Lưu 2 dải nút cháy (mid 54% + far 88% chiều dài tia) để nổ phủ kín vòng orbit
            double nodeTargetFrac = state.scorchNodes.size() / (double) Math.max(1, SCORCH_NODE_COUNT - 1);
            if (state.scorchNodes.size() < SCORCH_NODE_COUNT && sweepFrac >= nodeTargetFrac - 0.02) {
                double midDist = rimDist * 0.54;
                double mx = mouth.getX() + sweepFlat.getX() * midDist;
                double mz = mouth.getZ() + sweepFlat.getZ() * midDist;
                double my = ctx.flight().findGroundY(w, mx, state.groundCenter.getY() + 8.0, mz);
                state.scorchNodes.add(new Location(w, mx, my, mz));

                double farDist = rimDist * 0.88;
                double fx = mouth.getX() + sweepFlat.getX() * farDist;
                double fz = mouth.getZ() + sweepFlat.getZ() * farDist;
                double fy = ctx.flight().findGroundY(w, fx, state.groundCenter.getY() + 8.0, fz);
                state.farScorchNodes.add(new Location(w, fx, fy, fz));
            }

            // Sát thương quét tia xuyên trọn chiều dài tới tận viền orbit (dùng chung sweepHits maxHits=1)
            for (double d = 2.0; d <= drawLen; d += 3.5) {
                Location sample = mouth.clone().add(beamDir.clone().multiply(d));
                double groundY = ctx.flight().findGroundY(w, sample.getX(), state.groundCenter.getY() + 8.0, sample.getZ());
                sample.setY(Math.max(sample.getY(), groundY + 0.8));
                List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, sample, SWEEP_SAMPLE_RADIUS,
                        ctx.bombMult() * SWEEP_DAMAGE_MULT, state.elem, false,
                        state.sweepHits, 1, 1.0);
                applyLightMarkAndFlinch(ctx, state, hit, sweepFlat);
            }
            if (lenScale >= 0.95) {
                List<LivingEntity> tipHit = ctx.combat().dealElementalAoE(ctx, beamTarget, SWEEP_SAMPLE_RADIUS,
                        ctx.bombMult() * SWEEP_DAMAGE_MULT, state.elem, false,
                        state.sweepHits, 1, 1.0);
                applyLightMarkAndFlinch(ctx, state, tipHit, sweepFlat);
            }

            renderScorchTrail(w, state.scorchNodes, state.farScorchNodes, state.nextEruptIdx, mainCol, execTick);
            return;
        }

        // PHA 3: Tắt tia chính, kích nổ dây chuyền đồng thời 2 dải nút mid & far (cùng khóa eruptionHits maxHits=1)
        if (!state.beamClosed) {
            state.beamClosed = true;
            state.removeBeams();
        }
        ctx.moveMainWithPitch(hover, state.baseFlatDir, -10.0f, 0.30f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), false);

        if (state.nextEruptIdx < state.scorchNodes.size()) {
            boolean playSfx = state.nextEruptIdx % 2 == 0;
            detonateScorchNode(ctx, state, state.scorchNodes.get(state.nextEruptIdx), false, playSfx);
            if (state.nextEruptIdx < state.farScorchNodes.size()) {
                detonateScorchNode(ctx, state, state.farScorchNodes.get(state.nextEruptIdx), false, false);
            }
            state.nextEruptIdx++;
        }
        renderScorchTrail(w, state.scorchNodes, state.farScorchNodes, state.nextEruptIdx, mainCol, execTick);

        if (execTick >= FINISH_TICK) {
            state.finished = true;
            state.removeBeams();
            ACTIVE_CASTS.remove(ownerId, state);
            ctx.finishSkill();
        }
    }

    private void detonateScorchNode(DragonContext ctx, CastState state, Location node, boolean mini, boolean playSfx) {
        World w = state.world;
        Color mainCol = DragonConfig.primaryColor(state.elem);
        double pillarTop = node.getY() + (mini ? 5.2 : 9.0);
        ctx.vfx().spawnVerticalPillar(w, node, pillarTop, mainCol, mini ? 1.35f : 2.1f, mini ? 10 : 14, state.elem);
        w.spawnParticle(Particle.TOTEM_OF_UNDYING, node.clone().add(0, 0.9, 0), mini ? 6 : 12, 0.55, 0.9, 0.55, 0.22, null, true);
        w.spawnParticle(Particle.ELECTRIC_SPARK, node.clone().add(0, 0.6, 0), mini ? 6 : 10, 0.7, 0.8, 0.7, 0.20, null, true);
        w.spawnParticle(mini ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER, node.clone().add(0, 0.5, 0), 1, 0, 0, 0, 0, null, true);

        if (playSfx) {
            playRangeSound(w, node, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, mini ? 0.55f : 0.78f, mini ? 1.45f : 1.10f, mini ? 36.0 : 80.0);
        }

        double dmgMult = mini
                ? (ctx.bombMult() * ctx.indoorSwarmMult() * 0.50)
                : (ctx.bombMult() * ERUPTION_DAMAGE_MULT);
        double radius = mini ? 2.8 : ERUPTION_RADIUS;
        ctx.combat().dealElementalAoE(ctx, node, radius, dmgMult, state.elem, false, state.eruptionHits, 1, 1.0);
    }

    private void applyLightMarkAndFlinch(DragonContext ctx, CastState state, List<LivingEntity> hit, Vector sweepFlat) {
        Vector shove = sweepFlat.clone().multiply(0.18).setY(0.14);
        for (LivingEntity le : hit) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
            if (!state.sweepMarked.add(le.getUniqueId())) continue;
            // Tôn trọng Immune_To_CC & Effect_Resistance (vẫn đánh dấu được khi mục tiêu chỉ đang Root)
            if (!le.hasMetadata("Immune_To_CC")) {
                StatusEffectManager.applyEffect(le, PotionEffectType.GLOWING, GLOW_DURATION_TICKS, 0);
            }
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist > 0.05) {
                le.setVelocity(le.getVelocity().add(shove.clone().multiply(resist)));
            }
        }
    }

    private void renderSweepTelegraph(DragonContext ctx, World w, Location hover, Location center,
                                      Vector baseFlat, double orbitR, Color mainCol) {
        double gY = center.getY();
        // Kẻ 2 biên -60°/+60° nối thẳng từ miệng rồng ra tới đúng viền tròn orbit
        double[] edgeAngles = {-SWEEP_HALF_ANGLE_RAD, SWEEP_HALF_ANGLE_RAD};
        for (double a : edgeAngles) {
            Vector dir = rotateFlatY(baseFlat, a);
            Location mouth = hover.clone().add(dir.clone().multiply(MOUTH_FORWARD_OFFSET));
            double rimDist = intersectOrbitRimDistance(mouth, dir, center, orbitR);
            for (double d = 1.5; d <= rimDist; d += 2.8) {
                double x = mouth.getX() + dir.getX() * d;
                double z = mouth.getZ() + dir.getZ() * d;
                double y = ctx.flight().findGroundY(w, x, gY + 8.0, z) + 0.28;
                spawnDust(w, new Location(w, x, y, z), GOLD_DEEP, 1.35f);
            }
        }
        // Vẽ cung viền ngoài của vòng tròn orbit mà chùm tia sẽ cày qua (~240° chu vi)
        int arcPts = 21;
        for (int i = 0; i < arcPts; i++) {
            double frac = i / (double) (arcPts - 1);
            double a = -SWEEP_HALF_ANGLE_RAD + (SWEEP_HALF_ANGLE_RAD * 2.0) * frac;
            Vector dir = rotateFlatY(baseFlat, a);
            Location mouth = hover.clone().add(dir.clone().multiply(MOUTH_FORWARD_OFFSET));
            double rimDist = intersectOrbitRimDistance(mouth, dir, center, orbitR);
            double x = mouth.getX() + dir.getX() * rimDist;
            double z = mouth.getZ() + dir.getZ() * rimDist;
            double y = ctx.flight().findGroundY(w, x, gY + 8.0, z) + 0.35;
            Location pt = new Location(w, x, y, z);
            spawnDust(w, pt, (i % 2 == 0) ? GOLD_BRIGHT : mainCol, 1.55f);
            if (i % 4 == 0) w.spawnParticle(Particle.END_ROD, pt, 1, 0.05, 0.05, 0.05, 0.01, null, true);
        }
    }

    /** Tính khoảng cách chính xác từ gốc tia tới bờ đối diện của đường tròn orbit. */
    private static double intersectOrbitRimDistance(Location origin, Vector flatUnitDir,
                                                    Location center, double radius) {
        double rx = origin.getX() - center.getX();
        double rz = origin.getZ() - center.getZ();
        double b = rx * flatUnitDir.getX() + rz * flatUnitDir.getZ();
        double c = rx * rx + rz * rz - radius * radius;
        double disc = b * b - c;
        if (disc <= 0.0) return radius * 2.0;
        double s = -b + Math.sqrt(disc);
        return Math.max(4.0, s);
    }

    private void renderBeamLightning(DragonContext ctx, World w, Location start, Vector dir,
                                     double length, Color mainCol, int tick, boolean mini) {
        Vector ref = Math.abs(dir.getY()) > 0.9 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector rightAxis = dir.clone().crossProduct(ref).normalize();
        Vector upAxis = rightAxis.clone().crossProduct(dir).normalize();

        double step = mini ? 1.15 : 1.45;
        double baseAmp = mini ? 0.72 : 1.35;
        for (double d = 0.8; d < length; d += step) {
            double wave1 = d * 0.95 - tick * 1.1;
            double amp = baseAmp + ctx.rng().nextDouble() * (mini ? 0.26 : 0.45);
            double ox = Math.cos(wave1) * amp;
            double oy = Math.sin(wave1) * amp;
            Location arcPt = start.clone()
                    .add(dir.clone().multiply(d))
                    .add(rightAxis.clone().multiply(ox))
                    .add(upAxis.clone().multiply(oy));

            w.spawnParticle(Particle.ELECTRIC_SPARK, arcPt, mini ? 1 : 2, 0.12, 0.12, 0.12, 0.03, null, true);
            if (((int) d + tick) % 2 == 0) {
                spawnDust(w, arcPt, (d % 2.9 < 1.45) ? GOLD_BRIGHT : mainCol, mini ? 1.45f : 2.45f);
            }
        }
    }

    private void renderScorchTrail(World w, List<Location> midNodes, List<Location> farNodes,
                                   int eruptedCount, Color mainCol, int tick) {
        if (tick % 2 != 0) return;
        for (int i = eruptedCount; i < midNodes.size(); i++) {
            drawScorchMarker(w, midNodes.get(i), i, mainCol);
        }
        for (int i = eruptedCount; i < farNodes.size(); i++) {
            drawScorchMarker(w, farNodes.get(i), i + 1, mainCol);
        }
    }

    private void drawScorchMarker(World w, Location n, int idx, Color mainCol) {
        spawnDust(w, n.clone().add(0, 0.25, 0), (idx % 2 == 0) ? GOLD_BRIGHT : mainCol, 1.85f);
        w.spawnParticle(Particle.FLAME, n.clone().add(0, 0.22, 0), 1, 0.25, 0.08, 0.25, 0.02, null, true);
        if (idx % 2 == 0) {
            w.spawnParticle(Particle.ELECTRIC_SPARK, n.clone().add(0, 0.3, 0), 1, 0.22, 0.15, 0.22, 0.04, null, true);
        }
    }

    private BlockDisplay spawnBeamSegment(DragonContext ctx, World w, Location origin, Material mat,
                                          Vector initDir, float initLen, float thickness, float initRoll,
                                          Quaternionf prevRotOut) {
        // Bắt buộc ép yaw = 0, pitch = 0 để entity không xoay lệch toàn bộ ma trận Transformation
        Location clean = new Location(w, origin.getX(), origin.getY(), origin.getZ(), 0f, 0f);
        BlockDisplay bd = w.spawn(clean, BlockDisplay.class, d -> {
            d.setBlock(mat.createBlockData());
            d.setRotation(0f, 0f);
            d.setBillboard(Display.Billboard.FIXED);
            d.setPersistent(false);
            d.setTeleportDuration(1);
            d.setViewRange(2.5f);
            d.setShadowRadius(0.0f);
            d.setShadowStrength(0.0f);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(ctx.plugin(), ctx.owner().getUniqueId().toString()));
        });
        updateBeamSegment(bd, clean, initDir, initLen, thickness, initRoll, prevRotOut);
        ctx.trackTempEntity(bd);
        return bd;
    }

    private static void updateBeamSegment(BlockDisplay bd, Location start, Vector unitDir,
                                          float length, float thickness, float rollRad,
                                          Quaternionf prevRotOut) {
        Location clean = new Location(start.getWorld(), start.getX(), start.getY(), start.getZ(), 0f, 0f);
        bd.teleport(clean);
        bd.setRotation(0f, 0f);

        float dx = (float) unitDir.getX();
        float dy = Math.max(-0.9999f, Math.min(0.9999f, (float) unitDir.getY()));
        float dz = (float) unitDir.getZ();

        float yawRad = (float) Math.atan2(dx, dz);
        float pitchRad = (float) -Math.asin(dy);
        Quaternionf rot = new Quaternionf()
                .rotateY(yawRad)
                .rotateX(pitchRad)
                .rotateZ(rollRad);

        // Giữ cùng bán cầu quaternion giữa 2 tick liên tiếp tránh giật xoay 360° qua trục -Z
        if (prevRotOut != null) {
            if (prevRotOut.lengthSquared() > 1e-4f && prevRotOut.dot(rot) < 0f) {
                rot.mul(-1f);
            }
            prevRotOut.set(rot);
        }

        Vector3f trans = rot.transform(new Vector3f(-thickness * 0.5f, -thickness * 0.5f, 0f));
        bd.setInterpolationDelay(0);
        bd.setInterpolationDuration(1);
        bd.setTransformation(new Transformation(
                trans,
                rot,
                new Vector3f(thickness, thickness, Math.max(0.05f, length)),
                new Quaternionf()
        ));
    }

    private void spawnDust(World w, Location loc, Color color, float size) {
        w.spawnParticle(Particle.DUST, loc, 1, 0.04, 0.04, 0.04, 0.0,
                new Particle.DustOptions(color, size), true);
    }

    private static Vector normalizeFlat(Vector v) {
        Vector flat = (v != null) ? v.clone().setY(0) : new Vector(0, 0, 1);
        return flat.lengthSquared() > 1e-4 ? flat.normalize() : new Vector(0, 0, 1);
    }

    private static Vector rotateFlatY(Vector unitFlat, double rad) {
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        return new Vector(
                unitFlat.getX() * cos - unitFlat.getZ() * sin,
                0.0,
                unitFlat.getX() * sin + unitFlat.getZ() * cos
        );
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
                    state.removeBeams();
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
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        Location rawCenter = ctx.skillTargetCenter();
        double gY = ctx.flight().findGroundY(w, rawCenter.getX(), rawCenter.getY() + 2.5, rawCenter.getZ());
        Location center = new Location(w, rawCenter.getX(), gY, rawCenter.getZ(), 0f, 0f);

        Vector baseDir = normalizeFlat(ctx.skillDir());
        Location origin = center.clone().subtract(baseDir.clone().multiply(5.5)).add(0, 2.2, 0);
        CastState miniState = new CastState(w, ctx.elem(), center, baseDir, 5.5);
        BlockDisplay core = spawnBeamSegment(ctx, w, origin, Material.WHITE_CONCRETE,
                baseDir, 0.2f, MINI_CORE_THICKNESS, 0f, miniState.prevCoreRot);
        BlockDisplay shell = spawnBeamSegment(ctx, w, origin, Material.YELLOW_STAINED_GLASS,
                baseDir, 0.2f, MINI_SHELL_THICKNESS, 0f, miniState.prevShellRot);
        miniState.coreBeam = core;
        miniState.shellBeam = shell;

        final double halfArc = Math.toRadians(35.0);
        final int sweepTicks = 18;
        final int nodeCount = 5;

        playRangeSound(w, origin, Sound.ENTITY_GUARDIAN_ATTACK, 0.72f, 0.85f, 34.0);

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || !w.equals(ctx.world())) {
                    miniState.removeBeams();
                    cancel();
                    return;
                }
                t++;
                if (t <= sweepTicks) {
                    double frac = t / (double) sweepTicks;
                    double ang = -halfArc + (halfArc * 2.0) * frac;
                    Vector flat = rotateFlatY(baseDir, ang);
                    double ex = origin.getX() + flat.getX() * 9.5;
                    double ez = origin.getZ() + flat.getZ() * 9.5;
                    double ey = ctx.flight().findGroundY(w, ex, gY + 3.0, ez) + 0.35;
                    Vector raw = new Vector(ex - origin.getX(), ey - origin.getY(), ez - origin.getZ());
                    double len = Math.max(1.5, raw.length());
                    Vector bDir = raw.clone().multiply(1.0 / len);

                    updateBeamSegment(core, origin, bDir, (float) len, MINI_CORE_THICKNESS, t * 0.4f, miniState.prevCoreRot);
                    updateBeamSegment(shell, origin, bDir, (float) len, MINI_SHELL_THICKNESS, -t * 0.65f, miniState.prevShellRot);
                    renderBeamLightning(ctx, w, origin, bDir, len, DragonConfig.primaryColor(ctx.elem()), t, true);

                    double nodeFrac = miniState.scorchNodes.size() / (double) Math.max(1, nodeCount - 1);
                    if (miniState.scorchNodes.size() < nodeCount && frac >= nodeFrac - 0.03) {
                        double nx = origin.getX() + flat.getX() * 5.8;
                        double nz = origin.getZ() + flat.getZ() * 5.8;
                        miniState.scorchNodes.add(new Location(w, nx, ctx.flight().findGroundY(w, nx, gY + 3.0, nz), nz));
                    }

                    Location hitSample = origin.clone().add(bDir.clone().multiply(Math.min(6.0, len)));
                    hitSample.setY(gY + 0.8);
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, hitSample, 2.5,
                            scaled * 0.70, ctx.elem(), false, miniState.sweepHits, 1, 1.0);
                    applyLightMarkAndFlinch(ctx, miniState, hit, flat);
                } else {
                    miniState.removeBeams();
                    if (miniState.nextEruptIdx < miniState.scorchNodes.size()) {
                        detonateScorchNode(ctx, miniState, miniState.scorchNodes.get(miniState.nextEruptIdx),
                                true, miniState.nextEruptIdx % 2 == 0);
                        miniState.nextEruptIdx++;
                    } else {
                        cancel();
                    }
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }

    @Override public boolean supportsIndoorSingle() { return true; }

    @Override
    public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        World w = ctx.world();
        if (w == null) return;
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (1.25 * countScale);
        Location impact = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 4.0, 0, (ctx.rng().nextDouble() - 0.5) * 4.0);
        impact.setY(ctx.flight().findGroundY(w, impact.getX(), ctx.skillTargetCenter().getY() + 2.5, impact.getZ()));
        Location start = (origin != null) ? origin.clone() : impact.clone().add(0, 5.0, 0);

        Vector raw = impact.clone().add(0, 0.35, 0).toVector().subtract(start.toVector());
        double len = Math.max(1.5, raw.length());
        Vector bDir = raw.clone().multiply(1.0 / len);

        Quaternionf prevCore = new Quaternionf(0f, 0f, 0f, 0f);
        Quaternionf prevShell = new Quaternionf(0f, 0f, 0f, 0f);
        BlockDisplay core = spawnBeamSegment(ctx, w, start, Material.WHITE_CONCRETE,
                bDir, (float) len, MINI_CORE_THICKNESS, 0f, prevCore);
        BlockDisplay shell = spawnBeamSegment(ctx, w, start, Material.YELLOW_STAINED_GLASS,
                bDir, (float) len, MINI_SHELL_THICKNESS, 0.78f, prevShell);

        ctx.vfx().spawnHeavyImpact(w, impact, elem, 0.78, true);
        w.spawnParticle(Particle.ELECTRIC_SPARK, impact.clone().add(0, 0.5, 0), 10, 0.55, 0.55, 0.55, 0.2, null, true);
        ctx.combat().dealElementalAoE(ctx, impact, 3.6, scaled, elem, false, null, 1, 1.0);

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                if (ctx.isEnded() || !ctx.plugin().isEnabled() || t >= 8) {
                    if (core.isValid()) core.remove();
                    if (shell.isValid()) shell.remove();
                    cancel();
                    return;
                }
                float taper = (float) Math.max(0.15, 1.0 - (t / 8.0));
                updateBeamSegment(core, start, bDir, (float) len, MINI_CORE_THICKNESS * taper, t * 0.3f, prevCore);
                updateBeamSegment(shell, start, bDir, (float) len, MINI_SHELL_THICKNESS * taper, -t * 0.5f, prevShell);
            }
        }.runTaskTimer(ctx.plugin(), 1L, 1L));
    }
}