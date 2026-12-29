package vn.minecraft.rPGCore.classes.impl.mage;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.MetadataValue;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.classes.impl.mage.attacks.*;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.mage.ElementalSwapSkill;
import vn.minecraft.rPGCore.skills.mage.fusion.impl.HolyBladesFusion;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class MageClass extends RPGClass {

    private static final String META_EXPOSURE_DEBUFF = "Mage_Exposure_Debuff";
    private static final String META_LIGHT_DOMAIN = "Light_Domain_Protection";
    private static final String META_ABYSS_WEAKNESS = "Abyss_Weakness_Debuff";
    private static final String META_WIND_BURST = "Wind_Burst_Speed";
    private static final String META_DOMAIN_CHANNELING = "Mage_Domain_Channeling";
    private static final String META_HOLY_BLADES = "HolyBlades_Active";

    // 3 Modifier tĩnh chống nhân bản khi khởi tạo lại MageClass
    private static final CombatManager.ICombatModifier EXPOSURE_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity target) {
            if (target == null || !target.hasMetadata(META_EXPOSURE_DEBUFF)) return 0.0;
            RPGCore core = RPGCore.getInstance();
            if (core != null) {
                target.removeMetadata(META_EXPOSURE_DEBUFF, core);
            }
            if (target.getWorld() != null) {
                target.getWorld().playSound(target.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.5f);
                target.getWorld().spawnParticle(Particle.FIREWORK, target.getLocation().add(0, 1, 0), 10, 0.2, 0.2, 0.2, 0.05);
            }
            return 0.15; // +15% DMG
        }
    };

    private static final CombatManager.ICombatModifier LIGHT_DOMAIN_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
            if (victim == null || !victim.hasMetadata(META_LIGHT_DOMAIN)) return 0.0;
            List<MetadataValue> meta = victim.getMetadata(META_LIGHT_DOMAIN);
            if (meta != null && !meta.isEmpty()) {
                long expire = meta.get(0).asLong();
                if (System.currentTimeMillis() < expire) {
                    return 0.08; // Giảm 8%
                }
                RPGCore core = RPGCore.getInstance();
                if (core != null) {
                    victim.removeMetadata(META_LIGHT_DOMAIN, core);
                }
            }
            return 0.0;
        }
    };

    private static final CombatManager.ICombatModifier ABYSS_WEAKNESS_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity target) {
            if (attacker == null || !attacker.hasMetadata(META_ABYSS_WEAKNESS)) return 0.0;
            List<MetadataValue> meta = attacker.getMetadata(META_ABYSS_WEAKNESS);
            if (meta != null && !meta.isEmpty()) {
                long expireTime = meta.get(0).asLong();
                if (System.currentTimeMillis() < expireTime) {
                    return -0.10; // Đang dính Debuff -> Giảm 10% sát thương đánh ra
                }
                RPGCore core = RPGCore.getInstance();
                if (core != null) {
                    attacker.removeMetadata(META_ABYSS_WEAKNESS, core); // Hết giờ -> Xóa rác
                }
            }
            return 0.0;
        }
    };

    private final Map<UUID, Long> nextAttackTime = new HashMap<>();
    private final Map<MageElement, IMageBasicAttack> attackStrategies = new EnumMap<>(MageElement.class);

    public MageClass(String id, String displayName, Material icon, List<String> description,
                     double maxHealth, double maxResource, ResourceType resourceType,
                     double regenRate, boolean isEnchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, isEnchanted);
        this.magicPenCap = 60.0;
        this.resourceRegenCap = 600.0;

        // Đăng ký 6 Chiến lược (Strategy) cho đòn đánh thường
        attackStrategies.put(MageElement.LIGHT, new LightAttack());
        attackStrategies.put(MageElement.FIRE, new FireAttack());
        attackStrategies.put(MageElement.WATER, new WaterAttack());
        attackStrategies.put(MageElement.WIND, new WindAttack());
        attackStrategies.put(MageElement.NATURE, new NatureAttack());
        attackStrategies.put(MageElement.DARK, new DarkAttack());

        registerModifierIfAbsent(EXPOSURE_MODIFIER);
        registerModifierIfAbsent(LIGHT_DOMAIN_MODIFIER);
        registerModifierIfAbsent(ABYSS_WEAKNESS_MODIFIER);
    }

    private static void registerModifierIfAbsent(CombatManager.ICombatModifier modifier) {
        if (!CombatManager.combatModifiers.contains(modifier)) {
            CombatManager.registerCombatModifier(modifier);
        }
    }

    private void pruneExpiredMapEntries(Map<UUID, Long> map, long expireBefore) {
        if (map.size() <= 64) return;
        map.entrySet().removeIf(entry -> {
            UUID id = entry.getKey();
            Long ts = entry.getValue();
            if (id == null || ts == null || ts < expireBefore) return true;
            Player p = Bukkit.getPlayer(id);
            return p == null || !p.isOnline();
        });
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (rpgPlayer == null || stats == null) return;

        double currentMagicPen = stats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0);
        if (!Double.isFinite(currentMagicPen)) currentMagicPen = 0.0;
        stats.put("Tỉ lệ xuyên kháng phép", currentMagicPen + 25.0);

        // Đọc nội tại "Dòng Chảy Ma Lực"
        if (rpgPlayer.getSkillData() != null) {
            int manaFlowLevel = rpgPlayer.getSkillData().getSkillLevel("mage_mana_flow");
            if (manaFlowLevel > 0) {
                double bonusMana = manaFlowLevel * 10.0; // 10 Mana/Cấp
                double bonusRegen = manaFlowLevel * 10.0; // 10% Regen/Cấp

                stats.put("Năng lượng tối đa", stats.getOrDefault("Năng lượng tối đa", 0.0) + bonusMana);
                stats.put("Hồi Năng lượng", stats.getOrDefault("Hồi Năng lượng", 0.0) + bonusRegen);
            }
        }

        // Cộng tỉ lệ tốc độ từ kỹ năng Gió
        Player player = rpgPlayer.getBukkitPlayer();
        if (player != null && player.hasMetadata(META_WIND_BURST)) {
            List<MetadataValue> meta = player.getMetadata(META_WIND_BURST);
            if (meta != null && !meta.isEmpty()) {
                double extraSpeed = meta.get(0).asDouble();
                if (Double.isFinite(extraSpeed)) {
                    stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + extraSpeed);
                }
            }
        }

        super.applyPassiveBonusStats(rpgPlayer, stats);
    }

    @Override
    public boolean performMeleeAttack(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, ItemStack weapon) {
        if (attacker == null) return false;
        attacker.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§c✖ Pháp Sư không thể đánh cận chiến!"));
        return false;
    }

    @Override
    public void applyPetDynamicStats(Player owner, RPGPlayer rpgOwner, org.bukkit.entity.Entity pet, Map<String, Double> petStats) {
        if (rpgOwner == null || petStats == null || rpgOwner.getTotalStatsMap() == null) return;
        double ownerMagicPen = rpgOwner.getTotalStatsMap().getOrDefault("Tỉ lệ xuyên kháng phép", 0.0);
        if (!Double.isFinite(ownerMagicPen)) return;
        petStats.put("ArmorPen", petStats.getOrDefault("ArmorPen", 0.0) + (ownerMagicPen * 0.3));
    }

    @Override
    public boolean onSwapItem(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || rpgPlayer == null || core == null || core.getSkillManager() == null) {
            return false;
        }
        vn.minecraft.rPGCore.skills.ISkill swapSkill = core.getSkillManager().getSkill("mage_elemental_swap");
        if (swapSkill != null) {
            return swapSkill.execute(player, rpgPlayer, 1);
        }
        return false;
    }

    // ==========================================
    // SIÊU HÀM: ĐÒN ĐÁNH THƯỜNG (ÁP DỤNG STRATEGY PATTERN)
    // ==========================================
    @Override
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null) return false;
        if (player.hasMetadata(META_DOMAIN_CHANNELING)) {
            return false; // Chặn gọi Strategy khi đang vận Thánh Vực/Lĩnh Vực
        }

        long currentTime = System.currentTimeMillis();
        pruneExpiredMapEntries(nextAttackTime, currentTime - 10_000L);
        long allowedTime = nextAttackTime.getOrDefault(player.getUniqueId(), 0L);
        if (currentTime < allowedTime) return false;

        Map<String, Double> stats = rpgPlayer.getTotalStatsMap();
        double rawAtkSpeedBonus = (stats != null) ? stats.getOrDefault("Tốc độ đánh", 0.0) : 0.0;
        if (!Double.isFinite(rawAtkSpeedBonus)) rawAtkSpeedBonus = 0.0;
        // Guard tốc đánh âm/NaN chống chia 0 hoặc cooldown bất thường
        double clampedAtkSpeedBonus = Math.max(-75.0, Math.min(100.0, rawAtkSpeedBonus));
        double speedMultiplier = Math.max(0.25, 1.0 + (clampedAtkSpeedBonus / 100.0));
        long attackCooldown = Math.round(1000.0 / speedMultiplier);
        attackCooldown = Math.max(300L, Math.min(4000L, attackCooldown));
        nextAttackTime.put(player.getUniqueId(), currentTime + attackCooldown);

        MageElement element = ElementalSwapSkill.getActiveElement(player);

        // [HOOK ÁNH SÁNG]: Khai hỏa Thánh Kiếm bằng Metadata
        if (player.hasMetadata(META_HOLY_BLADES)) {
            HolyBladesFusion.tryFireBlade(player, rpgPlayer);
            return false;
        }

        // Gọi Strategy tương ứng để xử lý
        IMageBasicAttack attackStrategy = attackStrategies.get(element);
        if (attackStrategy != null) {
            attackStrategy.cast(player, rpgPlayer, weapon);
        }

        return false; // Trả về false để chặn RPGClass trừ độ bền Vanilla
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        if (player == null) return;
        nextAttackTime.remove(player.getUniqueId());
        RPGCore core = RPGCore.getInstance();
        if (core != null) {
            player.removeMetadata(META_DOMAIN_CHANNELING, core);
            player.removeMetadata(META_WIND_BURST, core);
        }
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        onPlayerDeath(player, rpgPlayer);
    }

    @Override
    public void onDisable() {
        nextAttackTime.clear();
    }
}