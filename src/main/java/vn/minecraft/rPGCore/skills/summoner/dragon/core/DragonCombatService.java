package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
//import vn.minecraft.rPGCore.skills.summoner.dragon.vfx.DragonRegionThrottle;
import vn.minecraft.rPGCore.skills.summoner.dragon.vfx.DragonVfxRenderer;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;

public class DragonCombatService {

    //private static final DragonRegionThrottle INDOOR_POOL_VFX_THROTTLE = new DragonRegionThrottle(650L);

    private final JavaPlugin plugin;
    private final ElementalDragonProfile profile;
    private final DragonVfxRenderer vfx;
    private final Random rng;

    public DragonCombatService(JavaPlugin plugin, ElementalDragonProfile profile, DragonVfxRenderer vfx, Random rng) {
        this.plugin = plugin;
        this.profile = profile;
        this.vfx = vfx;
        this.rng = rng;
    }

    public double getKnockbackResist(LivingEntity target) {
        AttributeInstance attr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        return attr == null ? 0.0 : Math.max(0.0, Math.min(1.0, attr.getValue()));
    }

    public List<LivingEntity> getNearbyEnemies(Player owner, Location center, double radius) {
        List<LivingEntity> list = new ArrayList<>();
        World world = center.getWorld();
        if (world == null) return list;
        for (Entity e : world.getNearbyEntities(center, radius, 6.0, radius)) {
            if (e instanceof LivingEntity le && le.isValid() && !le.isDead() && CombatManager.canTarget(owner, le)) {
                list.add(le);
            }
        }
        return list;
    }

    public List<LivingEntity> getStackedTargets(Player owner, int maxTargets) {
        List<LivingEntity> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        World world = owner.getWorld();

        if (owner.hasMetadata(DragonConfig.META_TARGET_STACK)) {
            for (MetadataValue mv : owner.getMetadata(DragonConfig.META_TARGET_STACK)) {
                if (mv.value() instanceof Iterable<?> it) {
                    for (Object item : it) {
                        if (item instanceof LivingEntity le && le.isValid() && !le.isDead()
                                && le.getWorld().equals(world)
                                && le.getLocation().distanceSquared(owner.getLocation()) <= 42.0 * 42.0
                                && CombatManager.canTarget(owner, le)
                                && seen.add(le.getUniqueId())) {
                            result.add(le);
                            if (result.size() >= maxTargets) return result;
                        }
                    }
                }
            }
        }
        if (result.isEmpty()) {
            LivingEntity smart = SummonPetManager.getSmartTarget(owner);
            if (smart != null && smart.isValid() && !smart.isDead() && smart.getWorld().equals(world)
                    && CombatManager.canTarget(owner, smart)) {
                result.add(smart);
            }
        }
        return result;
    }

    public List<LivingEntity> dealElementalAoE(DragonContext ctx, Location center, double radius, double baseMult,
                                               DragonElement element, boolean fromUltFinisher,
                                               Map<UUID, Integer> hitCounter, int maxHits, double subsequentMult) {
        return dealElementalAoEInternal(ctx, center, radius, baseMult, element,
                fromUltFinisher, hitCounter, maxHits, subsequentMult, null);
    }

