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
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import vn.minecraft.rPGCore.skills.summoner.DragonSummonUltimateSkill;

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

    private final Map<UUID, PetInfo> reservedPets = new ConcurrentHashMap<>();
    private final Map<UUID, LinkedList<TargetRecord>> targetStacks = new ConcurrentHashMap<>();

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
    public SummonerClass(String id, String displayName, Material icon, List<String> description, double maxHealth, double maxResource, ResourceType resourceType, double regenRate, boolean enchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, enchanted);

        // Task 1: Quét thú chết/hủy mỗi 8 giây
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                if (reservedPets.isEmpty()) return;
                vn.minecraft.rPGCore.player.PlayerManager pm = RPGCore.getInstance().getPlayerManager();

                for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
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
        }.runTaskTimer(RPGCore.getInstance(), 160L, 160L);

        // Task 2: Tự pop mục tiêu hết hạn / đã chết / đã respawn khỏi stack mỗi 0.5 giây
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                if (targetStacks.isEmpty()) return;

                for (UUID ownerId : new ArrayList<>(targetStacks.keySet())) {
                    Player owner = Bukkit.getPlayer(ownerId);
                    if (owner == null || !owner.isOnline()) {
                        targetStacks.remove(ownerId);
                        continue;
                    }
                    pruneOwnerTargets(owner, true);
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 20L, TARGET_CLEANUP_PERIOD_TICKS);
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
        reservedPets.put(petId, new PetInfo(owner.getBukkitPlayer().getUniqueId(), manaReserved, petName));
        owner.addReservedResource(manaReserved);
    }

    public double getPetLockedMana(UUID petId, double fallback) {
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
        PetInfo old = (oldPetId != null) ? reservedPets.remove(oldPetId) : null;
        double oldMana = (old != null) ? old.manaReserved : 0.0;
        double delta = newManaCost - oldMana;
        UUID ownerId = (old != null) ? old.ownerId : owner.getBukkitPlayer().getUniqueId();

        reservedPets.put(newPetId, new PetInfo(ownerId, newManaCost, newName));
        if (delta > 0) {
            owner.addReservedResource(delta);
        } else if (delta < 0) {
            owner.freeReservedResource(-delta);
        }
    }

    public void unregisterPet(UUID petId, RPGPlayer owner) {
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
        if (bukkitOwner != null && bukkitOwner.hasMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY)) {
            List<MetadataValue> meta = bukkitOwner.getMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY);
            if (meta != null && !meta.isEmpty() && meta.get(0).asString().equals(petId.toString())) {
                RPGCore plugin = RPGCore.getInstance();
                bukkitOwner.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
                bukkitOwner.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
            }
        }
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> currentStats) {
        double totalCdr = currentStats.getOrDefault("Giảm hồi chiêu", 0.0) + 8.0;

        if (totalCdr > 40.0) {
            double bonusMana = (totalCdr - 40.0) * 5.0;
            currentStats.put("Năng lượng tối đa", currentStats.getOrDefault("Năng lượng tối đa", 0.0) + bonusMana);
        }

        currentStats.put("Giảm hồi chiêu", totalCdr);

        double finalMaxMana = this.getMaxResource() + (rpgPlayer.getAttributeData().getAttribute("INT") * 1.0) + currentStats.getOrDefault("Năng lượng tối đa", 0.0);
        currentStats.put("Sát thương Triệu hồi", Math.floor(finalMaxMana / 100.0) * 3.0);

        Player player = rpgPlayer.getBukkitPlayer();
        if (player.hasMetadata("Resonance_Stats")) {
            Object val = player.getMetadata("Resonance_Stats").get(0).value();
            if (val instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Double> buffs = (Map<String, Double>) val;

                if (buffs.containsKey("RegenRate")) {
                    currentStats.put("Tỉ lệ hồi phục", currentStats.getOrDefault("Tỉ lệ hồi phục", 0.0) + buffs.get("RegenRate"));
                }

                if (buffs.containsKey("EffectResistance")) {
                    currentStats.put("Kháng hiệu ứng", currentStats.getOrDefault("Kháng hiệu ứng", 0.0) + buffs.get("EffectResistance"));
                }

                if (buffs.containsKey("MoveSpeed")) {
                    currentStats.put("Tốc độ di chuyển", currentStats.getOrDefault("Tốc độ di chuyển", 0.0) + (buffs.get("MoveSpeed") * 100.0));
                }
            }
        }

        super.applyPassiveBonusStats(rpgPlayer, currentStats);
    }

    @Override
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (DragonSummonUltimateSkill.isMountedOnDragon(player)) {
            player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                    net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§6[Long Vương] §7Đang cưỡi — chỉ di chuyển, bấm §eShift §7để xuống!"));
            return false;
        }
        if (player.hasMetadata("Summoner_Whip_Cooldown")) return false;

        double atkSpeed = rpgPlayer.getTotalStatsMap().getOrDefault("Tốc độ đánh", 0.0);
        long cooldownTicks = (long) Math.max(4, 12 * (1.0 - (atkSpeed / 100.0)));

        player.setMetadata("Summoner_Whip_Cooldown", new FixedMetadataValue(RPGCore.getInstance(), true));
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                if (player.hasMetadata("Summoner_Whip_Cooldown")) {
                    player.removeMetadata("Summoner_Whip_Cooldown", RPGCore.getInstance());
                }
            }
        }.runTaskLater(RPGCore.getInstance(), cooldownTicks);

        double maxRange = 6.0;
        Location eyeLoc = player.getEyeLocation();
        Vector direction = eyeLoc.getDirection();

        player.getWorld().playSound(eyeLoc, Sound.ITEM_LEAD_BREAK, 1.0f, 1.5f);
        player.getWorld().playSound(eyeLoc, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 2.0f);

        Vector rightDir = direction.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        if (rightDir.lengthSquared() < 0.001) rightDir = new Vector(1, 0, 0);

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
        for (Entity e : impactLoc.getWorld().getNearbyEntities(impactLoc, 2.5, 2.0, 2.5)) {
            if (e instanceof LivingEntity && !(e instanceof ArmorStand) && CombatManager.canTarget(player, e)) {
                hitTargets.add((LivingEntity) e);
            }
        }

        boolean isMagic = rpgPlayer.getStats().maxMagicalDamage > 0;
        List<LivingEntity> markedTargets = new ArrayList<>();
        boolean hitSomething = false;

        if (!hitTargets.isEmpty()) {
            hitSomething = true;
            Collections.shuffle(hitTargets);
            int markedCount = 0;
            String markKey = "Summoner_Mark_" + player.getUniqueId();

            for (LivingEntity target : hitTargets) {
                player.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1.0f);

                double finalDamage = CombatManager.calculateDamage(player, rpgPlayer, target, 0.45, 0.0, 0.0, 0.0, isMagic, false);
                CombatManager.applySkillDamage(player, target, finalDamage);

                // Chỉ đánh dấu / đưa vào stack nếu mục tiêu còn sống sau đòn quất roi
                if (target.isValid() && !target.isDead()) {
                    if (markedCount < 3) {
                        target.setMetadata(markKey, new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis() + 5000));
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
        if (!player.isSneaking()) {
            DragonSummonUltimateSkill.tryMountNearbyDragon(player);
            return false;
        }
        if (DragonSummonUltimateSkill.handleShiftRightClick(player)) {
            return false;
        }
        if (player.isSneaking()) {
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
                for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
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

            if (targetPet != null && reservedPets.containsKey(targetPet.getUniqueId())) {
                PetInfo info = reservedPets.get(targetPet.getUniqueId());
                if (info.ownerId.equals(player.getUniqueId())) {
                    targetPet.remove();
                    unregisterPet(targetPet.getUniqueId(), rpgPlayer);
                    player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.5f);
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public double onMeleeHit(Player attacker, RPGPlayer rpgPlayer, LivingEntity target, double baseMultiplier) {
        double finalMultiplier = baseMultiplier * 0.45;

        if (attacker.hasMetadata("Resonance_Stats")) {
            Object val = attacker.getMetadata("Resonance_Stats").get(0).value();
            if (val instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Double> buffs = (Map<String, Double>) val;
                finalMultiplier += buffs.getOrDefault("DamageMultiplier", 0.0);
            }
        }

        return finalMultiplier;
    }

    @Override
    public double onTakeDamage(Player victim, RPGPlayer rpgPlayer, LivingEntity attacker, double initialDamage) {
        if (attacker != null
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
        DragonSummonUltimateSkill.forceCleanupForOwner(player.getUniqueId(), false);
        UUID ownerId = player.getUniqueId();
        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(ownerId);
        int count = 0;

        for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
            if (entry.getValue().ownerId.equals(ownerId)) {
                Entity pet = Bukkit.getEntity(entry.getKey());
                if (pet != null && pet.isValid()) {
                    pet.remove();
                }

                if (rpgOwner != null) {
                    rpgOwner.freeReservedResource(entry.getValue().manaReserved);
                    rpgOwner.setCurrentResource(rpgOwner.getCurrentResource() + entry.getValue().manaReserved);
                }

                reservedPets.remove(entry.getKey());
                count++;
            }
        }

        if (count > 0 && player.isOnline()) {
            player.sendMessage("§b§l[!] §fHệ thống đã tự động thu hồi §e" + count + " Linh Thú§f!");
        }

        RPGCore plugin = RPGCore.getInstance();
        clearTargetStack(player);
        player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
        player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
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

        target.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, target.getLocation().add(0, 2.2, 0), 5, 0.2, 0.2, 0.2, 0.05);
        target.getWorld().playSound(target.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 2.0f);
        target.setMetadata("Summoner_Marked", new FixedMetadataValue(RPGCore.getInstance(), true));
    }

    // ==========================================
    // BỘ QUẢN LÝ STACK MỤC TIÊU & XÓA AGGRO
    // ==========================================
    private boolean pushTargetToStack(Player owner, LivingEntity target) {
        if (owner == null || target == null || !target.isValid() || target.isDead() || target.equals(owner)) {
            return false;
        }
        if (!target.getWorld().equals(owner.getWorld()) || target.getLocation().distance(owner.getLocation()) > MAX_TARGET_DISTANCE) {
            return false;
        }
        if (target instanceof Player && !((Player) target).isOnline()) {
            return false;
        }
        if (!CombatManager.canTarget(owner, target)) {
            return false;
        }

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
            if (ent instanceof LivingEntity) {
                ent.removeMetadata("Summoner_Mark_" + ownerId, RPGCore.getInstance());
                evicted.add((LivingEntity) ent);
            }
        }

        if (!evicted.isEmpty()) {
            List<LivingEntity> remaining = new ArrayList<>();
            for (TargetRecord rec : records) {
                Entity ent = Bukkit.getEntity(rec.targetId);
                if (ent instanceof LivingEntity && ent.isValid() && !ent.isDead()) {
                    remaining.add((LivingEntity) ent);
                }
            }
            clearAggroForTargets(owner, evicted, remaining);
        }

        return true;
    }

    public List<LivingEntity> pruneOwnerTargets(Player owner, boolean clearAggroForRemoved) {
        UUID ownerId = owner.getUniqueId();
        RPGCore plugin = RPGCore.getInstance();
        LinkedList<TargetRecord> records = targetStacks.get(ownerId);

        if (records == null || records.isEmpty()) {
            targetStacks.remove(ownerId);
            owner.removeMetadata("Summoner_Target_Stack", plugin);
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
            boolean outOfRange = !invalidEntity && (!ent.getWorld().equals(owner.getWorld())
                    || ent.getLocation().distance(owner.getLocation()) > MAX_TARGET_DISTANCE);
            boolean playerRespawnedOrOffline = !invalidEntity && (ent instanceof Player)
                    && (!((Player) ent).isOnline()
                    || (rec.initialDeaths >= 0 && ((Player) ent).getStatistic(Statistic.DEATHS) != rec.initialDeaths));

            if (expired || invalidEntity || outOfRange || playerRespawnedOrOffline) {
                it.remove();
                vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                        .clearDefendIfMatch(owner, rec.targetId);
                if (ent instanceof LivingEntity) {
                    ent.removeMetadata(markKey, plugin);
                    ent.removeMetadata("Summoner_Marked", plugin);
                    removedTargets.add((LivingEntity) ent);
                }
            } else {
                aliveTargets.add((LivingEntity) ent);
            }
        }

        if (records.isEmpty()) {
            targetStacks.remove(ownerId);
            owner.removeMetadata("Summoner_Target_Stack", plugin);
        } else {
            // Đồng bộ đúng kiểu LinkedList<LivingEntity> để tương thích với các Profile đọc bên ngoài
            owner.setMetadata("Summoner_Target_Stack", new FixedMetadataValue(plugin, aliveTargets));
        }

        if (clearAggroForRemoved && !removedTargets.isEmpty()) {
            clearAggroForTargets(owner, removedTargets, aliveTargets);
        }

        return aliveTargets;
    }

    private void clearTargetStack(Player owner) {
        if (owner == null) return;
        targetStacks.remove(owner.getUniqueId());
        owner.removeMetadata("Summoner_Target_Stack", RPGCore.getInstance());
        vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager.clearDefendTarget(owner); // <-- thêm dòng này
    }

    private void assignPetsToTargets(Player owner, List<LivingEntity> activeTargets) {
        if (activeTargets.isEmpty()) {
            clearAllPetAggro(owner);
            return;
        }

        List<Mob> pets = getOwnerMobsInRange(owner, PET_COMMAND_RANGE);
        for (int i = 0; i < pets.size(); i++) {
            Mob pet = pets.get(i);
            LivingEntity targetToAttack = activeTargets.get(i % activeTargets.size());
            if (!targetToAttack.isValid() || targetToAttack.isDead() || !pet.getWorld().equals(targetToAttack.getWorld())) {
                continue;
            }

            LivingEntity currentTarget = pet.getTarget();
            boolean switching = (currentTarget == null || !currentTarget.getUniqueId().equals(targetToAttack.getUniqueId()));

            if (pet instanceof Wolf) {
                ((Wolf) pet).setAngry(true);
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
        List<UUID> petIds = getOwnerPetIds(owner.getUniqueId());
        for (int i = 0; i < petIds.size(); i++) {
            Entity ent = Bukkit.getEntity(petIds.get(i));
            if (!(ent instanceof Mob) || !ent.isValid() || ent.isDead()
                    || ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)) continue;
            Mob pet = (Mob) ent;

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
                    if (nextTarget.isValid() && !nextTarget.isDead() && pet.getWorld().equals(nextTarget.getWorld())) {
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
        for (UUID petId : getOwnerPetIds(owner.getUniqueId())) {
            Entity ent = Bukkit.getEntity(petId);
            if (ent instanceof Mob && !ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)) {
                clearPetTarget((Mob) ent);
            }
        }
    }

    private void clearPetTarget(Mob pet) {
        if (pet == null || !pet.isValid()) return;
        // Bắt buộc chụp oldTarget trước khi setTarget(null)
        LivingEntity oldTarget = pet.getTarget();
        reduceThreatSafe(pet, oldTarget);
        pet.setTarget(null);
        if (pet instanceof Wolf) {
            ((Wolf) pet).setAngry(false);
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
        for (UUID petId : getOwnerPetIds(owner.getUniqueId())) {
            Entity ent = Bukkit.getEntity(petId);
            if (ent instanceof Mob && ent.isValid() && !ent.isDead()
                    && !ent.hasMetadata(DragonSummonUltimateSkill.META_DRAGON_ULT)
                    && ent.getWorld().equals(owner.getWorld())
                    && ent.getLocation().distance(owner.getLocation()) <= maxRange) {
                result.add((Mob) ent);
            }
        }
        return result;
    }

    // ==========================================
    // HOOK 2: CỘNG XUYÊN GIÁP / XUYÊN PHÉP TỪ CỘNG HƯỞNG
    // ==========================================
    @Override
    public void applyDynamicCombatStats(Player attacker, LivingEntity target, Map<String, Double> combatStats) {
        if (attacker.hasMetadata("Resonance_Stats")) {
            Object val = attacker.getMetadata("Resonance_Stats").get(0).value();
            if (val instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Double> buffs = (Map<String, Double>) val;

                double extraArmorPen = buffs.getOrDefault("ArmorPen", 0.0) * 100.0;
                double extraMagicPen = buffs.getOrDefault("MagicPen", 0.0) * 100.0;

                if (extraArmorPen > 0) {
                    combatStats.put("Tỉ lệ xuyên giáp", combatStats.getOrDefault("Tỉ lệ xuyên giáp", 0.0) + extraArmorPen);
                }
                if (extraMagicPen > 0) {
                    combatStats.put("Tỉ lệ xuyên kháng phép", combatStats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0) + extraMagicPen);
                }
            }
        }
    }

    // ==========================================
    // HOOK 4: TRUYỀN CHỈ SỐ CỘNG HƯỞNG CHO ĐỆ TỬ
    // ==========================================
    @Override
    public void applyPetDynamicStats(Player owner, RPGPlayer rpgOwner, Entity pet, Map<String, Double> petStats) {
        if (owner.hasMetadata("Resonance_Stats")) {
            Object val = owner.getMetadata("Resonance_Stats").get(0).value();
            if (val instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Double> buffs = (Map<String, Double>) val;

                petStats.put("DamageMultiplier", buffs.getOrDefault("DamageMultiplier", 0.0));
                petStats.put("ArmorPen", buffs.getOrDefault("ArmorPen", 0.0) * 100.0);
                petStats.put("Lifesteal", buffs.getOrDefault("Lifesteal", 0.0) * 100.0);
                petStats.put("HealOnHit", buffs.getOrDefault("HealOnHit", 0.0));
                petStats.put("BurnChance", buffs.getOrDefault("BurnChance", 0.0) * 100.0);
                petStats.put("SlowChance", buffs.getOrDefault("SlowChance", 0.0) * 100.0);
            }
        }
    }

    private List<UUID> getOwnerPetIds(UUID ownerId) {
        List<UUID> ids = new ArrayList<>();
        for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
            if (entry.getValue().ownerId.equals(ownerId)) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    @Override
    public boolean onFatalDamage(Player victim, RPGPlayer rpgVictim, org.bukkit.event.entity.EntityDamageEvent event) {
        return vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                .handleOwnerFatalDamage(victim, rpgVictim, getOwnerPetIds(victim.getUniqueId()), event);
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager
                .handleOwnerDeath(player, rpgPlayer, getOwnerPetIds(player.getUniqueId()));
        // Chủ chết = rồng chết -> bắt buộc chạy CD 220/210/190s
        // (Xác nhận tham số boolean thứ 2 khi đối chiếu DragonSummonUltimateSkill.java: truyền cờ triggerCooldown = true)
        DragonSummonUltimateSkill.forceCleanupForOwner(player.getUniqueId(), true);
        clearAllPets(player);
    }
    public void unregisterDragonLock(UUID lockPetId, RPGPlayer owner, double refundAmount) {
        PetInfo info = reservedPets.remove(lockPetId);
        if (info != null && owner != null) {
            owner.freeReservedResource(info.manaReserved);
            owner.setCurrentResource(Math.max(0.0, refundAmount));
            Player bukkitOwner = owner.getBukkitPlayer();
            if (bukkitOwner != null && bukkitOwner.isOnline()) {
                bukkitOwner.sendMessage("§6§l[!] §fThượng Cổ Long Vương đã tan biến. Hoàn trả §b"
                        + (int) Math.max(0.0, refundAmount) + " Mana§f!");
            }
        }
    }

    public double previewRecalledPetMana(UUID ownerId) {
        double sum = 0.0;
        for (Map.Entry<UUID, PetInfo> entry : reservedPets.entrySet()) {
            if (entry.getValue().ownerId.equals(ownerId)
                    && !DragonSummonUltimateSkill.isDragonLockEntity(entry.getKey())) {
                sum += entry.getValue().manaReserved;
            }
        }
        return sum;
    }

    public double recallAllPetsForDragon(Player player) {
        UUID ownerId = player.getUniqueId();
        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(ownerId);
        double recalledMana = 0.0;
        int count = 0;

        for (Map.Entry<UUID, PetInfo> entry : new ArrayList<>(reservedPets.entrySet())) {
            if (!entry.getValue().ownerId.equals(ownerId)) continue;
            if (DragonSummonUltimateSkill.isDragonLockEntity(entry.getKey())) continue;

            Entity pet = Bukkit.getEntity(entry.getKey());
            if (pet != null && pet.isValid()) pet.remove();

            double reserved = entry.getValue().manaReserved;
            if (rpgOwner != null) {
                rpgOwner.freeReservedResource(reserved);
                rpgOwner.setCurrentResource(rpgOwner.getCurrentResource() + reserved);
            }
            recalledMana += reserved;
            reservedPets.remove(entry.getKey());
            count++;
        }

        RPGCore plugin = RPGCore.getInstance();
        player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
        player.removeMetadata(vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile.META_IMMUNITY_ACTIVE, plugin);
        if (count > 0 && player.isOnline()) {
            player.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §fĐã thu hồi §e" + count + " Linh Thú §f(hoàn §b" + (int) recalledMana + " Mana§f) để khai mở cổ trận!");        }
        return recalledMana;
    }
}