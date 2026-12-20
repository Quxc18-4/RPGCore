package vn.minecraft.rPGCore.skills.summoner;

import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.pets.GrandLightSpiritProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.LightSpiritProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SummonLightSpiritSkill implements ISkill {

    public static final String META_ACTIVE_ALLAY = "Active_Light_Spirit";
    public static final String META_ALLAY_LEVEL = "Allay_Level";
    public static final String META_REMAINING_TICKS = "Allay_Remaining_Ticks";
    public static final String META_HEAL_TIMER = "Allay_Heal_Timer";
    public static final int MAX_LIGHT_SPIRIT_TIER = 5;

    private final JavaPlugin plugin;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public SummonLightSpiritSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() { return "summoner_light_spirit"; }

    @Override
    public String getName() { return "Triệu Hồi: Tinh Linh Ánh Sáng"; }

    @Override
    public String getRequiredClass() { return "summoner"; }

    @Override
    public Material getIcon() { return Material.GLOWSTONE_DUST; }

    @Override
    public int getMaxLevel() { return 10; }

    /**
     * Mana duy trì cho mỗi cấp sao vật triệu hồi (Lv1: 65 -> Lv10: 110).
     * Cấp sao 1..5 khóa (unitMana * cấp), Đại Tinh Linh khóa (unitMana * 6).
     */
    @Override
    public double getManaCost(int level) {
        return 60.0 + (level * 5.0);
    }

    /**
     * Cooldown 21s -> 18s (Lv1 luôn < thời lượng duy trì 25s
     * để người chơi còn cửa sổ tái triệu hồi nâng cấp trước khi Tinh Linh tan biến).
     */
    @Override
    public long getCooldown(int level) {
        if (level >= 10) return 18000L;
        if (level >= 7) return 19000L;
        if (level >= 4) return 20000L;
        return 21000L;
    }

    @Override
    public int getUpgradeCost(int currentLevel) { return 1; }

    @Override
    public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }

    // ==========================================
    // HỆ SỐ & HIỂN THỊ DÙNG CHUNG
    // ==========================================
    public static double getHealPercentPerTier(int skillLevel) {
        int clamped = Math.max(1, Math.min(10, skillLevel));
        return 0.015 + (clamped - 1) * (0.010 / 9.0); // Lv1: 1.5% -> Lv10: 2.5%
    }

    public static double getMaxDurationSeconds(int skillLevel) {
        int clamped = Math.max(1, Math.min(10, skillLevel));
        return 25.0 + (clamped - 1) * (21.0 / 9.0); // Lv1: 25s -> Lv10: 46s
    }

    public static double getDeathDefyChance(int tier) {
        int clamped = Math.max(1, Math.min(MAX_LIGHT_SPIRIT_TIER, tier));
        return clamped * 0.10; // 1★: 10% -> 5★: 50%
    }

    /**
     * Biểu thị cấp sao hiện tại của vật triệu hồi: Trắng -> Xanh lá -> Xanh dương -> Tím -> Vàng.
     */
    public static String getTierStars(int tier) {
        switch (tier) {
            case 1: return "§f★";
            case 2: return "§a★★";
            case 3: return "§9★★★";
            case 4: return "§d★★★★";
            default: return tier >= 5 ? "§e★★★★★" : "§f★";
        }
    }

    public static LivingEntity getActiveAllay(Player owner) {
        if (!owner.hasMetadata(META_ACTIVE_ALLAY)) return null;
        List<MetadataValue> meta = owner.getMetadata(META_ACTIVE_ALLAY);
        if (meta == null || meta.isEmpty()) return null;

        try {
            UUID uuid = UUID.fromString(meta.get(0).asString());
            Entity entity = Bukkit.getEntity(uuid);
            if (entity instanceof LivingEntity && entity.isValid() && !entity.isDead()) {
                return (LivingEntity) entity;
            }
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    @Override
    public List<String> getDescription(int level) {
        double perTierPct = getHealPercentPerTier(level) * 100.0;
        double maxGrandPct = perTierPct * MAX_LIGHT_SPIRIT_TIER;
        long durationSec = Math.round(getMaxDurationSeconds(level));
        int unitMana = (int) getManaCost(level);

        return Arrays.asList(
                "§7Ngưng tụ thánh quang gọi ra Tinh Linh hộ mệnh,",
                "§7tái triệu hồi để cường hóa và tiến hóa thành Đại Tinh Linh.",
                "",
                "§8▪ §fHệ phái: §aHỗ Trợ",
                "§8▪ §fThuộc tính: §eÁnh Sáng",
                "",
                "§e[Nội tại: Quang Minh Hộ Vệ]",
                "§f- Giới hạn: §e1 vật triệu hồi §7(tối đa 5★)",
                "§f- Thời gian tồn tại: §6" + durationSec + " giây §7(làm mới mỗi lần cường hóa)",
                "§f- Mana duy trì: §b" + unitMana + " §f/ cấp sao §7(1★: " + unitMana + " → 5★: " + (unitMana * 5) + ")",
                "§f- Tái triệu hồi: Cộng §6+1★§f, kéo về bên cạnh và hồi máu ngay",
                "§f- Trị liệu (mỗi 15s): §a" + String.format("%.1f", perTierPct) + "% Máu tối đa §f/ cấp sao §7(đơn mục tiêu)",
                "§f- Hộ mệnh: §e10% tỉ lệ miễn tử §f/ cấp sao §7(tối đa 50%, tan biến sau khi đỡ)",
                "",
                "§6[Tiến hóa: Đại Tinh Linh Ánh Sáng]",
                "§f- Điều kiện: Tái triệu hồi khi đạt §e5★ §7(tồn tại vĩnh viễn)",
                "§f- Mana duy trì: §b" + (unitMana * 6) + " §7| Tái kích hoạt: §b" + (int) (unitMana * 0.5) + " Mana",
                "§f- §eVòng Sáng Thánh: §fMỗi 10s hồi §a" + String.format("%.1f", maxGrandPct) + "% Máu tối đa §7(AoE R=5)",
                "§f- §ePhước Lành Hộ Thể: §fChủ <40% HP xóa debuff & nhận §e20% Giáp Ảo (4s) §7(Hồi chiêu: 60s)",
                "§f- §eThánh Quang Miễn Nhiễm: §fNgăn chết, hồi §a30% Máu tối đa §7(Hồi chiêu: 30s)",
                "§f- §cHi Sinh Đỡ Đòn: §fĐột tử khi đang hồi chiêu → lao vào đỡ & tan biến",
                "",
                "§d[Hiệu ứng Cộng Hưởng]",
                "§f- §a+5.0 §fTốc độ hồi phục",
                "§f- §e+5.0 §fHồi máu khi đánh"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        double unitMana = getManaCost(level);
        long currentTime = System.currentTimeMillis();
        long lastUsed = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));

        if (currentTime - lastUsed < finalCd) {
            double timeLeft = (finalCd - (currentTime - lastUsed)) / 1000.0;
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", timeLeft) + "s)");
            return false;
        }

        LivingEntity existing = getActiveAllay(player);

        // ==========================================
        // NHÁNH 1: ĐANG CÓ ĐẠI TINH LINH -> RECALL & HEAL AOE (KHÔNG KHÓA THÊM MANA)
        // ==========================================
        if (existing != null && "GrandLightSpirit".equals(getPetType(existing))) {
            double recallCost = unitMana * 0.5;
            if (rpgPlayer.getCurrentResource() < recallCost) {
                player.sendMessage("§cKhông đủ Năng lượng để triệu hồi Đại Tinh Linh về (Cần " + (int) recallCost + " Mana)!");
                return false;
            }

            rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - recallCost);
            cooldowns.put(player.getUniqueId(), currentTime);
            startCooldownNotifier(player, finalCd);

            existing.teleport(player.getLocation().add(0, 1.5, 0));
            existing.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
            existing.setMetadata(META_HEAL_TIMER, new FixedMetadataValue(plugin, GrandLightSpiritProfile.AURA_INTERVAL_TICKS));

            GrandLightSpiritProfile.triggerAoEHeal(player, existing, level);
            player.playSound(player.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITH_ITEM, 1.0f, 1.1f);
            player.sendMessage("§6§l[Đại Tinh Linh Ánh Sáng] §fĐã trở về bên cạnh bạn và tỏa Vòng Sáng Thánh!");
            return true;
        }

        // ==========================================
        // NHÁNH 2: ĐANG CÓ TINH LINH ÁNH SÁNG -> NÂNG CẤP HOẶC TIẾN HÓA
        // ==========================================
        if (existing != null && "LightSpirit".equals(getPetType(existing))) {
            int currentTier = LightSpiritProfile.getAllayLevel(existing);

            double oldLockedMana = (rpgPlayer.getCurrentClass() instanceof SummonerClass)
                    ? ((SummonerClass) rpgPlayer.getCurrentClass()).getPetLockedMana(existing.getUniqueId(), unitMana * currentTier)
                    : unitMana * currentTier;

            // 2A. Đạt 5★ -> Tiến hóa thành Đại Tinh Linh Ánh Sáng
            if (currentTier >= MAX_LIGHT_SPIRIT_TIER) {
                double newTotalMana = unitMana * (MAX_LIGHT_SPIRIT_TIER + 1);
                double deltaMana = Math.max(0.0, newTotalMana - oldLockedMana);

                if (rpgPlayer.getCurrentResource() < deltaMana) {
                    player.sendMessage("§cKhông đủ Năng lượng để tiến hóa Đại Tinh Linh (Cần thêm " + (int) deltaMana + " Mana)!");
                    return false;
                }

                Location evolveLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.5)).add(0, 1.2, 0);
                try {
                    ActiveMob grandMob = MythicBukkit.inst().getMobManager().spawnMob("GrandLightSpirit", evolveLoc);
                    if (grandMob == null) {
                        player.sendMessage("§c[!] Lỗi Hệ Thống: MythicMobs không tìm thấy 'GrandLightSpirit' trong LightSpirit.yml!");
                        return false;
                    }

                    rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - deltaMana);
                    cooldowns.put(player.getUniqueId(), currentTime);
                    startCooldownNotifier(player, finalCd);

                    grandMob.setLevel(level);
                    grandMob.setOwnerUUID(player.getUniqueId());
                    Entity grandEntity = grandMob.getEntity().getBukkitEntity();

                    grandEntity.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
                    grandEntity.setMetadata("Pet_Type", new FixedMetadataValue(plugin, "GrandLightSpirit"));
                    grandEntity.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));

                    if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                        ((SummonerClass) rpgPlayer.getCurrentClass())
                                .updateOrTransferPetLock(
                                        existing.getUniqueId(),
                                        grandEntity.getUniqueId(),
                                        newTotalMana,
                                        "Đại Tinh Linh Ánh Sáng [LV. " + level + "]",
                                        rpgPlayer
                                );
                    }

                    existing.setMetadata("Light_Evolved", new FixedMetadataValue(plugin, true));
                    existing.remove();

                    player.setMetadata(META_ACTIVE_ALLAY, new FixedMetadataValue(plugin, grandEntity.getUniqueId().toString()));

                    if (grandEntity instanceof LivingEntity) {
                        IPetProfile profile = SummonPetManager.getProfile("GrandLightSpirit");
                        if (profile != null) {
                            profile.onSpawn(player, (LivingEntity) grandEntity, level);
                        } else {
                            player.sendMessage("§c[Debug] Chưa đăng ký GrandLightSpiritProfile vào SummonPetManager!");
                        }
                    }

                    player.sendMessage("§6§l[Tiến Hóa] §fTinh Linh Ánh Sáng đã vượt 5★ và hóa thân thành §6§lĐại Tinh Linh Ánh Sáng §7[LV. " + level + "]§f!");
                    return true;
                } catch (Exception e) {
                    player.sendMessage("§c[!] Lỗi Ngoại lệ khi tiến hóa Đại Tinh Linh!");
                    e.printStackTrace();
                    return false;
                }
            }

            // 2B. Cấp sao 1..4 -> Tăng +1★, kéo lại gần, làm mới thời gian, heal ngay
            int nextTier = currentTier + 1;
            double newTotalMana = unitMana * nextTier;
            double deltaMana = Math.max(0.0, newTotalMana - oldLockedMana);

            if (rpgPlayer.getCurrentResource() < deltaMana) {
                player.sendMessage("§cKhông đủ Năng lượng để cường hóa Tinh Linh lên Cấp " + nextTier + " (Cần thêm " + (int) deltaMana + " Mana)!");
                return false;
            }

            rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - deltaMana);
            cooldowns.put(player.getUniqueId(), currentTime);
            startCooldownNotifier(player, finalCd);

            if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                ((SummonerClass) rpgPlayer.getCurrentClass())
                        .updateOrTransferPetLock(
                                existing.getUniqueId(),
                                existing.getUniqueId(),
                                newTotalMana,
                                "Tinh Linh Ánh Sáng [LV. " + level + "] " + getTierStars(nextTier),
                                rpgPlayer
                        );
            }

            int maxTicks = (int) Math.round(getMaxDurationSeconds(level) * 20.0);
            existing.setMetadata(META_ALLAY_LEVEL, new FixedMetadataValue(plugin, nextTier));
            existing.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
            existing.setMetadata(META_REMAINING_TICKS, new FixedMetadataValue(plugin, maxTicks));
            existing.setMetadata(META_HEAL_TIMER, new FixedMetadataValue(plugin, LightSpiritProfile.HEAL_INTERVAL_TICKS));

            // Cập nhật Scale, Máu tối đa & Tên hiển thị
            double newScale = 1.0 + ((nextTier - 1) * 0.12);
            if (existing.getAttribute(Attribute.SCALE) != null) {
                existing.getAttribute(Attribute.SCALE).setBaseValue(newScale);
            }
            double newMaxHp = 450.0 + (level * 70.0) + ((nextTier - 1) * 150.0);
            if (existing.getAttribute(Attribute.MAX_HEALTH) != null) {
                existing.getAttribute(Attribute.MAX_HEALTH).setBaseValue(newMaxHp);
                existing.setHealth(Math.min(newMaxHp, existing.getHealth() + 150.0));
            }
            LightSpiritProfile.updateDisplayName(existing, nextTier, (int) Math.round(maxTicks / 20.0));

            Location pullLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.2)).add(0, 1.3, 0);
            existing.teleport(pullLoc);

            // Kích hoạt ngay 1 nhịp hồi máu theo cấp sao mới
            LightSpiritProfile.triggerSingleHeal(player, existing, level, nextTier);

            player.getWorld().spawnParticle(Particle.END_ROD, pullLoc, 25, 0.4, 0.4, 0.4, 0.06);
            player.playSound(pullLoc, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f + (nextTier * 0.15f));

            int chancePct = (int) Math.round(getDeathDefyChance(nextTier) * 100.0);
            double healPct = getHealPercentPerTier(level) * nextTier * 100.0;
            player.sendMessage("§e§l[Thăng Cấp] §fTinh Linh Ánh Sáng → §6Cấp " + nextTier + " " + getTierStars(nextTier)
                    + " §7| Kỹ năng: Hồi phục §a" + String.format("%.1f", healPct) + "%§7 | Miễn tử: §e" + chancePct + "%");
            return true;
        }

        // ==========================================
        // NHÁNH 3: CHƯA CÓ TINH LINH -> TRIỆU HỒI MỚI (1★)
        // ==========================================
        if (rpgPlayer.getCurrentResource() < unitMana) {
            player.sendMessage("§cKhông đủ Năng lượng (Cần " + (int) unitMana + " Mana)!");
            return false;
        }

        player.removeMetadata(META_ACTIVE_ALLAY, plugin);

        Location spawnLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.5)).add(0, 1.2, 0);

        try {
            ActiveMob lightSpirit = MythicBukkit.inst().getMobManager().spawnMob("LightSpirit", spawnLoc);

            if (lightSpirit != null) {
                rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - unitMana);
                cooldowns.put(player.getUniqueId(), currentTime);
                startCooldownNotifier(player, finalCd);

                lightSpirit.setLevel(level);
                lightSpirit.setOwnerUUID(player.getUniqueId());
                Entity bukkitEntity = lightSpirit.getEntity().getBukkitEntity();

                int maxTicks = (int) Math.round(getMaxDurationSeconds(level) * 20.0);
                bukkitEntity.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
                bukkitEntity.setMetadata("Pet_Type", new FixedMetadataValue(plugin, "LightSpirit"));
                bukkitEntity.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
                bukkitEntity.setMetadata(META_ALLAY_LEVEL, new FixedMetadataValue(plugin, 1));
                bukkitEntity.setMetadata(META_REMAINING_TICKS, new FixedMetadataValue(plugin, maxTicks));
                bukkitEntity.setMetadata(META_HEAL_TIMER, new FixedMetadataValue(plugin, LightSpiritProfile.HEAL_INTERVAL_TICKS));

                player.setMetadata(META_ACTIVE_ALLAY, new FixedMetadataValue(plugin, bukkitEntity.getUniqueId().toString()));

                if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                    ((SummonerClass) rpgPlayer.getCurrentClass())
                            .registerPet(
                                    bukkitEntity.getUniqueId(),
                                    unitMana,
                                    rpgPlayer,
                                    "Tinh Linh Ánh Sáng [LV. " + level + "] " + getTierStars(1)
                            );
                }

                if (bukkitEntity instanceof LivingEntity) {
                    IPetProfile profile = SummonPetManager.getProfile("LightSpirit");
                    if (profile != null) {
                        profile.onSpawn(player, (LivingEntity) bukkitEntity, level);
                    } else {
                        player.sendMessage("§c[Debug] Chưa đăng ký LightSpiritProfile vào SummonPetManager!");
                    }
                }

                player.getWorld().spawnParticle(Particle.END_ROD, spawnLoc, 30, 0.4, 0.4, 0.4, 0.05);
                player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, spawnLoc, 15, 0.3, 0.3, 0.3, 0.1);
                player.playSound(spawnLoc, Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 1.0f, 1.2f);

                player.sendMessage("§e§l[Triệu Hồi] §fTinh Linh Ánh Sáng §7[LV. " + level + "] " + getTierStars(1)
                        + " §fđã xuất hiện! §7(" + (int) Math.round(maxTicks / 20.0) + "s)");
                return true;
            } else {
                player.sendMessage("§c[!] Lỗi Hệ Thống: MythicMobs không tìm thấy 'LightSpirit'. Kiểm tra file LightSpirit.yml!");
            }
        } catch (Exception e) {
            player.sendMessage("§c[!] Lỗi Ngoại lệ: Quá trình tạo quái bị gián đoạn!");
            e.printStackTrace();
        }

        return false;
    }

    private String getPetType(Entity entity) {
        if (!entity.hasMetadata("Pet_Type")) return "";
        List<MetadataValue> meta = entity.getMetadata("Pet_Type");
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asString() : "";
    }
}