    private List<LivingEntity> dealElementalAoEInternal(DragonContext ctx, Location center, double radius, double baseMult,
                                                        DragonElement element, boolean fromUltFinisher,
                                                        Map<UUID, Integer> hitCounter, int maxHits,
                                                        double subsequentMult, boolean[] outHitAny) {
        Player owner = ctx.owner();
        RPGPlayer rpgOwner = ctx.rpgOwner();
        World world = center.getWorld();
        List<LivingEntity> hits = new ArrayList<>();
        if (world == null || !owner.isOnline()) return hits;

        double summonBonusPct = rpgOwner.getTotalStatsMap().getOrDefault("Sát thương Triệu hồi", 0.0);
        double resonanceDmgBonus = 0.0;
        double resonanceBurnChancePct = 0.0;
        double resonanceSlowChancePct = 0.0;

        if (owner.hasMetadata("Resonance_Stats")) {
            List<MetadataValue> meta = owner.getMetadata("Resonance_Stats");
            if (!meta.isEmpty() && meta.get(0).value() instanceof Map<?, ?> map) {
                resonanceDmgBonus = readMapDouble(map, "DamageMultiplier");
                resonanceBurnChancePct = readMapDouble(map, "BurnChance") * 100.0;
                resonanceSlowChancePct = readMapDouble(map, "SlowChance") * 100.0;
            }
        }

        // Khớp công thức tổng hệ số của CombatManager.calculatePetDamage (không bị swarmPenalty / chia crit)
        double summonMult = 1.0 + (summonBonusPct / 100.0) + resonanceDmgBonus;
        double extraPen = profile.getExtraMagicPen(element);
        String markKey = "Summoner_Mark_" + owner.getUniqueId();
        boolean hitAny = false;

        for (Entity e : world.getNearbyEntities(center, radius, Math.max(3.5, radius * 0.85), radius)) {
            if (!(e instanceof LivingEntity target) || target.isDead() || !target.isValid()) continue;
            if (!CombatManager.canTarget(owner, target)) continue;

            double adjMult = baseMult * summonMult;
            long markExp = readLong(target, markKey);
            boolean hasMark = markExp > System.currentTimeMillis();
            if (hasMark) adjMult *= 1.30;
            else if (markExp > 0L) target.removeMetadata(markKey, plugin);

            if (hitCounter != null) {
                int count = hitCounter.merge(target.getUniqueId(), 1, Integer::sum);
                if (count > maxHits) continue;
                if (count >= 2) adjMult *= subsequentMult;
            }

            double dmg = CombatManager.calculateDamage(owner, rpgOwner, target, adjMult, extraPen, 0.0, 0.0, true, false);
            if (hasMark && target.getCustomName() != null
                    && ChatColor.stripColor(target.getCustomName()).contains("Dummy")) {
                owner.sendMessage("§d[Long Vương - Đánh dấu x1.30] §7(" + element.displayName + ")");
            }

            boolean hadGhost = owner.hasMetadata("Ghost_L_Blocker");
            if (!hadGhost) owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
            try { CombatManager.applySkillDamage(owner, target, dmg); }
            finally { if (!hadGhost) owner.removeMetadata("Ghost_L_Blocker", plugin); }

            hitAny = true;
            if (outHitAny != null) outHitAny[0] = true;
            if (!target.isValid() || target.isDead()) continue;
            hits.add(target);

            if (resonanceBurnChancePct > 0.0 && (rng.nextDouble() * 100.0) <= resonanceBurnChancePct) {
                StatusEffectManager.applyBurn(target, 60);
            }
            if (resonanceSlowChancePct > 0.0 && (rng.nextDouble() * 100.0) <= resonanceSlowChancePct) {
                StatusEffectManager.applySlow(
                        target,
                        StatusEffectManager.EffectSource.debuff("summoner_resonance", ctx.level(), owner),
                        40, 0.30, 1
                );
            }
            if (fromUltFinisher) {
                StatusEffectManager.applySlow(
                        target,
                        StatusEffectManager.EffectSource.debuff("summoner_dragon_ult", ctx.level(), owner),
                        40, 1.0, 5
                );
            }
            profile.applyElementOnTarget(owner, target, center, element, fromUltFinisher);
        }
        if (hitAny || fromUltFinisher) profile.triggerOwnerElementEffect(owner, rpgOwner, ctx.level(), element, fromUltFinisher);
        return hits;
    }

