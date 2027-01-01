package vn.minecraft.rPGCore.listeners;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.brewing.PotionData;
import vn.minecraft.rPGCore.managers.AlchemistBuffManager;
import vn.minecraft.rPGCore.managers.BrewingManager;
import vn.minecraft.rPGCore.managers.ToxicityManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class PotionListener implements Listener {

    private static final Map<String, String> LEGACY_EFFECT_KEYS = Map.of(
            "slow", "slowness",
            "fast_digging", "haste",
            "slow_digging", "mining_fatigue",
            "increase_damage", "strength",
            "heal", "instant_health",
            "harm", "instant_damage",
            "jump", "jump_boost",
            "confusion", "nausea",
            "damage_resistance", "resistance"
    );

    private final BrewingManager brewingManager;
    private final ToxicityManager toxManager;
    private final AlchemistBuffManager buffManager;
    private final NamespacedKey UUID_KEY;
    private final NamespacedKey RUINED_KEY;

    public PotionListener(JavaPlugin plugin, BrewingManager brewingManager) {
        this.brewingManager = brewingManager;
        this.toxManager = ((RPGCore) plugin).getToxicityManager();
        this.buffManager = ((RPGCore) plugin).getAlchemistBuffManager();
        this.UUID_KEY = new NamespacedKey(plugin, "potion_uuid");
        this.RUINED_KEY = new NamespacedKey(plugin, "potion_ruined");
    }

    @EventHandler
    public void onPotionDrink(PlayerItemConsumeEvent event) {
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.POTION || !item.hasItemMeta()) return;

        ItemMeta meta = item.getItemMeta();
        if (!meta.getPersistentDataContainer().has(UUID_KEY, PersistentDataType.STRING)) return;

        Player player = event.getPlayer();
        UUID playerUuid = player.getUniqueId();

        // Thuốc hỏng không chạm DB; vỏ bình sứ (nếu có) đã được BrewingManager hoàn trả ngay lúc nấu
        if (meta.getPersistentDataContainer().getOrDefault(RUINED_KEY, PersistentDataType.INTEGER, 0) == 1) {
            event.setReplacement(new ItemStack(Material.GLASS_BOTTLE));
            player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 1));
            player.sendMessage("§cỌe... Mùi vị kinh tởm quá!");
            return;
        }

        // Kiểm tra RPGPlayer TRƯỚC khi tiêu thụ atomic khỏi MongoDB
        RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(playerUuid);
        if (rpgPlayer == null) {
            event.setCancelled(true);
            player.sendMessage("§cKhông thể sử dụng lúc này: dữ liệu nhân vật chưa sẵn sàng!");
            return;
        }

        String potionUuid = meta.getPersistentDataContainer().get(UUID_KEY, PersistentDataType.STRING);
        PotionData data = brewingManager.consumePotionAtomic(potionUuid);
        if (data == null) {
            player.sendMessage("§cBình thuốc này đã hết hạn, bị lỗi hoặc đã được sử dụng!");
            event.setCancelled(true);
            consumeHandItem(player, event.getHand());
            return;
        }

        if (data.specialEffects == null) data.specialEffects = new ArrayList<>();
        if (data.flavorTags == null) data.flavorTags = new ArrayList<>();
        if (data.potionEffects == null) data.potionEffects = new ArrayList<>();
        if (data.customStats == null) data.customStats = new HashMap<>();

        boolean isThermalFlask = data.specialEffects.contains("THERMAL_FLASK");
        ItemStack replacement = new ItemStack(Material.GLASS_BOTTLE);
        if (isThermalFlask) {
            ItemStack thermalFlask = RPGCore.getInstance().getItemManager().buildItem("alch_thermal_flask_water_empty", 1);
            if (thermalFlask != null) {
                replacement = thermalFlask;
            }
        }

        event.setReplacement(replacement);

        if (data.isRuined) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 1));
            player.sendMessage("§cỌe... Đau bụng quá!");
            return;
        }

        boolean isCleanse = data.specialEffects.contains("CLEANSE") || data.specialEffects.contains("THANH_TẨY");
        double effectMultiplier = isCleanse ? 1.0 : toxManager.getEffectivePotionMultiplier(playerUuid);

        if (!isCleanse) {
            if (effectMultiplier <= 0.0) {
                player.sendMessage("§4§l[SỐC THUỐC] §cĐộc tính quá cao! Cơ thể không thể hấp thụ buff thuốc (0% hiệu quả).");
            } else if (effectMultiplier < 1.0) {
                int pct = (int) Math.round(effectMultiplier * 100.0);
                player.sendMessage("§e[Quá Tải Độc] §fHiệu lực dược phẩm bị giảm còn §c" + pct + "%§f!");
            }

            toxManager.addToxicity(playerUuid, data.toxicityPoints, isThermalFlask);

            if (data.isManaPotion) {
                toxManager.addManaSickness(playerUuid);
                player.sendMessage("§5Hấp thụ Ma lực nhân tạo gây ức chế mạch phép thuật! Sát thương phép bị giảm.");
            }
        }

        // 1. Hình phạt Huyết Tế (chặn nếu là thuốc hỏng)
        if (data.flavorTags.contains("§4[Huyết Tế]")) {
            double ripHp = player.getHealth() * 0.9;
            if (ripHp > 0.0) {
                vn.minecraft.rPGCore.managers.StatusEffectManager.applyTrueDamage(player, ripHp);
                vn.minecraft.rPGCore.managers.StatusEffectManager.applyAntiHeal(player, 300);
            }
        }

        // 2. Truyền dược lực cho bản thân
        applyDose(player, data, effectMultiplier, isCleanse);
        if (isCleanse) {
            player.sendMessage("§b[+] Thánh Thủy đã thanh tẩy sạch trạng thái xấu và độc tính!");
        } else if (effectMultiplier > 0.0) {
            player.sendMessage("§a[+] Đã hấp thụ Dược lực thành công.");
        }

        // 3. Truyền dược lực cho đồng minh (loại trừ bản thân/người chết, dùng hệ số độc riêng của từng người)
        if (data.flavorTags.contains("§a[Lan Tỏa Đồng Minh]")) {
            double radius = 5.0;
            for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
                if (entity instanceof Player ally
                        && !ally.getUniqueId().equals(playerUuid)
                        && ally.isOnline()
                        && !ally.isDead()) {
                    if (!vn.minecraft.rPGCore.managers.CombatManager.canTarget(player, ally)) {
                        double allyMult = isCleanse ? 1.0 : toxManager.getEffectivePotionMultiplier(ally.getUniqueId());
                        applyDose(ally, data, allyMult, isCleanse);
                        ally.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, ally.getLocation().add(0, 1, 0), 15, 0.5, 0.5, 0.5, 0);
                        ally.sendMessage("§a§l[!] §fBạn nhận được dược tính chia sẻ từ §e" + player.getName());
                    }
                }
            }
        }
    }

    private void applyDose(Player target, PotionData data, double effectMultiplier, boolean isCleanse) {
        UUID targetUuid = target.getUniqueId();
        RPGPlayer rpgTarget = RPGCore.getInstance().getPlayerManager().getRPGPlayer(targetUuid);
        if (rpgTarget == null) return;

        // CLEANSE luôn được phép chạy kể cả khi độc tính >= 100
        if (isCleanse) {
            vn.minecraft.rPGCore.managers.StatusEffectManager.cleanseNegativeEffects(target);
            toxManager.clearToxicity(targetUuid);
        }

        if (effectMultiplier <= 0.0) {
            return;
        }

        // Hồi máu tức thì
        Double rawHeal = data.customStats.get("Hồi máu tức thì (%)");
        if (rawHeal != null && Double.isFinite(rawHeal) && rawHeal > 0.0) {
            double healPercent = (rawHeal * effectMultiplier) / 100.0;
            rpgTarget.heal(rpgTarget.getTotalMaxHealth() * healPercent);
            target.getWorld().spawnParticle(Particle.HEART, target.getLocation().add(0, 2, 0), 5);
        }

        // Hồi mana tức thì
        Double rawMana = data.customStats.get("Hồi năng lượng tức thì (%)");
        if (rawMana != null && Double.isFinite(rawMana) && rawMana > 0.0) {
            double manaPercent = (rawMana * effectMultiplier) / 100.0;
            double manaAmount = rpgTarget.getUsableMaxResource() * manaPercent;
            rpgTarget.setCurrentResource(rpgTarget.getCurrentResource() + manaAmount);
            target.playSound(target.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1f, 1f);
        }

        // Buff chỉ số theo thời gian
        for (Map.Entry<String, Double> entry : data.customStats.entrySet()) {
            String statKey = entry.getKey();
            Double rawVal = entry.getValue();
            if (statKey.contains("tức thì") || rawVal == null || !Double.isFinite(rawVal)) continue;
            double finalVal = rawVal * effectMultiplier;
            buffManager.applyBuff(targetUuid, statKey, finalVal, data.durationMinutes);
        }

        // Áp dụng PotionEffect (chuẩn 1.21.11 + giới hạn thời lượng/bậc an toàn với RPG_OVERRIDE)
        int baseTicks = Math.max(20, data.durationMinutes * 60 * 20);
        for (String eff : data.potionEffects) {
            if (eff == null || eff.isBlank()) continue;
            String[] parts = eff.split(":");
            PotionEffectType type = resolvePotionEffectType(parts[0]);
            if (type == null) continue;

            int amplifier = 0;
            if (parts.length > 1) {
                try {
                    amplifier = Math.max(0, Integer.parseInt(parts[1].trim()) - 1);
                } catch (NumberFormatException ignored) {
                    continue;
                }
            }

            int durationTicks;
            if (type.equals(PotionEffectType.INSTANT_HEALTH) || type.equals(PotionEffectType.INSTANT_DAMAGE)) {
                durationTicks = 1;
                amplifier = Math.min(amplifier, 2);
            } else if (type.equals(PotionEffectType.POISON)
                    || type.equals(PotionEffectType.WITHER)
                    || type.equals(PotionEffectType.INFESTED)) {
                durationTicks = Math.min(baseTicks, 20 * 15);
                amplifier = Math.min(amplifier, 1);
            } else if (type.equals(PotionEffectType.BLINDNESS)
                    || type.equals(PotionEffectType.DARKNESS)
                    || type.equals(PotionEffectType.NAUSEA)) {
                durationTicks = Math.min(baseTicks, 20 * 10);
                amplifier = 0;
            } else {
                durationTicks = Math.max(20, (int) Math.round(baseTicks * effectMultiplier));
                amplifier = Math.min(amplifier, 2);
            }

            target.addPotionEffect(new PotionEffect(type, durationTicks, amplifier, false, false, true));
        }

        // Special Effects (TODO Đợt 4: bổ sung EXECUTE_POISON / RESURRECTION và chuyển Alchemist_Immortal khỏi FixedMetadataValue)
        for (String spec : data.specialEffects) {
            if ("BẤT_TỬ".equals(spec) || "IMMORTAL".equals(spec)) {
                target.setMetadata("Alchemist_Immortal", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis() + 10_000L));
            }
        }
    }

    private void consumeHandItem(Player player, EquipmentSlot hand) {
        EquipmentSlot targetHand = hand != null ? hand : EquipmentSlot.HAND;
        ItemStack realItem = player.getInventory().getItem(targetHand);
        if (realItem == null || realItem.getType() == Material.AIR) return;
        if (realItem.getAmount() > 1) {
            realItem.setAmount(realItem.getAmount() - 1);
            player.getInventory().setItem(targetHand, realItem);
        } else {
            player.getInventory().setItem(targetHand, null);
        }
    }

    private static PotionEffectType resolvePotionEffectType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        normalized = LEGACY_EFFECT_KEYS.getOrDefault(normalized, normalized);
        NamespacedKey key = NamespacedKey.fromString(normalized);
        if (key == null) return null;
        return Registry.EFFECT.get(key);
    }
}