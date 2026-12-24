package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class LightElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.LIGHT; }
    @Override public String displayName() { return "Thánh Quang Phán Quyết"; }
    @Override public double telegraphRadius() { return 8.0; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        return new Location(g.getWorld(), g.getX(), Math.min(maxY, g.getY() + 19.0), g.getZ());
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        ctx.moveMainWithPitch(ctx.skillStagingPos().clone().add(0, Math.sin(execTick * 0.2) * 0.4, 0), ctx.skillDir(), -30f, 0.3f);
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);

        World w = ctx.world();
        if (execTick == 4) {
            spawnPillar(ctx, ctx.skillTargetCenter().clone(), ctx.currentPos().getY(), 4.2, ctx.bombMult() * 1.10, null, ctx.elem(), false);
        }
        if (execTick == 10) {
            List<LivingEntity> targets = ctx.combat().getNearbyEnemies(ctx.owner(), ctx.skillTargetCenter(), 8.0);
            for (int i = 0; i < 5; i++) {
                Location strike = i < targets.size()
                        ? targets.get(i).getLocation().clone()
                        : ctx.skillTargetCenter().clone().add(Math.cos(2.0 * Math.PI * i / 5.0) * 5.2, 0, Math.sin(2.0 * Math.PI * i / 5.0) * 5.2);
                strike.setY(ctx.flight().findGroundY(w, strike.getX(), ctx.skillTargetCenter().getY() + 3.0, strike.getZ()));
                spawnPillar(ctx, strike, ctx.currentPos().getY(), 2.4, ctx.bombMult() * 0.30, ctx.skillHitCounter(), ctx.elem(), true);
            }
        }
        if (execTick >= 24) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * 1.25;
        spawnPillar(ctx, ctx.skillTargetCenter().clone(), ctx.skillTargetCenter().getY() + 6.5, 5.2, scaled, null, ctx.elem(), false);
    }

    private void spawnPillar(DragonContext ctx, Location impact, double topY, double radius, double mult,
                             Map<UUID, Integer> hitCounter, DragonElement elem, boolean subRay) {
        World w = impact.getWorld();
        if (w == null) return;
        ctx.vfx().spawnVerticalPillar(w, impact, topY, DragonConfig.primaryColor(elem), subRay ? 1.5f : 2.5f, subRay ? 12 : 20, elem);
        w.spawnParticle(Particle.TOTEM_OF_UNDYING, impact.clone().add(0, 1.0, 0), subRay ? 8 : 22, 0.8, 1.2, 0.8, 0.25);
        ctx.vfx().spawnHeavyImpact(w, impact, elem, subRay ? 0.7 : 1.25, subRay);
        ctx.combat().dealElementalAoE(ctx, impact, radius, mult, elem, false, hitCounter, subRay ? 2 : 1, 1.0);
    }
    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (1.25 * countScale);
        Location impact = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 4.5, 0, (ctx.rng().nextDouble() - 0.5) * 4.5);
        impact.setY(ctx.flight().findGroundY(ctx.world(), impact.getX(), ctx.skillTargetCenter().getY() + 2.5, impact.getZ()));
        double topY = Math.max(origin.getY() + 1.5, impact.getY() + 5.5);
        spawnPillar(ctx, impact, topY, 3.6, scaled, null, elem, true);
    }
}