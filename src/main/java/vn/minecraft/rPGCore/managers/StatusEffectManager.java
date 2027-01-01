package vn.minecraft.rPGCore.managers;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.effect.AntiHealHandler;
import vn.minecraft.rPGCore.managers.effect.CustomEffectHandler;
import vn.minecraft.rPGCore.managers.effect.EffectModels.CustomEffectType;
import vn.minecraft.rPGCore.managers.effect.MovementEffectHandler;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.LightSpiritProfile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class StatusEffectManager {

    // Stat keys (khớp RPGPlayer.getTotalStatsMap() và CombatManager)
    public static final String STAT_MOVE_SPEED = "Tốc độ di chuyển";
    public static final String STAT_DODGE = "Tỉ lệ né tránh";
    public static final String STAT_CRIT_RATE = "Tỉ lệ chí mạng";
    public static final String STAT_TREASURE_HUNTER = "Tỉ lệ rớt đồ";
    public static final String STAT_ATTACK_SPEED = "Tốc độ đánh";
    public static final String STAT_REGEN = "Tỉ lệ hồi phục";
    public static final String STAT_ARMOR = "Giáp";
    public static final String STAT_EFFECT_RESIST = "Kháng hiệu ứng";

    // Cross-class metadata contracts còn dùng trong Facade
    private static final String META_TRUE_HEAL_PRIORITY = "RPG_True_Heal_Priority";
    private static final String META_SKILL_DAMAGE_LOCK = "Skill_Damage_Lock";
    private static final String META_RESONANCE_STATS = "Resonance_Stats";
    private static final String META_EFFECT_RESISTANCE = "Effect_Resistance";

    private static final String SLOW_KEY_MOB_VANILLA = "mob:slowness";
    private static final double VANILLA_SLOW_PER_TIER = 0.15;

    // =========================================================================
    // KHỐI 1: PHÂN NHÓM TOÀN BỘ EFFECT MINECRAFT & QUY ĐỔI VANILLA -> RPG
    // =========================================================================
    public enum EffectGroup {
        BUFF,
        DEBUFF,
        RPG_OVERRIDE,
        SPECIAL_VANILLA,
        OTHER
    }

    public record EffectSpec(
            PotionEffectType type,
            EffectGroup group,
            CustomEffectType customType,
            boolean cleanseable,
            String displayName
    ) {}

    public record EffectSource(String key, int skillLevel, LivingEntity caster, boolean hostile) {
        public EffectSource {
            key = (key == null || key.isBlank()) ? "default" : key;
            skillLevel = Math.max(0, skillLevel);
        }

        public static EffectSource buff(String key, int skillLevel, LivingEntity caster) {
            return new EffectSource(key, skillLevel, caster, false);
        }

        public static EffectSource debuff(String key, int skillLevel, LivingEntity caster) {
            return new EffectSource(key, skillLevel, caster, true);
        }
    }

    public enum AntiHealResult {
        APPLIED,
        REFRESHED,
        BLOCKED_IMMUNE,
        BLOCKED_MAX_REFRESH
    }

    private record CleanseCandidate(String name, Runnable action) {}

    private static final Map<PotionEffectType, EffectSpec> EFFECT_CATALOG = new HashMap<>();

    static {
        // 1. Nhóm BUFF giữ nguyên Vanilla (11)
        reg(PotionEffectType.JUMP_BOOST, EffectGroup.BUFF, null, false, "Bật Nhảy");
        reg(PotionEffectType.FIRE_RESISTANCE, EffectGroup.BUFF, null, false, "Kháng Lửa");
        reg(PotionEffectType.WATER_BREATHING, EffectGroup.BUFF, null, false, "Thở Dưới Nước");
        reg(PotionEffectType.INVISIBILITY, EffectGroup.BUFF, null, false, "Tàng Hình");
        reg(PotionEffectType.NIGHT_VISION, EffectGroup.BUFF, null, false, "Nhìn Trong Đêm");
        reg(PotionEffectType.ABSORPTION, EffectGroup.BUFF, null, false, "Hấp Thụ");
        reg(PotionEffectType.SATURATION, EffectGroup.BUFF, null, false, "No Nê");
        reg(PotionEffectType.SLOW_FALLING, EffectGroup.BUFF, null, false, "Rơi Chậm");
        reg(PotionEffectType.CONDUIT_POWER, EffectGroup.BUFF, null, false, "Phước Lành Biển Sâu");
        reg(PotionEffectType.DOLPHINS_GRACE, EffectGroup.BUFF, null, false, "Lướt Sóng");
        reg(PotionEffectType.HERO_OF_THE_VILLAGE, EffectGroup.BUFF, null, false, "Anh Hùng Làng");

        // 2. Nhóm DEBUFF giữ nguyên Vanilla + Kháng hiệu ứng (3)
        reg(PotionEffectType.SLOWNESS, EffectGroup.DEBUFF, null, true, "Làm Chậm");
        reg(PotionEffectType.HUNGER, EffectGroup.DEBUFF, null, true, "Đói Khát");
        reg(PotionEffectType.BAD_OMEN, EffectGroup.DEBUFF, null, true, "Điềm Gở");

        // 3. Nhóm RPG_OVERRIDE (21 hiệu ứng giao trọn cho CustomEffectHandler)
        // Đợt 1 — 5 debuff
        reg(PotionEffectType.WEAKNESS, EffectGroup.RPG_OVERRIDE, CustomEffectType.WEAKNESS, true, "Suy Nhược");
        reg(PotionEffectType.INFESTED, EffectGroup.RPG_OVERRIDE, CustomEffectType.INFESTED, true, "Ký Sinh");
        reg(PotionEffectType.OOZING, EffectGroup.RPG_OVERRIDE, CustomEffectType.OOZING, true, "Nhớt Axit");
        reg(PotionEffectType.WEAVING, EffectGroup.RPG_OVERRIDE, CustomEffectType.WEAVING, true, "Trói Tơ");
        reg(PotionEffectType.WIND_CHARGED, EffectGroup.RPG_OVERRIDE, CustomEffectType.WIND_CHARGED, true, "Tụ Khí Bộc Phá");
        // Đợt 2 — 4 buff + 2 DoT debuff
        reg(PotionEffectType.RESISTANCE, EffectGroup.RPG_OVERRIDE, CustomEffectType.RESISTANCE, false, "Đề Kháng");
        reg(PotionEffectType.STRENGTH, EffectGroup.RPG_OVERRIDE, CustomEffectType.STRENGTH, false, "Sức Mạnh");
        reg(PotionEffectType.SPEED, EffectGroup.RPG_OVERRIDE, CustomEffectType.SPEED, false, "Gia Tốc");
        reg(PotionEffectType.REGENERATION, EffectGroup.RPG_OVERRIDE, CustomEffectType.REGENERATION, false, "Hồi Phục");
        reg(PotionEffectType.POISON, EffectGroup.RPG_OVERRIDE, CustomEffectType.POISON, true, "Trúng Độc");
        reg(PotionEffectType.WITHER, EffectGroup.RPG_OVERRIDE, CustomEffectType.WITHER, true, "Mục Rữa");
        // Đợt 3 — 3 buff, 5 debuff & 2 instant
        reg(PotionEffectType.HASTE, EffectGroup.RPG_OVERRIDE, CustomEffectType.HASTE, false, "Khéo Tay");
        reg(PotionEffectType.LUCK, EffectGroup.RPG_OVERRIDE, CustomEffectType.LUCK, false, "May Mắn");
        reg(PotionEffectType.HEALTH_BOOST, EffectGroup.RPG_OVERRIDE, CustomEffectType.HEALTH_BOOST, false, "Tăng Sinh Lực");
        reg(PotionEffectType.MINING_FATIGUE, EffectGroup.RPG_OVERRIDE, CustomEffectType.MINING_FATIGUE, true, "Kiệt Sức");
        reg(PotionEffectType.UNLUCK, EffectGroup.RPG_OVERRIDE, CustomEffectType.UNLUCK, true, "Xui Xẻo");
        reg(PotionEffectType.BLINDNESS, EffectGroup.RPG_OVERRIDE, CustomEffectType.BLINDNESS, true, "Mù Lòa");
        reg(PotionEffectType.DARKNESS, EffectGroup.RPG_OVERRIDE, CustomEffectType.DARKNESS, true, "Bóng Tối");
        reg(PotionEffectType.NAUSEA, EffectGroup.RPG_OVERRIDE, CustomEffectType.NAUSEA, true, "Choáng Váng");
        reg(PotionEffectType.INSTANT_HEALTH, EffectGroup.RPG_OVERRIDE, CustomEffectType.INSTANT_HEALTH, false, "Hồi Máu Tức Thì");
        reg(PotionEffectType.INSTANT_DAMAGE, EffectGroup.RPG_OVERRIDE, CustomEffectType.INSTANT_DAMAGE, false, "Sát Thương Tức Thì");
    }

    private static void reg(
            PotionEffectType type,
            EffectGroup group,
            CustomEffectType customType,
            boolean cleanseable,
            String displayName
    ) {
        if (type == null) return;
        EFFECT_CATALOG.put(type, new EffectSpec(type, group, customType, cleanseable, displayName));
    }

    public static EffectSpec getEffectSpec(PotionEffectType type) {
        return (type != null) ? EFFECT_CATALOG.get(type) : null;
    }

    public static EffectGroup getEffectGroup(PotionEffectType type) {
        EffectSpec spec = getEffectSpec(type);
        return (spec != null) ? spec.group() : EffectGroup.OTHER;
    }

    public static boolean isBuff(PotionEffectType type) {
        EffectSpec spec = getEffectSpec(type);
        if (spec == null) return false;
        if (spec.group() == EffectGroup.BUFF) return true;
        return spec.customType() != null && spec.customType().isBuff();
    }

    public static boolean isDebuff(PotionEffectType type) {
        EffectSpec spec = getEffectSpec(type);
        if (spec == null) return false;
        if (spec.group() == EffectGroup.DEBUFF) return true;
        return spec.group() == EffectGroup.RPG_OVERRIDE
                && spec.customType() != null
                && !spec.customType().isBuff();
    }

    public static boolean isOverridden(PotionEffectType type) {
        return getEffectGroup(type) == EffectGroup.RPG_OVERRIDE;
    }

    public static int countActiveDebuffs(LivingEntity target) {
        if (target == null) return 0;
        UUID uuid = target.getUniqueId();
        long now = System.currentTimeMillis();
        boolean hasVisualSlow = (target instanceof Player p) && MovementEffectHandler.hasVisualSlowIcon(p);

        int count = 0;
        for (PotionEffect effect : target.getActivePotionEffects()) {
            if (hasVisualSlow && PotionEffectType.SLOWNESS.equals(effect.getType())) continue;
            if (getEffectGroup(effect.getType()) == EffectGroup.DEBUFF) count++;
        }

        count += MovementEffectHandler.countActiveSlows(uuid, now);
        count += CustomEffectHandler.countDebuffs(target);
        return count;
    }

    // =========================================================================
    // KHỐI 2: LISTENER VÒNG ĐỜI & HOOK MOVEMENT
    // (21 hiệu ứng RPG_OVERRIDE do CustomEffectHandler đăng ký riêng)
    // =========================================================================
    private static final class TrueDamageProbe {
        boolean fired;
        boolean cancelled;
    }

    private static final Map<UUID, TrueDamageProbe> TRUE_DAMAGE_PROBES = new HashMap<>();
    private static boolean lifecycleRegistered;

    private static final Listener LIFECYCLE_LISTENER = new Listener() {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onTrueDamageProbe(EntityDamageEvent event) {
            TrueDamageProbe probe = TRUE_DAMAGE_PROBES.get(event.getEntity().getUniqueId());
            if (probe != null) {
                probe.fired = true;
                probe.cancelled = event.isCancelled();
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onVanillaPotionEffect(EntityPotionEffectEvent event) {
            if (!(event.getEntity() instanceof LivingEntity target)) return;
            if (MovementEffectHandler.isVanillaBypassActive(target.getUniqueId())) return;

            EntityPotionEffectEvent.Action action = event.getAction();
            if (event.getCause() == EntityPotionEffectEvent.Cause.MILK) {
                if (action == EntityPotionEffectEvent.Action.CLEARED
                        || action == EntityPotionEffectEvent.Action.REMOVED) {
                    clearMovementSlowOnMilk(target);
                }
                return;
            }

            if (action != EntityPotionEffectEvent.Action.ADDED
                    && action != EntityPotionEffectEvent.Action.CHANGED) {
                return;
            }

            PotionEffect next = event.getNewEffect();
            if (next == null) return;

            // SLOWNESS trên Player đi qua MovementEffectHandler; 21 hiệu ứng RPG_OVERRIDE do CustomEffectHandler xử lý
            if (target instanceof Player p && PotionEffectType.SLOWNESS.equals(next.getType())) {
                event.setCancelled(true);
                if (MovementEffectHandler.isRooted(p)) return;

                int rawDuration = next.getDuration();
                if (rawDuration == 0 || rawDuration < -1) return;

                applySlow(
                        p,
                        EffectSource.debuff(SLOW_KEY_MOB_VANILLA, 0, null),
                        rawDuration,
                        vanillaSlowFraction(next.getAmplifier()),
                        next.getAmplifier()
                );
            }
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onEntityDeath(EntityDeathEvent event) {
            LivingEntity dead = event.getEntity();
            TRUE_DAMAGE_PROBES.remove(dead.getUniqueId());
            AntiHealHandler.clear(dead, true);
            MovementEffectHandler.cleanupEntity(dead, false);
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPlayerQuit(PlayerQuitEvent event) {
            cleanupPlayer(event.getPlayer());
        }
    };

    static {
        AntiHealHandler.setHealingBlockedChecker(StatusEffectManager::isHealingBlocked);

        CombatManager.registerStatModifier((player, stats) -> {
            if (player == null || stats == null) return;
            MovementEffectHandler.applyStatModifiers(player, stats);
        });
    }

    public static void init() {
        RPGCore core = RPGCore.getInstance();
        ensureLifecycle(core);
        CustomEffectHandler.init(core);
    }

    public static void shutdown() {
        CustomEffectHandler.shutdown();
        MovementEffectHandler.shutdown();
        AntiHealHandler.shutdown();
        TRUE_DAMAGE_PROBES.clear();
        if (lifecycleRegistered) {
            HandlerList.unregisterAll(LIFECYCLE_LISTENER);
            lifecycleRegistered = false;
        }
    }

    private static boolean ensureLifecycle(RPGCore core) {
        if (lifecycleRegistered) return true;
        if (core == null || !core.isEnabled()) return false;
        Bukkit.getPluginManager().registerEvents(LIFECYCLE_LISTENER, core);
        lifecycleRegistered = true;
        return true;
    }

    // =========================================================================
    // KHỐI 3: KHÁNG HIỆU ỨNG, APPLY EFFECT & DELEGATE SANG CustomEffectHandler
    // =========================================================================
    public static double getEffectResistance(LivingEntity target, PotionEffectType type) {
        if (target == null) return 0.0;
        double resistance = 0.0;

        if (target instanceof Player player) {
            RPGCore core = RPGCore.getInstance();
            RPGPlayer rpgPlayer = (core != null && core.getPlayerManager() != null)
                    ? core.getPlayerManager().getRPGPlayer(player.getUniqueId()) : null;
            if (rpgPlayer != null) {
                resistance = rpgPlayer.getTotalStatsMap().getOrDefault(STAT_EFFECT_RESIST, 0.0);
                resistance += LegacyMeta.getResonanceEffectResist(player);

                if (rpgPlayer.hasSetBonus("swift", 4) && PotionEffectType.SLOWNESS.equals(type)) {
                    return 100.0;
                }
            }
        } else if (target.hasMetadata(META_EFFECT_RESISTANCE)) {
            resistance = LegacyMeta.getMobEffectResist(target);
        }

        return Math.clamp(resistance, 0.0, 100.0);
    }

    public static void applyEffect(LivingEntity target, PotionEffectType type, int durationTicks, int amplifier) {
        if (target == null || type == null || durationTicks < -1) return;

        CustomEffectType custom = CustomEffectType.fromVanilla(type);
        if (durationTicks == 0 && (custom == null || !custom.isInstant())) return;

        // Định tuyến 21 hiệu ứng RPG_OVERRIDE sang CustomEffectHandler (giữ Vanilla cho mob với nhóm Player-only)
        if (custom != null && !CustomEffectHandler.shouldKeepVanillaForEntity(custom, target)) {
            int safeTicks = custom.isInstant() ? 1 : durationTicks;
            CustomEffectHandler.applyCustomEffect(target, custom, safeTicks, amplifier, null, true);
            return;
        }

        if (target instanceof Player && PotionEffectType.SLOWNESS.equals(type)) {
            applySlow(
                    target,
                    EffectSource.debuff(SLOW_KEY_MOB_VANILLA, 0, null),
                    durationTicks,
                    vanillaSlowFraction(amplifier),
                    amplifier
            );
            return;
        }

        double resistance = isBuff(type) ? 0.0 : getEffectResistance(target, type);
        if (resistance >= 100.0) return;

        int finalDuration = (durationTicks == -1)
                ? -1
                : (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration == -1 || finalDuration > 0) {
            target.addPotionEffect(new PotionEffect(type, finalDuration, amplifier));
        }
    }

    public static void applyCustomEffect(LivingEntity target, CustomEffectType type, int durationTicks, int amplifier) {
        CustomEffectHandler.applyCustomEffect(target, type, durationTicks, amplifier, null, true);
    }

    public static void applyCustomEffect(
            LivingEntity target,
            CustomEffectType type,
            int durationTicks,
            int amplifier,
            LivingEntity attacker
    ) {
        CustomEffectHandler.applyCustomEffect(target, type, durationTicks, amplifier, attacker, true);
    }

    public static void applyCustomEffect(
            LivingEntity target,
            CustomEffectType type,
            int durationTicks,
            int amplifier,
            LivingEntity attacker,
            boolean applyResistance
    ) {
        CustomEffectHandler.applyCustomEffect(target, type, durationTicks, amplifier, attacker, applyResistance);
    }

    public static boolean hasCustomEffect(LivingEntity target, CustomEffectType type) {
        return CustomEffectHandler.hasEffect(target, type);
    }

    public static double getHealthBoostFlatBonus(LivingEntity target) {
        return CustomEffectHandler.getHealthBoostFlatBonus(target);
    }

    public static double getHealthBoostPercentBonus(LivingEntity target) {
        return CustomEffectHandler.getHealthBoostPercentBonus(target);
    }

    public static boolean hasAnyCustomEffect(LivingEntity target) {
        return CustomEffectHandler.hasAnyEffect(target);
    }

    public static int getCustomEffectAmplifier(LivingEntity target, CustomEffectType type) {
        if (target == null || type == null) return -1;
        CustomEffectHandler.ActiveCustomEffect state = CustomEffectHandler.getActiveEffect(target.getUniqueId(), type);
        return (state != null) ? state.amplifier : -1;
    }

    public static int getCustomEffectTier(LivingEntity target, CustomEffectType type) {
        int amp = getCustomEffectAmplifier(target, type);
        return (amp >= 0) ? (amp + 1) : 0;
    }

    public static void removeCustomEffect(LivingEntity target, CustomEffectType type) {
        CustomEffectHandler.removeEffect(target, type);
    }

    public static void clearAllCustomEffects(LivingEntity target) {
        CustomEffectHandler.clearAllOnMilk(target);
    }

    public static void clearAllCustomOnMilk(LivingEntity target) {
        CustomEffectHandler.clearAllOnMilk(target);
        if (target != null) {
            clearMovementSlowOnMilk(target);
        }
    }

    // =========================================================================
    // KHỐI 4: FACADE DELEGATION SANG MovementEffectHandler
    // =========================================================================
    public static void applySpeed(Player p, String sourceKey, int durationTicks, double speedPercent) {
        applySpeed(p, EffectSource.buff(sourceKey, 0, null), durationTicks, speedPercent);
    }

    public static void applySpeed(Player p, EffectSource source, int durationTicks, double speedPercent) {
        MovementEffectHandler.applySpeed(p, source, durationTicks, speedPercent);
    }

    public static void clearSpeed(Player p, EffectSource source) {
        MovementEffectHandler.clearSpeed(p, source);
    }

    public static void clearSpeed(Player p, String sourceKey) {
        MovementEffectHandler.clearSpeed(p, sourceKey);
    }

    public static void applySlow(LivingEntity target, EffectSource source, int durationTicks, double slowPercent, int mobAmplifier) {
        MovementEffectHandler.applySlow(target, source, durationTicks, slowPercent, mobAmplifier, true);
    }

    public static void applySlow(LivingEntity target, EffectSource source, int durationTicks, double slowPercent, int mobAmplifier, boolean applyResistance) {
        MovementEffectHandler.applySlow(target, source, durationTicks, slowPercent, mobAmplifier, applyResistance);
    }

    public static void clearSlow(LivingEntity target) {
        MovementEffectHandler.clearSlow(target);
    }

    public static void clearSlow(LivingEntity target, EffectSource source) {
        MovementEffectHandler.clearSlow(target, source);
    }

    public static void clearSlow(LivingEntity target, String sourceKey) {
        MovementEffectHandler.clearSlow(target, sourceKey);
    }

    public static void applyBurn(LivingEntity target, int durationTicks, boolean stack) {
        MovementEffectHandler.applyBurn(target, durationTicks, stack);
    }

    public static void applyBurn(LivingEntity target, int durationTicks) {
        MovementEffectHandler.applyBurn(target, durationTicks, false);
    }

    public static boolean isImmuneToCC(LivingEntity target) {
        return MovementEffectHandler.isImmuneToCC(target);
    }

    public static double getCcVelocityMultiplier(LivingEntity target, double vanillaKbResist) {
        return MovementEffectHandler.getCcVelocityMultiplier(target, vanillaKbResist);
    }

    public static Vector calculateResistedVelocity(LivingEntity target, Vector originalVelocity) {
        return MovementEffectHandler.calculateResistedVelocity(target, originalVelocity);
    }

    public static void applyPullWithResistance(LivingEntity target, Location destination, double baseForce) {
        MovementEffectHandler.applyPullWithResistance(target, destination, baseForce);
    }

    public static void applyForcedRoot(LivingEntity target, int durationTicks) {
        MovementEffectHandler.applyForcedRoot(target, durationTicks);
    }

    public static void applyResistableRoot(LivingEntity target, int durationTicks) {
        MovementEffectHandler.applyResistableRoot(target, durationTicks);
    }

    public static void applyPreResistedRoot(LivingEntity target, int finalDurationTicks) {
        MovementEffectHandler.applyPreResistedRoot(target, finalDurationTicks);
    }

    public static boolean isRooted(LivingEntity target) {
        return MovementEffectHandler.isRooted(target);
    }

    public static boolean isForcedRooted(LivingEntity target) {
        return MovementEffectHandler.isForcedRooted(target);
    }

    public static void removeResistableRoot(LivingEntity target) {
        MovementEffectHandler.removeResistableRoot(target);
    }

    public static void removeAbsoluteRoot(LivingEntity target) {
        MovementEffectHandler.removeAbsoluteRoot(target);
    }

    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall) {
        MovementEffectHandler.applyCustomHover(player, durationTicks, flySpeed, safeFall, true);
    }

    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall, boolean cancelOnSneak) {
        MovementEffectHandler.applyCustomHover(player, durationTicks, flySpeed, safeFall, cancelOnSneak);
    }

    public static void removeCustomHover(Player player) {
        MovementEffectHandler.removeCustomHover(player, true);
    }

    public static void removeCustomHover(Player player, boolean grantSafeFall) {
        MovementEffectHandler.removeCustomHover(player, grantSafeFall);
    }

    public static void grantTemporarySafeFall(Player player, int durationTicks) {
        MovementEffectHandler.grantTemporarySafeFall(player, durationTicks);
    }

    public static boolean hasVisualSlowIcon(Player player) {
        return MovementEffectHandler.hasVisualSlowIcon(player);
    }

    public static double compensateVisualSlowIcon(Player player, double desiredBaseSpeed) {
        return MovementEffectHandler.compensateVisualSlowIcon(player, desiredBaseSpeed);
    }

    // =========================================================================
    // KHỐI 5: TRUE DAMAGE, ANTI-HEAL (DELEGATE), CLEANSE & CLEANUP
    // =========================================================================
    public static void applyTrueDamage(LivingEntity target, double amount) {
        applyTrueDamage(target, amount, null, false);
    }

    public static void applyTrueDamage(LivingEntity target, double amount, LivingEntity attacker) {
        applyTrueDamage(target, amount, attacker, false);
    }

    public static void applyTrueDamage(LivingEntity target, double amount, LivingEntity attacker, boolean ignoreShield) {
        if (target == null || !Double.isFinite(amount) || amount <= 0.0 || target.isDead() || !target.isValid()) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null) return;

        if (target instanceof Player victim) {
            if (!victim.isOnline() || LightSpiritProfile.isTotemInvulnerable(victim)) return;
            CombatManager.DamageContext ctx = buildTrueDamageContext(attacker, ignoreShield);
            withSkillDamageLock(attacker, core, () -> CombatManager.applyDamageToPlayer(victim, amount, ctx));
            return;
        }

        if (target.isInvulnerable() || !ensureLifecycle(core)) return;

        UUID targetId = target.getUniqueId();
        TrueDamageProbe probe = new TrueDamageProbe();
        TrueDamageProbe prevProbe = TRUE_DAMAGE_PROBES.put(targetId, probe);
        int prevNoDmg = target.getNoDamageTicks();
        int maxNoDmg = target.getMaximumNoDamageTicks();
        double beforeHp = target.getHealth();

        withSkillDamageLock(attacker, core, () -> {
            try {
                target.setNoDamageTicks(0);
                if (attacker != null) target.damage(0.0001, attacker);
                else target.damage(0.0001);
            } finally {
                if (prevProbe != null) TRUE_DAMAGE_PROBES.put(targetId, prevProbe);
                else TRUE_DAMAGE_PROBES.remove(targetId);
                if (!target.isDead() && target.getNoDamageTicks() <= maxNoDmg) {
                    target.setNoDamageTicks(prevNoDmg);
                }
            }
        });

        if (probe.fired && !probe.cancelled && !target.isDead() && target.isValid()) {
            target.setHealth(Math.min(target.getHealth(), Math.max(0.0, beforeHp - amount)));
        }
    }

    public static void applyAntiHeal(LivingEntity target, int durationTicks) {
        AntiHealHandler.apply(target, durationTicks);
    }

    public static AntiHealResult tryApplyOrRefreshAntiHeal(
            LivingEntity target,
            int durationTicks,
            int maxRefreshes,
            long maxTotalMs,
            long immunityMs
    ) {
        return AntiHealHandler.tryApplyOrRefresh(target, durationTicks, maxRefreshes, maxTotalMs, immunityMs);
    }

    public static boolean isAntiHealActive(LivingEntity target) {
        return AntiHealHandler.isActive(target);
    }

    public static boolean isAntiHealImmune(LivingEntity target) {
        return AntiHealHandler.isImmune(target);
    }

    public static boolean isAntiHealRefreshCapped(LivingEntity target, int maxRefreshes) {
        return AntiHealHandler.isRefreshCapped(target, maxRefreshes);
    }

    public static long getAntiHealExpire(LivingEntity target) {
        return AntiHealHandler.getExpire(target);
    }

    public static void applyAntiHealSilent(LivingEntity target, long expireMs) {
        AntiHealHandler.applySilent(target, expireMs);
    }

    public static void restoreAntiHealIfMatches(LivingEntity target, long expectedExpireMs, long restoreExpireMs) {
        AntiHealHandler.restoreIfMatches(target, expectedExpireMs, restoreExpireMs);
    }

    public static double reduceAntiHealDuration(LivingEntity target, double ratio, long flatMs) {
        return AntiHealHandler.reduceDuration(target, ratio, flatMs);
    }

    public static boolean clearCleanseableAntiHeal(LivingEntity target) {
        return AntiHealHandler.clearCleanseable(target, true);
    }

    public static boolean isHealingBlocked(LivingEntity target) {
        if (target == null) return false;
        if (target.hasMetadata(META_TRUE_HEAL_PRIORITY)) {
            if (System.currentTimeMillis() < LegacyMeta.getLong(target, META_TRUE_HEAL_PRIORITY)) return false;
            RPGCore core = RPGCore.getInstance();
            if (core != null) target.removeMetadata(META_TRUE_HEAL_PRIORITY, core);
        }
        // Chặn hồi phục trực tiếp khi Player đang dính WITHER custom
        if (target instanceof Player && CustomEffectHandler.hasEffect(target, CustomEffectType.WITHER)) {
            return true;
        }
        return AntiHealHandler.isActive(target);
    }

    public static void cleanseNegativeEffects(LivingEntity target) {
        cleanseNegativeEffects(target, false);
    }

    public static void cleanseNegativeEffects(LivingEntity target, boolean removeResistableRoot) {
        if (target == null) return;
        if (removeResistableRoot) removeResistableRoot(target);

        boolean rooted = isRooted(target);
        for (EffectSpec spec : EFFECT_CATALOG.values()) {
            if (!spec.cleanseable()) continue;
            if (rooted && PotionEffectType.SLOWNESS.equals(spec.type())) continue;
            if (spec.customType() == null && target.hasPotionEffect(spec.type())) {
                target.removePotionEffect(spec.type());
            }
        }

        // Chỉ gỡ DEBUFF custom (giữ nguyên toàn bộ buff custom)
        CustomEffectHandler.cleanseNegativeEffects(target);
        target.setFireTicks(0);
        clearSlow(target);
        AntiHealHandler.clearCleanseable(target, false);
    }

    public static String cleanseRandomDebuff(LivingEntity target) {
        if (target == null) return null;
        UUID uuid = target.getUniqueId();
        long now = System.currentTimeMillis();
        boolean rooted = isRooted(target);
        boolean hasVisualSlow = (target instanceof Player p) && MovementEffectHandler.hasVisualSlowIcon(p);

        List<CleanseCandidate> candidates = new ArrayList<>();

        for (PotionEffect eff : target.getActivePotionEffects()) {
            PotionEffectType type = eff.getType();
            if ((hasVisualSlow || rooted) && PotionEffectType.SLOWNESS.equals(type)) continue;
            EffectSpec spec = getEffectSpec(type);
            if (spec != null && spec.group() == EffectGroup.DEBUFF && spec.cleanseable()) {
                candidates.add(new CleanseCandidate(spec.displayName(), () -> target.removePotionEffect(type)));
            }
        }

        if (!rooted && MovementEffectHandler.hasActiveSlow(uuid, now)) {
            candidates.add(new CleanseCandidate("Làm Chậm", () -> clearSlow(target)));
        }

        Map<CustomEffectType, CustomEffectHandler.ActiveCustomEffect> customs = CustomEffectHandler.getSnapshot(uuid);
        for (var entry : customs.entrySet()) {
            CustomEffectType cType = entry.getKey();
            if (cType.isBuff() || entry.getValue().isExpired(now)) continue;
            EffectSpec spec = getEffectSpec(cType.getVanillaType());
            if (spec == null || !spec.cleanseable()) continue;
            candidates.add(new CleanseCandidate(
                    cType.getDisplayName(),
                    () -> CustomEffectHandler.removeEffect(target, cType)
            ));
        }

        if (candidates.isEmpty()) return null;
        CleanseCandidate chosen = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        chosen.action().run();
        return chosen.name();
    }

    public static void cleanupPlayer(Player player) {
        if (player == null) return;
        CustomEffectHandler.cleanupPlayer(player);
        AntiHealHandler.clear(player, true);
        MovementEffectHandler.cleanupEntity(player, true);
        TRUE_DAMAGE_PROBES.remove(player.getUniqueId());
    }

    // =========================================================================
    // HELPERS & CẦU NỐI METADATA LIÊN CLASS (DEPRECATED ISOLATION)
    // =========================================================================
    private static double vanillaSlowFraction(int amplifier) {
        return VANILLA_SLOW_PER_TIER * (Math.max(0, amplifier) + 1);
    }

    private static void clearMovementSlowOnMilk(LivingEntity target) {
        MovementEffectHandler.removeVisualSlowIcon(target.getUniqueId());
        if (target instanceof Player p) {
            MovementEffectHandler.clearSlowStateOnly(p);
        }
    }

    private static CombatManager.DamageContext buildTrueDamageContext(LivingEntity attacker, boolean ignoreShield) {
        if (ignoreShield) {
            return CombatManager.DamageContext.of(
                    attacker,
                    CombatManager.DamageFlag.IGNORE_DEFENSE,
                    CombatManager.DamageFlag.UNAVOIDABLE,
                    CombatManager.DamageFlag.IGNORE_SHIELD,
                    CombatManager.DamageFlag.NO_THORNS
            );
        }
        return CombatManager.DamageContext.of(
                attacker,
                CombatManager.DamageFlag.IGNORE_DEFENSE,
                CombatManager.DamageFlag.UNAVOIDABLE,
                CombatManager.DamageFlag.NO_THORNS
        );
    }

    private static void withSkillDamageLock(LivingEntity attacker, RPGCore core, Runnable action) {
        Player atkPlayer = (attacker instanceof Player p) ? p : null;
        boolean hadLock = (atkPlayer != null) && atkPlayer.hasMetadata(META_SKILL_DAMAGE_LOCK);
        if (atkPlayer != null && !hadLock) {
            LegacyMeta.set(atkPlayer, core, META_SKILL_DAMAGE_LOCK, true);
        }
        try {
            action.run();
        } finally {
            if (atkPlayer != null && !hadLock) {
                atkPlayer.removeMetadata(META_SKILL_DAMAGE_LOCK, core);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static final class LegacyMeta {
        private LegacyMeta() {}

        static void set(LivingEntity entity, RPGCore core, String key, Object value) {
            entity.setMetadata(key, new FixedMetadataValue(core, value));
        }

        static long getLong(LivingEntity entity, String key) {
            if (!entity.hasMetadata(key)) return 0L;
            List<MetadataValue> meta = entity.getMetadata(key);
            return !meta.isEmpty() ? meta.getFirst().asLong() : 0L;
        }

        static double getMobEffectResist(LivingEntity entity) {
            List<MetadataValue> meta = entity.getMetadata(META_EFFECT_RESISTANCE);
            return !meta.isEmpty() ? meta.getFirst().asDouble() : 0.0;
        }

        static double getResonanceEffectResist(Player player) {
            if (!player.hasMetadata(META_RESONANCE_STATS)) return 0.0;
            List<MetadataValue> meta = player.getMetadata(META_RESONANCE_STATS);
            if (!meta.isEmpty() && meta.getFirst().value() instanceof Map<?, ?> rawMap) {
                Object er = rawMap.get("EffectResistance");
                if (er instanceof Number num) return num.doubleValue();
            }
            return 0.0;
        }
    }
}