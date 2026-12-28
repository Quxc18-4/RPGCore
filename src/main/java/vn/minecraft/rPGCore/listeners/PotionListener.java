package vn.minecraft.rPGCore.listeners;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemConsumeEvent;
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

        // ==========================================
        // [FIX]: ĐỌC THUỐC HỎNG TỪ NBT (KHÔNG CẦN CHẠM TỚI DATABASE)
        // ==========================================
        if (meta.getPersistentDataContainer().getOrDefault(RUINED_KEY, PersistentDataType.INTEGER, 0) == 1) {
            event.setReplacement(new ItemStack(Material.GLASS_BOTTLE));
            player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 1));
            player.sendMessage("§cỌe... Mùi vị kinh tởm quá!");
            return;
        }

        String potionUuid = meta.getPersistentDataContainer().get(UUID_KEY, PersistentDataType.STRING);

        PotionData data = brewingManager.loadPotionFromDB(potionUuid);
        if (data == null) {
            player.sendMessage("§cBình thuốc này đã hết hạn hoặc bị lỗi!");
            event.setCancelled(true);
            item.setAmount(item.getAmount() - 1);
            return;
        }

        // Xác định vỏ chai hoàn trả (chưa gắn vào event cho đến khi qua kiểm tra rpgPlayer)
        ItemStack replacement = new ItemStack(Material.GLASS_BOTTLE);
        if (data.specialEffects.contains("THERMAL_FLASK")) {
            ItemStack thermalFlask = RPGCore.getInstance().getItemManager().buildItem("alch_thermal_flask_water_empty", 1);
            if (thermalFlask != null) {
                replacement = thermalFlask;
            }
        }

        if (data.isRuined) {
            event.setReplacement(replacement);
            player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 200, 1));
            player.sendMessage("§cỌe... Đau bụng quá!");
            brewingManager.deletePotionFromDB(potionUuid);
            return;
        }

        // ==========================================
        // [FIX]: CHECK NULL RPGPLAYER TRƯỚC KHI CỘNG ĐỘC, HUYẾT TẾ HOẶC XÓA THUỐC
        // ==========================================
        RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(playerUuid);
        if (rpgPlayer == null) {
            event.setCancelled(true);
            player.sendMessage("§cKhông thể sử dụng lúc này: dữ liệu nhân vật chưa sẵn sàng!");
            return;
        }

        event.setReplacement(replacement);

        double effectMultiplier = 1.0;

        // Chỉ phạt nếu Sốc Thuốc
        if (toxManager.isOverdosed(playerUuid)) {
            effectMultiplier *= 0.5;
            player.sendMessage("§cCơ thể bạn đang bị Sốc Thuốc do uống quá nhiều! (Giảm 50% hiệu quả)");
        }

        toxManager.addToxicity(playerUuid, data.toxicityPoints);

        if (data.isManaPotion) {
            toxManager.addManaSickness(playerUuid);
            player.sendMessage("§5Hấp thụ Ma lực nhân tạo gây ức chế mạch phép thuật! Sát thương phép bị giảm.");
        }

        // ==========================================
        // 1. ÁP DỤNG HÌNH PHẠT HUYẾT TẾ NẾU CÓ TAG
        // ==========================================
        if (data.flavorTags.contains("§4[Huyết Tế]")) {
            double ripHp = player.getHealth() * 0.9;
            vn.minecraft.rPGCore.managers.StatusEffectManager.applyTrueDamage(player, ripHp);
            vn.minecraft.rPGCore.managers.StatusEffectManager.applyAntiHeal(player, 300);
        }

        // ==========================================
        // 2. TRUYỀN DƯỢC LỰC CHO BẢN THÂN
        // ==========================================
        applyDose(player, data, effectMultiplier);
        player.sendMessage("§a[+] Đã hấp thụ Dược lực thành công.");

        // ==========================================
        // 3. TRUYỀN DƯỢC LỰC CHO ĐỒNG MINH (LAN TỎA)
        // ==========================================
        if (data.flavorTags.contains("§a[Lan Tỏa Đồng Minh]")) {
            double radius = 5.0;
            for (org.bukkit.entity.Entity entity : player.getNearbyEntities(radius, radius, radius)) {
                if (entity instanceof Player) {
                    Player ally = (Player) entity;

                    if (!vn.minecraft.rPGCore.managers.CombatManager.canTarget(player, ally)) {
                        applyDose(ally, data, effectMultiplier);
                        ally.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, ally.getLocation().add(0, 1, 0), 15, 0.5, 0.5, 0.5, 0);
                        ally.sendMessage("§a§l[!] §fBạn nhận được dược tính chia sẻ từ §e" + player.getName());
                    }
                }
            }
        }

        brewingManager.deletePotionFromDB(potionUuid);
    }

    // ==========================================
    // HÀM HELPER: ÁP DỤNG CHỈ SỐ LÊN MỘT THỰC THỂ
    // ==========================================
    private void applyDose(Player target, PotionData data, double effectMultiplier) {
        UUID targetUuid = target.getUniqueId();
        RPGPlayer rpgTarget = RPGCore.getInstance().getPlayerManager().getRPGPlayer(targetUuid);
        if (rpgTarget == null) return;

        // Xử lý Máu tức thì
        if (data.customStats.containsKey("Hồi máu tức thì (%)")) {
            double healPercent = (data.customStats.get("Hồi máu tức thì (%)") * effectMultiplier) / 100.0;
            rpgTarget.heal(rpgTarget.getTotalMaxHealth() * healPercent);
            target.getWorld().spawnParticle(Particle.HEART, target.getLocation().add(0, 2, 0), 5);
        }

        // Xử lý Mana tức thì
        if (data.customStats.containsKey("Hồi năng lượng tức thì (%)")) {
            double manaPercent = (data.customStats.get("Hồi năng lượng tức thì (%)") * effectMultiplier) / 100.0;
            double manaAmount = rpgTarget.getUsableMaxResource() * manaPercent;
            rpgTarget.setCurrentResource(rpgTarget.getCurrentResource() + manaAmount);
            target.playSound(target.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1f, 1f);
        }

        // Buff chỉ số qua thời gian
        for (String statKey : data.customStats.keySet()) {
            if (statKey.contains("tức thì")) continue;
            double finalVal = data.customStats.get(statKey) * effectMultiplier;
            buffManager.applyBuff(targetUuid, statKey, finalVal, data.durationMinutes);
        }

        // Áp dụng Potion Vanilla (Registry.EFFECT thay cho API getByName lỗi thời)
        int durationTicks = data.durationMinutes * 60 * 20;
        for (String eff : data.potionEffects) {
            if (eff == null || eff.isEmpty()) continue;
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
            target.addPotionEffect(new PotionEffect(type, durationTicks, amplifier, false, false, true));
        }

        // Xử lý Special Effects (Đồng bộ tag BẤT_TỬ và IMMORTAL)
        for (String spec : data.specialEffects) {
            if (spec.equals("BẤT_TỬ") || spec.equals("IMMORTAL")) {
                target.setMetadata("Alchemist_Immortal", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis() + 10000L));
            } else if (spec.equals("THANH_TẨY") || spec.equals("CLEANSE")) {
                vn.minecraft.rPGCore.managers.StatusEffectManager.cleanseNegativeEffects(target);
            }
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