    /** Animation Special BA: Vọt lên (+3 block) -> khựng gập cổ (-34°) -> xả quạt đa mục tiêu Stack */
    public boolean tickSpecialBA(DragonContext ctx, Location basePos, List<LivingEntity> targets, int tick,
                                 double baImpactMult, double baPoolMult) {
        World world = ctx.world();
        targets.removeIf(le -> le == null || !le.isValid() || le.isDead() || !le.getWorld().equals(world));
        if (targets.isEmpty()) return true;

        Location centroid = new Location(world, 0, 0, 0);
        for (LivingEntity le : targets) centroid.add(le.getLocation());
        centroid.multiply(1.0 / targets.size());
        Vector flat = centroid.toVector().subtract(basePos.toVector()).setY(0);
        if (flat.lengthSquared() < 1e-4) flat = ctx.currentFwd().clone().setY(0);
        if (flat.lengthSquared() < 1e-4) flat = new Vector(0, 0, 1);
        flat.normalize();

        if (tick <= DragonConfig.SBA_RISE_END_TICK) {
            double p = ctx.flight().easeInOutQuad(tick / (double) DragonConfig.SBA_RISE_END_TICK);
            Location risePos = basePos.clone().add(flat.clone().multiply(0.35 * p)).add(0, 3.0 * p, 0);
            ctx.moveMainWithPitch(risePos, flat, (float) (30.0 * p), 0.35f);
            Location mouth = risePos.clone().add(flat.clone().multiply(3.8)).add(0, 1.2, 0);
            vfx.spawnAmbientMote(world, mouth, ctx.elem(), 4, 0.85, 0.08);
            vfx.spawnDust(world, mouth, DragonConfig.secondaryColor(ctx.elem()), 2.2f, 3, 0.4, 0.4, 0.4);
        } else {
            double dipP = Math.min(1.0, (tick - DragonConfig.SBA_RISE_END_TICK) / (double) (DragonConfig.SBA_DIP_END_TICK - DragonConfig.SBA_RISE_END_TICK));
            Location dipPos = basePos.clone().add(flat.clone().multiply(0.35)).add(0, 3.0 - 1.45 * ctx.flight().easeInOutQuad(dipP), 0);
            ctx.moveMainWithPitch(dipPos, flat, (float) (30.0 - 64.0 * dipP), 0.48f);

            if (tick == DragonConfig.SBA_DIP_END_TICK) {
                Location mouth = dipPos.clone().add(flat.clone().multiply(4.1)).add(0, -0.7, 0);
                double perTarget = targets.size() == 1 ? (baImpactMult * 1.15) : (baImpactMult * 0.80);
                world.playSound(mouth, Sound.ENTITY_ENDER_DRAGON_SHOOT, 1.9f, 0.9f);
                int beamIdx = 0;
                for (LivingEntity target : new ArrayList<>(targets)) {
                    if (CombatManager.canTarget(ctx.owner(), target)) {
                        boolean leadSfx = (beamIdx++ == 0);
                        fireBreathProjectile(ctx, mouth, target.getLocation().add(0, 0.9, 0),
                                perTarget, baPoolMult * 0.65, ctx.elem(), true, false, leadSfx);
                    }
                }
                ctx.owner().spigot().sendMessage(ChatMessageType.ACTION_BAR,
                        TextComponent.fromLegacyText("§6[Long Vương] §eLiên Xạ " + targets.size() + " mục tiêu Stack!"));
            }
        }
        ctx.updateTrails(ctx.currentPos(), flat, true);
        return tick >= DragonConfig.SBA_TOTAL_TICKS;
    }

    public void fireBreathProjectile(DragonContext ctx, Location from, Location to, double impactMult, double poolMult,
                                     DragonElement elem, boolean isBeam, boolean playSound) {
        fireBreathProjectile(ctx, from, to, impactMult, poolMult, elem, isBeam, playSound, playSound);
    }

