package vn.minecraft.rPGCore.managers;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.LightSpiritProfile;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class StatusEffectManager {

    private static final double EPS = 1e-6;

    // Stat keys (khớp RPGPlayer.getTotalStatsMap() và CombatManager)
    public static final String STAT_MOVE_SPEED = "Tốc độ di chuyển";
    public static final String STAT_DODGE = "Tỉ lệ né tránh";

    // Cross-class metadata contracts (giữ tạm cho PlayerListener / CombatManager / Skill cũ)
    private static final String META_HOVERING = "RPGCore_Hovering";
    private static final String META_NO_SNEAK_CANCEL = "RPGCore_NoSneakCancel";
    private static final String META_SAFE_FALL = "RPGCore_SafeFall";
    private static final String META_SAFE_FALL_EXPIRE = "RPGCore_SafeFall_Expire";
    private static final String META_TRUE_HEAL_PRIORITY = "RPG_True_Heal_Priority";
    private static final String META_SKILL_DAMAGE_LOCK = "Skill_Damage_Lock";
    private static final String META_IMMUNE_TO_CC = "Immune_To_CC";
    private static final String META_RESONANCE_STATS = "Resonance_Stats";
    private static final String META_EFFECT_RESISTANCE = "Effect_Resistance";
    private static final String META_SUMMONER_PET = "Summoner_Pet";
    private static final double MAX_TOTAL_SLOW_PCT = 90.0; // Khớp trần Mob SLOWNESS amp 5 (-90%)

    private static final String SLOW_KEY_MOB_VANILLA = "mob:slowness";
    private static final double VANILLA_SLOW_ICON_COMP = 0.85; // amp 0 = -15% tốc
    private static final Set<UUID> INTERNAL_VANILLA_BYPASS = new HashSet<>();
    private static final Set<UUID> VISUAL_SLOW_ICONS = new HashSet<>();

    // =========================================================================
    // KHỐI 1: PHÂN NHÓM TOÀN BỘ EFFECT MINECRAFT & QUY ĐỔI VANILLA -> RPG
    // =========================================================================
    public enum EffectGroup {
        BUFF,            // Hiệu ứng có lợi giữ nguyên cơ chế Vanilla
        DEBUFF,          // Hiệu ứng bất lợi giữ nguyên Vanilla (áp dụng Kháng hiệu ứng)
        RPG_OVERRIDE,    // Hiệu ứng bị chặn gốc và thay bằng logic RPGCore
        SPECIAL_VANILLA, // Hiệu ứng đặc thù giữ nguyên (LEVITATION, GLOWING, OMEN...)
        OTHER            // Dự phòng cho effect mới trong tương lai
    }

    public enum CustomEffectType {
        WEAKNESS(PotionEffectType.WEAKNESS, "Suy Nhược"),
        INFESTED(PotionEffectType.INFESTED, "Ký Sinh"),
        OOZING(PotionEffectType.OOZING, "Nhớt Axit"),
        WEAVING(PotionEffectType.WEAVING, "Trói Tơ"),
        WIND_CHARGED(PotionEffectType.WIND_CHARGED, "Tụ Khí Bộc Phá");

        private final PotionEffectType vanillaType;
        private final String displayName;

        CustomEffectType(PotionEffectType vanillaType, String displayName) {
            this.vanillaType = vanillaType;
            this.displayName = displayName;
        }

        public PotionEffectType getVanillaType() {
            return vanillaType;
        }

        public String getDisplayName() {
            return displayName;
        }

        public static CustomEffectType fromVanilla(PotionEffectType type) {
            EffectSpec spec = getEffectSpec(type);
            return (spec != null) ? spec.customType() : null;
        }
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

    private static final Map<PotionEffectType, EffectSpec> EFFECT_CATALOG = new HashMap<>();

    static {
        // 1. Nhóm BUFF (giữ nguyên Vanilla)
        reg(PotionEffectType.SPEED, EffectGroup.BUFF, null, false, "Tăng Tốc");
        reg(PotionEffectType.HASTE, EffectGroup.BUFF, null, false, "Đào Nhanh");
        reg(PotionEffectType.STRENGTH, EffectGroup.BUFF, null, false, "Sức Mạnh");
        reg(PotionEffectType.INSTANT_HEALTH, EffectGroup.BUFF, null, false, "Hồi Máu Tức Thì");
        reg(PotionEffectType.JUMP_BOOST, EffectGroup.BUFF, null, false, "Bật Nhảy");
        reg(PotionEffectType.REGENERATION, EffectGroup.BUFF, null, false, "Hồi Phục");
        reg(PotionEffectType.RESISTANCE, EffectGroup.BUFF, null, false, "Đề Kháng");
        reg(PotionEffectType.FIRE_RESISTANCE, EffectGroup.BUFF, null, false, "Kháng Lửa");
        reg(PotionEffectType.WATER_BREATHING, EffectGroup.BUFF, null, false, "Thở Dưới Nước");
        reg(PotionEffectType.INVISIBILITY, EffectGroup.BUFF, null, false, "Tàng Hình");
        reg(PotionEffectType.NIGHT_VISION, EffectGroup.BUFF, null, false, "Nhìn Trong Đêm");
        reg(PotionEffectType.HEALTH_BOOST, EffectGroup.BUFF, null, false, "Tăng Sinh Lực");
        reg(PotionEffectType.ABSORPTION, EffectGroup.BUFF, null, false, "Hấp Thụ"); // TUYỆT ĐỐI GIỮ (vẽ tim vàng giáp ảo)
        reg(PotionEffectType.SATURATION, EffectGroup.BUFF, null, false, "No Đủ");
        reg(PotionEffectType.LUCK, EffectGroup.BUFF, null, false, "May Mắn");
        reg(PotionEffectType.SLOW_FALLING, EffectGroup.BUFF, null, false, "Rơi Chậm");
        reg(PotionEffectType.CONDUIT_POWER, EffectGroup.BUFF, null, false, "Sức Mạnh Thủy Cung");
        reg(PotionEffectType.DOLPHINS_GRACE, EffectGroup.BUFF, null, false, "Uyển Chuyển");
        reg(PotionEffectType.HERO_OF_THE_VILLAGE, EffectGroup.BUFF, null, false, "Anh Hùng Làng");

        // 2. Nhóm DEBUFF Vanilla (cleanseable = true, trừ INSTANT_DAMAGE)
        reg(PotionEffectType.SLOWNESS, EffectGroup.DEBUFF, null, true, "Làm Chậm");
        reg(PotionEffectType.MINING_FATIGUE, EffectGroup.DEBUFF, null, true, "Mệt Mỏi");
        reg(PotionEffectType.INSTANT_DAMAGE, EffectGroup.DEBUFF, null, false, "Sát Thương Tức Thì");
        reg(PotionEffectType.NAUSEA, EffectGroup.DEBUFF, null, true, "Buồn Nôn");
        reg(PotionEffectType.BLINDNESS, EffectGroup.DEBUFF, null, true, "Mù Lòa");
        reg(PotionEffectType.HUNGER, EffectGroup.DEBUFF, null, true, "Đói Khát");
        reg(PotionEffectType.POISON, EffectGroup.DEBUFF, null, true, "Trúng Độc");
        reg(PotionEffectType.WITHER, EffectGroup.DEBUFF, null, true, "Héo Úa");
        reg(PotionEffectType.DARKNESS, EffectGroup.DEBUFF, null, true, "Bóng Tối");
        reg(PotionEffectType.UNLUCK, EffectGroup.DEBUFF, null, true, "Xui Xẻo");
        reg(PotionEffectType.BAD_OMEN, EffectGroup.DEBUFF, null, true, "Điềm Gở");

        // 3. Nhóm RPG_OVERRIDE (5 hiệu ứng chặn gốc & thay cơ chế RPGCore theo thiết kế v3.0)
        reg(PotionEffectType.WEAKNESS, EffectGroup.RPG_OVERRIDE, CustomEffectType.WEAKNESS, true, "Suy Nhược");
        reg(PotionEffectType.INFESTED, EffectGroup.RPG_OVERRIDE, CustomEffectType.INFESTED, true, "Ký Sinh");
        reg(PotionEffectType.OOZING, EffectGroup.RPG_OVERRIDE, CustomEffectType.OOZING, true, "Nhớt Axit");
        reg(PotionEffectType.WEAVING, EffectGroup.RPG_OVERRIDE, CustomEffectType.WEAVING, true, "Trói Tơ");
        reg(PotionEffectType.WIND_CHARGED, EffectGroup.RPG_OVERRIDE, CustomEffectType.WIND_CHARGED, true, "Tụ Khí Bộc Phá");

        // 4. Nhóm SPECIAL_VANILLA (giữ nguyên cơ chế Vanilla, không override)
        reg(PotionEffectType.LEVITATION, EffectGroup.SPECIAL_VANILLA, null, false, "Bay Lên");
        reg(PotionEffectType.GLOWING, EffectGroup.SPECIAL_VANILLA, null, false, "Phát Sáng");
        reg(PotionEffectType.RAID_OMEN, EffectGroup.SPECIAL_VANILLA, null, false, "Điềm Báo Công Kích");
        reg(PotionEffectType.TRIAL_OMEN, EffectGroup.SPECIAL_VANILLA, null, false, "Điềm Báo Thử Thách");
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
        return getEffectGroup(type) == EffectGroup.BUFF;
    }

    public static boolean isDebuff(PotionEffectType type) {
        EffectGroup group = getEffectGroup(type);
        return group == EffectGroup.DEBUFF || group == EffectGroup.RPG_OVERRIDE;
    }

    public static boolean isOverridden(PotionEffectType type) {
        return getEffectGroup(type) == EffectGroup.RPG_OVERRIDE;
    }

    /** Đếm tổng debuff đang dính (gồm cả DEBUFF Vanilla và hiệu ứng custom override). */
    public static int countActiveDebuffs(LivingEntity target) {
        if (target == null) return 0;
        UUID uuid = target.getUniqueId();
        int count = 0;
        boolean hasVisualSlow = (target instanceof Player) && VISUAL_SLOW_ICONS.contains(uuid);

        for (PotionEffect effect : target.getActivePotionEffects()) {
            if (hasVisualSlow && PotionEffectType.SLOWNESS.equals(effect.getType())) continue;
            if (getEffectGroup(effect.getType()) == EffectGroup.DEBUFF) count++;
        }

        Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
        if (slows != null && !slows.isEmpty()) {
            long now = System.currentTimeMillis();
            for (TimedSlow s : slows.values()) {
                if (!s.isExpired(now)) count++;
            }
        }

        EnumMap<CustomEffectType, ActiveCustomEffect> customs = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (customs != null && !customs.isEmpty()) {
            long now = System.currentTimeMillis();
            for (CustomEffectType type : new ArrayList<>(customs.keySet())) {
                if (getValidEffect(customs, type, now) != null) count++;
            }
        }
        return count;
    }

    // =========================================================================
    // KHỐI 2: STATE MAPS, LISTENER HỢP NHẤT & HOOK COMBATMANAGER
    // =========================================================================
    private static final class TimedSpeed {
        final String sourceKey;
        final int skillLevel;
        final UUID casterId;
        final double pctPts;
        final long expireAt;
        BukkitTask clearTask;

        TimedSpeed(String sourceKey, int skillLevel, UUID casterId, double pctPts, long expireAt) {
            this.sourceKey = sourceKey;
            this.skillLevel = skillLevel;
            this.casterId = casterId;
            this.pctPts = pctPts;
            this.expireAt = expireAt;
        }

        boolean isExpired(long now) {
            return now >= expireAt;
        }

        void cancelTask() {
            if (clearTask != null) {
                clearTask.cancel();
                clearTask = null;
            }
        }
    }

    private static final class TimedSlow {
        final String sourceKey;
        final int skillLevel;
        final UUID casterId;
        final double slowFraction;
        final long expireAt;
        BukkitTask clearTask;

        TimedSlow(String sourceKey, int skillLevel, UUID casterId, double slowFraction, long expireAt) {
            this.sourceKey = sourceKey;
            this.skillLevel = skillLevel;
            this.casterId = casterId;
            this.slowFraction = slowFraction;
            this.expireAt = expireAt;
        }

        boolean isExpired(long now) {
            return now >= expireAt;
        }

        void cancelTask() {
            if (clearTask != null) {
                clearTask.cancel();
                clearTask = null;
            }
        }
    }

    private static final class RootState {
        long expireAt;
        boolean forced;
        final float origWalkSpeed;
        BukkitTask task;

        RootState(long expireAt, boolean forced, float origWalkSpeed) {
            this.expireAt = expireAt;
            this.forced = forced;
            this.origWalkSpeed = origWalkSpeed;
        }

        void cancelTask() {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
    }

    private static final class AntiHealState {
        long startAt;
        long expireAt;
        int refreshedCount;
        long pendingImmunityMs;
        long immuneUntil;
        boolean cleanseable = true;
        BukkitTask endTask;

        void cancelTask() {
            if (endTask != null) {
                endTask.cancel();
                endTask = null;
            }
        }

        void clearActive() {
            startAt = 0L;
            expireAt = 0L;
            refreshedCount = 0;
            pendingImmunityMs = 0L;
            cancelTask();
        }
    }

    private static final class ActiveCustomEffect {
        int amplifier;
        long expireAt; // Long.MAX_VALUE = vô hạn
        UUID attackerId;
        boolean pulseToggle;

        ActiveCustomEffect(int amplifier, long expireAt, UUID attackerId) {
            this.amplifier = Math.max(0, amplifier);
            this.expireAt = expireAt;
            this.attackerId = attackerId;
        }

        int getTier() {
            return amplifier + 1;
        }

        boolean isExpired(long now) {
            return expireAt != Long.MAX_VALUE && now >= expireAt;
        }
    }

    private static final class TrueDamageProbe {
        boolean fired;
        boolean cancelled;
    }

    public enum AntiHealResult {
        APPLIED,
        REFRESHED,
        BLOCKED_IMMUNE,
        BLOCKED_MAX_REFRESH
    }

    private static final Map<UUID, Map<String, TimedSpeed>> SKILL_SPEED_BUFFS = new HashMap<>();
    private static final Map<UUID, Map<String, TimedSlow>> ACTIVE_SLOWS = new HashMap<>();
    private static final Map<UUID, RootState> ACTIVE_ROOTS = new HashMap<>();
    private static final Map<UUID, AntiHealState> ACTIVE_ANTI_HEALS = new HashMap<>();
    private static final Map<UUID, EnumMap<CustomEffectType, ActiveCustomEffect>> ACTIVE_CUSTOM_EFFECTS = new HashMap<>();
    private static final Map<UUID, TrueDamageProbe> TRUE_DAMAGE_PROBES = new HashMap<>();

    private static Object cachedRootCoreRef;
    private static NamespacedKey cachedRootKbKey;
    private static boolean lifecycleRegistered;
    private static BukkitTask customEffectTask;
    private static long customTickCount;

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
            UUID uuid = target.getUniqueId();
            if (INTERNAL_VANILLA_BYPASS.contains(uuid)) return;

            if (event.getCause() == EntityPotionEffectEvent.Cause.MILK
                    && (event.getAction() == EntityPotionEffectEvent.Action.CLEARED
                    || event.getAction() == EntityPotionEffectEvent.Action.REMOVED)) {
                if (hasAnyCustomEffect(target)) {
                    clearAllCustomEffects(target);
                }
                VISUAL_SLOW_ICONS.remove(uuid);
                if (target instanceof Player p) {
                    clearSlowStateOnly(p);
                }
                return;
            }

            if (event.getAction() != EntityPotionEffectEvent.Action.ADDED
                    && event.getAction() != EntityPotionEffectEvent.Action.CHANGED) {
                return;
            }

            PotionEffect next = event.getNewEffect();
            if (next == null) return;

            if (target instanceof Player p && PotionEffectType.SLOWNESS.equals(next.getType())) {
                event.setCancelled(true);
                if (ACTIVE_ROOTS.containsKey(uuid)) return;

                int rawDuration = next.getDuration();
                if (rawDuration == 0) return;
                // Hỗ trợ cả hiệu ứng vô hạn (-1) bằng giới hạn an toàn 10 phút, hoặc có thể mở rộng Long.MAX_VALUE
                int safeDuration = (rawDuration == -1) ? (20 * 600) : rawDuration;
                double slowFraction = 0.15 * (next.getAmplifier() + 1);
                applySlow(p, EffectSource.debuff(SLOW_KEY_MOB_VANILLA, 0, null), safeDuration, slowFraction, next.getAmplifier());
                return;
            }

            CustomEffectType custom = CustomEffectType.fromVanilla(next.getType());
            if (custom == null) return;

            event.setCancelled(true);
            applyCustomEffect(target, custom, next.getDuration(), next.getAmplifier(), null);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onEntityDeath(EntityDeathEvent event) {
            LivingEntity dead = event.getEntity();
            handleInfestedDeath(dead);

            UUID uuid = dead.getUniqueId();
            ACTIVE_CUSTOM_EFFECTS.remove(uuid);
            TRUE_DAMAGE_PROBES.remove(uuid);

            Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.remove(uuid);
            if (speeds != null) speeds.values().forEach(TimedSpeed::cancelTask);

            Map<String, TimedSlow> slows = ACTIVE_SLOWS.remove(uuid);
            if (slows != null) slows.values().forEach(TimedSlow::cancelTask);

            clearAntiHeal(dead, true);

            if (ACTIVE_ROOTS.containsKey(uuid)) {
                removeAbsoluteRoot(dead);
            }
            if (dead instanceof Player p && p.hasMetadata(META_HOVERING)) {
                removeCustomHover(p, false);
            }
            VISUAL_SLOW_ICONS.remove(uuid);
            INTERNAL_VANILLA_BYPASS.remove(uuid);
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPlayerQuit(PlayerQuitEvent event) {
            cleanupPlayer(event.getPlayer());
        }
    };

    static {
        CombatManager.registerStatModifier((player, stats) -> {
            if (player == null || stats == null) return;
            long now = System.currentTimeMillis();
            UUID uuid = player.getUniqueId();

            // 1. Buff tốc độ từ skill (applySpeed - cộng dồn khác sourceKey)
            Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.get(uuid);
            if (speeds != null && !speeds.isEmpty()) {
                double totalSpeed = 0.0;
                var it = speeds.entrySet().iterator();
                while (it.hasNext()) {
                    TimedSpeed s = it.next().getValue();
                    if (s.isExpired(now)) {
                        s.cancelTask();
                        it.remove();
                    } else {
                        totalSpeed += s.pctPts;
                    }
                }
                if (speeds.isEmpty()) SKILL_SPEED_BUFFS.remove(uuid);
                if (totalSpeed > 0.0) {
                    stats.put(STAT_MOVE_SPEED, stats.getOrDefault(STAT_MOVE_SPEED, 0.0) + totalSpeed);
                }
            }

            // 2. Slow thông thường (applySlow - cộng dồn khác sourceKey, kẹp trần 90%)
            Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
            if (slows != null && !slows.isEmpty()) {
                double totalSlow = 0.0;
                var it = slows.entrySet().iterator();
                while (it.hasNext()) {
                    TimedSlow s = it.next().getValue();
                    if (s.isExpired(now)) {
                        s.cancelTask();
                        it.remove();
                    } else {
                        totalSlow += (s.slowFraction * 100.0);
                    }
                }
                if (slows.isEmpty()) ACTIVE_SLOWS.remove(uuid);
                if (totalSlow > 0.0) {
                    totalSlow = Math.min(MAX_TOTAL_SLOW_PCT, totalSlow);
                    stats.put(STAT_MOVE_SPEED, stats.getOrDefault(STAT_MOVE_SPEED, 0.0) - totalSlow);
                }
            }

            // 3. Debuff chỉ số từ override Vanilla (OOZING, WEAVING)
            EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(uuid);
            if (effects == null || effects.isEmpty()) return;

            ActiveCustomEffect oozing = getValidEffect(effects, CustomEffectType.OOZING, now);
            if (oozing != null) {
                double slowPctPts = Math.min(35.0, 10.0 + (5.0 * oozing.amplifier));
                stats.put(STAT_MOVE_SPEED, stats.getOrDefault(STAT_MOVE_SPEED, 0.0) - slowPctPts);
            }

            ActiveCustomEffect weaving = getValidEffect(effects, CustomEffectType.WEAVING, now);
            if (weaving != null) {
                double slowPctPts = Math.min(45.0, 20.0 + (5.0 * weaving.amplifier));
                stats.put(STAT_MOVE_SPEED, stats.getOrDefault(STAT_MOVE_SPEED, 0.0) - slowPctPts);
                double dodgeLossPts = Math.min(50.0, 10.0 * weaving.getTier());
                stats.put(STAT_DODGE, stats.getOrDefault(STAT_DODGE, 0.0) - dodgeLossPts);
            }
        });

        CombatManager.registerCombatModifier(new CombatManager.ICombatModifier() {
            @Override
            public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity victim) {
                int weakTier = getCustomEffectTier(attacker, CustomEffectType.WEAKNESS);
                return (weakTier > 0) ? -Math.min(0.80, 0.10 * weakTier) : 0.0;
            }

            @Override
            public double getTargetArmorReductionPercentage(LivingEntity target) {
                int oozingTier = getCustomEffectTier(target, CustomEffectType.OOZING);
                return (oozingTier > 0) ? Math.min(0.50, 0.10 * oozingTier) : 0.0;
            }
        });
    }

    public static void init() {
        ensureLifecycle(RPGCore.getInstance());
    }

    public static void shutdown() {
        if (customEffectTask != null) {
            customEffectTask.cancel();
            customEffectTask = null;
        }
        for (UUID uuid : new ArrayList<>(ACTIVE_ROOTS.keySet())) {
            Entity e = Bukkit.getEntity(uuid);
            if (e instanceof LivingEntity le) {
                removeAbsoluteRoot(le);
            } else {
                RootState removed = ACTIVE_ROOTS.remove(uuid);
                if (removed != null) removed.cancelTask();
            }
        }
        for (Map<String, TimedSpeed> map : SKILL_SPEED_BUFFS.values()) {
            for (TimedSpeed speed : map.values()) speed.cancelTask();
        }
        for (Map<String, TimedSlow> map : ACTIVE_SLOWS.values()) {
            for (TimedSlow slow : map.values()) slow.cancelTask();
        }
        for (AntiHealState ah : ACTIVE_ANTI_HEALS.values()) ah.cancelTask();

        SKILL_SPEED_BUFFS.clear();
        ACTIVE_SLOWS.clear();
        ACTIVE_ROOTS.clear();
        ACTIVE_ANTI_HEALS.clear();
        ACTIVE_CUSTOM_EFFECTS.clear();
        TRUE_DAMAGE_PROBES.clear();
        VISUAL_SLOW_ICONS.clear();
        INTERNAL_VANILLA_BYPASS.clear();
        customTickCount = 0L;
        lifecycleRegistered = false;
        cachedRootCoreRef = null;
        cachedRootKbKey = null;
    }

    private static boolean ensureLifecycle(RPGCore core) {
        if (lifecycleRegistered) return true;
        if (core == null || !core.isEnabled()) return false;
        Bukkit.getPluginManager().registerEvents(LIFECYCLE_LISTENER, core);
        lifecycleRegistered = true;
        return true;
    }

    // =========================================================================
    // KHỐI 3: KHÁNG HIỆU ỨNG, APPLY EFFECT & CUSTOM OVERRIDE TASK
    // =========================================================================
    public static double getEffectResistance(LivingEntity target, PotionEffectType type) {
        if (target == null) return 0.0;
        double resistance = 0.0;

        if (target instanceof Player player) {
            RPGCore core = RPGCore.getInstance();
            RPGPlayer rpgPlayer = (core != null && core.getPlayerManager() != null)
                    ? core.getPlayerManager().getRPGPlayer(player.getUniqueId()) : null;
            if (rpgPlayer != null) {
                resistance = rpgPlayer.getTotalStatsMap().getOrDefault("Kháng hiệu ứng", 0.0);
                resistance += LegacyMeta.getResonanceEffectResist(player);

                if (rpgPlayer.hasSetBonus("swift", 4) && PotionEffectType.SLOWNESS.equals(type)) {
                    return 100.0;
                }
            }
        } else if (target.hasMetadata(META_EFFECT_RESISTANCE)) {
            resistance = LegacyMeta.getMobEffectResist(target);
        }

        return Math.max(0.0, Math.min(100.0, resistance));
    }

    public static void applyEffect(LivingEntity target, PotionEffectType type, int durationTicks, int amplifier) {
        if (target == null || type == null || durationTicks == 0 || durationTicks < -1) return;

        if (target instanceof Player && PotionEffectType.SLOWNESS.equals(type)) {
            int safeDuration = (durationTicks == -1) ? (20 * 600) : durationTicks;
            double slowFraction = 0.15 * (Math.max(0, amplifier) + 1);
            applySlow(target, EffectSource.debuff(SLOW_KEY_MOB_VANILLA, 0, null), safeDuration, slowFraction, amplifier);
            return;
        }

        double resistance = isBuff(type) ? 0.0 : getEffectResistance(target, type);
        if (resistance >= 100.0) {
            if (target instanceof Player && PotionEffectType.SLOWNESS.equals(type)) {
                target.sendMessage("§a§l[SWIFT] §fBạn đã miễn nhiễm với hiệu ứng!");
            }
            return;
        }

        int finalDuration = (durationTicks == -1)
                ? -1
                : (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration == -1 || finalDuration > 0) {
            target.addPotionEffect(new PotionEffect(type, finalDuration, amplifier));
        }
    }

    public static void applyCustomEffect(LivingEntity target, CustomEffectType type, int durationTicks, int amplifier) {
        applyCustomEffect(target, type, durationTicks, amplifier, null);
    }

    public static void applyCustomEffect(
            LivingEntity target,
            CustomEffectType type,
            int durationTicks,
            int amplifier,
            LivingEntity attacker
    ) {
        if (target == null || type == null || !target.isValid() || target.isDead()) return;
        if (durationTicks == 0 || durationTicks < -1) return;

        RPGCore core = RPGCore.getInstance();
        if (core == null || !ensureLifecycle(core)) return;

        double resistance = getEffectResistance(target, type.getVanillaType());
        if (resistance >= 100.0) {
            if (target instanceof Player p) {
                p.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng §e" + type.getDisplayName() + "§f!");
            }
            return;
        }

        long now = System.currentTimeMillis();
        long newExpire;
        if (durationTicks == -1) {
            newExpire = Long.MAX_VALUE;
        } else {
            int finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
            if (finalDuration <= 0) return;
            newExpire = now + (finalDuration * 50L);
        }

        int safeAmp = Math.max(0, amplifier);
        UUID attackerId = (attacker != null) ? attacker.getUniqueId() : null;
        EnumMap<CustomEffectType, ActiveCustomEffect> effects =
                ACTIVE_CUSTOM_EFFECTS.computeIfAbsent(target.getUniqueId(), k -> new EnumMap<>(CustomEffectType.class));
        ActiveCustomEffect existing = getValidEffect(effects, type, now);

        if (existing != null) {
            if (safeAmp < existing.amplifier) return;
            if (safeAmp == existing.amplifier && existing.expireAt == Long.MAX_VALUE) return;
            if (safeAmp == existing.amplifier && newExpire != Long.MAX_VALUE && newExpire <= existing.expireAt) return;
            existing.amplifier = safeAmp;
            existing.expireAt = newExpire;
            if (attackerId != null) existing.attackerId = attackerId;
        } else {
            effects.put(type, new ActiveCustomEffect(safeAmp, newExpire, attackerId));
        }

        if (target.hasPotionEffect(type.getVanillaType())) {
            target.removePotionEffect(type.getVanillaType());
        }

        if (type == CustomEffectType.OOZING || type == CustomEffectType.WEAVING) {
            if (target instanceof Player p) {
                refreshMoveSpeed(p);
            } else {
                applyMobOverrideSlow(target, type, safeAmp, (durationTicks == -1) ? 60 : Math.min(durationTicks, 60));
            }
        }

        ensureCustomEffectTask(core);
    }

    private static void applyMobOverrideSlow(LivingEntity mob, CustomEffectType type, int customAmp, int ticks) {
        if (ACTIVE_ROOTS.containsKey(mob.getUniqueId())) return;
        int slowAmp = (type == CustomEffectType.WEAVING) ? Math.min(2, 1 + customAmp) : Math.min(1, customAmp);
        PotionEffect existing = mob.getPotionEffect(PotionEffectType.SLOWNESS);
        if (existing != null && existing.getAmplifier() > slowAmp) return;
        mob.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, Math.max(20, ticks), slowAmp, false, false, false));
    }

    private static void ensureCustomEffectTask(RPGCore core) {
        if (customEffectTask != null && !customEffectTask.isCancelled()) return;
        if (core == null || !core.isEnabled()) return;

        customEffectTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (ACTIVE_CUSTOM_EFFECTS.isEmpty()) {
                    this.cancel();
                    customEffectTask = null;
                    return;
                }

                long now = System.currentTimeMillis();
                boolean runWindPulse = (++customTickCount % 2L == 0L);

                for (UUID uuid : new ArrayList<>(ACTIVE_CUSTOM_EFFECTS.keySet())) {
                    EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(uuid);
                    if (effects == null || effects.isEmpty()) {
                        ACTIVE_CUSTOM_EFFECTS.remove(uuid);
                        continue;
                    }

                    Entity entity = Bukkit.getEntity(uuid);
                    if (!(entity instanceof LivingEntity target) || !target.isValid() || target.isDead()) {
                        ACTIVE_CUSTOM_EFFECTS.remove(uuid);
                        continue;
                    }

                    boolean speedDirty = false;
                    for (CustomEffectType type : new ArrayList<>(effects.keySet())) {
                        ActiveCustomEffect state = effects.get(type);
                        if (state == null) continue;

                        if (state.isExpired(now)) {
                            effects.remove(type);
                            if (type == CustomEffectType.OOZING || type == CustomEffectType.WEAVING) speedDirty = true;
                            continue;
                        }

                        switch (type) {
                            case INFESTED -> tickInfested(target, state);
                            case OOZING -> {
                                if (!(target instanceof Player)) applyMobOverrideSlow(target, type, state.amplifier, 35);
                                spawnParticle(target.getWorld(), Particle.ITEM_SLIME, target.getLocation().add(0, 1.0, 0), 3, 0.3, 0.3, 0.3, 0.0);
                            }
                            case WEAVING -> {
                                if (!(target instanceof Player)) applyMobOverrideSlow(target, type, state.amplifier, 35);
                                spawnParticle(target.getWorld(), Particle.CLOUD, target.getLocation().add(0, 0.8, 0), 2, 0.25, 0.25, 0.25, 0.01);
                            }
                            case WIND_CHARGED -> {
                                if (runWindPulse) tickWindChargedPulse(target, state);
                            }
                            case WEAKNESS -> {
                                // Đã áp dụng qua CombatManager.ICombatModifier.getOutgoingDamageModifier
                            }
                        }

                        if (!target.isValid() || target.isDead()) break;
                    }

                    if (effects.isEmpty()) {
                        ACTIVE_CUSTOM_EFFECTS.remove(uuid);
                    }
                    if (speedDirty && target instanceof Player p && p.isOnline()) {
                        refreshMoveSpeed(p);
                    }
                }

                if (ACTIVE_CUSTOM_EFFECTS.isEmpty()) {
                    this.cancel();
                    customEffectTask = null;
                }
            }
        }.runTaskTimer(core, 20L, 20L);
    }

    private static void tickInfested(LivingEntity target, ActiveCustomEffect state) {
        if (!target.isValid() || target.isDead()) return;
        double maxHp = getMaxHealth(target);
        int tier = state.getTier();
        double dotDmg = Math.max(5.0, Math.min(80.0 * tier, maxHp * (0.01 + 0.005 * state.amplifier)));
        spawnParticle(target.getWorld(), Particle.SMOKE, target.getLocation().add(0, 1.0, 0), 4, 0.25, 0.3, 0.25, 0.02);
        applyTrueDamage(target, dotDmg, resolveLiving(state.attackerId), false);
    }

    private static void handleInfestedDeath(LivingEntity dead) {
        EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(dead.getUniqueId());
        if (effects == null) return;
        ActiveCustomEffect state = effects.remove(CustomEffectType.INFESTED);
        if (state == null || state.isExpired(System.currentTimeMillis())) return;

        double maxHp = getMaxHealth(dead);
        int tier = state.getTier();
        double burstDmg = Math.max(20.0, Math.min(180.0 * tier, maxHp * (0.04 + 0.02 * state.amplifier)));
        LivingEntity attacker = resolveLiving(state.attackerId);
        Player atkPlayer = (attacker instanceof Player p) ? p : null;

        Location center = dead.getLocation().clone().add(0, 0.8, 0);
        World world = dead.getWorld();
        spawnParticle(world, Particle.SMOKE, center, 16, 0.8, 0.5, 0.8, 0.05);
        spawnParticle(world, Particle.CRIT, center, 12, 0.9, 0.4, 0.9, 0.08);
        world.playSound(center, Sound.ENTITY_SILVERFISH_DEATH, 0.9f, 0.7f);

        for (Entity e : world.getNearbyEntities(center, 3.5, 2.5, 3.5)) {
            if (!(e instanceof LivingEntity nearby) || nearby.getUniqueId().equals(dead.getUniqueId())) continue;
            if (!nearby.isValid() || nearby.isDead()) continue;
            if (atkPlayer != null && !CombatManager.canTarget(atkPlayer, nearby)) continue;
            applyTrueDamage(nearby, burstDmg, attacker, false);
        }
    }

    private static void tickWindChargedPulse(LivingEntity target, ActiveCustomEffect state) {
        if (!target.isValid() || target.isDead()) return;
        boolean pushOutward = state.pulseToggle;
        state.pulseToggle = !state.pulseToggle;

        Location center = target.getLocation().clone().add(0, 0.8, 0);
        World world = target.getWorld();
        double force = Math.min(0.85, 0.35 + (0.10 * state.amplifier));
        LivingEntity attacker = resolveLiving(state.attackerId);
        Player atkPlayer = (attacker instanceof Player p) ? p : null;

        spawnParticle(world, Particle.CLOUD, center, 10, 0.8, 0.3, 0.8, 0.04);
        world.playSound(center, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.55f, pushOutward ? 1.4f : 0.8f);

        for (Entity e : world.getNearbyEntities(center, 4.0, 2.5, 4.0)) {
            if (!(e instanceof LivingEntity nearby) || nearby.getUniqueId().equals(target.getUniqueId())) continue;
            if (!nearby.isValid() || nearby.isDead()) continue;
            if (atkPlayer != null && !CombatManager.canTarget(atkPlayer, nearby)) continue;
            if (target instanceof Player self && !CombatManager.canTarget(self, nearby)) continue;

            Vector dir = pushOutward
                    ? nearby.getLocation().toVector().subtract(target.getLocation().toVector())
                    : target.getLocation().toVector().subtract(nearby.getLocation().toVector());
            if (dir.lengthSquared() < EPS) continue;

            dir.normalize().multiply(force);
            dir.setY(Math.min(0.35, force * 0.45));
            nearby.setVelocity(calculateResistedVelocity(nearby, dir));
        }
    }

    public static boolean hasCustomEffect(LivingEntity target, CustomEffectType type) {
        return getCustomEffectTier(target, type) > 0;
    }

    public static boolean hasAnyCustomEffect(LivingEntity target) {
        if (target == null) return false;
        EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (effects == null || effects.isEmpty()) return false;
        long now = System.currentTimeMillis();
        for (CustomEffectType type : new ArrayList<>(effects.keySet())) {
            if (getValidEffect(effects, type, now) != null) return true;
        }
        return false;
    }

    public static int getCustomEffectAmplifier(LivingEntity target, CustomEffectType type) {
        if (target == null || type == null) return -1;
        EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (effects == null) return -1;
        ActiveCustomEffect state = getValidEffect(effects, type, System.currentTimeMillis());
        return (state != null) ? state.amplifier : -1;
    }

    public static int getCustomEffectTier(LivingEntity target, CustomEffectType type) {
        int amp = getCustomEffectAmplifier(target, type);
        return (amp >= 0) ? (amp + 1) : 0;
    }

    public static void removeCustomEffect(LivingEntity target, CustomEffectType type) {
        if (target == null || type == null) return;
        EnumMap<CustomEffectType, ActiveCustomEffect> effects = ACTIVE_CUSTOM_EFFECTS.get(target.getUniqueId());
        if (effects == null) return;
        if (effects.remove(type) != null && effects.isEmpty()) {
            ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
        }
        if ((type == CustomEffectType.OOZING || type == CustomEffectType.WEAVING) && target instanceof Player p) {
            refreshMoveSpeed(p);
        }
    }

    public static void clearAllCustomEffects(LivingEntity target) {
        if (target == null) return;
        EnumMap<CustomEffectType, ActiveCustomEffect> removed = ACTIVE_CUSTOM_EFFECTS.remove(target.getUniqueId());
        if (removed != null && target instanceof Player p
                && (removed.containsKey(CustomEffectType.OOZING) || removed.containsKey(CustomEffectType.WEAVING))) {
            refreshMoveSpeed(p);
        }
    }

    private static ActiveCustomEffect getValidEffect(
            EnumMap<CustomEffectType, ActiveCustomEffect> map,
            CustomEffectType type,
            long now
    ) {
        ActiveCustomEffect state = map.get(type);
        if (state == null) return null;
        if (state.isExpired(now)) {
            map.remove(type);
            return null;
        }
        return state;
    }

    // =========================================================================
    // KHỐI 4: LÀM CHẬM, TĂNG TỐC, KHÁNG CC / KÉO ĐẨY & ROOT (CRASH-SAFE)
    // =========================================================================
