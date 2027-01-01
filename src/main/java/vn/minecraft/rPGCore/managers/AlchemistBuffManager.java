package vn.minecraft.rPGCore.managers;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class AlchemistBuffManager {

    private static class ActivePotionBuff {
        final double amount;
        final long expiryTime;

        ActivePotionBuff(double amount, long expiryTime) {
            this.amount = amount;
            this.expiryTime = expiryTime;
        }
    }

    // ConcurrentHashMap an toàn đa luồng; dọn luôn entry UUID khi map con rỗng
    private final Map<UUID, Map<String, ActivePotionBuff>> playerBuffs = new ConcurrentHashMap<>();

    public AlchemistBuffManager(JavaPlugin plugin) {
        new BukkitRunnable() {
            @Override
            public void run() {
                long now = System.currentTimeMillis();
                playerBuffs.entrySet().removeIf(playerEntry -> {
                    Map<String, ActivePotionBuff> types = playerEntry.getValue();
                    types.entrySet().removeIf(buffEntry -> now >= buffEntry.getValue().expiryTime);
                    return types.isEmpty();
                });
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    public void applyBuff(UUID uuid, String statName, double amount, int durationMinutes) {
        if (durationMinutes <= 0) return;
        applyBuffSeconds(uuid, statName, amount, durationMinutes * 60);
    }

    public void applyBuffSeconds(UUID uuid, String statName, double amount, int durationSeconds) {
        if (uuid == null || statName == null || statName.isEmpty()) return;
        if (amount == 0 || Double.isNaN(amount) || Double.isInfinite(amount) || durationSeconds <= 0) return;

        long expiry = System.currentTimeMillis() + (durationSeconds * 1000L);
        Map<String, ActivePotionBuff> map = playerBuffs.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
        // Ghi đè đơn lẻ theo cùng key stat (dùng cho trường hợp gọi lẻ)
        map.put(statName, new ActivePotionBuff(amount, expiry));
    }

    /**
     * Thay thế nguyên tử toàn bộ bộ customStats hiện có bằng bộ buff mới.
     * Nếu newBuffs rỗng hoặc không còn chỉ số hợp lệ, KHÔNG xóa buff cũ.
     * @return true nếu có ít nhất 1 buff cũ còn hạn vừa bị thay thế.
     */
    public boolean replaceBuffs(UUID uuid, Map<String, Double> newBuffs, int durationMinutes) {
        if (durationMinutes <= 0) return false;
        return replaceBuffsSeconds(uuid, newBuffs, durationMinutes * 60);
    }

    public boolean replaceBuffsSeconds(UUID uuid, Map<String, Double> newBuffs, int durationSeconds) {
        if (uuid == null || newBuffs == null || newBuffs.isEmpty() || durationSeconds <= 0) return false;

        long now = System.currentTimeMillis();
        long expiry = now + (durationSeconds * 1000L);
        Map<String, ActivePotionBuff> nextMap = new ConcurrentHashMap<>();

        for (Map.Entry<String, Double> entry : newBuffs.entrySet()) {
            String statName = entry.getKey();
            Double amount = entry.getValue();
            if (statName == null || statName.isEmpty() || amount == null) continue;
            if (amount == 0.0 || !Double.isFinite(amount)) continue;
            nextMap.put(statName, new ActivePotionBuff(amount, expiry));
        }

        if (nextMap.isEmpty()) return false;

        Map<String, ActivePotionBuff> previous = playerBuffs.put(uuid, nextMap);
        if (previous == null || previous.isEmpty()) return false;

        for (ActivePotionBuff oldBuff : previous.values()) {
            if (now < oldBuff.expiryTime) {
                return true;
            }
        }
        return false;
    }

    public double getBonus(UUID uuid, String statName) {
        if (uuid == null || statName == null || statName.isEmpty()) return 0;

        Map<String, ActivePotionBuff> types = playerBuffs.get(uuid);
        if (types == null) return 0;

        ActivePotionBuff buff = types.get(statName);
        if (buff == null) return 0;

        if (System.currentTimeMillis() >= buff.expiryTime) {
            types.remove(statName);
            if (types.isEmpty()) {
                playerBuffs.remove(uuid, types);
            }
            return 0;
        }
        return buff.amount;
    }

    public long getRemainingSeconds(UUID uuid, String statName) {
        if (uuid == null || statName == null || statName.isEmpty()) return 0L;

        Map<String, ActivePotionBuff> types = playerBuffs.get(uuid);
        if (types == null) return 0L;

        ActivePotionBuff buff = types.get(statName);
        if (buff == null) return 0L;

        long remainingMs = buff.expiryTime - System.currentTimeMillis();
        if (remainingMs <= 0L) {
            types.remove(statName);
            if (types.isEmpty()) {
                playerBuffs.remove(uuid, types);
            }
            return 0L;
        }
        return (remainingMs + 999L) / 1000L;
    }

    public Map<String, Double> getActiveBuffs(UUID uuid) {
        if (uuid == null) return Collections.emptyMap();

        Map<String, ActivePotionBuff> types = playerBuffs.get(uuid);
        if (types == null || types.isEmpty()) return Collections.emptyMap();

        long now = System.currentTimeMillis();
        Map<String, Double> snapshot = new HashMap<>();
        for (Map.Entry<String, ActivePotionBuff> entry : types.entrySet()) {
            if (now < entry.getValue().expiryTime) {
                snapshot.put(entry.getKey(), entry.getValue().amount);
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    public void clearBuff(UUID uuid, String statName) {
        if (uuid == null || statName == null || statName.isEmpty()) return;
        Map<String, ActivePotionBuff> types = playerBuffs.get(uuid);
        if (types == null) return;
        types.remove(statName);
        if (types.isEmpty()) {
            playerBuffs.remove(uuid, types);
        }
    }

    public void clearPlayer(UUID uuid) {
        if (uuid == null) return;
        playerBuffs.remove(uuid);
    }
}