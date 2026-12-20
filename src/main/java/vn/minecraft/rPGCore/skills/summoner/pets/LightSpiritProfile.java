package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.List;
import java.util.Map;

public class LightSpiritProfile implements IPetProfile {

    private static final double FOLLOW_RANGE_TELEPORT = 20.0;
    private static final double HEAL_SEARCH_RADIUS = 12.0;
    private static final double DIMINISHING_RADIUS = 16.0;
    private static final int HEAL_INTERVAL_TICKS = 60; // 3 giây
    private static final boolean DEBUG_HEAL = true; // Test xong đổi về false

    @Override
    public String getId() { return "LightSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getArchetype() { return "Support"; }

    @Override
    public String getElement() { return "Light"; }

    @Override
    public String getFusionTargetId() { return "GrandLightSpirit"; }

    @Override
    public String getFusionTargetName() { return "Đại Tinh Linh Ánh Sáng"; }

    @Override
    public double getBaseFlatDamage(int level) { return 0.0; }

    @Override
    public double getWeaponScaling(int level) { return 0.0; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double baseHp = 450.0 + (level * 70.0);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        pet.setCollidable(false);
        pet.setCanPickupItems(false);
        // Đã bỏ pet.setGravity(false) để nhường quyền bay cho AI gotoowner 15 của MythicMobs

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(RPGCore.getInstance(), owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(RPGCore.getInstance(), getId()));

        if (DEBUG_HEAL) {
            owner.sendMessage("§a[LightSpirit Debug] onSpawn() đã chạy! HP=" + (int) baseHp);
        }

        new BukkitRunnable() {
            int ticks = 0;
            int healCooldown = HEAL_INTERVAL_TICKS;

            @Override
            public void run() {
                // Không cancel khi owner.isDead() tạm thời; chỉ dừng khi pet chết/hủy hoặc chủ offline
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                if (owner.isDead()) return;

                RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());
                if (rpgOwner == null) return;

                ticks++;

                // Chỉ teleport cứu hộ nếu bị rớt quá xa hoặc khác world (không can thiệp setVelocity nữa)
                if (!pet.getWorld().equals(owner.getWorld()) || pet.getLocation().distance(owner.getLocation()) > FOLLOW_RANGE_TELEPORT) {
                    pet.teleport(owner.getLocation().add(0, 1.5, 0));
                }

                if (ticks % 10 == 0) {
                    pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.35, 0), 1, 0.15, 0.15, 0.15, 0.01);
                }

                // Hồi máu định kỳ mỗi 3 giây
                if (healCooldown > 0) {
                    healCooldown--;
                    return;
                }

                LivingEntity target = findHealTarget(owner, pet);
                if (target == null) {
                    healCooldown = 10;
                    return;
                }

                healCooldown = HEAL_INTERVAL_TICKS;

                double avgMagicDmg = getAverageMagicDamage(rpgOwner);
                double rawHeal = (15.0 + (level * 5.0)) + (avgMagicDmg * 0.15);

                int activeCount = countNearbyLightSpirits(owner);
                double drMultiplier = 1.0 / (1.0 + 0.35 * (activeCount - 1));
                double finalHeal = rawHeal * drMultiplier;

                if (applySafeHeal(target, finalHeal)) {
                    Location from = pet.getLocation().add(0, 0.35, 0);
                    Location to = target.getLocation().add(0, target.getHeight() * 0.6, 0);

                    drawHealBeam(from, to, new Particle.DustOptions(Color.fromRGB(255, 240, 140), 1.2f));
                    target.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, to, 6, 0.3, 0.3, 0.3, 0.05);
                    pet.getWorld().playSound(from, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.5f);

                    if (DEBUG_HEAL) {
                        owner.sendMessage("§e[LightSpirit Debug] Heal §f" + target.getName()
                                + " §a+" + String.format("%.1f", finalHeal)
                                + " §7(active=" + activeCount + ", avgMag=" + String.format("%.1f", avgMagicDmg) + ")");
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        return 0.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.4, 0), 25, 0.4, 0.4, 0.4, 0.08);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ALLAY_DEATH, 0.9f, 1.2f);

        if (owner == null || !owner.isOnline() || owner.isDead()) return;
        if (!owner.getWorld().equals(pet.getWorld()) || owner.getLocation().distance(pet.getLocation()) > 25.0) return;

        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            double petMaxHp = pet.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (applySafeHeal(owner, petMaxHp * 0.10)) {
                owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 1.5, 0), 3, 0.3, 0.3, 0.3, 0);
            }
        }
    }

    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        player.playSound(pet.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 0.8f, 1.4f);
        player.sendMessage("§eTinh Linh Ánh Sáng khẽ xoay vòng quanh bạn, tỏa ánh sáng ấm áp...");
    }

    // ==========================================
    // HELPER METHODS
    // ==========================================
    static Location getFollowAnchor(Player owner, double backDist, double sideOffset, double yOffset) {
        Vector dir = owner.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.0001) {
            dir = new Vector(0, 0, 1);
        } else {
            dir.normalize();
        }
        Vector right = new Vector(-dir.getZ(), 0, dir.getX());
        return owner.getLocation().clone()
                .add(0, yOffset, 0)
                .subtract(dir.multiply(backDist))
                .add(right.multiply(sideOffset));
    }

    static double getAverageMagicDamage(RPGPlayer rpgOwner) {
        Map<String, Double> stats = rpgOwner.getTotalStatsMap();
        double min = stats.getOrDefault("Sát thương phép thuật (Nhỏ nhất)", stats.getOrDefault("Sát thương vật lý (Nhỏ nhất)", 5.0));
        double max = stats.getOrDefault("Sát thương phép thuật (Lớn nhất)", stats.getOrDefault("Sát thương vật lý (Lớn nhất)", 10.0));
        return (min + max) / 2.0;
    }

    static boolean isMyPet(Entity e, Player owner) {
        if (!(e instanceof LivingEntity) || !e.hasMetadata("Summoner_Pet")) return false;
        List<MetadataValue> meta = e.getMetadata("Summoner_Pet");
        if (meta == null || meta.isEmpty()) return false;
        return meta.get(0).asString().equals(owner.getUniqueId().toString());
    }

    static boolean applySafeHeal(LivingEntity target, double amount) {
        if (amount <= 0 || target == null || target.isDead() || !target.isValid()) return false;
        if (target.getAttribute(Attribute.MAX_HEALTH) == null) return false;
        double maxHp = target.getAttribute(Attribute.MAX_HEALTH).getValue();
        double curHp = target.getHealth();
        if (curHp >= maxHp) return false;
        target.setHealth(Math.min(maxHp, curHp + amount));
        return true;
    }

    private int countNearbyLightSpirits(Player owner) {
        int count = 0;
        for (Entity e : owner.getNearbyEntities(DIMINISHING_RADIUS, DIMINISHING_RADIUS, DIMINISHING_RADIUS)) {
            if (isMyPet(e, owner) && e.isValid() && !e.isDead() && e.hasMetadata("Pet_Type")) {
                List<MetadataValue> typeMeta = e.getMetadata("Pet_Type");
                if (typeMeta != null && !typeMeta.isEmpty() && typeMeta.get(0).asString().equals("LightSpirit")) {
                    count++;
                }
            }
        }
        return Math.max(1, count);
    }

    private LivingEntity findHealTarget(Player owner, LivingEntity self) {
        if (owner.getAttribute(Attribute.MAX_HEALTH) != null
                && owner.getHealth() < owner.getAttribute(Attribute.MAX_HEALTH).getValue()) {
            return owner;
        }

        LivingEntity lowestPet = null;
        double lowestRatio = 1.0;

        for (Entity e : owner.getNearbyEntities(HEAL_SEARCH_RADIUS, 8.0, HEAL_SEARCH_RADIUS)) {
            if (!isMyPet(e, owner) || e.equals(self) || e.isDead() || !e.isValid()) continue;
            LivingEntity ally = (LivingEntity) e;
            if (ally.getAttribute(Attribute.MAX_HEALTH) == null) continue;
            double maxHp = ally.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (maxHp <= 0) continue;
            double ratio = ally.getHealth() / maxHp;
            if (ratio < lowestRatio) {
                lowestRatio = ratio;
                lowestPet = ally;
            }
        }

        if (lowestPet != null) return lowestPet;

        if (self.getAttribute(Attribute.MAX_HEALTH) != null
                && self.getHealth() < self.getAttribute(Attribute.MAX_HEALTH).getValue()) {
            return self;
        }
        return null;
    }

    private void drawHealBeam(Location start, Location end, Particle.DustOptions dust) {
        if (!start.getWorld().equals(end.getWorld())) return;
        Vector dir = end.toVector().subtract(start.toVector());
        double dist = dir.length();
        if (dist < 0.1) return;
        dir.normalize();
        for (double d = 0; d < dist; d += 0.4) {
            Location p = start.clone().add(dir.clone().multiply(d));
            start.getWorld().spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, dust);
        }
    }
}