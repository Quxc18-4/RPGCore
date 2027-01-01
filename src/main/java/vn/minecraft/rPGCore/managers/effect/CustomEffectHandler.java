package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.compat.StatusEffectPacketHook;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.managers.effect.EffectModels.CustomEffectType;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CustomEffectHandler implements Listener {

    // ==========================================
    // KEYS & METADATA CONTRACTS
    // ==========================================
    public static final String SPEED_SOURCE_KEY = "effect_speed";
    private static final String OOZING_SLOW_KEY = "effect:oozing";
    private static final String WEAVING_SLOW_KEY = "effect:weaving";

    private static final String META_ABSORPTION_SHIELD = "RPG_Absorption_Shield";
    private static final String META_DEATH_SAVE_IFRAME = "RPG_Death_Save_IFrame";
    private static final String META_IS_BOSS = "isBoss";
    private static final String META_SUMMONER_PET = "Summoner_Pet";

    // ==========================================
    // THAM SỐ CÂN BẰNG ĐỢT 1, 2 & 3 (DỄ CHỈNH KHI TEST / LÀM ALCHEMIST)
    // ==========================================
    // Đợt 1: WEAKNESS / INFESTED / OOZING / WEAVING / WIND_CHARGED
    private static final double WEAKNESS_PER_TIER = 0.10;
    private static final double WEAKNESS_CAP = 0.80;

    private static final double OOZING_ARMOR_PER_TIER = 0.10;
    private static final double OOZING_ARMOR_CAP = 0.50;
    private static final double OOZING_SLOW_BASE = 0.10;
    private static final double OOZING_SLOW_PER_AMP = 0.05;
    private static final double OOZING_SLOW_CAP = 0.35;
    private static final int OOZING_SLOW_MOB_AMP_CAP = 1;

    private static final double WEAVING_DODGE_PER_TIER = 10.0;
    private static final double WEAVING_DODGE_CAP = 50.0;
    private static final double WEAVING_SLOW_BASE = 0.20;
    private static final double WEAVING_SLOW_PER_AMP = 0.05;
    private static final double WEAVING_SLOW_CAP = 0.45;
    private static final int WEAVING_SLOW_MOB_AMP_CAP = 2;

    private static final double INFESTED_DOT_MIN = 5.0;
    private static final double INFESTED_DOT_CAP_PER_TIER = 80.0;
    private static final double INFESTED_DOT_PCT_BASE = 0.01;
    private static final double INFESTED_DOT_PCT_PER_AMP = 0.005;

    private static final double INFESTED_EXPLODE_MIN = 20.0;
    private static final double INFESTED_EXPLODE_CAP_PER_TIER = 180.0;
    private static final double INFESTED_EXPLODE_PCT_BASE = 0.04;
    private static final double INFESTED_EXPLODE_PCT_PER_AMP = 0.02;
    private static final double INFESTED_EXPLODE_RADIUS_XZ = 3.5;
    private static final double INFESTED_EXPLODE_RADIUS_Y = 2.5;

    private static final double WIND_STRENGTH_BASE = 0.35;
    private static final double WIND_STRENGTH_PER_AMP = 0.10;
    private static final double WIND_STRENGTH_CAP = 0.85;
    private static final double WIND_RADIUS_XZ = 4.0;
    private static final double WIND_RADIUS_Y = 2.5;
    private static final double WIND_PUSH_Y = 0.18;

    // Đợt 2: RESISTANCE / STRENGTH / SPEED / REGENERATION / POISON / WITHER
    private static final double RESISTANCE_PER_TIER = 0.05;
    private static final double RESISTANCE_CAP = 0.50;

    private static final double STRENGTH_PER_TIER = 0.10;
    private static final double STRENGTH_CAP = 0.80;

    private static final double SPEED_PER_TIER = 0.20;
    private static final double SPEED_CAP = 2.00;

    private static final double REGEN_STAT_PER_TIER = 20.0;
    private static final double MOB_REGEN_PCT_PER_TIER = 0.015;
    private static final double MOB_REGEN_CAP_PER_TIER = 50.0;

    private static final int MAX_DOT_AMP = 10;
    private static final int MAX_FLAT_EXPONENT = 5;
    private static final double DOT_FLAT_BASE = 50.0;

    private static final double POISON_PCT_BASE = 0.015;
    private static final double POISON_PCT_PER_AMP = 0.005;
    private static final double POISON_PCT_CAP = 0.06;
    private static final double POISON_BOSS_PCT_CAP_PER_TIER = 250.0;

    private static final double WITHER_PCT_BASE = 0.02;
    private static final double WITHER_PCT_PER_AMP = 0.0075;
    private static final double WITHER_PCT_CAP = 0.08;
    private static final double WITHER_BOSS_PCT_CAP_PER_TIER = 300.0;

    // Đợt 3: LUCK / UNLUCK / HASTE / MINING_FATIGUE / HEALTH_BOOST
    private static final double LUCK_CRIT_PER_TIER = 5.0;
    private static final double LUCK_CRIT_CAP = 25.0;
    private static final double LUCK_TREASURE_PER_TIER = 10.0;
    private static final double LUCK_TREASURE_CAP = 50.0;
    private static final double LUCK_VANILLA_CAP = 5.0;

    private static final double UNLUCK_CRIT_PER_TIER = 5.0;
    private static final double UNLUCK_CRIT_CAP = 25.0;
    private static final double UNLUCK_TREASURE_PER_TIER = 10.0;
    private static final double UNLUCK_TREASURE_CAP = 50.0;
    private static final double UNLUCK_VANILLA_CAP = 5.0;

    private static final double HASTE_ATK_SPD_PER_TIER = 10.0;
    private static final double HASTE_ATK_SPD_CAP = 60.0;
    private static final double HASTE_MINING_PER_TIER = 0.20;
    private static final double HASTE_MINING_CAP = 1.00;

    private static volatile double fatigueAtkSpdPerTier = 10.0; // Nạp từ config trong init()
    private static final double FATIGUE_ATK_SPD_CAP = 50.0;
    private static final double FATIGUE_MINING_PER_TIER = 0.20;
    private static final double FATIGUE_MINING_CAP = 0.75;

    private static final double HEALTH_BOOST_FLAT_PER_TIER = 100.0;
    private static final double HEALTH_BOOST_FLAT_CAP = 500.0;
    private static final double HEALTH_BOOST_PCT_PER_TIER = 0.05;
    private static final double HEALTH_BOOST_PCT_CAP = 0.40;

    // Đợt 3: BLINDNESS / DARKNESS / NAUSEA
    private static final double BLIND_DMG_BASE = 0.15;
    private static final double BLIND_DMG_PER_AMP = 0.05;
    private static final double BLIND_DMG_CAP = 0.35;
    private static final double BLIND_CRIT_BASE = 15.0;
    private static final double BLIND_CRIT_PER_AMP = 5.0;
    private static final double BLIND_CRIT_CAP = 35.0;

    private static final double DARK_CRIT_PER_TIER = 5.0;
    private static final double DARK_CRIT_CAP = 20.0;
    private static final double DARK_DODGE_PER_TIER = 5.0;
    private static final double DARK_DODGE_CAP = 20.0;

    private static final double NAUSEA_CRIT_PER_TIER = 10.0;
    private static final double NAUSEA_CRIT_CAP = 30.0;
    private static final double NAUSEA_DODGE_PER_TIER = 5.0;
    private static final double NAUSEA_DODGE_CAP = 20.0;

    // Đợt 3: INSTANT_HEALTH / INSTANT_DAMAGE
    private static final double INSTANT_FLAT_BASE = 60.0;
    private static final int INSTANT_MAX_EXP = 4;
    private static final double INSTANT_HEAL_PCT_BASE = 0.08;
    private static final double INSTANT_HEAL_PCT_PER_AMP = 0.04;
    private static final double INSTANT_HEAL_PCT_CAP = 0.30;
    private static final double INSTANT_DMG_PCT_BASE = 0.04;
    private static final double INSTANT_DMG_PCT_PER_AMP = 0.03;
    private static final double INSTANT_DMG_PCT_CAP = 0.25;
    private static final double INSTANT_DMG_BOSS_CAP_PER_TIER = 350.0;

    private static final Set<EntityType> UNDEAD_TYPES = EnumSet.of(
            EntityType.ZOMBIE,
            EntityType.ZOMBIE_VILLAGER,
            EntityType.HUSK,
            EntityType.DROWNED,
            EntityType.SKELETON,
            EntityType.STRAY,
            EntityType.BOGGED,
            EntityType.WITHER_SKELETON,
            EntityType.WITHER,
            EntityType.ZOMBIFIED_PIGLIN,
            EntityType.ZOGLIN,
            EntityType.PHANTOM,
            EntityType.SKELETON_HORSE,
            EntityType.ZOMBIE_HORSE
    );

    private static NamespacedKey keyHasteMining;
    private static NamespacedKey keyFatigueMining;
    private static NamespacedKey keyLuckAttr;
    private static NamespacedKey keyUnluckAttr;

    // ==========================================
    // TRẠNG THÁI NỘI BỘ & MODIFIERS
    // ==========================================
    public static final class ActiveCustomEffect {
        public final CustomEffectType type;
        public final int amplifier;
        public final long expireAtMs; // Long.MAX_VALUE = vô hạn (duration == -1)
        public final UUID casterUuid;

        public ActiveCustomEffect(CustomEffectType type, int amplifier, long expireAtMs, UUID casterUuid) {
            this.type = type;
            this.amplifier = Math.max(0, amplifier);
            this.expireAtMs = expireAtMs;
            this.casterUuid = casterUuid;
        }

        public int tier() {
            return amplifier + 1;
        }

        public boolean isInfinite() {
            return expireAtMs == Long.MAX_VALUE;
        }

        public boolean isExpired(long nowMs) {
            return !isInfinite() && nowMs >= expireAtMs;
        }

        public int remainingTicks(long nowMs) {
            if (isInfinite()) return -1;
            long remMs = expireAtMs - nowMs;
            return remMs <= 0L ? 0 : (int) Math.min(Integer.MAX_VALUE, (remMs + 49L) / 50L);
        }
    }

    private static final Map<UUID, Map<CustomEffectType, ActiveCustomEffect>> ACTIVE_CUSTOM_EFFECTS = new ConcurrentHashMap<>();
    private static final CustomEffectHandler LISTENER = new CustomEffectHandler();
    private static BukkitTask tickTask;
    private static long tickCounter = 0L;
    private static boolean initialized = false;
    private static volatile Boolean mythicAvailable;

    private static final CombatManager.ICombatModifier COMBAT_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity victim) {
            if (attacker == null) return 0.0;
            UUID id = attacker.getUniqueId();
            double mod = 0.0;

            ActiveCustomEffect weak = getActiveEffect(id, CustomEffectType.WEAKNESS);
            if (weak != null) {
                mod -= scaledTier(weak.tier(), WEAKNESS_PER_TIER, WEAKNESS_CAP);
            }
            ActiveCustomEffect str = getActiveEffect(id, CustomEffectType.STRENGTH);
            if (str != null) {
                mod += scaledTier(str.tier(), STRENGTH_PER_TIER, STRENGTH_CAP);
            }
            ActiveCustomEffect blind = getActiveEffect(id, CustomEffectType.BLINDNESS);
            if (blind != null) {
                mod -= scaledAmp(blind.amplifier, BLIND_DMG_BASE, BLIND_DMG_PER_AMP, BLIND_DMG_CAP);
            }
            return mod;
        }

        @Override
        public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
            if (victim == null) return 0.0;
            ActiveCustomEffect res = getActiveEffect(victim.getUniqueId(), CustomEffectType.RESISTANCE);
            return (res != null) ? scaledTier(res.tier(), RESISTANCE_PER_TIER, RESISTANCE_CAP) : 0.0;
        }

        @Override
        public double getTargetArmorReductionPercentage(LivingEntity target) {
            // Player đã được giảm trực tiếp qua STAT_MODIFIER (tránh trừ kép ở PvP/Pet)
            if (target == null || target instanceof Player) return 0.0;
            ActiveCustomEffect oozing = getActiveEffect(target.getUniqueId(), CustomEffectType.OOZING);
            return (oozing != null) ? getOozingArmorReduction(oozing) : 0.0;
        }
    };

    private static final CombatManager.IStatModifier STAT_MODIFIER = (player, stats) -> {
        if (player == null || stats == null) return;
        UUID id = player.getUniqueId();

        ActiveCustomEffect weaving = getActiveEffect(id, CustomEffectType.WEAVING);
        ActiveCustomEffect darkness = getActiveEffect(id, CustomEffectType.DARKNESS);
        ActiveCustomEffect nausea = getActiveEffect(id, CustomEffectType.NAUSEA);
        ActiveCustomEffect regen = getActiveEffect(id, CustomEffectType.REGENERATION);
        ActiveCustomEffect oozing = getActiveEffect(id, CustomEffectType.OOZING);
        ActiveCustomEffect luck = getActiveEffect(id, CustomEffectType.LUCK);
        ActiveCustomEffect unluck = getActiveEffect(id, CustomEffectType.UNLUCK);
        ActiveCustomEffect blind = getActiveEffect(id, CustomEffectType.BLINDNESS);
        ActiveCustomEffect haste = getActiveEffect(id, CustomEffectType.HASTE);
        ActiveCustomEffect fatigue = getActiveEffect(id, CustomEffectType.MINING_FATIGUE);

        // 1. Tỉ lệ né tránh (WEAVING, DARKNESS, NAUSEA)
        double dodgeDelta = 0.0;
        if (weaving != null) dodgeDelta -= scaledTier(weaving.tier(), WEAVING_DODGE_PER_TIER, WEAVING_DODGE_CAP);
        if (darkness != null) dodgeDelta -= scaledTier(darkness.tier(), DARK_DODGE_PER_TIER, DARK_DODGE_CAP);
        if (nausea != null) dodgeDelta -= scaledTier(nausea.tier(), NAUSEA_DODGE_PER_TIER, NAUSEA_DODGE_CAP);
        if (dodgeDelta != 0.0) addStatDelta(stats, StatusEffectManager.STAT_DODGE, dodgeDelta);

        // 2. Tỉ lệ hồi phục (REGENERATION)
        if (regen != null) {
            addStatDelta(stats, StatusEffectManager.STAT_REGEN, REGEN_STAT_PER_TIER * regen.tier());
        }

        // 3. Giáp (OOZING)
        if (oozing != null) {
            double curArmor = stats.getOrDefault(StatusEffectManager.STAT_ARMOR, 0.0);
            if (Double.isFinite(curArmor) && curArmor > 0.0) {
                stats.put(StatusEffectManager.STAT_ARMOR, curArmor * (1.0 - getOozingArmorReduction(oozing)));
            }
        }

        // 4. Tỉ lệ chí mạng (LUCK, UNLUCK, BLINDNESS, DARKNESS, NAUSEA)
        double critDelta = 0.0;
        if (luck != null) critDelta += scaledTier(luck.tier(), LUCK_CRIT_PER_TIER, LUCK_CRIT_CAP);
        if (unluck != null) critDelta -= scaledTier(unluck.tier(), UNLUCK_CRIT_PER_TIER, UNLUCK_CRIT_CAP);
        if (blind != null) critDelta -= scaledAmp(blind.amplifier, BLIND_CRIT_BASE, BLIND_CRIT_PER_AMP, BLIND_CRIT_CAP);
        if (darkness != null) critDelta -= scaledTier(darkness.tier(), DARK_CRIT_PER_TIER, DARK_CRIT_CAP);
        if (nausea != null) critDelta -= scaledTier(nausea.tier(), NAUSEA_CRIT_PER_TIER, NAUSEA_CRIT_CAP);
        if (critDelta != 0.0) addStatDelta(stats, StatusEffectManager.STAT_CRIT_RATE, critDelta);

        // 5. Tỉ lệ rớt đồ (LUCK, UNLUCK)
        double treasureDelta = 0.0;
        if (luck != null) treasureDelta += scaledTier(luck.tier(), LUCK_TREASURE_PER_TIER, LUCK_TREASURE_CAP);
        if (unluck != null) treasureDelta -= scaledTier(unluck.tier(), UNLUCK_TREASURE_PER_TIER, UNLUCK_TREASURE_CAP);
        if (treasureDelta != 0.0) addStatDelta(stats, StatusEffectManager.STAT_TREASURE_HUNTER, treasureDelta);

        // 6. Tốc độ đánh (HASTE, MINING_FATIGUE)
        double atkSpdDelta = 0.0;
        if (haste != null) atkSpdDelta += scaledTier(haste.tier(), HASTE_ATK_SPD_PER_TIER, HASTE_ATK_SPD_CAP);
        if (fatigue != null) {
            double fatiguePenalty = scaledTier(fatigue.tier(), fatigueAtkSpdPerTier, FATIGUE_ATK_SPD_CAP);
            // [Hook Phase 1]: P074 Phá Mệt Mỏi (Dân Thường) giảm fatiguePenalty tại đây
            atkSpdDelta -= fatiguePenalty;
        }
        if (atkSpdDelta != 0.0) addStatDelta(stats, StatusEffectManager.STAT_ATTACK_SPEED, atkSpdDelta);
    };

    private CustomEffectHandler() {}

    // ==========================================
    // VÒNG ĐỜI (GỌI TỪ StatusEffectManager)
    // ==========================================
    public static void init(RPGCore core) {
        if (core == null) return;
        keyHasteMining = new NamespacedKey(core, "effect_haste_mining");
        keyFatigueMining = new NamespacedKey(core, "effect_fatigue_mining");
        keyLuckAttr = new NamespacedKey(core, "effect_luck");
        keyUnluckAttr = new NamespacedKey(core, "effect_unluck");
        fatigueAtkSpdPerTier = (core.getConfig() != null)
                ? Math.max(0.0, core.getConfig().getDouble("attack-speed.mining-fatigue-penalty-per-level", 10.0))
                : 10.0;

        if (!initialized) {
            Bukkit.getPluginManager().registerEvents(LISTENER, core);
            CombatManager.registerCombatModifier(COMBAT_MODIFIER);
            CombatManager.registerStatModifier(STAT_MODIFIER);
            StatusEffectPacketHook.init(core);
            initialized = true;
        }
        if (tickTask != null) {
            tickTask.cancel();
        }
        tickCounter = 0L;
        tickTask = Bukkit.getScheduler().runTaskTimer(core, CustomEffectHandler::tickAll, 20L, 20L);
    }

    public static void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        CombatManager.combatModifiers.remove(COMBAT_MODIFIER);
        CombatManager.statModifiers.remove(STAT_MODIFIER);
        for (Player p : Bukkit.getOnlinePlayers()) {
            clearAllOnMilk(p);
        }
        ACTIVE_CUSTOM_EFFECTS.clear();
        StatusEffectPacketHook.shutdown();
        if (initialized) {
            HandlerList.unregisterAll(LISTENER);
            initialized = false;
        }
        mythicAvailable = null;
    }

    public static boolean shouldKeepVanillaForEntity(CustomEffectType type, LivingEntity target) {
        if (type == null || target == null) return true;
        if (target instanceof Player) return false;
        return switch (type) {
            case SPEED, HASTE, MINING_FATIGUE, LUCK, UNLUCK, HEALTH_BOOST -> true;
            default -> false;
        };
    }

    // ==========================================
    // API TRA CỨU & QUẢN LÝ
    // ==========================================
    public static boolean hasEffect(LivingEntity entity, CustomEffectType type) {
        return entity != null && getActiveEffect(entity.getUniqueId(), type) != null;
    }

    public static boolean hasAnyEffect(LivingEntity entity) {
        if (entity == null) return false;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(entity.getUniqueId());
        if (map == null || map.isEmpty()) return false;
        long now = System.currentTimeMillis();
        for (ActiveCustomEffect eff : map.values()) {
            if (!eff.isExpired(now)) return true;
        }
        return false;
    }

    public static ActiveCustomEffect getActiveEffect(UUID uuid, CustomEffectType type) {
        if (uuid == null || type == null) return null;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null || map.isEmpty()) return null;
        ActiveCustomEffect eff = map.get(type);
        return (eff == null || eff.isExpired(System.currentTimeMillis())) ? null : eff;
    }

    public static double getHealthBoostFlatBonus(LivingEntity target) {
        if (!(target instanceof Player)) return 0.0;
        ActiveCustomEffect eff = getActiveEffect(target.getUniqueId(), CustomEffectType.HEALTH_BOOST);
        return (eff != null) ? scaledTier(eff.tier(), HEALTH_BOOST_FLAT_PER_TIER, HEALTH_BOOST_FLAT_CAP) : 0.0;
    }

    public static double getHealthBoostPercentBonus(LivingEntity target) {
        if (!(target instanceof Player)) return 0.0;
        ActiveCustomEffect eff = getActiveEffect(target.getUniqueId(), CustomEffectType.HEALTH_BOOST);
        return (eff != null) ? scaledTier(eff.tier(), HEALTH_BOOST_PCT_PER_TIER, HEALTH_BOOST_PCT_CAP) : 0.0;
    }

    public static int countDebuffs(LivingEntity entity) {
        if (entity == null) return 0;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(entity.getUniqueId());
        if (map == null || map.isEmpty()) return 0;
        long now = System.currentTimeMillis();
        int count = 0;
        for (ActiveCustomEffect eff : map.values()) {
            if (!eff.isExpired(now) && !eff.type.isBuff()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Áp dụng hiệu ứng custom.
     * @param applyResistance true khi đi từ EntityPotionEffectEvent; false nếu caller đã giảm kháng 1 lần (chống giảm kép).
     */
    public static boolean applyCustomEffect(LivingEntity target, CustomEffectType type,
                                            int durationTicks, int amplifier,
                                            LivingEntity caster, boolean applyResistance) {
        if (target == null || !target.isValid() || target.isDead() || type == null) return false;
        if (shouldKeepVanillaForEntity(type, target)) return false;

        int safeAmp = Math.max(0, amplifier);
        if (type.isInstant()) {
            return switch (type) {
                case INSTANT_HEALTH -> applyInstantHealth(target, safeAmp, caster);
                case INSTANT_DAMAGE -> applyInstantDamage(target, safeAmp, caster);
                default -> false;
            };
        }

        boolean infinite = (durationTicks == -1);
        if (!infinite && durationTicks <= 0) return false;

        if (type == CustomEffectType.POISON || type == CustomEffectType.WITHER) {
            safeAmp = Math.clamp(safeAmp, 0, MAX_DOT_AMP);
        }

        int finalTicks = durationTicks;
        if (!infinite && applyResistance && !type.isBuff()) {
            double resistPct = StatusEffectManager.getEffectResistance(target, type.getVanillaType());
            if (Double.isFinite(resistPct) && resistPct > 0.0) {
                if (resistPct >= 100.0) {
                    if (target instanceof Player p) {
                        p.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng §e" + type.getDisplayName() + "§f!");
                    }
                    return false;
                }
                double keep = Math.max(0.0, 1.0 - (resistPct / 100.0));
                finalTicks = (int) Math.round(durationTicks * keep);
                if (finalTicks <= 0) return false;
            }
        }

        long now = System.currentTimeMillis();
        long expireAt = infinite ? Long.MAX_VALUE : (now + (finalTicks * 50L));
        UUID casterUuid = (caster != null) ? caster.getUniqueId() : null;

        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.computeIfAbsent(
                target.getUniqueId(), k -> new ConcurrentHashMap<>()
        );
        ActiveCustomEffect prev = map.get(type);
        if (prev != null && !prev.isExpired(now)) {
            if (safeAmp < prev.amplifier) {
                return false;
            }
            if (safeAmp == prev.amplifier) {
                long mergedExpire = (prev.isInfinite() || infinite) ? Long.MAX_VALUE : Math.max(prev.expireAtMs, expireAt);
                UUID mergedCaster = (casterUuid != null) ? casterUuid : prev.casterUuid;
                ActiveCustomEffect merged = new ActiveCustomEffect(type, safeAmp, mergedExpire, mergedCaster);
                map.put(type, merged);
                applyImmediateSideEffects(target, type, safeAmp, merged.remainingTicks(now), resolveLiving(mergedCaster));
                return true;
            }
        }

        map.put(type, new ActiveCustomEffect(type, safeAmp, expireAt, casterUuid));
        applyImmediateSideEffects(target, type, safeAmp, infinite ? -1 : finalTicks, caster);
        return true;
    }

    public static void removeEffect(LivingEntity target, CustomEffectType type) {
        if (target == null || type == null) return;
        UUID uuid = target.getUniqueId();
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null) return;

        ActiveCustomEffect removed = map.remove(type);
        if (map.isEmpty()) ACTIVE_CUSTOM_EFFECTS.remove(uuid, map);
        if (removed != null) {
            clearSideEffects(target, type);
        }
    }

    /** Chỉ thanh tẩy DEBUFF (giữ lại buff). */
    public static int cleanseNegativeEffects(LivingEntity target) {
        if (target == null) return 0;
        UUID uuid = target.getUniqueId();
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null || map.isEmpty()) return 0;

        long now = System.currentTimeMillis();
        int removedCount = 0;
        for (CustomEffectType type : new ArrayList<>(map.keySet())) {
            if (type.isBuff()) continue;
            ActiveCustomEffect removed = map.remove(type);
            if (removed != null) {
                clearSideEffects(target, type);
                if (!removed.isExpired(now)) {
                    removedCount++;
                }
            }
        }
        if (map.isEmpty()) ACTIVE_CUSTOM_EFFECTS.remove(uuid, map);
        return removedCount;
    }

    /** Gọi khi uống sữa (MILK_BUCKET / Cause.MILK), quit, hoặc shutdown: xóa sạch buff, debuff và transient attr. */
    public static void clearAllOnMilk(LivingEntity target) {
        if (target == null) return;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
        if (map != null) {
            for (CustomEffectType type : new ArrayList<>(map.keySet())) {
                clearSideEffects(target, type);
            }
        }
        if (target instanceof Player p) {
            clearAllTransientAttrs(p);
            StatusEffectManager.clearSpeed(p, SPEED_SOURCE_KEY);
            StatusEffectPacketHook.removeEffect(p, PotionEffectType.SPEED);
        }
    }

    public static void cleanupPlayer(LivingEntity target) {
        clearAllOnMilk(target);
    }

    public static Map<CustomEffectType, ActiveCustomEffect> getSnapshot(UUID uuid) {
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null || map.isEmpty()) return Map.of();

        long now = System.currentTimeMillis();
        EnumMap<CustomEffectType, ActiveCustomEffect> copy = new EnumMap<>(CustomEffectType.class);
        for (var entry : map.entrySet()) {
            if (!entry.getValue().isExpired(now)) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy;
    }

    public static boolean isBuffType(CustomEffectType type) {
        return type != null && type.isBuff();
    }

    public static CustomEffectType fromPotionType(PotionEffectType type) {
        return CustomEffectType.fromVanilla(type);
    }

    public static PotionEffectType toPotionType(CustomEffectType type) {
        return (type == null) ? null : type.getVanillaType();
    }

    // ==========================================
    // LISTENER: CHẶN VANILLA, NỔ INFESTED, DỌN KHI CHẾT
    // ==========================================
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotionEffect(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof LivingEntity target)) return;
        if (MovementEffectHandler.isVanillaBypassActive(target.getUniqueId())) return;

        EntityPotionEffectEvent.Action action = event.getAction();
        if (event.getCause() == EntityPotionEffectEvent.Cause.MILK) {
            if (action == EntityPotionEffectEvent.Action.CLEARED
                    || action == EntityPotionEffectEvent.Action.REMOVED) {
                clearAllOnMilk(target);
            }
            return;
        }

        if (action != EntityPotionEffectEvent.Action.ADDED
                && action != EntityPotionEffectEvent.Action.CHANGED) {
            return;
        }

        PotionEffect newEff = event.getNewEffect();
        if (newEff == null) return;
        CustomEffectType customType = CustomEffectType.fromVanilla(newEff.getType());
        if (customType == null || shouldKeepVanillaForEntity(customType, target)) return;

        event.setCancelled(true);
        applyCustomEffect(target, customType, newEff.getDuration(), newEff.getAmplifier(), resolveEventCaster(target), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.remove(dead.getUniqueId());

        if (dead instanceof Player p) {
            if (map != null && !map.isEmpty()) {
                for (CustomEffectType type : new ArrayList<>(map.keySet())) {
                    clearSideEffects(p, type);
                }
            }
            clearAllTransientAttrs(p);
        }

        if (map == null || map.isEmpty()) return;
        ActiveCustomEffect infested = map.get(CustomEffectType.INFESTED);
        if (infested != null && !infested.isExpired(System.currentTimeMillis())) {
            triggerInfestedExplosion(dead, infested);
        }
    }

    // ==========================================
    // VÒNG LẶP 1 GIÂY CHO DOT / XUNG GIÓ / HẾT HẠN
    // ==========================================
    private static void tickAll() {
        tickCounter++;
        long now = System.currentTimeMillis();
        boolean windPulseTick = (tickCounter % 2L == 0L);

        for (var entry : new ArrayList<>(ACTIVE_CUSTOM_EFFECTS.entrySet())) {
            UUID uuid = entry.getKey();
            Map<CustomEffectType, ActiveCustomEffect> map = entry.getValue();
            Entity ent = Bukkit.getEntity(uuid);
            if (!(ent instanceof LivingEntity target) || !target.isValid() || target.isDead() || map == null || map.isEmpty()) {
                ACTIVE_CUSTOM_EFFECTS.remove(uuid, map);
                continue;
            }

            for (ActiveCustomEffect eff : new ArrayList<>(map.values())) {
                if (eff.isExpired(now)) {
                    if (map.remove(eff.type, eff)) {
                        clearSideEffects(target, eff.type);
                    }
                    continue;
                }

                switch (eff.type) {
                    case INFESTED -> tickInfested(target, eff);
                    case POISON -> tickPoison(target, eff);
                    case WITHER -> tickWither(target, eff);
                    case REGENERATION -> {
                        if (!(target instanceof Player)) tickMobRegen(target, eff);
                    }
                    case WIND_CHARGED -> {
                        if (windPulseTick) tickWindCharged(target, eff);
                    }
                    default -> { /* Các hiệu ứng còn lại chạy qua hook/stat/attribute */ }
                }

                if (!target.isValid() || target.isDead()) {
                    ACTIVE_CUSTOM_EFFECTS.remove(uuid, map);
                    break;
                }
            }

            if (map.isEmpty()) {
                ACTIVE_CUSTOM_EFFECTS.remove(uuid, map);
            }
        }
    }

    private static void tickInfested(LivingEntity target, ActiveCustomEffect eff) {
        double dmg = computeInfestedDamage(target, eff, false);
        StatusEffectManager.applyTrueDamage(target, dmg, resolveLiving(eff.casterUuid), false);
    }

    private static void triggerInfestedExplosion(LivingEntity dead, ActiveCustomEffect eff) {
        Location center = dead.getLocation();
        if (center.getWorld() == null) return;
        double dmg = computeInfestedDamage(dead, eff, true);
        LivingEntity caster = resolveLiving(eff.casterUuid);
        Player filterOwner = resolveOwnerPlayer(caster);

        center.getWorld().spawnParticle(Particle.SPORE_BLOSSOM_AIR, center.clone().add(0, 0.8, 0), 20, 1.5, 1.0, 1.5, 0.05);
        center.getWorld().playSound(center, Sound.ENTITY_SILVERFISH_DEATH, 1.0f, 0.7f);

        for (Entity nearby : new ArrayList<>(center.getWorld().getNearbyEntities(center, INFESTED_EXPLODE_RADIUS_XZ, INFESTED_EXPLODE_RADIUS_Y, INFESTED_EXPLODE_RADIUS_XZ))) {
            if (!(nearby instanceof LivingEntity victim) || victim.equals(dead) || !victim.isValid() || victim.isDead()) continue;
            if (filterOwner != null && !CombatManager.canTarget(filterOwner, victim)) continue;
            StatusEffectManager.applyTrueDamage(victim, dmg, caster, false);
        }
    }

    private static void tickPoison(LivingEntity target, ActiveCustomEffect eff) {
        if (target instanceof Player p && p.hasMetadata(META_DEATH_SAVE_IFRAME)) return;

        double curHp = target.getHealth();
        double maxAllowed = Math.max(0.0, curHp - 1.0);
        if (maxAllowed <= 0.0) return;

        double dmg = Math.min(computeDotDamage(target, eff, true), maxAllowed);
        if (!Double.isFinite(dmg) || dmg <= 0.0) return;

        if (target instanceof Player p) {
            markPlayerCombat(p);
            double remaining = absorbWithVirtualShield(p, dmg);
            if (remaining > 0.0) {
                double nextHp = Math.max(1.0, curHp - remaining);
                if (nextHp < curHp) {
                    p.setHealth(nextHp);
                    p.playHurtAnimation(0.0f);
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.55f, 1.15f);
                }
            }
        } else {
            double nextHp = Math.max(1.0, curHp - dmg);
            if (nextHp < curHp) {
                target.setHealth(nextHp);
                target.playHurtAnimation(0.0f);
            }
        }
    }

    private static void tickWither(LivingEntity target, ActiveCustomEffect eff) {
        double dmg = computeDotDamage(target, eff, false);
        if (!Double.isFinite(dmg) || dmg <= 0.0) return;
        if (target instanceof Player p) markPlayerCombat(p);
        StatusEffectManager.applyTrueDamage(target, dmg, resolveLiving(eff.casterUuid), false);
    }

    private static void tickMobRegen(LivingEntity mob, ActiveCustomEffect eff) {
        if (StatusEffectManager.isHealingBlocked(mob)) return;
        double maxHp = getMaxHp(mob);
        double curHp = mob.getHealth();
        if (curHp >= maxHp) return;
        double heal = Math.max(1.0, scaledTier(eff.tier(), maxHp * MOB_REGEN_PCT_PER_TIER, MOB_REGEN_CAP_PER_TIER * eff.tier()));
        mob.setHealth(Math.min(maxHp, curHp + heal));
    }

    private static void tickWindCharged(LivingEntity centerEntity, ActiveCustomEffect eff) {
        Location center = centerEntity.getLocation();
        if (center.getWorld() == null) return;

        boolean pushOut = ((tickCounter / 2L) % 2L == 0L);
        double strength = scaledAmp(eff.amplifier, WIND_STRENGTH_BASE, WIND_STRENGTH_PER_AMP, WIND_STRENGTH_CAP);
        LivingEntity caster = resolveLiving(eff.casterUuid);
        Player filterOwner = resolveOwnerPlayer(caster);

        center.getWorld().spawnParticle(Particle.GUST, center.clone().add(0, 1.0, 0), 4, 0.6, 0.4, 0.6, 0.05);
        center.getWorld().playSound(center, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.6f, pushOut ? 1.2f : 0.8f);

        for (Entity nearby : new ArrayList<>(center.getWorld().getNearbyEntities(center, WIND_RADIUS_XZ, WIND_RADIUS_Y, WIND_RADIUS_XZ))) {
            if (!(nearby instanceof LivingEntity victim) || victim.equals(centerEntity) || !victim.isValid() || victim.isDead()) {
                continue;
            }
            if (filterOwner != null && !CombatManager.canTarget(filterOwner, victim)) continue;

            Vector dir = victim.getLocation().toVector().subtract(center.toVector());
            if (!pushOut) dir.multiply(-1.0);
            dir.setY(WIND_PUSH_Y);
            if (dir.lengthSquared() < 1e-4) continue;
            dir.normalize().multiply(strength);

            Vector resisted = StatusEffectManager.calculateResistedVelocity(victim, dir);
            if (resisted != null && resisted.lengthSquared() > 1e-5) {
                victim.setVelocity(victim.getVelocity().add(resisted));
            }
        }
    }

    // ==========================================
    // INSTANT EFFECTS & CÔNG THỨC SÁT THƯƠNG / HỒI PHỤC
    // ==========================================
    private static boolean applyInstantHealth(LivingEntity target, int amp, LivingEntity caster) {
        if (isUndead(target)) {
            double dmg = computeInstantDamage(target, amp);
            if (!Double.isFinite(dmg) || dmg <= 0.0) return false;
            StatusEffectManager.applyTrueDamage(target, dmg, caster, false);
            return true;
        }
        return healEntity(target, amp, true, true);
    }

    private static boolean applyInstantDamage(LivingEntity target, int amp, LivingEntity caster) {
        if (isUndead(target)) {
            return healEntity(target, amp, false, false);
        }
        double dmg = computeInstantDamage(target, amp);
        if (!Double.isFinite(dmg) || dmg <= 0.0) return false;
        if (target instanceof Player p) markPlayerCombat(p);
        StatusEffectManager.applyTrueDamage(target, dmg, caster, false);
        return true;
    }

    private static boolean healEntity(LivingEntity target, int amp, boolean spawnHeart, boolean notifyBlocked) {
        if (StatusEffectManager.isHealingBlocked(target)) {
            if (notifyBlocked && target instanceof Player p) {
                p.sendMessage("§c[Vết Thương Sâu] §fBạn không thể hồi máu tức thì lúc này!");
            }
            return false;
        }
        double maxHp = getMaxHp(target);
        double curHp = target.getHealth();
        if (curHp >= maxHp) return false;
        target.setHealth(Math.min(maxHp, curHp + computeInstantHeal(maxHp, amp)));
        if (spawnHeart) {
            target.getWorld().spawnParticle(Particle.HEART, target.getLocation().add(0, 1.5, 0), 4, 0.4, 0.3, 0.4, 0.0);
        }
        return true;
    }

    private static double computeInfestedDamage(LivingEntity target, ActiveCustomEffect eff, boolean isExplosion) {
        double maxHp = getMaxHp(target);
        double minDmg = isExplosion ? INFESTED_EXPLODE_MIN : INFESTED_DOT_MIN;
        double capPerTier = isExplosion ? INFESTED_EXPLODE_CAP_PER_TIER : INFESTED_DOT_CAP_PER_TIER;
        double pctRate = isExplosion
                ? (INFESTED_EXPLODE_PCT_BASE + INFESTED_EXPLODE_PCT_PER_AMP * eff.amplifier)
                : (INFESTED_DOT_PCT_BASE + INFESTED_DOT_PCT_PER_AMP * eff.amplifier);
        return Math.max(minDmg, Math.min(capPerTier * eff.tier(), maxHp * pctRate));
    }

    private static double computeInstantHeal(double maxHp, int amp) {
        int safeAmp = Math.max(0, amp);
        double flat = INSTANT_FLAT_BASE * Math.pow(2.0, Math.min(safeAmp, INSTANT_MAX_EXP));
        double pctRate = scaledAmp(safeAmp, INSTANT_HEAL_PCT_BASE, INSTANT_HEAL_PCT_PER_AMP, INSTANT_HEAL_PCT_CAP);
        return Math.max(4.0, flat + (maxHp * pctRate));
    }

    private static double computeInstantDamage(LivingEntity target, int amp) {
        int safeAmp = Math.max(0, amp);
        int tier = safeAmp + 1;
        double flat = INSTANT_FLAT_BASE * Math.pow(2.0, Math.min(safeAmp, INSTANT_MAX_EXP));
        double pctRate = scaledAmp(safeAmp, INSTANT_DMG_PCT_BASE, INSTANT_DMG_PCT_PER_AMP, INSTANT_DMG_PCT_CAP);
        double pctDmg = capBossPctDamage(target, getMaxHp(target) * pctRate, INSTANT_DMG_BOSS_CAP_PER_TIER, tier);
        return flat + pctDmg;
    }

    private static double computeDotDamage(LivingEntity target, ActiveCustomEffect eff, boolean isPoison) {
        int safeAmp = Math.clamp(eff.amplifier, 0, MAX_DOT_AMP);
        int tier = safeAmp + 1;
        double flat = DOT_FLAT_BASE * Math.pow(2.0, Math.min(safeAmp, MAX_FLAT_EXPONENT));
        double pctRate = isPoison
                ? scaledAmp(safeAmp, POISON_PCT_BASE, POISON_PCT_PER_AMP, POISON_PCT_CAP)
                : scaledAmp(safeAmp, WITHER_PCT_BASE, WITHER_PCT_PER_AMP, WITHER_PCT_CAP);
        double capPerTier = isPoison ? POISON_BOSS_PCT_CAP_PER_TIER : WITHER_BOSS_PCT_CAP_PER_TIER;
        double pctDmg = capBossPctDamage(target, getMaxHp(target) * pctRate, capPerTier, tier);
        return flat + pctDmg;
    }

    // ==========================================
    // HIỆU ỨNG PHỤ, ATTRIBUTE & PACKET ĐỒNG BỘ
    // ==========================================
    private static void applyImmediateSideEffects(LivingEntity target, CustomEffectType type,
                                                  int amp, int durationTicks, LivingEntity caster) {
        int tier = amp + 1;
        switch (type) {
            case SPEED -> {
                if (target instanceof Player p) {
                    StatusEffectManager.applySpeed(
                            p,
                            StatusEffectManager.EffectSource.buff(SPEED_SOURCE_KEY, tier, caster),
                            durationTicks,
                            scaledTier(tier, SPEED_PER_TIER, SPEED_CAP)
                    );
                }
            }
            case OOZING -> StatusEffectManager.applySlow(
                    target,
                    StatusEffectManager.EffectSource.debuff(OOZING_SLOW_KEY, tier, caster),
                    durationTicks,
                    scaledAmp(amp, OOZING_SLOW_BASE, OOZING_SLOW_PER_AMP, OOZING_SLOW_CAP),
                    Math.min(OOZING_SLOW_MOB_AMP_CAP, amp),
                    false
            );
            case WEAVING -> StatusEffectManager.applySlow(
                    target,
                    StatusEffectManager.EffectSource.debuff(WEAVING_SLOW_KEY, tier, caster),
                    durationTicks,
                    scaledAmp(amp, WEAVING_SLOW_BASE, WEAVING_SLOW_PER_AMP, WEAVING_SLOW_CAP),
                    Math.min(WEAVING_SLOW_MOB_AMP_CAP, 1 + amp),
                    false
            );
            case HASTE -> {
                if (target instanceof Player p) {
                    setTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyHasteMining,
                            scaledTier(tier, HASTE_MINING_PER_TIER, HASTE_MINING_CAP),
                            AttributeModifier.Operation.ADD_SCALAR);
                    refreshPlayerAttackSpeed(p);
                }
            }
            case MINING_FATIGUE -> {
                if (target instanceof Player p) {
                    setTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyFatigueMining,
                            -scaledTier(tier, FATIGUE_MINING_PER_TIER, FATIGUE_MINING_CAP),
                            AttributeModifier.Operation.ADD_SCALAR);
                    refreshPlayerAttackSpeed(p);
                }
            }
            case LUCK -> {
                if (target instanceof Player p) {
                    setTransientAttr(p, Attribute.LUCK, keyLuckAttr,
                            Math.min(LUCK_VANILLA_CAP, tier),
                            AttributeModifier.Operation.ADD_NUMBER);
                }
            }
            case UNLUCK -> {
                if (target instanceof Player p) {
                    setTransientAttr(p, Attribute.LUCK, keyUnluckAttr,
                            -Math.min(UNLUCK_VANILLA_CAP, tier),
                            AttributeModifier.Operation.ADD_NUMBER);
                }
            }
            case HEALTH_BOOST -> {
                if (target instanceof Player p) refreshPlayerMaxHealth(p);
            }
            default -> { }
        }
        syncEffectPacket(target, type, amp, durationTicks);
    }

    private static void clearSideEffects(LivingEntity target, CustomEffectType type) {
        switch (type) {
            case SPEED -> {
                if (target instanceof Player p) StatusEffectManager.clearSpeed(p, SPEED_SOURCE_KEY);
            }
            case OOZING -> StatusEffectManager.clearSlow(target, OOZING_SLOW_KEY);
            case WEAVING -> StatusEffectManager.clearSlow(target, WEAVING_SLOW_KEY);
            case HASTE -> {
                if (target instanceof Player p) {
                    clearTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyHasteMining);
                    refreshPlayerAttackSpeed(p);
                }
            }
            case MINING_FATIGUE -> {
                if (target instanceof Player p) {
                    clearTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyFatigueMining);
                    refreshPlayerAttackSpeed(p);
                }
            }
            case LUCK -> {
                if (target instanceof Player p) clearTransientAttr(p, Attribute.LUCK, keyLuckAttr);
            }
            case UNLUCK -> {
                if (target instanceof Player p) clearTransientAttr(p, Attribute.LUCK, keyUnluckAttr);
            }
            case HEALTH_BOOST -> {
                if (target instanceof Player p) refreshPlayerMaxHealth(p);
            }
            default -> { }
        }
        removeEffectPacket(target, type);
    }

    // Bỏ qua packet với instant effect và HASTE/MINING_FATIGUE (tránh client nhân đôi tốc đào với BLOCK_BREAK_SPEED)
    private static boolean shouldSyncPacket(CustomEffectType type) {
        return !type.isInstant() && type != CustomEffectType.HASTE && type != CustomEffectType.MINING_FATIGUE;
    }

    private static void syncEffectPacket(LivingEntity target, CustomEffectType type, int amp, int durationTicks) {
        if (!(target instanceof Player p) || !shouldSyncPacket(type)) return;
        PotionEffectType pt = type.getVanillaType();
        if (pt != null) {
            StatusEffectPacketHook.sendEffect(p, pt, amp, durationTicks, false, true);
        }
    }

    private static void removeEffectPacket(LivingEntity target, CustomEffectType type) {
        if (!(target instanceof Player p) || !shouldSyncPacket(type)) return;
        PotionEffectType pt = type.getVanillaType();
        if (pt != null) {
            StatusEffectPacketHook.removeEffect(p, pt);
        }
    }

    private static void clearAllTransientAttrs(Player p) {
        if (p == null) return;
        clearTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyHasteMining);
        clearTransientAttr(p, Attribute.BLOCK_BREAK_SPEED, keyFatigueMining);
        clearTransientAttr(p, Attribute.LUCK, keyLuckAttr);
        clearTransientAttr(p, Attribute.LUCK, keyUnluckAttr);
    }

    private static void setTransientAttr(LivingEntity target, Attribute attribute, NamespacedKey key,
                                         double amount, AttributeModifier.Operation operation) {
        if (target == null || attribute == null || key == null) return;
        AttributeInstance inst = target.getAttribute(attribute);
        if (inst == null) return;
        removeModifierByKey(inst, key);
        if (Double.isFinite(amount) && Math.abs(amount) > 1e-6) {
            inst.addTransientModifier(new AttributeModifier(key, amount, operation));
        }
    }

    private static void clearTransientAttr(LivingEntity target, Attribute attribute, NamespacedKey key) {
        if (target == null || attribute == null || key == null) return;
        AttributeInstance inst = target.getAttribute(attribute);
        if (inst != null) removeModifierByKey(inst, key);
    }

    private static void removeModifierByKey(AttributeInstance inst, NamespacedKey key) {
        for (AttributeModifier mod : new ArrayList<>(inst.getModifiers())) {
            if (key.equals(mod.getKey())) {
                inst.removeModifier(mod);
            }
        }
    }

    private static void refreshPlayerMaxHealth(Player p) {
        RPGPlayer rpg = getRpgPlayer(p);
        if (rpg != null) rpg.updateMaxStats();
        if (!p.isDead() && p.isValid()) {
            double maxHp = getMaxHp(p);
            if (p.getHealth() > maxHp) p.setHealth(maxHp);
        }
    }

    private static void refreshPlayerAttackSpeed(Player p) {
        if (p == null || !p.isOnline()) return;
        RPGPlayer rpg = getRpgPlayer(p);
        if (rpg != null) rpg.updateAttackSpeed();
    }

    private static void markPlayerCombat(Player p) {
        RPGPlayer rpg = getRpgPlayer(p);
        if (rpg != null) rpg.setInCombat();
    }

    private static RPGPlayer getRpgPlayer(Player p) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || core.getPlayerManager() == null) return null;
        return core.getPlayerManager().getRPGPlayer(p.getUniqueId());
    }

    // ==========================================
    // HELPER NỘI BỘ
    // ==========================================
    private static double scaledTier(int tier, double perTier, double cap) {
        return Math.min(cap, perTier * tier);
    }

    private static double scaledAmp(int amp, double base, double perAmp, double cap) {
        return Math.min(cap, base + (perAmp * amp));
    }

    private static double getOozingArmorReduction(ActiveCustomEffect oozing) {
        return scaledTier(oozing.tier(), OOZING_ARMOR_PER_TIER, OOZING_ARMOR_CAP);
    }

    private static double capBossPctDamage(LivingEntity target, double pctDmg, double capPerTier, int tier) {
        return isBossEntity(target) ? Math.min(pctDmg, capPerTier * tier) : pctDmg;
    }

    private static void addStatDelta(Map<String, Double> stats, String key, double delta) {
        double cur = stats.getOrDefault(key, 0.0);
        if (Double.isFinite(cur) && Double.isFinite(delta)) {
            stats.put(key, cur + delta);
        }
    }

    private static double absorbWithVirtualShield(Player victim, double damage) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || !victim.hasMetadata(META_ABSORPTION_SHIELD)) return damage;
        List<MetadataValue> meta = victim.getMetadata(META_ABSORPTION_SHIELD);
        if (meta.isEmpty()) return damage;

        double currentShield = meta.getFirst().asDouble();
        if (!Double.isFinite(currentShield) || currentShield <= 0.0) {
            victim.removeMetadata(META_ABSORPTION_SHIELD, core);
            CombatManager.syncLightShieldAfterReduction(victim, 0.0, 0.0);
            return damage;
        }

        double absorbed = Math.min(currentShield, damage);
        double remainingShield = currentShield - absorbed;
        if (remainingShield > 0.0) {
            victim.setMetadata(META_ABSORPTION_SHIELD, new FixedMetadataValue(core, remainingShield));
            CombatManager.syncLightShieldAfterReduction(victim, absorbed, remainingShield);
        } else {
            victim.removeMetadata(META_ABSORPTION_SHIELD, core);
            CombatManager.syncLightShieldAfterReduction(victim, absorbed, 0.0);
            victim.setAbsorptionAmount(0.0);
            victim.removePotionEffect(PotionEffectType.ABSORPTION);
            victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 1.2f);
        }
        return damage - absorbed;
    }

    private static double getMaxHp(LivingEntity entity) {
        AttributeInstance attr = entity.getAttribute(Attribute.MAX_HEALTH);
        return (attr != null && Double.isFinite(attr.getValue())) ? Math.max(1.0, attr.getValue()) : 20.0;
    }

    private static boolean isUndead(LivingEntity entity) {
        return entity != null && UNDEAD_TYPES.contains(entity.getType());
    }

    private static boolean isBossEntity(LivingEntity target) {
        if (target.hasMetadata(META_IS_BOSS)) return true;
        Boolean available = mythicAvailable;
        if (Boolean.FALSE.equals(available)) return false;
        try {
            boolean active = io.lumine.mythic.bukkit.MythicBukkit.inst()
                    .getMobManager()
                    .isActiveMob(target.getUniqueId());
            mythicAvailable = Boolean.TRUE;
            return active;
        } catch (NoClassDefFoundError err) {
            mythicAvailable = Boolean.FALSE;
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static LivingEntity resolveLiving(UUID uuid) {
        if (uuid == null) return null;
        Entity e = Bukkit.getEntity(uuid);
        return (e instanceof LivingEntity le && le.isValid()) ? le : null;
    }

    private static Player resolveOwnerPlayer(LivingEntity caster) {
        if (caster == null) return null;
        if (caster instanceof Player p) return p;
        if (!caster.hasMetadata(META_SUMMONER_PET)) return null;

        List<MetadataValue> meta = caster.getMetadata(META_SUMMONER_PET);
        if (meta.isEmpty()) return null;
        try {
            return Bukkit.getPlayer(UUID.fromString(meta.getFirst().asString()));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static LivingEntity resolveEventCaster(LivingEntity target) {
        if (target.getLastDamageCause() instanceof EntityDamageByEntityEvent ede) {
            if (ede.getDamager() instanceof LivingEntity le) return le;
            if (ede.getDamager() instanceof Projectile proj && proj.getShooter() instanceof LivingEntity le) {
                return le;
            }
        }
        return null;
    }
}