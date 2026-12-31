package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager.EffectSource;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MovementEffectHandler {

    private static final double EPS = 1e-6;
    private static final double MAX_TOTAL_SLOW_PCT = 90.0;
    private static final double VANILLA_SLOW_ICON_COMP = 0.85;

    private static final String META_HOVERING = "RPGCore_Hovering";
    private static final String META_NO_SNEAK_CANCEL = "RPGCore_NoSneakCancel";
    private static final String META_SAFE_FALL = "RPGCore_SafeFall";
    private static final String META_SAFE_FALL_EXPIRE = "RPGCore_SafeFall_Expire";
    private static final String META_IMMUNE_TO_CC = "Immune_To_CC";
    private static final String META_SUMMONER_PET = "Summoner_Pet";

    private static final class TimedSpeed {
        final String sourceKey;
        final int skillLevel;
        final UUID casterId;
        final double pctPts;
        final long expireAt; // Long.MAX_VALUE = vô hạn
        BukkitTask clearTask;

        TimedSpeed(String sourceKey, int skillLevel, UUID casterId, double pctPts, long expireAt) {
            this.sourceKey = sourceKey;
            this.skillLevel = skillLevel;
            this.casterId = casterId;
            this.pctPts = pctPts;
            this.expireAt = expireAt;
        }

        boolean isExpired(long now) {
            return expireAt != Long.MAX_VALUE && now >= expireAt;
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
            return expireAt != Long.MAX_VALUE && now >= expireAt;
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

    private static final Map<UUID, Map<String, TimedSpeed>> SKILL_SPEED_BUFFS = new HashMap<>();
    private static final Map<UUID, Map<String, TimedSlow>> ACTIVE_SLOWS = new HashMap<>();
    private static final Map<UUID, RootState> ACTIVE_ROOTS = new HashMap<>();
    private static final Set<UUID> INTERNAL_VANILLA_BYPASS = new HashSet<>();
    private static final Set<UUID> VISUAL_SLOW_ICONS = new HashSet<>();

    private static Object cachedRootCoreRef;
    private static NamespacedKey cachedRootKbKey;

    private MovementEffectHandler() {}

    // =========================================================================
    // HOOK STAT, COUNT & VANILLA BYPASS
    // =========================================================================
    public static void applyStatModifiers(Player player, Map<String, Double> stats) {
        if (player == null || stats == null) return;
        long now = System.currentTimeMillis();
        UUID uuid = player.getUniqueId();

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
                stats.put(StatusEffectManager.STAT_MOVE_SPEED,
                        stats.getOrDefault(StatusEffectManager.STAT_MOVE_SPEED, 0.0) + totalSpeed);
            }
        }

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
                double currentBonus = stats.getOrDefault(StatusEffectManager.STAT_MOVE_SPEED, 0.0);
                if (!Double.isFinite(currentBonus)) currentBonus = 0.0;
                double totalSpeedFactor = Math.max(0.0, 1.0 + (currentBonus / 100.0));
                double slowedBonus = (totalSpeedFactor * (1.0 - (totalSlow / 100.0)) - 1.0) * 100.0;
                stats.put(StatusEffectManager.STAT_MOVE_SPEED, slowedBonus);
            }
        }
    }

    public static int countActiveSlows(UUID uuid, long now) {
        Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
        if (slows == null || slows.isEmpty()) return 0;
        int count = 0;
        for (TimedSlow s : slows.values()) {
            if (!s.isExpired(now) && !s.sourceKey.startsWith("effect:")) count++;
        }
        return count;
    }

    public static boolean hasActiveSlow(UUID uuid, long now) {
        Map<String, TimedSlow> slows = ACTIVE_SLOWS.get(uuid);
        if (slows == null || slows.isEmpty()) return false;
        return slows.values().stream().anyMatch(s -> !s.isExpired(now));
    }

    public static boolean isVanillaBypassActive(UUID uuid) {
        return INTERNAL_VANILLA_BYPASS.contains(uuid);
    }

    public static void removeVisualSlowIcon(UUID uuid) {
        VISUAL_SLOW_ICONS.remove(uuid);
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

    public static void refreshMoveSpeed(Player p) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || core.getPlayerManager() == null || !p.isOnline() || p.isDead()) return;
        RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
        if (rpgP != null) rpgP.updateMoveSpeed();
    }

    // =========================================================================
    // SPEED & SLOW
    // =========================================================================
    public static void applySpeed(Player p, EffectSource source, int durationTicks, double speedPercent) {
        if (p == null || !p.isOnline() || !Double.isFinite(speedPercent) || speedPercent <= 0.0) return;
        if (durationTicks == 0 || durationTicks < -1) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        EffectSource safeSource = (source != null) ? source : EffectSource.buff("default", 0, null);
        UUID casterId = resolveCasterId(safeSource.caster());
        String storageKey = buildStorageKey(safeSource);
        long now = System.currentTimeMillis();
        long newExpire = (durationTicks == -1) ? Long.MAX_VALUE : (now + (durationTicks * 50L));
        double pctPts = speedPercent * 100.0;
        UUID uuid = p.getUniqueId();

        Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.computeIfAbsent(uuid, k -> new HashMap<>());
        TimedSpeed existing = speeds.get(storageKey);
        if (existing != null && !existing.isExpired(now)) {
            if (pctPts < existing.pctPts - EPS) return;
            if (Math.abs(pctPts - existing.pctPts) <= EPS
                    && (existing.expireAt == Long.MAX_VALUE
                    || (newExpire != Long.MAX_VALUE && newExpire <= existing.expireAt))) {
                return;
            }
        }
        if (existing != null) existing.cancelTask();

        TimedSpeed next = new TimedSpeed(safeSource.key(), safeSource.skillLevel(), casterId, pctPts, newExpire);
        speeds.put(storageKey, next);
        refreshMoveSpeed(p);

        if (durationTicks != -1) {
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

        boolean removedAny = false;
        TimedSpeed exact = map.remove(sourceKey);
        if (exact != null) {
            exact.cancelTask();
            removedAny = true;
        }
        var it = map.entrySet().iterator();
        while (it.hasNext()) {
            TimedSpeed ts = it.next().getValue();
            if (sourceKey.equals(ts.sourceKey)) {
                ts.cancelTask();
                it.remove();
                removedAny = true;
            }
        }
        if (removedAny) {
            if (map.isEmpty()) SKILL_SPEED_BUFFS.remove(uuid);
            if (p.isOnline()) refreshMoveSpeed(p);
        }
    }

    public static void applySlow(LivingEntity target, EffectSource source, int durationTicks, double slowPercent, int mobAmplifier) {
        applySlow(target, source, durationTicks, slowPercent, mobAmplifier, true);
    }

    public static void applySlow(LivingEntity target, EffectSource source, int durationTicks, double slowPercent, int mobAmplifier, boolean applyResistance) {
        if (target == null || !Double.isFinite(slowPercent) || slowPercent <= 0.0) return;
        if (durationTicks == 0 || durationTicks < -1) return;
        if (isImmuneToCC(target)) return;

        EffectSource safeSource = (source != null) ? source : EffectSource.debuff("default", 0, null);
        if (safeSource.hostile() && !canApplyHostileEffect(safeSource.caster(), target)) return;

        int finalDuration = durationTicks;
        if (durationTicks != -1 && applyResistance) {
            double resistance = StatusEffectManager.getEffectResistance(target, PotionEffectType.SLOWNESS);
            if (resistance >= 100.0) {
                if (target instanceof Player) target.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Làm chậm!");
                return;
            }
            finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
            if (finalDuration <= 0) return;
        }

        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        UUID uuid = target.getUniqueId();
        UUID casterId = resolveCasterId(safeSource.caster());
        String storageKey = buildStorageKey(safeSource);

        if (target instanceof Player p) {
            long now = System.currentTimeMillis();
            long newExpire = (finalDuration == -1) ? Long.MAX_VALUE : (now + (finalDuration * 50L));

            Map<String, TimedSlow> slows = ACTIVE_SLOWS.computeIfAbsent(uuid, k -> new HashMap<>());
            TimedSlow existing = slows.get(storageKey);
            if (existing != null && !existing.isExpired(now)) {
                if (slowPercent < existing.slowFraction - EPS) return;
                if (Math.abs(slowPercent - existing.slowFraction) <= EPS
                        && (existing.expireAt == Long.MAX_VALUE
                        || (newExpire != Long.MAX_VALUE && newExpire <= existing.expireAt))) {
                    return;
                }
            }
            if (existing != null) existing.cancelTask();

            TimedSlow next = new TimedSlow(safeSource.key(), safeSource.skillLevel(), casterId, slowPercent, newExpire);
            slows.put(storageKey, next);
            syncVisualSlowIcon(p);
            refreshMoveSpeed(p);

            if (finalDuration != -1) {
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
            }
            return;
        }

        int safeMobAmp = Math.max(0, Math.min(5, mobAmplifier));
        PotionEffect existing = target.getPotionEffect(PotionEffectType.SLOWNESS);
        if (existing != null) {
            if (safeMobAmp < existing.getAmplifier()) return;
            if (safeMobAmp == existing.getAmplifier()
                    && (existing.getDuration() == -1
                    || (finalDuration != -1 && finalDuration <= existing.getDuration()))) return;
        }
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, finalDuration, safeMobAmp));
    }

    public static void clearSlow(LivingEntity target) {
        if (target == null) return;
        UUID uuid = target.getUniqueId();
        boolean rooted = ACTIVE_ROOTS.containsKey(uuid);

        if (target instanceof Player p) {
            Map<String, TimedSlow> removed = ACTIVE_SLOWS.remove(uuid);
            if (removed != null) removed.values().forEach(TimedSlow::cancelTask);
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

        boolean removedAny = false;
        TimedSlow exact = map.remove(sourceKey);
        if (exact != null) {
            exact.cancelTask();
            removedAny = true;
        }
        var it = map.entrySet().iterator();
        while (it.hasNext()) {
            TimedSlow ts = it.next().getValue();
            if (sourceKey.equals(ts.sourceKey)) {
                ts.cancelTask();
                it.remove();
                removedAny = true;
            }
        }
        if (removedAny) {
            if (map.isEmpty()) ACTIVE_SLOWS.remove(uuid);
            syncVisualSlowIcon(p);
            if (!ACTIVE_ROOTS.containsKey(uuid)) refreshMoveSpeed(p);
        }
    }

    public static void clearSlowStateOnly(Player p) {
        UUID uuid = p.getUniqueId();
        Map<String, TimedSlow> removed = ACTIVE_SLOWS.remove(uuid);
        if (removed != null) {
            removed.values().forEach(TimedSlow::cancelTask);
            if (!ACTIVE_ROOTS.containsKey(uuid)) refreshMoveSpeed(p);
        }
    }

    // =========================================================================
    // BURN, CC RESISTANCE & PULL
    // =========================================================================
    public static void applyBurn(LivingEntity target, int durationTicks, boolean stack) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;

        double resistance = StatusEffectManager.getEffectResistance(target, null);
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

    public static boolean isImmuneToCC(LivingEntity target) {
        return target == null || !target.isValid() || target.isDead()
                || target.hasMetadata(META_IMMUNE_TO_CC) || ACTIVE_ROOTS.containsKey(target.getUniqueId());
    }

    public static double getCcVelocityMultiplier(LivingEntity target, double vanillaKbResist) {
        if (isImmuneToCC(target)) return 0.0;
        double kbFactor = Math.max(0.0, 1.0 - Math.max(0.0, Math.min(1.0, vanillaKbResist)));
        double effectFactor = Math.max(0.0, 1.0 - (StatusEffectManager.getEffectResistance(target, null) / 100.0));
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

    // =========================================================================
    // ROOT (CRASH-SAFE)
    // =========================================================================
    public static void applyForcedRoot(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        applyRootInternal(target, durationTicks, true);
    }

    public static void applyResistableRoot(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;

        double resistance = StatusEffectManager.getEffectResistance(target, null);
        if (resistance >= 100.0) {
            if (target instanceof Player player) {
                player.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Trói chân!");
            }
            return;
        }

        int finalDuration = (int) Math.round(durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration > 0) applyRootInternal(target, finalDuration, false);
    }

    public static void applyPreResistedRoot(LivingEntity target, int finalDurationTicks) {
        if (target == null || finalDurationTicks <= 0 || !target.isValid() || target.isDead()) return;
        if (target.hasMetadata(META_IMMUNE_TO_CC)) return;
        applyRootInternal(target, finalDurationTicks, false);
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

    // =========================================================================
    // HOVER & SAFE FALL
    // =========================================================================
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
                    removeCustomHover(player, true);
                    this.cancel();
                }
            }
        }.runTaskTimer(core, 0L, 2L);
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

    // =========================================================================
    // CLEANUP & SHUTDOWN
    // =========================================================================
    public static void cleanupEntity(LivingEntity entity, boolean clearSafeFallMeta) {
        if (entity == null) return;
        UUID uuid = entity.getUniqueId();

        Map<String, TimedSpeed> speeds = SKILL_SPEED_BUFFS.remove(uuid);
        if (speeds != null) speeds.values().forEach(TimedSpeed::cancelTask);

        Map<String, TimedSlow> slows = ACTIVE_SLOWS.remove(uuid);
        if (slows != null) slows.values().forEach(TimedSlow::cancelTask);

        if (clearSafeFallMeta || ACTIVE_ROOTS.containsKey(uuid)) {
            removeAbsoluteRoot(entity);
        }
        if (entity instanceof Player p && p.hasMetadata(META_HOVERING)) {
            removeCustomHover(p, false);
        }
        VISUAL_SLOW_ICONS.remove(uuid);
        INTERNAL_VANILLA_BYPASS.remove(uuid);

        if (clearSafeFallMeta && entity instanceof Player p) {
            RPGCore core = RPGCore.getInstance();
            if (core != null) {
                p.removeMetadata(META_SAFE_FALL, core);
                p.removeMetadata(META_SAFE_FALL_EXPIRE, core);
            }
        }
    }

    public static void shutdown() {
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
        SKILL_SPEED_BUFFS.clear();
        ACTIVE_SLOWS.clear();
        ACTIVE_ROOTS.clear();
        VISUAL_SLOW_ICONS.clear();
        INTERNAL_VANILLA_BYPASS.clear();
        cachedRootCoreRef = null;
        cachedRootKbKey = null;
    }

    // =========================================================================
    // HELPERS NỘI BỘ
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
        if (owner != null) return CombatManager.canTarget(owner, target);

        if (casterOwnerStr != null && target.hasMetadata(META_SUMMONER_PET)) {
            String targetOwnerStr = LegacyMeta.getString(target, META_SUMMONER_PET);
            if (casterOwnerStr.equals(targetOwnerStr)) return false;
        }
        return true;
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

    private static void removeHighJumpBoost(LivingEntity target) {
        PotionEffect jb = target.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (jb != null && (jb.getAmplifier() >= 128 || jb.getAmplifier() < 0)) {
            target.removePotionEffect(PotionEffectType.JUMP_BOOST);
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

        int targetTicks = (maxExpire == Long.MAX_VALUE)
                ? -1
                : Math.max(1, (int) Math.ceil((maxExpire - now) / 50.0));
        PotionEffect current = p.getPotionEffect(PotionEffectType.SLOWNESS);
        boolean alreadySynced = VISUAL_SLOW_ICONS.contains(uuid)
                && current != null
                && current.getAmplifier() == 0
                && (targetTicks == -1
                ? current.getDuration() == -1
                : Math.abs(current.getDuration() - targetTicks) <= 5);
        if (alreadySynced) return;

        VISUAL_SLOW_ICONS.add(uuid);
        runWithVanillaBypass(p, () -> {
            if (p.hasPotionEffect(PotionEffectType.SLOWNESS)) {
                p.removePotionEffect(PotionEffectType.SLOWNESS);
            }
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, targetTicks, 0, false, false, true));
        });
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

        static String getString(LivingEntity entity, String key) {
            if (!entity.hasMetadata(key)) return null;
            List<MetadataValue> meta = entity.getMetadata(key);
            return !meta.isEmpty() ? meta.getFirst().asString() : null;
        }
    }
}