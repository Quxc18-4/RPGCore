package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.*;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.nms.PuppetEnderDragon;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.HashMap;
import java.util.Map;

public class DragonFinisherController {

    private int ticks = 0;
    private Location groundCenter, burstStart, burstApex;
    private final Map<PuppetEnderDragon, Location> miniStarts = new HashMap<>();

    public void begin(DragonContext ctx) {
        ticks = 0;
        World w = ctx.world();
        LivingEntity smart = SummonPetManager.getSmartTarget(ctx.owner());
        Location g;
        if (smart != null && smart.getWorld().equals(w)) g = smart.getLocation().clone();
        else {
            RayTraceResult rt = w.rayTraceBlocks(ctx.owner().getEyeLocation(), ctx.owner().getEyeLocation().getDirection(), 32.0, FluidCollisionMode.NEVER, true);
            g = rt != null ? rt.getHitPosition().toLocation(w) : ctx.owner().getLocation().clone();
        }
        double gY = ctx.flight().findGroundY(w, g.getX(), g.getY() + 2.0, g.getZ());
        g.setY(gY);
        this.groundCenter = g;

        if (!ctx.indoorMode()) {
            this.burstStart = ctx.currentPos().clone();
            this.burstApex = g.clone().add(0, Math.min(w.getMaxHeight() - 5.0 - gY, DragonConfig.ASCEND_APEX_HEIGHT), 0);
        } else {
            double ceilY = ctx.flight().findCeilingY(w, g.getX(), gY, g.getZ(), 7.0) - 0.8;
            this.burstApex = new Location(w, g.getX(), Math.min(ceilY, gY + 5.0), g.getZ());
            miniStarts.clear();
            for (PuppetEnderDragon m : ctx.miniDragons()) {
                if (m.getBukkitDragon().isValid()) miniStarts.put(m, m.getBukkitDragon().getLocation().clone());
            }
        }

        w.playSound(g, Sound.ENTITY_ENDER_DRAGON_GROWL, 3.0f, 0.55f);
        w.playSound(g, Sound.ENTITY_WARDEN_ROAR, 2.0f, 0.8f);
        ctx.owner().sendMessage("§4§l[LỤC NGUYÊN THIÊN GIÁNG] §cLong Vương gầm vang tụ lực — §e3 giây §csau sẽ phát nổ trên không!");
    }

