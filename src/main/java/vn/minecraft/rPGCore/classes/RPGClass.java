package vn.minecraft.rPGCore.classes;

import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.List;
import java.util.Map;

// Đã biến thành Abstract Class
public abstract class RPGClass {
    private final String id;
    private final String displayName;
    private final Material icon;
    private final List<String> description;
    private final double maxHealth;
    private final double maxResource;
    private final ResourceType resourceType;
    private final double regenRate;
    private final boolean isEnchanted;

    // Cache EquipmentListener theo tham chiếu PlayerManager hiện tại (an toàn khi reload)
    private static Object cachedPlayerManagerRef;
    private static vn.minecraft.rPGCore.listeners.EquipmentListener cachedEqListener;

    public RPGClass(String id, String displayName, Material icon, List<String> description,
                    double maxHealth, double maxResource, ResourceType resourceType,
                    double regenRate, boolean isEnchanted) {
        this.id = id;
        this.displayName = displayName;
        this.icon = icon;
        this.description = description;
        this.maxHealth = maxHealth;
        this.maxResource = maxResource;
        this.resourceType = resourceType;
        this.regenRate = regenRate;
        this.isEnchanted = isEnchanted;
    }

    public String getId() { return id; }
    public String getDisplayName() { return displayName; }
    public Material getIcon() { return icon; }
    public List<String> getDescription() { return description; }
    public double getMaxHealth() { return maxHealth; }
    public double getMaxResource() { return maxResource; }
    public ResourceType getResourceType() { return resourceType; }
    public double getRegenRate() { return regenRate; }
    public boolean isEnchanted() { return isEnchanted; }

    // Khai báo các mốc giới hạn (Cap) mặc định
    protected double critRateCap = 100.0;
    protected double armorPenCap = 50.0;
    protected double magicPenCap = 50.0;
    protected double cdrPenCap = 40.0;
    protected double dodgeCap = 20.0;
    protected double blockCap = 20.0;
    protected double lifeStealCap = 50.0;
    protected double effectResistCap = 80.0;
    protected double moveSpeedCap = 400.0;
    protected double resourceRegenCap = 400.0;
    protected double costReductionCap = 33.0;
    protected double hpRegenCap = 400.0;
    protected double attackSpeedCap = 150.0;

    private static double safeStat(Map<String, Double> map, String key, double fallback) {
        Double val = map.get(key);
        if (val == null || !Double.isFinite(val)) return fallback;
        return val;
    }

    private static vn.minecraft.rPGCore.listeners.EquipmentListener getEquipmentListener() {
        RPGCore core = RPGCore.getInstance();
        if (core == null) return null;
        Object pm = core.getPlayerManager();
        if (pm == null) return null;
        if (cachedEqListener == null || cachedPlayerManagerRef != pm) {
            cachedPlayerManagerRef = pm;
            cachedEqListener = new vn.minecraft.rPGCore.listeners.EquipmentListener(core.getPlayerManager());
        }
        return cachedEqListener;
    }

