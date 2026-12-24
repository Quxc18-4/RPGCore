package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;

public class FireElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.FIRE; }
    @Override public String displayName() { return "Thiên Hỏa Lưu Tinh"; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        return new Location(g.getWorld(), g.getX(), Math.min(maxY, g.getY() + 18.0), g.getZ());
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        Location hover = ctx.skillStagingPos().clone().add(0, Math.sin(execTick * 0.2) * 0.5, 0);
        ctx.moveMainWithPitch(hover, ctx.skillDir(), -34f, 0.3f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

        if (execTick % 3 == 1 && execTick <= 22) {
            World w = ctx.world();
            List<LivingEntity> targets = ctx.combat().getNearbyEnemies(ctx.owner(), ctx.skillTargetCenter(), 7.5);
            Location drop = !targets.isEmpty()
                    ? targets.get(ctx.rng().nextInt(targets.size())).getLocation().clone()
                    : ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 10.0, 0, (ctx.rng().nextDouble() - 0.5) * 10.0);
            drop.setY(ctx.flight().findGroundY(w, drop.getX(), ctx.skillTargetCenter().getY() + 3.0, drop.getZ()));
            spawnMeteor(ctx, drop, ctx.bombMult(), ctx.elem(), false);
        }
        if (execTick >= 28) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        for (int i = 0; i < 6; i++) {
            Location drop = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 6.0, 0, (ctx.rng().nextDouble() - 0.5) * 6.0);
            spawnMeteor(ctx, drop, scaled, ctx.elem(), true);
        }
    }

    private void spawnMeteor(DragonContext ctx, Location impact, double baseMult, DragonElement elem, boolean mini) {
        World w = impact.getWorld();
        if (w == null) return;
        Location start = impact.clone().add((ctx.rng().nextDouble() - 0.5) * 6.0, mini ? 7.0 : 25.0, (ctx.rng().nextDouble() - 0.5) * 6.0);
        int total = mini ? 10 : 14;
        Color mainCol = DragonConfig.primaryColor(elem), secCol = DragonConfig.secondaryColor(elem);

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;
            @Override public void run() {
                if (ctx.isEnded() || ++step > total) { cancel(); return; }
                Location pos = ctx.flight().lerpLocation(start, impact, step / (double) total);
                w.spawnParticle(Particle.FLAME, pos, mini ? 4 : 8, 0.25, 0.25, 0.25, 0.03);
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pos, mini ? 1 : 3, 0.2, 0.2, 0.2, 0.01);
                ctx.vfx().spawnDust(w, pos, step % 2 == 0 ? mainCol : secCol, mini ? 1.5f : 2.6f, 2, 0.2, 0.2, 0.2);

                if (step >= total) {
                    cancel();
                    w.spawnParticle(mini ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER, impact.clone().add(0, 0.5, 0), 1);
                    ctx.vfx().spawnHeavyImpact(w, impact, elem, mini ? 0.8 : 1.25, mini);
                    ctx.combat().dealElementalAoE(ctx, impact, mini ? 3.2 : 4.0, baseMult, elem, false, ctx.skillHitCounter(), 3, 0.45);
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }
    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (4.0 * countScale);
        Location drop = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
        drop.setY(ctx.flight().findGroundY(ctx.world(), drop.getX(), ctx.skillTargetCenter().getY() + 2.5, drop.getZ()));
        spawnMeteor(ctx, drop, scaled, elem, true);
    }
}