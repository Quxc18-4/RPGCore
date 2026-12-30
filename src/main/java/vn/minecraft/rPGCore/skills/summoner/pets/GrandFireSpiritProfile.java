package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;

public class GrandFireSpiritProfile implements IPetProfile {

    @Override
    public String getId() { return "GrandFireSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getFusionTargetId() { return null; }

    @Override
    public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) {
        // Tuyến tính mượt Lv1 -> Lv20 (Lv10: 175.0, không tụt sát thương ở Lv11)
        return 40.0 + (level - 1) * 15.0;
    }

    @Override
    public double getWeaponScaling(int level) {
        return 1.5 + (level * 0.5);
    }

    @Override
    public String getArchetype() { return "Caster"; }

    @Override
    public String getElement() { return "Fire"; }

    @Override
    public String getNameColor() { return "§c"; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double petCount = extraArgs.length > 0 ? extraArgs[0] : 1;
        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;

        double scale = 2.0 + (petCount * 0.15);
        if (pet.getAttribute(Attribute.SCALE) != null) {
            pet.getAttribute(Attribute.SCALE).setBaseValue(scale);
        }

        double baseHp = 2000 + (level * 250) + (finalHpBonus * 0.8);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        RPGCore plugin = RPGCore.getInstance();
        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));

        pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation(), 100, 1.5, 2.0, 1.5, 0.1);
        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 30, 1.0, 1.0, 1.0, 0.1);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.5f, 0.8f);

        new BukkitRunnable() {
            int attackCooldown = 0;  // Đạn 5 tia (2s = 40 ticks)
            int aoeCooldown = 60;    // Hào quang r=5 (3s = 60 ticks)
            long lastMeteorTime = 0; // Thiên thạch (15s)

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                if (owner.isDead()) {
                    if (pet instanceof Mob mob) {
                        mob.setTarget(null);
                    }
                    return;
                }

                // 1. Kìm chân
                if (!pet.isOnGround() && pet.getLocation().getBlock().getRelative(BlockFace.DOWN).getType().isAir()) {
                    pet.setVelocity(pet.getVelocity().setY(-0.4));
                }

                if (Math.random() > 0.5) {
                    pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation().add(0, 1.5, 0), 2, 0.5, 0.5, 0.5, 0.05);
                }

                // KỸ NĂNG 1: HÀO QUANG LUYỆN NGỤC (Mỗi 3s, R=5)
                if (aoeCooldown > 0) {
                    aoeCooldown--;
                } else {
                    aoeCooldown = 60;
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 2.0f, 0.5f);
                    pet.getWorld().playSound(pet.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1.5f, 0.5f);

                    drawFireCircle(pet.getLocation(), 3.0);
                    drawFireCircle(pet.getLocation(), 5.0);

                    for (Entity e : pet.getNearbyEntities(5.0, 4.0, 5.0)) {
                        if (!(e instanceof LivingEntity hitTarget) || hitTarget.isDead() || !hitTarget.isValid()) continue;
                        if (CombatManager.canTarget(owner, hitTarget)) {
                            SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 0.50, true);
                            StatusEffectManager.applyBurn(hitTarget, 80);
                        }
                    }
                }

                if (attackCooldown > 0) {
                    attackCooldown--;
                }

                LivingEntity targetToShoot = SummonPetManager.getSmartTarget(owner);
                if (targetToShoot == null || !targetToShoot.isValid() || targetToShoot.isDead()) {
                    if (pet instanceof Mob mob) {
                        mob.setTarget(null);
                    }
                    return;
                }

                if (!targetToShoot.getWorld().equals(pet.getWorld())
                        || pet.getLocation().distance(targetToShoot.getLocation()) > 25.0
                        || !pet.hasLineOfSight(targetToShoot)) {
                    return;
                }

                Location shootLoc = pet.getLocation().add(0, pet.getHeight() * 0.8, 0);
                Location targetCenter = targetToShoot.getLocation().add(0, targetToShoot.getHeight() / 2.0, 0);

                // KỸ NĂNG 2: THIÊN THẠCH (METEOR) - Cooldown 15s
                if (System.currentTimeMillis() - lastMeteorTime >= 15000L) {
                    lastMeteorTime = System.currentTimeMillis();
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_GHAST_WARN, 1.5f, 0.8f);
                    shootMeteor(owner, pet, targetToShoot.getLocation().add(0, 15, 0), new Vector(0, -1, 0));
                    attackCooldown = 20;
                    return;
                }

                // KỸ NĂNG 3: BẮN ĐẠN 5 TIA CHÙM (Mỗi 2s)
                if (attackCooldown <= 0) {
                    Vector diff = targetCenter.toVector().subtract(shootLoc.toVector());
                    if (diff.lengthSquared() <= 0.0001) return;

                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.5f, 1.2f);
                    Vector centerDir = diff.normalize().multiply(1.2);

                    shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, -30));
                    shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, -15));
                    shootCustomFireball(owner, pet, shootLoc, centerDir);
                    shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, 15));
                    shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, 30));

                    attackCooldown = 40;
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void drawFireCircle(Location center, double radius) {
        World world = center.getWorld();
        if (world == null) return;
        for (int i = 0; i < 360; i += 15) {
            double angle = Math.toRadians(i);
            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * radius;
            world.spawnParticle(Particle.FLAME, center.clone().add(x, 0.2, z), 1, 0, 0.1, 0, 0.01);
        }
    }

    private Vector rotateVectorAroundY(Vector vector, double degrees) {
        double rad = Math.toRadians(degrees);
        double currentX = vector.getX();
        double currentZ = vector.getZ();
        double cosine = Math.cos(rad);
        double sine = Math.sin(rad);
        return new Vector((cosine * currentX - sine * currentZ), vector.getY(), (sine * currentX + cosine * currentZ));
    }

    // Đạn 5 tia (25% ST mỗi viên)
    private void shootCustomFireball(Player owner, LivingEntity pet, Location startLoc, Vector dir) {
        new BukkitRunnable() {
            final Location current = startLoc.clone();
            int ticks = 0;

            @Override
            public void run() {
                World world = current.getWorld();
                if (ticks++ > 30 || world == null || !pet.isValid() || pet.isDead()
                        || !SummonPetManager.isOwnerReady(owner)
                        || !world.equals(pet.getWorld()) || !world.equals(owner.getWorld())
                        || !world.isChunkLoaded(current.getBlockX() >> 4, current.getBlockZ() >> 4)) {
                    this.cancel();
                    return;
                }

                current.add(dir);
                world.spawnParticle(Particle.FLAME, current, 4, 0.2, 0.2, 0.2, 0.02);
                if (ticks % 2 == 0) world.spawnParticle(Particle.SMOKE, current, 1, 0, 0, 0, 0);

                if (current.getBlock().getType().isSolid()) {
                    world.spawnParticle(Particle.LAVA, current, 5, 0.1, 0.1, 0.1, 0.1);
                    this.cancel();
                    return;
                }

                for (Entity e : world.getNearbyEntities(current, 0.8, 0.8, 0.8)) {
                    if (!(e instanceof LivingEntity hitTarget) || hitTarget.isDead() || !hitTarget.isValid()) continue;
                    if (CombatManager.canTarget(owner, hitTarget)) {
                        SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 0.25, true);
                        StatusEffectManager.applyBurn(hitTarget, 60);
                        world.spawnParticle(Particle.LAVA, current, 10, 0.3, 0.3, 0.3, 0.1);
                        world.playSound(current, Sound.ITEM_FIRECHARGE_USE, 0.8f, 1.2f);
                        this.cancel();
                        return;
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    // Thiên thạch rớt từ trên trời (160% ST, AoE R=4)
    private void shootMeteor(Player owner, LivingEntity pet, Location startLoc, Vector dir) {
        new BukkitRunnable() {
            final Location current = startLoc.clone();
            int ticks = 0;

            @Override
            public void run() {
                World world = current.getWorld();
                if (ticks++ > 40 || world == null || !pet.isValid() || pet.isDead()
                        || !SummonPetManager.isOwnerReady(owner)
                        || !world.equals(pet.getWorld()) || !world.equals(owner.getWorld())
                        || !world.isChunkLoaded(current.getBlockX() >> 4, current.getBlockZ() >> 4)) {
                    this.cancel();
                    return;
                }

                current.add(dir.clone().multiply(1.5));
                world.spawnParticle(Particle.FLAME, current, 20, 0.8, 0.8, 0.8, 0.05);
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, current, 10, 0.5, 0.5, 0.5, 0.02);

                boolean hitGround = current.getBlock().getType().isSolid();
                boolean hitEntity = false;

                if (!hitGround) {
                    for (Entity e : world.getNearbyEntities(current, 1.5, 1.5, 1.5)) {
                        if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                            hitEntity = true;
                            break;
                        }
                    }
                }

                if (hitGround || hitEntity) {
                    world.spawnParticle(Particle.EXPLOSION, current, 1);
                    world.spawnParticle(Particle.LAVA, current, 50, 2.0, 2.0, 2.0, 0.2);
                    world.playSound(current, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.8f);

                    for (Entity e : world.getNearbyEntities(current, 4.0, 4.0, 4.0)) {
                        if (!(e instanceof LivingEntity hitTarget) || hitTarget.isDead() || !hitTarget.isValid()) continue;
                        if (CombatManager.canTarget(owner, hitTarget)) {
                            SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 1.60, true);
                            StatusEffectManager.applyBurn(hitTarget, 100);
                        }
                    }
                    this.cancel();
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        return 1.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        pet.getWorld().spawnParticle(Particle.EXPLOSION, pet.getLocation(), 2);
        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 100, 1.5, 1.5, 1.5, 0.2);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_DEATH, 1.0f, 1.0f);
    }
}