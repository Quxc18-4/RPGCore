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
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;

public class FireSpiritProfile implements IPetProfile {

    @Override
    public String getId() { return "FireSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getFusionTargetId() { return "GrandFireSpirit"; }

    @Override
    public String getFusionTargetName() { return "Đại Tinh Linh Lửa"; }

    @Override
    public double getBaseFlatDamage(int level) {
        return 15.0 + (level * 2.0);
    }

    @Override
    public double getWeaponScaling(int level) {
        return 0.5 + (level * 0.05);
    }

    @Override
    public String getArchetype() { return "Caster"; }

    @Override
    public String getElement() { return "Fire"; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double baseHp = 500 + (level * 80);

        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        RPGCore plugin = RPGCore.getInstance();
        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));

        pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation(), 40, 0.5, 1.0, 0.5, 0.05);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.0f, 0.5f);

        new BukkitRunnable() {
            int attackCooldown = 0; // Cooldown đạn 3 tia (2s = 40 ticks)
            int aoeCooldown = 80;   // Cooldown nổ xung quanh (4s = 80 ticks)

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

                // 1. Kìm chân xuống đất
                if (!pet.isOnGround() && pet.getLocation().getBlock().getRelative(BlockFace.DOWN).getType().isAir()) {
                    pet.setVelocity(pet.getVelocity().setY(-0.3));
                }

                if (Math.random() > 0.7) {
                    pet.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, pet.getLocation().add(0, 0.5, 0), 1, 0.2, 0.2, 0.2, 0);
                }

                // 2. KỸ NĂNG: THIÊU ĐỐT XUNG QUANH (Mỗi 4s / 80 tick)
                if (aoeCooldown > 0) {
                    aoeCooldown--;
                } else {
                    aoeCooldown = 80;
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 1.5f, 0.5f);
                    pet.getWorld().playSound(pet.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1.0f, 0.8f);

                    for (int i = 0; i < 360; i += 15) {
                        double angle = Math.toRadians(i);
                        double x = Math.cos(angle) * 3.0;
                        double z = Math.sin(angle) * 3.0;
                        pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation().add(x, 0.2, z), 2, 0, 0.2, 0, 0.02);
                        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation().add(x, 0.2, z), 1, 0, 0, 0, 0);
                    }

                    for (Entity e : pet.getNearbyEntities(3.0, 3.0, 3.0)) {
                        if (!(e instanceof LivingEntity hitTarget) || hitTarget.isDead() || !hitTarget.isValid()) continue;
                        if (CombatManager.canTarget(owner, hitTarget)) {
                            SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 0.50, true);
                            StatusEffectManager.applyBurn(hitTarget, 60);
                        }
                    }
                }

                // 3. KỸ NĂNG: BẮN ĐẠN 3 TIA CHÙM (Mỗi 2s / 40 tick)
                if (attackCooldown > 0) {
                    attackCooldown--;
                    return;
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

                Location shootLoc = pet.getLocation().add(0, pet.getHeight() / 2.0, 0);
                Location targetCenter = targetToShoot.getLocation().add(0, targetToShoot.getHeight() / 2.0, 0);
                Vector diff = targetCenter.toVector().subtract(shootLoc.toVector());
                if (diff.lengthSquared() <= 0.0001) return;

                pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.2f, 1.5f);
                Vector centerDir = diff.normalize().multiply(1.0);
                shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, -15));
                shootCustomFireball(owner, pet, shootLoc, centerDir);
                shootCustomFireball(owner, pet, shootLoc, rotateVectorAroundY(centerDir, 15));

                attackCooldown = 40;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private Vector rotateVectorAroundY(Vector vector, double degrees) {
        double rad = Math.toRadians(degrees);
        double currentX = vector.getX();
        double currentZ = vector.getZ();
        double cosine = Math.cos(rad);
        double sine = Math.sin(rad);
        return new Vector((cosine * currentX - sine * currentZ), vector.getY(), (sine * currentX + cosine * currentZ));
    }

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
                world.spawnParticle(Particle.FLAME, current, 3, 0.1, 0.1, 0.1, 0.02);
                if (ticks % 2 == 0) world.spawnParticle(Particle.SMOKE, current, 1, 0, 0, 0, 0);

                if (current.getBlock().getType().isSolid()) {
                    world.spawnParticle(Particle.LAVA, current, 5, 0.1, 0.1, 0.1, 0.1);
                    this.cancel();
                    return;
                }

                for (Entity e : world.getNearbyEntities(current, 0.6, 0.6, 0.6)) {
                    if (!(e instanceof LivingEntity hitTarget) || hitTarget.isDead() || !hitTarget.isValid()) continue;
                    if (CombatManager.canTarget(owner, hitTarget)) {
                        SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 0.33, true);
                        StatusEffectManager.applyBurn(hitTarget, 60);
                        world.spawnParticle(Particle.LAVA, current, 10, 0.2, 0.2, 0.2, 0.1);
                        world.playSound(current, Sound.ITEM_FIRECHARGE_USE, 0.8f, 1.2f);
                        this.cancel();
                        return;
                    }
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
        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 30, 0.5, 0.5, 0.5, 0.1);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_BLAZE_DEATH, 1.0f, 1.0f);
    }

    @Override
    public void onInteract(Player owner, LivingEntity pet, ItemStack item) {
        owner.playSound(owner.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 0.5f, 1.5f);
        owner.sendMessage("§cTinh Linh Lửa lách tách tỏa ra hơi ấm nhiệt độ cao...");
    }
}