    // ==========================================
    // CÁC HÀM SỰ KIỆN (HOOKS) CHO PHÉP OVERRIDE
    // ==========================================
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) { return false; }

    public boolean onRightClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) { return false; }

    public double onMeleeHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, double rawDamage) {
        double multiplier = Double.isFinite(rawDamage) ? rawDamage : 1.0;
        if (attacker == null || target == null) {
            return Math.max(0.1, multiplier);
        }

        // Chạy qua tất cả các Buff của Server đang cắm ở CombatManager
        for (vn.minecraft.rPGCore.managers.CombatManager.ICombatModifier mod : vn.minecraft.rPGCore.managers.CombatManager.combatModifiers) {
            if (mod == null) continue;
            double modVal = mod.getOutgoingDamageModifier(attacker, target);
            if (Double.isFinite(modVal)) {
                multiplier += modVal;
            }
        }

        return Math.max(0.1, multiplier);
    }

    public double onTakeDamage(Player victim, RPGPlayer rpgVictim, LivingEntity attacker, double incomingDamage) {
        if (victim == null) return 0.0;
        double damage = Double.isFinite(incomingDamage) ? Math.max(0.0, incomingDamage) : 0.0;

        boolean isPvP = (attacker instanceof Player) || (attacker != null && attacker.hasMetadata("Summoner_Pet"));

        // ==========================================
        // 1. THUẬT TOÁN KHÔI PHỤC (CHỈ ÁP DỤNG CHO QUÁI, TRÁNH GHI ĐÈ PVP / PET)
        // ==========================================
        if (attacker != null && !isPvP) {
            double mobBaseDmg = damage;

            if (attacker.hasMetadata("RPG_MOB_DAMAGE") && !attacker.getMetadata("RPG_MOB_DAMAGE").isEmpty()) {
                double metaDmg = attacker.getMetadata("RPG_MOB_DAMAGE").get(0).asDouble();
                if (Double.isFinite(metaDmg) && metaDmg >= 0.0) {
                    mobBaseDmg = metaDmg;
                }
            } else if (attacker.getAttribute(Attribute.ATTACK_DAMAGE) != null) {
                double attrDmg = attacker.getAttribute(Attribute.ATTACK_DAMAGE).getValue();
                if (Double.isFinite(attrDmg) && attrDmg >= 0.0) {
                    mobBaseDmg = attrDmg;
                }
            }

            // Phân tích Multiplier
            if (damage <= 15.0 && damage < (mobBaseDmg / 2.0)) {
                double multiplier = (damage <= 0.0) ? 1.0 : damage;
                damage = mobBaseDmg * multiplier;
            } else {
                damage = Math.max(damage, mobBaseDmg);
            }

            // ==========================================
            // 2. PHÂN LỌC VẬT LÝ / PHÉP THUẬT & TRỪ GIÁP (CHUẨN MOBA)
            // ==========================================
            Map<String, Double> stats = (rpgVictim != null) ? rpgVictim.getTotalStatsMap() : null;
            boolean isMagicAttack = attacker.hasMetadata("Magic_Attack");
            double playerDefense = (stats != null)
                    ? safeStat(stats, isMagicAttack ? "Kháng phép" : "Giáp", 0.0)
                    : 0.0;

            // Giảm sát thương theo %, giữ mẫu số >= 10.0 tránh chia 0 / đảo dấu nếu bị trừ giáp âm sâu
            double kConst = vn.minecraft.rPGCore.managers.CombatManager.getPlayerDefenseConstant(victim.getLevel());
            double defenseMultiplier = kConst / Math.max(10.0, kConst + playerDefense);
            damage = damage * defenseMultiplier;

            // Đảm bảo tối thiểu mất 1 máu
            damage = Math.max(1.0, damage);
        }

        // 3. MÀNG LỌC % MIỄN THƯƠNG (Gom tổng + khóa trần 65% chống bất tử)
        double totalReduction = 0.0;
        for (vn.minecraft.rPGCore.managers.CombatManager.ICombatModifier mod : vn.minecraft.rPGCore.managers.CombatManager.combatModifiers) {
            if (mod == null) continue;
            double modVal = mod.getIncomingDamageReduction(victim, attacker);
            if (Double.isFinite(modVal)) {
                totalReduction += modVal;
            }
        }
        // Không chặn cận dưới 0.0 để giữ nguyên debuff tăng sát thương nhận vào (nếu modifier trả số âm)
        totalReduction = Math.min(0.65, totalReduction);
        damage *= (1.0 - totalReduction);

        return Double.isFinite(damage) ? Math.max(0.0, damage) : 0.0;
    }

    // ==========================================
    // PHỄU LỌC TRUNG TÂM (TEMPLATE METHOD) - CHUẨN SOLID
    // ==========================================
    public final void executeLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null || weapon == null) return;
        vn.minecraft.rPGCore.listeners.EquipmentListener eqListener = getEquipmentListener();
        if (eqListener != null && !eqListener.canPlayerUse(player, weapon)) return;

        boolean success = this.onLeftClick(player, rpgPlayer, weapon);
        if (success) {
            vn.minecraft.rPGCore.managers.DurabilityManager.damageItem(player, rpgPlayer, weapon, 1);
        }
    }

    public final void executeRightClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null || weapon == null) return;
        vn.minecraft.rPGCore.listeners.EquipmentListener eqListener = getEquipmentListener();
        if (eqListener != null && !eqListener.canPlayerUse(player, weapon)) return;

        boolean success = this.onRightClick(player, rpgPlayer, weapon);
        if (success) {
            vn.minecraft.rPGCore.managers.DurabilityManager.damageItem(player, rpgPlayer, weapon, 1);
        }
    }

    public void onProjectileHit(Player shooter, RPGPlayer rpgShooter, org.bukkit.entity.Projectile projectile, org.bukkit.event.entity.ProjectileHitEvent event) {}

    // ==========================================
    // HÀM 1: CỘNG CHỈ SỐ TĨNH (GỌI TỪ RPGPlayer)
    // ==========================================
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (stats == null) return;
        applyOffensivePassives(stats);
    }

    // ==========================================
    // HÀM 2: THỰC THI "THIẾT QUÂN LUẬT" (CAPPING LOGIC)
    // ==========================================
    public void applyOffensivePassives(Map<String, Double> combatStats) {
        if (combatStats == null) return;

        // Nhóm Xuyên thấu
        combatStats.put("Tỉ lệ xuyên giáp", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ xuyên giáp", 0.0), armorPenCap)));
        combatStats.put("Tỉ lệ xuyên kháng phép", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ xuyên kháng phép", 0.0), magicPenCap)));

        // Nhóm Đa dụng & Sinh tồn
        combatStats.put("Giảm hồi chiêu", Math.max(0.0, Math.min(safeStat(combatStats, "Giảm hồi chiêu", 0.0), cdrPenCap)));
        combatStats.put("Tỉ lệ né tránh", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ né tránh", 0.0), dodgeCap)));
        combatStats.put("Tỉ lệ đỡ đòn", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ đỡ đòn", 0.0), blockCap)));
        combatStats.put("Kháng hiệu ứng", Math.max(0.0, Math.min(safeStat(combatStats, "Kháng hiệu ứng", 0.0), effectResistCap)));
        combatStats.put("Tỉ lệ hút máu", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ hút máu", 0.0), lifeStealCap)));
        combatStats.put("Tỉ lệ hút máu phép", Math.max(0.0, Math.min(safeStat(combatStats, "Tỉ lệ hút máu phép", 0.0), lifeStealCap)));

        // Chặn cả cận dưới (-75%) lẫn cận trên (+100%) để chống chia 0 / cooldown vô hạn khi dính debuff tốc đánh
        combatStats.put("Tốc độ đánh", Math.max(-75.0, Math.min(safeStat(combatStats, "Tốc độ đánh", 0.0), attackSpeedCap)));

        // Giữ nguyên giá trị âm nếu có debuff cho MS / hồi phục / năng lượng, chỉ chống NaN/Inf và chặn trần
        combatStats.put("Tốc độ di chuyển", Math.min(safeStat(combatStats, "Tốc độ di chuyển", 0.0), moveSpeedCap));
        combatStats.put("Tỉ lệ hồi phục", Math.min(safeStat(combatStats, "Tỉ lệ hồi phục", 0.0), hpRegenCap));
        combatStats.put("Hồi Năng lượng", Math.min(safeStat(combatStats, "Hồi Năng lượng", 0.0), resourceRegenCap));
        combatStats.put("Giảm tiêu hao Năng lượng", Math.min(safeStat(combatStats, "Giảm tiêu hao Năng lượng", 0.0), costReductionCap));

        // Nhóm Chí mạng
        processCrit(combatStats, safeStat(combatStats, "Tỉ lệ chí mạng", 5.0));
    }

    protected void processCrit(Map<String, Double> combatStats, double critRate) {
        if (combatStats == null) return;
        double safeCrit = Double.isFinite(critRate) ? Math.max(0.0, critRate) : 5.0;
        combatStats.put("Tỉ lệ chí mạng", Math.min(safeCrit, critRateCap));
    }

    public boolean performMeleeAttack(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, ItemStack weapon) {
        return true;
    }

    protected double getAttackSpeedMultiplier(RPGPlayer rpgPlayer) {
        if (rpgPlayer == null) return 1.0;
        Map<String, Double> stats = rpgPlayer.getTotalStatsMap();
        double rawAtkSpeedBonus = (stats != null) ? stats.getOrDefault("Tốc độ đánh", 0.0) : 0.0;
        if (!Double.isFinite(rawAtkSpeedBonus)) rawAtkSpeedBonus = 0.0;
        double clamped = Math.max(-75.0, Math.min(this.attackSpeedCap, rawAtkSpeedBonus));
        return Math.max(0.25, 1.0 + (clamped / 100.0));
    }

    protected long getScaledAttackCooldown(RPGPlayer rpgPlayer, long baseCooldownMs, long minCooldownMs, long maxCooldownMs) {
        double speedMultiplier = getAttackSpeedMultiplier(rpgPlayer);
        return Math.max(minCooldownMs, Math.min(maxCooldownMs, Math.round(baseCooldownMs / speedMultiplier)));
    }

    public void onAttackLanded(Player attacker, LivingEntity target) { }

    public void applyDynamicCombatStats(Player attacker, LivingEntity target, Map<String, Double> combatStats) { }

    public double getDynamicLifeSteal(Player attacker, RPGPlayer rpgPlayer) {
        return 0.0;
    }

    public void applyPetDynamicStats(Player owner, RPGPlayer rpgOwner, org.bukkit.entity.Entity pet, Map<String, Double> petStats) { }

    public boolean onSwapItem(Player player, RPGPlayer rpgPlayer, ItemStack weapon) { return false; }

    public double getGlobalMaxHpMultiplier(RPGPlayer rpgPlayer) {
        return 0.0;
    }

    public double getDynamicHpRegenRate(Player player, RPGPlayer rpgPlayer) {
        return 0.0;
    }

    public void onCriticalHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, boolean isMagic, double finalDamage) { }

    public boolean onFatalDamage(Player victim, RPGPlayer rpgVictim, org.bukkit.event.entity.EntityDamageEvent event) {
        return false;
    }

    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) { }

    /**
     * Hook 9: Dọn dẹp map/metadata tạm khi người chơi thoát game hoặc đổi class.
     */
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) { }

    /**
     * Hook 10: Hủy task nền riêng của Class khi plugin disable/reload.
     */
    public void onDisable() { }
}