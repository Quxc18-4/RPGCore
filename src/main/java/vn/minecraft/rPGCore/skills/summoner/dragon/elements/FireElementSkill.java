package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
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
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class FireElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int CHARGE_END_TICK = 20;     // 0.0 -> 1.0s: tụ lõi lớn + 8 viên nhỏ xoay quanh
    private static final int GIANT_IMPACT_TICK = 34;   // 1.0 -> 1.7s: thiên thạch khổng lồ ghim thẳng xuống tâm
    private static final int FINISH_TICK = 55;         // 2.75s: toàn bộ thiên thạch nhỏ nổ xong -> về orbit

    // Thông số hình khối & vùng tác dụng
    private static final double GIANT_SPAWN_HEIGHT = 26.0;
    private static final double GIANT_DAMAGE_RADIUS = 6.5;
    private static final double SHOCKWAVE_KNOCKBACK_RADIUS = 8.5;
    private static final double SHOCKWAVE_RING_MAX_RADIUS = 10.5;
    private static final float GIANT_CORE_MAX_SCALE = 3.2f;
    private static final float GIANT_SHELL_MAX_SCALE = 2.75f;

    private static final int SMALL_METEOR_COUNT = 8;
    private static final double SMALL_ORBIT_SPAWN_RADIUS = 6.2;
    private static final double SMALL_DAMAGE_RADIUS = 3.2;
    private static final float SMALL_MAX_SCALE = 0.88f;

    // Cân bằng sát thương (so với trần cũ 1.90x bombMult)
    private static final double GIANT_MULT_RATIO = 1.40;        // 140% bombMult (đòn chính)
    private static final double SMALL_MULT_RATIO = 0.60;        // 60% bombMult nếu chưa trúng quả lớn
    private static final double SMALL_AFTER_GIANT_MULT = 0.10;  // Giảm còn 10% nếu đã trúng quả lớn (0.06x)
    private static final int MAX_HITS_PER_TARGET = 3;           // Trần 1.40 + 0.06 + 0.06 = 1.52x bombMult

    // Sóng xung kích đẩy văng (~6-9 block gần tâm, ~6 block ở rìa)
    private static final double KB_HORIZ_OUTDOOR = 1.35;
    private static final double KB_VERT_OUTDOOR = 0.52;
    private static final double KB_HORIZ_INDOOR = 0.60;
    private static final double KB_VERT_INDOOR = 0.25;

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class SmallMeteor {
        final BlockDisplay display;
        final double baseAngle;
        final double yOffset;
        final double landRadius;
        final int launchTick;
        final int travelTicks;
        final boolean playImpactSfx;

        double lockedAngle;
        Location currentPos;
        Location fallStart;
        Location impact;
        boolean launched = false;
        boolean impacted = false;

        SmallMeteor(BlockDisplay display, double baseAngle, double yOffset, double landRadius,
                    int launchTick, int travelTicks, boolean playImpactSfx) {
            this.display = display;
            this.baseAngle = baseAngle;
            this.lockedAngle = baseAngle;
            this.yOffset = yOffset;
            this.landRadius = landRadius;
            this.launchTick = launchTick;
            this.travelTicks = travelTicks;
            this.playImpactSfx = playImpactSfx;
        }
    }

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location groundCenter;
        final Location giantStart;
        final BlockDisplay giantCore;
        final BlockDisplay giantShell;
        final List<SmallMeteor> smalls;
        final Map<UUID, Integer> hitMap;
        final double baseAngleOffset;

        boolean giantImpacted = false;
        boolean ringLocked = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location groundCenter, Location giantStart,
                  BlockDisplay giantCore, BlockDisplay giantShell, List<SmallMeteor> smalls,
                  Map<UUID, Integer> hitMap, double baseAngleOffset) {
            this.world = world;
            this.elem = elem;
            this.groundCenter = groundCenter;
            this.giantStart = giantStart;
            this.giantCore = giantCore;
            this.giantShell = giantShell;
            this.smalls = smalls;
            this.hitMap = hitMap;
            this.baseAngleOffset = baseAngleOffset;
        }

        void removeDisplays() {
            if (giantCore != null && giantCore.isValid()) giantCore.remove();
            if (giantShell != null && giantShell.isValid()) giantShell.remove();
            for (SmallMeteor sm : smalls) {
                if (sm.display != null && sm.display.isValid()) sm.display.remove();
            }
        }
    }

    @Override public ElemKind kind() { return ElemKind.FIRE; }
    @Override public String displayName() { return "Thiên Hỏa Lưu Tinh"; }
    @Override public double telegraphRadius() { return GIANT_DAMAGE_RADIUS; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        // Đứng im tại chỗ trên quỹ đạo hiện tại thay vì bay vào giữa
        Location pos = (ctx.currentPos() != null)
                ? ctx.currentPos().clone()
                : new Location(g.getWorld(), g.getX(), Math.min(maxY, g.getY() + 16.5), g.getZ());
        pos.setY(Math.min(maxY, pos.getY()));
        return pos;
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) {
        if (ctx.currentPos() == null || ctx.skillTargetCenter() == null) return ctx.skillDir();
        Vector toCenter = ctx.skillTargetCenter().toVector().subtract(ctx.currentPos().toVector());
        return toCenter.lengthSquared() > 1e-4 ? toCenter.normalize() : ctx.skillDir();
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
                prev.removeDisplays();
            }
            CastState created = createCastState(ctx, w);
            ACTIVE_CASTS.put(ownerId, created);
            startCleanupWatcher(ctx, ownerId, created);

            playRangeSound(w, created.giantStart, Sound.ENTITY_BLAZE_AMBIENT, 0.90f, 0.60f, 75.0);
            playRangeSound(w, created.giantStart, Sound.ITEM_FIRECHARGE_USE, 0.85f, 0.68f, 75.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        // Giữ rồng đứng im trên orbit: pha 1 ngẩng nhẹ tụ hỏa, pha 2 chúi xuống ghim thiên thạch
        Location hover = ctx.skillStagingPos().clone().add(0, Math.sin(execTick * 0.22) * 0.28, 0);
        float pitch = (execTick <= CHARGE_END_TICK) ? 14.0f
                : (execTick <= GIANT_IMPACT_TICK + 4) ? -32.0f
                : -16.0f;
        ctx.moveMainWithPitch(hover, ctx.skillDir(), pitch, 0.30f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick <= GIANT_IMPACT_TICK + 8);

        Color mainCol = DragonConfig.primaryColor(state.elem);
        Color secCol = DragonConfig.secondaryColor(state.elem);

        // 1. Thiên thạch khổng lồ: tụ lực (1..20) -> ghim thẳng đứng xuống tâm (21..34)
        if (execTick <= CHARGE_END_TICK) {
            double p = execTick / (double) CHARGE_END_TICK;
            double easeOut = 1.0 - Math.pow(1.0 - p, 2.2);
            float coreScale = (float) (0.30 + (GIANT_CORE_MAX_SCALE - 0.30) * easeOut);
            float shellScale = (float) (0.25 + (GIANT_SHELL_MAX_SCALE - 0.25) * easeOut);

            if (state.giantCore.isValid()) {
                state.giantCore.teleport(state.giantStart);
                applyCenteredTransform(state.giantCore, coreScale, execTick * 0.08f, execTick * 0.05f, execTick * 0.04f);
            }
            if (state.giantShell.isValid()) {
                state.giantShell.teleport(state.giantStart);
                applyCenteredTransform(state.giantShell, shellScale, -execTick * 0.07f + 0.78f, execTick * 0.09f + 0.52f, -execTick * 0.05f);
            }

            // Vòng xoáy trên mặt đất + cột dẫn thẳng từ lõi xuống tâm
            if (execTick % 2 == 0) {
                ctx.vfx().spawnTelegraphSpiral(w, state.groundCenter, GIANT_DAMAGE_RADIUS, state.elem, execTick);
                spawnVerticalGuide(w, state.groundCenter, state.giantStart.getY(), mainCol, secCol);
            }
            // Tụ lửa quanh quả lớn
            w.spawnParticle(Particle.FLAME, state.giantStart, 6, 1.4 * easeOut, 1.4 * easeOut, 1.4 * easeOut, 0.06, null, true);
            ctx.vfx().spawnDust(w, state.giantStart, execTick % 2 == 0 ? mainCol : secCol, 2.0f, 3, 1.7 * easeOut, 1.7 * easeOut, 1.7 * easeOut, true);
            if (execTick == 12) {
                playRangeSound(w, state.giantStart, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.65f, 0.72f, 75.0);
            }
        } else if (!state.giantImpacted) {
            if (execTick == CHARGE_END_TICK + 1) {
                playRangeSound(w, state.giantStart, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.85f, 0.62f, 75.0);
                playRangeSound(w, state.giantStart, Sound.ENTITY_GHAST_SHOOT, 0.75f, 0.55f, 75.0);
            }
            int fallLen = Math.max(1, GIANT_IMPACT_TICK - CHARGE_END_TICK);
            double t = Math.min(1.0, (execTick - CHARGE_END_TICK) / (double) fallLen);
            double fallFrac = Math.pow(t, 2.05);
            Location pos = ctx.flight().lerpLocation(state.giantStart, state.groundCenter, fallFrac);

            if (state.giantCore.isValid()) {
                state.giantCore.teleport(pos);
                applyCenteredTransform(state.giantCore, GIANT_CORE_MAX_SCALE, execTick * 0.22f, execTick * 0.16f, execTick * 0.10f);
            }
            if (state.giantShell.isValid()) {
                state.giantShell.teleport(pos);
                applyCenteredTransform(state.giantShell, GIANT_SHELL_MAX_SCALE, -execTick * 0.19f + 0.78f, execTick * 0.21f + 0.52f, -execTick * 0.14f);
            }

            w.spawnParticle(Particle.FLAME, pos, 14, 1.15, 1.35, 1.15, 0.08, null, true);
            w.spawnParticle(Particle.LAVA, pos, 4, 0.9, 0.9, 0.9, 0.04, null, true);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pos.clone().add(0, 1.6, 0), 4, 0.85, 0.9, 0.85, 0.02, null, true);
            ctx.vfx().spawnDust(w, pos, secCol, 2.8f, 4, 1.1, 1.1, 1.1, true);
            ctx.vfx().spawnDust(w, pos, mainCol, 3.0f, 4, 1.4, 1.4, 1.4, true);

            if (execTick >= GIANT_IMPACT_TICK) {
                triggerGiantImpact(ctx, state);
            }
        }

        // 2. Chốt góc vòng thiên thạch nhỏ ở cuối pha tụ lực để khi rơi tạo thành vành tròn đẹp
        if (!state.ringLocked && execTick >= CHARGE_END_TICK) {
            state.ringLocked = true;
            for (SmallMeteor sm : state.smalls) {
                sm.lockedAngle = sm.baseAngle + CHARGE_END_TICK * 0.075;
                double gx = state.groundCenter.getX() + Math.cos(sm.lockedAngle) * sm.landRadius;
                double gz = state.groundCenter.getZ() + Math.sin(sm.lockedAngle) * sm.landRadius;
                double gy = ctx.flight().findGroundY(w, gx, state.groundCenter.getY() + 6.0, gz);
                sm.impact = new Location(w, gx, gy, gz);
            }
        }

        // 3. Cập nhật 8 thiên thạch nhỏ xoay quanh -> rơi sau khi quả lớn đã nổ
        for (SmallMeteor sm : state.smalls) {
            if (sm.impacted) continue;

            if (execTick < sm.launchTick) {
                double ang = state.ringLocked ? sm.lockedAngle : (sm.baseAngle + execTick * 0.075);
                double bob = Math.sin(execTick * 0.28 + sm.baseAngle * 2.0) * 0.55;
                double r = SMALL_ORBIT_SPAWN_RADIUS;
                Location p = new Location(w,
                        state.giantStart.getX() + Math.cos(ang) * r,
                        state.giantStart.getY() + sm.yOffset + bob,
                        state.giantStart.getZ() + Math.sin(ang) * r);
                sm.currentPos = p;
                float scale = (execTick <= CHARGE_END_TICK)
                        ? (float) (0.15 + (SMALL_MAX_SCALE - 0.15) * (execTick / (double) CHARGE_END_TICK))
                        : SMALL_MAX_SCALE;
                if (sm.display.isValid()) {
                    sm.display.teleport(p);
                    applyCenteredTransform(sm.display, scale, execTick * 0.14f + (float) sm.baseAngle, execTick * 0.10f, 0.35f);
                }
                if (execTick % 2 == 0) {
                    w.spawnParticle(Particle.FLAME, p, 2, 0.25, 0.25, 0.25, 0.02, null, true);
                    ctx.vfx().spawnDust(w, p, mainCol, 1.35f, 1, 0.18, 0.18, 0.18, true);
                }
            } else {
                if (!sm.launched) {
                    sm.launched = true;
                    sm.fallStart = (sm.currentPos != null) ? sm.currentPos.clone() : state.giantStart.clone();
                    if (sm.impact == null) {
                        double gx = state.groundCenter.getX() + Math.cos(sm.lockedAngle) * sm.landRadius;
                        double gz = state.groundCenter.getZ() + Math.sin(sm.lockedAngle) * sm.landRadius;
                        double gy = ctx.flight().findGroundY(w, gx, state.groundCenter.getY() + 6.0, gz);
                        sm.impact = new Location(w, gx, gy, gz);
                    }
                }
                double p = Math.min(1.0, (execTick - sm.launchTick + 1) / (double) sm.travelTicks);
                double fallFrac = Math.pow(p, 1.7);
                Location pos = ctx.flight().lerpLocation(sm.fallStart, sm.impact, fallFrac);
                sm.currentPos = pos;

                if (sm.display.isValid()) {
                    sm.display.teleport(pos);
                    applyCenteredTransform(sm.display, SMALL_MAX_SCALE, execTick * 0.28f + (float) sm.baseAngle, execTick * 0.22f, 0.5f);
                }
                w.spawnParticle(Particle.FLAME, pos, 4, 0.22, 0.25, 0.22, 0.03, null, true);
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pos, 1, 0.18, 0.18, 0.18, 0.01, null, true);
                ctx.vfx().spawnDust(w, pos, p > 0.5 ? secCol : mainCol, 1.6f, 2, 0.16, 0.16, 0.16, true);

                // Bảo đảm tuyệt đối không viên nhỏ nào gây sát thương trước quả khổng lồ
                if (p >= 1.0 && state.giantImpacted) {
                    sm.impacted = true;
                    if (sm.display.isValid()) sm.display.remove();
                    w.spawnParticle(Particle.EXPLOSION, sm.impact.clone().add(0, 0.4, 0), 1, 0, 0, 0, 0, null, true);
                    ctx.vfx().spawnHeavyImpact(w, sm.impact, state.elem, 0.85, false, false);
                    if (sm.playImpactSfx) {
                        ctx.vfx().playElementImpactSound(w, sm.impact, state.elem, false, false);
                    }
                    // Trúng quả khổng lồ rồi -> skillHitCounter có count >= 1 -> giảm còn 10% ST (SMALL_AFTER_GIANT_MULT)
                    ctx.combat().dealElementalAoE(ctx, sm.impact, SMALL_DAMAGE_RADIUS,
                            ctx.bombMult() * SMALL_MULT_RATIO, state.elem, false,
                            state.hitMap, MAX_HITS_PER_TARGET, SMALL_AFTER_GIANT_MULT);
                }
            }
        }

        if (execTick >= FINISH_TICK) {
            state.finished = true;
            state.removeDisplays();
            ACTIVE_CASTS.remove(ownerId, state);
            ctx.finishSkill();
        }
    }

    private CastState createCastState(DragonContext ctx, World w) {
        Location center = ctx.skillTargetCenter().clone();
        double gY = ctx.flight().findGroundY(w, center.getX(), center.getY() + 2.5, center.getZ());
        center.setY(gY);

        double spawnY = Math.min(w.getMaxHeight() - 5.0, gY + GIANT_SPAWN_HEIGHT);
        Location giantStart = new Location(w, center.getX(), spawnY, center.getZ());

        BlockDisplay core = spawnMeteorDisplay(ctx, w, giantStart, Material.MAGMA_BLOCK, 15, 0.30f);
        BlockDisplay shell = spawnMeteorDisplay(ctx, w, giantStart, Material.GILDED_BLACKSTONE, 12, 0.25f);

        double baseAngle = ctx.rng().nextDouble() * Math.PI * 2.0;
        List<SmallMeteor> smalls = new ArrayList<>(SMALL_METEOR_COUNT);
        for (int i = 0; i < SMALL_METEOR_COUNT; i++) {
            double ang = baseAngle + i * (Math.PI * 2.0 / SMALL_METEOR_COUNT);
            double yOff = (i % 2 == 0) ? 1.8 : -1.6;
            double landR = (i % 2 == 0 ? 6.4 : 8.4) + (ctx.rng().nextDouble() - 0.5) * 0.6;
            int launchTick = 29 + i;            // Sớm nhất = 29; trễ nhất = 36
            int travelTicks = 11 + (i % 3);     // Sớm nhất nổ ở tick 40 (6 tick sau quả lớn ở tick 34)
            Material mat = (i % 2 == 0) ? Material.MAGMA_BLOCK : Material.GILDED_BLACKSTONE;
            BlockDisplay bd = spawnMeteorDisplay(ctx, w, giantStart, mat, 15, 0.15f);
            smalls.add(new SmallMeteor(bd, ang, yOff, landR, launchTick, travelTicks, i % 2 == 0));
        }

        return new CastState(w, ctx.elem(), center, giantStart, core, shell, smalls, ctx.skillHitCounter(), baseAngle);
    }

    private void triggerGiantImpact(DragonContext ctx, CastState state) {
        state.giantImpacted = true;
        if (state.giantCore != null && state.giantCore.isValid()) state.giantCore.remove();
        if (state.giantShell != null && state.giantShell.isValid()) state.giantShell.remove();

        World w = state.world;
        Location impact = state.groundCenter;

        w.spawnParticle(Particle.EXPLOSION_EMITTER, impact.clone().add(0, 0.8, 0), 1, 0, 0, 0, 0, null, true);
        ctx.vfx().spawnHeavyImpact(w, impact, state.elem, 2.0, false, false);
        spawnShockwaveRing(ctx, impact, state.elem, SHOCKWAVE_RING_MAX_RADIUS, false);

        playRangeSound(w, impact, Sound.ENTITY_GENERIC_EXPLODE, 0.95f, 0.55f, 75.0);
        playRangeSound(w, impact, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.90f, 0.72f, 75.0);
        playRangeSound(w, impact, Sound.BLOCK_DEEPSLATE_BREAK, 0.85f, 0.62f, 75.0);

        // Gây ST trước khi đẩy văng để mọi mục tiêu trong bán kính 6.5 đều bị đánh dấu vào hitMap
        ctx.combat().dealElementalAoE(ctx, impact, GIANT_DAMAGE_RADIUS,
                ctx.bombMult() * GIANT_MULT_RATIO, state.elem, false,
                state.hitMap, MAX_HITS_PER_TARGET, SMALL_AFTER_GIANT_MULT);
        applyShockwaveKnockback(ctx, impact, SHOCKWAVE_KNOCKBACK_RADIUS, false);
    }

    private void applyShockwaveKnockback(DragonContext ctx, Location center, double radius, boolean mini) {
        List<LivingEntity> nearby = ctx.combat().getNearbyEnemies(ctx.owner(), center, radius);
        double baseHoriz = mini ? KB_HORIZ_INDOOR : KB_HORIZ_OUTDOOR;
        double baseVert = mini ? KB_VERT_INDOOR : KB_VERT_OUTDOOR;

        for (LivingEntity le : nearby) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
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
            double resistMult = 1.0;
            AttributeInstance kbAttr = le.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) {
                resistMult = Math.max(0.15, 1.0 - kbAttr.getValue());
            }
            double horiz = baseHoriz * falloff * resistMult;
            double vert = baseVert * (0.85 + 0.15 * falloff) * Math.max(0.35, resistMult);
            le.setVelocity(away.multiply(horiz).setY(vert));
        }
    }

    private void spawnShockwaveRing(DragonContext ctx, Location groundCenter, DragonElement elem,
                                    double maxRadius, boolean mini) {
        World w = groundCenter.getWorld();
        if (w == null) return;
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        BlockData debris = ctx.vfx().getGroundBlockData(w, groundCenter, Material.MAGMA_BLOCK);
        final int totalTicks = mini ? 8 : 12;

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.plugin().isEnabled() || !w.equals(ctx.world()) || t > totalTicks) {
                    cancel();
                    return;
                }
                double p = t / (double) totalTicks;
                double ease = 1.0 - Math.pow(1.0 - p, 2.0);
                double r = 1.5 + (maxRadius - 1.5) * ease;
                int pts = mini ? 18 : 30;
                for (int i = 0; i < pts; i++) {
                    double a = (2.0 * Math.PI * i) / pts;
                    Location pt = new Location(w,
                            groundCenter.getX() + Math.cos(a) * r,
                            groundCenter.getY() + 0.35 + (1.0 - p) * 0.55,
                            groundCenter.getZ() + Math.sin(a) * r);
                    ctx.vfx().spawnDust(w, pt, (i % 2 == 0) ? mainCol : secCol,
                            (float) Math.max(1.0, (mini ? 1.8 : 2.9) - p * 1.4), 1, 0.12, 0.12, 0.12, true);
                    if (i % 2 == 0) {
                        w.spawnParticle(Particle.FLAME, pt, 1, 0.18, 0.15, 0.18, 0.06, null, true);
                    }
                    if (t <= 6 && i % 3 == 0) {
                        w.spawnParticle(Particle.BLOCK, pt, 2, 0.25, 0.2, 0.25, 0.18, debris, true);
                    }
                    if (t <= 4 && i % 4 == 0) {
                        w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pt, 1, 0.3, 0.25, 0.3, 0.04, null, true);
                    }
                }
                t += 2;
            }
        }.runTaskTimer(ctx.plugin(), 0L, 2L));
    }

    private void spawnVerticalGuide(World w, Location ground, double topY, Color mainCol, Color secCol) {
        double baseY = ground.getY();
        int steps = 10;
        for (int i = 0; i <= steps; i++) {
            double y = baseY + (topY - baseY) * (i / (double) steps);
            Location p = new Location(w, ground.getX(), y, ground.getZ());
            w.spawnParticle(Particle.DUST, p, 1, 0.15, 0.18, 0.15, 0.0,
                    new Particle.DustOptions((i % 2 == 0) ? secCol : mainCol, 1.35f), true);
        }
    }

    private BlockDisplay spawnMeteorDisplay(DragonContext ctx, World w, Location loc,
                                            Material mat, int brightness, float initScale) {
        BlockDisplay bd = w.spawn(loc, BlockDisplay.class, d -> {
            d.setBlock(mat.createBlockData());
            d.setPersistent(false);
            d.setTeleportDuration(1);
            d.setShadowRadius(0.0f);
            d.setShadowStrength(0.0f);
            d.setBrightness(new Display.Brightness(brightness, brightness));
            d.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(ctx.plugin(), ctx.owner().getUniqueId().toString()));
        });
        applyCenteredTransform(bd, initScale, 0f, 0f, 0f);
        ctx.trackTempEntity(bd);
        return bd;
    }

    private static void applyCenteredTransform(BlockDisplay bd, float scale, float yaw, float pitch, float roll) {
        Quaternionf rot = new Quaternionf().rotateYXZ(yaw, pitch, roll);
        Vector3f trans = rot.transform(new Vector3f(-scale * 0.5f, -scale * 0.5f, -scale * 0.5f));
        bd.setInterpolationDelay(0);
        bd.setInterpolationDuration(1);
        bd.setTransformation(new Transformation(trans, rot, new Vector3f(scale, scale, scale), new Quaternionf()));
    }

    /** Tự thu hồi toàn bộ BlockDisplay nếu người chơi hủy/hạ cánh/cưỡi rồng giữa chừng. */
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
                    state.removeDisplays();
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
        Location center = ctx.skillTargetCenter().clone();
        center.setY(ctx.flight().findGroundY(w, center.getX(), center.getY() + 2.5, center.getZ()));
        Map<UUID, Integer> hitMap = ctx.skillHitCounter();

        // 1 quả trung tâm rơi trước (tạo hitMap & đẩy nhẹ)
        spawnIndoorMeteor(ctx, center, scaled * 1.20, 4.0, ctx.elem(), true, hitMap, 0L);

        // 5 thiên thạch nhỏ chia đều vòng quanh, rơi sau 6 ticks để nhận đúng giảm 10%
        double baseAng = ctx.rng().nextDouble() * Math.PI * 2.0;
        for (int i = 0; i < 5; i++) {
            double a = baseAng + i * (Math.PI * 2.0 / 5.0);
            double r = 3.5 + ctx.rng().nextDouble() * 1.3;
            Location drop = center.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
            drop.setY(ctx.flight().findGroundY(w, drop.getX(), center.getY() + 2.5, drop.getZ()));
            spawnIndoorMeteor(ctx, drop, scaled * 0.55, 2.8, ctx.elem(), false, hitMap, 6L + i * 2L);
        }
    }

    private void spawnIndoorMeteor(DragonContext ctx, Location impact, double dmgMult, double radius,
                                   DragonElement elem, boolean isCenter, Map<UUID, Integer> hitMap, long delayTicks) {
        World w = impact.getWorld();
        if (w == null) return;
        Location start = isCenter
                ? impact.clone().add(0, 7.5, 0)
                : impact.clone().add((ctx.rng().nextDouble() - 0.5) * 3.0, 6.5, (ctx.rng().nextDouble() - 0.5) * 3.0);
        int total = isCenter ? 10 : 8;
        Color mainCol = DragonConfig.primaryColor(elem), secCol = DragonConfig.secondaryColor(elem);

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;
            @Override public void run() {
                if (ctx.isEnded() || ++step > total) { cancel(); return; }
                Location pos = ctx.flight().lerpLocation(start, impact, step / (double) total);
                w.spawnParticle(Particle.FLAME, pos, isCenter ? 6 : 3, 0.25, 0.25, 0.25, 0.03);
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pos, isCenter ? 2 : 1, 0.2, 0.2, 0.2, 0.01);
                ctx.vfx().spawnDust(w, pos, step % 2 == 0 ? mainCol : secCol, isCenter ? 2.0f : 1.3f, 2, 0.15, 0.15, 0.15);

                if (step >= total) {
                    cancel();
                    w.spawnParticle(isCenter ? Particle.EXPLOSION_EMITTER : Particle.EXPLOSION,
                            impact.clone().add(0, 0.4, 0), 1);
                    ctx.vfx().spawnHeavyImpact(w, impact, elem, isCenter ? 1.15 : 0.72, true, false);
                    if (isCenter) {
                        spawnShockwaveRing(ctx, impact, elem, 5.2, true);
                        playRangeSound(w, impact, Sound.ENTITY_GENERIC_EXPLODE, 0.75f, 0.70f, 36.0);
                        ctx.combat().dealElementalAoE(ctx, impact, radius, dmgMult, elem, false,
                                hitMap, MAX_HITS_PER_TARGET, SMALL_AFTER_GIANT_MULT);
                        applyShockwaveKnockback(ctx, impact, 5.2, true);
                    } else {
                        ctx.vfx().playElementImpactSound(w, impact, elem, true, false);
                        ctx.combat().dealElementalAoE(ctx, impact, radius, dmgMult, elem, false,
                                hitMap, MAX_HITS_PER_TARGET, SMALL_AFTER_GIANT_MULT);
                    }
                }
            }
        }.runTaskTimer(ctx.plugin(), delayTicks, 1L));
    }

    @Override public boolean supportsIndoorSingle() { return true; }

    @Override
    public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (4.0 * countScale);
        Location drop = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
        drop.setY(ctx.flight().findGroundY(ctx.world(), drop.getX(), ctx.skillTargetCenter().getY() + 2.5, drop.getZ()));
        spawnIndoorMeteor(ctx, drop, scaled, 3.2, elem, false, ctx.skillHitCounter(), 0L);
    }
}