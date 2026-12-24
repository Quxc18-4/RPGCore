package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.*;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;

public class WindElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.WIND; }
    @Override public String displayName() { return "Cuồng Phong Quét Trời"; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        Location p = g.clone().subtract(dir.clone().multiply(13.0));
        p.setY(Math.min(maxY, g.getY() + 10.5));
        return p;
    }

    @Override
    public Vector windupFaceDirection(DragonContext ctx) { return ctx.skillDir().clone(); }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        double t = Math.min(1.0, execTick / 22.0);
        Location baseLine = ctx.flight().lerpLocation(ctx.skillStagingPos(), ctx.skillDashEndPos(), t);
        Vector right = ctx.skillDir().clone().crossProduct(new Vector(0, 1, 0)).normalize();

        // Xoắn ốc nghiêng 40°: tạo cảm giác lộn vòng kiểu Hình 1 nhưng KHÔNG lật ngược bụng 180°
        double phi = t * Math.PI * 2.0;
        double loopR = 4.6;
        double sinP = Math.sin(phi), cosP = Math.cos(phi);
        Location pos = baseLine.clone()
                .add(right.clone().multiply(sinP * loopR * 0.72))
                .add(0, (1.0 - cosP) * loopR * 0.68, 0);

        Vector tangent = ctx.skillDir().clone().multiply(1.35)
                .add(right.clone().multiply(cosP * 0.85))
                .add(new Vector(0, sinP * 0.75, 0)).normalize();
        ctx.moveMainSmooth(pos, tangent, 0.36f);
        ctx.updateTrails(pos, tangent, true);

        double gY = ctx.skillTargetCenter().getY();
        if (execTick % 5 == 0 && execTick <= 20) {
            ctx.combat().dealElementalAoE(ctx, new Location(ctx.world(), pos.getX(), gY + 1.0, pos.getZ()), 4.5,
                    ctx.bombMult() * 0.62, ctx.elem(), false, ctx.skillHitCounter(), 2, 0.65);
        }
        if (execTick == 5 || execTick == 11 || execTick == 17) {
            spawnTornado(ctx, new Location(ctx.world(), pos.getX(), gY, pos.getZ()), ctx.bombMult() * 0.60, ctx.elem(), false);
        }
        if (execTick >= 24) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        spawnTornado(ctx, ctx.skillTargetCenter().clone(), scaled * 0.65, ctx.elem(), true);
        spawnTornado(ctx, ctx.skillTargetCenter().clone().add(2.5, 0, 0), scaled * 0.60, ctx.elem(), true);
    }

    private void spawnTornado(DragonContext ctx, Location origin, double burstMult, DragonElement elem, boolean mini) {
        World w = origin.getWorld();
        if (w == null) return;
        Color col = DragonConfig.primaryColor(elem);
        double pullR = mini ? 4.5 : 6.0, height = mini ? 3.8 : 6.2;

        ctx.trackTask(new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled()) { cancel(); return; }
                t += 2;
                for (int h = 0; h < 6; h++) {
                    double ratio = h / 5.0, r = 0.6 + ratio * (mini ? 1.8 : 2.8), a = t * 0.55 + h * 1.1;
                    Location p = origin.clone().add(Math.cos(a) * r, ratio * height, Math.sin(a) * r);
                    w.spawnParticle(Particle.CLOUD, p, 1, 0.08, 0.05, 0.08, 0.01);
                    ctx.vfx().spawnDust(w, p, col, 1.25f, 1, 0.05, 0.05, 0.05);
                }
                if (t % 6 == 0 && t < 28) {
                    w.spawnParticle(Particle.SWEEP_ATTACK, origin.clone().add(0, 1.4, 0), 1, 0.6, 0.6, 0.6, 0);
                    for (LivingEntity le : ctx.combat().getNearbyEnemies(ctx.owner(), origin, pullR)) {
                        Vector pull = origin.toVector().subtract(le.getLocation().toVector()).setY(0);
                        if (pull.lengthSquared() > 0.25) {
                            double resist = 1.0 - ctx.combat().getKnockbackResist(le);
                            le.setVelocity(le.getVelocity().add(pull.normalize().multiply(0.28 * resist)));
                        }
                    }
                }
                if (t >= 30) {
                    cancel();
                    ctx.vfx().spawnHeavyImpact(w, origin, elem, mini ? 0.75 : 1.05, mini);
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, origin, pullR * 0.85, burstMult, elem, false, null, 1, 1.0);
                    for (LivingEntity le : hit) {
                        double resist = 1.0 - ctx.combat().getKnockbackResist(le);
                        le.setVelocity(le.getVelocity().add(new Vector(0, 0.52 * resist, 0)));
                    }
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 2L));
    }
    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (1.4 * countScale);
        Location strike = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 4.5, 0, (ctx.rng().nextDouble() - 0.5) * 4.5);
        strike.setY(ctx.flight().findGroundY(ctx.world(), strike.getX(), ctx.skillTargetCenter().getY() + 2.5, strike.getZ()));
        spawnTornado(ctx, strike, scaled, elem, true);
    }
}