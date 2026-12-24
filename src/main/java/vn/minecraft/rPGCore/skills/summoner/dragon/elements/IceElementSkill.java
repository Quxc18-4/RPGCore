package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.*;
import org.bukkit.entity.LivingEntity;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;

public class IceElementSkill implements IDragonElementSkill {

    @Override public ElemKind kind() { return ElemKind.ICE; }
    @Override public String displayName() { return "Hàn Băng Lăng Tiêu"; }

    @Override
    public Location computeStagingPos(DragonContext ctx, Location g, Vector dir, Vector side, double maxY) {
        Location p = g.clone().add(side.clone().multiply(9.5)).subtract(dir.clone().multiply(5.5));
        p.setY(Math.min(maxY, g.getY() + 13.5));
        return p;
    }

    @Override
    public void tickOutdoor(DragonContext ctx, int execTick) {
        World w = ctx.world();
        Location target = ctx.skillTargetCenter();
        double gY = target.getY();

        if (execTick <= 8) {
            // Nhịp 1: Vọt ngược lên cao để lịch sử đuôi cong đứng trên đỉnh
            double t = ctx.flight().easeInOutQuad(execTick / 8.0);
            Location apex = ctx.skillStagingPos().clone().add(0, 6.0 * t, 0);
            ctx.moveMainWithPitch(apex, ctx.skillDir(), (float) (28.0 * t), 0.35f);
            Location tail = ctx.tailTipPos();
            w.spawnParticle(Particle.SNOWFLAKE, tail, 6, 0.5, 0.5, 0.5, 0.04);
            ctx.vfx().spawnDust(w, tail, DragonConfig.primaryColor(ctx.elem()), 2.4f, 3, 0.35, 0.35, 0.35);
            if (execTick == 8) w.playSound(tail, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.5f, 1.4f);
        } else if (execTick <= 16) {
            // Nhịp 2: Bổ chúi chéo xuống qua đầu mục tiêu -> đuôi quật roi từ trên đỉnh xuống!
            double t = ctx.flight().easeInOutQuad((execTick - 8) / 8.0);
            Location apex = ctx.skillStagingPos().clone().add(0, 6.0, 0);
            Location whipLow = target.clone().add(ctx.skillDir().clone().multiply(6.0));
            whipLow.setY(gY + 5.0);
            Location pos = ctx.flight().lerpLocation(apex, whipLow, t);
            ctx.moveMainSmooth(pos, whipLow.toVector().subtract(apex.toVector()), 0.42f);

            // Ngay tích tắc quật xuống (execTick 12..16), bắn quạt gai băng từ vị trí đuôi!
            if (execTick == 12 || execTick == 14 || execTick == 16) {
                int shots = (execTick == 12) ? 3 : 2;
                List<LivingEntity> enemies = ctx.combat().getNearbyEnemies(ctx.owner(), target, 8.0);
                for (int i = 0; i < shots; i++) {
                    Location strike = !enemies.isEmpty()
                            ? enemies.get(ctx.rng().nextInt(enemies.size())).getLocation().clone()
                            : target.clone().add((ctx.rng().nextDouble() - 0.5) * 8.5, 0, (ctx.rng().nextDouble() - 0.5) * 8.5);
                    strike.setY(ctx.flight().findGroundY(w, strike.getX(), gY + 3.0, strike.getZ()));
                    spawnIceLance(ctx, ctx.tailTipPos(), strike, ctx.bombMult(), ctx.elem(), false);
                }
            }
        }
        ctx.updateTrails(ctx.currentPos(), ctx.currentFwd(), true);
        if (execTick >= 24) ctx.finishSkill();
    }

    @Override
    public void executeIndoor(DragonContext ctx) {
        if (ctx.miniDragons().isEmpty()) return;
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult();
        int count = Math.min(6, ctx.miniCount() + 2);
        for (int i = 0; i < count; i++) {
            Location src = ctx.miniDragons().get(i % ctx.miniDragons().size()).getBukkitDragon().getLocation();
            Location strike = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
            spawnIceLance(ctx, src, strike, scaled, ctx.elem(), true);
        }
    }

    @Override public boolean supportsIndoorSingle() { return true; }
    @Override public void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {
        double scaled = ctx.bombMult() * ctx.indoorSwarmMult() * (4.0 * countScale);
        Location strike = ctx.skillTargetCenter().clone().add((ctx.rng().nextDouble() - 0.5) * 5.5, 0, (ctx.rng().nextDouble() - 0.5) * 5.5);
        strike.setY(ctx.flight().findGroundY(ctx.world(), strike.getX(), ctx.skillTargetCenter().getY() + 2.5, strike.getZ()));
        spawnIceLance(ctx, origin, strike, scaled, elem, true);
    }

    private void spawnIceLance(DragonContext ctx, Location from, Location impact, double baseMult, DragonElement elem, boolean mini) {
        World w = impact.getWorld();
        if (w == null) return;
        int total = mini ? 6 : 8;
        Color col = DragonConfig.primaryColor(elem);
        Vector flightDir = impact.toVector().subtract(from.toVector()).normalize();
        Vector tiltAxis = flightDir.clone().crossProduct(new Vector(0, 1, 0));

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;
            @Override public void run() {
                if (ctx.isEnded() || ++step > total) { cancel(); return; }
                Location pos = ctx.flight().lerpLocation(from, impact, step / (double) total);
                w.spawnParticle(Particle.SNOWFLAKE, pos, mini ? 4 : 8, 0.16, 0.16, 0.16, 0.02);
                w.spawnParticle(Particle.END_ROD, pos, 2, 0.1, 0.1, 0.1, 0.01);
                ctx.vfx().spawnDust(w, pos, col, mini ? 1.5f : 2.2f, 2, 0.1, 0.1, 0.1);

                if (step >= total) {
                    cancel();
                    // Cắm gai băng 3D nghiêng theo góc phóng thay cho hình tam giác particle!
                    Material iceMat = ctx.rng().nextBoolean() ? Material.PACKED_ICE : Material.BLUE_ICE;
                    ctx.vfx().spawnTempSpikeDisplay(ctx, impact.clone().add(0, -0.35, 0), iceMat,
                            mini ? 0.34f : 0.55f, mini ? 2.1f : 3.4f, 0.42f, tiltAxis, 34);
                    ctx.vfx().spawnHeavyImpact(w, impact, elem, mini ? 0.75 : 1.05, mini);
                    // Thuế CC: cap 3 hit, hit 2-3 còn 40% + Slow mạnh 2s
                    List<LivingEntity> hit = ctx.combat().dealElementalAoE(ctx, impact, mini ? 2.8 : 3.5,
                            baseMult, elem, false, ctx.skillHitCounter(), 3, 0.40);
                    for (LivingEntity le : hit) StatusEffectManager.applySlow(le, 40, 1.0, 3);
                }
            }
        }.runTaskTimer(ctx.plugin(), 0L, 1L));
    }
}