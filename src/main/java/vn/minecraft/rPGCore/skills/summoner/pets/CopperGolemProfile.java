package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.Map;
import java.util.UUID;

public class CopperGolemProfile implements IPetProfile, Listener {
    private static boolean isReflecting = false;

    public CopperGolemProfile() {
        Bukkit.getPluginManager().registerEvents(this, RPGCore.getInstance());
    }

    @Override public String getId() { return "CopperGolem"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }
    @Override public double getBaseFlatDamage(int level) { return 0; }
    @Override public double getWeaponScaling(int level) { return 0; }
    @Override public String getArchetype() { return "Vanguard"; }
    @Override public String getElement() { return "Earth"; }

    public static void activateReflect(LivingEntity golem) {
        golem.setMetadata("Golem_Reflect_Active", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis() + 3000));
        golem.getWorld().playSound(golem.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.5f);

        new BukkitRunnable() {
            int ticks = 0;
            @Override
            public void run() {
                if (ticks >= 60 || golem.isDead() || !golem.isValid()) {
                    golem.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
                    this.cancel();
                    return;
                }

                org.bukkit.Location baseLoc = golem.getLocation();
                double radius = 1.6;
                double[] heights = {0.3, 1.4, 2.5};

                for (double h : heights) {
                    for (int i = 0; i < 3; i++) {
                        double angle = (ticks * 0.4) + (i * (2 * Math.PI / 3));
                        double x = Math.cos(angle) * radius;
                        double z = Math.sin(angle) * radius;
                        baseLoc.getWorld().spawnParticle(Particle.CRIT, baseLoc.clone().add(x, h, z), 1, 0, 0, 0, 0);
                    }
                }
                ticks++;
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        if (pet.getAttribute(Attribute.SCALE) != null) pet.getAttribute(Attribute.SCALE).setBaseValue(1.75);
        if (pet.getAttribute(Attribute.MOVEMENT_SPEED) != null) pet.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.0);
        if (pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE) != null) pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
        pet.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 999999, 255, false, false));
        pet.setCollidable(false);

        if (!pet.hasMetadata("Summoner_Pet")) {
            pet.setMetadata("Summoner_Pet", new FixedMetadataValue(RPGCore.getInstance(), owner.getUniqueId().toString()));
        }
        if (!pet.hasMetadata("Pet_Type")) {
            pet.setMetadata("Pet_Type", new FixedMetadataValue(RPGCore.getInstance(), getId()));
        }
        if (!pet.hasMetadata("Summon_Level")) {
            pet.setMetadata("Summon_Level", new FixedMetadataValue(RPGCore.getInstance(), level));
        }

        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());
        org.bukkit.attribute.AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
        // Nếu RPGCore lưu máu ảo riêng trong rpgOwner (không sync vào Attribute.MAX_HEALTH của Bukkit),
        // đổi dòng này sang getter máu tối đa của rpgOwner để tránh đọc thành 20.0.
        double ownerMaxHp = ownerHpAttr != null ? ownerHpAttr.getValue() : 1000.0;

        double ownerArmor = 0.0;
        if (rpgOwner != null) {
            Map<String, Double> stats = rpgOwner.getTotalStatsMap();
            // Đổi "Giáp" nếu trong stats map bạn đặt tên khác (nếu không tìm thấy sẽ tự lấy 0.0)
            ownerArmor = stats.getOrDefault("Giáp", 0.0);
        }

        // Lv 1 -> Lv 10 tăng dần từ 34.5% lên đúng 75% HP chủ (+ Giáp đẩy nhanh tới trần)
        double rawMaxHp = (ownerMaxHp * (0.30 + (level * 0.045))) + (ownerArmor * 15.0);
        double maxHp = Math.max(1.0, Math.min(rawMaxHp, ownerMaxHp * 0.75));

        org.bukkit.attribute.AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(maxHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        new BukkitRunnable() {
            int timer = 0;
            @Override
            public void run() {
                if (pet.isDead() || !pet.isValid() || !owner.isOnline()) {
                    pet.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
                    this.cancel();
                    return;
                }

                if (owner.isDead()) {
                    return;
                }

                if (timer % 20 == 0) addRage(pet, 1);

                if (timer % 40 == 0) {
                    pet.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, pet.getLocation().add(0, 2.5, 0), 3, 1, 0.5, 1, 0);

                    int maxTaunt = 3 + (int) (level * 0.5);
                    int count = 0;

                    for (org.bukkit.entity.Entity e : pet.getNearbyEntities(12, 5, 12)) {
                        if (e instanceof Mob && !e.isDead() && e.isValid() && !e.hasMetadata("Summoner_Pet")
                                && vn.minecraft.rPGCore.managers.CombatManager.canTarget(owner, e)) {
                            ((Mob) e).setTarget(pet);
                            e.setMetadata("Taunted_By_Golem", new FixedMetadataValue(RPGCore.getInstance(), pet.getUniqueId().toString()));
                            count++;
                            if (count >= maxTaunt) break;
                        }
                    }
                }
                timer++;
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    public static void addRage(LivingEntity golem, int amount) {
        if (golem.hasMetadata("Golem_Reflect_Active") && !golem.getMetadata("Golem_Reflect_Active").isEmpty()) {
            long expire = golem.getMetadata("Golem_Reflect_Active").get(0).asLong();
            if (System.currentTimeMillis() < expire) return;
            golem.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
        }

        int currentRage = golem.hasMetadata("Golem_Rage") ? golem.getMetadata("Golem_Rage").get(0).asInt() : 0;
        currentRage += amount;

        if (amount > 0) {
            golem.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, golem.getLocation().add(0, 2.5, 0), 1, 0.2, 0.2, 0.2, 0);
        }

        if (currentRage >= 50) {
            activateReflect(golem);
            golem.setMetadata("Golem_Rage", new FixedMetadataValue(RPGCore.getInstance(), 0));
        } else {
            golem.setMetadata("Golem_Rage", new FixedMetadataValue(RPGCore.getInstance(), currentRage));
        }
    }

    @EventHandler
    public void onGolemDamaged(EntityDamageEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof LivingEntity)) return;
        LivingEntity victim = (LivingEntity) event.getEntity();

        if (!victim.hasMetadata("Pet_Type") || victim.getMetadata("Pet_Type").isEmpty()
                || !victim.getMetadata("Pet_Type").get(0).asString().equals("CopperGolem")) return;

        // Chỉ xóa i-frames với đòn đánh từ entity để tránh lửa/độc/lava rút 20 tick/giây
        if (event instanceof EntityDamageByEntityEvent) {
            victim.setNoDamageTicks(0);
        }

        double realIncomingDamage = event.getDamage();
        LivingEntity attacker = null;
        Player owner = null;

        if (victim.hasMetadata("Summoner_Pet") && !victim.getMetadata("Summoner_Pet").isEmpty()) {
            try {
                owner = Bukkit.getPlayer(UUID.fromString(victim.getMetadata("Summoner_Pet").get(0).asString()));
            } catch (IllegalArgumentException ignored) {}
        }

        if (event instanceof EntityDamageByEntityEvent) {
            EntityDamageByEntityEvent edbe = (EntityDamageByEntityEvent) event;
            if (edbe.getDamager() instanceof LivingEntity) {
                attacker = (LivingEntity) edbe.getDamager();
                try {
                    io.lumine.mythic.core.mobs.ActiveMob am = io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().getActiveMob(attacker.getUniqueId()).orElse(null);
                    if (am != null) {
                        realIncomingDamage = am.getDamage() / 2.0;
                    }
                } catch (Exception ignored) {}
            }
        }

        boolean canReflect = !isReflecting
                && attacker != null
                && !attacker.equals(victim)
                && attacker.isValid() && !attacker.isDead()
                && attacker.getWorld().equals(victim.getWorld())
                && owner != null && owner.isOnline() && !owner.isDead()
                && vn.minecraft.rPGCore.managers.CombatManager.canTarget(owner, attacker);

        // 3.1. KHIÊN GAI (ACTIVE): GIẢM 95% DMG & PHẢN ST THEO CẤP ĐỘ
        if (victim.hasMetadata("Golem_Reflect_Active") && !victim.getMetadata("Golem_Reflect_Active").isEmpty()) {
            long expire = victim.getMetadata("Golem_Reflect_Active").get(0).asLong();
            if (System.currentTimeMillis() < expire) {
                event.setDamage(realIncomingDamage * 0.05);

                if (canReflect) {
                    int petLevel = 1;
                    if (victim.hasMetadata("Summon_Level") && !victim.getMetadata("Summon_Level").isEmpty()) {
                        petLevel = victim.getMetadata("Summon_Level").get(0).asInt();
                    }
                    double reflectMultiplier = 1.0 + (petLevel * 0.1);
                    double reflectDmg = realIncomingDamage * reflectMultiplier;

                    isReflecting = true;
                    owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                    try {
                        vn.minecraft.rPGCore.managers.CombatManager.applySkillDamage(owner, attacker, reflectDmg);
                    } finally {
                        owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                        isReflecting = false;
                    }
                }
                victim.getWorld().playSound(victim.getLocation(), Sound.ENCHANT_THORNS_HIT, 1.0f, 0.8f);
                return;
            } else {
                victim.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
            }
        }

        // 3.2. NỘI TẠI (PASSIVE): PHẢN 10% SÁT THƯƠNG
        event.setDamage(realIncomingDamage);
        if (canReflect) {
            double passiveReflect = realIncomingDamage * 0.10;
            if (passiveReflect > 0) {
                isReflecting = true;
                owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                try {
                    vn.minecraft.rPGCore.managers.CombatManager.applySkillDamage(owner, attacker, passiveReflect);
                } finally {
                    owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                    isReflecting = false;
                }
            }
        }

        // 3.3. TÍCH NỘ (so đúng UUID Golem đang khiêu khích)
        int rageGain = 1;
        if (attacker != null && attacker.hasMetadata("Taunted_By_Golem") && !attacker.getMetadata("Taunted_By_Golem").isEmpty()
                && attacker.getMetadata("Taunted_By_Golem").get(0).asString().equals(victim.getUniqueId().toString())) {
            rageGain = 2;
        }
        addRage(victim, rageGain);
    }

    @Override public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) { return 0.0; }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 1.0f, 0.8f);
        pet.getWorld().spawnParticle(Particle.BLOCK_CRUMBLE, pet.getLocation().add(0, 1, 0), 50, 0.5, 0.5, 0.5, 0, Material.COPPER_BLOCK.createBlockData());
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void onPetHitOwner(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player victim = (Player) event.getEntity();

        org.bukkit.entity.Entity damager = event.getDamager();
        if (damager instanceof org.bukkit.entity.Projectile) {
            Object shooter = ((org.bukkit.entity.Projectile) damager).getShooter();
            if (shooter instanceof org.bukkit.entity.Entity) {
                damager = (org.bukkit.entity.Entity) shooter;
            }
        }

        if (!damager.hasMetadata("Pet_Type") || damager.getMetadata("Pet_Type").isEmpty()
                || !damager.getMetadata("Pet_Type").get(0).asString().equals(getId())) return;
        if (!damager.hasMetadata("Summoner_Pet") || damager.getMetadata("Summoner_Pet").isEmpty()) return;

        if (damager.getMetadata("Summoner_Pet").get(0).asString().equals(victim.getUniqueId().toString())) {
            event.setCancelled(true);
            if (damager instanceof org.bukkit.entity.Mob) {
                ((org.bukkit.entity.Mob) damager).setTarget(null);
            }
        }
    }
}