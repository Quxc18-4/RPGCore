package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ElementalDragonProfile implements IPetProfile {

    public static final String PROFILE_ID = "ElementalDragon";
    public static final String META_SHIELD_AMOUNT = "Dragon_Earth_Shield_Amount";
    public static final String META_SHIELD_TASK = "Dragon_Earth_Shield_Task";
    public static final String META_ABSORPTION = "RPG_Absorption_Shield";

    private static final long LIGHT_HEAL_COOLDOWN_MS = 2_000L;
    private static final long EARTH_SHIELD_TICKS = 80L; // 4 giây
    private static final Map<UUID, Long> LAST_LIGHT_HEAL = new ConcurrentHashMap<>();

    // Thứ tự khớp trực tiếp 6 nguyên tố trong ResonanceSkill.java
    public enum DragonElement {
        FIRE("Hỏa", "§c", Particle.FLAME, null, Sound.ITEM_FIRECHARGE_USE),
        ICE("Băng", "§b", Particle.SNOWFLAKE, null, Sound.BLOCK_GLASS_BREAK),
        WIND("Gió", "§f", Particle.CLOUD, null, Sound.ENTITY_BREEZE_SHOOT),
        EARTH("Đại Địa", "§6", Particle.DUST, new Particle.DustOptions(Color.fromRGB(168, 118, 62), 1.4f), Sound.BLOCK_GRAVEL_BREAK),
        SPIRIT("Tâm Linh", "§3", Particle.SOUL_FIRE_FLAME, null, Sound.PARTICLE_SOUL_ESCAPE),
        LIGHT("Ánh Sáng", "§e", Particle.END_ROD, null, Sound.BLOCK_AMETHYST_BLOCK_CHIME);

        public final String displayName;
        public final String colorCode;
        public final Particle particle;
        public final Particle.DustOptions dustOptions;
        public final Sound sound;

        DragonElement(String displayName, String colorCode, Particle particle,
                      Particle.DustOptions dustOptions, Sound sound) {
            this.displayName = displayName;
            this.colorCode = colorCode;
            this.particle = particle;
            this.dustOptions = dustOptions;
            this.sound = sound;
        }

        public String getBadge() {
            return colorCode + "[" + displayName.toUpperCase() + "]";
        }

        public DragonElement next() {
            DragonElement[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }
    }

    // ==========================================
    // HỢP ĐỒNG IPetProfile
    // ==========================================
    @Override public String getId() { return PROFILE_ID; }
    @Override public boolean isMagicDamage() { return true; }
    @Override public String getArchetype() { return "Caster"; }
    @Override public String getElement() { return "Elemental"; } // Không thuộc 1 hệ cố định để tránh dung hợp nhầm
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }

    // Cân bằng Lv 1..3 (đã tính Thuế AoE + Thuế CC + Thuế 6 Nguyên tố)
    @Override public double getBaseFlatDamage(int level) { return 60.0 + (level * 40.0); } // 100 / 140 / 180
    @Override public double getWeaponScaling(int level) { return 1.0 + (level * 0.5); }   // 1.5x / 2.0x / 2.5x

    public double getBaImpactMult(int level) { return 0.30 + (level * 0.08); }     // 38% / 46% / 54%
    public double getBaPoolTickMult(int level) { return 0.06 + (level * 0.04); }   // 10% / 14% / 18%
    // Cũ: 44 - (level * 4) -> 40 / 36 / 32 ticks (11–15 phát / 30s)
    // Mới: 60 / 56 / 52 ticks (3.0s / 2.8s / 2.6s) -> ~7–9 phát / 30s
    public int getBaCooldownTicks(int level) {
        return 64 - (level * 4);
    }        // 40 / 36 / 32 ticks
    public double getBombMult(int level) { return 0.48 + (level * 0.12); }         // 60% / 72% / 84%
    public double getDiveMult(int level) { return 2.80 + (level * 0.80); }         // 360% / 440% / 520%
    public double getExtraMagicPen(DragonElement element) {
        return (element == DragonElement.SPIRIT) ? 8.0 : 0.0;
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int skillLevel, double... extraArgs) {
        pet.setSilent(true);
        pet.setInvulnerable(true);
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        return 1.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        clearOwnerShield(owner);
        LAST_LIGHT_HEAL.remove(owner.getUniqueId());
    }

    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        // Việc cưỡi / hạ cánh được xử lý trong DragonSummonUltimateSkill
    }

    // ==========================================
    // HIỆU ỨNG HẠT & TÁC ĐỘNG 6 NGUYÊN TỐ
    // ==========================================
    public DragonElement pickStartingElement(Player owner) {
        if (owner.hasMetadata("Resonance_Stats")) {
            List<MetadataValue> meta = owner.getMetadata("Resonance_Stats");
            if (!meta.isEmpty() && meta.get(0).value() instanceof Map<?, ?> map) {
                if (getDouble(map, "BurnChance") > 0) return DragonElement.FIRE;
                if (getDouble(map, "SlowChance") > 0) return DragonElement.ICE;
                if (getDouble(map, "EffectResistance") > 0) return DragonElement.WIND;
                if (getDouble(map, "HealOnHit") > 0) return DragonElement.LIGHT;
                if (getDouble(map, "ArmorPen") > 0) return DragonElement.SPIRIT;
            }
        }
        return DragonElement.FIRE;
    }

    private double getDouble(Map<?, ?> map, String key) {
        Object val = map.get(key);
        return (val instanceof Number n) ? n.doubleValue() : 0.0;
    }

    public void spawnElementParticle(World world, Location loc, DragonElement element, int count,
                                     double ox, double oy, double oz, double speed) {
        if (element.particle == Particle.DUST && element.dustOptions != null) {
            world.spawnParticle(Particle.DUST, loc, count, ox, oy, oz, 0, element.dustOptions);
        } else {
            world.spawnParticle(element.particle, loc, count, ox, oy, oz, speed);
        }
    }

    public void spawnAllElementsBurst(World world, Location center, double radius) {
        DragonElement[] elements = DragonElement.values();
        for (int i = 0; i < elements.length; i++) {
            double angleOffset = (2.0 * Math.PI * i) / elements.length;
            for (int p = 0; p < 8; p++) {
                double angle = angleOffset + (p * Math.PI / 24.0);
                Location point = new Location(world,
                        center.getX() + Math.cos(angle) * radius,
                        center.getY() + 0.4,
                        center.getZ() + Math.sin(angle) * radius);
                spawnElementParticle(world, point, elements[i], 2, 0.2, 0.2, 0.2, 0.04);
            }
        }
    }

    /**
     * Gọi sau khi CombatManager.applySkillDamage đã chạy lên từng mục tiêu còn sống.
     */
    public void applyElementOnTarget(Player owner, LivingEntity target, Location impactCenter,
                                     DragonElement element, boolean fromDive) {
        if (!target.isValid() || target.isDead()) return;

        switch (element) {
            case FIRE -> target.setFireTicks(Math.max(target.getFireTicks(), fromDive ? 100 : 60));
            case ICE -> {
                if (!fromDive) StatusEffectManager.applySlow(target, 40, 0.35, 1);
            }
            case WIND -> {
                Vector push = target.getLocation().toVector().subtract(impactCenter.toVector()).setY(0.22);
                if (push.lengthSquared() > 1e-4) {
                    target.setVelocity(target.getVelocity().add(push.normalize().multiply(fromDive ? 0.85 : 0.42)));
                }
            }
            case EARTH, SPIRIT, LIGHT -> {
                // EARTH & LIGHT kích hoạt 1 lần cho chủ nhân qua triggerOwnerElementEffect; SPIRIT cộng xuyên phép trước khi tính ST
            }
        }
    }

    /**
     * Hiệu ứng hỗ trợ chủ nhân (chạy 1 lần cho mỗi pha đòn đánh, tránh hồi máu/cộng khiên xN khi nổ AoE).
     */
    public void triggerOwnerElementEffect(Player owner, RPGPlayer rpgOwner, int level, DragonElement element, boolean isBigHit) {
        if (!owner.isOnline() || owner.isDead()) return;

        switch (element) {
            case LIGHT -> {
                long now = System.currentTimeMillis();
                long last = LAST_LIGHT_HEAL.getOrDefault(owner.getUniqueId(), 0L);
                if (!isBigHit && now - last < LIGHT_HEAL_COOLDOWN_MS) return;
                LAST_LIGHT_HEAL.put(owner.getUniqueId(), now);

                AttributeInstance maxHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
                if (maxHpAttr == null) return;
                double avgMagic = (rpgOwner.getStats().minMagicalDamage + rpgOwner.getStats().maxMagicalDamage) * 0.5;
                double heal = (20.0 + (level * 10.0)) + (avgMagic * 0.08);
                if (isBigHit) heal *= 2.0;
                owner.setHealth(Math.min(maxHpAttr.getValue(), owner.getHealth() + heal));
                spawnElementParticle(owner.getWorld(), owner.getLocation().add(0, 1.2, 0), DragonElement.LIGHT, 8, 0.4, 0.5, 0.4, 0.02);
            }
            case EARTH -> {
                AttributeInstance maxHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
                if (maxHpAttr == null) return;
                double shieldAmount = maxHpAttr.getValue() * (isBigHit ? 0.10 : 0.04);
                applyEarthShield(owner, shieldAmount, EARTH_SHIELD_TICKS);
            }
            default -> { }
        }
    }

    /**
     * Tách riêng metadata để không cộng dồn vô hạn và không xóa nhầm khiên Earth (Resonance) hoặc Light_Shield_Amount.
     */
    private void applyEarthShield(Player owner, double newAmount, long durationTicks) {
        RPGCore plugin = RPGCore.getInstance();
        clearOwnerShield(owner);

        double currentAbsorb = readDoubleMeta(owner, META_ABSORPTION);
        owner.setMetadata(META_ABSORPTION, new FixedMetadataValue(plugin, currentAbsorb + newAmount));
        owner.setMetadata(META_SHIELD_AMOUNT, new FixedMetadataValue(plugin, newAmount));

        BukkitTask task = new BukkitRunnable() {
            @Override
            public void run() {
                if (owner.isOnline()) clearOwnerShield(owner);
            }
        }.runTaskLater(plugin, durationTicks);
        owner.setMetadata(META_SHIELD_TASK, new FixedMetadataValue(plugin, task.getTaskId()));
    }

    public static void clearOwnerShield(Player owner) {
        if (owner == null) return;
        RPGCore plugin = RPGCore.getInstance();

        if (owner.hasMetadata(META_SHIELD_TASK)) {
            List<MetadataValue> taskMeta = owner.getMetadata(META_SHIELD_TASK);
            if (!taskMeta.isEmpty()) {
                org.bukkit.Bukkit.getScheduler().cancelTask(taskMeta.get(0).asInt());
            }
            owner.removeMetadata(META_SHIELD_TASK, plugin);
        }

        if (owner.hasMetadata(META_SHIELD_AMOUNT)) {
            double oldShield = readDoubleMeta(owner, META_SHIELD_AMOUNT);
            double currentAbsorb = readDoubleMeta(owner, META_ABSORPTION);
            owner.setMetadata(META_ABSORPTION, new FixedMetadataValue(plugin, Math.max(0.0, currentAbsorb - oldShield)));
            owner.removeMetadata(META_SHIELD_AMOUNT, plugin);
        }
    }

    public static void cleanupPlayerCache(UUID ownerId) {
        LAST_LIGHT_HEAL.remove(ownerId);
    }

    private static double readDoubleMeta(Player player, String key) {
        if (!player.hasMetadata(key)) return 0.0;
        List<MetadataValue> list = player.getMetadata(key);
        return list.isEmpty() ? 0.0 : list.get(0).asDouble();
    }
}