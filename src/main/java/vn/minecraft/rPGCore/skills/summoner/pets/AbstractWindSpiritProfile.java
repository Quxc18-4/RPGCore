package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;

public abstract class AbstractWindSpiritProfile implements IPetProfile, Listener {

    protected AbstractWindSpiritProfile() {
        Bukkit.getPluginManager().registerEvents(this, RPGCore.getInstance());
    }

    @Override public boolean isMagicDamage() { return true; }
    @Override public String getArchetype() { return "Swift"; }
    @Override public String getElement() { return "Wind"; }
    @Override public String getNameColor() { return "§b"; }
    @Override public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) { return 1.0; }
    @Override public void onDeath(Player owner, LivingEntity pet) { }

    protected abstract void onVanishEffect(LivingEntity pet);

    protected void onNormalPetProjectileHit(Player owner, LivingEntity pet, LivingEntity target, Projectile proj) {
        // Mặc định không làm gì (GreatWindSpirit không bắn đạn thường gây sát thương va chạm)
    }

    protected void applyFloatingAndKite(LivingEntity pet, Player petOwner, boolean ownerReady, LivingEntity target,
                                        double tpDist, double kiteMin, double kiteMax,
                                        double groundY, double maxFallY) {
        Vector currentV = pet.getVelocity();
        double newY = currentV.getY();

        if (pet.isOnGround()) {
            newY = groundY;
        } else if (newY < maxFallY) {
            newY = maxFallY;
        }

        Vector desiredXZ = new Vector(0, 0, 0);
        boolean isMoving = false;

        if (ownerReady && petOwner.getWorld().equals(pet.getWorld())) {
            double distToOwner = pet.getLocation().distance(petOwner.getLocation());
            if (distToOwner > tpDist) {
                pet.teleport(petOwner.getLocation());
            } else if (distToOwner > 6.0) {
                Vector diff = petOwner.getLocation().toVector().subtract(pet.getLocation().toVector()).setY(0);
                if (diff.lengthSquared() > 0.0001) {
                    desiredXZ = diff.normalize().multiply(0.25);
                    isMoving = true;
                }
            }
        }

        if (!isMoving && target != null && target.getWorld().equals(pet.getWorld())) {
            double distToTarget = pet.getLocation().distance(target.getLocation());
            if (distToTarget < kiteMin) {
                Vector diff = pet.getLocation().toVector().subtract(target.getLocation().toVector()).setY(0);
                if (diff.lengthSquared() > 0.0001) {
                    desiredXZ = diff.normalize().multiply(0.2);
                    isMoving = true;
                }
            } else if (distToTarget > kiteMax && distToTarget < 25.0) {
                Vector diff = target.getLocation().toVector().subtract(pet.getLocation().toVector()).setY(0);
                if (diff.lengthSquared() > 0.0001) {
                    desiredXZ = diff.normalize().multiply(0.2);
                    isMoving = true;
                }
            }
        }

        if (isMoving) {
            pet.setVelocity(new Vector(desiredXZ.getX(), newY, desiredXZ.getZ()));
        } else {
            pet.setVelocity(new Vector(currentV.getX() * 0.7, newY, currentV.getZ() * 0.7));
        }
    }

    protected WindCharge launchTrackedWindCharge(LivingEntity pet, Vector velocity, String tagMetadataKey) {
        RPGCore plugin = RPGCore.getInstance();
        pet.setMetadata("Bypass_Vanilla_Check", new FixedMetadataValue(plugin, true));
        try {
            WindCharge wc = pet.launchProjectile(WindCharge.class, velocity);
            if (wc != null) {
                wc.setMetadata("Pet_Projectile", new FixedMetadataValue(plugin, true));
                if (tagMetadataKey != null && !tagMetadataKey.isEmpty()) {
                    wc.setMetadata(tagMetadataKey, new FixedMetadataValue(plugin, true));
                }
            }
            return wc;
        } finally {
            pet.removeMetadata("Bypass_Vanilla_Check", plugin);
        }
    }

    // HIGHEST để nhường BloodBondSkill ở HIGH xử lý chia sẻ/giảm sát thương trước
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPetDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity pet)) return;
        if (!SummonPetManager.isPetType(pet, getId()) || !pet.isValid() || pet.isDead()) return;

        if (pet.getHealth() - event.getFinalDamage() <= 0) {
            event.setCancelled(true);
            onVanishEffect(pet);
            SummonPetManager.unregisterAndCleanupPet(pet);
            pet.remove();
        }
    }

    @EventHandler
    public void onVanillaBreezeShoot(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof WindCharge)) return;
        if (!(event.getEntity().getShooter() instanceof LivingEntity shooter)) return;
        if (!SummonPetManager.isPetType(shooter, getId())) return;
        if (shooter.hasMetadata("Bypass_Vanilla_Check")) return;

        if (!event.getEntity().hasMetadata("Pet_Projectile")) {
            event.setCancelled(true);
            event.getEntity().remove();
        }
    }

    @EventHandler
    public void onWindChargeDamage(EntityDamageByEntityEvent event) {
        if (!event.getDamager().hasMetadata("Pet_Projectile")) return;
        event.setCancelled(true);

        if (!(event.getEntity() instanceof LivingEntity target) || !(event.getDamager() instanceof Projectile proj)) return;
        if (!(proj.getShooter() instanceof LivingEntity pet)) return;
        if (!SummonPetManager.isPetType(pet, getId())) return;

        Player owner = SummonPetManager.getOwnerPlayer(pet);
        if (!SummonPetManager.isOwnerReady(owner)) return;

        onNormalPetProjectileHit(owner, pet, target, proj);
    }
}