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
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.Arrays;
import java.util.List;

public class GrandLightSpiritProfile implements IPetProfile {

    private static final double FOLLOW_RANGE_TELEPORT = 25.0;
    private static final double AURA_RADIUS = 6.0;
    private static final int AURA_INTERVAL_TICKS = 50; // 2.5 giây
    private static final long BLESSING_COOLDOWN_MS = 15000L;
    private static final long BLESSING_SHIELD_TICKS = 80L; // 4 giây
    private static final boolean DEBUG_HEAL = true; // Test xong đổi về false

    private static final List<PotionEffectType> VANILLA_DEBUFFS = Arrays.asList(
            PotionEffectType.SLOWNESS,
            PotionEffectType.WEAKNESS,
            PotionEffectType.POISON,
            PotionEffectType.WITHER,
            PotionEffectType.BLINDNESS,
            PotionEffectType.DARKNESS,
            PotionEffectType.MINING_FATIGUE
    );

    @Override
    public String getId() { return "GrandLightSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getArchetype() { return "Support"; }

    @Override
    public String getElement() { return "Light"; }

    @Override
    public String getFusionTargetId() { return null; }

    @Override
    public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) { return 0.0; }

    @Override
    public double getWeaponScaling(int level) { return 0.0; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double petCount = extraArgs.length > 0 ? extraArgs[0] : 1;
        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;

        double scale = 1.8 + (petCount * 0.15);
        if (pet.getAttribute(Attribute.SCALE) != null) {
            pet.getAttribute(Attribute.SCALE).setBaseValue(scale);
        }

        double maxHp = 1800.0 + (level * 220.0) + (finalHpBonus * 0.8);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(maxHp);
            pet.setHealth(maxHp);
        }

        // Mỗi thú hiến tế dư ra trên 3 con tăng +10% hiệu quả hồi máu
        final double extraPotency = 1.0 + (Math.max(0.0, petCount - 3.0) * 0.10);

        pet.setCollidable(false);
        pet.setCanPickupItems(false);
        // Đã bỏ pet.setGravity(false) để MythicMobs (gotoowner 15) tự điều khiển bay

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(RPGCore.getInstance(), owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(RPGCore.getInstance(), getId()));

