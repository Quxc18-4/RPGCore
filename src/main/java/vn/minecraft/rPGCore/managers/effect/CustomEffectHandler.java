package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CustomEffectHandler implements Listener {

    // ==========================================
    // THAM SỐ CÂN BẰNG ĐỢT 2 (DỄ CHỈNH KHI TEST)
    // ==========================================
    public static final String SPEED_SOURCE_KEY = "effect_speed";
    private static final String OOZING_SLOW_KEY = "effect:oozing";
    private static final String WEAVING_SLOW_KEY = "effect:weaving";

    private static final double RESISTANCE_PER_TIER = 0.05;
    private static final double RESISTANCE_CAP = 0.50;

    private static final double STRENGTH_PER_TIER = 0.10;
    private static final double STRENGTH_CAP = 0.80;

    private static final double SPEED_PER_TIER = 0.20;
    private static final double SPEED_CAP = 2.00; // +200% trước moveSpeedCap (400) của RPGClass

    private static final double REGEN_STAT_PER_TIER = 20.0; // +20% * tier vào "Tỉ lệ hồi phục"
    private static final double MOB_REGEN_PCT_PER_TIER = 0.015;
    private static final double MOB_REGEN_CAP_PER_TIER = 50.0;

    private static final int MAX_DOT_AMP = 10;
    private static final int MAX_FLAT_EXPONENT = 5; // Kẹp phần mũ 50 * 2^5 = 1600 để chống nổ số ở amp 10
    private static final double DOT_FLAT_BASE = 50.0;

    private static final double POISON_PCT_BASE = 0.015;
    private static final double POISON_PCT_PER_AMP = 0.005;
    private static final double POISON_PCT_CAP = 0.06;
    private static final double POISON_BOSS_PCT_CAP_PER_TIER = 250.0;

    private static final double WITHER_PCT_BASE = 0.02;
    private static final double WITHER_PCT_PER_AMP = 0.0075;
    private static final double WITHER_PCT_CAP = 0.08;
    private static final double WITHER_BOSS_PCT_CAP_PER_TIER = 300.0;

    // ==========================================
    // TRẠNG THÁI NỘI BỘ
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
    private static BukkitTask tickTask;
    private static long tickCounter = 0L;
    private static boolean initialized = false;
    private static final CustomEffectHandler LISTENER = new CustomEffectHandler();

    private static final CombatManager.ICombatModifier COMBAT_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity victim) {
            if (attacker == null) return 0.0;
            double mod = 0.0;
            ActiveCustomEffect weak = getActiveEffect(attacker.getUniqueId(), CustomEffectType.WEAKNESS);
            if (weak != null) {
                mod -= Math.min(0.80, 0.10 * weak.tier());
            }
            ActiveCustomEffect str = getActiveEffect(attacker.getUniqueId(), CustomEffectType.STRENGTH);
            if (str != null) {
                mod += Math.min(STRENGTH_CAP, STRENGTH_PER_TIER * str.tier());
            }
            return mod;
        }

        @Override
        public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
            if (victim == null) return 0.0;
            ActiveCustomEffect res = getActiveEffect(victim.getUniqueId(), CustomEffectType.RESISTANCE);
            if (res == null) return 0.0;
            return Math.min(RESISTANCE_CAP, RESISTANCE_PER_TIER * res.tier());
        }

        @Override
        public double getTargetArmorReductionPercentage(LivingEntity target) {
            if (target == null) return 0.0;
            ActiveCustomEffect oozing = getActiveEffect(target.getUniqueId(), CustomEffectType.OOZING);
            if (oozing == null) return 0.0;
            return Math.min(0.50, 0.10 * oozing.tier());
        }
    };

    private static final CombatManager.IStatModifier STAT_MODIFIER = (player, stats) -> {
        if (player == null || stats == null) return;
        UUID id = player.getUniqueId();

        ActiveCustomEffect weaving = getActiveEffect(id, CustomEffectType.WEAVING);
        if (weaving != null) {
            double curDodge = stats.getOrDefault("Tỉ lệ né tránh", 0.0);
            if (Double.isFinite(curDodge)) {
                stats.put("Tỉ lệ né tránh", curDodge - Math.min(50.0, 10.0 * weaving.tier()));
            }
        }

        ActiveCustomEffect regen = getActiveEffect(id, CustomEffectType.REGENERATION);
        if (regen != null) {
            double curRegen = stats.getOrDefault("Tỉ lệ hồi phục", 0.0);
            if (Double.isFinite(curRegen)) {
                stats.put("Tỉ lệ hồi phục", curRegen + (REGEN_STAT_PER_TIER * regen.tier()));
            }
        }
    };

    private CustomEffectHandler() {}

    // ==========================================
    // VÒNG ĐỜI (GỌI TỪ StatusEffectManager)
    // ==========================================
    public static void init(RPGCore core) {
        if (core == null) return;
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
        tickTask = new BukkitRunnable() {
            @Override
            public void run() {
                tickAll();
            }
        }.runTaskTimer(core, 20L, 20L);
    }

    public static void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        CombatManager.combatModifiers.remove(COMBAT_MODIFIER);
        CombatManager.statModifiers.remove(STAT_MODIFIER);
        for (Player p : Bukkit.getOnlinePlayers()) {
            sendClearPackets(p, ACTIVE_CUSTOM_EFFECTS.get(p.getUniqueId()));
        }
        ACTIVE_CUSTOM_EFFECTS.clear();
        StatusEffectPacketHook.shutdown();
        initialized = false;
    }

    // ==========================================
    // API TRA CỨU & QUẢN LÝ
    // ==========================================
    public static boolean hasEffect(LivingEntity entity, CustomEffectType type) {
        return entity != null && getActiveEffect(entity.getUniqueId(), type) != null;
    }

    public static ActiveCustomEffect getActiveEffect(UUID uuid, CustomEffectType type) {
        if (uuid == null || type == null) return null;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null || map.isEmpty()) return null;
        ActiveCustomEffect eff = map.get(type);
        if (eff == null) return null;
        if (eff.isExpired(System.currentTimeMillis())) {
            return null;
        }
        return eff;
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
     * @param applyResistance true khi đi từ EntityPotionEffectEvent; false nếu caller đã giảm kháng 1 lần rồi (chống giảm kép).
     */
    public static boolean applyCustomEffect(LivingEntity target, CustomEffectType type,
                                            int durationTicks, int amplifier,
                                            LivingEntity caster, boolean applyResistance) {
        if (target == null || !target.isValid() || target.isDead() || type == null) return false;
        if (type == CustomEffectType.SPEED && !(target instanceof Player)) return false;

        boolean infinite = (durationTicks == -1);
        if (!infinite && durationTicks <= 0) return false;

        int safeAmp = Math.max(0, amplifier);
        if (type == CustomEffectType.POISON || type == CustomEffectType.WITHER) {
            safeAmp = Math.min(safeAmp, MAX_DOT_AMP);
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
                map.put(type, new ActiveCustomEffect(type, safeAmp, mergedExpire, mergedCaster));
                int mergedTicks = (mergedExpire == Long.MAX_VALUE) ? -1 : (int) Math.min(Integer.MAX_VALUE, ((mergedExpire - now) + 49L) / 50L);
                applyImmediateSideEffects(target, type, safeAmp, mergedTicks, resolveLiving(mergedCaster));
                return true;
            }
        }

        map.put(type, new ActiveCustomEffect(type, safeAmp, expireAt, casterUuid));
        applyImmediateSideEffects(target, type, safeAmp, infinite ? -1 : finalTicks, caster);
        return true;
    }

    public static void removeEffect(LivingEntity target, CustomEffectType type) {
        if (target == null || type == null) return;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (map != null) {
            ActiveCustomEffect removed = map.remove(type);
            if (map.isEmpty()) ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
            if (removed != null) {
                clearSideEffects(target, type);
            }
        }
    }

    /** Chỉ thanh tẩy DEBUFF (giữ lại RESISTANCE, STRENGTH, SPEED, REGENERATION). */
    public static int cleanseNegativeEffects(LivingEntity target) {
        if (target == null) return 0;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (map == null || map.isEmpty()) return 0;
        int removedCount = 0;
        for (CustomEffectType type : new ArrayList<>(map.keySet())) {
            if (!type.isBuff()) {
                map.remove(type);
                clearSideEffects(target, type);
                removedCount++;
            }
        }
        if (map.isEmpty()) ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
        return removedCount;
    }

    /** Gọi khi uống sữa (MILK_BUCKET / Cause.MILK): xóa SẠCH cả buff lẫn debuff. */
    public static void clearAllOnMilk(LivingEntity target) {
        if (target == null) return;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
        if (map != null) {
            for (CustomEffectType type : new ArrayList<>(map.keySet())) {
                clearSideEffects(target, type);
            }
        }
        if (target instanceof Player p) {
            StatusEffectManager.clearSpeed(p, SPEED_SOURCE_KEY);
            StatusEffectPacketHook.removeEffect(p, PotionEffectType.SPEED);
        }
    }

    public static void cleanupPlayer(LivingEntity target) {
        clearAllOnMilk(target);
    }

    // ==========================================
    // LISTENER: CHẶN VANILLA, NỔ INFESTED
    // ==========================================
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPotionEffect(EntityPotionEffectEvent event) {
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        if (MovementEffectHandler.isVanillaBypassActive(target.getUniqueId())) {
            return;
        }
        if (event.getCause() == EntityPotionEffectEvent.Cause.MILK) {
            if (event.getAction() == EntityPotionEffectEvent.Action.CLEARED
                    || event.getAction() == EntityPotionEffectEvent.Action.REMOVED) {
                clearAllOnMilk(target);
            }
            return;
        }

        EntityPotionEffectEvent.Action action = event.getAction();
        if (action != EntityPotionEffectEvent.Action.ADDED && action != EntityPotionEffectEvent.Action.CHANGED) {
            return;
        }

        PotionEffect newEff = event.getNewEffect();
        if (newEff == null) return;
        CustomEffectType customType = CustomEffectType.fromVanilla(newEff.getType());
        if (customType == null) return;

        // SPEED chỉ override trên Player; Mob giữ Vanilla SPEED
        if (customType == CustomEffectType.SPEED && !(target instanceof Player)) {
            return;
        }

        event.setCancelled(true);
        LivingEntity caster = resolveEventCaster(target);
        applyCustomEffect(target, customType, newEff.getDuration(), newEff.getAmplifier(), caster, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        LivingEntity dead = event.getEntity();
        UUID id = dead.getUniqueId();
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.remove(id);
        if (map == null || map.isEmpty()) return;

        ActiveCustomEffect infested = map.get(CustomEffectType.INFESTED);
        if (dead instanceof Player p) {
            sendClearPackets(p, map);
        }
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

        for (Map.Entry<UUID, Map<CustomEffectType, ActiveCustomEffect>> entry : new ArrayList<>(ACTIVE_CUSTOM_EFFECTS.entrySet())) {
            UUID uuid = entry.getKey();
            Entity ent = Bukkit.getEntity(uuid);
            if (!(ent instanceof LivingEntity target) || !target.isValid() || target.isDead()) {
                ACTIVE_CUSTOM_EFFECTS.remove(uuid);
                continue;
            }

            Map<CustomEffectType, ActiveCustomEffect> map = entry.getValue();
            if (map == null || map.isEmpty()) {
                ACTIVE_CUSTOM_EFFECTS.remove(uuid);
                continue;
            }

            for (ActiveCustomEffect eff : new ArrayList<>(map.values())) {
                if (eff.isExpired(now)) {
                    map.remove(eff.type);
                    clearSideEffects(target, eff.type);
                    continue;
                }

                switch (eff.type) {
                    case INFESTED -> tickInfested(target, eff);
                    case POISON -> tickPoison(target, eff);
                    case WITHER -> tickWither(target, eff);
                    case REGENERATION -> {
                        if (!(target instanceof Player)) {
                            tickMobRegen(target, eff);
                        }
                    }
                    case WIND_CHARGED -> {
                        if (windPulseTick) {
                            tickWindCharged(target, eff);
                        }
                    }
                    default -> { /* WEAKNESS, OOZING, WEAVING, RESISTANCE, STRENGTH, SPEED chạy qua hook/stat */ }
                }

                if (!target.isValid() || target.isDead()) break;
            }

            if (map.isEmpty()) {
                ACTIVE_CUSTOM_EFFECTS.remove(uuid);
            }
        }
    }

    private static void tickInfested(LivingEntity target, ActiveCustomEffect eff) {
        double maxHp = getMaxHp(target);
        double dmg = Math.max(5.0, Math.min(80.0 * eff.tier(), maxHp * (0.01 + 0.005 * eff.amplifier)));
        StatusEffectManager.applyTrueDamage(target, dmg, resolveLiving(eff.casterUuid), false);
    }

    private static void triggerInfestedExplosion(LivingEntity dead, ActiveCustomEffect eff) {
        Location center = dead.getLocation();
        if (center.getWorld() == null) return;
        double maxHp = getMaxHp(dead);
        double dmg = Math.max(20.0, Math.min(180.0 * eff.tier(), maxHp * (0.04 + 0.02 * eff.amplifier)));
        LivingEntity caster = resolveLiving(eff.casterUuid);
        Player filterOwner = resolveOwnerPlayer(caster);

        center.getWorld().spawnParticle(Particle.SPORE_BLOSSOM_AIR, center.clone().add(0, 0.8, 0), 20, 1.5, 1.0, 1.5, 0.05);
        center.getWorld().playSound(center, Sound.ENTITY_SILVERFISH_DEATH, 1.0f, 0.7f);

        for (Entity nearby : new ArrayList<>(center.getWorld().getNearbyEntities(center, 3.5, 2.5, 3.5))) {
            if (!(nearby instanceof LivingEntity victim) || victim.equals(dead) || !victim.isValid() || victim.isDead()) continue;
            if (filterOwner != null && !CombatManager.canTarget(filterOwner, victim)) continue;
            StatusEffectManager.applyTrueDamage(victim, dmg, caster, false);
        }
    }

    private static void tickPoison(LivingEntity target, ActiveCustomEffect eff) {
        if (target instanceof Player p && p.hasMetadata("RPG_Death_Save_IFrame")) return;

        double maxHp = getMaxHp(target);
        double curHp = target.getHealth();
        double maxAllowed = Math.max(0.0, curHp - 1.0);
        if (maxAllowed <= 0.0) return;

        double rawDmg = computeDotDamage(target, eff, true);
        double dmg = Math.min(rawDmg, maxAllowed);
        if (!Double.isFinite(dmg) || dmg <= 0.0) return;

        if (target instanceof Player p) {
            markPlayerCombat(p);
            double remaining = absorbWithVirtualShield(p, dmg);
            if (remaining > 0.0) {
                double nextHp = Math.max(1.0, p.getHealth() - remaining);
                p.setHealth(nextHp);
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.55f, 1.15f);
            }
        } else {
            target.setHealth(Math.max(1.0, curHp - dmg));
        }
    }

    private static void tickWither(LivingEntity target, ActiveCustomEffect eff) {
        double dmg = computeDotDamage(target, eff, false);
        if (!Double.isFinite(dmg) || dmg <= 0.0) return;
        if (target instanceof Player p) {
            markPlayerCombat(p);
        }
        StatusEffectManager.applyTrueDamage(target, dmg, resolveLiving(eff.casterUuid), false);
    }

    private static double computeDotDamage(LivingEntity target, ActiveCustomEffect eff, boolean isPoison) {
        int safeAmp = Math.max(0, Math.min(eff.amplifier, MAX_DOT_AMP));
        int tier = safeAmp + 1;
        double maxHp = getMaxHp(target);

        double flat = DOT_FLAT_BASE * Math.pow(2.0, Math.min(safeAmp, MAX_FLAT_EXPONENT));
        double pctRate = isPoison
                ? Math.min(POISON_PCT_CAP, POISON_PCT_BASE + (POISON_PCT_PER_AMP * safeAmp))
                : Math.min(WITHER_PCT_CAP, WITHER_PCT_BASE + (WITHER_PCT_PER_AMP * safeAmp));
        double pctDmg = maxHp * pctRate;

        if (isBossEntity(target)) {
            double capPerTier = isPoison ? POISON_BOSS_PCT_CAP_PER_TIER : WITHER_BOSS_PCT_CAP_PER_TIER;
            pctDmg = Math.min(pctDmg, capPerTier * tier);
        }
        return flat + pctDmg;
    }

    private static void tickMobRegen(LivingEntity mob, ActiveCustomEffect eff) {
        if (StatusEffectManager.isHealingBlocked(mob)) return;
        double maxHp = getMaxHp(mob);
        double curHp = mob.getHealth();
        if (curHp >= maxHp) return;
        double heal = Math.max(1.0, Math.min(MOB_REGEN_CAP_PER_TIER * eff.tier(), maxHp * MOB_REGEN_PCT_PER_TIER * eff.tier()));
        mob.setHealth(Math.min(maxHp, curHp + heal));
    }

    private static void tickWindCharged(LivingEntity centerEntity, ActiveCustomEffect eff) {
        Location center = centerEntity.getLocation();
        if (center.getWorld() == null) return;

        boolean pushOut = ((tickCounter / 2L) % 2L == 0L);
        double strength = Math.min(0.85, 0.35 + (0.10 * eff.amplifier));
        LivingEntity caster = resolveLiving(eff.casterUuid);
        Player filterOwner = resolveOwnerPlayer(caster);

        center.getWorld().spawnParticle(Particle.GUST, center.clone().add(0, 1.0, 0), 4, 0.6, 0.4, 0.6, 0.05);
        center.getWorld().playSound(center, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.6f, pushOut ? 1.2f : 0.8f);

        for (Entity nearby : new ArrayList<>(center.getWorld().getNearbyEntities(center, 4.0, 2.5, 4.0))) {
            if (!(nearby instanceof LivingEntity victim) || victim.equals(centerEntity) || !victim.isValid() || victim.isDead()) {
                continue;
            }
            if (filterOwner != null && !CombatManager.canTarget(filterOwner, victim)) continue;

            Vector dir = victim.getLocation().toVector().subtract(center.toVector());
            if (!pushOut) dir.multiply(-1.0);
            dir.setY(0.18);
            if (dir.lengthSquared() < 1e-4) continue;
            dir.normalize().multiply(strength);

            Vector resisted = StatusEffectManager.calculateResistedVelocity(victim, dir);
            if (resisted != null && resisted.lengthSquared() > 1e-5) {
                victim.setVelocity(victim.getVelocity().add(resisted));
            }
        }
    }

    // ==========================================
    // HIỆU ỨNG PHỤ & PACKET ĐỒNG BỘ
    // ==========================================
    private static void applyImmediateSideEffects(LivingEntity target, CustomEffectType type,
                                                  int amp, int durationTicks, LivingEntity caster) {
        int tier = amp + 1;
        switch (type) {
            case SPEED -> {
                if (target instanceof Player p) {
                    double bonus = Math.min(SPEED_CAP, SPEED_PER_TIER * tier);
                    StatusEffectManager.applySpeed(
                            p,
                            StatusEffectManager.EffectSource.buff(SPEED_SOURCE_KEY, tier, caster),
                            durationTicks,
                            bonus
                    );
                }
            }
            case OOZING -> {
                double slowPct = Math.min(0.35, 0.10 + (0.05 * amp));
                StatusEffectManager.applySlow(
                        target,
                        StatusEffectManager.EffectSource.debuff(OOZING_SLOW_KEY, tier, caster),
                        durationTicks,
                        slowPct,
                        Math.min(1, amp),
                        false
                );
            }
            case WEAVING -> {
                double slowPct = Math.min(0.45, 0.20 + (0.05 * amp));
                StatusEffectManager.applySlow(
                        target,
                        StatusEffectManager.EffectSource.debuff(WEAVING_SLOW_KEY, tier, caster),
                        durationTicks,
                        slowPct,
                        Math.min(2, 1 + amp),
                        false
                );
            }
            default -> { }
        }

        if (target instanceof Player p) {
            PotionEffectType pt = type.getVanillaType();
            if (pt != null) {
                StatusEffectPacketHook.sendEffect(p, pt, amp, durationTicks, false, true);
            }
        }
    }

    private static void clearSideEffects(LivingEntity target, CustomEffectType type) {
        if (type == CustomEffectType.SPEED && target instanceof Player p) {
            StatusEffectManager.clearSpeed(p, SPEED_SOURCE_KEY);
        } else if (type == CustomEffectType.OOZING) {
            StatusEffectManager.clearSlow(target, OOZING_SLOW_KEY);
        } else if (type == CustomEffectType.WEAVING) {
            StatusEffectManager.clearSlow(target, WEAVING_SLOW_KEY);
        }
        if (target instanceof Player p) {
            PotionEffectType pt = type.getVanillaType();
            if (pt != null) {
                StatusEffectPacketHook.removeEffect(p, pt);
            }
        }
    }

    private static void sendClearPackets(Player player, Map<CustomEffectType, ActiveCustomEffect> map) {
        if (player == null || map == null) return;
        for (CustomEffectType type : map.keySet()) {
            PotionEffectType pt = type.getVanillaType();
            if (pt != null) {
                StatusEffectPacketHook.removeEffect(player, pt);
            }
        }
    }

    // ==========================================
    // HELPER NỘI BỘ
    // ==========================================
    private static double absorbWithVirtualShield(Player victim, double damage) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || !victim.hasMetadata("RPG_Absorption_Shield")
                || victim.getMetadata("RPG_Absorption_Shield").isEmpty()) {
            return damage;
        }
        double currentShield = victim.getMetadata("RPG_Absorption_Shield").get(0).asDouble();
        if (!Double.isFinite(currentShield) || currentShield <= 0.0) {
            victim.removeMetadata("RPG_Absorption_Shield", core);
            CombatManager.syncLightShieldAfterReduction(victim, 0.0, 0.0);
            return damage;
        }
        double absorbed = Math.min(currentShield, damage);
        double remainingShield = currentShield - absorbed;
        if (remainingShield > 0.0) {
            victim.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(core, remainingShield));
            CombatManager.syncLightShieldAfterReduction(victim, absorbed, remainingShield);
        } else {
            victim.removeMetadata("RPG_Absorption_Shield", core);
            CombatManager.syncLightShieldAfterReduction(victim, absorbed, 0.0);
            victim.setAbsorptionAmount(0.0);
            victim.removePotionEffect(PotionEffectType.ABSORPTION);
            victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 1.2f);
        }
        return damage - absorbed;
    }

    private static void markPlayerCombat(Player player) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || core.getPlayerManager() == null) return;
        RPGPlayer rpg = core.getPlayerManager().getRPGPlayer(player.getUniqueId());
        if (rpg != null) rpg.setInCombat();
    }

    private static double getMaxHp(LivingEntity entity) {
        AttributeInstance attr = entity.getAttribute(Attribute.MAX_HEALTH);
        return (attr != null && Double.isFinite(attr.getValue())) ? Math.max(1.0, attr.getValue()) : 20.0;
    }

    private static boolean isBossEntity(LivingEntity target) {
        if (target.hasMetadata("isBoss")) return true;
        try {
            return io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().isActiveMob(target.getUniqueId());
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
        if (caster.hasMetadata("Summoner_Pet")) {
            List<MetadataValue> meta = caster.getMetadata("Summoner_Pet");
            if (meta != null && !meta.isEmpty()) {
                try {
                    return Bukkit.getPlayer(UUID.fromString(meta.get(0).asString()));
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return null;
    }

    private static LivingEntity resolveEventCaster(LivingEntity target) {
        if (target.getLastDamageCause() instanceof org.bukkit.event.entity.EntityDamageByEntityEvent ede) {
            if (ede.getDamager() instanceof LivingEntity le) return le;
            if (ede.getDamager() instanceof org.bukkit.entity.Projectile proj
                    && proj.getShooter() instanceof LivingEntity le) {
                return le;
            }
        }
        return null;
    }

    public static boolean isBuffType(CustomEffectType type) {
        return type != null && type.isBuff();
    }

    public static CustomEffectType fromPotionType(PotionEffectType type) {
        return CustomEffectType.fromVanilla(type);
    }

    public static PotionEffectType toPotionType(CustomEffectType type) {
        return type == null ? null : type.getVanillaType();
    }

    // Dùng nội bộ để test/debug hoặc migrate
    public static Map<CustomEffectType, ActiveCustomEffect> getSnapshot(UUID uuid) {
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (map == null || map.isEmpty()) return Map.of();
        EnumMap<CustomEffectType, ActiveCustomEffect> copy = new EnumMap<>(CustomEffectType.class);
        copy.putAll(map);
        return copy;
    }
    public static boolean hasAnyEffect(LivingEntity target) {
        if (target == null) return false;
        Map<CustomEffectType, ActiveCustomEffect> map = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (map == null || map.isEmpty()) return false;
        long now = System.currentTimeMillis();
        for (ActiveCustomEffect eff : map.values()) {
            if (!eff.isExpired(now)) return true;
        }
        return false;
    }
}