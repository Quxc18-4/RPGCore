package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;

import java.util.ArrayList;
import java.util.List;

public class GreatWindSpiritProfile extends AbstractWindSpiritProfile {

    @Override public String getId() { return "GreatWindSpirit"; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) {
        // Tuyến tính mượt Lv1 -> Lv20 (Lv10: 142.0, không tụt sát thương ở Lv11)
        return 25.0 + (level - 1) * 13.0;
    }

    @Override
    public double getWeaponScaling(int level) {
        // Lv1: 1.76x | Lv10: 5.00x | Lv20: 8.60x
        return 1.40 + (level * 0.36);
    }

    @Override
    protected void onVanishEffect(LivingEntity pet) {
        pet.getWorld().spawnParticle(Particle.CLOUD, pet.getLocation(), 50, 1.0, 1.0, 1.0, 0.2);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BREEZE_DEATH, 1.5f, 0.8f);
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double petCount = extraArgs.length > 0 ? extraArgs[0] : 1;
        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;

        double scale = 1.5 + (petCount * 0.15);
        if (pet.getAttribute(Attribute.SCALE) != null) {
            pet.getAttribute(Attribute.SCALE).setBaseValue(scale);
        }

        double baseHp = 1500 + (level * 200) + (finalHpBonus * 0.8);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        // Lv1: 18 ticks (0.90s) | Lv10: 13 ticks (0.65s) | Lv15+: 10 ticks (0.50s)
        final int attackSpeed = Math.max(10, 18 - (int) ((level - 1) * 0.6));

        new BukkitRunnable() {
            int shootCooldown = 0;

            boolean isCastingBeam = false;
            int castBeamTicks = 0;
            LivingEntity beamTarget = null;
            int beamTargetDeaths = -1;

            @Override
            public void run() {
                if (pet.isDead() || !pet.isValid()) {
                    this.cancel();
                    return;
                }

                Player petOwner = SummonPetManager.getOwnerPlayer(pet);
                boolean ownerReady = SummonPetManager.isOwnerReady(petOwner);

                // KỸ NĂNG 2: THI TRIỂN TIA NĂNG LƯỢNG (BEAM) - Hồi chiêu 15s
                if (isCastingBeam) {
                    if (!ownerReady || beamTarget == null || !beamTarget.isValid() || beamTarget.isDead()
                            || !beamTarget.getWorld().equals(pet.getWorld())) {
                        isCastingBeam = false;
                        beamTarget = null;
                        shootCooldown = attackSpeed;
                        return;
                    }

                    pet.setVelocity(new Vector(0, 0, 0));
                    Location center = pet.getLocation().add(0, 1.5, 0);

                    pet.getWorld().spawnParticle(Particle.GUST, center, 2, 1.5, 1.5, 1.5, 0.1);
                    pet.getWorld().spawnParticle(Particle.SWEEP_ATTACK, center, 1, 1.5, 0.5, 1.5, 0);

                    castBeamTicks++;
                    if (castBeamTicks >= 40) {
                        isCastingBeam = false;
                        shootCooldown = attackSpeed;

                        boolean sameLife = true;
                        if (beamTarget instanceof Player bp) {
                            sameLife = bp.isOnline() && (beamTargetDeaths < 0 || bp.getStatistic(Statistic.DEATHS) == beamTargetDeaths);
                        }

                        if (sameLife && CombatManager.canTarget(petOwner, beamTarget)) {
                            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 3.0f, 1.0f);
                            Location impact = beamTarget.getLocation().add(0, beamTarget.getHeight() / 2.0, 0);
                            Vector diff = impact.toVector().subtract(center.toVector());
                            Vector dir = diff.lengthSquared() > 0.0001 ? diff.clone().normalize() : new Vector(0, 0, 1);

                            double dist = center.distance(impact);
                            for (double d = 0; d < dist; d += 1.0) {
                                pet.getWorld().spawnParticle(Particle.SONIC_BOOM, center.clone().add(dir.clone().multiply(d)), 1, 0, 0, 0, 0);
                            }

                            pet.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, impact, 1);
                            World impactWorld = impact.getWorld();
                            if (impactWorld != null) {
                                for (Entity e : impactWorld.getNearbyEntities(impact, 3.0, 3.0, 3.0)) {
                                    if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                                    SummonPetManager.dealPetSkillDamage(petOwner, pet, target, 3.0, true);
                                }
                            }
                        }
                        beamTarget = null;
                    }
                    return;
                }

                LivingEntity target = ownerReady ? SummonPetManager.getSmartTarget(petOwner) : null;
                if (target != null && (!target.isValid() || target.isDead())) target = null;

                if (pet instanceof Mob mob) mob.setTarget(target);

