package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class WindElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int CONVERGE_TICK = 50;       // 2.5s: 2 lốc chạm nhau tại tâm vòng
    private static final int FINISH_TICK = 56;         // 2.8s: kết thúc hồi thế, quay về orbit
    private static final double DRAGON_HOVER_HEIGHT = 13.5;

    // Quỹ đạo helix (đổi START=9.0 và EXPAND_FRAC=0.0 nếu muốn xuất phát thẳng từ rìa ngoài vào tâm)
    private static final double HELIX_START_RADIUS = 2.8;
    private static final double HELIX_PEAK_RADIUS = 9.0;
    private static final double HELIX_EXPAND_FRAC = 0.24; // 0.0 -> 0.6s bung từ dưới cánh ra rìa
    private static final double HELIX_TOTAL_RAD = Math.PI * 2.0 * 1.45; // 1.45 vòng xoắn hội tụ

    // Hình khối phễu gió & cơ chế trượt ngang + leo tầng thay thế vị trí hạt cũ
    private static final int[] OUTDOOR_LAYER_SLOTS = {3, 3, 6, 6, 12, 12};
    private static final int[] INDOOR_LAYER_SLOTS = {2, 2, 4, 4, 8};
    private static final int LAYER_STEP_TICKS = 4;     // 0.2s hoàn tất 1 nhịp leo từ tầng k -> k+1
    private static final double LAYER_SWIRL_STEP = 0.62; // ~35.5° ngang mỗi tầng
    private static final double OUTDOOR_FUNNEL_HEIGHT = 7.4;
    private static final double OUTDOOR_BOT_RADIUS = 0.45;
    private static final double OUTDOOR_TOP_RADIUS = 3.00;
    private static final double INDOOR_FUNNEL_HEIGHT = 3.8;
    private static final double INDOOR_BOT_RADIUS = 0.35;
    private static final double INDOOR_TOP_RADIUS = 1.85;

    // Cân bằng sát thương & vùng tác dụng (trần đơn mục tiêu = 0.70 + 0.80 = 1.50x bombMult)
    private static final double SWEEP_DAMAGE_RADIUS = 3.8;
    private static final double SWEEP_MULT_RATIO = 0.35;
    private static final double SWEEP_SUBSEQUENT_MULT = 0.50;
    private static final int SWEEP_MAX_HITS = 3;
    private static final double COLLIDE_BURST_RADIUS = 6.2;
    private static final double COLLIDE_BURST_MULT = 0.80;

    // Lực hút gom quái vào mắt lốc & tâm vòng
    private static final double PULL_RADIUS_OUTDOOR = 5.4;
    private static final double PULL_RADIUS_INDOOR = 3.8;
    private static final double PULL_MAX_HORIZ_SPEED = 0.58;

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location groundCenter;
        final double baseAngle;
        final Map<UUID, Integer> sweepHits = new HashMap<>();
        Location tornadoA;
        Location tornadoB;
        boolean collided = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location groundCenter, double baseAngle) {
            this.world = world;
            this.elem = elem;
            this.groundCenter = groundCenter;
            this.baseAngle = baseAngle;
        }
    }

    @Override public ElemKind kind() { return ElemKind.WIND; }
    @Override public String displayName() { return "Cuồng Phong Hỗn Mang"; }
    @Override public double telegraphRadius() { return COLLIDE_BURST_RADIUS; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        // Rồng bay vào đứng ngay chính giữa vòng, phía trên đỉnh 2 lốc
        return new Location(g.getWorld(), g.getX(), Math.min(maxY, g.getY() + DRAGON_HOVER_HEIGHT), g.getZ());
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) {
        Vector flat = ctx.skillDir().clone().setY(0);
        return flat.lengthSquared() > 1e-4 ? flat.normalize() : new Vector(0, 0, 1);
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        World w = ctx.world();
        if (w == null) { ctx.finishSkill(); return; }
        UUID ownerId = ctx.owner().getUniqueId();

        if (execTick == 1) {
            CastState prev = ACTIVE_CASTS.remove(ownerId);
            if (prev != null) prev.finished = true;

            Location center = ctx.skillTargetCenter().clone();
            center.setY(ctx.flight().findGroundY(w, center.getX(), center.getY() + 2.5, center.getZ()));
            Vector flatFwd = ctx.skillDir().clone().setY(0);
            if (flatFwd.lengthSquared() < 1e-4) flatFwd = new Vector(0, 0, 1);
            flatFwd.normalize();
            // Hai lốc khởi phát lệch vuông góc trái/phải ngay dưới sải cánh rồng
            double baseAng = Math.atan2(flatFwd.getZ(), flatFwd.getX()) + Math.PI * 0.5;

            CastState created = new CastState(w, ctx.elem(), center, baseAng);
            ACTIVE_CASTS.put(ownerId, created);
            startCleanupWatcher(ctx, ownerId, created);

            playRangeSound(w, ctx.skillStagingPos(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.95f, 0.72f, 75.0);
            playRangeSound(w, center, Sound.ITEM_ELYTRA_FLYING, 0.75f, 1.15f, 75.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        // 1. Rồng đứng chính giữa đập cánh mạnh tạo cuồng phong
        double flapSin = Math.sin(execTick * 0.55);
        Location hover = ctx.skillStagingPos().clone().add(0, flapSin * 0.65, 0);
        float pitch = (execTick <= CONVERGE_TICK)
                ? (float) (-18.0 + flapSin * 10.0)
                : -10.0f;
        ctx.moveMainWithPitch(hover, ctx.skillDir(), pitch, 0.56f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick <= CONVERGE_TICK);

        if (execTick <= CONVERGE_TICK && execTick % 6 == 0) {
            spawnWingDownwashRing(w, hover, state.elem, execTick);
            playRangeSound(w, hover, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.80f, 0.82f + (float) (execTick % 12) * 0.01f, 72.0);
        }

        // 2. Cập nhật quỹ đạo double helix & render 2 phễu gió leo tầng
        if (!state.collided) {
            double u = Math.min(1.0, execTick / (double) CONVERGE_TICK);
            double r = computeHelixRadius(u, HELIX_START_RADIUS, HELIX_PEAK_RADIUS, HELIX_EXPAND_FRAC);
            double angle = state.baseAngle + HELIX_TOTAL_RAD * (0.65 * u + 0.35 * u * u);
            double stepProg = (execTick % LAYER_STEP_TICKS) / (double) LAYER_STEP_TICKS;

            double ax = state.groundCenter.getX() + Math.cos(angle) * r;
            double az = state.groundCenter.getZ() + Math.sin(angle) * r;
            double ay = ctx.flight().findGroundY(w, ax, state.groundCenter.getY() + 6.0, az);
            state.tornadoA = new Location(w, ax, ay, az);

            double bx = state.groundCenter.getX() + Math.cos(angle + Math.PI) * r;
            double bz = state.groundCenter.getZ() + Math.sin(angle + Math.PI) * r;
            double by = ctx.flight().findGroundY(w, bx, state.groundCenter.getY() + 6.0, bz);
            state.tornadoB = new Location(w, bx, by, bz);

            // Đáy lốc 1 & lốc 2 cùng chiều xoắn, lệch nhau nửa vòng để không đồng bộ máy móc
            renderSteppedVortexFunnel(w, state.tornadoA, state.elem, OUTDOOR_LAYER_SLOTS,
                    OUTDOOR_FUNNEL_HEIGHT, OUTDOOR_BOT_RADIUS, OUTDOOR_TOP_RADIUS, stepProg, state.baseAngle, execTick, false);
            renderSteppedVortexFunnel(w, state.tornadoB, state.elem, OUTDOOR_LAYER_SLOTS,
                    OUTDOOR_FUNNEL_HEIGHT, OUTDOOR_BOT_RADIUS, OUTDOOR_TOP_RADIUS, stepProg, state.baseAngle + Math.PI, execTick, false);

            if (execTick % 2 == 0) {
                pullEntitiesToward(ctx, state.tornadoA, state.groundCenter, PULL_RADIUS_OUTDOOR, 0.34);
                pullEntitiesToward(ctx, state.tornadoB, state.groundCenter, PULL_RADIUS_OUTDOOR, 0.34);
                spawnGroundSwirlRing(w, state.groundCenter, r, state.elem);
            }
            if (execTick % 6 == 0 && execTick < CONVERGE_TICK) {
                ctx.combat().dealElementalAoE(ctx, state.tornadoA, SWEEP_DAMAGE_RADIUS,
                        ctx.bombMult() * SWEEP_MULT_RATIO, state.elem, false,
                        state.sweepHits, SWEEP_MAX_HITS, SWEEP_SUBSEQUENT_MULT);
                ctx.combat().dealElementalAoE(ctx, state.tornadoB, SWEEP_DAMAGE_RADIUS,
                        ctx.bombMult() * SWEEP_MULT_RATIO, state.elem, false,
                        state.sweepHits, SWEEP_MAX_HITS, SWEEP_SUBSEQUENT_MULT);
            }
            if (execTick % 12 == 0) {
                playRangeSound(w, state.groundCenter, Sound.ENTITY_PHANTOM_FLAP, 0.65f, 1.35f, 65.0);
            }

            if (execTick >= CONVERGE_TICK) {
                triggerVortexCollision(ctx, state);
            }
        } else {
            // Cột gió hợp nhất bùng lên sau va chạm trong 6 tick recovery
            int post = execTick - CONVERGE_TICK;
            double colFrac = post / (double) Math.max(1, FINISH_TICK - CONVERGE_TICK);
            double rTop = OUTDOOR_TOP_RADIUS + 1.8 * colFrac;
            double stepProg = (execTick % LAYER_STEP_TICKS) / (double) LAYER_STEP_TICKS;
            renderSteppedVortexFunnel(w, state.groundCenter, state.elem, OUTDOOR_LAYER_SLOTS,
                    OUTDOOR_FUNNEL_HEIGHT + 4.5 * colFrac, OUTDOOR_BOT_RADIUS + 0.5, rTop, stepProg, state.baseAngle, execTick, false);
        }

        if (execTick >= FINISH_TICK) {
            state.finished = true;
            ACTIVE_CASTS.remove(ownerId, state);
            ctx.finishSkill();
        }
    }

    private static double computeHelixRadius(double u, double startR, double peakR, double expandFrac) {
        if (expandFrac > 1e-4 && u < expandFrac) {
            double p = u / expandFrac;
            double smooth = p * p * (3.0 - 2.0 * p);
            return startR + (peakR - startR) * smooth;
        }
        double p = Math.min(1.0, (u - expandFrac) / Math.max(1e-4, 1.0 - expandFrac));
        if (p < 0.90) {
            double k = p / 0.90;
            return peakR * (1.0 - k * 0.92); // khép mượt từ đỉnh r -> 0.08*r
        }
        double snap = (p - 0.90) / 0.10;
        return peakR * 0.08 * (1.0 - snap);
    }

    /**
     * Render phễu nón ngược theo đúng cơ chế trượt ngang + leo tầng:
     * ở p=1.0, mọi hạt tầng k đặt khít lên đúng tọa độ của hạt cũ trên tầng k+1.
     */
    private void renderSteppedVortexFunnel(World w, Location base, DragonElement elem, int[] layerSlots,
                                           double height, double rBot, double rTop, double stepProg,
                                           double baseAngleOffset, int tick, boolean mini) {
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        int layers = layerSlots.length;
        double topFracMax = 1.0 / Math.max(1, layers - 1);

        for (int k = 0; k < layers; k++) {
            int count = layerSlots[k];
            double h0 = k / (double) (layers - 1);
            double h1 = (k < layers - 1) ? ((k + 1) / (double) (layers - 1)) : (1.0 + topFracMax * 0.85);
            double h = h0 + (h1 - h0) * stepProg;

            double r = (h <= 1.0)
                    ? (rBot + (rTop - rBot) * Math.pow(h, 1.12))
                    : (rTop + (h - 1.0) * (mini ? 2.4 : 4.2));
            double y = base.getY() + h * height;

            Color dotCol = (k <= 1) ? secCol : (k >= layers - 1 ? secCol : mainCol);
            float baseSize = (float) ((mini ? 0.90 : 1.20) + (h0 * (mini ? 0.45 : 0.65)));
            if (k == layers - 1) {
                baseSize = (float) Math.max(0.55, baseSize * (1.0 - stepProg * 0.50));
            }

            double layerAng = baseAngleOffset + k * LAYER_SWIRL_STEP;
            double slotStep = (Math.PI * 2.0) / count;
            boolean nextDoubles = (k < layers - 1) && (layerSlots[k + 1] == count * 2);

            for (int j = 0; j < count; j++) {
                double theta = layerAng + j * slotStep + LAYER_SWIRL_STEP * stepProg;
                Location pt = new Location(w,
                        base.getX() + Math.cos(theta) * r,
                        y,
                        base.getZ() + Math.sin(theta) * r);
                ctxDust(w, pt, (j + k) % 3 == 0 ? secCol : dotCol, baseSize);

                // Tại tầng nhân đôi mật độ, sinh thêm hạt lấp khe từ trung điểm để khi lên tầng trên không bị nháy
                if (nextDoubles) {
                    double midTheta = layerAng + (j + 0.5) * slotStep + LAYER_SWIRL_STEP * stepProg;
                    Location fillPt = new Location(w,
                            base.getX() + Math.cos(midTheta) * r,
                            y,
                            base.getZ() + Math.sin(midTheta) * r);
                    float growSize = (float) (baseSize * (0.52 + 0.48 * stepProg));
                    ctxDust(w, fillPt, secCol, growSize);
                }

                // Khói gió mềm thưa ở 2 tầng đỉnh để tạo độ dày không khí mà không che mất hướng hạt
                if (k >= layers - 2 && ((j + tick) % 4 == 0)) {
                    w.spawnParticle(Particle.CLOUD, pt, 1, 0.08, 0.05, 0.08, 0.01, null, true);
                }
            }
        }

        if (tick % 8 == 0) {
            w.spawnParticle(Particle.SWEEP_ATTACK, base.clone().add(0, height * 0.25, 0),
                    1, mini ? 0.45 : 0.75, 0.35, mini ? 0.45 : 0.75, 0.0, null, true);
        }
    }

    private void ctxDust(World w, Location loc, Color col, float size) {
        w.spawnParticle(Particle.DUST, loc, 1, 0.03, 0.03, 0.03, 0.0,
                new Particle.DustOptions(col, size), true);
    }

    private void spawnWingDownwashRing(World w, Location dragonPos, DragonElement elem, int tick) {
        Color secCol = DragonConfig.secondaryColor(elem);
        double dropY = dragonPos.getY() - 2.0;
        int pts = 18;
        double r = 3.2 + (tick % 12 == 0 ? 1.4 : 0.4);
        for (int i = 0; i < pts; i++) {
            double a = (Math.PI * 2.0 * i) / pts + tick * 0.25;
            Location pt = new Location(w,
                    dragonPos.getX() + Math.cos(a) * r,
                    dropY,
                    dragonPos.getZ() + Math.sin(a) * r);
            w.spawnParticle(Particle.CLOUD, pt, 1, 0.15, 0.08, 0.15, 0.05, null, true);
            if (i % 2 == 0) ctxDust(w, pt, secCol, 1.55f);
        }
    }

    private void spawnGroundSwirlRing(World w, Location center, double radius, DragonElement elem) {
        if (radius < 0.8) return;
        Color mainCol = DragonConfig.primaryColor(elem);
        int pts = 8;
        double phase = System.currentTimeMillis() * 0.008;
        for (int i = 0; i < pts; i++) {
            double a = phase + i * (Math.PI * 2.0 / pts);
            Location p = new Location(w,
                    center.getX() + Math.cos(a) * radius,
                    center.getY() + 0.25,
                    center.getZ() + Math.sin(a) * radius);
            ctxDust(w, p, mainCol, 1.15f);
        }
    }

    private void triggerVortexCollision(DragonContext ctx, CastState state) {
        state.collided = true;
        World w = state.world;
        Location c = state.groundCenter;

        ctx.vfx().spawnHeavyImpact(w, c, state.elem, 1.75, false, false);
        playRangeSound(w, c, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 0.62f, 75.0);
        playRangeSound(w, c, Sound.ENTITY_GENERIC_EXPLODE, 0.72f, 1.25f, 75.0);

        // Vòng gió bung ngang mặt đất + cột hất tung
        Color mainCol = DragonConfig.primaryColor(state.elem);
        Color secCol = DragonConfig.secondaryColor(state.elem);
        for (int i = 0; i < 28; i++) {
            double a = (Math.PI * 2.0 * i) / 28.0;
            Location ring = c.clone().add(Math.cos(a) * 2.2, 0.5, Math.sin(a) * 2.2);
            w.spawnParticle(Particle.CLOUD, ring, 1, Math.cos(a) * 0.35, 0.15, Math.sin(a) * 0.35, 0.28, null, true);
            ctxDust(w, ring, (i % 2 == 0) ? mainCol : secCol, 2.0f);
        }
        w.spawnParticle(Particle.SWEEP_ATTACK, c.clone().add(0, 1.6, 0), 3, 1.4, 0.8, 1.4, 0.0, null, true);

        List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, c, COLLIDE_BURST_RADIUS,
                ctx.bombMult() * COLLIDE_BURST_MULT, state.elem, false, null, 1, 1.0);
        for (LivingEntity le : hit) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;
            Vector v = le.getVelocity();
            double damp = 1.0 - 0.55 * resist;
            le.setVelocity(new Vector(v.getX() * damp, Math.max(v.getY(), 0.58 * resist), v.getZ() * damp));
        }
    }

    private void pullEntitiesToward(DragonContext ctx, Location eye, Location center, double pullR, double strength) {
        List<LivingEntity> nearby = ctx.combat().getNearbyEnemies(ctx.owner(), eye, pullR);
        for (LivingEntity le : nearby) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;

            Vector toEye = eye.toVector().subtract(le.getLocation().toVector()).setY(0);
            Vector toCenter = center.toVector().subtract(le.getLocation().toVector()).setY(0);
            if (toEye.lengthSquared() < 0.20 && toCenter.lengthSquared() < 0.25) continue;

            Vector dirEye = toEye.lengthSquared() > 1e-4 ? toEye.normalize() : new Vector(0, 0, 0);
            Vector dirCenter = toCenter.lengthSquared() > 1e-4 ? toCenter.normalize() : new Vector(0, 0, 0);
            Vector swirl = new Vector(-dirEye.getZ(), 0, dirEye.getX());

            Vector delta = dirEye.multiply(0.55).add(dirCenter.multiply(0.45)).add(swirl.multiply(0.25));
            if (delta.lengthSquared() > 1e-4) delta.normalize().multiply(strength * resist);

            Vector cur = le.getVelocity();
            double nx = cur.getX() + delta.getX();
            double nz = cur.getZ() + delta.getZ();
            double hLen = Math.hypot(nx, nz);
            double maxAllowed = Math.max(PULL_MAX_HORIZ_SPEED, Math.hypot(cur.getX(), cur.getZ()));
            if (hLen > maxAllowed) {
                double scale = maxAllowed / hLen;
                nx *= scale;
                nz *= scale;
            }
            double ny = Math.max(cur.getY(), le.isOnGround() ? 0.08 * resist : cur.getY());
            le.setVelocity(new Vector(nx, ny, nz));
        }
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
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        Location center = ctx.skillTargetCenter().clone();
        center.setY(ctx.flight().findGroundY(w, center.getX(), center.getY() + 2.5, center.getZ()));
        double baseAng = ctx.rng().nextDouble() * Math.PI * 2.0;
        Map<UUID, Integer> sweepHits = new HashMap<>();
        final int total = 34;

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || !w.equals(ctx.world())) {
                    cancel();
                    return;
                }
                t++;
                double u = Math.min(1.0, t / (double) total);
                double r = computeHelixRadius(u, 1.4, 3.6, 0.25);
                double ang = baseAng + Math.PI * 2.0 * 1.15 * u;
                double stepProg = (t % LAYER_STEP_TICKS) / (double) LAYER_STEP_TICKS;

                Location pA = center.clone().add(Math.cos(ang) * r, 0, Math.sin(ang) * r);
                pA.setY(ctx.flight().findGroundY(w, pA.getX(), center.getY() + 3.0, pA.getZ()));
                Location pB = center.clone().add(Math.cos(ang + Math.PI) * r, 0, Math.sin(ang + Math.PI) * r);
                pB.setY(ctx.flight().findGroundY(w, pB.getX(), center.getY() + 3.0, pB.getZ()));

                renderSteppedVortexFunnel(w, pA, ctx.elem(), INDOOR_LAYER_SLOTS,
                        INDOOR_FUNNEL_HEIGHT, INDOOR_BOT_RADIUS, INDOOR_TOP_RADIUS, stepProg, baseAng, t, true);
                renderSteppedVortexFunnel(w, pB, ctx.elem(), INDOOR_LAYER_SLOTS,
                        INDOOR_FUNNEL_HEIGHT, INDOOR_BOT_RADIUS, INDOOR_TOP_RADIUS, stepProg, baseAng + Math.PI, t, true);

                if (t % 2 == 0) {
                    pullEntitiesToward(ctx, pA, center, PULL_RADIUS_INDOOR, 0.26);
                    pullEntitiesToward(ctx, pB, center, PULL_RADIUS_INDOOR, 0.26);
                }
                if (t % 8 == 0 && t < total) {
                    ctx.combat().dealElementalAoE(ctx, pA, 2.8, scaled * 0.25, ctx.elem(), false, sweepHits, 2, 0.50);
                    ctx.combat().dealElementalAoE(ctx, pB, 2.8, scaled * 0.25, ctx.elem(), false, sweepHits, 2, 0.50);
                }
                if (t >= total) {
                    cancel();
                    ctx.vfx().spawnHeavyImpact(w, center, ctx.elem(), 0.95, true);
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center, 4.2, scaled * 0.65, ctx.elem(), false, null, 1, 1.0);
                    for (LivingEntity le : hit) {
                        if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
                        double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
                        if (resist <= 0.01) continue;
                        le.setVelocity(le.getVelocity().add(new Vector(0, 0.48 * resist, 0)));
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
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (1.4 * countScale);
        Location strike = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 4.5, 0, (ctx.rng().nextDouble() - 0.5) * 4.5);
        strike.setY(ctx.flight().findGroundY(w, strike.getX(), ctx.skillTargetCenter().getY() + 2.5, strike.getZ()));
        double baseAng = ctx.rng().nextDouble() * Math.PI * 2.0;

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || !w.equals(ctx.world())) {
                    cancel();
                    return;
                }
                t++;
                double stepProg = (t % LAYER_STEP_TICKS) / (double) LAYER_STEP_TICKS;
                renderSteppedVortexFunnel(w, strike, elem, INDOOR_LAYER_SLOTS,
                        INDOOR_FUNNEL_HEIGHT, INDOOR_BOT_RADIUS, INDOOR_TOP_RADIUS, stepProg, baseAng, t, true);

                if (t % 4 == 0 && t < 28) {
                    pullEntitiesToward(ctx, strike, strike, PULL_RADIUS_INDOOR, 0.24);
                }
                if (t >= 30) {
                    cancel();
                    ctx.vfx().spawnHeavyImpact(w, strike, elem, 0.78, true);
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, strike, 3.8, scaled, elem, false, null, 1, 1.0);
                    for (LivingEntity le : hit) {
                        if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
                        double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
                        if (resist <= 0.01) continue;
                        le.setVelocity(le.getVelocity().add(new Vector(0, 0.50 * resist, 0)));
                    }
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }
}