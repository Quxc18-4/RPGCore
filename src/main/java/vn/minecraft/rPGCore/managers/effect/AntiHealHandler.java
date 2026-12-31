package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.StatusEffectManager.AntiHealResult;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public final class AntiHealHandler {

    private static final class AntiHealState {
        long startAt;
        long expireAt;
        int refreshedCount;
        long pendingImmunityMs;
        long immuneUntil;
        boolean cleanseable = true;
        boolean hasSavedCleanseable;
        boolean savedCleanseable = true;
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
            cleanseable = true;
            hasSavedCleanseable = false;
            savedCleanseable = true;
            cancelTask();
        }
    }

    private static final Map<UUID, AntiHealState> ACTIVE_ANTI_HEALS = new HashMap<>();
    private static Predicate<LivingEntity> healingBlockedChecker;

    private AntiHealHandler() {}

    public static void setHealingBlockedChecker(Predicate<LivingEntity> checker) {
        healingBlockedChecker = checker;
    }

    public static void apply(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || !core.isEnabled()) return;

        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(target.getUniqueId(), k -> new AntiHealState());
        state.clearActive();
        state.expireAt = System.currentTimeMillis() + (durationTicks * 50L);

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);
            scheduleEnd(p, state, state.expireAt, 0L);
        }
    }

    public static AntiHealResult tryApplyOrRefresh(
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

        if (isActive(target)) {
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
            scheduleEnd(target, state, newExpire, immunityMs);
            return AntiHealResult.REFRESHED;
        }

        if (isImmune(target)) return AntiHealResult.BLOCKED_IMMUNE;

        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(uuid, k -> new AntiHealState());
        state.clearActive();
        state.startAt = now;
        state.expireAt = Math.min(now + maxTotalMs, now + durationMs);
        state.pendingImmunityMs = immunityMs;

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);
        }
        scheduleEnd(target, state, state.expireAt, immunityMs);
        return AntiHealResult.APPLIED;
    }

    public static boolean isActive(LivingEntity target) {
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

    public static boolean isImmune(LivingEntity target) {
        if (target == null || isActive(target)) return false;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || state.immuneUntil <= 0L) return false;
        if (System.currentTimeMillis() < state.immuneUntil) return true;
        ACTIVE_ANTI_HEALS.remove(uuid);
        return false;
    }

    public static boolean isRefreshCapped(LivingEntity target, int maxRefreshes) {
        if (!isActive(target)) return false;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        return state != null && state.refreshedCount >= maxRefreshes;
    }

    public static long getExpire(LivingEntity target) {
        if (target == null) return 0L;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        if (state == null || state.expireAt <= 0L) return 0L;
        if (System.currentTimeMillis() >= state.expireAt) {
            isActive(target);
            return 0L;
        }
        return state.expireAt;
    }

    public static void applySilent(LivingEntity target, long expireMs) {
        if (target == null || expireMs <= System.currentTimeMillis()) return;
        AntiHealState state = ACTIVE_ANTI_HEALS.computeIfAbsent(target.getUniqueId(), k -> new AntiHealState());
        if (state.expireAt > System.currentTimeMillis()) {
            state.cancelTask();
            if (!state.hasSavedCleanseable) {
                state.savedCleanseable = state.cleanseable;
                state.hasSavedCleanseable = true;
            }
        } else {
            state.clearActive();
        }
        state.expireAt = expireMs;
        state.cleanseable = false;
    }

    public static void restoreIfMatches(LivingEntity target, long expectedExpireMs, long restoreExpireMs) {
        if (target == null) return;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || state.expireAt != expectedExpireMs) return;

        long now = System.currentTimeMillis();
        if (restoreExpireMs > now) {
            state.expireAt = restoreExpireMs;
            state.cleanseable = !state.hasSavedCleanseable || state.savedCleanseable;
            state.hasSavedCleanseable = false;
            state.savedCleanseable = true;
            scheduleEnd(target, state, restoreExpireMs, state.pendingImmunityMs);
        } else {
            state.clearActive();
            if (state.immuneUntil <= now) {
                ACTIVE_ANTI_HEALS.remove(uuid);
            }
        }
    }

    public static double reduceDuration(LivingEntity target, double ratio, long flatMs) {
        if (target == null || !isActive(target)) return -1.0;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null || !state.cleanseable) return -1.0;

        long now = System.currentTimeMillis();
        long remaining = Math.max(0L, state.expireAt - now);
        if (remaining <= 0L) return -1.0;

        long reducedBy = Math.max(flatMs, Math.round(remaining * Math.max(0.0, Math.min(1.0, ratio))));
        long newExpire = state.expireAt - reducedBy;

        if (newExpire <= now) {
            clear(target, false);
            notifyRecovered(target, 0L);
            return remaining / 1000.0;
        }

        state.expireAt = newExpire;
        scheduleEnd(target, state, newExpire, state.pendingImmunityMs);
        return reducedBy / 1000.0;
    }

    public static boolean clearCleanseable(LivingEntity target, boolean notify) {
        if (target == null || !isActive(target)) return false;
        AntiHealState state = ACTIVE_ANTI_HEALS.get(target.getUniqueId());
        if (state == null || !state.cleanseable) return false;
        clear(target, false);
        if (notify) notifyRecovered(target, 0L);
        return true;
    }

    public static void clear(LivingEntity target, boolean includeImmune) {
        if (target == null) return;
        UUID uuid = target.getUniqueId();
        AntiHealState state = ACTIVE_ANTI_HEALS.get(uuid);
        if (state == null) return;
        state.clearActive();
        if (includeImmune || state.immuneUntil <= System.currentTimeMillis()) {
            ACTIVE_ANTI_HEALS.remove(uuid);
        }
    }

    public static void shutdown() {
        for (AntiHealState state : ACTIVE_ANTI_HEALS.values()) state.cancelTask();
        ACTIVE_ANTI_HEALS.clear();
    }

    private static void scheduleEnd(LivingEntity target, AntiHealState state, long expectedExpire, long immunityMs) {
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
                    notifyRecovered(target, immunityMs);
                    return;
                }

                state.endTask = null;
                if (immunityMs > 0L && state.immuneUntil == expectedExpire + immunityMs) {
                    notifyRecovered(target, immunityMs);
                } else if (state.immuneUntil <= now) {
                    ACTIVE_ANTI_HEALS.remove(uuid);
                }
            }
        }.runTaskLater(core, delayTicks);
    }

    private static void notifyRecovered(LivingEntity target, long immunityMs) {
        if (!(target instanceof Player p)) return;
        boolean stillBlocked = (healingBlockedChecker != null) ? healingBlockedChecker.test(p) : isActive(p);
        if (immunityMs <= 0L && stillBlocked) return;
        int immuneSec = (int) (immunityMs / 1000L);
        String suffix = (immuneSec > 0) ? " (Miễn nhiễm Vết thương sâu §e" + immuneSec + "s§f)." : ".";
        p.sendMessage("§a§l[!] §fVết thương dần lành lại, khả năng hồi phục được khôi phục" + suffix);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
    }
}