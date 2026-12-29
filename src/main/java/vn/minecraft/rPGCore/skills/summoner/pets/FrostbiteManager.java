package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class FrostbiteManager {

    public static final String META_FROZEN_EXPIRE = "Frost_Frozen_Expire";
    public static final String META_FROZEN_IMMUNE_EXPIRE = "Frost_Frozen_Immune_Expire";

    public static final int MAX_FROSTBITE = 100;
    public static final int FROZEN_DURATION_TICKS = 60;      // 3s
    public static final long FROZEN_DURATION_MS = 3000L;     // 3s
    public static final long IMMUNE_DURATION_MS = 12000L;    // 12s
    public static final double SHATTER_BONUS_MULT = 1.40;    // +40% ST phá băng

    // Gom xử lý mỗi 5 ticks (0.25s) và cộng +5 điểm -> tương đương 1 điểm/tick (20 điểm/s) nhưng nhẹ ~5 lần
    private static final long TICK_INTERVAL = 5L;
    private static final int TRAIL_POINTS_PER_PULSE = 5;
    private static final long DECAY_DELAY_MS = 3000L;
    private static final int DECAY_AMOUNT = 10;              // -10 điểm / 0.5s khi rời băng 3s
    private static final int MAX_PATCHES = 120;
    private static final double PATCH_MERGE_DIST_SQ = 0.81;  // 0.9 block

    private static final Particle.DustOptions TRAIL_DUST =
            new Particle.DustOptions(Color.fromRGB(150, 225, 255), 1.1f);

    private static JavaPlugin pluginRef;
    private static BukkitTask tickerTask;
    private static long tickCounter = 0L;

    private static final List<FrostPatch> activePatches = new ArrayList<>();
    private static final Map<UUID, Integer> frostPoints = new HashMap<>();
    private static final Map<UUID, Long> lastFrostTime = new HashMap<>();
    private static final Map<UUID, Long> frozenExpireMap = new HashMap<>();
    private static final Map<UUID, Long> immuneExpireMap = new HashMap<>();

    private FrostbiteManager() {}

    private static final class FrostPatch {
        final UUID worldId;
        final double x;
        final double y;
        final double z;
        final double radius;
        final UUID ownerId;
        final UUID sourcePetId;
        long expireMs;

        FrostPatch(UUID worldId, double x, double y, double z, double radius,
                   UUID ownerId, UUID sourcePetId, long expireMs) {
            this.worldId = worldId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.radius = radius;
            this.ownerId = ownerId;
            this.sourcePetId = sourcePetId;
            this.expireMs = expireMs;
        }
    }

    public static void ensureStarted(JavaPlugin plugin) {
        if (plugin == null) return;
        pluginRef = plugin;
        if (tickerTask != null && !tickerTask.isCancelled()) return;

        tickerTask = new BukkitRunnable() {
            @Override
            public void run() {
                tickAll();
            }
        }.runTaskTimer(plugin, TICK_INTERVAL, TICK_INTERVAL);
    }

    public static void shutdown() {
        if (tickerTask != null) {
            tickerTask.cancel();
            tickerTask = null;
        }
        pluginRef = null;
        activePatches.clear();
        frostPoints.clear();
        lastFrostTime.clear();
        frozenExpireMap.clear();
        immuneExpireMap.clear();
    }

    public static void addFrostPatch(Location center, double radius, UUID ownerId, UUID sourcePetId, long durationMs) {
        if (center == null || center.getWorld() == null || ownerId == null || sourcePetId == null) return;
        if (radius <= 0.0 || durationMs <= 0L) return;

        long expire = System.currentTimeMillis() + durationMs;
        UUID worldId = center.getWorld().getUID();

        // Gộp nếu cùng 1 con gấu vừa đặt ô băng quá sát nhau để tránh rác & lag
        for (FrostPatch p : activePatches) {
            if (!p.sourcePetId.equals(sourcePetId) || !p.worldId.equals(worldId)) continue;
            double dx = p.x - center.getX();
            double dz = p.z - center.getZ();
            if ((dx * dx + dz * dz) < PATCH_MERGE_DIST_SQ && Math.abs(p.y - center.getY()) < 1.5) {
                p.expireMs = Math.max(p.expireMs, expire);
                return;
            }
        }

        if (activePatches.size() >= MAX_PATCHES) {
            activePatches.remove(0);
        }
        activePatches.add(new FrostPatch(
                worldId, center.getX(), center.getY() + 0.08, center.getZ(),
                radius, ownerId, sourcePetId, expire
        ));
    }

    public static boolean isFrozen(LivingEntity target) {
        if (target == null || !target.isValid() || target.isDead()) return false;
        long now = System.currentTimeMillis();
        long expire = 0L;
        if (target.hasMetadata(META_FROZEN_EXPIRE) && !target.getMetadata(META_FROZEN_EXPIRE).isEmpty()) {
            expire = target.getMetadata(META_FROZEN_EXPIRE).get(0).asLong();
        } else {
            Long mapExpire = frozenExpireMap.get(target.getUniqueId());
            if (mapExpire != null) expire = mapExpire;
        }
        if (now >= expire) return false;
        return target.hasMetadata("Immune_To_CC") || StatusEffectManager.isRooted(target);
    }

    public static boolean isImmune(LivingEntity target) {
        if (target == null) return false;
        return isImmune(target.getUniqueId(), target, System.currentTimeMillis());
    }

    private static boolean isImmune(UUID id, LivingEntity target, long now) {
        Long mapImmune = immuneExpireMap.get(id);
        if (mapImmune != null && now < mapImmune) return true;
        if (target != null && target.hasMetadata(META_FROZEN_IMMUNE_EXPIRE)
                && !target.getMetadata(META_FROZEN_IMMUNE_EXPIRE).isEmpty()) {
            long expire = target.getMetadata(META_FROZEN_IMMUNE_EXPIRE).get(0).asLong();
            if (now < expire) return true;
        }
        return false;
    }

    public static int getFrostPoints(LivingEntity target) {
        if (target == null) return 0;
        return frostPoints.getOrDefault(target.getUniqueId(), 0);
    }

    /**
     * Cộng điểm Hàn Băng. Trả về true nếu lần cộng này kích hoạt Đông Cứng.
     */
    public static boolean addFrostbite(LivingEntity target, int amount) {
        if (target == null || amount <= 0 || !target.isValid() || target.isDead()) return false;
        if (pluginRef == null) return false;

        UUID id = target.getUniqueId();
        long now = System.currentTimeMillis();

        // Bịt cửa sổ ~0.25s khi Đông Cứng vừa hết hạn tự nhiên (hoặc Root hết sớm do kháng hiệu ứng)
        Long activeExpire = frozenExpireMap.get(id);
        if (activeExpire == null && target.hasMetadata(META_FROZEN_EXPIRE)
                && !target.getMetadata(META_FROZEN_EXPIRE).isEmpty()) {
            activeExpire = target.getMetadata(META_FROZEN_EXPIRE).get(0).asLong();
        }
        if (activeExpire != null) {
            boolean rootEnded = !target.hasMetadata("Immune_To_CC") && !StatusEffectManager.isRooted(target);
            if (now < activeExpire && !rootEnded) return false;
            frozenExpireMap.remove(id);
            target.removeMetadata(META_FROZEN_EXPIRE, pluginRef);
            target.setFreezeTicks(0);
            grantImmunity(target, now);
            return false;
        }

        if (isImmune(id, target, now)) return false;

        int next = frostPoints.getOrDefault(id, 0) + amount;
        lastFrostTime.put(id, now);

        if (next >= MAX_FROSTBITE) {
            triggerFreeze(target, now);
            return true;
        }

        frostPoints.put(id, next);
        updateFreezeVisual(target, next);
        return false;
    }

    private static void triggerFreeze(LivingEntity target, long now) {
        UUID id = target.getUniqueId();
        boolean immuneToCc = target.hasMetadata("Immune_To_CC");

        frostPoints.remove(id);
        lastFrostTime.remove(id);

        // Dùng Root có kháng hiệu ứng thay cho Slow 200% (tách khỏi Set swift 4 và khóa nhảy chuẩn)
        // Boss có Immune_To_CC vẫn nhận dấu ấn Tê Cóng (ăn +40% ST phá băng) nhưng không bị khóa di chuyển
        if (!immuneToCc) {
            StatusEffectManager.applyResistableRoot(target, FROZEN_DURATION_TICKS);
            if (!StatusEffectManager.isRooted(target)) {
                target.setFreezeTicks(0);
                return;
            }
        }

        // Đặt trần 3s; với mục tiêu bị kháng Root, isFrozen()/tickAll()/addFrostbite() tự kết thúc ngay khi Root hết
        long expire = now + FROZEN_DURATION_MS;
        frozenExpireMap.put(id, expire);
        target.setMetadata(META_FROZEN_EXPIRE, new FixedMetadataValue(pluginRef, expire));

        int maxFreeze = Math.max(20, target.getMaxFreezeTicks());
        target.setFreezeTicks(maxFreeze - 1);

        World world = target.getWorld();
        if (world != null) {
            Location loc = target.getLocation().add(0, target.getHeight() * 0.5, 0);
            world.playSound(loc, Sound.BLOCK_GLASS_PLACE, 0.9f, 0.65f);
            world.spawnParticle(Particle.BLOCK, loc, 18, 0.4, 0.5, 0.4, 0.05, Material.BLUE_ICE.createBlockData());
            world.spawnParticle(Particle.SNOWFLAKE, loc, 12, 0.45, 0.5, 0.45, 0.02);
        }
    }

    /**
     * Gọi NGAY TRƯỚC khi gây sát thương & hất văng phá băng.
     * Trả về true nếu mục tiêu đang bị Đông Cứng (để caller nhân x1.40 ST).
     */
    public static boolean consumeFreezeAndGrantImmunity(LivingEntity target) {
        if (!isFrozen(target)) return false;

        UUID id = target.getUniqueId();
        long now = System.currentTimeMillis();

        frozenExpireMap.remove(id);
        if (pluginRef != null) {
            target.removeMetadata(META_FROZEN_EXPIRE, pluginRef);
        }

        if (!target.hasMetadata("Immune_To_CC")) {
            StatusEffectManager.removeAbsoluteRoot(target);
        }
        target.setFreezeTicks(0);
        grantImmunity(target, now);

        World world = target.getWorld();
        if (world != null) {
            Location loc = target.getLocation().add(0, target.getHeight() * 0.5, 0);
            world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.0f, 1.25f);
            world.spawnParticle(Particle.BLOCK, loc, 26, 0.5, 0.5, 0.5, 0.12, Material.BLUE_ICE.createBlockData());
            world.spawnParticle(Particle.SNOWFLAKE, loc, 16, 0.5, 0.5, 0.5, 0.08);
        }
        return true;
    }

    /**
     * Thanh tẩy trạng thái Đông Cứng (gỡ kèm Root băng).
     */
    public static void clearFrozenState(LivingEntity target) {
        if (target == null) return;
        UUID id = target.getUniqueId();
        frostPoints.remove(id);
        lastFrostTime.remove(id);
        frozenExpireMap.remove(id);
        if (pluginRef != null) {
            target.removeMetadata(META_FROZEN_EXPIRE, pluginRef);
        }
        if (!target.hasMetadata("Immune_To_CC")) {
            StatusEffectManager.removeAbsoluteRoot(target);
        }
        target.setFreezeTicks(0);
    }

    private static void grantImmunity(LivingEntity target, long now) {
        UUID id = target.getUniqueId();
        frostPoints.remove(id);
        lastFrostTime.remove(id);

        long immuneUntil = now + IMMUNE_DURATION_MS;
        immuneExpireMap.put(id, immuneUntil);
        if (pluginRef != null) {
            target.setMetadata(META_FROZEN_IMMUNE_EXPIRE, new FixedMetadataValue(pluginRef, immuneUntil));
        }
    }

    private static void updateFreezeVisual(LivingEntity target, int points) {
        int maxFreeze = Math.max(20, target.getMaxFreezeTicks() - 1);
        int ticks = Math.min(maxFreeze, (int) Math.round((points / (double) MAX_FROSTBITE) * maxFreeze));
        if (ticks > 0) {
            target.setFreezeTicks(ticks);
        }
    }

    public static void applyKnockback(LivingEntity victim, Location sourceLoc, double horizontalPower, double verticalPower) {
        if (victim == null || sourceLoc == null || victim.isDead() || !victim.isValid()) return;
        if (victim.getWorld() == null || sourceLoc.getWorld() == null || !victim.getWorld().equals(sourceLoc.getWorld())) return;
        if (victim.hasMetadata("Immune_To_CC")) return;

        Vector dir = victim.getLocation().toVector().subtract(sourceLoc.toVector());
        dir.setY(0);
        if (dir.lengthSquared() < 0.0001) {
            dir = sourceLoc.getDirection().setY(0);
        }
        if (dir.lengthSquared() < 0.0001) {
            dir = new Vector(1, 0, 0);
        }
        dir.normalize().multiply(horizontalPower);
        dir.setY(verticalPower);

        Vector finalVel = StatusEffectManager.calculateResistedVelocity(victim, dir);
        victim.setVelocity(finalVel);
    }

    public static LivingEntity findNearestFrozenTarget(Player owner, Location origin, double radius) {
        if (owner == null || origin == null || origin.getWorld() == null) return null;
        LivingEntity best = null;
        double bestDistSq = radius * radius;

        for (Entity e : origin.getWorld().getNearbyEntities(origin, radius, 5.0, radius)) {
            if (!(e instanceof LivingEntity victim)) continue;
            if (!isFrozen(victim) || !CombatManager.canTarget(owner, victim)) continue;
            double dSq = victim.getLocation().distanceSquared(origin);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = victim;
            }
        }
        return best;
    }

    private static void tickAll() {
        long now = System.currentTimeMillis();
        tickCounter++;

        // 1. Quét toàn bộ vệt hàn băng (chống cộng dồn trùng lặp khi nhiều vệt đè lên nhau)
        Set<UUID> chilledThisPulse = new HashSet<>();
        Iterator<FrostPatch> patchIt = activePatches.iterator();
        while (patchIt.hasNext()) {
            FrostPatch patch = patchIt.next();
            if (now >= patch.expireMs) {
                patchIt.remove();
                continue;
            }

            World world = Bukkit.getWorld(patch.worldId);
            if (world == null) {
                patchIt.remove();
                continue;
            }

            int chunkX = ((int) Math.floor(patch.x)) >> 4;
            int chunkZ = ((int) Math.floor(patch.z)) >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) continue;

            Player owner = Bukkit.getPlayer(patch.ownerId);
            if (owner == null || !owner.isOnline()) {
                patchIt.remove();
                continue;
            }
            if (owner.isDead() || owner.getWorld() == null || !owner.getWorld().equals(world)) continue;

            Location center = new Location(world, patch.x, patch.y, patch.z);
            world.spawnParticle(Particle.SNOWFLAKE, center, 2, patch.radius * 0.45, 0.05, patch.radius * 0.45, 0.01);
            world.spawnParticle(Particle.DUST, center, 1, patch.radius * 0.35, 0.04, patch.radius * 0.35, 0, TRAIL_DUST);

            for (Entity e : world.getNearbyEntities(center, patch.radius, 1.5, patch.radius)) {
                if (!(e instanceof LivingEntity victim) || !victim.isValid() || victim.isDead()) continue;
                UUID vid = victim.getUniqueId();
                if (chilledThisPulse.contains(vid)) continue;
                if (!CombatManager.canTarget(owner, victim)) continue;

                chilledThisPulse.add(vid);
                addFrostbite(victim, TRAIL_POINTS_PER_PULSE);
            }
        }

        // 2. Xử lý hết hạn Đông Cứng tự nhiên (hoặc Root kết thúc sớm do kháng hiệu ứng) -> cấp miễn nhiễm 12s
        var frozenIt = frozenExpireMap.entrySet().iterator();
        while (frozenIt.hasNext()) {
            Map.Entry<UUID, Long> entry = frozenIt.next();
            UUID id = entry.getKey();
            long expire = entry.getValue();
            Entity e = Bukkit.getEntity(id);
            if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) {
                frozenIt.remove();
                frostPoints.remove(id);
                lastFrostTime.remove(id);
                continue;
            }
            boolean rootEnded = !target.hasMetadata("Immune_To_CC") && !StatusEffectManager.isRooted(target);
            if (now >= expire || rootEnded) {
                frozenIt.remove();
                if (pluginRef != null) {
                    target.removeMetadata(META_FROZEN_EXPIRE, pluginRef);
                }
                target.setFreezeTicks(0);
                grantImmunity(target, now);
            }
        }

        // 3. Giảm dần điểm Hàn Băng sau 3s rời băng (mỗi 0.5s = 2 nhịp)
        if (tickCounter % 2 == 0) {
            var ptIt = frostPoints.entrySet().iterator();
            while (ptIt.hasNext()) {
                Map.Entry<UUID, Integer> entry = ptIt.next();
                UUID id = entry.getKey();
                Entity e = Bukkit.getEntity(id);
                if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) {
                    ptIt.remove();
                    lastFrostTime.remove(id);
                    continue;
                }
                long last = lastFrostTime.getOrDefault(id, 0L);
                if (now - last < DECAY_DELAY_MS) continue;

                int remaining = entry.getValue() - DECAY_AMOUNT;
                if (remaining <= 0) {
                    ptIt.remove();
                    lastFrostTime.remove(id);
                    target.setFreezeTicks(0);
                } else {
                    entry.setValue(remaining);
                    updateFreezeVisual(target, remaining);
                }
            }
        }

        // 4. Dọn bộ nhớ miễn nhiễm cũ mỗi 5s (20 nhịp)
        if (tickCounter % 20 == 0) {
            immuneExpireMap.entrySet().removeIf(entry -> now >= entry.getValue());
        }
    }
}