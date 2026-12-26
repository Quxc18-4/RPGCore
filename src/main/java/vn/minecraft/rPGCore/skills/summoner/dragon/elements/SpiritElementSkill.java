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

public class SpiritElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.SPIRIT; }
    @Override public String displayName() { return "Hồn Ba Chấn Nộ"; }
    @Override public double telegraphRadius() { return 9.0; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        Location p = g.clone().subtract(dir.clone().multiply(10.0));
        p.setY(Math.min(maxY, g.getY() + 15.5));
        return p;
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        Location low = new Location(ctx.world(), ctx.skillTargetCenter().getX(), ctx.skillTargetCenter().getY() + 3.0, ctx.skillTargetCenter().getZ());
        if (execTick <= 10) {
            Location pos = ctx.flight().lerpLocation(ctx.skillStagingPos(), low, ctx.flight().easeInOutQuad(execTick / 10.0));
            ctx.moveMainSmooth(pos, low.toVector().subtract(ctx.skillStagingPos().toVector()), 0.40f);
        } else {
            Location retreat = low.clone().add(ctx.skillDir().clone().multiply(11.0)).add(0, 12.0, 0);
            Location pos = ctx.flight().lerpLocation(low, retreat, ctx.flight().easeInOutQuad(Math.min(1.0, (execTick - 10) / 14.0)));
            ctx.moveMainSmooth(pos, retreat.toVector().subtract(low.toVector()), 0.34f);
        }
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

        if (execTick == 10) triggerForcefield(ctx, low, 9.0, ctx.bombMult() * 1.65, ctx.elem(), false);
        if (execTick >= 24) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        triggerForcefield(ctx, ctx.skillTargetCenter().clone().add(0, 1.5, 0), 7.5, ctx.bombMult() * ctx.indoorSwarmMult() * 1.55, ctx.elem(), true);
    }

    private void triggerForcefield(DragonContext ctx, Location center, double radius, double mult, DragonElement elem, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;
        Color mainCol = DragonConfig.primaryColor(elem), secCol = DragonConfig.secondaryColor(elem);
        ctx.vfx().spawnSphereBurst(w, center, radius * 0.72, mini ? 30 : 48, mainCol, 2.5f, elem);
        ctx.vfx().spawnHeavyImpact(w, center, elem, mini ? 0.95 : 1.4, mini);
        w.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, mini ? 1.2f : 2.1f, 1.15f);

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;
            @Override public void run() {
                if (ctx.isEnded() || ++step > 8) { cancel(); return; }
                double r = (step / 8.0) * radius;
                for (int i = 0; i < 24; i++) {
                    double a = (2.0 * Math.PI * i) / 24;
                    Location p = new Location(w, center.getX() + Math.cos(a) * r, center.getY() + 0.6, center.getZ() + Math.sin(a) * r);
                    ctx.vfx().spawnDust(w, p, step % 2 == 0 ? mainCol : secCol, (float) (2.6 - step * 0.2), 1, 0.08, 0.12, 0.08);
                    if (i % 3 == 0) w.spawnParticle(Particle.SOUL_FIRE_FLAME, p, 1, 0.1, 0.1, 0.1, 0.03);
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));

        List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center, radius, mult, elem, false, null, 1, 1.0);
        for (LivingEntity le : hit) {
            Vector push = le.getLocation().toVector().subtract(center.toVector()).setY(0);
            if (push.lengthSquared() < 0.05) push = new Vector(ctx.rng().nextDouble() - 0.5, 0, ctx.rng().nextDouble() - 0.5);
            double resist = 1.0 - ctx.combat().getKnockbackResist(le);
            le.setVelocity(push.normalize().multiply((mini ? 0.95 : 1.35) * resist).setY((mini ? 0.36 : 0.48) * resist));
        }
    }
    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (1.55 * countScale);
        Location center = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 3.0, 1.5, (ctx.rng().nextDouble() - 0.5) * 3.0);
        triggerForcefield(ctx, center, 5.2, scaled, elem, true);
    }
}