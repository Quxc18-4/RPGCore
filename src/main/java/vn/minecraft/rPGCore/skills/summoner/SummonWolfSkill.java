package vn.minecraft.rPGCore.skills.summoner;

import io.lumine.mythic.core.mobs.ActiveMob;
import io.lumine.mythic.bukkit.MythicBukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SummonWolfSkill implements ISkill {

    private final JavaPlugin plugin;

    // [ĐỒNG BỘ]: Dùng Map để lưu thời gian chính xác giống Assassin
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public SummonWolfSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getId() { return "summoner_wolf"; }

    @Override
    public String getName() { return "Triệu Hồi: Linh Lang"; }

    @Override
    public String getRequiredClass() { return "summoner"; }

    @Override
    public Material getIcon() { return Material.BONE; }

    @Override
    public int getMaxLevel() {
        return 10; // [ĐÃ SỬA]: Mở khóa cấp độ 10
    }

    @Override
    public double getManaCost(int level) {
        // Công thức: Cấp 1 tốn 30, cấp 2 tốn 35... (Mỗi cấp tăng 5 Mana)
        return 55.0 + (level * 5.0);
    }

    @Override
    public long getCooldown(int level) {
        // [ĐÃ SỬA]: Mốc giảm hồi chiêu
        // Cấp 1-3: 15s | Cấp 4-6: 14s | Cấp 7-9: 13s | Cấp 10: 12s
        if (level >= 10) return 12000L;
        if (level >= 7) return 13000L;
        if (level >= 4) return 14000L;
        return 15000L;
    }

    @Override
    public int getUpgradeCost(int currentLevel) {
        return 1;
    }

    @Override
    public Map<String, Integer> getRequiredSkills() {
        return new HashMap<>();
    }

    @Override
    public List<String> getDescription(int level) {
        int maxHp = 1000 + (level * 120);
        int flatDamage = (int) ((level == 10) ? 90 : 15 + ((level - 1) * 8));
        double scaling = 1.0 + (level * 0.35);
        int scalePercent = (int) Math.round(scaling * 100);

        return Arrays.asList(
                "§7Triệu hồi một Linh Lang từ cõi mộng",
                "§7để sát cánh chiến đấu cùng chủ nhân.",
                "",
                "§8▪ §fHệ phái: §cChiến Đấu (Attacker)",
                "§8▪ §fThuộc tính: §dTâm Linh (Spirit)",
                "",
                "§e[Triệu hồi - Linh Lang]",
                "  §7- Máu cơ bản: §a" + maxHp + " §8| §7ST: §c" + flatDamage + " §7(+§e" + scalePercent + "% ST vũ khí§7)",
                "  §7- Cận chiến, đòn cắn gây 100% sát thương theo lệnh",
                "  §7  roi hoặc tự bảo vệ khi chủ nhân bị đánh lén.",
                "",
                "§6[Dung hợp - Linh Lang Vương]",
                "  §7- Cắn Đơn Mục Tiêu (CD: 6s): Gây §c150% ST§7.",
                "  §7- Quào Bán Nguyệt (CD: 9s): 3 vệt quạt, §c160% ST§7.",
                "  §7- Quất Đuôi (CD: 12s): AoE hất tung, làm chậm, §c140% ST§7.",
                "  §7- Trận Đồ Sấm Sét (CD: 30s): Đẩy lùi, làm chậm,",
                "  §7  giật sét §c300% ST §7(tự bật + bất tử 2s khi ≤ 30% máu).",
                "  §7- Khi chết: Nổ sấm sét (Phạm vi 5 Block), §c300% ST §7và làm chậm 1.5s.",
                "",
                "§d[Nội tại - Hiệu ứng cộng hưởng]",
                "  §f- §c+10% §fSát thương toàn phần",
                "  §f- §b+5% §fXuyên giáp toàn phần"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        double cost = getManaCost(level);

        // 1. Kiểm tra tài chính (Mana)
        if (rpgPlayer.getCurrentResource() < cost) {
            player.sendMessage("§cKhông đủ Năng lượng (Cần " + cost + " Mana)!");
            return false;
        }

        // 2. Kiểm tra hồi chiêu
        long currentTime = System.currentTimeMillis();
        long lastUsed = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));

        if (currentTime - lastUsed < finalCd) {
            double timeLeft = (finalCd - (currentTime - lastUsed)) / 1000.0;
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", timeLeft) + "s)");
            return false;
        }

        Location spawnLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.5)).add(0, 0.5, 0);

        try {
            // THỬ GIAO HÀNG TRƯỚC
            ActiveMob wolf = MythicBukkit.inst().getMobManager().spawnMob("SpiritWolf", spawnLoc);

            if (wolf != null) {
                // ==========================================
                // [BẢO MẬT]: TẠO QUÁI THÀNH CÔNG MỚI TRỪ MANA!
                // ==========================================
                rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - cost);
                cooldowns.put(player.getUniqueId(), currentTime);
                startCooldownNotifier(player, finalCd);

                wolf.setLevel(level);
                wolf.setOwnerUUID(player.getUniqueId());
                Entity bukkitEntity = wolf.getEntity().getBukkitEntity();

                // 1. Tame & đặt chủ TRƯỚC (vì setTamed(true) trên Wolf sẽ reset MAX_HEALTH về 40.0)
                if (bukkitEntity instanceof org.bukkit.entity.Tameable) {
                    ((org.bukkit.entity.Tameable) bukkitEntity).setTamed(true);
                    ((org.bukkit.entity.Tameable) bukkitEntity).setOwner(player);
                }
                if (bukkitEntity instanceof org.bukkit.entity.Sittable) {
                    ((org.bukkit.entity.Sittable) bukkitEntity).setSitting(false);
                }

                // 2. Đóng dấu kiểm định (metadata) TRƯỚC
                bukkitEntity.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
                bukkitEntity.setMetadata("Pet_Type", new FixedMetadataValue(plugin, "SpiritWolf"));
                bukkitEntity.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));

                // 3. Gọi onSpawn SAU CÙNG để MAX_HEALTH (1000 + 120 * level) giữ nguyên
                if (bukkitEntity instanceof org.bukkit.entity.LivingEntity) {
                    vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile profile =
                            vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager.getProfile("SpiritWolf");
                    if (profile != null) {
                        profile.onSpawn(player, (org.bukkit.entity.LivingEntity) bukkitEntity, level);
                    }
                }

                // 4. Lưu vào sổ nợ (Thế chấp Mana) — GIỮ NGUYÊN
                if (rpgPlayer.getCurrentClass() instanceof vn.minecraft.rPGCore.classes.impl.SummonerClass) {
                    ((vn.minecraft.rPGCore.classes.impl.SummonerClass) rpgPlayer.getCurrentClass())
                            .registerPet(bukkitEntity.getUniqueId(), cost, rpgPlayer, "Linh Lang");
                }

                player.getWorld().spawnParticle(Particle.SOUL, spawnLoc, 50, 0.5, 0.5, 0.5, 0.1);
                player.getWorld().spawnParticle(Particle.ENCHANT, spawnLoc.add(0, 1, 0), 30, 0.5, 0.5, 0.5, 0.1);
                player.getWorld().playSound(spawnLoc, Sound.ENTITY_WOLF_GROWL, 1.0f, 0.8f);

                player.sendMessage("§d§l[Triệu Hồi] §fMột Linh Lang đã đáp lại lời gọi của bạn!");
                return true;
            } else {
                // Nếu MythicMobs thất bại -> Báo lỗi, KHÔNG TRỪ MANA!
                player.sendMessage("§c[!] Lỗi Hệ Thống: MythicMobs không tìm thấy Thú 'SpiritWolf'. Vui lòng kiểm tra lại file cấu hình!");
            }
        } catch (Exception e) {
            player.sendMessage("§c[!] Lỗi Ngoại lệ: Quá trình tạo quái bị gián đoạn!");
            e.printStackTrace();
        }

        return false;
    }
}