//    public static void applySpeed(Player p, int durationTicks, double speedPercent) {
//        applySpeed(p, EffectSource.buff("default", 0, null), durationTicks, speedPercent);
//    }

    public static void applySpeed(Player p, String sourceKey, int durationTicks, double speedPercent) {
        applySpeed(p, EffectSource.buff(sourceKey, 0, null), durationTicks, speedPercent);
    }

    public static void applySpeed(Player p, EffectSource source, int durationTicks, double speedPercent) {
        if (p == null || !p.isOnline() || durationTicks <= 0 || !Double.isFinite(speedPercent) || speedPercent <= 0.0) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        EffectSource safeSource = (source != null) ? source : EffectSource.buff("default", 0, null);
        UUID casterId = resolveCasterId(safeSource.caster());
        String storageKey = buildStorageKey(safeSource);
        long now = System.currentTimeMillis();
        long newExpire = now + (durationTicks * 50L);
        double pctPts = speedPercent * 100.0;
        UUID uuid = p.getUniqueId();

        Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.computeIfAbsent(uuid, k -> new HashMap<>());
        TimedSpeed existing = speeds.get(storageKey);
        if (existing != null && !existing.isExpired(now)) {
            if (pctPts < existing.pctPts - EPS) return;
            if (Math.abs(pctPts - existing.pctPts) <= EPS && newExpire <= existing.expireAt) return;
        }
        if (existing != null) existing.cancelTask();

        TimedSpeed next = new TimedSpeed(safeSource.key(), safeSource.skillLevel(), casterId, pctPts, newExpire);
        speeds.put(storageKey, next);
        refreshMoveSpeed(p);

        next.clearTask = new BukkitRunnable() {
            @Override
            public void run() {
                Map<String, TimedSpeed> map = SKILL_SPEED_BUFFS.get(uuid);
                if (map == null || map.get(storageKey) != next) return;
                map.remove(storageKey);
                if (map.isEmpty()) SKILL_SPEED_BUFFS.remove(uuid);
                if (p.isOnline()) refreshMoveSpeed(p);
            }
        }.runTaskLater(core, durationTicks + 1L);
    }

    public static void clearSpeed(Player p, EffectSource source) {
        if (p == null || source == null) return;
        clearSpeed(p, buildStorageKey(source));
    }

    public static void clearSpeed(Player p, String sourceKey) {
        if (p == null || sourceKey == null) return;
        UUID uuid = p.getUniqueId();
        Map<String, TimedSpeed> map = SKILL_SPEED_BUFFS.get(uuid);
        if (map == null) return;
        TimedSpeed removed = map.remove(sourceKey);
        if (removed != null) {
            removed.cancelTask();
            if (map.isEmpty()) SKILL_SPEED_BUFFS.remove(uuid);
            if (p.isOnline()) refreshMoveSpeed(p);
        }
    }

