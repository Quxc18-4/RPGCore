package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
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

public class WindSpiritProfile extends AbstractWindSpiritProfile {

    @Override public String getId() { return "WindSpirit"; }
    @Override public String getFusionTargetId() { return "GreatWindSpirit"; }
    @Override public String getFusionTargetName() { return "Đại Tinh Linh Gió"; }

    @Override
    public double getBaseFlatDamage(int level) {
        return 10.0 + (level - 1) * 5.0;
    }

    @Override
    public double getWeaponScaling(int level) {
        return 0.45 + (level * 0.08);
    }

    @Override
    protected void onVanishEffect(LivingEntity pet) {
        pet.getWorld().spawnParticle(Particle.CLOUD, pet.getLocation(), 30, 0.5, 0.5, 0.5, 0.1);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BREEZE_DEATH, 1.0f, 1.0f);
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double baseHp = 700 + (level * 80);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        // Lv1: 20 ticks (1.0s) -> Lv10: 10 ticks (0.50s = 2.0 phát/s)
        final int attackSpeed = Math.max(10, 20 - (int) ((level - 1) * 1.12));

        // Tuổi thọ: 40s + 5s mỗi cấp (Lv10 đột phá 90s)
        int durationSecs = (level == 10) ? 90 : 40 + ((level - 1) * 5);
        final int maxLifespanTicks = durationSecs * 20;
        pet.setMetadata("Pet_Type", new FixedMetadataValue(RPGCore.getInstance(), getId()));
        SummonPetManager.updateDisplayName(pet, "Tinh Linh Gió", level, durationSecs);

        new BukkitRunnable() {
            int shootCooldown = 0;
            int ticksLived = 0;

            @Override
            public void run() {
                if (pet.isDead() || !pet.isValid()) {
                    this.cancel();
                    return;
                }

                ticksLived++;
                if (ticksLived >= maxLifespanTicks) {
                    onVanishEffect(pet);
                    SummonPetManager.unregisterAndCleanupPet(pet);
                    pet.remove();
                    this.cancel();
                    return;
                }

                if (ticksLived % 20 == 0) {
                    int remainSec = Math.max(0, (int) Math.ceil((maxLifespanTicks - ticksLived) / 20.0));
                    SummonPetManager.updateDisplayName(pet, "Tinh Linh Gió", level, remainSec);
                }

                Player petOwner = SummonPetManager.getOwnerPlayer(pet);
                boolean ownerReady = SummonPetManager.isOwnerReady(petOwner);

                LivingEntity target = ownerReady ? SummonPetManager.getSmartTarget(petOwner) : null;
                if (target != null && (!target.isValid() || target.isDead())) target = null;

                if (pet instanceof Mob mob) mob.setTarget(target);

                applyFloatingAndKite(pet, petOwner, ownerReady, target, 20.0, 5.0, 15.0, 1.2, -0.1);

                if (ownerReady && target != null && target.getWorld().equals(pet.getWorld()) && !pet.isOnGround()) {
                    if (shootCooldown <= 0) {
                        Location startLoc = pet.getLocation().add(0, pet.getHeight() / 2.0, 0);
                        Location targetLoc = target.getLocation().add(0, target.getHeight() / 2.0, 0);

                        if (SummonPetManager.canSee(startLoc, targetLoc)) {
                            Vector diff = targetLoc.toVector().subtract(startLoc.toVector());
                            Vector dir = diff.lengthSquared() > 0.0001 ? diff.normalize() : new Vector(0, 0, 1);

                            long lastEnhanced = SummonPetManager.getLongMeta(pet, "Breeze_Enhanced_CD", 0L);
                            boolean isEnhanced = (System.currentTimeMillis() - lastEnhanced >= 6000L)
                                    && (Math.random() <= 0.15);

                            if (isEnhanced) {
                                if (launchTrackedWindCharge(pet, dir.multiply(1.5), "Enhanced_WindCharge") != null) {
                                    pet.setMetadata("Breeze_Enhanced_CD", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));
                                }
                                pet.getWorld().spawnParticle(Particle.GUST, startLoc, 3, 0.3, 0.3, 0.3, 0.05);
                                pet.getWorld().playSound(startLoc, Sound.ENTITY_BREEZE_SHOOT, 1.5f, 0.5f);
                            } else {
                                pet.getWorld().playSound(startLoc, Sound.ENTITY_BREEZE_SHOOT, 0.5f, 1.8f);
                                double dist = startLoc.distance(targetLoc);
                                for (double d = 0; d < dist; d += 0.5) {
                                    Location pLoc = startLoc.clone().add(dir.clone().multiply(d));
                                    pet.getWorld().spawnParticle(Particle.ENCHANTED_HIT, pLoc, 1, 0, 0, 0, 0);
                                }
                                // Đòn bắn đơn mục tiêu cơ bản -> applySkillPenalty = false
                                SummonPetManager.dealPetSkillDamage(petOwner, pet, target, 1.0, false);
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

    @Override
    protected void onNormalPetProjectileHit(Player owner, LivingEntity pet, LivingEntity target, Projectile proj) {
        if (proj.hasMetadata("Enhanced_WindCharge") || proj.hasMetadata("BlackHole_Seed")) return;
        SummonPetManager.dealPetSkillDamage(owner, pet, target, 1.0, false);
    }

    @EventHandler
    public void onWindChargeHit(ProjectileHitEvent event) {
        if (!event.getEntity().hasMetadata("Enhanced_WindCharge")) return;
        event.setCancelled(true);
        Projectile proj = event.getEntity();
        Location hitLoc = proj.getLocation();
        World world = hitLoc.getWorld();

        LivingEntity pet = (proj.getShooter() instanceof LivingEntity shooter) ? shooter : null;
        proj.remove();
        if (world == null) return;

        Player owner = (pet != null) ? SummonPetManager.getOwnerPlayer(pet) : null;

        if (event.getHitEntity() != null) {
            world.spawnParticle(Particle.EXPLOSION_EMITTER, hitLoc, 1);
            world.playSound(hitLoc, Sound.ENTITY_BREEZE_WIND_BURST, 1.0f, 1.0f);
            applyWindChargeBlast(owner, pet, hitLoc, 4.0, true);
        } else if (event.getHitBlock() != null) {
            world.spawnParticle(Particle.CLOUD, hitLoc, 50, 2.0, 0.5, 2.0, 0.2);
            world.playSound(hitLoc, Sound.ENTITY_BREEZE_WIND_BURST, 1.0f, 0.5f);
            applyWindChargeBlast(owner, pet, hitLoc, 3.0, false);
        }
    }

    private void applyWindChargeBlast(Player owner, LivingEntity pet, Location hitLoc, double radius, boolean pushOutward) {
        World world = hitLoc.getWorld();
        if (world == null || pet == null || !SummonPetManager.isOwnerReady(owner) || !owner.getWorld().equals(world)) {
            return;
        }

        for (Entity e : world.getNearbyEntities(hitLoc, radius, radius, radius)) {
            if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
            if (!CombatManager.canTarget(owner, target)) continue;

            Vector velocity;
            if (pushOutward) {
                Vector diff = target.getLocation().toVector().subtract(hitLoc.toVector());
                velocity = diff.lengthSquared() > 0.0001
                        ? diff.normalize().multiply(1.5).setY(0.5)
                        : new Vector(0, 0.5, 0);
            } else {
                velocity = new Vector(0, 1.2, 0);
            }
            target.setVelocity(StatusEffectManager.calculateResistedVelocity(target, velocity));

            SummonPetManager.dealPetSkillDamage(owner, pet, target, 1.4, true);
        }
    }
}