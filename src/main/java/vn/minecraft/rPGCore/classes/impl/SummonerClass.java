package vn.minecraft.rPGCore.classes.impl;

import io.lumine.mythic.bukkit.MythicBukkit;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.DragonSummonUltimateSkill;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SummonerClass extends RPGClass {

    // ==========================================
    // CẤU HÌNH QUẢN LÝ AGGRO & STACK MỤC TIÊU
    // ==========================================
    private static final long TARGET_EXPIRE_MS = 15_000L;       // Tự pop sau 15s không đánh/bị đánh lại
    private static final long TARGET_CLEANUP_PERIOD_TICKS = 10L; // Quét mỗi 0.5s (bỏ qua nếu rỗng)
    private static final int MAX_TARGET_STACK_SIZE = 8;
    private static final double MAX_TARGET_DISTANCE = 35.0;
    private static final double PET_COMMAND_RANGE = 25.0;
    private static final int THREAT_RESET_AMOUNT = 999_999_999;

    private static final String META_WHIP_COOLDOWN = "Summoner_Whip_Cooldown";
    private static final String META_RESONANCE_STATS = "Resonance_Stats";
    private static final String META_TARGET_STACK = "Summoner_Target_Stack";

    private final Map<UUID, PetInfo> reservedPets = new ConcurrentHashMap<>();
    private final Map<UUID, LinkedList<TargetRecord>> targetStacks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> whipCooldownEnd = new ConcurrentHashMap<>();

    private BukkitTask petCleanupTask;
    private BukkitTask targetCleanupTask;

    private static class TargetRecord {
        final UUID targetId;
        final int initialDeaths; // >= 0 cho Player để bắt chết/respawn nhanh, -1 cho mob thường
        long expireAt;

        TargetRecord(UUID targetId, int initialDeaths, long expireAt) {
            this.targetId = targetId;
            this.initialDeaths = initialDeaths;
            this.expireAt = expireAt;
        }
    }

    // ==========================================
    // CONSTRUCTOR & TASK QUÉT RÁC / TỰ POP AGGRO
    // ==========================================
    public SummonerClass(String id, String displayName, Material icon, List<String> description,
                         double maxHealth, double maxResource, ResourceType resourceType,
                         double regenRate, boolean enchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, enchanted);
        startSummonerTasks(RPGCore.getInstance());
    }

    private void cancelSummonerTasks() {
        if (petCleanupTask != null) {
            petCleanupTask.cancel();
            petCleanupTask = null;
        }
        if (targetCleanupTask != null) {
            targetCleanupTask.cancel();
            targetCleanupTask = null;
        }
    }

    public void startSummonerTasks(RPGCore core) {
        if (core == null || !core.isEnabled()) return;
        cancelSummonerTasks();

        // Task 1: Quét thú chết/hủy mỗi 8 giây
        petCleanupTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!core.isEnabled() || reservedPets.isEmpty()) return;
                vn.minecraft.rPGCore.player.PlayerManager pm = core.getPlayerManager();
                if (pm == null) return;

                for (Map.Entry<UUID, PetInfo> entry : new ArrayList<>(reservedPets.entrySet())) {
                    Entity pet = Bukkit.getEntity(entry.getKey());

                    if (pet == null || !pet.isValid() || pet.isDead()) {
                        RPGPlayer owner = pm.getRPGPlayer(entry.getValue().ownerId);
                        if (owner != null) {
                            unregisterPet(entry.getKey(), owner);
                        } else {
                            reservedPets.remove(entry.getKey());
                        }
                    }
                }
            }
        }.runTaskTimer(core, 160L, 160L);

        // Task 2: Tự pop mục tiêu hết hạn / đã chết / đã respawn khỏi stack mỗi 0.5 giây
        targetCleanupTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!core.isEnabled() || targetStacks.isEmpty()) return;

                for (UUID ownerId : new ArrayList<>(targetStacks.keySet())) {
                    Player owner = Bukkit.getPlayer(ownerId);
                    if (owner == null || !owner.isOnline()) {
                        targetStacks.remove(ownerId);
                        continue;
                    }
                    pruneOwnerTargets(owner, true);
                }
            }
        }.runTaskTimer(core, 20L, TARGET_CLEANUP_PERIOD_TICKS);
    }

    private Map<String, Double> getResonanceBuffs(Player player) {
        if (player == null || !player.hasMetadata(META_RESONANCE_STATS)) return null;
        List<MetadataValue> meta = player.getMetadata(META_RESONANCE_STATS);
        if (meta == null || meta.isEmpty()) return null;
        Object val = meta.get(0).value();
        if (val instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Double> buffs = (Map<String, Double>) val;
            return buffs;
        }
        return null;
    }

    private static double safeMapDouble(Map<String, Double> map, String key, double fallback) {
        if (map == null) return fallback;
        Double val = map.get(key);
        return (val != null && Double.isFinite(val)) ? val : fallback;
    }

    private void pruneExpiredWhipCooldowns(long now) {
        if (whipCooldownEnd.size() <= 64) return;
        whipCooldownEnd.entrySet().removeIf(entry -> {
            UUID id = entry.getKey();
            Long end = entry.getValue();
            if (id == null || end == null || end <= now) return true;
            Player p = Bukkit.getPlayer(id);
            return p == null || !p.isOnline();
        });
    }

    public static class PetInfo {
        public final UUID ownerId;
        public final double manaReserved;
        public final String petName;

        public PetInfo(UUID ownerId, double manaReserved, String petName) {
            this.ownerId = ownerId;
            this.manaReserved = manaReserved;
            this.petName = petName;
        }
    }

    public void registerPet(UUID petId, double manaReserved, RPGPlayer owner, String petName) {
        if (petId == null || owner == null || owner.getBukkitPlayer() == null) return;
        double safeMana = Double.isFinite(manaReserved) ? Math.max(0.0, manaReserved) : 0.0;
        reservedPets.put(petId, new PetInfo(owner.getBukkitPlayer().getUniqueId(), safeMana, petName));
        owner.addReservedResource(safeMana);
    }

    public double getPetLockedMana(UUID petId, double fallback) {
        if (petId == null) return fallback;
        PetInfo info = reservedPets.get(petId);
        return (info != null) ? info.manaReserved : fallback;
    }

    /**
     * Cập nhật khóa Mana tại chỗ (oldPetId == newPetId), chuyển khóa khi tiến hóa
     * (oldPetId != newPetId), hoặc đăng ký mới (oldPetId == null) mà không hoàn trả/nhảy thanh Mana.
     */
    public void updateOrTransferPetLock(UUID oldPetId, UUID newPetId,
                                        double newManaCost, String newName, RPGPlayer owner) {
        if (newPetId == null || owner == null) return;
        double safeNewMana = Double.isFinite(newManaCost) ? Math.max(0.0, newManaCost) : 0.0;
        PetInfo old = (oldPetId != null) ? reservedPets.remove(oldPetId) : null;
        double oldMana = (old != null) ? old.manaReserved : 0.0;
        double delta = safeNewMana - oldMana;
        UUID ownerId = (old != null)
                ? old.ownerId
                : (owner.getBukkitPlayer() != null ? owner.getBukkitPlayer().getUniqueId() : null);
        if (ownerId == null) return;

        reservedPets.put(newPetId, new PetInfo(ownerId, safeNewMana, newName));
        if (delta > 0) {
            owner.addReservedResource(delta);
        } else if (delta < 0) {
            owner.freeReservedResource(-delta);
        }
    }

    public void unregisterPet(UUID petId, RPGPlayer owner) {
        if (petId == null) return;
        if (DragonSummonUltimateSkill.isDragonLockEntity(petId)) {
            DragonSummonUltimateSkill.handleExternalUnregister(petId, this, owner);
            return;
        }
        PetInfo info = reservedPets.remove(petId);
        Player bukkitOwner = (owner != null) ? owner.getBukkitPlayer() : null;

        if (info != null && owner != null) {
            owner.freeReservedResource(info.manaReserved);
            owner.setCurrentResource(owner.getCurrentResource() + info.manaReserved);
            if (bukkitOwner != null && bukkitOwner.isOnline()) {
                bukkitOwner.sendMessage("§b§l[!] §f" + info.petName + " đã biến mất. Hoàn trả §b" + (int) info.manaReserved + " Mana§f!");
            }
        }

        // Dọn metadata Allay nếu thú bị hủy/chết/hi sinh/unsummon đúng là Allay đang theo dõi
        RPGCore plugin = RPGCore.getInstance();
        if (plugin != null && bukkitOwner != null
                && bukkitOwner.hasMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY)) {
            List<MetadataValue> meta = bukkitOwner.getMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY);
            if (meta != null && !meta.isEmpty() && petId.toString().equals(meta.get(0).asString())) {
                bukkitOwner.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
                bukkitOwner.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
            }
        }
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> currentStats) {
        if (rpgPlayer == null || currentStats == null) return;

        double totalCdr = safeMapDouble(currentStats, "Giảm hồi chiêu", 0.0) + 8.0;

        if (totalCdr > 40.0) {
            double bonusMana = (totalCdr - 40.0) * 5.0;
            currentStats.put("Năng lượng tối đa", safeMapDouble(currentStats, "Năng lượng tối đa", 0.0) + bonusMana);
        }

        currentStats.put("Giảm hồi chiêu", totalCdr);

        double intStat = (rpgPlayer.getAttributeData() != null) ? rpgPlayer.getAttributeData().getAttribute("INT") : 0.0;
        if (!Double.isFinite(intStat)) intStat = 0.0;
        double finalMaxMana = Math.max(0.0, this.getMaxResource() + (intStat * 1.0) + safeMapDouble(currentStats, "Năng lượng tối đa", 0.0));
        currentStats.put("Sát thương Triệu hồi", Math.floor(finalMaxMana / 100.0) * 3.0);

        Player player = rpgPlayer.getBukkitPlayer();
        Map<String, Double> buffs = getResonanceBuffs(player);
        if (buffs != null) {
            if (buffs.containsKey("RegenRate")) {
                currentStats.put("Tỉ lệ hồi phục", safeMapDouble(currentStats, "Tỉ lệ hồi phục", 0.0) + safeMapDouble(buffs, "RegenRate", 0.0));
            }
            if (buffs.containsKey("EffectResistance")) {
                currentStats.put("Kháng hiệu ứng", safeMapDouble(currentStats, "Kháng hiệu ứng", 0.0) + safeMapDouble(buffs, "EffectResistance", 0.0));
            }
            if (buffs.containsKey("MoveSpeed")) {
                currentStats.put("Tốc độ di chuyển", safeMapDouble(currentStats, "Tốc độ di chuyển", 0.0) + (safeMapDouble(buffs, "MoveSpeed", 0.0) * 100.0));
            }
        }

        super.applyPassiveBonusStats(rpgPlayer, currentStats);
    }

    @Override
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null || player.getWorld() == null) return false;
        RPGCore core = RPGCore.getInstance();
        if (core == null) return false;

        if (DragonSummonUltimateSkill.isMountedOnDragon(player)) {
            player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§6[Long Vương] §7Đang cưỡi — chỉ di chuyển, bấm §eShift §7để xuống!"));
            return false;
        }

        long now = System.currentTimeMillis();
        pruneExpiredWhipCooldowns(now);
        long endMs = whipCooldownEnd.getOrDefault(player.getUniqueId(), 0L);
        if (player.hasMetadata(META_WHIP_COOLDOWN) && now < endMs) return false;

        double atkSpeed = safeMapDouble(rpgPlayer.getTotalStatsMap(), "Tốc độ đánh", 0.0);
        atkSpeed = Math.max(-75.0, Math.min(100.0, atkSpeed));
        long cooldownTicks = Math.round(Math.max(4.0, 12.0 * (1.0 - (atkSpeed / 100.0))));
        cooldownTicks = Math.max(4L, Math.min(21L, cooldownTicks));
        long expectedEnd = now + (cooldownTicks * 50L);

        UUID playerId = player.getUniqueId();
        whipCooldownEnd.put(playerId, expectedEnd);
        player.setMetadata(META_WHIP_COOLDOWN, new FixedMetadataValue(core, true));
        new BukkitRunnable() {
            @Override
            public void run() {
                long currentEnd = whipCooldownEnd.getOrDefault(playerId, 0L);
                if (currentEnd <= expectedEnd) {
                    whipCooldownEnd.remove(playerId);
                    if (player.hasMetadata(META_WHIP_COOLDOWN)) {
                        player.removeMetadata(META_WHIP_COOLDOWN, core);
                    }
                }
            }
        }.runTaskLater(core, cooldownTicks);

        double maxRange = 6.0;
        Location eyeLoc = player.getEyeLocation();
        Vector direction = eyeLoc.getDirection();
        if (direction.lengthSquared() < 1.0E-6) {
            direction = new Vector(0, 0, 1);
        } else {
            direction.normalize();
        }

        player.getWorld().playSound(eyeLoc, Sound.ITEM_LEAD_BREAK, 1.0f, 1.5f);
        player.getWorld().playSound(eyeLoc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 2.0f);

        // Check lengthSquared TRƯỚC khi normalize để tránh NaN khi nhìn thẳng lên/xuống
        Vector rightDir = direction.clone().crossProduct(new Vector(0, 1, 0));
        if (rightDir.lengthSquared() < 1.0E-6) {
            rightDir = new Vector(1, 0, 0);
        } else {
            rightDir.normalize();
        }

        for (double d = 1.0; d <= maxRange; d += 0.15) {
            Location basePoint = eyeLoc.clone().add(direction.clone().multiply(d));
            double curveRight = Math.sin((d / maxRange) * Math.PI) * 1.2;
            double sagDown = Math.sin((d / maxRange) * Math.PI) * 0.5;
            Location curvedPoint = basePoint.add(rightDir.clone().multiply(curveRight)).add(0, -sagDown, 0);
            player.getWorld().spawnParticle(Particle.ENCHANTED_HIT, curvedPoint, 1, 0.02, 0.02, 0.02, 0);
        }

        RayTraceResult result = player.getWorld().rayTrace(
                eyeLoc, direction, maxRange, org.bukkit.FluidCollisionMode.NEVER, true, 1.5,
                entity -> entity instanceof LivingEntity && !(entity instanceof ArmorStand) && CombatManager.canTarget(player, entity)
        );

        Location impactLoc;
        if (result != null && result.getHitPosition() != null) {
            impactLoc = new Location(player.getWorld(), result.getHitPosition().getX(), result.getHitPosition().getY(), result.getHitPosition().getZ());
        } else {
            impactLoc = eyeLoc.clone().add(direction.clone().multiply(maxRange));
        }

        player.getWorld().spawnParticle(Particle.SWEEP_ATTACK, impactLoc, 1, 0, 0, 0, 0);
        player.getWorld().spawnParticle(Particle.ENCHANT, impactLoc, 1, 0, 0, 0, 0);
        player.getWorld().spawnParticle(Particle.CRIT, impactLoc, 25, 1.0, 1.0, 1.0, 0.2);

        player.getWorld().playSound(impactLoc, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 0.5f, 2.0f);
        player.getWorld().playSound(impactLoc, Sound.ITEM_TRIDENT_HIT, 1.0f, 0.8f);

        List<LivingEntity> hitTargets = new ArrayList<>();
        if (impactLoc.getWorld() != null) {
            for (Entity e : impactLoc.getWorld().getNearbyEntities(impactLoc, 2.5, 2.0, 2.5)) {
                if (e instanceof LivingEntity living && !(e instanceof ArmorStand) && CombatManager.canTarget(player, e)) {
                    hitTargets.add(living);
                }
            }
        }

        boolean isMagic = rpgPlayer.getStats() != null && rpgPlayer.getStats().maxMagicalDamage > 0;
        List<LivingEntity> markedTargets = new ArrayList<>();
        boolean hitSomething = false;

        if (!hitTargets.isEmpty()) {
            hitSomething = true;
            Collections.shuffle(hitTargets);
            int markedCount = 0;
            String markKey = "Summoner_Mark_" + playerId;

            for (LivingEntity target : hitTargets) {
                player.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1.0f);

                double finalDamage = CombatManager.calculateDamage(player, rpgPlayer, target, 0.45, 0.0, 0.0, 0.0, isMagic, false);
                if (Double.isFinite(finalDamage)) {
                    CombatManager.applySkillDamage(player, target, finalDamage);
                }

                // Chỉ đánh dấu / đưa vào stack nếu mục tiêu còn sống sau đòn quất roi
                if (target.isValid() && !target.isDead()) {
                    if (markedCount < 3) {
                        target.setMetadata(markKey, new FixedMetadataValue(core, System.currentTimeMillis() + 5000L));
                        player.getWorld().spawnParticle(Particle.ENCHANTED_HIT, target.getLocation().add(0, 2.2, 0), 15, 0.2, 0.2, 0.2, 0);
                        markedTargets.add(target);
                        markedCount++;
                    }
                    this.onAttackLanded(player, target);
                }
            }
            rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() + 2);
        }

        // Đưa tối đa 3 mục tiêu vừa bị đánh dấu lên đầu stack ưu tiên
        for (LivingEntity target : markedTargets) {
            pushTargetToStack(player, target);
        }

        List<LivingEntity> activeTargets = pruneOwnerTargets(player, true);
        if (!activeTargets.isEmpty()) {
            assignPetsToTargets(player, activeTargets);
        } else {
            clearAllPetAggro(player);
        }

        return hitSomething;
    }

    @Override
    public boolean performMeleeAttack(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, ItemStack weapon) {
        this.executeLeftClick(attacker, rpgAttacker, weapon);
        return false;
    }

    @Override
    public boolean onRightClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null || player.getWorld() == null) return false;
        if (!player.isSneaking()) {
            DragonSummonUltimateSkill.tryMountNearbyDragon(player);
            return false;
        }
        if (DragonSummonUltimateSkill.handleShiftRightClick(player)) {
            return false;
        }

        Entity targetPet = null;

        // Chỉ bắt đúng thú thuộc quyền sở hữu của người chơi này
        RayTraceResult result = player.getWorld().rayTraceEntities(
                player.getEyeLocation(), player.getEyeLocation().getDirection(), 10.0,
                entity -> {
                    if (!entity.hasMetadata("Summoner_Pet")) return false;
                    PetInfo info = reservedPets.get(entity.getUniqueId());
                    return info != null && info.ownerId.equals(player.getUniqueId());
                }
        );

        if (result != null && result.getHitEntity() != null) {
            targetPet = result.getHitEntity();
        } else {
            for (Map.Entry<UUID, PetInfo> entry : new ArrayList<>(reservedPets.entrySet())) {
                if (entry.getValue().ownerId.equals(player.getUniqueId())) {
                    targetPet = Bukkit.getEntity(entry.getKey());
                    if (targetPet == null) {
                        unregisterPet(entry.getKey(), rpgPlayer);
                        return true;
                    }
                    break;
                }
            }
        }

        if (targetPet != null) {
            PetInfo info = reservedPets.get(targetPet.getUniqueId());
            if (info != null && info.ownerId.equals(player.getUniqueId())) {
                targetPet.remove();
                unregisterPet(targetPet.getUniqueId(), rpgPlayer);
                player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f);
                return true;
            }
        }
        return false;
    }

    @Override
    public double onMeleeHit(Player attacker, RPGPlayer rpgPlayer, LivingEntity target, double baseMultiplier) {
        double safeBase = Double.isFinite(baseMultiplier) ? baseMultiplier : 1.0;
        double finalMultiplier = safeBase * 0.45;

        Map<String, Double> buffs = getResonanceBuffs(attacker);
        if (buffs != null) {
            finalMultiplier += safeMapDouble(buffs, "DamageMultiplier", 0.0);
        }

        return finalMultiplier;
    }

    @Override
    public double onTakeDamage(Player victim, RPGPlayer rpgPlayer, LivingEntity attacker, double initialDamage) {
        if (victim != null
                && attacker != null
                && !attacker.equals(victim)
                && !(attacker instanceof ArmorStand)
                && !attacker.hasMetadata("Summoner_Pet")
                && CombatManager.canTarget(victim, attacker)) {

            pushTargetToStack(victim, attacker);
            List<LivingEntity> activeTargets = pruneOwnerTargets(victim, true);
            if (!activeTargets.isEmpty()) {
                assignPetsToTargets(victim, activeTargets);
            } else {
                clearAllPetAggro(victim);
            }
        }

        return super.onTakeDamage(victim, rpgPlayer, attacker, initialDamage);
    }

    public void clearAllPets(Player player) {
        if (player == null) return;
        UUID ownerId = player.getUniqueId();
        DragonSummonUltimateSkill.forceCleanupForOwner(ownerId, false);

        RPGCore plugin = RPGCore.getInstance();
        RPGPlayer rpgOwner = (plugin != null && plugin.getPlayerManager() != null)
                ? plugin.getPlayerManager().getRPGPlayer(ownerId)
                : null;
        int count = 0;

        for (Map.Entry<UUID, PetInfo> entry : new ArrayList<>(reservedPets.entrySet())) {
            if (!entry.getValue().ownerId.equals(ownerId)) continue;
            UUID petId = entry.getKey();
            // Xóa nguyên tử trước khi hoàn Mana để chống hoàn tiền x2 khi gọi đồng thời
            PetInfo removed = reservedPets.remove(petId);
            if (removed == null) continue;

            Entity pet = Bukkit.getEntity(petId);
            if (pet != null && pet.isValid()) {
                pet.remove();
            }

            if (rpgOwner != null) {
                rpgOwner.freeReservedResource(removed.manaReserved);
                rpgOwner.setCurrentResource(rpgOwner.getCurrentResource() + removed.manaReserved);
            }

            count++;
        }

        if (count > 0 && player.isOnline()) {
            player.sendMessage("§b§l[!] §fHệ thống đã tự động thu hồi §e" + count + " Linh Thú§f!");
        }

        clearTargetStack(player);
        whipCooldownEnd.remove(ownerId);
        if (plugin != null) {
            player.removeMetadata(META_WHIP_COOLDOWN, plugin);
            player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
            player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
        }
    }

    @Override
    public void onProjectileHit(Player shooter, RPGPlayer rpgPlayer, org.bukkit.entity.Projectile projectile, org.bukkit.event.entity.ProjectileHitEvent event) { }

    // ==========================================
    // HOOK: XỬ LÝ KHI TRIỆU HỒI SƯ ĐÁNH TRÚNG MỤC TIÊU (TAGGING)
    // ==========================================
    @Override
    public void onAttackLanded(Player attacker, LivingEntity target) {
        if (!pushTargetToStack(attacker, target)) {
            return;
        }
        pruneOwnerTargets(attacker, true);

        RPGCore plugin = RPGCore.getInstance();
        if (target.getWorld() != null) {
            target.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, target.getLocation().add(0, 2.2, 0), 5, 0.2, 0.2, 0.2, 0.05);
            target.getWorld().playSound(target.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 2.0f);
        }
        if (plugin != null) {
            target.setMetadata("Summoner_Marked", new FixedMetadataValue(plugin, true));
        }
    }

    // ==========================================
    // BỘ QUẢN LÝ STACK MỤC TIÊU & XÓA AGGRO
    // ==========================================
    private boolean pushTargetToStack(Player owner, LivingEntity target) {
        if (owner == null || target == null || !target.isValid() || target.isDead() || target.equals(owner)) {
            return false;
        }
        if (owner.getWorld() == null || target.getWorld() == null
                || !target.getWorld().equals(owner.getWorld())
                || target.getLocation().distance(owner.getLocation()) > MAX_TARGET_DISTANCE) {
            return false;
        }
        if (target instanceof Player && !((Player) target).isOnline()) {
            return false;
        }
        if (!CombatManager.canTarget(owner, target)) {
            return false;
        }

        RPGCore plugin = RPGCore.getInstance();
        UUID ownerId = owner.getUniqueId();
        UUID targetId = target.getUniqueId();
        int deaths = (target instanceof Player) ? ((Player) target).getStatistic(Statistic.DEATHS) : -1;
        long expireAt = System.currentTimeMillis() + TARGET_EXPIRE_MS;

        LinkedList<TargetRecord> records = targetStacks.computeIfAbsent(ownerId, k -> new LinkedList<>());
        records.removeIf(r -> r.targetId.equals(targetId));
        records.addFirst(new TargetRecord(targetId, deaths, expireAt));

        List<LivingEntity> evicted = new ArrayList<>();
        while (records.size() > MAX_TARGET_STACK_SIZE) {
            TargetRecord removedRec = records.removeLast();
            Entity ent = Bukkit.getEntity(removedRec.targetId);
            if (ent instanceof LivingEntity living) {
                if (plugin != null) {
                    ent.removeMetadata("Summoner_Mark_" + ownerId, plugin);
                }
                evicted.add(living);
            }
        }

        if (!evicted.isEmpty()) {
            List<LivingEntity> remaining = new ArrayList<>();
            for (TargetRecord rec : records) {
                Entity ent = Bukkit.getEntity(rec.targetId);
                if (ent instanceof LivingEntity living && ent.isValid() && !ent.isDead()) {
                    remaining.add(living);
                }
            }
            clearAggroForTargets(owner, evicted, remaining);
        }

        return true;
    }

    public List<LivingEntity> pruneOwnerTargets(Player owner, boolean clearAggroForRemoved) {
        if (owner == null) return Collections.emptyList();
        UUID ownerId = owner.getUniqueId();
        RPGCore plugin = RPGCore.getInstance();
        LinkedList<TargetRecord> records = targetStacks.get(ownerId);

        if (records == null || records.isEmpty()) {
            targetStacks.remove(ownerId);
            if (plugin != null) {
                owner.removeMetadata(META_TARGET_STACK, plugin);
            }
            return Collections.emptyList();
        }

        long now = System.currentTimeMillis();
        String markKey = "Summoner_Mark_" + ownerId;
        LinkedList<LivingEntity> aliveTargets = new LinkedList<>();
        List<LivingEntity> removedTargets = new ArrayList<>();

        Iterator<TargetRecord> it = records.iterator();
        while (it.hasNext()) {
            TargetRecord rec = it.next();
            Entity ent = Bukkit.getEntity(rec.targetId);

            boolean expired = now >= rec.expireAt;
            boolean invalidEntity = !(ent instanceof LivingEntity) || !ent.isValid() || ent.isDead();
            boolean outOfRange = !invalidEntity && (owner.getWorld() == null || ent.getWorld() == null
                    || !ent.getWorld().equals(owner.getWorld())
                    || ent.getLocation().distance(owner.getLocation()) > MAX_TARGET_DISTANCE);
            boolean playerRespawnedOrOffline = !invalidEntity && (ent instanceof Player p)
                    && (!p.isOnline()
                    || (rec.initialDeaths >= 0 && p.getStatistic(Statistic.DEATHS) != rec.initialDeaths));

            if (expired || invalidEntity || outOfRange || playerRespawnedOrOffline) {
                it.remove();
                vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                        .clearDefendIfMatch(owner, rec.targetId);
                if (ent instanceof LivingEntity living) {
                    if (plugin != null) {
                        ent.removeMetadata(markKey, plugin);
                        ent.removeMetadata("Summoner_Marked", plugin);
                    }
                    removedTargets.add(living);
                }
            } else {
                aliveTargets.add((LivingEntity) ent);
            }
        }

        if (records.isEmpty()) {
            targetStacks.remove(ownerId);
            if (plugin != null) {
                owner.removeMetadata(META_TARGET_STACK, plugin);
            }
        } else if (plugin != null) {
            // Đồng bộ đúng kiểu LinkedList<LivingEntity> để tương thích với các Profile đọc bên ngoài
            owner.setMetadata(META_TARGET_STACK, new FixedMetadataValue(plugin, aliveTargets));
        }

        if (clearAggroForRemoved && !removedTargets.isEmpty()) {
            clearAggroForTargets(owner, removedTargets, aliveTargets);
        }

        return aliveTargets;
    }

    private void clearTargetStack(Player owner) {
        if (owner == null) return;
        targetStacks.remove(owner.getUniqueId());
        RPGCore plugin = RPGCore.getInstance();
        if (plugin != null) {
            owner.removeMetadata(META_TARGET_STACK, plugin);
        }
        vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager.clearDefendTarget(owner);
    }

    private void assignPetsToTargets(Player owner, List<LivingEntity> activeTargets) {
        if (owner == null) return;
        if (activeTargets == null || activeTargets.isEmpty()) {
            clearAllPetAggro(owner);
            return;
        }

        List<Mob> pets = getOwnerMobsInRange(owner, PET_COMMAND_RANGE);
        for (int i = 0; i < pets.size(); i++) {
            Mob pet = pets.get(i);
            LivingEntity targetToAttack = activeTargets.get(i % activeTargets.size());
            if (!targetToAttack.isValid() || targetToAttack.isDead()
                    || pet.getWorld() == null || targetToAttack.getWorld() == null
                    || !pet.getWorld().equals(targetToAttack.getWorld())) {
                continue;
            }

            LivingEntity currentTarget = pet.getTarget();
            boolean switching = (currentTarget == null || !currentTarget.getUniqueId().equals(targetToAttack.getUniqueId()));

            if (pet instanceof Wolf wolf) {
                wolf.setAngry(true);
            }
            pet.setTarget(targetToAttack);

            if (switching) {
                try {
                    if (MythicBukkit.inst().getAPIHelper().isMythicMob(pet)) {
                        MythicBukkit.inst().getAPIHelper().addThreat(pet, targetToAttack, 99999);
                        MythicBukkit.inst().getAPIHelper().taunt(pet, targetToAttack);
                    }
                } catch (Exception ignored) { }
            }
        }
    }

    private void clearAggroForTargets(Player owner, List<LivingEntity> removedTargets, List<LivingEntity> remainingTargets) {
        if (owner == null) return;
        List<UUID> petIds = getOwnerPetIds(owner.getUniqueId());
        for (int i = 0; i < petIds.size(); i++) {
            Entity ent = Bukkit.getEntity(petIds.get(i));
            if (!(ent instanceof Mob pet) || !ent.isValid() || ent.isDead()
                    || ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)) continue;

            for (LivingEntity removed : removedTargets) {
                reduceThreatSafe(pet, removed);
            }

            LivingEntity currentTarget = pet.getTarget();
            if (currentTarget == null) continue;

            boolean wasTargetingRemoved = false;
            for (LivingEntity removed : removedTargets) {
                if (currentTarget.getUniqueId().equals(removed.getUniqueId())) {
                    wasTargetingRemoved = true;
                    break;
                }
            }

            if (wasTargetingRemoved) {
                if (remainingTargets.isEmpty()) {
                    clearPetTarget(pet);
                } else {
                    LivingEntity nextTarget = remainingTargets.get(i % remainingTargets.size());
                    if (nextTarget.isValid() && !nextTarget.isDead()
                            && pet.getWorld() != null && nextTarget.getWorld() != null
                            && pet.getWorld().equals(nextTarget.getWorld())) {
                        pet.setTarget(nextTarget);
                        try {
                            if (MythicBukkit.inst().getAPIHelper().isMythicMob(pet)) {
                                MythicBukkit.inst().getAPIHelper().addThreat(pet, nextTarget, 99999);
                                MythicBukkit.inst().getAPIHelper().taunt(pet, nextTarget);
                            }
                        } catch (Exception ignored) { }
                    } else {
                        clearPetTarget(pet);
                    }
                }
            }
        }
    }

    private void clearAllPetAggro(Player owner) {
        if (owner == null) return;
        for (UUID petId : getOwnerPetIds(owner.getUniqueId())) {
            Entity ent = Bukkit.getEntity(petId);
            if (ent instanceof Mob mob && !ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)) {
                clearPetTarget(mob);
            }
        }
    }

    private void clearPetTarget(Mob pet) {
        if (pet == null || !pet.isValid()) return;
        // Bắt buộc chụp oldTarget trước khi setTarget(null)
        LivingEntity oldTarget = pet.getTarget();
        reduceThreatSafe(pet, oldTarget);
        pet.setTarget(null);
        if (pet instanceof Wolf wolf) {
            wolf.setAngry(false);
        }
    }

    private void reduceThreatSafe(Mob pet, LivingEntity target) {
        if (pet == null || target == null || !pet.isValid()) return;
        try {
            if (MythicBukkit.inst().getAPIHelper().isMythicMob(pet)) {
                MythicBukkit.inst().getAPIHelper().reduceThreat(pet, target, THREAT_RESET_AMOUNT);
            }
        } catch (Exception ignored) { }
    }

    private List<Mob> getOwnerMobsInRange(Player owner, double maxRange) {
        List<Mob> result = new ArrayList<>();
        if (owner == null || owner.getWorld() == null) return result;
        for (UUID petId : getOwnerPetIds(owner.getUniqueId())) {
            Entity ent = Bukkit.getEntity(petId);
            if (ent instanceof Mob mob && ent.isValid() && !ent.isDead()
                    && !ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)
                    && ent.getWorld() != null
                    && ent.getWorld().equals(owner.getWorld())
                    && ent.getLocation().distance(owner.getLocation()) <= maxRange) {
                result.add(mob);
            }
        }
        return result;
    }

    // ==========================================
    // HOOK 2: CỘNG XUYÊN GIÁP / XUYÊN PHÉP TỪ CỘNG HƯỞNG
    // ==========================================
    @Override
    public void applyDynamicCombatStats(Player attacker, LivingEntity target, Map<String, Double> combatStats) {
        if (combatStats == null) return;
        Map<String, Double> buffs = getResonanceBuffs(attacker);
        if (buffs != null) {
            double extraArmorPen = safeMapDouble(buffs, "ArmorPen", 0.0) * 100.0;
            double extraMagicPen = safeMapDouble(buffs, "MagicPen", 0.0) * 100.0;

            if (extraArmorPen > 0) {
                combatStats.put("Tỉ lệ xuyên giáp", safeMapDouble(combatStats, "Tỉ lệ xuyên giáp", 0.0) + extraArmorPen);
            }
            if (extraMagicPen > 0) {
                combatStats.put("Tỉ lệ xuyên kháng phép", safeMapDouble(combatStats, "Tỉ lệ xuyên kháng phép", 0.0) + extraMagicPen);
            }
        }
    }

    // ==========================================
    // HOOK 4: TRUYỀN CHỈ SỐ CỘNG HƯỞNG CHO ĐỆ TỬ
    // ==========================================
    @Override
    public void applyPetDynamicStats(Player owner, RPGPlayer rpgOwner, Entity pet, Map<String, Double> petStats) {
        if (petStats == null) return;
        Map<String, Double> buffs = getResonanceBuffs(owner);
        if (buffs != null) {
            petStats.put("DamageMultiplier", safeMapDouble(buffs, "DamageMultiplier", 0.0));
            petStats.put("ArmorPen", safeMapDouble(buffs, "ArmorPen", 0.0) * 100.0);
            petStats.put("Lifesteal", safeMapDouble(buffs, "Lifesteal", 0.0) * 100.0);
            petStats.put("HealOnHit", safeMapDouble(buffs, "HealOnHit", 0.0));
            petStats.put("BurnChance", safeMapDouble(buffs, "BurnChance", 0.0) * 100.0);
            petStats.put("SlowChance", safeMapDouble(buffs, "SlowChance", 0.0) * 100.0);
        }
    }

    private List<UUID> getOwnerPetIds(UUID ownerId) {
        List<UUID> ids = new ArrayList<>();
        if (ownerId == null) return ids;
        for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
            if (entry.getValue().ownerId.equals(ownerId)) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    @Override
    public boolean onFatalDamage(Player victim, RPGPlayer rpgVictim, org.bukkit.event.entity.EntityDamageEvent event) {
        if (victim == null) return false;
        return vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                .handleOwnerFatalDamage(victim, rpgVictim, getOwnerPetIds(victim.getUniqueId()), event);
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        if (player == null) return;
        vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                .handleOwnerDeath(player, rpgPlayer, getOwnerPetIds(player.getUniqueId()));
        // Chủ chết = rồng chết -> bắt buộc chạy CD 220/210/190s
        DragonSummonUltimateSkill.forceCleanupForOwner(player.getUniqueId(), true);
        clearAllPets(player);
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        if (player == null) return;
        clearAllPets(player);
    }

    @Override
    public void onDisable() {
        cancelSummonerTasks();
        targetStacks.clear();
        whipCooldownEnd.clear();
    }

    public void unregisterDragonLock(UUID lockPetId, RPGPlayer owner, double refundAmount) {
        if (lockPetId == null) return;
        double safeRefund = Double.isFinite(refundAmount) ? Math.max(0.0, refundAmount) : 0.0;
        PetInfo info = reservedPets.remove(lockPetId);
        if (info != null && owner != null) {
            owner.freeReservedResource(info.manaReserved);
            owner.setCurrentResource(safeRefund);
            Player bukkitOwner = owner.getBukkitPlayer();
            if (bukkitOwner != null && bukkitOwner.isOnline()) {
                bukkitOwner.sendMessage("§6§l[!] §fThượng Cổ Long Vương đã tan biến. Hoàn trả §b"
                        + (int) safeRefund + " Mana§f!");
            }
        }
    }

    public double previewRecalledPetMana(UUID ownerId) {
        if (ownerId == null) return 0.0;
        double sum = 0.0;
        for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
            if (entry.getValue().ownerId.equals(ownerId)
                    && !DragonSummonUltimateSkill.isDragonLockEntity(entry.getKey())) {
                double m = entry.getValue().manaReserved;
                if (Double.isFinite(m) && m > 0.0) {
                    sum += m;
                }
            }
        }
        return sum;
    }

    public double recallAllPetsForDragon(Player player) {
        if (player == null) return 0.0;
        UUID ownerId = player.getUniqueId();
        RPGCore plugin = RPGCore.getInstance();
        RPGPlayer rpgOwner = (plugin != null && plugin.getPlayerManager() != null)
                ? plugin.getPlayerManager().getRPGPlayer(ownerId)
                : null;
        double recalledMana = 0.0;
        int count = 0;

        for (Map.Entry<UUID, PetInfo> entry : new ArrayList<>(reservedPets.entrySet())) {
            if (!entry.getValue().ownerId.equals(ownerId)) continue;
            UUID petId = entry.getKey();
            if (DragonSummonUltimateSkill.isDragonLockEntity(petId)) continue;

            // Xóa nguyên tử trước khi hoàn Mana
            PetInfo removed = reservedPets.remove(petId);
            if (removed == null) continue;

            Entity pet = Bukkit.getEntity(petId);
            if (pet != null && pet.isValid()) pet.remove();

            double reserved = removed.manaReserved;
            if (rpgOwner != null) {
                rpgOwner.freeReservedResource(reserved);
                rpgOwner.setCurrentResource(rpgOwner.getCurrentResource() + reserved);
            }
            recalledMana += reserved;
            count++;
        }

        if (plugin != null) {
            player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
            player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
        }
        if (count > 0 && player.isOnline()) {
            player.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §fĐã thu hồi §e" + count + " Linh Thú §f(hoàn §b" + (int) recalledMana + " Mana§f) để khai mở cổ trận!");
        }
        return recalledMana;
    }
}