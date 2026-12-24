package vn.minecraft.rPGCore.skills.summoner;

import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.pets.FrostbiteManager;
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class SummonFrostBearSkill implements ISkill {

    private final JavaPlugin plugin;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    public SummonFrostBearSkill(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public String getId() { return "summoner_frost_bear"; }
    @Override public String getName() { return "Triệu Hồi: Băng Tuyết Hùng"; }
    @Override public String getRequiredClass() { return "summoner"; }
    @Override public Material getIcon() { return Material.BLUE_ICE; }
    @Override public int getMaxLevel() { return 10; }
    @Override public int getUpgradeCost(int currentLevel) { return 1; }
    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }
    @Override public double getManaCost(int level) { return 65.0 + (level * 5.0); }

    @Override
    public long getCooldown(int level) {
        if (level >= 10) return 20000L;
        if (level >= 7) return 21000L;
        if (level >= 4) return 22000L;
        return 23000L;
    }

    @Override
    public List<String> getDescription(int level) {
        int baseHp = 1500 + (level * 190);
        int baseFlat = 20 + (level - 1) * 7;
        int scalePct = (int) Math.round((0.85 + (level * 0.25)) * 100.0);
        double chargeCd = Math.max(2.2, 3.2 - (level * 0.1));

        return Arrays.asList(
                "§7Đánh thức mãnh thú vùng băng nguyên, càn quét",
                "§7địch thủ bằng những cú húc mang theo hơi lạnh thấu xương.",
                "",
                "§8▪ §fHệ phái: §cChiến Đấu (Attacker)",
                "§8▪ §fThuộc tính: §bBăng (Ice)",
                "",
                "§e[Triệu hồi - Băng Tuyết Hùng]",
                "  §7- Máu cơ bản: §a" + baseHp + " §7| ST húc: §c" + baseFlat + " §7(+§e" + scalePct + "% ST vũ khí§7)",
                "  §7- Húc Băng (CD: §b" + String.format(Locale.ROOT, "%.1f", chargeCd) + "s§7): Lao tới hất văng kẻ địch,",
                "  §7  để lại vệt hàn băng phía sau gây §b1 điểm Hàn Băng/tick§7.",
                "  §7- Đông Cứng (100 điểm): Bất động §b3s §7(Chậm 200% / Slow 10).",
                "  §7- Phá Băng: Ưu tiên húc kẻ đang đông cứng, gây thêm",
                "  §7  §c+40% ST §7và cho mục tiêu miễn nhiễm đông cứng §e12s§7.",
                "",
                "§6[Dung hợp - Băng Hùng Vương]",
                "  §7- Dung hợp 3+ con để gọi Bão Tuyết (r=8) và combo",
                "  §7  Dậm Nhảy cảnh báo → Cào Mạnh phá băng hất văng.",
                "",
                "§d[Nội tại - Hiệu ứng cộng hưởng]",
                "  §f- §c+10% §fSát thương toàn phần",
                "  §f- §b+20% §fTỉ lệ làm chậm"
        );
    }

    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        double cost = getManaCost(level);
        if (rpgPlayer.getCurrentResource() < cost) {
            player.sendMessage("§cKhông đủ Năng lượng (Cần " + (int) cost + " Mana)!");
            return false;
        }

        long now = System.currentTimeMillis();
        long lastUsed = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        long finalCd = getFinalCooldown(rpgPlayer, getCooldown(level));

        if (now - lastUsed < finalCd) {
            double left = (finalCd - (now - lastUsed)) / 1000.0;
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format(Locale.ROOT, "%.1f", left) + "s)");
            return false;
        }

        Location spawnLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.8)).add(0, 0.3, 0);

        try {
            ActiveMob bear = MythicBukkit.inst().getMobManager().spawnMob("FrostBear", spawnLoc);
            if (bear == null) {
                player.sendMessage("§c[!] Lỗi Hệ Thống: Không tìm thấy FrostBear trong MythicMobs!");
                return false;
            }

            rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - cost);
            cooldowns.put(player.getUniqueId(), now);
            startCooldownNotifier(player, finalCd);

            bear.setLevel(level);
            bear.setOwnerUUID(player.getUniqueId());
            Entity bukkitEntity = bear.getEntity().getBukkitEntity();

            if (bukkitEntity instanceof org.bukkit.entity.Tameable tameable) {
                tameable.setTamed(true);
                tameable.setOwner(player);
            }

            // Gắn metadata TRƯỚC khi gọi onSpawn
            bukkitEntity.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
            bukkitEntity.setMetadata("Pet_Type", new FixedMetadataValue(plugin, "FrostBear"));
            bukkitEntity.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));

            FrostbiteManager.ensureStarted(plugin);

            if (bukkitEntity instanceof LivingEntity livingBear) {
                IPetProfile profile = SummonPetManager.getProfile("FrostBear");
                if (profile != null) {
                    profile.onSpawn(player, livingBear, level);
                }
            }

            if (rpgPlayer.getCurrentClass() instanceof SummonerClass sClass) {
                sClass.registerPet(bukkitEntity.getUniqueId(), cost, rpgPlayer, "Băng Tuyết Hùng");
            }

            player.getWorld().spawnParticle(Particle.BLOCK, spawnLoc.clone().add(0, 1.0, 0), 40, 0.8, 0.7, 0.8, 0.08, Material.BLUE_ICE.createBlockData());
            player.getWorld().spawnParticle(Particle.SNOWFLAKE, spawnLoc.clone().add(0, 1.0, 0), 25, 0.9, 0.6, 0.9, 0.04);
            player.getWorld().playSound(spawnLoc, Sound.ENTITY_POLAR_BEAR_AMBIENT, 1.0f, 0.95f);
            player.getWorld().playSound(spawnLoc, Sound.BLOCK_GLASS_PLACE, 0.8f, 0.75f);
            player.sendMessage("§b§l[Triệu Hồi] §fMột Băng Tuyết Hùng đã xuất hiện!");
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}