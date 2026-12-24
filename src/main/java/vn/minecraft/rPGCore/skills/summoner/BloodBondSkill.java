package vn.minecraft.rPGCore.skills.summoner;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class BloodBondSkill implements ISkill, Listener {

    private static final double BOND_RANGE = 25.0;
    private static final long UNBOND_COOLDOWN_MS = 2000L;
    private static final long VFX_THROTTLE_MS = 200L;

    private static final Set<EntityDamageEvent.DamageCause> IGNORED_ENV_CAUSES = EnumSet.of(
            EntityDamageEvent.DamageCause.FIRE,
            EntityDamageEvent.DamageCause.FIRE_TICK,
            EntityDamageEvent.DamageCause.LAVA,
            EntityDamageEvent.DamageCause.HOT_FLOOR,
            EntityDamageEvent.DamageCause.DROWNING,
            EntityDamageEvent.DamageCause.SUFFOCATION,
            EntityDamageEvent.DamageCause.FALL,
            EntityDamageEvent.DamageCause.CONTACT,
            EntityDamageEvent.DamageCause.CRAMMING,
            EntityDamageEvent.DamageCause.FREEZE
    );

    private final JavaPlugin plugin;
    private final Map<UUID, Long> cooldownEnds = new HashMap<>();
    private final Map<UUID, Set<UUID>> bondedPets = new HashMap<>();
    private final Map<UUID, Integer> ownerSkillLevels = new HashMap<>();
    private final Map<UUID, Long> lastVfxTime = new HashMap<>();
    private final Set<UUID> redirectingOwners = new HashSet<>();

    public BloodBondSkill(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override public String getId() { return "summoner_blood_bond"; }
    @Override public String getName() { return "Huyết Ước Cộng Sinh"; }
    @Override public String getRequiredClass() { return "summoner"; }
    @Override public Material getIcon() { return Material.REDSTONE; }
    @Override public int getMaxLevel() { return 5; }
    @Override public int getUpgradeCost(int currentLevel) { return 2; }
    @Override public int getRequiredPlayerLevel() { return 25; }
    @Override public double getManaCost(int level) { return 35.0 + (level * 5.0); }
    @Override public long getCooldown(int level) { return Math.max(5000L, (10 - level) * 1000L); }
    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }

    @Override
    public List<String> getDescription(int level) {
        String transferPct = formatPct(getBaseTransferRatio(level));
        int cdSec = (int) (getCooldown(level) / 1000L);

        return Arrays.asList(
                "§7Thiết lập khế ước máu với từng Linh Thú chỉ định,",
                "§7biến chúng thành thực thể bất tử gắn với sinh mệnh chủ.",
                "",
                "§8▪ §fPhạm vi: §e25 Block §8| §fHồi chiêu: §b" + cdSec + "s",
                "§8▪ §fTổng tỉ lệ truyền ST: §c" + transferPct + "% §7(chia đều theo số thú)",
                "",
                "§e[Thi triển - Khế ước đơn]",
                "  §7- Ưu tiên Linh Thú đang ngắm; nếu không sẽ chọn",
                "  §7  Linh Thú chưa khế ước ở gần nhất.",
                "  §7- Ngắm vào thú đã khế ước để hủy liên kết (§a0 Mana§7,",
                "  §7  hồi chiêu §b2s§7).",
                "",
                "§6[Nội tại - Chia sẻ sinh mệnh]",
                "  §7- Linh Thú đã khế ước miễn nhiễm sát thương môi trường",
                "  §7  và không chết bởi đòn tấn công.",
                "  §7- 1 thú chịu §c" + transferPct + "%§7; liên kết N thú thì mỗi con",
                "  §7  chỉ truyền §c" + transferPct + "% ÷ N§7 (tính sau giảm ST thú).",
                "  §7- ST truyền đi vẫn kích hoạt khiên ảo và hiệu ứng cứu mạng.",
                "  §7- Khi bạn gục ngã, mọi Linh Thú đang khế ước tan biến."
        );
    }

    // Lv 1: 125% | Lv 2: 118.75% | Lv 3: 112.5% | Lv 4: 106.25% | Lv 5 (Max): 100%
    private double getBaseTransferRatio(int level) {
        return Math.max(1.00, 1.3125 - (level * 0.0625));
    }

    private String formatPct(double ratio) {
        double pct = ratio * 100.0;
        if (Math.abs(pct - Math.rint(pct)) < 0.05) {
            return String.valueOf((int) Math.rint(pct));
        }
        return String.format(Locale.US, "%.1f", pct);
    }

    public boolean isPetBonded(UUID ownerId, UUID petId) {
        Set<UUID> pets = bondedPets.get(ownerId);
        return pets != null && pets.contains(petId);
    }

    public int getBondedCount(UUID ownerId) {
        return pruneAndCountBonded(ownerId);
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        UUID ownerId = player.getUniqueId();
        long now = System.currentTimeMillis();
        long cdEnd = cooldownEnds.getOrDefault(ownerId, 0L);

        if (now < cdEnd) {
            double left = (cdEnd - now) / 1000.0;
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", left) + "s)");
            return false;
        }

        pruneAndCountBonded(ownerId);
        Set<UUID> currentBonds = bondedPets.getOrDefault(ownerId, new HashSet<>());
        LivingEntity targetPet = findBondTarget(player, currentBonds);

        if (targetPet == null) {
            if (!currentBonds.isEmpty()) {
                player.sendMessage("§e[!] Mọi Linh Thú gần đây đều đã khế ước. Hãy ngắm vào 1 con để hủy liên kết!");
            } else {
                player.sendMessage("§cKhông tìm thấy Linh Thú nào trong phạm vi 25 Block để khế ước!");
            }
            return false;
        }

        UUID petId = targetPet.getUniqueId();

        // Nếu ngắm vào thú đã khế ước -> HỦY KHẾ ƯỚC
        if (currentBonds.contains(petId)) {
            currentBonds.remove(petId);
            targetPet.removeMetadata("Blood_Bond_Linked", plugin);
            if (currentBonds.isEmpty()) {
                bondedPets.remove(ownerId);
                ownerSkillLevels.remove(ownerId);
            }
            long unbondCd = Math.min(getFinalCooldown(rpgPlayer, getCooldown(level)), UNBOND_COOLDOWN_MS);
            cooldownEnds.put(ownerId, now + unbondCd);
            startCooldownNotifier(player, unbondCd);

            int remaining = currentBonds.size();
            player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.9f, 1.2f);
            if (remaining > 0) {
                String sharePct = formatPct(getBaseTransferRatio(level) / remaining);
                player.sendMessage("§7§l[Huyết Ước] §fĐã hủy liên kết 1 Linh Thú (còn §e" + remaining
                        + "§f thú, chia §c" + sharePct + "%§f/con).");
            } else {
                player.sendMessage("§7§l[Huyết Ước] §fĐã hủy liên kết sinh mệnh cuối cùng.");
            }
            return true;
        }

        // Khế ước MỚI với 1 Linh Thú
        double cost = getManaCost(level);
        if (rpgPlayer.getCurrentResource() < cost) {
            player.sendMessage("§cKhông đủ Năng lượng (Cần " + (int) cost + " Mana)!");
            return false;
        }

        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));
        rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - cost);
        cooldownEnds.put(ownerId, now + finalCd);
        startCooldownNotifier(player, finalCd);

        bondedPets.computeIfAbsent(ownerId, k -> new HashSet<>()).add(petId);
        ownerSkillLevels.put(ownerId, level);
        targetPet.setMetadata("Blood_Bond_Linked", new FixedMetadataValue(plugin, true));

        AttributeInstance hpAttr = targetPet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            targetPet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        int totalBonded = pruneAndCountBonded(ownerId);
        String perPetPct = formatPct(getBaseTransferRatio(level) / Math.max(1, totalBonded));

        spawnTetherLine(targetPet.getLocation().add(0, 1.0, 0), player.getLocation().add(0, 1.1, 0));
        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 0.8f);
        player.getWorld().spawnParticle(Particle.SOUL, targetPet.getLocation().add(0, 1.0, 0), 14, 0.4, 0.6, 0.4, 0.03);
        player.sendMessage("§4§l[Huyết Ước] §fĐã liên kết! Hiện có §e" + totalBonded
                + "§f thú bất tử — mỗi con truyền §c" + perPetPct + "%§f ST về bạn.");
        return true;
    }

    private LivingEntity findBondTarget(Player player, Set<UUID> currentBonds) {
        UUID ownerId = player.getUniqueId();
        Location eyeLoc = player.getEyeLocation();
        Vector lookDir = eyeLoc.getDirection().normalize();

        LivingEntity lookedPet = null;
        double bestDot = 0.92;
        LivingEntity nearestUnbonded = null;
        double minDistSq = Double.MAX_VALUE;

        for (Entity e : player.getNearbyEntities(BOND_RANGE, 12.0, BOND_RANGE)) {
            if (!(e instanceof LivingEntity) || e.isDead() || !e.isValid()) continue;
            if (!e.hasMetadata("Summoner_Pet") || e.getMetadata("Summoner_Pet").isEmpty()) continue;
            if (!e.getMetadata("Summoner_Pet").get(0).asString().equals(ownerId.toString())) continue;

            LivingEntity pet = (LivingEntity) e;
            double distSq = pet.getLocation().distanceSquared(player.getLocation());
            if (distSq > BOND_RANGE * BOND_RANGE) continue;

            Vector toPet = pet.getLocation().add(0, pet.getHeight() * 0.5, 0).toVector().subtract(eyeLoc.toVector());
            if (toPet.lengthSquared() > 0.0001) {
                double dot = toPet.normalize().dot(lookDir);
                if (dot >= bestDot) {
                    bestDot = dot;
                    lookedPet = pet;
                }
            }

            if (!currentBonds.contains(pet.getUniqueId()) && distSq < minDistSq) {
                minDistSq = distSq;
                nearestUnbonded = pet;
            }
        }

        return lookedPet != null ? lookedPet : nearestUnbonded;
    }

    private int pruneAndCountBonded(UUID ownerId) {
        Set<UUID> pets = bondedPets.get(ownerId);
        if (pets == null || pets.isEmpty()) return 0;

        Iterator<UUID> it = pets.iterator();
        while (it.hasNext()) {
            Entity e = Bukkit.getEntity(it.next());
            if (!(e instanceof LivingEntity) || !e.isValid() || e.isDead()) {
                it.remove();
            }
        }

        if (pets.isEmpty()) {
            bondedPets.remove(ownerId);
            ownerSkillLevels.remove(ownerId);
        }
        return pets.size();
    }

    // Chạy sau CopperGolemProfile / MagmaGolemProfile (NORMAL) để giữ nguyên Khiên Gai, Nộ và Phản đòn
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPetDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity)) return;
        LivingEntity pet = (LivingEntity) event.getEntity();
        if (!pet.hasMetadata("Summoner_Pet") || pet.getMetadata("Summoner_Pet").isEmpty()) return;

        UUID ownerId;
        try {
            ownerId = UUID.fromString(pet.getMetadata("Summoner_Pet").get(0).asString());
        } catch (IllegalArgumentException e) {
            return;
        }

        Set<UUID> pets = bondedPets.get(ownerId);
        if (pets == null || !pets.contains(pet.getUniqueId())) return;

        Integer skillLv = ownerSkillLevels.get(ownerId);
        if (skillLv == null) return;

        Player owner = Bukkit.getPlayer(ownerId);
        if (owner == null || !owner.isOnline() || owner.isDead()) return;

        EntityDamageEvent.DamageCause cause = event.getCause();
        if (cause == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            pet.teleport(owner.getLocation());
            return;
        }

        if (IGNORED_ENV_CAUSES.contains(cause)) {
            event.setDamage(0.0);
            return;
        }

        if (event instanceof EntityDamageByEntityEvent) {
            Entity damager = ((EntityDamageByEntityEvent) event).getDamager();
            if (damager instanceof Projectile && ((Projectile) damager).getShooter() instanceof Entity) {
                damager = (Entity) ((Projectile) damager).getShooter();
            }
            if (damager.getUniqueId().equals(ownerId)) {
                event.setDamage(0.0);
                return;
            }
        }

        double incomingDmg = event.getDamage();
        // Thú đang khế ước luôn mất 0 HP -> bất tử khi chủ còn sống
        event.setDamage(0.0);
        if (incomingDmg <= 0.0 || redirectingOwners.contains(ownerId)) return;

        int bondedCount = Math.max(1, pruneAndCountBonded(ownerId));
        double baseRatio = getBaseTransferRatio(skillLv);
        double effectiveRatio = baseRatio / bondedCount;

        double transferredDmg = incomingDmg * effectiveRatio;
        if (transferredDmg <= 0.0) return;

        // Đi qua CombatManager.applyDamageToPlayer để khiên ảo, ARMORED và onFatalDamage đều hoạt động chuẩn SOLID
        if (!owner.isDead() && redirectingOwners.add(ownerId)) {
            try {
                CombatManager.applyDamageToPlayer(
                        owner,
                        transferredDmg,
                        CombatManager.DamageContext.of(
                                null,
                                CombatManager.DamageFlag.IGNORE_DEFENSE,
                                CombatManager.DamageFlag.UNAVOIDABLE,
                                CombatManager.DamageFlag.NO_THORNS
                        )
                );
            } finally {
                redirectingOwners.remove(ownerId);
            }
        }

        long now = System.currentTimeMillis();
        if (now - lastVfxTime.getOrDefault(ownerId, 0L) >= VFX_THROTTLE_MS
                && pet.getWorld().equals(owner.getWorld())) {
            lastVfxTime.put(ownerId, now);
            spawnTetherLine(pet.getLocation().add(0, 1.0, 0), owner.getLocation().add(0, 1.1, 0));
        }
    }

    // Chạy sau NORMAL để SummonerClass.onPlayerDeath gọi handleOwnerDeath trước
    @EventHandler(priority = EventPriority.HIGH)
    public void onOwnerDeath(PlayerDeathEvent event) {
        Player owner = event.getEntity();
        UUID ownerId = owner.getUniqueId();
        Set<UUID> pets = bondedPets.remove(ownerId);
        ownerSkillLevels.remove(ownerId);
        lastVfxTime.remove(ownerId);
        redirectingOwners.remove(ownerId);

        if (pets == null || pets.isEmpty()) return;

        RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(ownerId);
        SummonerClass sClass = (rpgPlayer != null && rpgPlayer.getCurrentClass() instanceof SummonerClass)
                ? (SummonerClass) rpgPlayer.getCurrentClass()
                : null;

        for (UUID petId : pets) {
            Entity e = Bukkit.getEntity(petId);
            if (!(e instanceof LivingEntity) || !e.isValid() || e.isDead()) continue;
            LivingEntity le = (LivingEntity) e;
            le.removeMetadata("Blood_Bond_Linked", plugin);
            le.getWorld().spawnParticle(Particle.SOUL, le.getLocation().add(0, 0.8, 0), 12, 0.4, 0.5, 0.4, 0.03);
            if (sClass != null && rpgPlayer != null) {
                sClass.unregisterPet(petId, rpgPlayer);
            }
            le.remove();
        }
    }

    @EventHandler
    public void onOwnerQuit(PlayerQuitEvent event) {
        UUID ownerId = event.getPlayer().getUniqueId();
        Set<UUID> pets = bondedPets.remove(ownerId);
        if (pets != null) {
            for (UUID petId : pets) {
                Entity e = Bukkit.getEntity(petId);
                if (e != null) {
                    e.removeMetadata("Blood_Bond_Linked", plugin);
                }
            }
        }
        ownerSkillLevels.remove(ownerId);
        cooldownEnds.remove(ownerId);
        lastVfxTime.remove(ownerId);
        redirectingOwners.remove(ownerId);
    }

    private void spawnTetherLine(Location from, Location to) {
        World world = from.getWorld();
        if (world == null || !world.equals(to.getWorld())) return;
        double dist = from.distance(to);
        if (dist > 32.0 || dist < 0.2) return;

        Vector step = to.toVector().subtract(from.toVector()).normalize().multiply(0.6);
        Particle.DustOptions bloodDust = new Particle.DustOptions(Color.fromRGB(190, 20, 30), 1.0f);
        Location cursor = from.clone();
        int points = (int) (dist / 0.6);
        for (int i = 0; i <= points; i++) {
            world.spawnParticle(Particle.DUST, cursor, 1, 0, 0, 0, 0, bloodDust);
            cursor.add(step);
        }
    }
}