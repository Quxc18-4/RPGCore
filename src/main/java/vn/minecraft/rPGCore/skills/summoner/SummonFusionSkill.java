package vn.minecraft.rPGCore.skills.summoner;

import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;

public class SummonFusionSkill implements ISkill {

    private final JavaPlugin plugin;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public SummonFusionSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public String getId() { return "summoner_fusion"; }
    @Override public String getName() { return "Nghi Thức Dung Hợp"; }
    @Override public String getRequiredClass() { return "summoner"; }
    @Override public Material getIcon() { return Material.NETHER_STAR; }
    @Override public int getMaxLevel() { return 5; }
    @Override public int getUpgradeCost(int currentLevel) { return 2; }
    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }
    @Override public int getRequiredPlayerLevel() { return 28; }

    @Override
    public double getManaCost(int level) {
        return 100.0 + (level * 10.0);
    }

    @Override public long getCooldown(int level) { return 60000L; }

    @Override
    public List<String> getDescription(int level) {
        int explosionDmg = 50 + (level * 10);

        return Arrays.asList(
                "§7Khởi động pháp trận cổ, dung hợp các Linh Thú",
                "§7trên sân để tái tạo nên Thực Thể Tiến Cấp.",
                "",
                "§8▪ §fPhạm vi hiệu triệu: §e25 Block §8| §fTụ lực: §b2s",
                "§8▪ §fYêu cầu: §aTối thiểu 3 Linh Thú cùng loại",
                "",
                "§e[Thi Triển - Hiệu Triệu]",
                "  §7- Khi linh thú được gọi về, sấm sét giáng xuống quanh",
                "  §7  từng vị trí (Phạm vi §e4 Block§7).",
                "  §7- Gây §c" + explosionDmg + "% ST §7và làm chậm §e1.5s",
                "  §7  cho toàn bộ kẻ địch đứng gần linh thú.",
                "",
                "§6[Dung Hợp - Tái Tạo Linh Thú]",
                "  §7- Cấp độ khởi điểm: §bLv " + level + " §7(tối đa §bLv 20§7).",
                "  §7- Mỗi 2 linh thú dư ra: §a+1 Lv §8| §a+45s §7tồn tại.",
                "  §7- Sinh mệnh cơ bản: §6180s §7và kế thừa Máu,",
                "  §7  Sát thương cùng Kích thước từ các tế phẩm.",
                "  §7- Lưu ý: Cần đủ §bMana §7duy trì khi pháp trận kết thúc."
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        double cost = getManaCost(level);

        if (rpgPlayer.getCurrentResource() < cost) {
            player.sendMessage("§cKhông đủ Năng lượng (Cần " + cost + " Mana)!");
            return false;
        }

        long currentTime = System.currentTimeMillis();
        long lastUsed = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));

        if (currentTime - lastUsed < finalCd) {
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", (finalCd - (currentTime - lastUsed)) / 1000.0) + "s)");
            return false;
        }

        if (!(rpgPlayer.getCurrentClass() instanceof SummonerClass)) return false;
        SummonerClass sClass = (SummonerClass) rpgPlayer.getCurrentClass();

        // ==========================================
        // QUÉT TOÀN BỘ ĐỆ TỬ CỦA NGƯỜI CHƠI TRÊN SÂN
        // ==========================================
        List<Entity> fireSpirits = new ArrayList<>();
        List<Entity> copperGolems = new ArrayList<>();
        Map<String, List<Entity>> fusableGroups = new HashMap<>();

        for (Entity e : player.getNearbyEntities(25, 10, 25)) {
            if (!(e instanceof LivingEntity) || e.isDead() || !e.isValid()) continue;
            if (!e.hasMetadata("Summoner_Pet") || e.getMetadata("Summoner_Pet").isEmpty()) continue;
            if (!e.getMetadata("Summoner_Pet").get(0).asString().equals(player.getUniqueId().toString())) continue;

            String petType = (e.hasMetadata("Pet_Type") && !e.getMetadata("Pet_Type").isEmpty())
                    ? e.getMetadata("Pet_Type").get(0).asString()
                    : "";

            // Lọc cho Dung hợp Lai
            if (petType.equals("FireSpirit")) fireSpirits.add(e);
            if (petType.equals("CopperGolem")) copperGolems.add(e);

            // Lọc cho Dung hợp Cơ bản
            IPetProfile profile = SummonPetManager.getProfile(petType);
            if (profile != null && profile.getFusionTargetId() != null) {
                fusableGroups.computeIfAbsent(petType, k -> new ArrayList<>()).add(e);
            }
        }

        // ==========================================
        // LUỒNG 1: DUNG HỢP LAI (HYBRID FUSION) - Golem Nham Thạch
        // ==========================================
        int advancedFusionLevel = rpgPlayer.getSkillData() != null
                ? rpgPlayer.getSkillData().getSkillLevel("summoner_advanced_fusion")
                : 0;

        if (advancedFusionLevel > 0 && fireSpirits.size() >= 4 && copperGolems.size() >= 1) {
            List<Entity> hybridSacrifices = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                hybridSacrifices.add(fireSpirits.get(i));
            }
            hybridSacrifices.add(copperGolems.get(0));

            double totalHpBonus = 0.0;
            for (Entity sac : hybridSacrifices) {
                LivingEntity le = (LivingEntity) sac;
                if (le.getAttribute(Attribute.MAX_HEALTH) != null) {
                    totalHpBonus += le.getAttribute(Attribute.MAX_HEALTH).getValue();
                }
            }

            // 4 Tinh Linh Lửa + 1 Golem Đồng (5 tế phẩm) tương đương tổng trọng số 4.0
            final double hybridMultiplier = 4.0;

            final double exactManaFreed = sacrificeAndExplode(player, sClass, rpgPlayer, hybridSacrifices, level);
            final double totalRequiredMana = cost + exactManaFreed;

            startRitual(player, rpgPlayer, level, "MagmaGolem", "Golem Nham Thạch",
                    hybridSacrifices.size(), hybridMultiplier, totalHpBonus,
                    totalRequiredMana, exactManaFreed, currentTime, finalCd);
            return true;
        }

        // ==========================================
        // LUỒNG 2: DUNG HỢP CƠ BẢN (TRUYỀN THỐNG)
        // ==========================================
        String bestGroupType = null;
        int maxCount = 0;
        for (Map.Entry<String, List<Entity>> entry : fusableGroups.entrySet()) {
            if (entry.getValue().size() > maxCount) {
                maxCount = entry.getValue().size();
                bestGroupType = entry.getKey();
            }
        }

        if (bestGroupType == null || maxCount < 3) {
            player.sendMessage("§c§l[!] §fBạn cần ít nhất 3 Linh Thú cùng loại để thực hiện Nghi thức này!");
            return false;
        }

        List<Entity> validPets = fusableGroups.get(bestGroupType);
        IPetProfile baseProfile = SummonPetManager.getProfile(bestGroupType);
        if (baseProfile == null || baseProfile.getFusionTargetId() == null) return false;

        final String targetFusionId = baseProfile.getFusionTargetId();
        final String targetFusionName = baseProfile.getFusionTargetName();

        double totalSacrificeHp = 0.0;
        for (Entity pet : validPets) {
            LivingEntity lp = (LivingEntity) pet;
            if (lp.getAttribute(Attribute.MAX_HEALTH) != null) {
                totalSacrificeHp += lp.getAttribute(Attribute.MAX_HEALTH).getValue();
            }
        }

        double fusionMultiplier = 0.0;
        for (int i = 0; i < validPets.size(); i++) {
            double weight = Math.max(0.1, 1.0 - (i * 0.1));
            fusionMultiplier += weight;
        }

        final double exactManaFreed = sacrificeAndExplode(player, sClass, rpgPlayer, validPets, level);
        final double totalRequiredMana = cost + exactManaFreed;

        startRitual(player, rpgPlayer, level, targetFusionId, targetFusionName,
                validPets.size(), fusionMultiplier, totalSacrificeHp,
                totalRequiredMana, exactManaFreed, currentTime, finalCd);
        return true;
    }

    // ==========================================
    // HELPER: HIẾN TẾ, GÂY SÁT THƯƠNG QUA CombatManager & TRẢ MANA GIẢI PHÓNG
    // ==========================================
    private double sacrificeAndExplode(Player player, SummonerClass sClass, RPGPlayer rpgPlayer, List<Entity> sacrifices, int level) {
        double explosionDmg = 50.0 + (level * 10.0);
        double reservedBefore = rpgPlayer.getReservedResource();

        for (Entity pet : sacrifices) {
            Location loc = pet.getLocation();
            if (loc.getWorld() != null) {
                loc.getWorld().strikeLightningEffect(loc);

                for (Entity e : loc.getWorld().getNearbyEntities(loc, 4, 3, 4)) {
                    if (e instanceof LivingEntity && !e.isDead() && e.isValid() && CombatManager.canTarget(player, e)) {
                        LivingEntity target = (LivingEntity) e;
                        player.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
                        try {
                            CombatManager.applySkillDamage(player, target, explosionDmg);
                        } finally {
                            player.removeMetadata("Ghost_L_Blocker", plugin);
                        }

                        if (!target.isDead() && target.isValid()) {
                            StatusEffectManager.applySlow(target, 30, 1.0, 5); // Khống chế cứng 1.5s
                        }
                    }
                }
            }
            sClass.unregisterPet(pet.getUniqueId(), rpgPlayer);
            pet.remove();
        }

        double reservedAfter = rpgPlayer.getReservedResource();
        return Math.max(0.0, reservedBefore - reservedAfter);
    }

    // ==========================================
    // HÀM CHUNG: THỰC THI ANIMATION VÀ GỌI THÚ TIẾN HÓA RA SÂN
    // ==========================================
    private void startRitual(Player player, RPGPlayer rpgPlayer, int skillLevel, String targetFusionId, String targetFusionName,
                             int petsConsumed, double finalFusionMultiplier, double finalHpBonus,
                             double totalRequiredMana, double exactManaFreed, long currentTime, long finalCd) {

        final int finalFusionLevel = Math.min(skillLevel + ((petsConsumed - 3) / 2), 20);
        // Thời gian tồn tại theo số lượng tế phẩm: mặc định 180s, cứ 2 con dư ra (+1 cấp) thì +45s
        final int bonusLevels = Math.max(0, finalFusionLevel - skillLevel);
        final long totalSeconds = 180L + (bonusLevels * 45L);

        cooldowns.put(player.getUniqueId(), currentTime);
        startCooldownNotifier(player, finalCd);

        player.sendMessage("§e§l[!] Nghi thức bắt đầu! §c" + petsConsumed + " linh thú §eđã dung hợp...");
        player.sendMessage("§bCấp độ " + targetFusionName + " dự kiến: §eLv " + finalFusionLevel);
        player.sendMessage("§bThời gian tồn tại dự kiến: §e" + totalSeconds + "s");

        final Location ritualLoc = player.getLocation().clone();

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead() || ritualLoc.getWorld() == null) {
                    this.cancel();
                    return;
                }

                if (ticks < 40) {
                    double radius = 3.0;
                    double x = Math.cos(ticks * (Math.PI / 10)) * radius;
                    double z = Math.sin(ticks * (Math.PI / 10)) * radius;
                    ritualLoc.getWorld().spawnParticle(Particle.FLAME, ritualLoc.clone().add(x, 0.1, z), 2, 0, 0, 0, 0);
                    ritualLoc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, ritualLoc.clone().add(-x, 0.1, -z), 2, 0, 0, 0, 0);
                    ticks++;
                    return;
                }
                this.cancel();

                if (!(rpgPlayer.getCurrentClass() instanceof SummonerClass)) return;
                SummonerClass sClass = (SummonerClass) rpgPlayer.getCurrentClass();

                if (rpgPlayer.getCurrentResource() < totalRequiredMana) {
                    player.sendMessage("§c§l[!] NGHI THỨC SỤP ĐỔ! §fBạn cần " + (int) totalRequiredMana + " Mana để duy trì thực thể.");
                    ritualLoc.getWorld().playSound(ritualLoc, Sound.BLOCK_GLASS_BREAK, 1f, 0.5f);
                    return;
                }
                rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - totalRequiredMana);

                ritualLoc.getWorld().strikeLightningEffect(ritualLoc);
                ritualLoc.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, ritualLoc.clone().add(0, 1, 0), 1);

                try {
                    ActiveMob fusionMob = MythicBukkit.inst().getMobManager().spawnMob(targetFusionId, ritualLoc);
                    if (fusionMob != null) {
                        fusionMob.setLevel(finalFusionLevel);
                        fusionMob.setOwnerUUID(player.getUniqueId());
                        Entity fusionEnt = fusionMob.getEntity().getBukkitEntity();

                        if (fusionEnt instanceof org.bukkit.entity.Tameable) {
                            ((org.bukkit.entity.Tameable) fusionEnt).setTamed(true);
                            ((org.bukkit.entity.Tameable) fusionEnt).setOwner(player);
                        }

                        if (fusionEnt instanceof org.bukkit.entity.Wolf) {
                            ((org.bukkit.entity.Wolf) fusionEnt).setAngry(true);
                            ((org.bukkit.entity.Wolf) fusionEnt).setCollarColor(DyeColor.WHITE);
                        }

                        fusionEnt.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
                        fusionEnt.setMetadata("Pet_Type", new FixedMetadataValue(plugin, targetFusionId));
                        fusionEnt.setMetadata("Summon_Level", new FixedMetadataValue(plugin, finalFusionLevel));
                        fusionEnt.setMetadata("Fusion_Multiplier", new FixedMetadataValue(plugin, finalFusionMultiplier));

                        if (fusionEnt instanceof LivingEntity) {
                            LivingEntity livingFusion = (LivingEntity) fusionEnt;

                            IPetProfile fusionProfile = SummonPetManager.getProfile(targetFusionId);
                            if (fusionProfile != null) {
                                fusionProfile.onSpawn(player, livingFusion, finalFusionLevel, (double) petsConsumed, finalHpBonus);
                            }

                            SummonPetManager.updateDisplayName(livingFusion, targetFusionName, finalFusionLevel, totalSeconds);

                            new BukkitRunnable() {
                                long remainingSec = totalSeconds - 1;

                                @Override
                                public void run() {
                                    if (!livingFusion.isValid() || livingFusion.isDead()) {
                                        this.cancel();
                                        return;
                                    }
                                    if (remainingSec <= 0) {
                                        livingFusion.setHealth(0); // Hết hạn là chết tự nhiên (gọi onDeath)
                                        this.cancel();
                                        return;
                                    }
                                    SummonPetManager.updateDisplayName(livingFusion, targetFusionName, finalFusionLevel, remainingSec);
                                    remainingSec--;
                                }
                            }.runTaskTimer(plugin, 20L, 20L);
                        }

                        sClass.registerPet(fusionEnt.getUniqueId(), exactManaFreed, rpgPlayer, targetFusionName);

                        if (targetFusionId.equals("MagmaGolem")) {
                            player.sendMessage("§4§l[Dung Hợp Lai] §f" + targetFusionName + " đã giáng thế!");
                        } else {
                            player.sendMessage("§4§l[Dung Hợp] §f" + targetFusionName + " đã giáng thế!");
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }
}