package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;

public class EarthElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.EARTH; }
    @Override public String displayName() { return "Nham Sơn Trấn Thế"; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        return new Location(g.getWorld(), g.getX(), Math.min(maxY, g.getY() + 14.0), g.getZ());
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        Location slam = new Location(ctx.world(), ctx.skillTargetCenter().getX(), ctx.skillTargetCenter().getY() + 3.2, ctx.skillTargetCenter().getZ());
        Location pos;
        float pitch;
        if (execTick <= 10) {
            pos = ctx.flight().lerpLocation(ctx.skillStagingPos(), slam, ctx.flight().easeInOutQuad(execTick / 10.0));
            pitch = -35f;
        } else {
            pos = ctx.flight().lerpLocation(slam, ctx.skillStagingPos(), ctx.flight().easeInOutQuad(Math.min(1.0, (execTick - 10) / 14.0)));
            pitch = 28f;
        }
        ctx.moveMainWithPitch(pos, ctx.skillDir(), pitch, 0.42f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

        if (execTick == 10) spawnQuakeWaves(ctx, ctx.skillTargetCenter().clone(), ctx.bombMult(), ctx.elem(), false);
        if (execTick >= 25) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        spawnQuakeWaves(ctx, ctx.skillTargetCenter().clone(), ctx.bombMult() * ctx.indoorSwarmMult(), ctx.elem(), true);
    }

    private void spawnQuakeWaves(DragonContext ctx, Location center, double baseMult, DragonElement elem, boolean mini) {
        World w = center.getWorld();
        if (w == null) return;
        BlockData rock = ctx.vfx().getGroundBlockData(w, center, Material.DEEPSLATE);
        double[] mults = {1.15, 0.30, 0.30};
        double[] radii = mini ? new double[]{3.5, 5.2, 6.8} : new double[]{4.5, 6.8, 8.8};

        ctx.trackTask(new BukkitRunnable() {
            int wave = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !ctx.plugin().isEnabled() || wave >= 3) { cancel(); return; }
                double r = radii[wave];
                int pts = 18 + wave * 6;
                for (int i = 0; i < pts; i++) {
                    double a = (2.0 * Math.PI * i) / pts;
                    Location p = new Location(w, center.getX() + Math.cos(a) * r, center.getY() + 0.3, center.getZ() + Math.sin(a) * r);
                    w.spawnParticle(Particle.BLOCK, p, 3, 0.25, 0.45, 0.25, 0.18, rock);
                    ctx.vfx().spawnDust(w, p, DragonConfig.primaryColor(elem), 1.9f, 1, 0.15, 0.1, 0.15);
                }
                ctx.vfx().spawnHeavyImpact(w, center, elem, (wave == 0 ? 1.35 : 0.85) * (mini ? 0.8 : 1.0), mini);
                List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, center, r, baseMult * mults[wave], elem, false, null, 1, 1.0);
                if (wave == 0) {
                    for (LivingEntity le : hit) {
                        double resist = 1.0 - ctx.combat().getKnockbackResist(le);
                        le.setVelocity(le.getVelocity().add(new Vector(0, 0.42 * resist, 0)));
                        StatusEffectManager.applySlow(le, 30, 1.0, 2);
                    }
                }
                wave++;
            }
        }.runTaskTimer(ctx.plugin(), 0L, 10L));
    }
    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * countScale;
        Location center = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 3.0, 0, (ctx.rng().nextDouble() - 0.5) * 3.0);
        center.setY(ctx.flight().findGroundY(ctx.world(), center.getX(), ctx.skillTargetCenter().getY() + 2.5, center.getZ()));
        spawnQuakeWaves(ctx, center, scaled, elem, true);
    }
}