                applyFloatingAndKite(pet, petOwner, ownerReady, target, 25.0, 6.0, 18.0, 1.0, -0.05);

                if (ownerReady && target != null && target.getWorld().equals(pet.getWorld()) && !pet.isOnGround()) {
                    if (shootCooldown <= 0) {
                        Location startLoc = pet.getLocation().add(0, pet.getHeight() / 2.0, 0);
                        Location targetLoc = target.getLocation().add(0, target.getHeight() / 2.0, 0);

                        if (SummonPetManager.canSee(startLoc, targetLoc)) {
                            // 1. CHECK SKILL TIA BEAM (15s CD)
                            long lastBeam = SummonPetManager.getLongMeta(pet, "Beam_CD", 0L);
                            if (System.currentTimeMillis() - lastBeam >= 15000L) {
                                AttributeInstance maxHpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
                                if (maxHpAttr != null) {
                                    double currentHp = pet.getHealth();
                                    double maxHp = maxHpAttr.getValue();

                                    if (currentHp > maxHp * 0.15) {
                                        pet.setHealth(currentHp - (maxHp * 0.10));
                                        pet.setMetadata("Beam_CD", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));

                                        isCastingBeam = true;
                                        castBeamTicks = 0;
                                        beamTarget = target;
                                        beamTargetDeaths = (target instanceof Player bp) ? bp.getStatistic(Statistic.DEATHS) : -1;

                                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ILLUSIONER_PREPARE_BLINDNESS, 1.5f, 0.5f);
                                        return;
                                    }
                                }
                            }

                            // 2. CHECK SKILL QUẢ CẦU KHÍ NÉN (6s CD, 20%)
                            long lastBlackHole = SummonPetManager.getLongMeta(pet, "BlackHole_CD", 0L);
                            boolean spawnBlackHole = (System.currentTimeMillis() - lastBlackHole >= 6000L)
                                    && (Math.random() <= 0.20);

                            Vector diffMain = targetLoc.toVector().subtract(startLoc.toVector());
                            Vector dir = diffMain.lengthSquared() > 0.0001 ? diffMain.normalize() : new Vector(0, 0, 1);

                            if (spawnBlackHole) {
                                if (launchTrackedWindCharge(pet, dir.multiply(1.8), "BlackHole_Seed") != null) {
                                    pet.setMetadata("BlackHole_CD", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));
                                }
                                pet.getWorld().spawnParticle(Particle.SQUID_INK, startLoc, 10, 0.2, 0.2, 0.2, 0.05);
                                pet.getWorld().playSound(startLoc, Sound.ENTITY_WITHER_SHOOT, 1.0f, 0.8f);
                            } else {
                                // 3. ĐÁNH THƯỜNG 3 TIA (0.50x mỗi tia)
                                List<LivingEntity> multiTargets = new ArrayList<>();
                                multiTargets.add(target);

                                for (Entity e : pet.getNearbyEntities(15, 15, 15)) {
                                    if (multiTargets.size() >= 3) break;
                                    if (!(e instanceof LivingEntity cand) || cand.equals(target)) continue;
                                    if (!cand.isValid() || cand.isDead() || !cand.getWorld().equals(pet.getWorld())) continue;
                                    if (!CombatManager.canTarget(petOwner, cand)) continue;

                                    Location candCenter = cand.getLocation().add(0, cand.getHeight() / 2.0, 0);
                                    if (SummonPetManager.canSee(startLoc, candCenter)) {
                                        multiTargets.add(cand);
                                    }
                                }

                                pet.getWorld().playSound(startLoc, Sound.ENTITY_BREEZE_SHOOT, 0.6f, 1.5f);

                                for (LivingEntity t : multiTargets) {
                                    if (!t.isValid() || t.isDead() || !t.getWorld().equals(pet.getWorld())) continue;
                                    Location tCenter = t.getLocation().add(0, t.getHeight() / 2.0, 0);
                                    Vector diff = tCenter.toVector().subtract(startLoc.toVector());
                                    if (diff.lengthSquared() <= 0.0001) continue;
                                    Vector tDir = diff.normalize();
                                    double dist = startLoc.distance(tCenter);

                                    for (double d = 0; d < dist; d += 0.5) {
                                        pet.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, startLoc.clone().add(tDir.clone().multiply(d)), 1, 0, 0, 0, 0);
                                    }
                                    SummonPetManager.dealPetSkillDamage(petOwner, pet, t, 0.50, true);
                                }
                            }
                            shootCooldown = attackSpeed;
                        } else {
                            shootCooldown = 10;
                        }
                    } else {
                        shootCooldown--;
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    @EventHandler
    public void onBlackHoleSeedHit(ProjectileHitEvent event) {
        if (!event.getEntity().hasMetadata("BlackHole_Seed")) return;
        event.setCancelled(true);
        Projectile proj = event.getEntity();
        Location hitLoc = proj.getLocation();
        World hitWorld = hitLoc.getWorld();

        LivingEntity pet = (proj.getShooter() instanceof LivingEntity shooter) ? shooter : null;
        proj.remove();
        if (hitWorld == null) return;

        final Player fOwner = (pet != null) ? SummonPetManager.getOwnerPlayer(pet) : null;
        final LivingEntity fPet = pet;

        // 1. Gây 140% Sát thương ngay khi chạm đích
        hitWorld.playSound(hitLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.5f, 0.5f);
        if (SummonPetManager.isOwnerReady(fOwner) && fOwner.getWorld().equals(hitWorld) && fPet != null) {
            for (Entity e : hitWorld.getNearbyEntities(hitLoc, 6.0, 6.0, 6.0)) {
                if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                SummonPetManager.dealPetSkillDamage(fOwner, fPet, target, 1.4, true);
            }
        }

        // 2. Hút mục tiêu trong 1.5s (30 ticks) và Nổ tung
        final Location center = hitLoc.clone().add(0, 1.0, 0);
        final int chunkX = center.getBlockX() >> 4;
        final int chunkZ = center.getBlockZ() >> 4;

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                World world = center.getWorld();
                if (world == null || !world.isChunkLoaded(chunkX, chunkZ)) {
                    this.cancel();
                    return;
                }

                boolean ownerValid = SummonPetManager.isOwnerReady(fOwner) && fOwner.getWorld().equals(world);

                if (ticks >= 30) {
                    world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1);
                    world.spawnParticle(Particle.GUST_EMITTER_LARGE, center, 1);
                    world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1.0f);

                    if (ownerValid && fPet != null) {
                        for (Entity e : world.getNearbyEntities(center, 6.0, 6.0, 6.0)) {
                            if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                            if (!CombatManager.canTarget(fOwner, target)) continue;

                            Vector diff = target.getLocation().toVector().subtract(center.toVector());
                            Vector knock = (diff.lengthSquared() > 0.0001)
                                    ? diff.normalize().multiply(1.8).setY(0.6)
                                    : new Vector(0, 0.6, 0);
                            target.setVelocity(StatusEffectManager.calculateResistedVelocity(target, knock));

                            SummonPetManager.dealPetSkillDamage(fOwner, fPet, target, 1.2, true);
                        }
                    }
                    this.cancel();
                    return;
                }

                Particle.DustOptions whiteDust = new Particle.DustOptions(Color.WHITE, 1.5f);
                for (int i = 0; i < 20; i++) {
                    double phi = Math.acos(2 * Math.random() - 1), theta = 2 * Math.PI * Math.random();
                    world.spawnParticle(Particle.DUST, center.clone().add(
                            0.4 * Math.sin(phi) * Math.cos(theta),
                            0.4 * Math.sin(phi) * Math.sin(theta),
                            0.4 * Math.cos(phi)
                    ), 1, whiteDust);
                }

                Particle.DustOptions cyanDust = new Particle.DustOptions(Color.fromRGB(173, 216, 230), 1.2f);
                double z1 = 1.2 * Math.sin(ticks * 0.4);
                world.spawnParticle(Particle.DUST, center.clone().add(
                        1.2 * Math.cos(ticks * 0.4),
                        z1 * Math.sin(Math.toRadians(40)),
                        z1 * Math.cos(Math.toRadians(40))
                ), 1, cyanDust);
                double z2 = 1.8 * Math.sin(-ticks * 0.3);
                world.spawnParticle(Particle.DUST, center.clone().add(
                        1.8 * Math.cos(-ticks * 0.3),
                        z2 * Math.sin(Math.toRadians(-40)),
                        z2 * Math.cos(Math.toRadians(-40))
                ), 1, cyanDust);

                if (ticks % 10 == 0) {
                    world.playSound(center, Sound.ITEM_ELYTRA_FLYING, 1.0f, 1.5f);
                }

                if (ownerValid) {
                    for (Entity e : world.getNearbyEntities(center, 6.0, 6.0, 6.0)) {
                        if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                        if (!CombatManager.canTarget(fOwner, target)) continue;

                        Vector diff = center.toVector().subtract(target.getLocation().toVector());
                        if (diff.lengthSquared() <= 0.0001) continue;
                        Vector pull = diff.normalize().multiply(0.2);
                        target.setVelocity(target.getVelocity().add(StatusEffectManager.calculateResistedVelocity(target, pull)));
                    }
                }
                ticks++;
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }
}