    /** Trả về true khi đã phát nổ xong và cần cleanup session */
    public boolean tick(DragonContext ctx, ElementalDragonProfile profile, DragonMountController mount, double diveMult) {
        World w = groundCenter.getWorld();
        if (w == null) return true;
        ticks++;
        double progress = Math.min(1.0, ticks / (double) DragonConfig.ASCEND_WARNING_TICKS);
        double easeUp = 1.0 - Math.pow(1.0 - progress, 1.8);
        Color col = DragonConfig.primaryColor(ctx.elem());

        if (ticks % 2 == 0) {
            ctx.vfx().spawnTelegraphSpiral(w, groundCenter, 8.0, ctx.elem(), ticks);
            double pullA = ticks * 0.45;
            Location pull = burstApex.clone().add(Math.cos(pullA) * (7.0 - 5.0 * progress), -3.0 + Math.sin(ticks * 0.3) * 1.5, Math.sin(pullA) * (7.0 - 5.0 * progress));
            w.spawnParticle(Particle.END_ROD, pull, 3, 0.3, 0.3, 0.3, 0.02);
            ctx.vfx().spawnDust(w, pull, col, 2.0f, 2, 0.2, 0.2, 0.2);
        }
        if (ticks % 6 == 0) {
            for (int i = 0; i < 6; i++) {
                double a = (2.0 * Math.PI * i) / 6.0 + progress * 1.4;
                Location rim = new Location(w, groundCenter.getX() + Math.cos(a) * 7.8, groundCenter.getY(), groundCenter.getZ() + Math.sin(a) * 7.8);
                ctx.vfx().spawnVerticalPillar(w, rim, burstApex.getY() - 2.0, col, 1.3f, 8, ctx.elem());
            }
        }
        if (ticks == 25 || ticks == 45) w.playSound(burstApex, Sound.ENTITY_WARDEN_SONIC_CHARGE, 2.0f, 0.85f + (float) (progress * 0.5));

        if (!ctx.indoorMode() && burstStart != null) {
            double r = (1.0 - progress) * 4.5, spin = ticks * 0.14;
            Location pos = ctx.flight().lerpLocation(burstStart, burstApex, easeUp)
                    .add(Math.cos(spin) * r, Math.sin(ticks * 0.35) * 0.3, Math.sin(spin) * r);
            ctx.moveMainSmooth(pos, groundCenter.toVector().subtract(pos.toVector()), 0.30f);
            mount.syncUnridden(pos);
            ctx.updateTrails(pos, ctx.currentFwd(), true);
        } else {
            int idx = 0, sz = Math.max(1, ctx.miniDragons().size());
            for (PuppetEnderDragon m : ctx.miniDragons()) {
                Location st = miniStarts.get(m);
                if (!m.getBukkitDragon().isValid() || st == null) continue;
                double a = ticks * 0.26 + (2.0 * Math.PI * idx++) / sz, r = 2.6 * (1.0 - progress * 0.65);
                Location base = ctx.flight().lerpLocation(st, burstApex, easeUp);
                Location pos = new Location(w, base.getX() + Math.cos(a) * r, base.getY(), base.getZ() + Math.sin(a) * r);
                float[] yp = ctx.flight().rawDragonYawPitch(groundCenter.toVector().subtract(pos.toVector()));
                m.applyPose(pos.getX(), pos.getY(), pos.getZ(), yp[0], yp[1]);
                ctx.vfx().spawnDust(w, pos, col, 1.4f, 1, 0.1, 0.1, 0.1);
            }
        }

        if (ticks >= DragonConfig.ASCEND_WARNING_TICKS) {
            w.spawnParticle(Particle.EXPLOSION_EMITTER, burstApex, 4, 2.2, 1.8, 2.2, 0);
            w.spawnParticle(Particle.FIREWORK, burstApex, 55, 3.0, 2.5, 3.0, 0.35);
            ctx.vfx().spawnSphereBurst(w, burstApex, 8.5, 56, col, 2.8f, ctx.elem());
            ctx.vfx().spawnVerticalPillar(w, groundCenter, burstApex.getY(), col, 2.6f, 20, ctx.elem());
            for (int i = 0; i < 8; i++) {
                double a = (2.0 * Math.PI * i) / 8.0;
                ctx.vfx().spawnVerticalPillar(w, new Location(w, groundCenter.getX() + Math.cos(a) * 6.0, groundCenter.getY(), groundCenter.getZ() + Math.sin(a) * 6.0),
                        burstApex.getY(), col, 1.8f, 14, ctx.elem());
            }
            w.spawnParticle(Particle.EXPLOSION_EMITTER, groundCenter.clone().add(0, 1.0, 0), 3, 2.0, 0.6, 2.0, 0);
            profile.spawnAllElementsBurst(w, groundCenter, 8.0);
            ctx.vfx().spawnHeavyImpact(w, groundCenter, ctx.elem(), 1.65, ctx.indoorMode());
            w.playSound(burstApex, Sound.ENTITY_GENERIC_EXPLODE, 2.8f, 0.55f);
            w.playSound(groundCenter, Sound.ENTITY_WARDEN_SONIC_BOOM, 2.6f, 0.72f);
            w.playSound(groundCenter, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2.2f, 0.65f);

            double finalMult = ctx.indoorMode() ? (diveMult * ctx.indoorSwarmMult()) : diveMult;
            ctx.combat().dealElementalAoE(ctx, groundCenter, 8.0, finalMult, ctx.elem(), true, null, 1, 1.0);
            ctx.vfx().spawnSkyAftershock(burstApex.clone(), groundCenter.clone(), col, ctx.elem());
            return true;
        }
        return false;
    }
}