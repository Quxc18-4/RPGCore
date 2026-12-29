package vn.minecraft.rPGCore.classes.impl;

import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;

import java.util.List;
import java.util.Map;

public class ReaperClass extends RPGClass {

    // Từ khóa Metadata để kết nối với hệ thống Core của Server
    public static final String META_REAPER_FAST_POOL = "REAPER_FAST_POOL";
    public static final String META_REAPER_SHIELD = "REAPER_OVERHEAL_SHIELD";

    private static final String META_BLOODLUST_END = "Reaper_Bloodlust_End";
    private static final String META_BLOOD_DEMON_LEVEL = "Reaper_BloodDemon_Level";
    private static final String META_BS_ON_HIT = "Reaper_BS_OnHit";
    private static final String META_WEAPON_ENHANCEMENT = "Active_Weapon_Enhancement";

    // Modifier tĩnh chống nhân bản khi khởi tạo lại ReaperClass
    private static final CombatManager.ICombatModifier REAPER_OUTGOING_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity target) {
            if (attacker == null) return 0.0;
            double bonus = 0.0;

            // Buff nội tại cũ
            if (isBloodlustActive(attacker)) {
                bonus += 0.05;
            }

            // [CƠ CHẾ HUYẾT QUỶ]: Đọc trực tiếp mức Buff Kỹ năng (20% / 32.5% / 45%) từ BloodDemonSkill
            if (attacker.hasMetadata(META_BLOOD_DEMON_LEVEL)) {
                List<MetadataValue> meta = attacker.getMetadata(META_BLOOD_DEMON_LEVEL);
                if (meta != null && !meta.isEmpty()) {
                    int demonLvl = meta.get(0).asInt();
                    double skillBuff = vn.minecraft.rPGCore.skills.reaper.BloodDemonSkill.getSkillBuff(demonLvl);
                    if (Double.isFinite(skillBuff)) {
                        bonus += skillBuff;
                    }
                }
            }

            return bonus;
        }
    };

    public ReaperClass(String id, String displayName, Material icon, List<String> description,
                       double maxHealth, double maxResource, ResourceType resourceType,
                       double regenRate, boolean isEnchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, isEnchanted);
        // [CẬP NHẬT 1]: Mở khóa Cap Tỉ lệ Hồi phục riêng cho Reaper
        this.hpRegenCap = 600.0;
        if (!CombatManager.combatModifiers.contains(REAPER_OUTGOING_MODIFIER)) {
            CombatManager.registerCombatModifier(REAPER_OUTGOING_MODIFIER);
        }
    }

    private static boolean isBloodlustActive(LivingEntity entity) {
        if (entity == null || !entity.hasMetadata(META_BLOODLUST_END)) return false;
        List<MetadataValue> meta = entity.getMetadata(META_BLOODLUST_END);
        if (meta == null || meta.isEmpty()) return false;
        Object val = meta.get(0).value();
        if (val instanceof Number num) {
            long raw = num.longValue();
            // Nếu lưu hạn dạng epoch ms (> năm 2001) thì kiểm chứng hạn và tự dọn metadata hết hạn
            if (raw > 1_000_000_000_000L && System.currentTimeMillis() > raw) {
                RPGCore core = RPGCore.getInstance();
                if (core != null) {
                    entity.removeMetadata(META_BLOODLUST_END, core);
                }
                return false;
            }
        }
        return true;
    }

    // ==========================================
    // 1. CHỈ SỐ TĨNH (PASSIVE STATS) & CỜ HỆ THỐNG
    // ==========================================
    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (rpgPlayer == null || stats == null) return;

        // [CẬP NHẬT 2]: Khởi đầu 25% Hồi phục thay vì 20%
        double currentRegen = stats.getOrDefault("Tỉ lệ hồi phục", 0.0);
        if (!Double.isFinite(currentRegen)) currentRegen = 0.0;
        stats.put("Tỉ lệ hồi phục", currentRegen + 25.0);

        // [NỘI TẠI MỚI]: HUYẾT MẠCH TRƯỜNG SINH (+4% Tỉ lệ hồi phục mỗi cấp, tối đa 40%)
        int bloodVitalityLevel = (rpgPlayer.getSkillData() != null)
                ? rpgPlayer.getSkillData().getSkillLevel("reaper_blood_vitality")
                : 0;
        if (bloodVitalityLevel > 0) {
            double passiveRegen = bloodVitalityLevel * 4.0;
            stats.put("Tỉ lệ hồi phục", stats.getOrDefault("Tỉ lệ hồi phục", 0.0) + passiveRegen);
        }

        // Hiển thị % Máu Tối Đa lên UI cho người chơi xem (Đồng bộ với Global)
        double actualHpBonusPercent = getGlobalMaxHpMultiplier(rpgPlayer) * 100.0;
        double currentHpPercent = stats.getOrDefault("% Máu Tối Đa", 0.0);
        if (!Double.isFinite(currentHpPercent)) currentHpPercent = 0.0;
        stats.put("% Máu Tối Đa", currentHpPercent + actualHpBonusPercent);

        RPGCore core = RPGCore.getInstance();
        Player player = rpgPlayer.getBukkitPlayer();
        if (core != null && player != null && player.isOnline()) {
            if (!player.hasMetadata(META_REAPER_FAST_POOL)) {
                player.setMetadata(META_REAPER_FAST_POOL, new FixedMetadataValue(core, true));
            }
            if (!player.hasMetadata(META_REAPER_SHIELD)) {
                player.setMetadata(META_REAPER_SHIELD, new FixedMetadataValue(core, true));
            }
        }
        super.applyPassiveBonusStats(rpgPlayer, stats);
    }

    // ==========================================
    // 2. THAO TÁC VŨ KHÍ & ĐÁNH THƯỜNG
    // ==========================================
    @Override
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        RPGCore core = RPGCore.getInstance();
        if (player != null && core != null
                && player.hasMetadata(vn.minecraft.rPGCore.skills.reaper.BloodSiphonSkill.META_UNSTABLE_ORBS)) {
            vn.minecraft.rPGCore.skills.reaper.BloodSiphonSkill.triggerUnstableOrbAttack(core, player);
        }
        // Trả về super (false) để bắn Huyết Cầu Bất Ổn không bị trừ độ bền cuốc.
        return super.onLeftClick(player, rpgPlayer, weapon);
    }

    @Override
    public boolean performMeleeAttack(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, ItemStack weapon) {
        if (attacker == null || rpgAttacker == null) return false;
        RPGCore core = RPGCore.getInstance();
        if (core == null) return false;

        // Phóng 1 Huyết Cầu Bất Ổn ngay khi chém trúng quái (kể cả khi đang có BloodStrike)
        if (attacker.hasMetadata(vn.minecraft.rPGCore.skills.reaper.BloodSiphonSkill.META_UNSTABLE_ORBS)) {
            vn.minecraft.rPGCore.skills.reaper.BloodSiphonSkill.triggerUnstableOrbAttack(core, attacker, target);
        }

        // [SỬA LỖI 1 DMG]: Hứng đòn đánh Kỹ năng ngay từ bước khởi đầu (Before Combat)
        if (attacker.hasMetadata(META_BS_ON_HIT)) {
            List<MetadataValue> bsMeta = attacker.getMetadata(META_BS_ON_HIT);
            if (bsMeta != null && !bsMeta.isEmpty()) {
                int stageBuff = bsMeta.get(0).asInt();
                int skillLevel = (rpgAttacker.getSkillData() != null)
                        ? rpgAttacker.getSkillData().getSkillLevel("reaper_blood_strike")
                        : 0;

                // Xóa Buff lập tức
                attacker.removeMetadata(META_BS_ON_HIT, core);
                attacker.removeMetadata(META_WEAPON_ENHANCEMENT, core);

                // Chạy sát thương Kỹ năng
                if (core.getSkillManager() != null) {
                    ISkill bsSkill = core.getSkillManager().getSkill("reaper_blood_strike");
                    if (bsSkill instanceof vn.minecraft.rPGCore.skills.reaper.BloodStrikeSkill bloodStrike) {
                        bloodStrike.processOnHit(attacker, rpgAttacker, target, skillLevel, stageBuff);
                    }
                }

                // TRẢ VỀ FALSE ĐỂ HỦY BỎ HOÀN TOÀN ĐÒN ĐÁNH TAY VANILLA (CHỐNG LỖI +1 DMG)
                return false;
            }
        }

        // Nếu không có Buff, chém tay bình thường
        return super.performMeleeAttack(attacker, rpgAttacker, target, weapon);
    }

    @Override
    public double onMeleeHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, double rawDamage) {
        // Gọi hàm cha: Đã tự động lặp qua ICombatModifier và cộng sẵn 20%->45% từ Huyết Quỷ ở trên
        double finalMultiplier = super.onMeleeHit(attacker, rpgAttacker, target, rawDamage);
        if (attacker == null) return finalMultiplier;

        // [BÙ TRỪ HUYẾT QUỶ]: Bơm nốt phần sát thương chênh lệch cho Đánh tay (tổng 50% / 70% / 90%)
        if (attacker.hasMetadata(META_BLOOD_DEMON_LEVEL)) {
            List<MetadataValue> meta = attacker.getMetadata(META_BLOOD_DEMON_LEVEL);
            if (meta != null && !meta.isEmpty()) {
                int demonLvl = meta.get(0).asInt();

                double targetMeleeBuff = vn.minecraft.rPGCore.skills.reaper.BloodDemonSkill.getMeleeBuff(demonLvl);
                double alreadyAppliedBuff = vn.minecraft.rPGCore.skills.reaper.BloodDemonSkill.getSkillBuff(demonLvl);
                double extraMeleeNeeded = targetMeleeBuff - alreadyAppliedBuff;

                if (Double.isFinite(extraMeleeNeeded)) {
                    finalMultiplier += extraMeleeNeeded;
                }

                // Âm thanh chém đặc trưng của trạng thái quỷ
                if (target != null && attacker.getWorld() != null) {
                    attacker.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.7f, 0.8f);
                }
            }
        }

        return finalMultiplier;
    }

    @Override
    public void onAttackLanded(Player attacker, LivingEntity target) {
        super.onAttackLanded(attacker, target);
        // Đã chuyển sang performMeleeAttack + onLeftClick để không bị gọi trùng
    }

    // ==========================================
    // 3. SỰ KIỆN CHỊU ĐÒN & TƯƠNG TÁC PHÍM
    // ==========================================
    @Override
    public double onTakeDamage(Player victim, RPGPlayer rpgVictim, LivingEntity attacker, double incomingDamage) {
        double finalDamage = super.onTakeDamage(victim, rpgVictim, attacker, incomingDamage);
        if (victim != null && vn.minecraft.rPGCore.skills.reaper.CrimsonOathSkill.isImmortal(victim)) {
            return vn.minecraft.rPGCore.skills.reaper.CrimsonOathSkill.clampIncomingDamage(victim, finalDamage);
        }
        return finalDamage;
    }

    @Override
    public boolean onSwapItem(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        return super.onSwapItem(player, rpgPlayer, weapon);
    }

    // ==========================================
    // 4. ĐIỀU CHỈNH CHỈ SỐ ĐỘNG TRONG COMBAT
    // ==========================================
    @Override
    public double getDynamicLifeSteal(Player attacker, RPGPlayer rpgPlayer) {
        double extraLs = super.getDynamicLifeSteal(attacker, rpgPlayer);
        if (attacker == null) return extraLs;
        if (isBloodlustActive(attacker)) {
            extraLs += 20.0;
        }
        if (vn.minecraft.rPGCore.skills.reaper.CrimsonOathSkill.isLifestealBoostActive(attacker)) {
            extraLs += 50.0; // Cộng thẳng +50% Tỉ lệ hút máu trong 5s đáp đất (0% -> 50%, 20% -> 70%)
        }
        return extraLs;
    }

    @Override
    public void applyDynamicCombatStats(Player attacker, LivingEntity target, Map<String, Double> combatStats) {
        super.applyDynamicCombatStats(attacker, target, combatStats);
    }

    @Override
    public double getGlobalMaxHpMultiplier(RPGPlayer rpgPlayer) {
        if (rpgPlayer == null) return 0.10;
        double vitRegen = (rpgPlayer.getAttributeData() != null)
                ? rpgPlayer.getAttributeData().getAttribute("VIT") * 0.1
                : 0.0;
        double gearRegen = (rpgPlayer.getStats() != null) ? rpgPlayer.getStats().regenRate : 0.0;
        if (!Double.isFinite(vitRegen)) vitRegen = 0.0;
        if (!Double.isFinite(gearRegen)) gearRegen = 0.0;

        int bloodVitalityLevel = (rpgPlayer.getSkillData() != null)
                ? rpgPlayer.getSkillData().getSkillLevel("reaper_blood_vitality")
                : 0;
        double passiveRegen = bloodVitalityLevel * 4.0;

        // [CẬP NHẬT 3]: Base là 25.0 + Nội tại Huyết Mạch Trường Sinh
        double rawRegen = vitRegen + gearRegen + 25.0 + passiveRegen;
        if (!Double.isFinite(rawRegen)) rawRegen = 25.0;

        double dynamicBonus = 0.0;
        if (rawRegen > 200.0) {
            // [CẬP NHẬT 4]: Sử dụng đúng hpRegenCap để chặn trần phần dư
            double excessRegen = Math.min(rawRegen, this.hpRegenCap) - 200.0;
            dynamicBonus = Math.floor(excessRegen / 10.0) / 100.0;
            dynamicBonus = Math.min(dynamicBonus, 0.40);
        }
        return 0.10 + dynamicBonus;
    }

    // ==========================================
    // NỘI TẠI 4: DYNAMIC REGEN (Máu càng thấp hồi càng nhanh)
    // ==========================================
    @Override
    public double getDynamicHpRegenRate(Player player, RPGPlayer rpgPlayer) {
        if (player == null || rpgPlayer == null) return 0.0;
        double maxHp = rpgPlayer.getTotalMaxHealth();
        double currentHp = player.getHealth();

        if (!Double.isFinite(maxHp) || !Double.isFinite(currentHp) || maxHp <= 0 || currentHp >= maxHp) {
            return 0.0;
        }

        // Tính % máu đã mất
        double missingHpPercent = ((maxHp - currentHp) / maxHp) * 100.0;

        // Mỗi 1% máu mất = +1% Hồi phục (Tối đa 99%)
        return Math.max(0.0, Math.min(Math.floor(missingHpPercent), 99.0));
    }

    @Override
    public void onCriticalHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, boolean isMagic, double finalDamage) {
        super.onCriticalHit(attacker, rpgAttacker, target, isMagic, finalDamage);
        if (attacker == null || target == null || rpgAttacker == null || rpgAttacker.getSkillData() == null) return;

        int woundLvl = rpgAttacker.getSkillData().getSkillLevel(
                vn.minecraft.rPGCore.skills.reaper.ReaperMortalWoundSkill.SKILL_ID
        );
        if (woundLvl > 0) {
            vn.minecraft.rPGCore.skills.reaper.ReaperMortalWoundSkill.handleCriticalHit(attacker, target, woundLvl);
        }
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || core == null) return;
        if (player.hasMetadata(META_BS_ON_HIT)) {
            player.removeMetadata(META_BS_ON_HIT, core);
            player.removeMetadata(META_WEAPON_ENHANCEMENT, core);
        }
        player.removeMetadata(META_BLOODLUST_END, core);
        player.removeMetadata(META_BLOOD_DEMON_LEVEL, core);
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || core == null) return;
        onPlayerDeath(player, rpgPlayer);
        player.removeMetadata(META_REAPER_FAST_POOL, core);
        player.removeMetadata(META_REAPER_SHIELD, core);
    }
}