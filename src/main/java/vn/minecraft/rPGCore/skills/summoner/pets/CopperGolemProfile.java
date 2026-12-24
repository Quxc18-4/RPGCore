package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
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
        if (golem == null || golem.isDead() || !golem.isValid()) return;
        RPGCore plugin = RPGCore.getInstance();
        golem.setMetadata("Golem_Reflect_Active", new FixedMetadataValue(plugin, System.currentTimeMillis() + 3000L));
        golem.getWorld().playSound(golem.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0f, 0.5f);

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 60 || golem.isDead() || !golem.isValid()) {
                    golem.removeMetadata("Golem_Reflect_Active", plugin);
                    this.cancel();
                    return;
                }

                Location baseLoc = golem.getLocation();
                World world = baseLoc.getWorld();
                if (world != null) {
                    double radius = 1.6;
                    double[] heights = {0.3, 1.4, 2.5};

                    for (double h : heights) {
                        for (int i = 0; i < 3; i++) {
                            double angle = (ticks * 0.4) + (i * (2 * Math.PI / 3));
                            double x = Math.cos(angle) * radius;
                            double z = Math.sin(angle) * radius;
                            world.spawnParticle(Particle.CRIT, baseLoc.clone().add(x, h, z), 1, 0, 0, 0, 0);
                        }
                    }
                }
                ticks++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        if (pet.getAttribute(Attribute.SCALE) != null) pet.getAttribute(Attribute.SCALE).setBaseValue(1.75);
        if (pet.getAttribute(Attribute.MOVEMENT_SPEED) != null) pet.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.0);
        if (pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE) != null) pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(1.0);
        pet.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 999999, 255, false, false));
        pet.setCollidable(false);

        RPGCore plugin = RPGCore.getInstance();
        if (!pet.hasMetadata("Summoner_Pet")) {
            pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        }
        if (!pet.hasMetadata("Pet_Type")) {
            pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));
        }
        if (!pet.hasMetadata("Summon_Level")) {
            pet.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
        }

        RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
        AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
        double ownerMaxHp = ownerHpAttr != null ? ownerHpAttr.getValue() : 1000.0;

        double ownerArmor = 0.0;
        if (rpgOwner != null) {
            Map<String, Double> stats = rpgOwner.getTotalStatsMap();
            ownerArmor = stats.getOrDefault("Giáp", 0.0);
        }

        // Lv 1 -> Lv 10 tăng dần từ 34.5% lên đúng 75% HP chủ (+ Giáp đẩy nhanh tới trần)
        double rawMaxHp = (ownerMaxHp * (0.30 + (level * 0.045))) + (ownerArmor * 15.0);
        double maxHp = Math.max(1.0, Math.min(rawMaxHp, ownerMaxHp * 0.75));

        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(maxHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        new BukkitRunnable() {
            int timer = 0;

            @Override
            public void run() {
                if (pet.isDead() || !pet.isValid() || !owner.isOnline()) {
                    pet.removeMetadata("Golem_Reflect_Active", plugin);
                    SummonPetManager.clearPetLifeStealPool(pet);
                    this.cancel();
                    return;
                }

                if (owner.isDead() || !owner.getWorld().equals(pet.getWorld())) {
                    return;
                }

                if (timer % 20 == 0) addRage(pet, 1);

                if (timer % 40 == 0) {
                    pet.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, pet.getLocation().add(0, 2.5, 0), 3, 1, 0.5, 1, 0);

                    int maxTaunt = 3 + (int) (level * 0.5);
                    int count = 0;

                    for (Entity e : pet.getNearbyEntities(12, 5, 12)) {
                        if (e instanceof Mob mob && !mob.isDead() && mob.isValid()
                                && !mob.hasMetadata("Summoner_Pet")
                                && CombatManager.canTarget(owner, mob)) {
                            mob.setTarget(pet);
                            mob.setMetadata("Taunted_By_Golem", new FixedMetadataValue(plugin, pet.getUniqueId().toString()));
                            count++;
                            if (count >= maxTaunt) break;
                        }
                    }
                }
                timer++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    public static void addRage(LivingEntity golem, int amount) {
        if (golem == null || golem.isDead() || !golem.isValid()) return;
        RPGCore plugin = RPGCore.getInstance();

        long expire = SummonPetManager.getLongMeta(golem, "Golem_Reflect_Active", 0L);
        if (expire > 0L) {
            if (System.currentTimeMillis() < expire) return;
            golem.removeMetadata("Golem_Reflect_Active", plugin);
        }

        int currentRage = 0;
        if (golem.hasMetadata("Golem_Rage") && !golem.getMetadata("Golem_Rage").isEmpty()) {
            currentRage = golem.getMetadata("Golem_Rage").get(0).asInt();
        }
        currentRage += amount;

        if (amount > 0) {
            golem.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, golem.getLocation().add(0, 2.5, 0), 1, 0.2, 0.2, 0.2, 0);
        }

        if (currentRage >= 50) {
            activateReflect(golem);
            golem.setMetadata("Golem_Rage", new FixedMetadataValue(plugin, 0));
        } else {
            golem.setMetadata("Golem_Rage", new FixedMetadataValue(plugin, currentRage));
        }
    }

    // Chạy ở NORMAL (TRƯỚC BloodBondSkill ở HIGH) để Khiên Gai giảm 95% sát thương gốc trước khi chia sang Chủ
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onGolemDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (!victim.isValid() || victim.isDead()) return;
        if (!SummonPetManager.isPetType(victim, getId())) return;

        double rawEventDamage = event.getDamage();
        double reflectBaseDamage = rawEventDamage;
        LivingEntity attacker = null;
        Player owner = null;

        if (victim.hasMetadata("Summoner_Pet") && !victim.getMetadata("Summoner_Pet").isEmpty()) {
            try {
                owner = Bukkit.getPlayer(UUID.fromString(victim.getMetadata("Summoner_Pet").get(0).asString()));
            } catch (IllegalArgumentException ignored) {}
        }

        if (event instanceof EntityDamageByEntityEvent edbe) {
            Entity damager = edbe.getDamager();
            if (damager instanceof LivingEntity living) {
                attacker = living;
            } else if (damager instanceof Projectile proj && proj.getShooter() instanceof LivingEntity shooter) {
                attacker = shooter;
            }

            if (attacker != null && !attacker.equals(victim)) {
                try {
                    io.lumine.mythic.core.mobs.ActiveMob am = io.lumine.mythic.bukkit.MythicBukkit.inst()
                            .getMobManager().getActiveMob(attacker.getUniqueId()).orElse(null);
                    if (am != null && am.getDamage() > 0) {
                        reflectBaseDamage = am.getDamage() / 2.0;
                    }
                } catch (Exception ignored) {}
            }
        }

        boolean canReflect = !isReflecting
                && attacker != null
                && !attacker.equals(victim)
                && attacker.isValid() && !attacker.isDead()
                && attacker.getWorld().equals(victim.getWorld())
                && SummonPetManager.isOwnerReady(owner)
                && owner.getWorld().equals(victim.getWorld())
                && CombatManager.canTarget(owner, attacker);

        // Chỉ xóa i-frames sau khi xác nhận đúng kẻ địch hợp lệ (canTarget == true)
        if (canReflect) {
            victim.setNoDamageTicks(0);
        }

        // 3.1. KHIÊN GAI (ACTIVE): GIẢM 95% SÁT THƯƠNG SỰ KIỆN & PHẢN ST THEO SÁT THƯƠNG GỐC
        long expire = SummonPetManager.getLongMeta(victim, "Golem_Reflect_Active", 0L);
        if (expire > 0L) {
            if (System.currentTimeMillis() < expire) {
                event.setDamage(rawEventDamage * 0.05);

                if (canReflect) {
                    int petLevel = 1;
                    if (victim.hasMetadata("Summon_Level") && !victim.getMetadata("Summon_Level").isEmpty()) {
                        petLevel = victim.getMetadata("Summon_Level").get(0).asInt();
                    }
                    double reflectMultiplier = 1.0 + (petLevel * 0.1);
                    double reflectDmg = reflectBaseDamage * reflectMultiplier;
                    applyReflectDamage(owner, victim, attacker, reflectDmg);
                }

                victim.getWorld().playSound(victim.getLocation(), Sound.ENCHANT_THORNS_HIT, 1.0f, 0.8f);
                return;
            } else {
                victim.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
            }
        }

        // 3.2. NỘI TẠI (PASSIVE): GIỮ NGUYÊN event.getDamage(), CHỈ PHẢN 10% SÁT THƯƠNG
        if (canReflect) {
            double passiveReflect = reflectBaseDamage * 0.10;
            applyReflectDamage(owner, victim, attacker, passiveReflect);
        }

        // 3.3. TÍCH NỘ (so đúng UUID Golem đang khiêu khích, hỗ trợ cả xạ thủ Projectile)
        int rageGain = 1;
        if (attacker != null && attacker.hasMetadata("Taunted_By_Golem") && !attacker.getMetadata("Taunted_By_Golem").isEmpty()
                && attacker.getMetadata("Taunted_By_Golem").get(0).asString().equals(victim.getUniqueId().toString())) {
            rageGain = 2;
        }
        addRage(victim, rageGain);
    }

    private void applyReflectDamage(Player owner, LivingEntity golem, LivingEntity attacker, double reflectDmg) {
        if (reflectDmg <= 0.0) return;

        RPGCore plugin = RPGCore.getInstance();
        boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
        isReflecting = true;
        if (!hadGhostLock) {
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
        }
        try {
            CombatManager.applyPetSkillDamage(owner, golem, attacker, reflectDmg, true, true);
        } finally {
            if (!hadGhostLock) {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }
            isReflecting = false;
        }
    }

    @Override public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) { return 0.0; }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        if (pet == null) return;
        try {
            World world = pet.getWorld();
            if (world != null) {
                world.playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 1.0f, 0.8f);
                world.spawnParticle(Particle.BLOCK_CRUMBLE, pet.getLocation().add(0, 1, 0), 50, 0.5, 0.5, 0.5, 0, Material.COPPER_BLOCK.createBlockData());
            }
        } finally {
            pet.removeMetadata("Golem_Reflect_Active", RPGCore.getInstance());
            SummonPetManager.clearPetLifeStealPool(pet);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPetHitOwner(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Entity damager = event.getDamager();
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }

        if (!damager.hasMetadata("Pet_Type") || damager.getMetadata("Pet_Type").isEmpty()
                || !damager.getMetadata("Pet_Type").get(0).asString().equals(getId())) return;
        if (!damager.hasMetadata("Summoner_Pet") || damager.getMetadata("Summoner_Pet").isEmpty()) return;

        if (damager.getMetadata("Summoner_Pet").get(0).asString().equals(victim.getUniqueId().toString())) {
            event.setCancelled(true);
            if (damager instanceof Mob mob) {
                mob.setTarget(null);
            }
        }
    }
}