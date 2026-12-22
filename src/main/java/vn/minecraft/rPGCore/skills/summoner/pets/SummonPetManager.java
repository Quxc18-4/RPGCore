package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Statistic;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class SummonPetManager {

    public static final String META_TARGET_STACK = "Summoner_Target_Stack";
    public static final String META_DEFEND_TARGET = "Summoner_Defend_Target";
    public static final String META_DEFEND_EXPIRY = "Summoner_Defend_Expiry";
    public static final String META_DEFEND_DEATHS = "Summoner_Defend_Deaths";

    public static final String META_PET_LIFESTEAL_POOL = "Pet_Lifesteal_Pool";
    public static final String META_PET_LIFESTEAL_FULL_TIMER = "Pet_Lifesteal_Full_Timer";

    private static final long DEFEND_EXPIRE_MS = 15_000L;
    private static final double MAX_TARGET_DISTANCE_SQ = 35.0 * 35.0;

    private static final Map<String, IPetProfile> profiles = new HashMap<>();
    private static final Set<UUID> petsWithLifeStealPool = new HashSet<>();

    public static void register(IPetProfile profile) {
        profiles.put(profile.getId(), profile);
    }

    public static IPetProfile getProfile(String id) {
        return profiles.get(id);
    }

    // ==========================================
    // HỒ CHỨA MÁU DÙNG CHUNG CHO THÚ TRIỆU HỒI (RÚT 20% MAX HP/GIÂY)
    // ==========================================
    public static void trackPetWithLifeStealPool(UUID petId) {
        if (petId != null) {
            petsWithLifeStealPool.add(petId);
        }
    }

    public static void clearPetLifeStealPool(LivingEntity pet) {
        if (pet == null) return;
        RPGCore plugin = RPGCore.getInstance();
        pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
        pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
        petsWithLifeStealPool.remove(pet.getUniqueId());
    }

    /**
     * Gọi 1 lần mỗi giây từ RegenTask (không tạo BukkitRunnable riêng cho từng thú).
     */
    public static void drainAllPetLifeStealPools() {
        if (petsWithLifeStealPool.isEmpty()) return;

        RPGCore plugin = RPGCore.getInstance();
        Iterator<UUID> it = petsWithLifeStealPool.iterator();

        while (it.hasNext()) {
            UUID petId = it.next();
            Entity ent = Bukkit.getEntity(petId);

            if (!(ent instanceof LivingEntity pet) || !pet.isValid() || pet.isDead()) {
                if (ent != null) {
                    ent.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                    ent.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                }
                it.remove();
                continue;
            }

            if (!pet.hasMetadata(META_PET_LIFESTEAL_POOL) || pet.getMetadata(META_PET_LIFESTEAL_POOL).isEmpty()) {
                pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                it.remove();
                continue;
            }

            // Tạm ngừng rút nếu thú đang dính Vết thương sâu (không xóa mất pool sớm)
            if (StatusEffectManager.isHealingBlocked(pet)) continue;

            double pool = pet.getMetadata(META_PET_LIFESTEAL_POOL).get(0).asDouble();
            if (pool <= 0.0001) {
                pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                it.remove();
                continue;
            }

            AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
            if (hpAttr == null || hpAttr.getValue() <= 0.0) {
                pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                it.remove();
                continue;
            }

            double maxHp = hpAttr.getValue();
            double drainAmount = Math.min(pool, maxHp * 0.20);
            pool = Math.max(0.0, pool - drainAmount);
            double currentHp = pet.getHealth();

            if (currentHp < maxHp) {
                double healAmount = Math.min(maxHp - currentHp, drainAmount);
                pet.setHealth(Math.min(maxHp, currentHp + healAmount));
                pet.getWorld().spawnParticle(
                        Particle.HEART,
                        pet.getLocation().add(0, Math.min(2.5, pet.getHeight() + 0.3), 0),
                        1, 0.3, 0.3, 0.3, 0
                );

                if (pool <= 0.0001) {
                    pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                    pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                    it.remove();
                } else {
                    pet.setMetadata(META_PET_LIFESTEAL_POOL, new FixedMetadataValue(plugin, pool));
                    if (pet.getHealth() >= maxHp - 0.001) {
                        pet.setMetadata(META_PET_LIFESTEAL_FULL_TIMER, new FixedMetadataValue(plugin, true));
                    } else {
                        pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                    }
                }
            } else {
                // Đã đầy máu >= 1 giây (2 nhịp RegenTask) -> xóa sạch pool
                if (pet.hasMetadata(META_PET_LIFESTEAL_FULL_TIMER)) {
                    pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                    pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                    it.remove();
                } else if (pool <= 0.0001) {
                    pet.removeMetadata(META_PET_LIFESTEAL_POOL, plugin);
                    pet.removeMetadata(META_PET_LIFESTEAL_FULL_TIMER, plugin);
                    it.remove();
                } else {
                    pet.setMetadata(META_PET_LIFESTEAL_POOL, new FixedMetadataValue(plugin, pool));
                    pet.setMetadata(META_PET_LIFESTEAL_FULL_TIMER, new FixedMetadataValue(plugin, true));
                }
            }
        }
    }

    // ==========================================
    // QUẢN LÝ CẢM BIẾN PHÒNG VỆ (DÙNG CHUNG)
    // ==========================================
    public static void recordDefendTarget(Player victim, LivingEntity attacker) {
        if (victim == null || attacker == null || attacker.equals(victim)) return;
        if (attacker instanceof ArmorStand || attacker.hasMetadata("Summoner_Pet")) return;
        if (!attacker.isValid() || attacker.isDead()) return;
        if (!CombatManager.canTarget(victim, attacker)) return;

        RPGCore plugin = RPGCore.getInstance();
        int deaths = (attacker instanceof Player) ? ((Player) attacker).getStatistic(Statistic.DEATHS) : -1;
        victim.setMetadata(META_DEFEND_TARGET, new FixedMetadataValue(plugin, attacker.getUniqueId().toString()));
        victim.setMetadata(META_DEFEND_EXPIRY, new FixedMetadataValue(plugin, System.currentTimeMillis() + DEFEND_EXPIRE_MS));
        victim.setMetadata(META_DEFEND_DEATHS, new FixedMetadataValue(plugin, deaths));
    }

    public static void clearDefendTarget(Player owner) {
        if (owner == null) return;
        RPGCore plugin = RPGCore.getInstance();
        owner.removeMetadata(META_DEFEND_TARGET, plugin);
        owner.removeMetadata(META_DEFEND_EXPIRY, plugin);
        owner.removeMetadata(META_DEFEND_DEATHS, plugin);
    }

    public static void clearDefendIfMatch(Player owner, UUID targetId) {
        if (owner == null || targetId == null || !owner.hasMetadata(META_DEFEND_TARGET)) return;
        List<MetadataValue> meta = owner.getMetadata(META_DEFEND_TARGET);
        if (meta != null && !meta.isEmpty() && targetId.toString().equals(meta.get(0).asString())) {
            clearDefendTarget(owner);
        }
    }

    // ==========================================
    // [BƯỚC 2]: TRẠM CHỈ HUY TRUNG TÂM (AI ĐIỀU PHỐI)
    // ==========================================
    public static LivingEntity getSmartTarget(Player owner) {
        if (owner == null || !owner.isOnline() || owner.isDead()) return null;

        // Đồng bộ trực tiếp với targetStacks của SummonerClass (chặn cửa sổ hở 0.5s khi mục tiêu vừa respawn)
        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());
        if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass) {
            ((SummonerClass) rpgOwner.getCurrentClass()).pruneOwnerTargets(owner, true);
        }

        // ƯU TIÊN SỐ 1: LỆNH CHỈ HUY BẰNG ROI (đã có TTL 15s & kiểm tra DEATHS bên SummonerClass)
        if (owner.hasMetadata(META_TARGET_STACK)) {
            List<MetadataValue> meta = owner.getMetadata(META_TARGET_STACK);
            if (meta != null && !meta.isEmpty()) {
                Object val = meta.get(0).value();
                if (val instanceof LinkedList) {
                    @SuppressWarnings("unchecked")
                    LinkedList<LivingEntity> stack = (LinkedList<LivingEntity>) val;
                    for (LivingEntity target : stack) {
                        if (isValidTargetInRange(owner, target) && CombatManager.canTarget(owner, target)) {
                            return target;
                        }
                    }
                }
            }
        }

        // ƯU TIÊN SỐ 2: CẢM BIẾN PHÒNG VỆ (15 Giây)
        if (owner.hasMetadata(META_DEFEND_TARGET) && owner.hasMetadata(META_DEFEND_EXPIRY)) {
            List<MetadataValue> targetMeta = owner.getMetadata(META_DEFEND_TARGET);
            List<MetadataValue> expiryMeta = owner.getMetadata(META_DEFEND_EXPIRY);
            if (targetMeta == null || targetMeta.isEmpty() || expiryMeta == null || expiryMeta.isEmpty()) {
                clearDefendTarget(owner);
                return null;
            }

            long expiryTime = expiryMeta.get(0).asLong();
            if (System.currentTimeMillis() >= expiryTime) {
                clearDefendTarget(owner);
                return null;
            }

            try {
                UUID attackerUUID = UUID.fromString(targetMeta.get(0).asString());
                Entity entity = Bukkit.getEntity(attackerUUID);
                if (!(entity instanceof LivingEntity)) {
                    clearDefendTarget(owner);
                    return null;
                }

                LivingEntity attacker = (LivingEntity) entity;
                if (!isValidTargetInRange(owner, attacker)) {
                    clearDefendTarget(owner);
                    return null;
                }

                // Chặn kẻ đánh lén (Player) chết -> hồi sinh -> TP lại trong vòng 15s
                if (attacker instanceof Player && owner.hasMetadata(META_DEFEND_DEATHS)) {
                    List<MetadataValue> deathMeta = owner.getMetadata(META_DEFEND_DEATHS);
                    if (deathMeta != null && !deathMeta.isEmpty()) {
                        int recordedDeaths = deathMeta.get(0).asInt();
                        if (recordedDeaths >= 0 && ((Player) attacker).getStatistic(Statistic.DEATHS) != recordedDeaths) {
                            clearDefendTarget(owner);
                            return null;
                        }
                    }
                }

                if (CombatManager.canTarget(owner, attacker)) {
                    return attacker;
                }
            } catch (IllegalArgumentException ignored) {
                clearDefendTarget(owner);
            }
        }

        // Không có lệnh chủ động, không ai đánh lén -> Đệ tử không đánh ai cả
        return null;
    }

    private static boolean isValidTargetInRange(Player owner, LivingEntity target) {
        if (target == null || !target.isValid() || target.isDead() || target.equals(owner)) return false;
        if (target instanceof Player && !((Player) target).isOnline()) return false;
        if (!target.getWorld().equals(owner.getWorld())) return false;
        return target.getLocation().distanceSquared(owner.getLocation()) <= MAX_TARGET_DISTANCE_SQ;
    }

    public static boolean handleOwnerFatalDamage(Player owner, RPGPlayer rpgOwner,
                                                 Collection<UUID> activePetIds,
                                                 EntityDamageEvent event) {
        if (activePetIds == null || activePetIds.isEmpty()) return false;

        for (UUID petId : activePetIds) {
            Entity ent = Bukkit.getEntity(petId);
            if (!(ent instanceof LivingEntity) || !ent.isValid() || ent.isDead()) continue;
            LivingEntity pet = (LivingEntity) ent;
            if (!pet.hasMetadata("Pet_Type")) continue;

            List<MetadataValue> meta = pet.getMetadata("Pet_Type");
            if (meta == null || meta.isEmpty()) continue;

            IPetProfile profile = getProfile(meta.get(0).asString());
            if (profile != null && profile.onOwnerFatalDamage(owner, rpgOwner, pet, event)) {
                return true;
            }
        }
        return false;
    }

    public static void handleOwnerDeath(Player owner, RPGPlayer rpgOwner,
                                        Collection<UUID> activePetIds) {
        if (activePetIds == null || activePetIds.isEmpty()) return;

        for (UUID petId : activePetIds) {
            Entity ent = Bukkit.getEntity(petId);
            if (!(ent instanceof LivingEntity) || !ent.isValid()) continue;
            LivingEntity pet = (LivingEntity) ent;
            if (!pet.hasMetadata("Pet_Type")) continue;

            List<MetadataValue> meta = pet.getMetadata("Pet_Type");
            if (meta == null || meta.isEmpty()) continue;

            IPetProfile profile = getProfile(meta.get(0).asString());
            if (profile != null) {
                profile.onOwnerDeath(owner, rpgOwner, pet);
            }
        }
    }

    // ==========================================
    // HIỂN THỊ TÊN & ĐẾM NGƯỢC DÙNG CHUNG
    // ==========================================
    /**
     * @param rawName      Tên thuần không kèm mã màu (VD: "Tinh Linh Ánh Sáng")
     * @param suffix       Phần phụ sau [LV. X] (VD: sao cấp), truyền null nếu không có
     * @param remainingSec Số giây còn lại; truyền số âm (< 0) để ẩn bộ đếm giờ
     */
    public static void updateDisplayName(LivingEntity pet, String rawName, int skillLevel, String suffix, long remainingSec) {
        if (pet == null || rawName == null) return;

        String color = "§f";
        if (pet.hasMetadata("Pet_Type")) {
            List<MetadataValue> typeMeta = pet.getMetadata("Pet_Type");
            if (typeMeta != null && !typeMeta.isEmpty()) {
                IPetProfile profile = getProfile(typeMeta.get(0).asString());
                if (profile != null && profile.getNameColor() != null) {
                    color = profile.getNameColor();
                }
            }
        }

        StringBuilder sb = new StringBuilder(color)
                .append(rawName)
                .append(" §7[LV. ").append(skillLevel).append("]");
        if (suffix != null && !suffix.isEmpty()) {
            sb.append(" ").append(suffix);
        }
        if (remainingSec >= 0) {
            sb.append(" §7(").append(remainingSec).append("s)");
        }
        pet.setCustomName(sb.toString());
        pet.setCustomNameVisible(true);
    }

    public static void updateDisplayName(LivingEntity pet, String rawName, int skillLevel, long remainingSec) {
        updateDisplayName(pet, rawName, skillLevel, null, remainingSec);
    }
    // ==========================================
    // HELPER DÙNG CHUNG CHO TOÀN BỘ PET PROFILE (DRY)
    // ==========================================
    public static boolean isPetType(Entity entity, String expectedType) {
        if (entity == null || expectedType == null || !entity.hasMetadata("Pet_Type")) return false;
        List<MetadataValue> meta = entity.getMetadata("Pet_Type");
        return meta != null && !meta.isEmpty() && expectedType.equals(meta.get(0).asString());
    }

    public static Player getOwnerPlayer(Entity pet) {
        if (pet == null || !pet.hasMetadata("Summoner_Pet")) return null;
        List<MetadataValue> meta = pet.getMetadata("Summoner_Pet");
        if (meta == null || meta.isEmpty()) return null;
        try {
            return Bukkit.getPlayer(UUID.fromString(meta.get(0).asString()));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static boolean isOwnerReady(Player owner) {
        return owner != null && owner.isOnline() && !owner.isDead();
    }

    public static long getLongMeta(Entity entity, String key, long defaultValue) {
        if (entity == null || !entity.hasMetadata(key)) return defaultValue;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asLong() : defaultValue;
    }

    public static boolean canSee(Location start, Location end) {
        if (start == null || end == null || start.getWorld() == null || !start.getWorld().equals(end.getWorld())) {
            return false;
        }
        Vector direction = end.toVector().subtract(start.toVector());
        double distance = direction.length();
        if (distance <= 1.0) return true;
        RayTraceResult result = start.getWorld().rayTraceBlocks(
                start, direction.multiply(1.0 / distance), distance, FluidCollisionMode.NEVER, true
        );
        return result == null;
    }

    public static void dealPetSkillDamage(Player owner, LivingEntity pet, LivingEntity target,
                                          double skillMultiplier, boolean applySkillPenalty) {
        if (!isOwnerReady(owner) || pet == null) return;
        if (target == null || !target.isValid() || target.isDead()) return;
        if (!CombatManager.canTarget(owner, target)) return;

        RPGCore plugin = RPGCore.getInstance();
        RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
        if (rpgOwner == null) return;

        double finalDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, target, 0, skillMultiplier);
        if (finalDmg <= 0.0) return;

        boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
        if (!hadGhostLock) {
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
        }
        try {
            CombatManager.applyPetSkillDamage(owner, pet, target, finalDmg, applySkillPenalty, true);
        } finally {
            if (!hadGhostLock) {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }
        }
    }

    public static void unregisterAndCleanupPet(LivingEntity pet) {
        if (pet == null) return;
        clearPetLifeStealPool(pet);

        if (!pet.hasMetadata("Summoner_Pet")) return;
        List<MetadataValue> meta = pet.getMetadata("Summoner_Pet");
        if (meta == null || meta.isEmpty()) return;

        try {
            UUID ownerId = UUID.fromString(meta.get(0).asString());
            RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(ownerId);
            if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass summonerClass) {
                summonerClass.unregisterPet(pet.getUniqueId(), rpgOwner);
            }
        } catch (IllegalArgumentException ignored) {}
    }
}