        pet.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, pet.getLocation().add(0, 1.0, 0), 60, 1.0, 1.0, 1.0, 0.2);
        pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 1.0, 0), 40, 0.8, 0.8, 0.8, 0.08);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);

        new BukkitRunnable() {
            int ticks = 0;
            int auraCooldown = AURA_INTERVAL_TICKS;

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                if (owner.isDead()) return;

                RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());
                if (rpgOwner == null) return;

                ticks++;

                // 1. Chỉ teleport cứu hộ khi bị rớt quá xa hoặc khác world (không setVelocity nữa)
                if (!pet.getWorld().equals(owner.getWorld()) || pet.getLocation().distance(owner.getLocation()) > FOLLOW_RANGE_TELEPORT) {
                    pet.teleport(owner.getLocation().add(0, 1.5, 0));
                }

                if (ticks % 6 == 0) {
                    pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.8, 0), 2, 0.4, 0.4, 0.4, 0.01);
                }

                // 2. Phước Lành Hộ Thể: Chủ tụt dưới 40% HP -> Khiên ảo 20% Max HP Allay (4s) + Giải hiệu ứng xấu
                if (owner.getAttribute(Attribute.MAX_HEALTH) != null) {
                    double ownerMaxHp = owner.getAttribute(Attribute.MAX_HEALTH).getValue();
                    if (owner.getHealth() <= ownerMaxHp * 0.40) {
                        long lastBlessing = getLongMeta(pet, "Light_Blessing_CD");
                        if (System.currentTimeMillis() - lastBlessing >= BLESSING_COOLDOWN_MS) {
                            pet.setMetadata("Light_Blessing_CD", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));
                            triggerEmergencyBlessing(owner, pet);
                        }
                    }
                }

                // 3. Vòng Sáng Thánh (AoE R=6 mỗi 2.5s)
                if (auraCooldown > 0) {
                    auraCooldown--;
                } else {
                    auraCooldown = AURA_INTERVAL_TICKS;

                    double avgMagicDmg = LightSpiritProfile.getAverageMagicDamage(rpgOwner);
                    double aoeHeal = ((35.0 + (level * 10.0)) + (avgMagicDmg * 0.30)) * extraPotency;

                    Location ringCenter = owner.getLocation().clone().add(0, 0.2, 0);
                    drawHolyRing(ringCenter, AURA_RADIUS);
                    pet.getWorld().playSound(ringCenter, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.1f);

                    boolean healedAny = false;
                    if (LightSpiritProfile.applySafeHeal(owner, aoeHeal)) {
                        owner.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, owner.getLocation().add(0, 1.2, 0), 6, 0.4, 0.4, 0.4, 0.05);
                        healedAny = true;
                    }

                    for (Entity e : owner.getNearbyEntities(AURA_RADIUS, 4.0, AURA_RADIUS)) {
                        if (LightSpiritProfile.isMyPet(e, owner) && e.isValid() && !e.isDead()) {
                            LivingEntity ally = (LivingEntity) e;
                            if (LightSpiritProfile.applySafeHeal(ally, aoeHeal)) {
                                ally.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, ally.getLocation().add(0, 0.8, 0), 4, 0.3, 0.3, 0.3, 0.05);
                                healedAny = true;
                            }
                        }
                    }

                    if (!healedAny) {
                        LightSpiritProfile.applySafeHeal(pet, aoeHeal);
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
        Location loc = pet.getLocation().add(0, 0.8, 0);
        pet.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, loc, 80, 1.5, 1.0, 1.5, 0.25);
        pet.getWorld().playSound(loc, Sound.ITEM_TOTEM_USE, 0.8f, 1.3f);

        if (owner == null || !owner.isOnline() || !owner.getWorld().equals(pet.getWorld())) return;

        // Hồi 15% Max HP cho chủ nhân và toàn bộ thú đồng minh còn sống trong bán kính 8 block
        if (!owner.isDead() && owner.getLocation().distance(pet.getLocation()) <= 8.0 && owner.getAttribute(Attribute.MAX_HEALTH) != null) {
            double heal = owner.getAttribute(Attribute.MAX_HEALTH).getValue() * 0.15;
            LightSpiritProfile.applySafeHeal(owner, heal);
            owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 1.8, 0), 5, 0.4, 0.4, 0.4, 0);
        }

        for (Entity e : pet.getNearbyEntities(8.0, 5.0, 8.0)) {
            if (LightSpiritProfile.isMyPet(e, owner) && e.isValid() && !e.isDead() && !e.equals(pet)) {
                LivingEntity ally = (LivingEntity) e;
                if (ally.getAttribute(Attribute.MAX_HEALTH) != null) {
                    LightSpiritProfile.applySafeHeal(ally, ally.getAttribute(Attribute.MAX_HEALTH).getValue() * 0.15);
                    ally.getWorld().spawnParticle(Particle.HEART, ally.getLocation().add(0, 1.0, 0), 3, 0.3, 0.3, 0.3, 0);
                }
            }
        }
    }

    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        player.playSound(pet.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITH_ITEM, 0.9f, 1.0f);
        player.sendMessage("§6§lĐại Tinh Linh Ánh Sáng §ftỏa ra luồng sáng dịu nhẹ bảo bọc quanh bạn.");
    }

    // ==========================================
    // KỸ NĂNG: PHƯỚC LÀNH HỘ THỂ (SHIELD + CLEANSE)
    // ==========================================
    private void triggerEmergencyBlessing(Player owner, LivingEntity pet) {
        RPGCore plugin = RPGCore.getInstance();

        // 1. Giải hiệu ứng bất lợi Vanilla (có thể gắn hook StatusEffectManager nếu có hàm cleanse riêng)
        for (PotionEffectType debuff : VANILLA_DEBUFFS) {
            owner.removePotionEffect(debuff);
        }

        // 2. Tính Khiên Ảo = 20% Max HP của Đại Tinh Linh
        double petMaxHp = pet.getAttribute(Attribute.MAX_HEALTH) != null ? pet.getAttribute(Attribute.MAX_HEALTH).getValue() : 1800.0;
        double shieldValue = petMaxHp * 0.20;

        // Nếu đang còn task khiên ánh sáng cũ -> hủy và trừ phần cũ ra trước để không cộng dồn vô hạn
        cancelExistingLightShield(owner, plugin);

        double currentShield = getDoubleMeta(owner, "RPG_Absorption_Shield");
        owner.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(plugin, currentShield + shieldValue));
        owner.setMetadata("Hard_Shield_Active", new FixedMetadataValue(plugin, true));
        owner.setMetadata("Light_Shield_Amount", new FixedMetadataValue(plugin, shieldValue));

        BukkitRunnable expireTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (owner.isOnline()) {
                    double added = getDoubleMeta(owner, "Light_Shield_Amount");
                    double cur = getDoubleMeta(owner, "RPG_Absorption_Shield");
                    double remaining = Math.max(0.0, cur - added);

                    owner.removeMetadata("Light_Shield_Amount", plugin);
                    owner.removeMetadata("Light_Shield_Task", plugin);

                    if (remaining <= 0.0) {
                        owner.removeMetadata("RPG_Absorption_Shield", plugin);
                        if (!owner.hasMetadata("Resonance_Stats")) {
                            owner.removeMetadata("Hard_Shield_Active", plugin);
                        }
                    } else {
                        owner.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(plugin, remaining));
                    }
                }
            }
        };
        expireTask.runTaskLater(plugin, BLESSING_SHIELD_TICKS);
        owner.setMetadata("Light_Shield_Task", new FixedMetadataValue(plugin, expireTask));

        owner.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, owner.getLocation().add(0, 1.0, 0), 35, 0.5, 0.8, 0.5, 0.15);
        owner.getWorld().playSound(owner.getLocation(), Sound.ITEM_TOTEM_USE, 0.5f, 1.6f);
        owner.sendMessage("§6§l[Phước Lành Hộ Thể] §fNhận §e+" + (int) shieldValue + " Khiên Ảo (4s) §fvà thanh tẩy hiệu ứng xấu!");
    }

    private void cancelExistingLightShield(Player owner, RPGCore plugin) {
        if (owner.hasMetadata("Light_Shield_Task")) {
            List<MetadataValue> taskMeta = owner.getMetadata("Light_Shield_Task");
            if (taskMeta != null && !taskMeta.isEmpty() && taskMeta.get(0).value() instanceof BukkitRunnable) {
                ((BukkitRunnable) taskMeta.get(0).value()).cancel();
            }
            owner.removeMetadata("Light_Shield_Task", plugin);
        }

        double oldAmount = getDoubleMeta(owner, "Light_Shield_Amount");
        if (oldAmount > 0.0) {
            double cur = getDoubleMeta(owner, "RPG_Absorption_Shield");
            owner.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(plugin, Math.max(0.0, cur - oldAmount)));
            owner.removeMetadata("Light_Shield_Amount", plugin);
        }
    }

    private void drawHolyRing(Location center, double radius) {
        Particle.DustOptions goldDust = new Particle.DustOptions(Color.fromRGB(255, 225, 105), 1.3f);
        for (int i = 0; i < 360; i += 20) {
            double rad = Math.toRadians(i);
            Location p = center.clone().add(Math.cos(rad) * radius, 0.15, Math.sin(rad) * radius);
            center.getWorld().spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, goldDust);
        }
    }

    private double getDoubleMeta(Entity entity, String key) {
        if (!entity.hasMetadata(key)) return 0.0;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asDouble() : 0.0;
    }

    private long getLongMeta(Entity entity, String key) {
        if (!entity.hasMetadata(key)) return 0L;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asLong() : 0L;
    }
}