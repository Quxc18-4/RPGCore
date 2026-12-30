package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SpiritElementSkill implements IDragonElementSkill {

    // Timeline outdoor (ticks)
    private static final int OPEN_END_TICK = 14;         // 0.00 -> 0.70s: khai mở vùng từ trường
    private static final int HOVER_END_TICK = 40;        // 0.70 -> 2.00s: nhấc nhẹ & giữ lơ lửng
    private static final int RESONANCE_TICK = 28;        // 1.40s: xung cộng hưởng giữa không trung
    private static final int SLAM_LAUNCH_TICK = 41;      // 2.05s: đảo cực, dập mạnh xuống đất
    private static final int SLAM_IMPACT_TICK = 44;      // 2.20s: chạm đất, nổ chấn động hồn lực
    private static final int FINISH_TICK = 56;           // 2.80s: dư âm sóng lan & hồi thế về orbit

    // Bố cục rồng & vùng từ trường
    private static final double DRAGON_HOVER_HEIGHT = 12.5;
    private static final double DRAGON_BACK_OFFSET = 3.5;
    private static final double FIELD_RADIUS_OUTDOOR = 7.5;
    private static final double FIELD_RADIUS_INDOOR = 4.6;
    private static final double FIELD_RADIUS_SINGLE = 3.8;
    private static final double HOVER_HEIGHT_OUTDOOR = 2.4;
    private static final double HOVER_HEIGHT_INDOOR = 1.65;
    private static final double HOVER_HEIGHT_SINGLE = 1.5;
    private static final double HOVER_BOB_AMP = 0.35;
    private static final double HOVER_RELEASE_PAD = 3.0; // nới nhẹ rìa để tránh ngắt quãng lực hút

    // Vật lý từ trường & dập xuống
    private static final double INITIAL_LIFT_VY = 0.40;
    private static final double GRAVITY_COMP_VY = 0.08;
    private static final double MAX_LIFT_VY = 0.36;
    private static final double MAX_FALL_HOLD_VY = -0.22;
    private static final double GENTLE_CENTER_PULL = 0.045;
    private static final double SLAM_DOWN_SPEED = 1.65;

    // Cân bằng sát thương (Thuế AoE + Thuế CC: 0.25 + 0.20 + 1.00 = 1.45x bombMult)
    private static final double LIFT_DAMAGE_MULT = 0.25;
    private static final double RESONANCE_DAMAGE_MULT = 0.20;
    private static final double SLAM_DAMAGE_MULT = 1.00;
    private static final int SLAM_SLOW_TICKS = 40;        // 2.0s (-35% tốc chạy Player / Slow II trên mob, amp=1)
    private static final double SLAM_SLOW_PERCENT = 0.35; // < 1.0 để tránh khóa nhảy JUMP_BOOST 250

    private static final Color SPIRIT_VIOLET = Color.fromRGB(162, 102, 255);
    private static final Color SPIRIT_CYAN = Color.fromRGB(110, 232, 255);
    private static final Color SPIRIT_CORE = Color.fromRGB(235, 224, 255);

    private static final Map<UUID, CastState> ACTIVE_CASTS = new ConcurrentHashMap<>();

    private static final class CastState {
        final World world;
        final DragonElement elem;
        final Location groundCenter;
        final Location hoverPos;
        final Vector baseFlatDir;

        final Map<UUID, Integer> liftHits = new HashMap<>();
        final Map<UUID, Integer> resonanceHits = new HashMap<>();
        final Map<UUID, Integer> slamHits = new HashMap<>();
        final Map<UUID, Double> targetPhases = new HashMap<>();
        final Set<UUID> liftedTargets = new HashSet<>();
        final Set<UUID> groundedOnSlam = new HashSet<>();

        boolean liftTriggered = false;
        boolean resonanceTriggered = false;
        boolean slamLaunched = false;
        boolean slamImpacted = false;
        boolean finished = false;
        int missedTicks = 0;

        CastState(World world, DragonElement elem, Location groundCenter, Location hoverPos, Vector baseFlatDir) {
            this.world = world;
            this.elem = elem;
            this.groundCenter = groundCenter;
            this.hoverPos = hoverPos;
            this.baseFlatDir = baseFlatDir;
        }
    }

    @Override public ElemKind kind() { return ElemKind.SPIRIT; }
    @Override public String displayName() { return "Điều Khiển Linh Hồn"; }
    @Override public double telegraphRadius() { return FIELD_RADIUS_OUTDOOR; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        Vector flatDir = normalizeFlat(dir);
        Location p = g.clone().subtract(flatDir.clone().multiply(DRAGON_BACK_OFFSET));
        return new Location(g.getWorld(), p.getX(), Math.min(maxY, g.getY() + DRAGON_HOVER_HEIGHT), p.getZ(), 0f, 0f);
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
            if (prev != null) prev.finished = true;

            Location rawCenter = ctx.skillTargetCenter();
            double gY = ctx.flight().findGroundY(w, rawCenter.getX(), rawCenter.getY() + 3.0, rawCenter.getZ());
            Location center = new Location(w, rawCenter.getX(), gY, rawCenter.getZ(), 0f, 0f);
            Vector baseDir = normalizeFlat(ctx.skillDir());
            Location hoverPos = ctx.skillStagingPos().clone();

            CastState created = new CastState(w, ctx.elem(), center, hoverPos, baseDir);
            ACTIVE_CASTS.put(ownerId, created);
            startCleanupWatcher(ctx, ownerId, created);

            playRangeSound(w, hoverPos, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.72f, 1.15f, 80.0);
            playRangeSound(w, center, Sound.BLOCK_BEACON_ACTIVATE, 0.75f, 1.25f, 75.0);
        }

        CastState state = ACTIVE_CASTS.get(ownerId);
        if (state == null || state.finished || !w.equals(state.world)) {
            ctx.finishSkill();
            return;
        }
        state.missedTicks = 0;

        Color mainCol = DragonConfig.primaryColor(state.elem);
        Color secCol = DragonConfig.secondaryColor(state.elem);

        // PHA 1: Mở rộng vòng từ trường dưới đất báo hiệu vùng hút
        if (execTick <= OPEN_END_TICK) {
            double u = execTick / (double) OPEN_END_TICK;
            double ease = 1.0 - Math.pow(1.0 - u, 2.0);
            Location dragonLoc = state.hoverPos.clone().add(0, Math.sin(execTick * 0.25) * 0.30, 0);
            ctx.moveMainWithPitch(dragonLoc, state.baseFlatDir, -18.0f, 0.36f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), execTick >= 6);

            double curR = 1.4 + (FIELD_RADIUS_OUTDOOR - 1.4) * ease;
            if (execTick % 2 == 0) {
                renderFieldRing(ctx, w, state.groundCenter, curR, 0.28, execTick, mainCol, secCol, false);
                renderSpiritDrift(w, state.groundCenter, curR, 1.2, 6, false);
            }
            if (execTick == 10) {
                playRangeSound(w, state.groundCenter, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.78f, 0.90f, 72.0);
            }
            return;
        }

        // PHA 2: Tạo vùng từ trường nhẹ nâng lơ lửng kẻ địch (~1.3s)
        if (execTick <= HOVER_END_TICK) {
            Location dragonLoc = state.hoverPos.clone().add(0, 0.55 + Math.sin(execTick * 0.32) * 0.38, 0);
            float pitch = (float) (-16.0 - 8.0 * Math.sin((execTick - OPEN_END_TICK) * 0.14));
            ctx.moveMainWithPitch(dragonLoc, state.baseFlatDir, pitch, 0.44f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            if (!state.liftTriggered) {
                state.liftTriggered = true;
                triggerLiftPulse(ctx, state.groundCenter, FIELD_RADIUS_OUTDOOR, HOVER_HEIGHT_OUTDOOR,
                        ctx.bombMult() * LIFT_DAMAGE_MULT, state.elem, state.liftHits,
                        state.liftedTargets, state.targetPhases, false);
            }

            if (execTick >= OPEN_END_TICK + 2 && execTick <= HOVER_END_TICK - 6 && execTick % 4 == 0) {
                captureEnteringTargets(ctx, w, state.groundCenter, FIELD_RADIUS_OUTDOOR,
                        state.liftedTargets, state.targetPhases);
            }

            applyGentleHover(ctx, w, state.groundCenter, FIELD_RADIUS_OUTDOOR,
                    HOVER_HEIGHT_OUTDOOR, execTick, state.liftedTargets, state.targetPhases);

            if (execTick == RESONANCE_TICK && !state.resonanceTriggered) {
                state.resonanceTriggered = true;
                Location midCenter = state.groundCenter.clone().add(0, 1.8, 0);
                ctx.combat().dealElementalAoE(ctx, midCenter, FIELD_RADIUS_OUTDOOR + 0.3,
                        ctx.bombMult() * RESONANCE_DAMAGE_MULT, state.elem, false,
                        state.resonanceHits, 1, 1.0);
                renderFieldRing(ctx, w, state.groundCenter, FIELD_RADIUS_OUTDOOR * 0.72, 2.0, execTick, SPIRIT_CYAN, SPIRIT_CORE, false);
                playRangeSound(w, state.groundCenter, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.62f, 1.35f, 76.0);
            }

            if (execTick % 2 == 0) {
                double ringLift = 0.35 + ((execTick - OPEN_END_TICK) % 14) * 0.19;
                renderFieldRing(ctx, w, state.groundCenter, FIELD_RADIUS_OUTDOOR, ringLift, execTick, mainCol, SPIRIT_VIOLET, false);
                renderSpiritDrift(w, state.groundCenter, FIELD_RADIUS_OUTDOOR, HOVER_HEIGHT_OUTDOOR + 0.8, 9, false);
            }
            if (execTick % 3 == 0) {
                renderTargetTethers(w, state.liftedTargets, execTick);
            }
            return;
        }

        // PHA 3: Đảo cực từ trường, dập mạnh kẻ địch xuống đất
        if (execTick < SLAM_IMPACT_TICK) {
            double slamProg = (execTick - HOVER_END_TICK) / (double) Math.max(1, SLAM_IMPACT_TICK - HOVER_END_TICK);
            Location diveHover = state.hoverPos.clone().add(0, 0.55 - 2.6 * slamProg, 0);
            ctx.moveMainWithPitch(diveHover, state.baseFlatDir, (float) (-24.0 - 20.0 * slamProg), 0.28f);
            ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

            if (!state.slamLaunched && execTick >= SLAM_LAUNCH_TICK) {
                state.slamLaunched = true;
                launchTargetsDown(ctx, w, state.liftedTargets);
                playRangeSound(w, state.groundCenter, Sound.BLOCK_BEACON_DEACTIVATE, 0.82f, 0.72f, 78.0);
                playRangeSound(w, state.hoverPos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.85f, 0.68f, 78.0);
            } else if (state.slamLaunched) {
                enforceSlamPressureAndBurst(ctx, w, state.groundCenter, state.liftedTargets, state.groundedOnSlam);
            }

            double compressY = 6.2 * (1.0 - slamProg) + 0.35;
            double compressR = FIELD_RADIUS_OUTDOOR * (1.05 - 0.30 * slamProg);
            renderFieldRing(ctx, w, state.groundCenter, compressR, compressY, execTick, SPIRIT_CORE, SPIRIT_VIOLET, false);
            return;
        }

        // Kích nổ chạm đất đúng nhịp SLAM_IMPACT_TICK
        if (!state.slamImpacted) {
            state.slamImpacted = true;
            triggerSlamImpact(ctx, state.groundCenter, ctx.bombMult() * SLAM_DAMAGE_MULT, state.elem,
                    FIELD_RADIUS_OUTDOOR, state.slamHits, state.liftedTargets, state.groundedOnSlam, false);
            state.liftedTargets.clear();
            state.targetPhases.clear();
        }

        // PHA 4: Dư âm sóng chấn động lan ra rìa & hồi thế về orbit
        double recFrac = Math.min(1.0, (execTick - SLAM_IMPACT_TICK) / (double) Math.max(1, FINISH_TICK - SLAM_IMPACT_TICK));
        Location recLoc = state.hoverPos.clone().add(0, -2.0 + 2.0 * recFrac, 0);
        float recPitch = (float) (-44.0 + 36.0 * recFrac);
        ctx.moveMainWithPitch(recLoc, state.baseFlatDir, recPitch, 0.45f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), recFrac < 0.35);

        if (execTick <= SLAM_IMPACT_TICK + 6 && execTick % 2 == 0) {
            double shockR = 1.8 + (FIELD_RADIUS_OUTDOOR + 0.8 - 1.8) * Math.min(1.0, (execTick - SLAM_IMPACT_TICK) / 6.0);
            renderFieldRing(ctx, w, state.groundCenter, shockR, 0.32, execTick, SPIRIT_CORE, SPIRIT_CYAN, false);
        }

        if (execTick >= FINISH_TICK) {
            state.finished = true;
            ACTIVE_CASTS.remove(ownerId, state);
            ctx.finishSkill();
        }
    }

    private void triggerLiftPulse(DragonContext ctx, Location center, double radius, double hoverHeight,
                                  double liftMult, DragonElement elem, Map<UUID, Integer> liftHits,
                                  Set<UUID> liftedOut, Map<UUID, Double> phasesOut, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;
        List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center.clone().add(0, 0.8, 0),
                radius + 0.25, liftMult, elem, false, liftHits, 1, 1.0);

        for (LivingEntity le : hit) {
            if (!isTargetableAlive(ctx, w, le)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01 || isCreativeFlying(le)) continue;

            UUID id = le.getUniqueId();
            if (liftedOut.add(id)) {
                phasesOut.put(id, ctx.rng().nextDouble() * Math.PI * 2.0);
                Vector cur = le.getVelocity();
                double kickVy = INITIAL_LIFT_VY * (0.55 + 0.45 * resist);
                le.setVelocity(new Vector(cur.getX(), Math.max(cur.getY(), kickVy), cur.getZ()));
                le.setFallDistance(0f);
                w.spawnParticle(Particle.REVERSE_PORTAL, le.getLocation().add(0, 0.9, 0),
                        mini ? 4 : 7, 0.35, 0.45, 0.35, 0.08, null, true);
            }
        }
        renderFieldRing(ctx, w, center, radius, 0.4, 0, SPIRIT_CYAN, SPIRIT_CORE, mini);
        playRangeSound(w, center, Sound.ENTITY_WARDEN_SONIC_CHARGE, mini ? 0.50f : 0.72f, 1.15f, mini ? 36.0 : 75.0);
        if (!mini && hoverHeight > 0.0) {
            w.spawnParticle(Particle.SCULK_SOUL, center.clone().add(0, 0.8, 0), 10, radius * 0.4, 0.4, radius * 0.4, 0.04, null, true);
        }
    }

    private void captureEnteringTargets(DragonContext ctx, World w, Location center, double radius,
                                        Set<UUID> lifted, Map<UUID, Double> phases) {
        for (LivingEntity le : ctx.combat().getNearbyEnemies(ctx.owner(), center, radius)) {
            if (!isTargetableAlive(ctx, w, le) || isCreativeFlying(le)) continue;
            UUID id = le.getUniqueId();
            if (lifted.contains(id)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;
            lifted.add(id);
            phases.put(id, ctx.rng().nextDouble() * Math.PI * 2.0);
        }
    }

    private void applyGentleHover(DragonContext ctx, World w, Location center, double radius,
                                  double baseHoverHeight, int tick, Set<UUID> lifted, Map<UUID, Double> phases) {
        double releaseDistSq = (radius + HOVER_RELEASE_PAD) * (radius + HOVER_RELEASE_PAD);
        Iterator<UUID> it = lifted.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !isTargetableAlive(ctx, w, le) || isCreativeFlying(le)) {
                it.remove();
                phases.remove(id);
                continue;
            }
            Location loc = le.getLocation();
            double dx = center.getX() - loc.getX();
            double dz = center.getZ() - loc.getZ();
            double distSq = dx * dx + dz * dz;
            if (distSq > releaseDistSq) {
                it.remove();
                phases.remove(id);
                continue;
            }

            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;

            double groundY = ctx.flight().findGroundY(w, loc.getX(), Math.max(loc.getY() + 1.5, center.getY() + 4.0), loc.getZ());
            double phase = phases.getOrDefault(id, 0.0);
            double bob = Math.sin(tick * 0.30 + phase) * HOVER_BOB_AMP;
            double desiredRise = Math.max(0.55, (baseHoverHeight + bob) * (0.45 + 0.55 * resist));
            double targetY = computeSafeHoverY(w, loc, groundY, desiredRise);

            double dy = targetY - loc.getY();
            double desiredVy = Math.max(MAX_FALL_HOLD_VY, Math.min(MAX_LIFT_VY, dy * 0.28)) + GRAVITY_COMP_VY;

            double pullX = 0.0;
            double pullZ = 0.0;
            if (distSq > 2.25) {
                double dist = Math.sqrt(distSq);
                double edgeScale = Math.min(1.0, dist / Math.max(1.0, radius));
                pullX = (dx / dist) * GENTLE_CENTER_PULL * edgeScale;
                pullZ = (dz / dist) * GENTLE_CENTER_PULL * edgeScale;
            }

            Vector cur = le.getVelocity();
            double blend = Math.min(1.0, resist);
            double newVx = cur.getX() * (1.0 - blend * 0.40) + pullX * blend;
            double newVy = cur.getY() * (1.0 - blend) + desiredVy * blend;
            double newVz = cur.getZ() * (1.0 - blend * 0.40) + pullZ * blend;

            le.setVelocity(new Vector(newVx, newVy, newVz));
            le.setFallDistance(0f);
        }
    }

    private void launchTargetsDown(DragonContext ctx, World w, Set<UUID> lifted) {
        for (UUID id : lifted) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !isTargetableAlive(ctx, w, le) || isCreativeFlying(le)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;

            Vector cur = le.getVelocity();
            double damp = 1.0 - 0.70 * resist;
            double slamVy = -SLAM_DOWN_SPEED * resist;
            le.setVelocity(new Vector(cur.getX() * damp, Math.min(cur.getY(), slamVy), cur.getZ() * damp));
            le.setFallDistance(0f);

            w.spawnParticle(Particle.END_ROD, le.getLocation().add(0, 1.4, 0), 3, 0.25, 0.35, 0.25, 0.06, null, true);
        }
    }

    private void enforceSlamPressureAndBurst(DragonContext ctx, World w, Location center,
                                             Set<UUID> lifted, Set<UUID> groundedOut) {
        for (UUID id : lifted) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !isTargetableAlive(ctx, w, le) || isCreativeFlying(le)) continue;
            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist <= 0.01) continue;

            Location loc = le.getLocation();
            double gy = ctx.flight().findGroundY(w, loc.getX(), Math.max(loc.getY() + 1.5, center.getY() + 4.0), loc.getZ());
            le.setFallDistance(0f);

            if (le.isOnGround() || loc.getY() - gy <= 0.55) {
                if (groundedOut.add(id)) {
                    BlockData ground = getSafeGroundData(ctx, w, loc, Material.CRYING_OBSIDIAN);
                    w.spawnParticle(Particle.BLOCK, new Location(w, loc.getX(), gy + 0.2, loc.getZ()),
                            8, 0.35, 0.15, 0.35, 0.16, ground, true);
                }
            } else {
                Vector cur = le.getVelocity();
                if (cur.getY() > -0.95 * resist) {
                    le.setVelocity(new Vector(cur.getX() * (1.0 - 0.5 * resist), -SLAM_DOWN_SPEED * resist,
                            cur.getZ() * (1.0 - 0.5 * resist)));
                }
            }
        }
    }

    private void triggerSlamImpact(DragonContext ctx, Location center, double slamMult, DragonElement elem,
                                   double radius, Map<UUID, Integer> slamHits, Set<UUID> lifted,
                                   Set<UUID> groundedOut, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;

        double range = mini ? 38.0 : 84.0;
        playRangeSound(w, center, Sound.ENTITY_WARDEN_SONIC_BOOM, mini ? 0.55f : 0.88f, mini ? 1.25f : 0.85f, range);
        playRangeSound(w, center, Sound.ENTITY_GENERIC_EXPLODE, mini ? 0.72f : 0.94f, mini ? 0.85f : 0.62f, range);
        playRangeSound(w, center, Sound.BLOCK_DEEPSLATE_BREAK, mini ? 0.75f : 0.95f, 0.62f, range);
        if (!mini) {
            playRangeSound(w, center, Sound.BLOCK_ANVIL_LAND, 0.55f, 0.52f, range);
        }

        // Hiệu ứng nén hồn ba đập mặt đất
        w.spawnParticle(Particle.SONIC_BOOM, center.clone().add(0, 0.9, 0), 1, 0, 0, 0, 0, null, true);
        w.spawnParticle(mini ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER,
                center.clone().add(0, 0.6, 0), 1, 0, 0, 0, 0, null, true);
        BlockData rock = getSafeGroundData(ctx, w, center, Material.CRYING_OBSIDIAN);
        w.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.4, 0), mini ? 14 : 28,
                radius * 0.42, 0.35, radius * 0.42, 0.22, rock, true);
        w.spawnParticle(Particle.REVERSE_PORTAL, center.clone().add(0, 0.7, 0), mini ? 16 : 32,
                radius * 0.45, 0.55, radius * 0.45, 0.18, null, true);

        ctx.vfx().spawnVerticalPillar(w, center, center.getY() + (mini ? 5.0 : 10.5),
                SPIRIT_VIOLET, mini ? 1.35f : 2.15f, mini ? 10 : 16, elem);
        ctx.vfx().spawnHeavyImpact(w, center, elem, mini ? 0.95 : 1.65, mini);

        // Tâm AoE nâng +1.0 để bắt trọn cả mục tiêu sát sàn lẫn còn lơ lửng rất thấp
        List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center.clone().add(0, 1.0, 0),
                radius + 0.30, slamMult, elem, false, slamHits, 1, 1.0);

        for (LivingEntity le : hit) {
            if (!isTargetableAlive(ctx, w, le)) continue;
            le.setFallDistance(0f);
            StatusEffectManager.applySlow(
                    le,
                    StatusEffectManager.EffectSource.debuff("summoner_dragon_spirit", ctx.level(), ctx.owner()),
                    SLAM_SLOW_TICKS, SLAM_SLOW_PERCENT, 1
            );

            double resist = StatusEffectManager.getCcVelocityMultiplier(le, ctx.combat().getKnockbackResist(le));
            if (resist > 0.01 && !isCreativeFlying(le) && groundedOut.add(le.getUniqueId())) {
                Location loc = le.getLocation();
                double gy = ctx.flight().findGroundY(w, loc.getX(), loc.getY() + 1.5, loc.getZ());
                BlockData localBlock = getSafeGroundData(ctx, w, loc, Material.CRYING_OBSIDIAN);
                w.spawnParticle(Particle.BLOCK, new Location(w, loc.getX(), gy + 0.25, loc.getZ()),
                        mini ? 5 : 8, 0.32, 0.15, 0.32, 0.15, localBlock, true);
            }
        }

        // Bổ sung mảnh vỡ cho các mục tiêu đã nằm trong danh sách nâng nếu vừa thoát khỏi bán kính 0.3
        for (UUID id : lifted) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !isTargetableAlive(ctx, w, le)) continue;
            le.setFallDistance(0f);
        }
    }

    private double computeSafeHoverY(World w, Location loc, double groundY, double desiredRise) {
        int bx = loc.getBlockX();
        int bz = loc.getBlockZ();
        int startY = (int) Math.floor(groundY) + 2;
        int maxCheckY = Math.min(w.getMaxHeight() - 1, (int) Math.ceil(groundY + desiredRise + 2.0));
        for (int y = startY; y <= maxCheckY; y++) {
            if (w.getBlockAt(bx, y, bz).getType().isSolid()) {
                return Math.max(groundY + 0.15, y - 2.15);
            }
        }
        return groundY + desiredRise;
    }

    private void renderFieldRing(DragonContext ctx, World w, Location center, double radius, double liftY,
                                 int tick, Color c1, Color c2, boolean mini) {
        int pts = mini ? 18 : 28;
        double phase = tick * 0.14;
        for (int i = 0; i < pts; i++) {
            double a = phase + (Math.PI * 2.0 * i) / pts;
            double x = center.getX() + Math.cos(a) * radius;
            double z = center.getZ() + Math.sin(a) * radius;
            double gy = ctx.flight().findGroundY(w, x, center.getY() + 4.5, z);
            Location pt = new Location(w, x, gy + liftY, z);
            spawnDustForced(w, pt, (i % 2 == 0) ? c1 : c2, mini ? 1.25f : 1.75f);
            if (!mini && i % 7 == 0) {
                w.spawnParticle(Particle.ENCHANT, pt, 1, 0.12, 0.25, 0.12, 0.12, null, true);
            }
        }
    }

    private void renderSpiritDrift(World w, Location center, double radius, double maxLift, int count, boolean mini) {
        double inner = radius * 0.85;
        for (int i = 0; i < count; i++) {
            double a = Math.random() * Math.PI * 2.0;
            double r = Math.sqrt(Math.random()) * inner;
            double y = center.getY() + 0.3 + Math.random() * maxLift;
            Location pt = new Location(w, center.getX() + Math.cos(a) * r, y, center.getZ() + Math.sin(a) * r);
            if (i % 3 == 0) {
                w.spawnParticle(Particle.REVERSE_PORTAL, pt, 1, 0.08, 0.22, 0.08, 0.04, null, true);
            } else if (i % 3 == 1) {
                w.spawnParticle(Particle.SCULK_SOUL, pt, 1, 0.05, 0.15, 0.05, 0.02, null, true);
            } else if (!mini) {
                spawnDustForced(w, pt, SPIRIT_CYAN, 1.35f);
            }
        }
    }

    private void renderTargetTethers(World w, Set<UUID> lifted, int tick) {
        double angle = tick * 0.55;
        for (UUID id : lifted) {
            Entity ent = Bukkit.getEntity(id);
            if (!(ent instanceof LivingEntity le) || !le.isValid() || le.isDead() || !w.equals(le.getWorld())) continue;
            Location loc = le.getLocation().add(0, 0.9, 0);
            for (int k = 0; k < 2; k++) {
                double a = angle + k * Math.PI;
                Location ring = loc.clone().add(Math.cos(a) * 0.85, Math.sin(angle * 0.7) * 0.15, Math.sin(a) * 0.85);
                spawnDustForced(w, ring, (k == 0) ? SPIRIT_VIOLET : SPIRIT_CYAN, 1.2f);
            }
        }
    }

    private BlockData getSafeGroundData(DragonContext ctx, World w, Location loc, Material fallback) {
        BlockData data = ctx.vfx().getGroundBlockData(w, loc, fallback);
        if (data == null || data.getMaterial().isAir() || data.getMaterial().name().contains("WATER")
                || data.getMaterial().name().contains("LAVA")) {
            return fallback.createBlockData();
        }
        return data;
    }

    private static boolean isTargetableAlive(DragonContext ctx, World w, LivingEntity le) {
        return le != null && le.isValid() && !le.isDead() && w.equals(le.getWorld())
                && CombatManager.canTarget(ctx.owner(), le);
    }

    private static boolean isCreativeFlying(LivingEntity le) {
        return (le instanceof Player p) && p.isFlying();
    }

    private void spawnDustForced(World w, Location loc, Color col, float size) {
        w.spawnParticle(Particle.DUST, loc, 1, 0.04, 0.04, 0.04, 0.0,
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
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        Location raw = ctx.skillTargetCenter();
        double gy = ctx.flight().findGroundY(w, raw.getX(), raw.getY() + 2.5, raw.getZ());
        Location center = new Location(w, raw.getX(), gy, raw.getZ(), 0f, 0f);
        runIndoorField(ctx, w, center, FIELD_RADIUS_INDOOR, HOVER_HEIGHT_INDOOR, scaled, ctx.elem(), 22, 26);
    }

    @Override public boolean supportsIndoorSingle() { return true; }

    @Override
    public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        World w = ctx.world();
        if (w == null) return;
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * countScale;
        Location raw = ctx.skillTargetCenter().clone().add(
                (ctx.rng().nextDouble() - 0.5) * 3.5, 0, (ctx.rng().nextDouble() - 0.5) * 3.5);
        double gy = ctx.flight().findGroundY(w, raw.getX(), ctx.skillTargetCenter().getY() + 2.5, raw.getZ());
        Location center = new Location(w, raw.getX(), gy, raw.getZ(), 0f, 0f);
        runIndoorField(ctx, w, center, FIELD_RADIUS_SINGLE, HOVER_HEIGHT_SINGLE, scaled, elem, 16, 20);
    }

    private void runIndoorField(DragonContext ctx, World w, Location center, double radius, double hoverHeight,
                                double scaledMult, DragonElement elem, int hoverEndTick, int slamImpactTick) {
        Map<UUID, Integer> liftHits = new HashMap<>();
        Map<UUID, Integer> resHits = new HashMap<>();
        Map<UUID, Integer> slamHits = new HashMap<>();
        Map<UUID, Double> phases = new HashMap<>();
        Set<UUID> lifted = new HashSet<>();
        Set<UUID> grounded = new HashSet<>();
        int midTick = hoverEndTick / 2;

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;
            boolean slamLaunched = false;

            @Override
            public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || !w.equals(ctx.world())) {
                    cancel();
                    return;
                }
                t++;

                if (t == 1) {
                    triggerLiftPulse(ctx, center, radius, hoverHeight, scaledMult * LIFT_DAMAGE_MULT,
                            elem, liftHits, lifted, phases, true);
                }

                if (t <= hoverEndTick) {
                    applyGentleHover(ctx, w, center, radius, hoverHeight, t, lifted, phases);
                    if (t == midTick) {
                        ctx.combat().dealElementalAoE(ctx, center.clone().add(0, 1.2, 0), radius + 0.2,
                                scaledMult * RESONANCE_DAMAGE_MULT, elem, false, resHits, 1, 1.0);
                    }
                    if (t % 2 == 0) {
                        renderFieldRing(ctx, w, center, radius, 0.30 + (t % 8) * 0.16, t, SPIRIT_VIOLET, SPIRIT_CYAN, true);
                        renderSpiritDrift(w, center, radius, hoverHeight + 0.4, 4, true);
                    }
                    if (t % 3 == 0) {
                        renderTargetTethers(w, lifted, t);
                    }
                    return;
                }

                if (t < slamImpactTick) {
                    if (!slamLaunched) {
                        slamLaunched = true;
                        launchTargetsDown(ctx, w, lifted);
                    } else {
                        enforceSlamPressureAndBurst(ctx, w, center, lifted, grounded);
                    }
                    double prog = (t - hoverEndTick) / (double) Math.max(1, slamImpactTick - hoverEndTick);
                    renderFieldRing(ctx, w, center, radius * (1.0 - 0.25 * prog),
                            hoverHeight + 1.4 * (1.0 - prog), t, SPIRIT_CORE, SPIRIT_VIOLET, true);
                    return;
                }

                triggerSlamImpact(ctx, center, scaledMult * SLAM_DAMAGE_MULT, elem,
                        radius, slamHits, lifted, grounded, true);
                cancel();
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }
}