//    public static void applySlow(LivingEntity target, int durationTicks, double slowPercent, int mobAmplifier) {
//        applySlow(target, EffectSource.debuff("default", 0, null), durationTicks, slowPercent, mobAmplifier);
//    }

//    public static void applySlow(LivingEntity target, String sourceKey, int durationTicks, double slowPercent, int mobAmplifier) {
//        applySlow(target, EffectSource.debuff(sourceKey, 0, null), durationTicks, slowPercent, mobAmplifier);
//    }

    public static void applySlow(LivingEntity target, EffectSource source, int durationTicks, double slowPercent, int mobAmplifier) {
        if (target == null || durationTicks <= 0 || !Double.isFinite(slowPercent) || slowPercent <= 0.0) return;
        if (isImmuneToCC(target)) return; // Chặn chết/invalid, ACTIVE_ROOTS và META_IMMUNE_TO_CC

        EffectSource safeSource = (source != null) ? source : EffectSource.debuff("default", 0, null);
        // Lọc đồng minh / chủ Pet trước khi kiểm kháng để tránh spam tin nhắn miễn nhiễm lên đồng đội
        if (safeSource.hostile() && !canApplyHostileEffect(safeSource.caster(), target)) return;

        double resistance = getEffectResistance(target, PotionEffectType.SLOWNESS);
        if (resistance >= 100.0) {
            if (target instanceof Player) target.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Làm chậm!");
            return;
        }

        int finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration <= 0) return;

        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        UUID uuid = target.getUniqueId();
        UUID casterId = resolveCasterId(safeSource.caster());
        String storageKey = buildStorageKey(safeSource);

        if (target instanceof Player p) {
            long now = System.currentTimeMillis();
            long newExpire = now + (finalDuration * 50L);

            Map<String, TimedSlow> slows = ACTIVE_SLOWS.computeIfAbsent(uuid, k -> new HashMap<>());
            TimedSlow existing = slows.get(storageKey);
            if (existing != null && !existing.isExpired(now)) {
                if (slowPercent < existing.slowFraction - EPS) return;
                if (Math.abs(slowPercent - existing.slowFraction) <= EPS && newExpire <= existing.expireAt) return;
            }
            if (existing != null) existing.cancelTask();

            TimedSlow next = new TimedSlow(safeSource.key(), safeSource.skillLevel(), casterId, slowPercent, newExpire);
            slows.put(storageKey, next);
            syncVisualSlowIcon(p);
            refreshMoveSpeed(p);

            next.clearTask = new BukkitRunnable() {
                @Override
                public void run() {
                    Map<String, TimedSlow> map = ACTIVE_SLOWS.get(uuid);
                    if (map == null || map.get(storageKey) != next) return;
                    map.remove(storageKey);
                    if (map.isEmpty()) ACTIVE_SLOWS.remove(uuid);
                    if (p.isOnline()) {
                        syncVisualSlowIcon(p);
                        if (!ACTIVE_ROOTS.containsKey(uuid)) refreshMoveSpeed(p);
                    }
                }
            }.runTaskLater(core, finalDuration + 1L);
            return;
        }

        // Mob: Slow thuần không khóa cứng Boss (kẹp trần amp 5 = -90%)
        int safeMobAmp = Math.max(0, Math.min(5, mobAmplifier));
        PotionEffect existing = target.getPotionEffect(PotionEffectType.SLOWNESS);
        if (existing != null) {
            if (safeMobAmp < existing.getAmplifier()) return;
            if (safeMobAmp == existing.getAmplifier()
                    && (existing.getDuration() == -1 || finalDuration <= existing.getDuration())) return;
        }
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, finalDuration, safeMobAmp));
    }

    public static void clearSlow(LivingEntity target) {
        if (target == null) return;
        UUID uuid = target.getUniqueId();
        boolean rooted = ACTIVE_ROOTS.containsKey(uuid);

        if (target instanceof Player p) {
            Map<String, TimedSlow> removed = ACTIVE_SLOWS.remove(uuid);
            if (removed != null) {
                removed.values().forEach(TimedSlow::cancelTask);
            }
            syncVisualSlowIcon(p);
            if (!rooted && removed != null) refreshMoveSpeed(p);
        } else if (!rooted) {
            target.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }

    public static void clearSlow(LivingEntity target, EffectSource source) {
        if (target == null || source == null) return;
        clearSlow(target, buildStorageKey(source));
    }

    public static void clearSlow(LivingEntity target, String sourceKey) {
        if (target == null || sourceKey == null) return;
        if (!(target instanceof Player p)) {
            clearSlow(target);
            return;
        }
        UUID uuid = p.getUniqueId();
        Map<String, TimedSlow> map = ACTIVE_SLOWS.get(uuid);
        if (map == null) return;
        TimedSlow removed = map.remove(sourceKey);
        if (removed != null) {
            removed.cancelTask();
            if (map.isEmpty()) ACTIVE_SLOWS.remove(uuid);
            syncVisualSlowIcon(p);
            if (!ACTIVE_ROOTS.containsKey(uuid)) refreshMoveSpeed(p);
        }
    }

    /**
     * Áp dụng Thiêu đốt (Vanilla FireTicks) có tính Kháng hiệu ứng và miễn nhiễm CC.
     * @param target mục tiêu bị đốt
     * @param durationTicks thời gian đốt gốc (ticks)
     * @param stack nếu true sẽ cộng dồn thêm vào fireTicks hiện có; false sẽ lấy max (làm mới)
     */
    public static void applyBurn(LivingEntity target, int durationTicks, boolean stack) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;

        double resistance = getEffectResistance(target, null);
        if (resistance >= 100.0) {
            if (target instanceof Player p) {
                p.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Thiêu đốt!");
            }
            return;
        }

        int finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration <= 0) return;

        int current = Math.max(0, target.getFireTicks());
        int next = stack ? (current + finalDuration) : Math.max(current, finalDuration);
        target.setFireTicks(next);
    }

    public static void applyBurn(LivingEntity target, int durationTicks) {
        applyBurn(target, durationTicks, false);
    }

    public static boolean isImmuneToCC(LivingEntity target) {
        return target == null || !target.isValid() || target.isDead()
                || target.hasMetadata(META_IMMUNE_TO_CC) || ACTIVE_ROOTS.containsKey(target.getUniqueId());
    }

    public static double getCcVelocityMultiplier(LivingEntity target, double vanillaKbResist) {
        if (isImmuneToCC(target)) return 0.0;
        double kbFactor = Math.max(0.0, 1.0 - Math.max(0.0, Math.min(1.0, vanillaKbResist)));
        double effectFactor = Math.max(0.0, 1.0 - (getEffectResistance(target, null) / 100.0));
        return kbFactor * effectFactor;
    }

    public static Vector calculateResistedVelocity(LivingEntity target, Vector originalVelocity) {
        if (target == null || originalVelocity == null) return new Vector(0, 0, 0);
        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        double vanillaKb = (kbAttr != null && Double.isFinite(kbAttr.getValue())) ? kbAttr.getValue() : 0.0;
        return originalVelocity.clone().multiply(getCcVelocityMultiplier(target, vanillaKb));
    }

    public static void applyPullWithResistance(LivingEntity target, Location destination, double baseForce) {
        if (target == null || destination == null || target.isDead() || !target.isValid()) return;
        if (!target.getWorld().equals(destination.getWorld())) return;

        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        double vanillaKb = (kbAttr != null && Double.isFinite(kbAttr.getValue())) ? kbAttr.getValue() : 0.0;
        double effectiveness = getCcVelocityMultiplier(target, vanillaKb);
        if (effectiveness <= 0.01) return;

        Vector dir = destination.toVector().subtract(target.getLocation().toVector());
        if (dir.length() < 0.5) return;

        Vector velocity = dir.normalize().multiply(baseForce * effectiveness);
        velocity.setY(velocity.getY() + (0.3 * effectiveness));
        target.setVelocity(velocity);
    }

    public static void applyForcedRoot(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        applyRootInternal(target, durationTicks, true);
    }

    public static void applyResistableRoot(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;

        // Truyền null để CHỈ đọc Kháng hiệu ứng + Resonance (Set Swift 4 KHÔNG miễn Root)
        double resistance = getEffectResistance(target, null);
        if (resistance >= 100.0) {
            if (target instanceof Player player) {
                player.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Trói chân!");
            }
            return;
        }

        int finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration > 0) applyRootInternal(target, finalDuration, false);
    }

    /** Dùng khi caller đã tự tính finalDuration theo Kháng hiệu ứng (VD: FrostbiteManager). */
    public static void applyPreResistedRoot(LivingEntity target, int finalDurationTicks) {
        if (target == null || finalDurationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;
        applyRootInternal(target, finalDurationTicks, false);
    }

    private static void applyRootInternal(LivingEntity target, int durationTicks, boolean forced) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        UUID uuid = target.getUniqueId();
        VISUAL_SLOW_ICONS.remove(uuid);
        long now = System.currentTimeMillis();
        long newExpire = now + (durationTicks * 50L);

        RootState existing = ACTIVE_ROOTS.get(uuid);
        if (existing != null) {
            if (forced) existing.forced = true;
            existing.expireAt = Math.max(existing.expireAt, newExpire);
            int remainingTicks = Math.max(durationTicks, (int) Math.ceil((existing.expireAt - now) / 50.0));
            target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, remainingTicks, 250, false, false, false));
            runWithVanillaBypass(target, () ->
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, remainingTicks, 10, false, false, false)));
            return;
        }

        float origWalk = 0.2f;
        if (target instanceof Player player && player.getWalkSpeed() > 0.0f) {
            origWalk = player.getWalkSpeed();
        }
        RootState state = new RootState(newExpire, forced, origWalk);
        ACTIVE_ROOTS.put(uuid, state);

        target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, durationTicks, 250, false, false, false));
        runWithVanillaBypass(target, () ->
                target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, durationTicks, 10, false, false, false)));
        addTransientRootKb(target, core);

        if (target instanceof Player player) {
            player.setWalkSpeed(0f);
            player.setCollidable(false);
        }

        Location anchor = target.getLocation().clone();
        state.task = new BukkitRunnable() {
            @Override
            public void run() {
                if ((target instanceof Player p && !p.isOnline())
                        || !target.isValid() || target.isDead()
                        || ACTIVE_ROOTS.get(uuid) != state
                        || System.currentTimeMillis() >= state.expireAt) {
                    removeAbsoluteRoot(target);
                    this.cancel();
                    return;
                }

                target.setVelocity(new Vector(0, 0, 0));
                Location current = target.getLocation();
                if (anchor.getWorld() != null && anchor.getWorld().equals(current.getWorld())
                        && current.distanceSquared(anchor) > 0.01) {
                    Location tp = anchor.clone();
                    tp.setYaw(current.getYaw());
                    tp.setPitch(current.getPitch());
                    target.teleport(tp);
                }
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    public static boolean isRooted(LivingEntity target) {
        if (target == null) return false;
        RootState state = ACTIVE_ROOTS.get(target.getUniqueId());
        return state != null && System.currentTimeMillis() < state.expireAt;
    }

    public static boolean isForcedRooted(LivingEntity target) {
        if (target == null) return false;
        RootState state = ACTIVE_ROOTS.get(target.getUniqueId());
        return state != null && state.forced && System.currentTimeMillis() < state.expireAt;
    }

    public static void removeResistableRoot(LivingEntity target) {
        if (target == null || !isRooted(target) || isForcedRooted(target)) return;
        removeAbsoluteRoot(target);
    }

    public static void removeAbsoluteRoot(LivingEntity target) {
        if (target == null) return;
        RPGCore core = RPGCore.getInstance();
        RootState state = ACTIVE_ROOTS.remove(target.getUniqueId());
        if (core != null) removeTransientRootKb(target, core);
        if (state == null) return;

        state.cancelTask();
        removeHighJumpBoost(target);
        runWithVanillaBypass(target, () -> target.removePotionEffect(PotionEffectType.SLOWNESS));

        if (target instanceof Player player) {
            player.setWalkSpeed(state.origWalkSpeed > 0.0f ? state.origWalkSpeed : 0.2f);
            player.setCollidable(true);
            syncVisualSlowIcon(player);
            refreshMoveSpeed(player);
        }
    }

    private static NamespacedKey getRootKbKey(RPGCore core) {
        if (cachedRootKbKey == null || cachedRootCoreRef != core) {
            cachedRootCoreRef = core;
            cachedRootKbKey = new NamespacedKey(core, "rpg_root_kb");
        }
        return cachedRootKbKey;
    }

    private static void addTransientRootKb(LivingEntity target, RPGCore core) {
        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr == null) return;
        NamespacedKey key = getRootKbKey(core);
        for (AttributeModifier mod : kbAttr.getModifiers()) {
            if (key.equals(mod.getKey())) return;
        }
        kbAttr.addTransientModifier(new AttributeModifier(key, 1.0, AttributeModifier.Operation.ADD_NUMBER));
    }

    private static void removeTransientRootKb(LivingEntity target, RPGCore core) {
        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr == null) return;
        NamespacedKey key = getRootKbKey(core);
        for (AttributeModifier mod : new ArrayList<>(kbAttr.getModifiers())) {
            if (key.equals(mod.getKey())) kbAttr.removeModifier(mod);
        }
    }

    // =========================================================================
    // KHỐI 5: HOVER, SAFE FALL, TRUE DAMAGE, ANTI-HEAL, CLEANSE & CLEANUP
    // =========================================================================
    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall) {
        applyCustomHover(player, durationTicks, flySpeed, safeFall, true);
    }

    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall, boolean cancelOnSneak) {
        if (player == null || !player.isOnline() || durationTicks <= 0) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        player.setAllowFlight(true);
        player.setFlying(true);
        player.setFlySpeed(flySpeed);
        if (safeFall) LegacyMeta.set(player, core, META_SAFE_FALL, true);
        if (!cancelOnSneak) LegacyMeta.set(player, core, META_NO_SNEAK_CANCEL, true);
        LegacyMeta.set(player, core, META_HOVERING, System.currentTimeMillis() + (durationTicks * 50L));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata(META_HOVERING)) {
                    this.cancel();
                    return;
                }
                if (System.currentTimeMillis() >= LegacyMeta.getLong(player, META_HOVERING)) {
                    removeCustomHover(player);
                    this.cancel();
                }
            }
        }.runTaskTimer(core, 0L, 2L);
    }

    public static void removeCustomHover(Player player) {
        removeCustomHover(player, true);
    }

    public static void removeCustomHover(Player player, boolean grantSafeFall) {
        if (player == null || !player.hasMetadata(META_HOVERING)) return;
        RPGCore core = RPGCore.getInstance();
        if (core != null) {
            player.removeMetadata(META_HOVERING, core);
            player.removeMetadata(META_NO_SNEAK_CANCEL, core);
        }
        if (player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            player.setFlying(false);
            player.setAllowFlight(false);
        }
        player.setFlySpeed(0.1f);
        if (grantSafeFall) {
            player.setFallDistance(0f);
        } else if (core != null) {
            player.removeMetadata(META_SAFE_FALL, core);
        }
    }

    public static void grantTemporarySafeFall(Player player, int durationTicks) {
        if (player == null || !player.isOnline() || durationTicks <= 0) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        long myExpire = Math.max(LegacyMeta.getLong(player, META_SAFE_FALL_EXPIRE),
                System.currentTimeMillis() + (durationTicks * 50L));
        LegacyMeta.set(player, core, META_SAFE_FALL, true);
        LegacyMeta.set(player, core, META_SAFE_FALL_EXPIRE, myExpire);

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata(META_SAFE_FALL_EXPIRE)) return;
                if (myExpire >= LegacyMeta.getLong(player, META_SAFE_FALL_EXPIRE)) {
                    player.setFallDistance(0f);
                    player.removeMetadata(META_SAFE_FALL_EXPIRE, core);
                    if (!player.hasMetadata(META_HOVERING)) player.removeMetadata(META_SAFE_FALL, core);
                }
            }
        }.runTaskLater(core, durationTicks + 1L);
    }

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
            CombatManager.DamageContext ctx = ignoreShield
                    ? CombatManager.DamageContext.of(attacker,
                    CombatManager.DamageFlag.IGNORE_DEFENSE,
                    CombatManager.DamageFlag.UNAVOIDABLE,
                    CombatManager.DamageFlag.IGNORE_SHIELD,
                    CombatManager.DamageFlag.NO_THORNS)
                    : CombatManager.DamageContext.of(attacker,
                    CombatManager.DamageFlag.IGNORE_DEFENSE,
                    CombatManager.DamageFlag.UNAVOIDABLE,
                    CombatManager.DamageFlag.NO_THORNS);

            Player atkPlayer = (attacker instanceof Player p) ? p : null;
            boolean hadLock = (atkPlayer != null) && atkPlayer.hasMetadata(META_SKILL_DAMAGE_LOCK);
            if (atkPlayer != null && !hadLock) LegacyMeta.set(atkPlayer, core, META_SKILL_DAMAGE_LOCK, true);
            try {
                CombatManager.applyDamageToPlayer(victim, amount, ctx);
            } finally {
                if (atkPlayer != null && !hadLock) atkPlayer.removeMetadata(META_SKILL_DAMAGE_LOCK, core);
            }
            return;
        }

        if (target.isInvulnerable() || !ensureLifecycle(core)) return;

        UUID targetId = target.getUniqueId();
        TrueDamageProbe probe = new TrueDamageProbe();
        TrueDamageProbe prevProbe = TRUE_DAMAGE_PROBES.put(targetId, probe);
        int prevNoDmg = target.getNoDamageTicks();
        int maxNoDmg = target.getMaximumNoDamageTicks();
        double beforeHp = target.getHealth();

        Player atkPlayer = (attacker instanceof Player p) ? p : null;
        boolean hadLock = (atkPlayer != null) && atkPlayer.hasMetadata(META_SKILL_DAMAGE_LOCK);
        if (atkPlayer != null && !hadLock) LegacyMeta.set(atkPlayer, core, META_SKILL_DAMAGE_LOCK, true);

        try {
            target.setNoDamageTicks(0);
            if (attacker != null) target.damage(0.0001, attacker);
            else target.damage(0.0001);
        } finally {
            if (prevProbe != null) TRUE_DAMAGE_PROBES.put(targetId, prevProbe);
            else TRUE_DAMAGE_PROBES.remove(targetId);
            if (atkPlayer != null && !hadLock) atkPlayer.removeMetadata(META_SKILL_DAMAGE_LOCK, core);
            if (!target.isDead() && target.getNoDamageTicks() <= maxNoDmg) target.setNoDamageTicks(prevNoDmg);
        }

        if (probe.fired && !probe.cancelled && !target.isDead() && target.isValid()) {
            target.setHealth(Math.min(target.getHealth(), Math.max(0.0, beforeHp - amount)));
        }
    }

    public static void applyAntiHeal(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(target.getUniqueId(), k -> new AntiHealState());
        state.clearActive();
        state.expireAt = System.currentTimeMillis() + (durationTicks * 50L);

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);
            scheduleAntiHealEnd(p, state, state.expireAt, 0L);
        }
    }

    public static AntiHealResult tryApplyOrRefreshAntiHeal(
            LivingEntity target,
            int durationTicks,
            int maxRefreshes,
            long maxTotalMs,
            long immunityMs
    ) {
        if (target == null || durationTicks <= 0) return AntiHealResult.BLOCKED_IMMUNE;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return AntiHealResult.BLOCKED_IMMUNE;

        UUID uuid = target.getUniqueId();
        long now = System.currentTimeMillis();
        long durationMs = durationTicks * 50L;

        if (isAntiHealActive(target)) {
            AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
            if (state == null) return AntiHealResult.BLOCKED_IMMUNE;
            if (state.refreshedCount >= maxRefreshes) return AntiHealResult.BLOCKED_MAX_REFRESH;

            long start = (state.startAt > 0L) ? state.startAt : now;
            long maxExpire = start + maxTotalMs;
            if (state.expireAt >= maxExpire) {
                state.refreshedCount = maxRefreshes;
                return AntiHealResult.BLOCKED_MAX_REFRESH;
            }

            long newExpire = Math.min(maxExpire, state.expireAt + durationMs);
            state.expireAt = newExpire;
            state.refreshedCount++;
            state.pendingImmunityMs = immunityMs;

            if (target instanceof Player p) {
                p.sendMessage("§4§l[!] §fVết thương sâu bị §cđào sâu thêm§f!");
                p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.7f);
            }
            scheduleAntiHealEnd(target, state, newExpire, immunityMs);
            return AntiHealResult.REFRESHED;
        }

        if (isAntiHealImmune(target)) return AntiHealResult.BLOCKED_IMMUNE;

        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(uuid, k -> new AntiHealState());
        state.clearActive();
        state.startAt = now;
        state.expireAt = Math.min(now + maxTotalMs, now + durationMs);
        state.pendingImmunityMs = immunityMs;

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);
        }
        scheduleAntiHealEnd(target, state, state.expireAt, immunityMs);
        return AntiHealResult.APPLIED;
    }

    private static void scheduleAntiHealEnd(LivingEntity target, AntiHealState state, long expectedExpire, long immunityMs) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        state.cancelTask();
        UUID uuid = target.getUniqueId();
        long delayTicks = Math.max(1L, (long) Math.ceil((expectedExpire - System.currentTimeMillis()) / 50.0)) + 1L;

        state.endTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (ACTIVE_ANTI_HEALS.get(uuid) != state) return;
                if ((target instanceof Player p && !p.isOnline()) || !target.isValid() || target.isDead()) {
                    state.endTask = null;
                    return;
                }

                long now = System.currentTimeMillis();
                if (state.expireAt > 0L) {
                    if (state.expireAt != expectedExpire || now < expectedExpire) return;
                    state.clearActive();
                    if (immunityMs > 0L) {
                        state.immuneUntil = expectedExpire + immunityMs;
                    } else if (state.immuneUntil <= now) {
                        ACTIVE_ANTI_HEALS.remove(uuid);
                    }
                    notifyAntiHealRecovered(target, immunityMs);
                    return;
                }

                state.endTask = null;
                if (immunityMs > 0L && state.immuneUntil == expectedExpire + immunityMs) {
                    notifyAntiHealRecovered(target, immunityMs);
                } else if (state.immuneUntil <= now) {
                    ACTIVE_ANTI_HEALS.remove(uuid);
                }
            }
        }.runTaskLater(core, delayTicks);
    }

    private static void notifyAntiHealRecovered(LivingEntity target, long immunityMs) {
        if (!(target instanceof Player p)) return;
        if (immunityMs <= 0L && isHealingBlocked(p)) return;
        int immuneSec = (int) (immunityMs / 1000L);
        String suffix = (immuneSec > 0) ? " (Miễn nhiễm Vết thương sâu §e" + immuneSec + "s§f)." : ".";
        p.sendMessage("§a§l[!] §fVết thương dần lành lại, khả năng hồi phục được khôi phục" + suffix);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
    }

    public static boolean isAntiHealActive(LivingEntity target) {
        if (target == null) return false;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || state.expireAt <= 0L) return false;

        long now = System.currentTimeMillis();
        if (now < state.expireAt) return true;

        long expire = state.expireAt;
        long pending = state.pendingImmunityMs;
        state.clearActive();
        if (pending > 0L && now < expire + pending) {
            state.immuneUntil = expire + pending;
        } else if (state.immuneUntil <= now) {
            ACTIVE_ANTI_HEALS.remove(uuid);
        }
        return false;
    }

    public static boolean isAntiHealImmune(LivingEntity target) {
        if (target == null || isAntiHealActive(target)) return false;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || state.immuneUntil <= 0L) return false;
        if (System.currentTimeMillis() < state.immuneUntil) return true;
        ACTIVE_ANTI_HEALS.remove(uuid);
        return false;
    }

    public static boolean isAntiHealRefreshCapped(LivingEntity target, int maxRefreshes) {
        if (!isAntiHealActive(target)) return false;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        return state != null && state.refreshedCount >= maxRefreshes;
    }

    public static boolean isHealingBlocked(LivingEntity target) {
        if (target == null) return false;
        if (target.hasMetadata(META_TRUE_HEAL_PRIORITY)) {
            if (System.currentTimeMillis() < LegacyMeta.getLong(target, META_TRUE_HEAL_PRIORITY)) return false;
            RPGCore core = RPGCore.getInstance();
            if (core != null) target.removeMetadata(META_TRUE_HEAL_PRIORITY, core);
        }
        return isAntiHealActive(target);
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
            if (spec.customType() != null) {
                removeCustomEffect(target, spec.customType());
            } else if (target.hasPotionEffect(spec.type())) {
                target.removePotionEffect(spec.type());
            }
        }

        target.setFireTicks(0);
        clearSlow(target);
        clearAntiHeal(target, false);
    }

    public static void cleanupPlayer(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        RPGCore core = RPGCore.getInstance();

        removeAbsoluteRoot(player);
        if (player.hasMetadata(META_HOVERING)) removeCustomHover(player, false);

        Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.remove(uuid);
        if (speeds != null) speeds.values().forEach(TimedSpeed::cancelTask);

        Map<String, TimedSlow> slows = ACTIVE_SLOWS.remove(uuid);
        if (slows != null) slows.values().forEach(TimedSlow::cancelTask);

        clearAntiHeal(player, true);
        ACTIVE_CUSTOM_EFFECTS.remove(uuid);
        TRUE_DAMAGE_PROBES.remove(uuid);
        VISUAL_SLOW_ICONS.remove(uuid);
        INTERNAL_VANILLA_BYPASS.remove(uuid);

        if (core != null) {
            player.removeMetadata(META_SAFE_FALL, core);
            player.removeMetadata(META_SAFE_FALL_EXPIRE, core);
        }
    }

    // =========================================================================
    // HELPERS & CẦU NỐI METADATA LIÊN CLASS (DEPRECATED ISOLATION)
    // =========================================================================
    private static String resolveOwnerUuidString(LivingEntity caster) {
        if (caster == null || !caster.hasMetadata(META_SUMMONER_PET)) return null;
        String raw = LegacyMeta.getString(caster, META_SUMMONER_PET);
        return (raw != null && !raw.isBlank()) ? raw : null;
    }

    private static Player resolveOwnerPlayer(LivingEntity caster, String ownerUuidStr) {
        if (caster instanceof Player p) return p;
        if (ownerUuidStr == null) return null;
        try {
            return Bukkit.getPlayer(UUID.fromString(ownerUuidStr));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static UUID resolveCasterId(LivingEntity caster) {
        if (caster == null) return null;
        String ownerStr = resolveOwnerUuidString(caster);
        Player owner = resolveOwnerPlayer(caster, ownerStr);
        if (owner != null) return owner.getUniqueId();
        if (ownerStr != null) {
            try {
                return UUID.fromString(ownerStr);
            } catch (IllegalArgumentException ignored) {}
        }
        return caster.getUniqueId();
    }

    private static String buildStorageKey(EffectSource source) {
        String baseKey = (source != null) ? source.key() : "default";
        UUID casterId = (source != null) ? resolveCasterId(source.caster()) : null;
        return (casterId != null) ? (baseKey + ":" + casterId) : baseKey;
    }

    private static boolean canApplyHostileEffect(LivingEntity caster, LivingEntity target) {
        if (caster == null) return true;
        if (caster.getUniqueId().equals(target.getUniqueId())) return false;

        String casterOwnerStr = resolveOwnerUuidString(caster);
        Player owner = resolveOwnerPlayer(caster, casterOwnerStr);
        if (owner != null) {
            return CombatManager.canTarget(owner, target);
        }

        // Chủ Pet đang offline: vẫn tránh làm chậm chéo giữa các Pet cùng chủ
        if (casterOwnerStr != null && target.hasMetadata(META_SUMMONER_PET)) {
            String targetOwnerStr = LegacyMeta.getString(target, META_SUMMONER_PET);
            if (casterOwnerStr.equals(targetOwnerStr)) return false;
        }
        return true;
    }

    private static void clearAntiHeal(LivingEntity target, boolean includeImmune) {
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null) return;
        state.clearActive();
        if (includeImmune || state.immuneUntil <= System.currentTimeMillis()) {
            ACTIVE_ANTI_HEALS.remove(uuid);
        }
    }

    private static void refreshMoveSpeed(Player p) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || core.getPlayerManager() == null || !p.isOnline() || p.isDead()) return;
        RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
        if (rpgP != null) rpgP.updateMoveSpeed();
    }

    private static void removeHighJumpBoost(LivingEntity target) {
        PotionEffect jb = target.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (jb != null && (jb.getAmplifier() >= 128 || jb.getAmplifier() < 0)) {
            target.removePotionEffect(PotionEffectType.JUMP_BOOST);
        }
    }

    private static double getMaxHealth(LivingEntity entity) {
        AttributeInstance maxHp = entity.getAttribute(Attribute.MAX_HEALTH);
        return (maxHp != null && Double.isFinite(maxHp.getValue())) ? maxHp.getValue() : 20.0;
    }

    private static LivingEntity resolveLiving(UUID uuid) {
        if (uuid == null) return null;
        Entity e = Bukkit.getEntity(uuid);
        return (e instanceof LivingEntity le && le.isValid() && !le.isDead()) ? le : null;
    }

    private static void spawnParticle(World world, Particle particle, Location loc, int count, double ox, double oy, double oz, double extra) {
        if (loc != null) world.spawnParticle(particle, loc, count, ox, oy, oz, extra);
    }

    /** Cô lập duy nhất phần đọc/ghi Bukkit Metadata còn dùng chung với PlayerListener / CombatManager / Skill cũ. */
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

        static String getString(LivingEntity entity, String key) {
            if (!entity.hasMetadata(key)) return null;
            List<MetadataValue> meta = entity.getMetadata(key);
            return !meta.isEmpty() ? meta.getFirst().asString() : null;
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

    public static long getAntiHealExpire(LivingEntity target) {
        if (target == null) return 0L;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        if (state == null || state.expireAt <= 0L) return 0L;
        if (System.currentTimeMillis() >= state.expireAt) {
            isAntiHealActive(target);
            return 0L;
        }
        return state.expireAt;
    }

    public static void applyAntiHealSilent(LivingEntity target, long expireMs) {
        if (target == null || expireMs <= System.currentTimeMillis()) return;
        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(target.getUniqueId(), k -> new AntiHealState());
        if (state.expireAt > System.currentTimeMillis()) {
            state.cancelTask();
        } else {
            state.clearActive();
        }
        state.expireAt = expireMs;
    }

    public static void restoreAntiHealIfMatches(LivingEntity target, long expectedExpireMs, long restoreExpireMs) {
        if (target == null) return;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || state.expireAt != expectedExpireMs) return;

        long now = System.currentTimeMillis();
        if (restoreExpireMs > now) {
            state.expireAt = restoreExpireMs;
            scheduleAntiHealEnd(target, state, restoreExpireMs, state.pendingImmunityMs);
        } else {
            state.clearActive();
            if (state.immuneUntil <= now) {
                ACTIVE_ANTI_HEALS.remove(uuid);
            }
        }
    }

    public static boolean hasVisualSlowIcon(Player player) {
        if (player == null) return false;
        UUID uuid = player.getUniqueId();
        if (!VISUAL_SLOW_ICONS.contains(uuid)) return false;
        PotionEffect eff = player.getPotionEffect(PotionEffectType.SLOWNESS);
        if (eff == null || eff.getAmplifier() != 0) {
            VISUAL_SLOW_ICONS.remove(uuid);
            return false;
        }
        return true;
    }

    public static double compensateVisualSlowIcon(Player player, double desiredBaseSpeed) {
        if (desiredBaseSpeed <= 0.0) return 0.0;
        if (!hasVisualSlowIcon(player)) return desiredBaseSpeed;
        return Math.min(1024.0, desiredBaseSpeed / VANILLA_SLOW_ICON_COMP);
    }

    private static void clearSlowStateOnly(Player p) {
        UUID uuid = p.getUniqueId();
        Map<String, TimedSlow> removed = ACTIVE_SLOWS.remove(uuid);
        if (removed != null) {
            removed.values().forEach(TimedSlow::cancelTask);
            if (!ACTIVE_ROOTS.containsKey(uuid)) {
                refreshMoveSpeed(p);
            }
        }
    }

    private static void runWithVanillaBypass(LivingEntity target, Runnable action) {
        UUID uuid = target.getUniqueId();
        INTERNAL_VANILLA_BYPASS.add(uuid);
        try {
            action.run();
        } finally {
            INTERNAL_VANILLA_BYPASS.remove(uuid);
        }
    }

    private static void syncVisualSlowIcon(Player p) {
        UUID uuid = p.getUniqueId();
        if (ACTIVE_ROOTS.containsKey(uuid)) {
            VISUAL_SLOW_ICONS.remove(uuid);
            return;
        }

        long now = System.currentTimeMillis();
        long maxExpire = 0L;
        Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
        if (slows != null) {
            for (TimedSlow s : slows.values()) {
                if (!s.isExpired(now) && s.expireAt > maxExpire) maxExpire = s.expireAt;
            }
        }

        if (maxExpire <= now) {
            if (VISUAL_SLOW_ICONS.remove(uuid) || p.hasPotionEffect(PotionEffectType.SLOWNESS)) {
                runWithVanillaBypass(p, () -> p.removePotionEffect(PotionEffectType.SLOWNESS));
            }
            return;
        }

        int targetTicks = Math.max(1, (int) Math.ceil((maxExpire - now) / 50.0));
        PotionEffect current = p.getPotionEffect(PotionEffectType.SLOWNESS);
        boolean alreadySynced = VISUAL_SLOW_ICONS.contains(uuid)
                && current != null
                && current.getAmplifier() == 0
                && Math.abs(current.getDuration() - targetTicks) <= 5;
        if (alreadySynced) return;

        VISUAL_SLOW_ICONS.add(uuid);
        runWithVanillaBypass(p, () -> {
            if (p.hasPotionEffect(PotionEffectType.SLOWNESS)) {
                p.removePotionEffect(PotionEffectType.SLOWNESS);
            }
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, targetTicks, 0, false, false, true));
        });
    }
    // Thanh tẩy ngẫu nhiên 1 debuff thật (gồm Vanilla DEBUFF, ACTIVE_SLOWS, CustomEffect là debuff)
    public static String cleanseRandomDebuff(LivingEntity target) {
        if (target == null) return null;
        UUID uuid = target.getUniqueId();
        long now = System.currentTimeMillis();
        boolean rooted = isRooted(target);
        boolean hasVisualSlow = (target instanceof Player) && VISUAL_SLOW_ICONS.contains(uuid);

        List<Runnable> candidates = new ArrayList<>();
        List<String> names = new ArrayList<>();

        for (PotionEffect eff : target.getActivePotionEffects()) {
            PotionEffectType type = eff.getType();
            if (hasVisualSlow && PotionEffectType.SLOWNESS.equals(type)) continue;
            if (rooted && PotionEffectType.SLOWNESS.equals(type)) continue;
            EffectSpec spec = getEffectSpec(type);
            if (spec != null && spec.group() == EffectGroup.DEBUFF && spec.cleanseable()) {
                candidates.add(() -> target.removePotionEffect(type));
                names.add(spec.displayName());
            }
        }

        Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
        if (slows != null && !rooted) {
            boolean anyActive = slows.values().stream().anyMatch(s -> !s.isExpired(now));
            if (anyActive) {
                candidates.add(() -> clearSlow(target));
                names.add("Làm Chậm");
            }
        }

        EnumMap<CustomEffectType, ActiveCustomEffect> customs = ACTIVE_CUSTOM_EFFECTS.get(uuid);
        if (customs != null) {
            for (CustomEffectType cType : new ArrayList<>(customs.keySet())) {
                EffectSpec spec = getEffectSpec(cType.getVanillaType());
                if (spec == null || !spec.cleanseable()) continue;
                if (getValidEffect(customs, cType, now) != null) {
                    candidates.add(() -> removeCustomEffect(target, cType));
                    names.add(cType.getDisplayName());
                }
            }
        }

        if (candidates.isEmpty()) return null;
        int pick = java.util.concurrent.ThreadLocalRandom.current().nextInt(candidates.size());
        candidates.get(pick).run();
        return names.get(pick);
    }

    // Giảm thời gian Vết Thương Sâu (trả về số giây đã giảm; -1 nếu không có VTS có thể giảm)
    public static double reduceAntiHealDuration(LivingEntity target, double ratio, long flatMs) {
        if (target == null || !isAntiHealActive(target)) return -1.0;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || !state.cleanseable) return -1.0;

        long now = System.currentTimeMillis();
        long remaining = Math.max(0L, state.expireAt - now);
        if (remaining <= 0L) return -1.0;

        long reducedBy = Math.max(flatMs, Math.round(remaining * Math.max(0.0, Math.min(1.0, ratio))));
        long newExpire = state.expireAt - reducedBy;

        if (newExpire <= now) {
            clearAntiHeal(target, false);
            notifyAntiHealRecovered(target, state.pendingImmunityMs);
            return remaining / 1000.0;
        }

        state.expireAt = newExpire;
        scheduleAntiHealEnd(target, state, newExpire, state.pendingImmunityMs);
        return reducedBy / 1000.0;
    }

    // Xóa hoàn toàn Vết Thương Sâu (không đụng silent anti-heal)
    public static boolean clearCleanseableAntiHeal(LivingEntity target) {
        if (target == null || !isAntiHealActive(target)) return false;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        if (state == null || !state.cleanseable) return false;
        long pendingImmune = state.pendingImmunityMs;
        clearAntiHeal(target, false);
        notifyAntiHealRecovered(target, pendingImmune);
        return true;
    }
}