    public void fireBreathProjectile(DragonContext ctx, Location from, Location to, double impactMult, double poolMult,
                                     DragonElement elem, boolean isBeam, boolean playLaunchSound, boolean playImpactSound) {
        World w = from.getWorld();
        if (w == null) return;
        // [TẠM TẮT RỒNG CON]
        // final boolean isIndoor = ctx.indoorMode();
        if (playLaunchSound) {
            w.playSound(from, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.85f, 1.18f);
        }

        Location start = from.clone(), end = to.clone();
        int totalSteps = isBeam
                ? Math.max(6, (int) Math.min(14, start.distance(end) / 2.2))
                : Math.max(8, (int) Math.min(22, Math.max(1.0, start.distance(end)) / 1.7));
        Color mainCol = DragonConfig.primaryColor(elem), secCol = DragonConfig.secondaryColor(elem);
        // [TẠM TẮT RỒNG CON]
        // final int stepInc = isIndoor ? 2 : 1;
        // final long period = isIndoor ? 2L : 1L;
        final int stepInc = 1;
        final long period = 1L;

        ctx.trackTask(new BukkitRunnable() {
            int step = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !plugin.isEnabled() || !w.equals(ctx.world())) {
                    cancel();
                    return;
                }
                step = Math.min(totalSteps, step + stepInc);
                double t = step / (double) totalSteps;
                Location pos = ctx.flight().lerpLocation(start, end, t);
                if (!isBeam) pos.add(0, Math.sin(t * Math.PI) * 1.25, 0);

                // [TẠM TẮT RỒNG CON]
            /*
            if (isIndoor) {
                vfx.spawnDust(w, pos, mainCol, isBeam ? 0.95f : 0.78f, 1, 0.05, 0.05, 0.05);
                if (step % 4 == 2 || step == totalSteps) {
                    profile.spawnElementParticle(w, pos, elem, 1, 0.06, 0.06, 0.06, 0.01);
                }
                if (isBeam) {
                    w.spawnParticle(Particle.END_ROD, pos, 1, 0.03, 0.03, 0.03, 0.0);
                }
            } else {
            */
                w.spawnParticle(Particle.END_ROD, pos, isBeam ? 2 : 1, 0.06, 0.06, 0.06, 0.01);
                vfx.spawnDust(w, pos, secCol, isBeam ? 2.4f : 1.9f, 2, 0.1, 0.1, 0.1);
                vfx.spawnDust(w, pos, mainCol, isBeam ? 1.9f : 1.55f, 2, 0.18, 0.18, 0.18);
                profile.spawnElementParticle(w, pos, elem, 5, 0.18, 0.18, 0.18, 0.02);
                // }

                if (step >= totalSteps) {
                    cancel();
                    double groundY = ctx.flight().findGroundY(w, end.getX(), end.getY() + 1.5, end.getZ());
                    Location groundLoc = new Location(w, end.getX(), groundY, end.getZ());

                    vfx.spawnHeavyImpact(w, groundLoc, elem, isBeam ? 1.05 : 0.85, false, false);
                    if (playImpactSound) {
                        vfx.playElementImpactSound(w, groundLoc, elem, false, isBeam);
                    }
                    boolean[] hitAny = {false};
                    dealElementalAoEInternal(ctx, end, 3.5, impactMult, elem, false, null, 1, 1.0, hitAny);
                    if (poolMult > 0 && hitAny[0]) {
                        spawnOrganicBreathPool(ctx, groundLoc, poolMult, elem, playImpactSound);
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, period));
    }

    private void spawnOrganicBreathPool(DragonContext ctx, Location center, double tickMult,
                                        DragonElement elem, boolean playPoolSound) {
        World w = center.getWorld();
        if (w == null) return;
        double groundY = ctx.flight().findGroundY(w, center.getX(), center.getY() + 1.5, center.getZ());
        Location ground = new Location(w, center.getX(), groundY, center.getZ());
        Color mainCol = DragonConfig.primaryColor(elem), secCol = DragonConfig.secondaryColor(elem);

        // [TẠM TẮT RỒNG CON]
    /*
    final boolean isIndoor = ctx.indoorMode();
    final boolean renderVfx = !isIndoor || INDOOR_POOL_VFX_THROTTLE.tryAcquire(ground);

    if (!renderVfx) {
        ctx.trackTask(new BukkitRunnable() {
            int pulse = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !plugin.isEnabled() || !w.equals(ctx.world())) {
                    cancel();
                    return;
                }
                dealElementalAoE(ctx, ground, 3.5, tickMult, elem, false, null, 1, 1.0);
                if (playPoolSound && (pulse == 0 || pulse == 2)) {
                    vfx.playElementPoolTickSound(w, ground, elem, true);
                }
                if (++pulse >= 4) cancel();
            }
        }.runTaskTimer(plugin, 10L, 10L));
        return;
    }

    if (isIndoor) {
        ctx.trackTask(new BukkitRunnable() {
            int ticks = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !plugin.isEnabled() || !w.equals(ctx.world()) || ticks >= 40) {
                    cancel();
                    return;
                }
                for (int i = 0; i < 2; i++) {
                    double r = Math.sqrt(rng.nextDouble()) * 2.6, a = rng.nextDouble() * Math.PI * 2.0;
                    Location p = new Location(w, ground.getX() + Math.cos(a) * r,
                            ground.getY() + 0.08 + rng.nextDouble() * 0.16,
                            ground.getZ() + Math.sin(a) * r);
                    if (i == 0) vfx.spawnDust(w, p, mainCol, 0.72f + rng.nextFloat() * 0.2f, 1, 0.04, 0.04, 0.04);
                    else vfx.spawnAmbientMote(w, p, elem, 1, 0.05, 0.02);
                }
                if (ticks % 10 == 0) {
                    dealElementalAoE(ctx, ground, 3.5, tickMult, elem, false, null, 1, 1.0);
                    if (playPoolSound && (ticks == 0 || ticks == 20)) {
                        vfx.playElementPoolTickSound(w, ground, elem, true);
                    }
                }
                ticks += 5;
            }
        }.runTaskTimer(plugin, 10L, 5L));
        return;
    }
    */

        ctx.trackTask(new BukkitRunnable() {
            int ticks = 0;
            @Override public void run() {
                if (ctx.isEnded() || !ctx.owner().isOnline() || !plugin.isEnabled() || !w.equals(ctx.world()) || ticks >= 40) {
                    cancel();
                    return;
                }
                for (int i = 0; i < 9; i++) {
                    double r = Math.sqrt(rng.nextDouble()) * 3.2, a = rng.nextDouble() * Math.PI * 2.0;
                    Location p = new Location(w, ground.getX() + Math.cos(a) * r,
                            ground.getY() + 0.08 + rng.nextDouble() * 0.25,
                            ground.getZ() + Math.sin(a) * r);
                    if (i % 3 == 0) vfx.spawnAmbientMote(w, p, elem, 1, 0.08, 0.04);
                    else vfx.spawnDust(w, p, i % 2 == 0 ? mainCol : secCol, 1.0f + rng.nextFloat() * 0.6f, 1, 0.05, 0.05, 0.05);
                }
                if (ticks % 4 == 0) {
                    double spin = ticks * 0.25;
                    for (int arm = 0; arm < 3; arm++) {
                        double a = spin + arm * (2.0 * Math.PI / 3.0);
                        profile.spawnElementParticle(w, new Location(w,
                                ground.getX() + Math.cos(a) * 1.75,
                                ground.getY() + 0.15,
                                ground.getZ() + Math.sin(a) * 1.75), elem, 1, 0.05, 0.05, 0.05, 0.02);
                    }
                }
                if (ticks % 10 == 0) {
                    dealElementalAoE(ctx, ground, 3.5, tickMult, elem, false, null, 1, 1.0);
                    if (playPoolSound && (ticks == 0 || ticks == 20)) {
                        vfx.playElementPoolTickSound(w, ground, elem, false);
                    }
                }
                ticks += 2;
            }
        }.runTaskTimer(plugin, 10L, 2L));
    }

    private static double readMapDouble(Map<?, ?> map, String key) {
        Object val = map.get(key);
        return (val instanceof Number n) ? n.doubleValue() : 0.0;
    }

    public static long readLong(Entity e, String key) {
        if (!e.hasMetadata(key)) return 0L;
        List<MetadataValue> list = e.getMetadata(key);
        return list.isEmpty() ? 0L : list.get(0).asLong();
    }
}