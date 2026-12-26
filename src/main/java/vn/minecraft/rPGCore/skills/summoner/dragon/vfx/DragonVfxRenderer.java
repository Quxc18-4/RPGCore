package vn.minecraft.rPGCore.skills.summoner.dragon.vfx;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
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
import java.util.Deque;
import java.util.Random;

public class DragonVfxRenderer {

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

    public void updateTrailsAndAura(World world, Location center, Vector forward, DragonElement elem,
                                    int elapsedTicks, float yawDelta, boolean intense) {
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

        renderRibbon(world, leftWingTrail, mainCol, secCol, intense ? 2.2f : 1.75f, elem, elapsedTicks);
        renderRibbon(world, rightWingTrail, mainCol, secCol, intense ? 2.2f : 1.75f, elem, elapsedTicks);
        renderRibbon(world, tailTrail, secCol, mainCol, intense ? 2.4f : 1.9f, elem, elapsedTicks);

        int motes = intense ? 5 : 2;
        for (int i = 0; i < motes; i++) {
            Location p = center.clone().add((rng.nextDouble() - 0.5) * 7.0, (rng.nextDouble() - 0.5) * 3.4, (rng.nextDouble() - 0.5) * 7.0);
            if (i % 2 == 0) spawnAmbientMote(world, p, elem, 1, 0.15, 0.03);
            else spawnDust(world, p, (i % 3 == 0) ? secCol : mainCol, intense ? 1.55f : 1.15f, 1, 0.12, 0.1, 0.12);
        }
    }

    private void push(Deque<Location> q, Location p) {
        q.addFirst(p.clone());
        while (q.size() > DragonConfig.TRAIL_HISTORY) q.removeLast();
    }

    private void renderRibbon(World w, Deque<Location> q, Color head, Color tail, float maxSize, DragonElement elem, int tick) {
        int idx = 0, total = q.size();
        for (Location p : q) {
            double ratio = 1.0 - (idx / (double) Math.max(1, total));
            if (idx % 2 == 0 || ratio > 0.72) {
                spawnDust(w, p, idx <= 1 ? tail : head, (float) Math.max(0.65, maxSize * ratio), 1, 0.04, 0.04, 0.04);
            }
            if (idx == 0 && tick % 2 == 0) profile.spawnElementParticle(w, p, elem, 1, 0.08, 0.08, 0.08, 0.01);
            idx++;
        }
    }

    public void spawnDust(World w, Location loc, Color color, float size, int count, double ox, double oy, double oz) {
        w.spawnParticle(Particle.DUST, loc, count, ox, oy, oz, 0.0, new Particle.DustOptions(color, size));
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
        Material fallback = switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Material.MAGMA_BLOCK;
            case ICE -> Material.PACKED_ICE;
            case EARTH -> Material.DEEPSLATE;
            case LIGHT -> Material.QUARTZ_BLOCK;
            case SPIRIT -> Material.OBSIDIAN;
            case WIND -> Material.STONE;
        };
        BlockData data = getGroundBlockData(world, center, fallback);
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.2, 0), (int) ((mini ? 10 : 20) * scale), 0.55 * scale, 0.25, 0.55 * scale, 0.22, data);
        world.spawnParticle(Particle.CRIT, center.clone().add(0, 0.5, 0), (int) (14 * scale), 0.45 * scale, 0.45 * scale, 0.45 * scale, 0.35);
        world.spawnParticle(Particle.END_ROD, center.clone().add(0, 0.4, 0), (int) (8 * scale), 0.35 * scale, 0.6 * scale, 0.35 * scale, 0.16);
        spawnDust(world, center.clone().add(0, 0.45, 0), secCol, (float) (2.1 * Math.min(1.4, scale)), 5, 0.5 * scale, 0.3, 0.5 * scale);
        spawnDust(world, center.clone().add(0, 0.75, 0), mainCol, (float) (2.5 * Math.min(1.4, scale)), 4, 0.8 * scale, 0.45, 0.8 * scale);
        profile.spawnElementParticle(world, center.clone().add(0, 0.4, 0), elem, mini ? 8 : 16, 0.8 * scale, 0.5 * scale, 0.8 * scale, 0.12);

        if (playDefaultSfx) {
            world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, mini ? 0.55f : 0.95f, 0.78f);
            world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_CRIT, mini ? 0.6f : 1.0f, 1.3f);
            world.playSound(center, elem.sound, mini ? 0.45f : 0.85f, 1.15f);
        }
    }

    /** Âm thanh va chạm riêng theo từng hệ (không chèn EXPLODE / ATTACK_CRIT). */
    public void playElementImpactSound(World w, Location loc, DragonElement elem, boolean mini, boolean isBeam) {
        float v = (mini ? 0.45f : 0.78f) * (isBeam ? 1.1f : 1.0f);
        float jitter = rng.nextFloat() * 0.14f;
        switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> {
                w.playSound(loc, Sound.ITEM_FIRECHARGE_USE, v * 0.9f, 0.88f + jitter);
                w.playSound(loc, Sound.ENTITY_BLAZE_SHOOT, v * 0.55f, 1.15f + jitter);
            }
            case ICE -> {
                w.playSound(loc, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, v * 0.85f, 1.25f + jitter);
                w.playSound(loc, Sound.BLOCK_POWDER_SNOW_BREAK, v * 0.8f, 0.95f + jitter);
            }
            case WIND -> {
                w.playSound(loc, Sound.ENTITY_BREEZE_WIND_BURST, v * 0.85f, 1.08f + jitter);
                w.playSound(loc, Sound.ENTITY_BREEZE_SHOOT, v * 0.5f, 1.2f + jitter);
            }
            case EARTH -> {
                w.playSound(loc, Sound.BLOCK_DEEPSLATE_BREAK, v * 0.95f, 0.72f + jitter);
                w.playSound(loc, Sound.BLOCK_BASALT_BREAK, v * 0.7f, 0.85f + jitter);
            }
            case SPIRIT -> {
                w.playSound(loc, Sound.PARTICLE_SOUL_ESCAPE, v, 0.82f + jitter);
                w.playSound(loc, Sound.BLOCK_SOUL_SAND_BREAK, v * 0.65f, 0.9f + jitter);
            }
            case LIGHT -> {
                w.playSound(loc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, v * 0.9f, 1.35f + jitter);
                w.playSound(loc, Sound.BLOCK_ENCHANTMENT_TABLE_USE, v * 0.6f, 1.25f + jitter);
            }
        }
    }

    /** Tiếng nền rất nhẹ khi bãi lầy DoT nhấp sát thương (gọi thưa 1 lần/giây). */
    public void playElementPoolTickSound(World w, Location loc, DragonElement elem, boolean mini) {
        float v = mini ? 0.16f : 0.28f;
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
        profile.spawnElementParticle(w, center, elem, 24, radius * 0.45, radius * 0.45, radius * 0.45, 0.12);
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
}