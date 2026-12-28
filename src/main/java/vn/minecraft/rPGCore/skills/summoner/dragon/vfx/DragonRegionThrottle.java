//package vn.minecraft.rPGCore.skills.summoner.dragon.vfx;
//
//import org.bukkit.Location;
//import org.bukkit.World;
//
//import java.util.HashMap;
//import java.util.Map;
//import java.util.UUID;
//
///**
// * Chặn tần suất VFX/SFX theo ô 32x32 block (chỉ gọi trên main thread của Bukkit).
// * Khác khu không chặn nhau; chung 1 Boss tự gộp trần hạt/tiếng, tự dọn key cũ để tránh leak RAM.
// */
//public final class DragonRegionThrottle {
//
//    private final long cooldownMs;
//    private final Map<UUID, Map<Long, Long>> byWorld = new HashMap<>();
//    private long lastPruneAt = 0L;
//
//    public DragonRegionThrottle(long cooldownMs) {
//        this.cooldownMs = cooldownMs;
//    }
//
//    public boolean tryAcquire(Location loc) {
//        World w = (loc != null) ? loc.getWorld() : null;
//        if (w == null) return false;
//
//        long now = System.currentTimeMillis();
//        if (now - lastPruneAt >= 30_000L) {
//            lastPruneAt = now;
//            prune(now);
//        }
//
//        Map<Long, Long> worldMap = byWorld.computeIfAbsent(w.getUID(), k -> new HashMap<>());
//        long key = packCell(loc.getBlockX() >> 5, loc.getBlockZ() >> 5);
//        Long prev = worldMap.get(key);
//        if (prev != null && now - prev < cooldownMs) {
//            return false;
//        }
//        worldMap.put(key, now);
//        return true;
//    }
//
//    private static long packCell(int cellX, int cellZ) {
//        return (((long) cellX) << 32) | (cellZ & 0xFFFFFFFFL);
//    }
//
//    private void prune(long now) {
//        long expireBefore = now - Math.max(cooldownMs * 4L, 10_000L);
//        byWorld.values().removeIf(worldMap -> {
//            worldMap.values().removeIf(ts -> ts < expireBefore);
//            return worldMap.isEmpty();
//        });
//    }
//}