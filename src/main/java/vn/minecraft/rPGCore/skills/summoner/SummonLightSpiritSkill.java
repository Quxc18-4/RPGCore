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
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SummonLightSpiritSkill implements ISkill {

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

    @Override
    public double getManaCost(int level) {
        return 65.0 + (level * 5.0);
    }

    @Override
    public long getCooldown(int level) {
        if (level >= 10) return 15000L;
        if (level >= 7) return 16000L;
        if (level >= 4) return 17000L;
        return 18000L;
    }

    @Override
    public int getUpgradeCost(int currentLevel) { return 1; }

    @Override
    public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }

    @Override
    public List<String> getDescription(int level) {
        double flatHeal = 15.0 + (level * 5.0);
        double maxHp = 450.0 + (level * 70.0);

        return Arrays.asList(
                "§7Triệu hồi một Tinh Linh Ánh Sáng bay theo",
                "§7sau chủ nhân để trị liệu và bảo vệ bầy thú.",
                "",
                "§8▪ §fHệ phái: §aHỗ Trợ (Support)",
                "§8▪ §fThuộc tính: §eÁnh Sáng (Light)",
                "",
                "§e[Nội tại: Tia Sáng Trị Liệu]",
                "§f- Máu cơ bản: §a" + (int) maxHp + " HP",
                "§f- Hồi máu (Mỗi 3s): §a+" + (int) flatHeal + " §f(+§e15% ST Phép§f)",
                "§7  (Ưu tiên chủ nhân, sau đó thú thấp % máu nhất)",
                "§7- Hiệu quả giảm dần khi đứng gần nhiều Tinh Linh.",
                "§7- Khi tan biến: Hồi §a10% Max HP§7 của nó cho chủ.",
                "",
                "§d[Hiệu ứng Cộng Hưởng]",
                "§f- §a+5.0 §fTốc độ hồi phục (Support)",
                "§f- §e+5.0 §fHồi máu khi đánh (Light)"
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
            double timeLeft = (finalCd - (currentTime - lastUsed)) / 1000.0;
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", timeLeft) + "s)");
            return false;
        }

        Location spawnLoc = player.getLocation().add(player.getLocation().getDirection().multiply(1.5)).add(0, 1.0, 0);

        try {
            ActiveMob lightSpirit = MythicBukkit.inst().getMobManager().spawnMob("LightSpirit", spawnLoc);

            if (lightSpirit != null) {
                rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() - cost);
                cooldowns.put(player.getUniqueId(), currentTime);
                startCooldownNotifier(player, finalCd);

                lightSpirit.setLevel(level);
                lightSpirit.setOwnerUUID(player.getUniqueId());
                Entity bukkitEntity = lightSpirit.getEntity().getBukkitEntity();

                // Đóng dấu metadata trước khi gọi onSpawn để AI nhận diện được ngay ở tick 0
                bukkitEntity.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, player.getUniqueId().toString()));
                bukkitEntity.setMetadata("Pet_Type", new FixedMetadataValue(plugin, "LightSpirit"));
                bukkitEntity.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));

                if (bukkitEntity instanceof LivingEntity) {
                    IPetProfile profile = SummonPetManager.getProfile("LightSpirit");
                    if (profile != null) {
                        profile.onSpawn(player, (LivingEntity) bukkitEntity, level);
                    } else {
                        player.sendMessage("§c[Debug] Chưa đăng ký LightSpiritProfile vào SummonPetManager!");
                    }
                }

                if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                    ((SummonerClass) rpgPlayer.getCurrentClass())
                            .registerPet(bukkitEntity.getUniqueId(), cost, rpgPlayer, "Tinh Linh Ánh Sáng");
                }

                player.getWorld().spawnParticle(Particle.END_ROD, spawnLoc, 30, 0.4, 0.4, 0.4, 0.05);
                player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, spawnLoc, 15, 0.3, 0.3, 0.3, 0.1);
                player.getWorld().playSound(spawnLoc, Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 1.0f, 1.2f);

                player.sendMessage("§e§l[Triệu Hồi] §fTinh Linh Ánh Sáng đã bay đến bên cạnh bạn!");
                return true;
            } else {
                player.sendMessage("§c[!] Lỗi Hệ Thống: MythicMobs không tìm thấy Thú 'LightSpirit'. Vui lòng kiểm tra file LightSpirit.yml!");
            }
        } catch (Exception e) {
            player.sendMessage("§c[!] Lỗi Ngoại lệ: Quá trình tạo quái bị gián đoạn!");
            e.printStackTrace();
        }

        return false;
    }
}