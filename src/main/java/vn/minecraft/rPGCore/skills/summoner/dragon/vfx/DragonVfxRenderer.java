package vn.minecraft.rPGCore.skills.summoner.dragon.vfx;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Random;

public class DragonVfxRenderer {

    //private static final DragonRegionThrottle MINI_IMPACT_VFX_THROTTLE = new DragonRegionThrottle(220L);
    //private static final DragonRegionThrottle MINI_IMPACT_SFX_THROTTLE = new DragonRegionThrottle(280L);
    //private static final DragonRegionThrottle MINI_POOL_SFX_THROTTLE = new DragonRegionThrottle(1_500L);
    private static final double RIFT_VIEW_DIST_SQ = 72.0 * 72.0;

    private final JavaPlugin plugin;
    private final ElementalDragonProfile profile;
    private final Random rng;

    private final Deque<Location> leftWingTrail = new ArrayDeque<>();
    private final Deque<Location> rightWingTrail = new ArrayDeque<>();
    private final Deque<Location> tailTrail = new ArrayDeque<>();
    private Location lastTailTip;

    public DragonVfxRenderer(JavaPlugin plugin, ElementalDragonProfile profile, Random rng) {
        this.plugin = plugin;
        this.profile = profile;
        this.rng = rng;
    }

    public Location getLastTailTip(Location fallback) {
        return (lastTailTip != null) ? lastTailTip.clone() : fallback.clone();
    }

    public void clearTrails() {
        leftWingTrail.clear();
        rightWingTrail.clear();
        tailTrail.clear();
        lastTailTip = null;
    }

    private List<Player> collectNearbyPlayers(World w, Location center, double maxDistSq) {
        if (w == null || center == null) return Collections.emptyList();
        List<Player> players = w.getPlayers();
        if (players.isEmpty()) return Collections.emptyList();
        List<Player> viewers = new ArrayList<>(players.size());
        Location tmp = new Location(w, 0, 0, 0);
        for (Player p : players) {
            p.getLocation(tmp);
            if (w.equals(tmp.getWorld()) && tmp.distanceSquared(center) <= maxDistSq) {
                viewers.add(p);
            }
        }
        return viewers;
    }

    private void spawnDustTo(List<Player> viewers, Location loc, Color color, float size,
                             int count, double ox, double oy, double oz, boolean force) {
        if (viewers.isEmpty()) return;
        Particle.DustOptions opt = new Particle.DustOptions(color, size);
        for (Player p : viewers) {
            if (p.isOnline()) {
                p.spawnParticle(Particle.DUST, loc, count, ox, oy, oz, 0.0, opt, force);
            }
        }
    }

    private <T> void spawnParticleTo(List<Player> viewers, Particle particle, Location loc, int count,
                                     double ox, double oy, double oz, double speed, T data, boolean force) {
        if (viewers.isEmpty()) return;
        for (Player p : viewers) {
            if (p.isOnline()) {
                p.spawnParticle(particle, loc, count, ox, oy, oz, speed, data, force);
            }
        }
    }

    private void spawnElementParticleForcedTo(List<Player> viewers, Location loc, DragonElement elem, int count,
                                              double ox, double oy, double oz, double speed) {
        if (viewers.isEmpty()) return;
        if (elem.particle == Particle.DUST && elem.dustOptions != null) {
            spawnParticleTo(viewers, Particle.DUST, loc, count, ox, oy, oz, 0.0, elem.dustOptions, true);
        } else {
            spawnParticleTo(viewers, elem.particle, loc, count, ox, oy, oz, speed, null, true);
        }
    }

    public void updateTrailsAndAura(World world, Location center, Vector forward, DragonElement elem,
                                    int elapsedTicks, float yawDelta, boolean intense) {
        updateTrailsAndAura(world, center, forward, elem, elapsedTicks, yawDelta, intense, false);
    }

    public void updateTrailsAndAura(World world, Location center, Vector forward, DragonElement elem,
                                    int elapsedTicks, float yawDelta, boolean intense, boolean force) {
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);

        Vector horiz = forward.clone().setY(0);
        if (horiz.lengthSquared() < 1e-4) horiz = new Vector(0, 0, 1);
        horiz.normalize();
        Vector right = horiz.clone().crossProduct(new Vector(0, 1, 0)).normalize();

        double bankOffset = Math.max(-1.35, Math.min(1.35, yawDelta * 0.22));
        double wingFlap = Math.sin(elapsedTicks * 0.42) * 1.45;
        double tailWave = Math.sin(elapsedTicks * 0.28) * 0.55;

        Location leftTip = center.clone().subtract(right.clone().multiply(5.4))
                .add(0, 0.8 + wingFlap + bankOffset, 0).subtract(horiz.clone().multiply(1.3));
        Location rightTip = center.clone().add(right.clone().multiply(5.4))
                .add(0, 0.8 + wingFlap - bankOffset, 0).subtract(horiz.clone().multiply(1.3));
        Location tailTip = center.clone().subtract(horiz.clone().multiply(5.8)).add(0, tailWave, 0);
        lastTailTip = tailTip.clone();

        push(leftWingTrail, leftTip);
        push(rightWingTrail, rightTip);
        push(tailTrail, tailTip);

        List<Player> viewers = force ? collectNearbyPlayers(world, center, RIFT_VIEW_DIST_SQ) : null;
        if (force && viewers.isEmpty()) return;

