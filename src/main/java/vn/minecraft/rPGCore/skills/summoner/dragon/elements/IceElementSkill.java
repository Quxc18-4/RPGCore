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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class IceElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int WINDUP_END_TICK = 14;         // 0.00 -> 0.70s: tụ hàn tại chỗ, vặn nhẹ -35°
    private static final int SPIN_END_TICK = 38;           // 0.70 -> 1.90s: xoay đủ 2 vòng & phóng 8 gai băng
    private static final int FINISHER_LAUNCH_TICK = 41;    // 2.05s: phóng Đại Gai Băng kết liễu xuống tâm
    private static final int FINISH_TICK = 52;             // 2.60s: giữ dáng sau khi đại gai cắm đất (t=47)

    // Bố cục đứng yên tại 1 điểm trên orbit
    private static final double MIN_HOVER_HEIGHT = 12.0;
    private static final double TARGET_SEARCH_RADIUS = 8.5;
    private static final double WINDUP_TWIST_RAD = Math.toRadians(-35.0);
    private static final double SPIN_TOTAL_RAD = Math.toRadians(720.0 + 35.0); // từ -35° -> +720° (về đúng hướng tâm)

    // Cân bằng sát thương (0.50 * [1 + 0.40 + 0.40] + 0.65 = 1.55x bombMult)
    private static final double VOLLEY_DAMAGE_MULT = 0.50;
    private static final double VOLLEY_RADIUS = 3.2;
    private static final int VOLLEY_MAX_HITS = 3;
    private static final double VOLLEY_DECAY = 0.40;
    private static final int VOLLEY_SLOW_TICKS = 40;       // 2.0s (-60% tốc chạy Player / Slow IV trên mob, amp=3)

    private static final double FINISHER_DAMAGE_MULT = 0.65;
    private static final double FINISHER_RADIUS = 5.0;
    private static final int FINISHER_SLOW_TICKS = 50;     // 2.5s (-60% tốc chạy Player / Slow IV trên mob, amp=3)
    private static final double ICE_SLOW_PERCENT = 0.60;   // < 1.0 để tránh khóa nhảy JUMP_BOOST 250

    private static final Color ICE_CORE_WHITE = Color.fromRGB(220, 248, 255);
    private static final Color ICE_DEEP_BLUE = Color.fromRGB(85, 190, 255);

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location startPos;
        final Location anchorPos;
        final Location groundCenter;
        final Vector baseFlatDir;

        final Map<UUID, Integer> volleyHits = new HashMap<>();
        final Map<UUID, Integer> finisherHits = new HashMap<>();
        final Set<UUID> prioritizedTargets = new HashSet<>();

        int shotIdx = 0;
        boolean finisherLaunched = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location startPos, Location anchorPos,
                  Location groundCenter, Vector baseFlatDir) {
            this.world = world;
            this.elem = elem;
            this.startPos = startPos;
            this.anchorPos = anchorPos;
            this.groundCenter = groundCenter;
            this.baseFlatDir = baseFlatDir;
        }
    }

    @Override public ElemKind kind() { return ElemKind.ICE; }
    @Override public String displayName() { return "Hàn Băng Phi Kích"; }
    @Override public double telegraphRadius() { return TARGET_SEARCH_RADIUS; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        // Đứng ngay vị trí hiện tại trên orbit, chỉ nâng độ cao tối thiểu để phóng gai chúc thẳng xuống
        Location base;
        if (ctx.currentPos() != null) {
            base = ctx.currentPos().clone();
        } else {
            Vector flatDir = normalizeFlat(dir);
            base = g.clone().subtract(flatDir.clone().multiply(DragonConfig.ORBIT_RADIUS));
            base.setY(g.getY() + 15.0);
        }
        double minY = g.getY() + MIN_HOVER_HEIGHT;
        double targetY = Math.min(maxY, Math.max(base.getY(), minY));
        return new Location(g.getWorld(), base.getX(), targetY, base.getZ(), 0f, 0f);
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) {
        if (ctx.currentPos() == null || ctx.skillTargetCenter() == null) return normalizeFlat(ctx.skillDir());
        Vector toCenter = ctx.skillTargetCenter().toVector().subtract(ctx.currentPos().toVector()).setY(0);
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

            playRangeSound(w, created.anchorPos, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.72f, 1.25f, 80.0);
            playRangeSound(w, created.anchorPos, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.85f, 1.20f, 80.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        Color mainCol = DragonConfig.primaryColor(state.elem);

        // PHA 1: Đứng yên tại điểm orbit, nâng nhẹ lấy thế & tụ vòng băng
        if (execTick <= WINDUP_END_TICK) {
            double u = execTick / (double) WINDUP_END_TICK;
            double ease = ctx.flight().easeInOutQuad(u);
            Location hover = ctx.flight().lerpLocation(state.startPos, state.anchorPos, ease)
                    .add(0, Math.sin(u * Math.PI) * 0.55, 0);
            Vector face = rotateFlatY(state.baseFlatDir, WINDUP_TWIST_RAD * ease);
            float pitch = (float) (6.0 + 20.0 * ease);

            ctx.moveMainWithPitch(hover, face, pitch, 0.42f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick >= 6);

            spawnFrostHalo(w, hover, 2.2 + 1.4 * ease, execTick * 0.35, 10, mainCol, false);
            if (execTick % 2 == 0) {
                renderTargetTelegraph(ctx, w, state.groundCenter, hover, mainCol);
            }
            if (execTick == 10) {
                playRangeSound(w, hover, Sound.BLOCK_GLASS_STEP, 0.80f, 1.45f, 75.0);
                playRangeSound(w, hover, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.55f, 1.45f, 80.0);
            }
            return;
        }

        // PHA 2: Xoay 2 vòng tại chỗ & liên tục phóng 8 gai băng 3D xuống thẳng mục tiêu
        if (execTick <= SPIN_END_TICK) {
            int spinLen = Math.max(1, SPIN_END_TICK - WINDUP_END_TICK);
            double u = (execTick - WINDUP_END_TICK) / (double) spinLen;
            // Pha trộn linear + smoothstep để tốc độ xoay không bị khựng đầu/cuối
            double spinFrac = 0.60 * u + 0.40 * (u * u * (3.0 - 2.0 * u));
            double spinAngle = WINDUP_TWIST_RAD + SPIN_TOTAL_RAD * spinFrac;
            Vector spinDir = rotateFlatY(state.baseFlatDir, spinAngle);

            Location hover = state.anchorPos.clone().add(0, Math.sin(execTick * 0.45) * 0.30, 0);
            ctx.moveMainWithPitch(hover, spinDir, -26.0f, 0.55f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            // Vòng bão tuyết xoay quanh rồng khi quật đuôi
            spawnFrostHalo(w, hover, 3.8, execTick * 0.65, 14, mainCol, true);
            if (execTick == WINDUP_END_TICK + 1 || execTick == WINDUP_END_TICK + 12) {
                playRangeSound(w, hover, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.85f, 1.15f, 80.0);
            }

            if (execTick >= 16 && execTick <= 37 && (execTick - 16) % 3 == 0) {
                Location origin = resolveLanceOrigin(ctx, hover, spinDir);
                Location strike = pickStrikeLocation(ctx, w, state, state.shotIdx);
                state.shotIdx++;

                spawnIceLance(ctx, origin, strike, ctx.bombMult() * VOLLEY_DAMAGE_MULT, state.elem,
                        state.volleyHits, VOLLEY_MAX_HITS, VOLLEY_DECAY, VOLLEY_RADIUS,
                        VOLLEY_SLOW_TICKS, false, false);
                playRangeSound(w, origin, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.72f,
                        1.25f + ctx.rng().nextFloat() * 0.25f, 80.0);
            }
            return;
        }

        // PHA 3: Dừng xoay khóa hướng về tâm, tụ lõi băng & phóng Đại Gai Băng kết liễu
        Location hover = state.anchorPos.clone().add(0, Math.sin(execTick * 0.25) * 0.18, 0);
        double recFrac = Math.min(1.0, Math.max(0.0, (execTick - FINISHER_LAUNCH_TICK) / (double) Math.max(1, FINISH_TICK - FINISHER_LAUNCH_TICK)));
        float pitch = (execTick <= FINISHER_LAUNCH_TICK) ? -38.0f : (float) (-38.0 + 30.0 * recFrac);
        ctx.moveMainWithPitch(hover, state.baseFlatDir, pitch, 0.40f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick <= FINISHER_LAUNCH_TICK + 2);

        if (execTick < FINISHER_LAUNCH_TICK) {
            Location chargePt = hover.clone().add(state.baseFlatDir.clone().multiply(2.8)).add(0, -1.0, 0);
            w.spawnParticle(Particle.END_ROD, chargePt, 6, 0.45, 0.45, 0.45, 0.08, null, true);
            w.spawnParticle(Particle.SNOWFLAKE, chargePt, 8, 0.65, 0.65, 0.65, 0.06, null, true);
            spawnDustForced(w, chargePt, ICE_CORE_WHITE, 2.5f);
            if (execTick == SPIN_END_TICK + 1) {
                playRangeSound(w, chargePt, Sound.BLOCK_BEACON_ACTIVATE, 0.75f, 1.50f, 80.0);
            }
        } else if (!state.finisherLaunched) {
            state.finisherLaunched = true;
            Location giantOrigin = hover.clone().add(state.baseFlatDir.clone().multiply(2.6)).add(0, -1.2, 0);
            spawnIceLance(ctx, giantOrigin, state.groundCenter.clone(),
                    ctx.bombMult() * FINISHER_DAMAGE_MULT, state.elem,
                    state.finisherHits, 1, 1.0, FINISHER_RADIUS,
                    FINISHER_SLOW_TICKS, false, true);
            playRangeSound(w, giantOrigin, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.90f, 0.85f, 85.0);
            playRangeSound(w, giantOrigin, Sound.BLOCK_GLASS_BREAK, 0.88f, 0.75f, 85.0);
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

        Location rawStart = (ctx.currentPos() != null) ? ctx.currentPos() : ctx.skillStagingPos();
        Location startPos = new Location(w, rawStart.getX(), rawStart.getY(), rawStart.getZ(), 0f, 0f);

        Location rawAnchor = ctx.skillStagingPos();
        double maxY = w.getMaxHeight() - 6.0;
        double anchorY = Math.min(maxY, Math.max(rawAnchor.getY(), gY + MIN_HOVER_HEIGHT));
        Location anchorPos = new Location(w, startPos.getX(), anchorY, startPos.getZ(), 0f, 0f);

        Vector toCenter = groundCenter.toVector().subtract(anchorPos.toVector()).setY(0);
        Vector baseFlatDir = (toCenter.lengthSquared() > 1e-2)
                ? toCenter.normalize()
                : normalizeFlat(ctx.skillDir());

        return new CastState(w, ctx.elem(), startPos, anchorPos, groundCenter, baseFlatDir);
    }

    private Location resolveLanceOrigin(DragonContext ctx, Location hover, Vector spinDir) {
        Location tail = ctx.tailTipPos();
        if (tail != null && tail.getWorld() != null && tail.getWorld().equals(hover.getWorld())
                && tail.distanceSquared(hover) <= 144.0) {
            return tail.clone();
        }
        return hover.clone().add(spinDir.clone().multiply(-3.2)).add(0, -0.8, 0);
    }

    private Location pickStrikeLocation(DragonContext ctx, World w, CastState state, int shotIdx) {
        List<LivingEntity> enemies = ctx.combat().getNearbyEnemies(ctx.owner(), state.groundCenter, TARGET_SEARCH_RADIUS);
        List<LivingEntity> valid = new ArrayList<>();
        List<LivingEntity> unhit = new ArrayList<>();
        for (LivingEntity le : enemies) {
            if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
            valid.add(le);
            if (!state.prioritizedTargets.contains(le.getUniqueId())) unhit.add(le);
        }

        double tx, tz;
        if (!unhit.isEmpty()) {
            LivingEntity chosen = unhit.get(ctx.rng().nextInt(unhit.size()));
            state.prioritizedTargets.add(chosen.getUniqueId());
            tx = chosen.getLocation().getX() + (ctx.rng().nextDouble() - 0.5) * 0.8;
            tz = chosen.getLocation().getZ() + (ctx.rng().nextDouble() - 0.5) * 0.8;
        } else if (!valid.isEmpty()) {
            LivingEntity chosen = valid.get(ctx.rng().nextInt(valid.size()));
            tx = chosen.getLocation().getX() + (ctx.rng().nextDouble() - 0.5) * 1.4;
            tz = chosen.getLocation().getZ() + (ctx.rng().nextDouble() - 0.5) * 1.4;
        } else {
            double ang = (Math.PI * 2.0 * shotIdx) / 8.0 + ctx.rng().nextDouble() * 0.35;
            double r = 2.6 + (shotIdx % 2) * 3.4;
            tx = state.groundCenter.getX() + Math.cos(ang) * r;
            tz = state.groundCenter.getZ() + Math.sin(ang) * r;
        }
        double ty = ctx.flight().findGroundY(w, tx, state.groundCenter.getY() + 6.0, tz);
        return new Location(w, tx, ty, tz, 0f, 0f);
    }

    private void spawnIceLance(DragonContext ctx, Location from, Location impact, double baseMult,
                               DragonElement elem, Map<UUID, Integer> hitCounter, int maxHits, double decay,
                               double aoeRadius, int slowTicks, boolean mini, boolean giant) {
        World w = impact.getWorld();
        if (w == null) return;
        Location start = new Location(w, from.getX(), from.getY(), from.getZ(), 0f, 0f);
        Location end = new Location(w, impact.getX(), impact.getY(), impact.getZ(), 0f, 0f);

        int total = giant ? 6 : (mini ? 6 : 7);
        Color col = DragonConfig.primaryColor(elem);
        Vector rawDir = end.toVector().subtract(start.toVector());
        Vector flightDir = rawDir.lengthSquared() > 1e-4 ? rawDir.normalize() : new Vector(0, -1, 0);

        Vector rawTilt = flightDir.clone().crossProduct(new Vector(0, 1, 0));
        Vector tiltAxis = (rawTilt.lengthSquared() < 1e-4) ? new Vector(1, 0, 0) : rawTilt.normalize();

        float dx = (float) flightDir.getX();
        float dy = Math.max(-0.9999f, Math.min(0.9999f, (float) flightDir.getY()));
        float dz = (float) flightDir.getZ();
        float yawRad = (float) Math.atan2(dx, dz);
        float pitchRad = (float) -Math.asin(dy);

        float coreW = giant ? 0.56f : (mini ? 0.22f : 0.30f);
        float coreL = giant ? 4.4f : (mini ? 1.8f : 2.6f);
        Material coreMat = giant ? Material.BLUE_ICE
                : (ctx.rng().nextBoolean() ? Material.PACKED_ICE : Material.BLUE_ICE);

        BlockDisplay coreBd = spawnCleanDisplay(ctx, w, start, coreMat);
        BlockDisplay shellBd = giant ? spawnCleanDisplay(ctx, w, start, Material.LIGHT_BLUE_STAINED_GLASS) : null;
        applySpearTransform(coreBd, coreW, coreL, yawRad, pitchRad, 0f);
        if (shellBd != null) applySpearTransform(shellBd, 0.94f, 4.85f, yawRad, pitchRad, 0.78f);

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;

            private void removeDisplays() {
                if (coreBd.isValid()) coreBd.remove();
                if (shellBd != null && shellBd.isValid()) shellBd.remove();
            }

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world())) {
                    removeDisplays();
                    cancel();
                    return;
                }
                step++;
                Location pos = ctx.flight().lerpLocation(start, end, step / (double) total);
                Location cleanPos = new Location(w, pos.getX(), pos.getY(), pos.getZ(), 0f, 0f);
                coreBd.teleport(cleanPos);
                coreBd.setRotation(0f, 0f);
                applySpearTransform(coreBd, coreW, coreL, yawRad, pitchRad, step * (giant ? 0.35f : 0.55f));
                if (shellBd != null && shellBd.isValid()) {
                    shellBd.teleport(cleanPos);
                    shellBd.setRotation(0f, 0f);
                    applySpearTransform(shellBd, 0.94f, 4.85f, yawRad, pitchRad, -step * 0.52f);
                }

                w.spawnParticle(Particle.SNOWFLAKE, pos, giant ? 14 : (mini ? 4 : 7),
                        giant ? 0.45 : 0.16, giant ? 0.45 : 0.16, giant ? 0.45 : 0.16, 0.03, null, true);
                w.spawnParticle(Particle.END_ROD, pos, giant ? 5 : 2,
                        giant ? 0.25 : 0.10, giant ? 0.25 : 0.10, giant ? 0.25 : 0.10, 0.02, null, true);
                spawnDustForced(w, pos, giant ? ICE_CORE_WHITE : col, giant ? 2.5f : (mini ? 1.5f : 2.1f));

                if (step >= total) {
                    removeDisplays();
                    cancel();

                    Material spikeMat = giant ? Material.BLUE_ICE
                            : (ctx.rng().nextBoolean() ? Material.PACKED_ICE : Material.BLUE_ICE);
                    ctx.vfx().spawnTempSpikeDisplay(ctx, end.clone().add(0, -0.35, 0), spikeMat,
                            giant ? 0.95f : (mini ? 0.34f : 0.55f),
                            giant ? 5.2f : (mini ? 2.1f : 3.4f),
                            giant ? 0.22f : 0.42f,
                            tiltAxis,
                            giant ? 52 : (mini ? 34 : 40));

                    BlockData iceBreak = spikeMat.createBlockData();
                    w.spawnParticle(Particle.BLOCK, end.clone().add(0, 0.5, 0), giant ? 22 : (mini ? 6 : 10),
                            giant ? 1.1 : 0.45, 0.55, giant ? 1.1 : 0.45, 0.22, iceBreak, true);
                    w.spawnParticle(Particle.SNOWFLAKE, end.clone().add(0, 0.7, 0), giant ? 26 : (mini ? 6 : 12),
                            giant ? 1.4 : 0.65, 0.85, giant ? 1.4 : 0.65, 0.14, null, true);
                    if (giant) {
                        w.spawnParticle(Particle.EXPLOSION, end.clone().add(0, 0.8, 0), 1, 0, 0, 0, 0, null, true);
                        spawnFrostNovaRing(ctx, end, elem, aoeRadius);
                        playRangeSound(w, end, Sound.BLOCK_GLASS_BREAK, 0.95f, 0.65f, 85.0);
                        playRangeSound(w, end, Sound.ENTITY_GENERIC_EXPLODE, 0.78f, 1.35f, 85.0);
                        playRangeSound(w, end, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.82f, 0.80f, 80.0);
                    } else {
                        playRangeSound(w, end, Sound.BLOCK_GLASS_BREAK, mini ? 0.48f : 0.68f,
                                1.15f + ctx.rng().nextFloat() * 0.25f, mini ? 34.0 : 75.0);
                    }

                    ctx.vfx().spawnHeavyImpact(w, end, elem, giant ? 1.55 : (mini ? 0.75 : 1.05), mini);
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, end, aoeRadius,
                            baseMult, elem, false, hitCounter, maxHits, decay);
                    for (LivingEntity le : hit) {
                        if (!le.isValid() || le.isDead() || !CombatManager.canTarget(ctx.owner(), le)) continue;
                        StatusEffectManager.applySlow(
                                le,
                                StatusEffectManager.EffectSource.debuff("summoner_dragon_ice", ctx.level(), ctx.owner()),
                                slowTicks, ICE_SLOW_PERCENT, 3
                        );
                    }
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }

    private void spawnFrostNovaRing(DragonContext ctx, Location center, DragonElement elem, double maxRadius) {
        World w = center.getWorld();
        if (w == null) return;
        Color mainCol = DragonConfig.primaryColor(elem);
        ctx.trackTask(new BukkitRunnable() {
            int step = 0;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()
                        || !w.equals(ctx.world()) || step >= 4) {
                    cancel();
                    return;
                }
                double r = 1.6 + (maxRadius - 1.6) * (step / 3.0);
                int pts = 18 + step * 6;
                for (int i = 0; i < pts; i++) {
                    double a = (Math.PI * 2.0 * i) / pts;
                    double x = center.getX() + Math.cos(a) * r;
                    double z = center.getZ() + Math.sin(a) * r;
                    double y = ctx.flight().findGroundY(w, x, center.getY() + 4.5, z) + 0.35;
                    Location pt = new Location(w, x, y, z);
                    spawnDustForced(w, pt, (i % 2 == 0) ? ICE_CORE_WHITE : mainCol, 1.95f);
                    if (i % 2 == 0) w.spawnParticle(Particle.SNOWFLAKE, pt, 1, 0.15, 0.15, 0.15, 0.04, null, true);
                }
                step++;
            }
        }.runTaskTimer(ctx.plugin(), 0L, 2L));
    }

    private void spawnFrostHalo(World w, Location center, double radius, double phaseRad,
                                int pts, Color mainCol, boolean spinningBurst) {
        for (int i = 0; i < pts; i++) {
            double a = phaseRad + (Math.PI * 2.0 * i) / pts;
            double yOff = Math.sin(a * 2.0 + phaseRad) * (spinningBurst ? 0.65 : 0.35);
            Location pt = center.clone().add(Math.cos(a) * radius, yOff, Math.sin(a) * radius);
            spawnDustForced(w, pt, (i % 2 == 0) ? ICE_CORE_WHITE : mainCol, spinningBurst ? 1.85f : 1.55f);
            if (spinningBurst && i % 2 == 0) {
                w.spawnParticle(Particle.SNOWFLAKE, pt, 1, 0.18, 0.18, 0.18, 0.04, null, true);
            } else if (!spinningBurst && i % 3 == 0) {
                w.spawnParticle(Particle.END_ROD, pt, 1, 0.06, 0.06, 0.06, 0.01, null, true);
            }
        }
        if (spinningBurst) {
            w.spawnParticle(Particle.CLOUD, center.clone().add(0, -0.4, 0), 2, 1.8, 0.35, 1.8, 0.03, null, true);
        }
    }

    private void renderTargetTelegraph(DragonContext ctx, World w, Location center, Location dragonPos, Color mainCol) {
        int pts = 18;
        for (int i = 0; i < pts; i++) {
            double a = (Math.PI * 2.0 * i) / pts;
            double x = center.getX() + Math.cos(a) * TARGET_SEARCH_RADIUS;
            double z = center.getZ() + Math.sin(a) * TARGET_SEARCH_RADIUS;
            double y = ctx.flight().findGroundY(w, x, center.getY() + 5.0, z) + 0.28;
            spawnDustForced(w, new Location(w, x, y, z), (i % 2 == 0) ? ICE_DEEP_BLUE : mainCol, 1.45f);
        }
        for (int i = 2; i <= 8; i += 2) {
            Location pt = ctx.flight().lerpLocation(dragonPos, center, i / 10.0);
            spawnDustForced(w, pt, ICE_CORE_WHITE, 1.35f);
        }
    }

    private BlockDisplay spawnCleanDisplay(DragonContext ctx, World w, Location loc, Material mat) {
        Location clean = new Location(w, loc.getX(), loc.getY(), loc.getZ(), 0f, 0f);
        BlockDisplay bd = w.spawn(clean, BlockDisplay.class, d -> {
            d.setBlock(mat.createBlockData());
            d.setRotation(0f, 0f);
            d.setBillboard(Display.Billboard.FIXED);
            d.setPersistent(false);
            d.setTeleportDuration(1);
            d.setViewRange(2.0f);
            d.setShadowRadius(0.0f);
            d.setShadowStrength(0.0f);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(ctx.plugin(), ctx.owner().getUniqueId().toString()));
        });
        ctx.trackTempEntity(bd);
        return bd;
    }

    private static void applySpearTransform(BlockDisplay bd, float thickness, float length,
                                            float yawRad, float pitchRad, float rollRad) {
        Quaternionf rot = new Quaternionf().rotateY(yawRad).rotateX(pitchRad).rotateZ(rollRad);
        Vector3f trans = rot.transform(new Vector3f(-thickness * 0.5f, -thickness * 0.5f, -length * 0.5f));
        bd.setInterpolationDelay(0);
        bd.setInterpolationDuration(1);
        bd.setTransformation(new Transformation(trans, rot, new Vector3f(thickness, thickness, length), new Quaternionf()));
    }

    private void spawnDustForced(World w, Location loc, Color color, float size) {
        w.spawnParticle(Particle.DUST, loc, 1, 0.05, 0.05, 0.05, 0.0,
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
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * 0.85;
        int count = ctx.miniDragons().isEmpty() ? 4 : Math.min(6, ctx.miniCount() + 2);
        Map<UUID, Integer> indoorHits = new HashMap<>();
        Location center = ctx.skillTargetCenter();

        for (int i = 0; i < count; i++) {
            Location src = ctx.miniDragons().isEmpty()
                    ? center.clone().add((ctx.rng().nextDouble() - 0.5) * 4.5, 5.5, (ctx.rng().nextDouble() - 0.5) * 4.5)
                    : ctx.miniDragons().get(i % ctx.miniDragons().size()).getBukkitDragon().getLocation();
            Location strike = center.clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
            strike.setY(ctx.flight().findGroundY(w, strike.getX(), center.getY() + 2.5, strike.getZ()));
            spawnIceLance(ctx, src, strike, scaled, ctx.elem(), indoorHits,
                    VOLLEY_MAX_HITS, VOLLEY_DECAY, 2.8, VOLLEY_SLOW_TICKS, true, false);
        }
    }

    @Override public boolean supportsIndoorSingle() { return true; }

    @Override
    public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        World w = ctx.world();
        if (w == null) return;
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (4.0 * countScale);
        Location strike = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
        strike.setY(ctx.flight().findGroundY(w, strike.getX(), ctx.skillTargetCenter().getY() + 2.5, strike.getZ()));
        Location src = (origin != null) ? origin : strike.clone().add(0, 5.5, 0);
        spawnIceLance(ctx, src, strike, scaled, elem, ctx.skillHitCounter(),
                VOLLEY_MAX_HITS, VOLLEY_DECAY, 2.8, VOLLEY_SLOW_TICKS, true, false);
    }
}