        renderRibbon(world, viewers, leftWingTrail, mainCol, secCol, intense ? 2.2f : 1.75f, elem, elapsedTicks, force);
        renderRibbon(world, viewers, rightWingTrail, mainCol, secCol, intense ? 2.2f : 1.75f, elem, elapsedTicks, force);
        renderRibbon(world, viewers, tailTrail, secCol, mainCol, intense ? 2.4f : 1.9f, elem, elapsedTicks, force);

        int motes = intense ? 5 : 2;
        for (int i = 0; i < motes; i++) {
            Location p = center.clone().add((rng.nextDouble() - 0.5) * 7.0, (rng.nextDouble() - 0.5) * 3.4, (rng.nextDouble() - 0.5) * 7.0);
            if (i % 2 == 0) {
                if (force) spawnElementParticleForcedTo(viewers, p, elem, 1, 0.15, 0.10, 0.15, 0.03);
                else spawnAmbientMote(world, p, elem, 1, 0.15, 0.03);
            } else if (force) {
                spawnDustTo(viewers, p, (i % 3 == 0) ? secCol : mainCol, intense ? 1.55f : 1.15f, 1, 0.12, 0.1, 0.12, true);
            } else {
                spawnDust(world, p, (i % 3 == 0) ? secCol : mainCol, intense ? 1.55f : 1.15f, 1, 0.12, 0.1, 0.12);
            }
        }
    }

    private void push(Deque<Location> q, Location p) {
        q.addFirst(p.clone());
        while (q.size() > DragonConfig.TRAIL_HISTORY) q.removeLast();
    }

    private void renderRibbon(World w, List<Player> viewers, Deque<Location> q, Color head, Color tail, float maxSize,
                              DragonElement elem, int tick, boolean force) {
        int idx = 0, total = q.size();
        for (Location p : q) {
            double ratio = 1.0 - (idx / (double) Math.max(1, total));
            if (idx % 2 == 0 || ratio > 0.72) {
                float sz = (float) Math.max(0.65, maxSize * ratio);
                Color c = idx <= 1 ? tail : head;
                if (force) spawnDustTo(viewers, p, c, sz, 1, 0.04, 0.04, 0.04, true);
                else spawnDust(w, p, c, sz, 1, 0.04, 0.04, 0.04);
            }
            if (idx == 0 && tick % 2 == 0) {
                if (force) spawnElementParticleForcedTo(viewers, p, elem, 1, 0.08, 0.08, 0.08, 0.01);
                else profile.spawnElementParticle(w, p, elem, 1, 0.08, 0.08, 0.08, 0.01);
            }
            idx++;
        }
    }

    public void spawnDust(World w, Location loc, Color color, float size, int count, double ox, double oy, double oz) {
        w.spawnParticle(Particle.DUST, loc, count, ox, oy, oz, 0.0, new Particle.DustOptions(color, size));
    }

    public void spawnDust(World w, Location loc, Color color, float size, int count,
                          double ox, double oy, double oz, boolean force) {
        if (!force) {
            spawnDust(w, loc, color, size, count, ox, oy, oz);
            return;
        }
        List<Player> viewers = collectNearbyPlayers(w, loc, RIFT_VIEW_DIST_SQ);
        spawnDustTo(viewers, loc, color, size, count, ox, oy, oz, true);
    }

    public void spawnElementParticleForced(World w, Location loc, DragonElement elem, int count,
                                           double ox, double oy, double oz, double speed) {
        List<Player> viewers = collectNearbyPlayers(w, loc, RIFT_VIEW_DIST_SQ);
        spawnElementParticleForcedTo(viewers, loc, elem, count, ox, oy, oz, speed);
    }

    public void spawnAmbientMote(World w, Location loc, DragonElement elem, int count, double spread, double speed) {
        Particle p = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Particle.FLAME;
            case ICE -> Particle.SNOWFLAKE;
            case WIND -> Particle.CLOUD;
            case EARTH -> Particle.CRIT;
            case SPIRIT -> Particle.SOUL_FIRE_FLAME;
            case LIGHT -> Particle.END_ROD;
        };
        w.spawnParticle(p, loc, count, spread, spread * 0.65, spread, speed);
    }

    public BlockData getGroundBlockData(World world, Location loc, Material fallback) {
        Block b = world.getBlockAt(loc.getBlockX(), Math.max(world.getMinHeight(), loc.getBlockY() - 1), loc.getBlockZ());
        Material type = b.getType();
        return (type.isSolid() && !type.isAir()) ? b.getBlockData() : fallback.createBlockData();
    }

    public void spawnHeavyImpact(World world, Location center, DragonElement elem, double scale, boolean mini) {
        spawnHeavyImpact(world, center, elem, scale, mini, true);
    }

    public void spawnHeavyImpact(World world, Location center, DragonElement elem, double scale, boolean mini, boolean playDefaultSfx) {
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);

        if (mini) {
//            // Chung ô 32x32 block: nhiều Summoner bu chung 1 Boss tự chia 1 trần hạt duy nhất
//            if (!MINI_IMPACT_VFX_THROTTLE.tryAcquire(center)) {
//                return;
//            }
//
//            double s = Math.min(0.75, scale);
//            spawnDust(world, center.clone().add(0, 0.45, 0), secCol, 0.95f, 1, 0.25 * s, 0.18, 0.25 * s);
//            spawnDust(world, center.clone().add(0, 0.65, 0), mainCol, 1.15f, 2, 0.35 * s, 0.22, 0.35 * s);
//            world.spawnParticle(Particle.CRIT, center.clone().add(0, 0.5, 0), 2, 0.25 * s, 0.25 * s, 0.25 * s, 0.18);
//            world.spawnParticle(Particle.END_ROD, center.clone().add(0, 0.45, 0), 1, 0.18 * s, 0.25 * s, 0.18 * s, 0.08);
//            profile.spawnElementParticle(world, center.clone().add(0, 0.4, 0), elem, 2, 0.35 * s, 0.25 * s, 0.35 * s, 0.05);
//
//            if (playDefaultSfx) {
//                playElementImpactSound(world, center, elem, true, false);
//            }
            return;
        }

        Material fallback = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Material.MAGMA_BLOCK;
            case ICE -> Material.PACKED_ICE;
            case EARTH -> Material.DEEPSLATE;
            case LIGHT -> Material.QUARTZ_BLOCK;
            case SPIRIT -> Material.OBSIDIAN;
            case WIND -> Material.STONE;
        };
        BlockData data = getGroundBlockData(world, center, fallback);
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.2, 0), (int) (20 * scale), 0.55 * scale, 0.25, 0.55 * scale, 0.22, data);
        world.spawnParticle(Particle.CRIT, center.clone().add(0, 0.5, 0), (int) (14 * scale), 0.45 * scale, 0.45 * scale, 0.45 * scale, 0.35);
        world.spawnParticle(Particle.END_ROD, center.clone().add(0, 0.4, 0), (int) (8 * scale), 0.35 * scale, 0.6 * scale, 0.35 * scale, 0.16);
        spawnDust(world, center.clone().add(0, 0.45, 0), secCol, (float) (2.1 * Math.min(1.4, scale)), 5, 0.5 * scale, 0.3, 0.5 * scale);
        spawnDust(world, center.clone().add(0, 0.75, 0), mainCol, (float) (2.5 * Math.min(1.4, scale)), 4, 0.8 * scale, 0.45, 0.8 * scale);
        profile.spawnElementParticle(world, center.clone().add(0, 0.4, 0), elem, 16, 0.8 * scale, 0.5 * scale, 0.8 * scale, 0.12);

        if (playDefaultSfx) {
            world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.95f, 0.78f);
            world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.3f);
            world.playSound(center, elem.sound, 0.85f, 1.15f);
        }
    }

    /** Âm thanh va chạm riêng theo từng hệ (không chèn EXPLODE / ATTACK_CRIT). */
    public void playElementImpactSound(World w, Location loc, DragonElement elem, boolean mini, boolean isBeam) {
        //if (mini && !MINI_IMPACT_SFX_THROTTLE.tryAcquire(loc)) return;

        float v = (mini ? 0.24f : 0.78f) * (isBeam ? 1.1f : 1.0f);
        float jitter = rng.nextFloat() * 0.14f;
        switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> {
                w.playSound(loc, Sound.ITEM_FIRECHARGE_USE, v * 0.9f, 0.88f + jitter);
                if (!mini) w.playSound(loc, Sound.ENTITY_BLAZE_SHOOT, v * 0.55f, 1.15f + jitter);
            }
            case ICE -> {
                w.playSound(loc, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, v * 0.85f, 1.25f + jitter);
                if (!mini) w.playSound(loc, Sound.BLOCK_POWDER_SNOW_BREAK, v * 0.8f, 0.95f + jitter);
            }
            case WIND -> {
                w.playSound(loc, Sound.ENTITY_BREEZE_WIND_BURST, v * 0.85f, 1.08f + jitter);
                if (!mini) w.playSound(loc, Sound.ENTITY_BREEZE_SHOOT, v * 0.5f, 1.2f + jitter);
            }
            case EARTH -> {
                w.playSound(loc, Sound.BLOCK_DEEPSLATE_BREAK, v * 0.95f, 0.72f + jitter);
                if (!mini) w.playSound(loc, Sound.BLOCK_BASALT_BREAK, v * 0.7f, 0.85f + jitter);
            }
            case SPIRIT -> {
                w.playSound(loc, Sound.PARTICLE_SOUL_ESCAPE, v, 0.82f + jitter);
                if (!mini) w.playSound(loc, Sound.BLOCK_SOUL_SAND_BREAK, v * 0.65f, 0.9f + jitter);
            }
            case LIGHT -> {
                w.playSound(loc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, v * 0.9f, 1.35f + jitter);
                if (!mini) w.playSound(loc, Sound.BLOCK_ENCHANTMENT_TABLE_USE, v * 0.6f, 1.25f + jitter);
            }
        }
    }

    /** Tiếng nền rất nhẹ khi bãi lầy DoT nhấp sát thương (gọi thưa 1 lần/giây). */
    public void playElementPoolTickSound(World w, Location loc, DragonElement elem, boolean mini) {
        //if (mini && !MINI_POOL_SFX_THROTTLE.tryAcquire(loc)) return;

        float v = mini ? 0.09f : 0.28f;
        float jitter = rng.nextFloat() * 0.12f;
        Sound s = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Sound.BLOCK_CAMPFIRE_CRACKLE;
            case ICE -> Sound.BLOCK_POWDER_SNOW_BREAK;
            case WIND -> Sound.ENTITY_BREEZE_WIND_BURST;
            case EARTH -> Sound.BLOCK_BASALT_BREAK;
            case SPIRIT -> Sound.PARTICLE_SOUL_ESCAPE;
            case LIGHT -> Sound.BLOCK_AMETHYST_BLOCK_CHIME;
        };
        w.playSound(loc, s, v, 0.95f + jitter);
    }

    public void spawnVerticalPillar(World w, Location base, double topY, Color color, float size, int steps, DragonElement elem) {
        double baseY = base.getY();
        for (int i = 0; i <= steps; i++) {
            Location p = new Location(w, base.getX(), baseY + (topY - baseY) * (i / (double) steps), base.getZ());
            spawnDust(w, p, color, size, 1, 0.12, 0.12, 0.12);
            if (i % 3 == 0) w.spawnParticle(Particle.END_ROD, p, 1, 0.08, 0.08, 0.08, 0.01);
            else if (i % 5 == 0) profile.spawnElementParticle(w, p, elem, 1, 0.15, 0.1, 0.15, 0.01);
        }
    }

    public void spawnSphereBurst(World w, Location center, double radius, int points, Color color, float size, DragonElement elem) {
        double golden = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < points; i++) {
            double y = 1.0 - (i / (double) Math.max(1, points - 1)) * 2.0;
            double r = Math.sqrt(Math.max(0.0, 1.0 - y * y));
            double t = golden * i;
            Location p = center.clone().add(Math.cos(t) * r * radius, y * radius, Math.sin(t) * r * radius);
            if (i % 2 == 0) spawnDust(w, p, color, size, 1, 0.05, 0.05, 0.05);
            else w.spawnParticle(Particle.END_ROD, p, 1, 0, 0, 0, 0.08);
        }
        profile.spawnElementParticle(w, center, elem, (points <= 10 ? 6 : 24), radius * 0.45, radius * 0.45, radius * 0.45, 0.12);
    }

    public void spawnTelegraphSpiral(World w, Location center, double radius, DragonElement elem, int tick) {
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        double spin = tick * 0.25;
        for (int arm = 0; arm < 3; arm++) {
            double baseA = spin + (arm * 2.0 * Math.PI / 3.0);
            for (int seg = 1; seg <= 4; seg++) {
                double r = (seg / 4.0) * radius;
                double a = baseA + seg * 0.28;
                Location p = new Location(w, center.getX() + Math.cos(a) * r, center.getY() + 0.25, center.getZ() + Math.sin(a) * r);
                spawnDust(w, p, seg == 4 ? secCol : mainCol, 1.1f + seg * 0.2f, 1, 0.06, 0.04, 0.06);
            }
        }
    }

    public void spawnSkyAftershock(Location apex, Location ground, Color color, DragonElement elem) {
        World w = ground.getWorld();
        if (w == null) return;
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                if (!plugin.isEnabled() || t >= 18) { cancel(); return; }
                double p = t / 18.0;
                double skyR = 3.0 + p * 12.0, gR = 8.0 + p * 4.5;
                for (int i = 0; i < 22; i++) {
                    double a = (2.0 * Math.PI * i) / 22 + p * 0.8;
                    spawnDust(w, new Location(w, apex.getX() + Math.cos(a) * skyR, apex.getY(), apex.getZ() + Math.sin(a) * skyR),
                            color, (float) Math.max(0.8, 2.5 - p * 1.4), 1, 0.05, 0.05, 0.05);
                    if (t % 2 == 0) {
                        profile.spawnElementParticle(w, new Location(w, ground.getX() + Math.cos(a) * gR, ground.getY() + 0.35, ground.getZ() + Math.sin(a) * gR),
                                elem, 1, 0, 0, 0, 0.01);
                    }
                }
                if (t % 4 == 0) w.spawnParticle(Particle.FIREWORK, apex, 8, 2.2, 1.2, 2.2, 0.12);
                t += 2;
            }
        }.runTaskTimer(plugin, 2L, 2L);
    }

    /** Cắm gai 3D (BlockDisplay) có tự động dọn rác trong DragonContext */
    public void spawnTempSpikeDisplay(DragonContext ctx, Location loc, Material mat, float width, float height,
                                      float tiltRad, Vector tiltAxis, int lifeTicks) {
        World w = loc.getWorld();
        if (w == null) return;
        Vector ax = (tiltAxis.lengthSquared() > 1e-4) ? tiltAxis.clone().normalize() : new Vector(1, 0, 0);
        BlockDisplay bd = w.spawn(loc, BlockDisplay.class, d -> {
            d.setBlock(mat.createBlockData());
            d.setPersistent(false);
            d.setTransformation(new Transformation(
                    new Vector3f(-width * 0.5f, 0f, -width * 0.5f),
                    new AxisAngle4f(tiltRad, (float) ax.getX(), (float) ax.getY(), (float) ax.getZ()),
                    new Vector3f(width, height, width),
                    new AxisAngle4f()
            ));
            d.setMetadata(DragonConfig.META_DRAGON_ULT, new FixedMetadataValue(plugin, ctx.owner().getUniqueId().toString()));
        });
        ctx.trackTempEntity(bd);
        ctx.trackTask(new BukkitRunnable() {
            @Override public void run() {
                if (bd.isValid()) {
                    w.spawnParticle(Particle.BLOCK, bd.getLocation().add(0, height * 0.4, 0), 10, 0.3, 0.4, 0.3, 0.1, mat.createBlockData());
                    bd.remove();
                }
            }
        }.runTaskLater(plugin, lifeTicks));
    }

    /** Khe nứt không gian dọc răng cưa + lõi tối + sóng năng lượng ngang + mảnh vỡ BlockDisplay. */
    public void spawnDimensionalRift(DragonContext ctx, Location center, Vector rightAxis, Vector normalAxis,
                                     DragonElement elem, int lifeTicks) {
        World w = center.getWorld();
        if (w == null) return;
        Vector right = rightAxis.clone().setY(0);
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        right.normalize();
        Vector normal = normalAxis.clone().setY(0);
        if (normal.lengthSquared() < 1e-4) normal = new Vector(0, 0, 1);
        normal.normalize();

        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        Color coreCol = Color.fromRGB(
                Math.min(255, 16 + (int) (mainCol.getRed() * 0.22)),
                Math.min(255, 10 + (int) (mainCol.getGreen() * 0.22)),
                Math.min(255, 26 + (int) (mainCol.getBlue() * 0.22))
        );

        final int segs = 15;
        final double mid = (segs - 1) * 0.5;
        final float[] leftShape = new float[segs];
        final float[] rightShape = new float[segs];
        for (int i = 0; i < segs; i++) {
            double frac = i / (double) (segs - 1);
            if (i == 0) {
                leftShape[i] = 0.0f;
                rightShape[i] = 0.0f;
            } else if (i == segs - 1) {
                leftShape[i] = -0.35f;
                rightShape[i] = 0.65f;
            } else {
                double env = Math.sin(Math.pow(frac, 0.72) * Math.PI * 0.88);
                double leftTooth = (i % 2 == 0) ? 1.18 : 0.44;
                double rightTooth = (i % 2 == 1) ? 1.20 : 0.46;
                leftShape[i] = (float) (-Math.max(0.20, env * leftTooth * (0.85 + rng.nextDouble() * 0.30)));
                rightShape[i] = (float) (Math.max(0.20, env * rightTooth * (0.85 + rng.nextDouble() * 0.30)));
            }
        }

        final double halfH = Math.min(DragonConfig.ARRIVAL_RIFT_HALF_HEIGHT,
                Math.max(5.0, (w.getMaxHeight() - 3.0) - center.getY()));
        final double halfW = DragonConfig.ARRIVAL_RIFT_HALF_WIDTH;
        final int[] tendrilRows = {2, 5, 8, 10, 12};
        final double[] tendrilLen = new double[tendrilRows.length * 2];
        final double[] tendrilPhase = new double[tendrilRows.length * 2];
        for (int k = 0; k < tendrilLen.length; k++) {
            tendrilLen[k] = 3.2 + rng.nextDouble() * 3.4;
            tendrilPhase[k] = rng.nextDouble() * Math.PI * 2.0;
        }

        Material accentMat = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Material.MAGMA_BLOCK;
            case ICE -> Material.BLUE_ICE;
            case WIND -> Material.WHITE_STAINED_GLASS;
            case EARTH -> Material.DEEPSLATE;
            case SPIRIT -> Material.CRYING_OBSIDIAN;
            case LIGHT -> Material.GLOWSTONE;
        };
        final int shardCount = 8;
        final List<BlockDisplay> shards = new ArrayList<>(shardCount);
        final int[] shardRows = new int[shardCount];
        final double[] shardSides = new double[shardCount];
        final double[] shardSpeed = new double[shardCount];
        final double[] shardNormalBias = new double[shardCount];
        final double[] shardYBias = new double[shardCount];
        final double[] shardProg = new double[shardCount];
        final double[] shardDrift = new double[shardCount];
        final float[] shardSizes = new float[shardCount];

        for (int i = 0; i < shardCount; i++) {
            int row = 2 + rng.nextInt(segs - 4);
            shardRows[i] = row;
            shardSides[i] = (i % 2 == 0) ? -1.0 : 1.0;
            shardSpeed[i] = 0.9 + rng.nextDouble() * 0.9;
            shardNormalBias[i] = (rng.nextDouble() - 0.3) * 0.45;
            shardYBias[i] = (rng.nextDouble() - 0.5) * 0.45;
            shardSizes[i] = 0.28f + rng.nextFloat() * 0.28f;
            Material mat = (i % 3 == 0) ? accentMat : Material.OBSIDIAN;

            BlockDisplay bd = w.spawn(center, BlockDisplay.class, d -> {
                d.setBlock(mat.createBlockData());
                d.setPersistent(false);
                d.setTeleportDuration(2);
                d.setShadowRadius(0.0f);
                d.setShadowStrength(0.0f);
                if (mat == accentMat) d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new Transformation(
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f(rng.nextFloat() * 6.28f, 1f, 0.4f, 0.2f),
                        new Vector3f(0f, 0f, 0f),
                        new AxisAngle4f()
                ));
                d.setMetadata(DragonConfig.META_DRAGON_ULT,
                        new FixedMetadataValue(plugin, ctx.owner().getUniqueId().toString()));
            });
            shards.add(bd);
            ctx.trackTempEntity(bd);
        }

        final Vector fRight = right;
        final Vector fNormal = normal;
        final Location fCenter = center.clone();

        ctx.trackTask(new BukkitRunnable() {
            int age = 0;

            private void removeShards() {
                for (BlockDisplay bd : shards) {
                    if (bd != null && bd.isValid()) bd.remove();
                }
                shards.clear();
            }

            @Override
            public void run() {
                if (ctx.isEnded() || !plugin.isEnabled() || !w.equals(ctx.world()) || age > lifeTicks) {
                    removeShards();
                    cancel();
                    return;
                }

                List<Player> viewers = collectNearbyPlayers(w, fCenter, RIFT_VIEW_DIST_SQ);

                final int openEnd = DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS;
                final int closeStart = lifeTicks - 14;
                final boolean closing = age > closeStart;

                double reachFrac;
                double widthScale;
                double tendrilSpread;

                if (age <= 4) {
                    double p = age / 4.0;
                    reachFrac = 0.08 + 0.14 * p;
                    widthScale = 0.08 + 0.08 * p;
                    tendrilSpread = 0.0;
                    spawnParticleTo(viewers, Particle.REVERSE_PORTAL, fCenter, 6, 0.35, 0.35, 0.35, 0.18, null, true);
                    spawnParticleTo(viewers, Particle.END_ROD, fCenter, 3, 0.18, 0.22, 0.18, 0.06, null, true);
                } else if (age <= 12) {
                    double p = (age - 4) / 8.0;
                    double easeOut = 1.0 - Math.pow(1.0 - p, 2.0);
                    double smooth = p * p * (3.0 - 2.0 * p);
                    reachFrac = 0.22 + 0.78 * easeOut;
                    widthScale = 0.16 + 0.54 * smooth;
                    tendrilSpread = (age > 10) ? (age - 10) / 10.0 : 0.0;
                } else if (age <= openEnd) {
                    double p = (age - 12) / (double) Math.max(1, openEnd - 12);
                    double smooth = p * p * (3.0 - 2.0 * p);
                    reachFrac = 1.0;
                    widthScale = 0.70 + 0.30 * smooth;
                    tendrilSpread = Math.min(1.0, (age - 10) / 10.0);
                } else if (!closing) {
                    reachFrac = 1.0;
                    widthScale = 1.0 + 0.06 * Math.sin(age * 0.55);
                    tendrilSpread = Math.min(1.0, (age - 10) / 10.0);
                } else {
                    double cp = Math.min(1.0, (age - closeStart) / 14.0);
                    reachFrac = Math.max(0.06, 1.0 - 0.94 * (cp * cp));
                    widthScale = Math.max(0.04, 1.0 - 0.96 * cp);
                    tendrilSpread = Math.max(0.0, 1.0 - cp * 1.3);
                }

                if (!viewers.isEmpty()) {
                    // 1. Viền răng cưa
                    for (int i = 0; i < segs - 1; i++) {
                        double d0 = Math.abs(i - mid) / mid;
                        double d1 = Math.abs((i + 1) - mid) / mid;
                        if (Math.min(d0, d1) > reachFrac) continue;

                        double clamped0 = Math.min(d0, reachFrac);
                        double clamped1 = Math.min(d1, reachFrac);
                        double sign0 = (i < mid) ? -1.0 : (i > mid ? 1.0 : 0.0);
                        double sign1 = ((i + 1) < mid) ? -1.0 : ((i + 1) > mid ? 1.0 : 0.0);
                        double y0 = sign0 * clamped0 * halfH;
                        double y1 = sign1 * clamped1 * halfH;
                        double tip0 = (d0 > reachFrac) ? 0.0 : 1.0;
                        double tip1 = (d1 > reachFrac) ? 0.0 : 1.0;

                        for (int sideIdx = 0; sideIdx < 2; sideIdx++) {
                            float[] arr = (sideIdx == 0) ? leftShape : rightShape;
                            double x0 = arr[i] * halfW * widthScale * tip0;
                            double x1 = arr[i + 1] * halfW * widthScale * tip1;
                            for (int s = 0; s < 2; s++) {
                                double f = s * 0.5;
                                double x = x0 + (x1 - x0) * f + (rng.nextDouble() - 0.5) * 0.14;
                                double y = y0 + (y1 - y0) * f;
                                Location pt = fCenter.clone()
                                        .add(fRight.clone().multiply(x))
                                        .add(fNormal.clone().multiply((rng.nextDouble() - 0.5) * 0.18))
                                        .add(0, y, 0);
                                spawnDustTo(viewers, pt, (i + s) % 3 == 0 ? mainCol : secCol,
                                        (float) (1.75 + 0.55 * widthScale), 1, 0.05, 0.05, 0.05, true);
                            }
                        }
                        if (i % 3 == 0 && d0 <= reachFrac) {
                            Location eL = fCenter.clone().add(fRight.clone().multiply(leftShape[i] * halfW * widthScale)).add(0, y0, 0);
                            Location eR = fCenter.clone().add(fRight.clone().multiply(rightShape[i] * halfW * widthScale)).add(0, y0, 0);
                            spawnParticleTo(viewers, Particle.END_ROD, eL, 1, 0.06, 0.06, 0.06, 0.01, null, true);
                            spawnParticleTo(viewers, Particle.END_ROD, eR, 1, 0.06, 0.06, 0.06, 0.01, null, true);
                        }
                    }

                    if (age <= 12 && !closing) {
                        Location tipUp = fCenter.clone().add(0, reachFrac * halfH, 0);
                        Location tipDn = fCenter.clone().add(0, -reachFrac * halfH, 0);
                        spawnParticleTo(viewers, Particle.END_ROD, tipUp, 2, 0.12, 0.12, 0.12, 0.05, null, true);
                        spawnParticleTo(viewers, Particle.END_ROD, tipDn, 2, 0.12, 0.12, 0.12, 0.05, null, true);
                    }

                    // 2. Lõi tối chiều sâu
                    int spanRows = Math.max(0, (int) Math.floor(reachFrac * mid));
                    int minRow = Math.max(1, (int) mid - spanRows);
                    int maxRow = Math.min(segs - 2, (int) mid + spanRows);
                    int coreDots = (widthScale < 0.35) ? 5 : 14;
                    for (int c = 0; c < coreDots; c++) {
                        int row = minRow + rng.nextInt(Math.max(1, maxRow - minRow + 1));
                        double y = ((row / (double) (segs - 1)) * 2.0 - 1.0) * halfH;
                        double minX = leftShape[row] * halfW * widthScale * 0.85;
                        double maxX = rightShape[row] * halfW * widthScale * 0.85;
                        double x = minX + rng.nextDouble() * Math.max(0.05, maxX - minX);
                        Location pt = fCenter.clone().add(fRight.clone().multiply(x)).add(0, y, 0);
                        spawnDustTo(viewers, pt, coreCol, (float) (2.1 + 0.7 * widthScale), 1, 0.14, 0.22, 0.14, true);
                        if (c % 5 == 0) {
                            spawnParticleTo(viewers, Particle.PORTAL, pt, 1, 0.2, 0.2, 0.2, 0.25, null, true);
                        }
                    }

                    // 3. Sóng năng lượng ngang
                    if (tendrilSpread > 0.05) {
                        for (int rIdx = 0; rIdx < tendrilRows.length; rIdx++) {
                            int row = tendrilRows[rIdx];
                            if ((Math.abs(row - mid) / mid) > reachFrac) continue;
                            double baseY = ((row / (double) (segs - 1)) * 2.0 - 1.0) * halfH;
                            for (int sideIdx = 0; sideIdx < 2; sideIdx++) {
                                double sideSign = (sideIdx == 0) ? -1.0 : 1.0;
                                double edgeX = (sideIdx == 0 ? leftShape[row] : rightShape[row]) * halfW * widthScale;
                                int tKey = rIdx * 2 + sideIdx;
                                double len = tendrilLen[tKey] * tendrilSpread;
                                double phase = tendrilPhase[tKey];
                                for (int st = 1; st <= 4; st++) {
                                    double frac = st / 4.0;
                                    double dist = frac * len;
                                    double waveY = Math.sin(frac * Math.PI * 2.8 - age * 0.46 + phase) * (0.42 + 0.55 * frac);
                                    Location tp = fCenter.clone()
                                            .add(fRight.clone().multiply(edgeX + sideSign * dist))
                                            .add(0, baseY + waveY, 0);
                                    spawnDustTo(viewers, tp, st <= 2 ? secCol : mainCol,
                                            (float) (1.45 - frac * 0.45), 1, 0.06, 0.06, 0.06, true);
                                }
                                if (tendrilSpread > 0.4 && (age + rIdx * 2 + sideIdx) % 6 == 0) {
                                    Location smokeLoc = fCenter.clone()
                                            .add(fRight.clone().multiply(edgeX + sideSign * (1.4 * tendrilSpread)))
                                            .add(0, baseY, 0);
                                    spawnParticleTo(viewers, Particle.CAMPFIRE_COSY_SMOKE, smokeLoc, 1, 0.35, 0.35, 0.35, 0.015, null, true);
                                }
                            }
                        }
                    }
                }

                // 4. Mảnh vỡ BlockDisplay (luôn cập nhật vị trí dù tạm thời không có người gần)
                for (int i = 0; i < shardCount; i++) {
                    BlockDisplay bd = shards.get(i);
                    if (bd == null || !bd.isValid()) continue;
                    int row = shardRows[i];
                    double rowDist = Math.abs(row - mid) / mid;

                    if (!closing) {
                        if (reachFrac >= rowDist) {
                            shardProg[i] = Math.min(1.0, shardProg[i] + 0.28);
                            shardDrift[i] = Math.min(1.6, shardDrift[i] + 0.07);
                        }
                    } else {
                        shardProg[i] = Math.max(0.0, shardProg[i] - 0.16);
                    }

                    if (shardProg[i] <= 0.01) continue;

                    double side = shardSides[i];
                    double edgeX = ((side < 0 ? leftShape[row] : rightShape[row]) * halfW * widthScale) * shardProg[i];
                    double outX = side * shardDrift[i] * shardSpeed[i] * shardProg[i];
                    double rawY = ((row / (double) (segs - 1)) * 2.0 - 1.0) * halfH;
                    double y = (closing ? rawY * reachFrac : rawY) + shardDrift[i] * shardYBias[i] * shardProg[i];

                    Location target = fCenter.clone()
                            .add(fRight.clone().multiply(edgeX + outX))
                            .add(fNormal.clone().multiply(shardDrift[i] * shardNormalBias[i] * shardProg[i]))
                            .add(0, y, 0);
                    bd.teleport(target);

                    float curSz = shardSizes[i] * (float) shardProg[i];
                    bd.setInterpolationDelay(0);
                    bd.setInterpolationDuration(2);
                    bd.setTransformation(new Transformation(
                            new Vector3f(-curSz * 0.5f, -curSz * 0.5f, -curSz * 0.5f),
                            new AxisAngle4f(age * 0.14f + i, 0.7f, 1.0f, 0.35f),
                            new Vector3f(curSz, curSz * 1.45f, curSz * 0.65f),
                            new AxisAngle4f()
                    ));
                }

                age += 2;
                if (age > lifeTicks) {
                    spawnParticleTo(viewers, Particle.REVERSE_PORTAL, fCenter, 22, 1.0, 1.8, 1.0, 0.16, null, true);
                    removeShards();
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 2L));
    }

    /** Chớp sáng lúc đầu rồng phá vỡ mặt khe nứt. */
    public void spawnRiftBreachFlash(World w, Location riftCenter, DragonElement elem) {
        List<Player> viewers = collectNearbyPlayers(w, riftCenter, RIFT_VIEW_DIST_SQ);
        if (viewers.isEmpty()) return;

        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        spawnParticleTo(viewers, Particle.END_ROD, riftCenter, 22, 1.8, 3.2, 1.8, 0.18, null, true);
        spawnDustTo(viewers, riftCenter, secCol, 2.6f, 16, 2.2, 3.2, 2.2, true);
        spawnDustTo(viewers, riftCenter, mainCol, 2.4f, 16, 2.6, 3.6, 2.6, true);
        spawnElementParticleForcedTo(viewers, riftCenter, elem, 24, 2.0, 2.8, 2.0, 0.16);
    }

    /** Cột sáng mảnh dẫn mắt tại tâm bãi quái/chủ để không cần ngửa cổ vẫn biết chỗ rồng sắp lao qua. */
    public void spawnRiftBeaconPillar(DragonContext ctx, Location base, double topY, DragonElement elem, int lifeTicks) {
        World w = base.getWorld();
        if (w == null) return;
        Color secCol = DragonConfig.secondaryColor(elem);
        Color mainCol = DragonConfig.primaryColor(elem);
        ctx.trackTask(new BukkitRunnable() {
            int t = 0;
            @Override
            public void run() {
                if (ctx.isEnded() || !plugin.isEnabled() || !w.equals(ctx.world()) || t >= lifeTicks) {
                    cancel();
                    return;
                }
                List<Player> viewers = collectNearbyPlayers(w, base, RIFT_VIEW_DIST_SQ);
                if (!viewers.isEmpty()) {
                    double baseY = base.getY();
                    for (int i = 0; i <= 10; i++) {
                        double y = baseY + (topY - baseY) * (i / 10.0);
                        Location p = new Location(w, base.getX(), y, base.getZ());
                        spawnDustTo(viewers, p, (i % 2 == 0) ? secCol : mainCol, 1.15f, 1, 0.12, 0.15, 0.12, true);
                        if (i % 5 == 0) spawnParticleTo(viewers, Particle.END_ROD, p, 1, 0.08, 0.08, 0.08, 0.01, null, true);
                    }
                    spawnDustTo(viewers, base.clone().add(0, 0.2, 0), mainCol, 1.3f, 3, 1.6, 0.05, 1.6, true);
                }
                t += 2;
            }
        }.runTaskTimer(plugin, 0L, 2L));
    }

    /** Vòng bụi đất đá + hạt nguyên tố bung ngang khi rồng lướt Low Flyby qua trên đầu. */
    public void spawnLowFlybyShockwave(DragonContext ctx, Location groundCenter, DragonElement elem) {
        World w = groundCenter.getWorld();
        if (w == null) return;
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        Material fallback = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Material.MAGMA_BLOCK;
            case ICE -> Material.PACKED_ICE;
            case EARTH -> Material.DEEPSLATE;
            case LIGHT -> Material.QUARTZ_BLOCK;
            case SPIRIT -> Material.OBSIDIAN;
            case WIND -> Material.STONE;
        };
        BlockData blockData = getGroundBlockData(w, groundCenter, fallback);

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;
            @Override
            public void run() {
                if (ctx.isEnded() || !plugin.isEnabled() || !w.equals(ctx.world()) || t > 12) {
                    cancel();
                    return;
                }
                List<Player> viewers = collectNearbyPlayers(w, groundCenter, RIFT_VIEW_DIST_SQ);
                if (!viewers.isEmpty()) {
                    double p = t / 12.0;
                    double radius = 2.2 + p * 9.5;
                    int pts = 20;
                    for (int i = 0; i < pts; i++) {
                        double a = (2.0 * Math.PI * i) / pts;
                        Location pt = new Location(w,
                                groundCenter.getX() + Math.cos(a) * radius,
                                groundCenter.getY() + 0.35 + (1.0 - p) * 0.4,
                                groundCenter.getZ() + Math.sin(a) * radius);
                        spawnDustTo(viewers, pt, (i % 2 == 0) ? mainCol : secCol, (float) Math.max(0.85, 2.1 - p * 1.1), 1, 0.12, 0.12, 0.12, true);
                        if (t <= 6 && i % 2 == 0) {
                            spawnParticleTo(viewers, Particle.BLOCK, pt, 2, 0.25, 0.2, 0.25, 0.16, blockData, true);
                        }
                        if (i % 4 == 0) {
                            spawnElementParticleForcedTo(viewers, pt, elem, 1, 0.18, 0.18, 0.18, 0.08);
                        }
                    }
                }
                t += 2;
            }
        }.runTaskTimer(plugin, 0L, 2L));
    }
}