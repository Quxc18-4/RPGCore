package vn.minecraft.rPGCore.player;

import com.google.common.collect.Multimap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil.ResolvedWeapon;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil.WeaponType;
import vn.minecraft.rPGCore.managers.AlchemistBuffManager;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.FoodBuffManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.managers.ToxicityManager;
import vn.minecraft.rPGCore.player.data.PlayerAttributeData;
import vn.minecraft.rPGCore.player.data.PlayerSkillData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class RPGPlayer {
    private final Player bukkitPlayer;
    private RPGClass currentClass;

    private double currentResource;
    private double currentExp = 0;
    // 1. Khai báo biến lưu trữ thời điểm cuối cùng phát sinh giao tranh
    private long lastCombatTime = 0;
    private long balance = 0;
    private int activeSlot = 1;
    // 1. Thêm biến trạng thái chống double-click khi đổi slot (đặt cạnh biến activeSlot)
    private boolean switchingSlot = false;
    private long lastSlotSwitch = 0L;
    // Lưu thời điểm đòn đánh hợp lệ gần nhất để tính lực vung tay theo tốc độ đánh
    private long lastAttackMs = 0L;

    // [MỚI]: Biến lưu trữ tổng số Năng lượng đang bị thế chấp bởi thú triệu hồi
    private double reservedResource = 0;

    // [MỚI]: Danh sách lưu trữ các Nguyên tố đã mở khóa (Dành riêng cho Mage)
    private List<String> unlockedElements = new ArrayList<>();

    private final PlayerAttributeData attributeData;
    private final PlayerSkillData skillData;

    public static class PlayerStats {
        public double minPhysicalDamage = 0.0; public double maxPhysicalDamage = 0.0;
        public double minMagicalDamage = 0.0; public double maxMagicalDamage = 0.0;
        public double maxHealth = 0.0; public double hpMultiplier = 1.0;

        public double armor = 0.0; public double armorMultiplier = 1.0;
        public double magicResistance = 0.0; public double magicResistMultiplier = 1.0;

        public double critRate = 5.0; public double critDamage = 0.0;
        public double armorPen = 0.0; public double magicArmorPen = 0.0;
        public double lifeSteal = 0.0; public double magicLifeSteal = 0.0;

        public double dodgeRate = 0.0; public double blockRate = 0.0;
        public double regenRate = 0.0; public double attackSpeed = 0.0;
        public double cooldownReduction = 0.0; public double moveSpeed = 0.0;
        public double effectResistance = 0.0;

        public double expBonus = 0.0; public double manaRegen = 0.0; public double dropRate = 0.0;

        // [TRINKET]
        public double trueDamageRate = 0.0;
        public double bossDamageBonus = 0.0;
        public double thornsDamage = 0.0;
        public double periodicShield = 0.0;
        public double manaCostReduction = 0.0;
        public double staticManaRegen = 0.0;

        // [OFFHAND]: Đánh dấu đang cầm Round Shield hợp lệ ở tay phụ để tính phạt tốc độ
        public boolean hasRoundShieldOffhand = false;

        public Map<String, Integer> setCounts = new HashMap<>();
    }

    private PlayerStats currentStats = new PlayerStats();

    public RPGPlayer(Player player, RPGClass defaultClass) {
        this.bukkitPlayer = player;
        this.currentClass = defaultClass;
        this.currentResource = (defaultClass != null) ? defaultClass.getMaxResource() : 100.0;
        this.attributeData = new PlayerAttributeData(this);
        this.skillData = new PlayerSkillData();
        if (this.bukkitPlayer.getLevel() == 0) {
            this.bukkitPlayer.setLevel(1);
            this.skillData.setSkillPoints(1);
        }
    }

    public PlayerAttributeData getAttributeData() { return attributeData; }
    public PlayerSkillData getSkillData() { return skillData; }
    public RPGClass getCurrentClass() { return currentClass; }
    public Player getBukkitPlayer() { return bukkitPlayer; }
    public double getCurrentResource() { return currentResource; }
    public double getCurrentHealth() { return this.bukkitPlayer.getHealth(); }
    public double getCurrentExp() { return currentExp; }
    public void setCurrentExp(double exp) { this.currentExp = exp; }
    public PlayerStats getStats() { return currentStats; }

    public int getLevel() { return this.bukkitPlayer.getLevel(); }
    public void setLevel(int level) { this.bukkitPlayer.setLevel(level); }

    public void setInCombat() {
        this.lastCombatTime = System.currentTimeMillis();
    }

    public boolean isInCombat() {
        return (System.currentTimeMillis() - this.lastCombatTime) <= 10000L;
    }

    public void removeCombat() {
        this.lastCombatTime = 0;
    }

    public long getBalance() { return this.balance; }
    public void setBalance(long amount) { this.balance = Math.max(0, amount); }
    public void addBalance(long amount) { if (amount > 0) this.balance += amount; }
    public boolean withdraw(long amount) {
        if (amount > 0 && this.balance >= amount) {
            this.balance -= amount;
            return true;
        }
        return false;
    }

    private static double safeFoodBonus(FoodBuffManager manager, UUID uuid, FoodBuffManager.StatType type) {
        return (manager != null) ? manager.getBonus(uuid, type) : 0.0;
    }

    private static double safePotionBonus(AlchemistBuffManager manager, UUID uuid, String key) {
        return (manager != null) ? manager.getBonus(uuid, key) : 0.0;
    }

    // ==========================================
    // CÔNG THỨC PHẠT TỐC ĐỘ ROUND SHIELD OFFHAND (ĐỌC TỪ CONFIG.YML)
    // ==========================================
    public static double applyRoundShieldOffhandPenalty(double rawBonusSpeed) {
        RPGCore plugin = RPGCore.getInstance();
        String mode = "BONUS";
        String curve = "SMOOTH";
        double zeroThreshold = 300.0;
        double minSpeedFloor = -100.0;

        if (plugin != null && plugin.getConfig() != null) {
            mode = plugin.getConfig().getString("shield-penalty.mode", "BONUS").toUpperCase(Locale.ROOT);
            curve = plugin.getConfig().getString("shield-penalty.curve", "SMOOTH").toUpperCase(Locale.ROOT);
            zeroThreshold = Math.max(1.0, plugin.getConfig().getDouble("shield-penalty.zero-threshold", 300.0));
            minSpeedFloor = plugin.getConfig().getDouble("shield-penalty.min-speed-floor", -100.0);
        }

        double inputSpeed = "TOTAL".equals(mode) ? (100.0 + rawBonusSpeed) : rawBonusSpeed;
        double finalSpeedMod;

        if (inputSpeed >= zeroThreshold) {
            finalSpeedMod = inputSpeed - zeroThreshold;
        } else if ("STEPPED".equals(curve)) {
            double step = zeroThreshold / 4.0;
            finalSpeedMod = -100.0 + (Math.floor(Math.max(0.0, inputSpeed) / step) * 25.0);
        } else {
            finalSpeedMod = -100.0 + ((inputSpeed * 100.0) / zeroThreshold);
        }

        finalSpeedMod = Math.max(minSpeedFloor, finalSpeedMod);

        // [Hook Phase 1]: P008 Ý Chí Pháo Đài (Dân Thường) giảm mức phạt âm khi finalSpeedMod < 0 tại đây
        return finalSpeedMod;
    }

    // ==========================================
    // TÍNH TOÁN TỔNG TẤT CẢ CHỈ SỐ
    // ==========================================
    public Map<String, Double> getTotalStatsMap() {
        Map<String, Double> map = new java.util.LinkedHashMap<>();
        UUID uuid = bukkitPlayer.getUniqueId();
        RPGCore plugin = RPGCore.getInstance();
        FoodBuffManager foodManager = (plugin != null) ? plugin.getFoodBuffManager() : null;
        AlchemistBuffManager potionManager = (plugin != null) ? plugin.getAlchemistBuffManager() : null;
        ToxicityManager toxManager = (plugin != null) ? plugin.getToxicityManager() : null;

        int str = attributeData.getAttribute("STR");
        int intel = attributeData.getAttribute("INT");
        int vit = attributeData.getAttribute("VIT");
        int agi = attributeData.getAttribute("AGI");
        int luk = attributeData.getAttribute("LUK");

        // 1. SÁT THƯƠNG
        double strMultiplier = 1.0 + (str * 0.005);
        double intMultiplier = 1.0 + (intel * 0.005);
        double foodMultiplier = 1.0 + (safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.DMG) / 100.0);

        double potionDmgMultiplier = 1.0 + (safePotionBonus(potionManager, uuid, "Sát thương (%)") / 100.0);
        double manaSicknessMult = (toxManager != null) ? Math.max(0.0, 1.0 - toxManager.getManaSicknessDebuff(uuid)) : 1.0;

        boolean isMagicalWeapon = currentStats.maxMagicalDamage > 0;
        boolean isPhysicalWeapon = currentStats.maxPhysicalDamage > 0;

        if (isPhysicalWeapon || !isMagicalWeapon) {
            double minP = currentStats.minPhysicalDamage > 0 ? currentStats.minPhysicalDamage : 5.0;
            double maxP = currentStats.maxPhysicalDamage > 0 ? currentStats.maxPhysicalDamage : 10.0;

            map.put("Sát thương vật lý (Nhỏ nhất)", minP * strMultiplier * foodMultiplier * potionDmgMultiplier);
            map.put("Sát thương vật lý (Lớn nhất)", maxP * strMultiplier * foodMultiplier * potionDmgMultiplier);
        }

        if (isMagicalWeapon) {
            double minM = currentStats.minMagicalDamage > 0 ? currentStats.minMagicalDamage : 5.0;
            double maxM = currentStats.maxMagicalDamage > 0 ? currentStats.maxMagicalDamage : 10.0;

            map.put("Sát thương phép thuật (Nhỏ nhất)", minM * intMultiplier * foodMultiplier * potionDmgMultiplier * manaSicknessMult);
            map.put("Sát thương phép thuật (Lớn nhất)", maxM * intMultiplier * foodMultiplier * potionDmgMultiplier * manaSicknessMult);
        }

        // 2. PHÒNG THỦ & MÁU
        map.put("Máu tối đa", getTotalMaxHealth());
        map.put("Giáp", currentStats.armor * (currentStats.armorMultiplier + (safePotionBonus(potionManager, uuid, "Tỉ lệ Giáp") / 100.0)));
        map.put("Kháng phép", currentStats.magicResistance * (currentStats.magicResistMultiplier + (safePotionBonus(potionManager, uuid, "Tỉ lệ Kháng phép") / 100.0)));

        // 3. BẠO KÍCH
        double critRate = currentStats.critRate + (luk * 0.2) + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.CRIT_RATE) + safePotionBonus(potionManager, uuid, "Tỉ lệ chí mạng");
        double critDamage = currentStats.critDamage;
        map.put("Tỉ lệ chí mạng", critRate);
        map.put("Sát thương chí mạng", critDamage);

        // 4. XUYÊN GIÁP & XUYÊN PHÉP
        double armorPen = currentStats.armorPen + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.ARMOR_PEN) + safePotionBonus(potionManager, uuid, "Tỉ lệ xuyên giáp");
        map.put("Tỉ lệ xuyên giáp", armorPen);

        double magicArmorPen = currentStats.magicArmorPen + safePotionBonus(potionManager, uuid, "Tỉ lệ xuyên kháng phép");
        map.put("Tỉ lệ xuyên kháng phép", magicArmorPen);

        // 5. CHỈ SỐ SINH TỒN
        double dodgeRate = currentStats.dodgeRate + (agi * 0.1) + safePotionBonus(potionManager, uuid, "Tỉ lệ né tránh");
        map.put("Tỉ lệ né tránh", dodgeRate);

        double lifeSteal = currentStats.lifeSteal + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.LIFE_STEAL) + safePotionBonus(potionManager, uuid, "Tỉ lệ hút máu");
        map.put("Tỉ lệ hút máu", lifeSteal);
        map.put("Tỉ lệ hút máu phép", currentStats.magicLifeSteal);

        double blockRate = currentStats.blockRate + (str * 0.1) + safePotionBonus(potionManager, uuid, "Tỉ lệ đỡ đòn");
        map.put("Tỉ lệ đỡ đòn", blockRate);

        double regenRate = currentStats.regenRate + (vit * 0.1) + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.REGEN) + safePotionBonus(potionManager, uuid, "Tỉ lệ hồi phục");
        map.put("Tỉ lệ hồi phục", regenRate);
        map.put("Kháng hiệu ứng", currentStats.effectResistance + safePotionBonus(potionManager, uuid, "Kháng hiệu ứng"));

        // 6. TỐC ĐỘ VÀ PHỤ TRỢ
        double atkSpeed = currentStats.attackSpeed
                + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.ATK_SPEED)
                + safePotionBonus(potionManager, uuid, "Tốc độ đánh");

        PotionEffect fatigue = bukkitPlayer.getPotionEffect(PotionEffectType.MINING_FATIGUE);
        if (fatigue != null) {
            double penaltyPerLvl = (plugin != null && plugin.getConfig() != null)
                    ? plugin.getConfig().getDouble("attack-speed.mining-fatigue-penalty-per-level", 10.0)
                    : 10.0;
            double fatiguePenalty = penaltyPerLvl * (fatigue.getAmplifier() + 1);
            // [Hook Phase 1]: P074 Phá Mệt Mỏi (Dân Thường) giảm fatiguePenalty tại đây
            atkSpeed -= fatiguePenalty;
        }
        map.put("Tốc độ đánh", atkSpeed);

        double cdr = currentStats.cooldownReduction + (intel * 0.1) + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.CDR) + safePotionBonus(potionManager, uuid, "Giảm hồi chiêu");
        map.put("Giảm hồi chiêu", cdr);

        double moveSpeed = currentStats.moveSpeed + (agi * 0.5) + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.MOVE_SPEED) + safePotionBonus(potionManager, uuid, "Tốc độ di chuyển");
        if (bukkitPlayer.hasMetadata("Skill_MoveSpeed_Bonus")) {
            List<MetadataValue> speedMeta = bukkitPlayer.getMetadata("Skill_MoveSpeed_Bonus");
            if (speedMeta != null && !speedMeta.isEmpty()) {
                double bonus = speedMeta.get(0).asDouble();
                if (Double.isFinite(bonus)) {
                    moveSpeed += bonus;
                }
            }
        }
        map.put("Tốc độ di chuyển", moveSpeed);

        map.put("Nhận Kinh nghiệm", currentStats.expBonus + safePotionBonus(potionManager, uuid, "Nhận Kinh nghiệm"));
        map.put("Hồi Năng lượng", currentStats.manaRegen + safePotionBonus(potionManager, uuid, "Hồi Năng lượng"));
        map.put("Tỉ lệ rớt đồ", currentStats.dropRate + (luk * 0.1) + safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.DROP_RATE));

        // [TRINKET]
        map.put("Sát thương chuẩn", currentStats.trueDamageRate);
        map.put("Sát thương lên Boss", currentStats.bossDamageBonus);
        map.put("Phản sát thương", currentStats.thornsDamage);
        map.put("Hộ Thể Tuần Hoàn", currentStats.periodicShield);
        map.put("Giảm tiêu hao Năng lượng", currentStats.manaCostReduction);
        map.put("Hồi Năng lượng cố định", currentStats.staticManaRegen);

        for (CombatManager.IStatModifier mod : CombatManager.statModifiers) {
            if (mod != null) {
                mod.applyBonusStats(this.bukkitPlayer, map);
            }
        }

        if (currentClass != null) {
            currentClass.applyPassiveBonusStats(this, map);
        }

        // Áp phạt tốc độ Round Shield offhand SAU khi cộng hết buff/passive tốc độ
        if (currentStats != null && currentStats.hasRoundShieldOffhand) {
            double totalBonusMoveSpeed = map.getOrDefault("Tốc độ di chuyển", 0.0);
            map.put("Tốc độ di chuyển", applyRoundShieldOffhandPenalty(totalBonusMoveSpeed));
        }

        return map;
    }

    private boolean isRpgEquipmentItem(ItemStack item, List<String> lore) {
        if (item.hasItemMeta() && EquipmentTagUtil.KEY_ITEM_KIND != null) {
            PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
            if (pdc.has(EquipmentTagUtil.KEY_ITEM_KIND, PersistentDataType.STRING)
                    || (EquipmentTagUtil.KEY_TRINKET_TYPE != null
                    && pdc.has(EquipmentTagUtil.KEY_TRINKET_TYPE, PersistentDataType.STRING))) {
                return true;
            }
        }
        if (lore != null) {
            for (String line : lore) {
                if (ChatColor.stripColor(line).trim().startsWith("▶ Thuộc class:")) {
                    return true;
                }
            }
        }
        return false;
    }

    public void updateEquipmentStats() {
        this.currentStats = new PlayerStats();
        ItemStack[] allEquips = getAllEquippedItems();

        String playerClassId = this.currentClass != null ? this.currentClass.getId() : "none";
        String playerClassName = this.currentClass != null
                ? ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', this.currentClass.getDisplayName()))
                : "None";

        for (int slotIdx = 0; slotIdx < allEquips.length; slotIdx++) {
            ItemStack item = allEquips[slotIdx];
            if (item == null || item.getType().isAir() || !item.hasItemMeta() || !item.getItemMeta().hasLore()) continue;

            List<String> lore = item.getItemMeta().getLore();
            if (!isRpgEquipmentItem(item, lore)) continue;

            boolean isMainHand = (slotIdx == 4);
            boolean isOffHand = (slotIdx == 5);
            boolean isWeaponSlot = isMainHand || isOffHand;

            // Gỡ bard_fast_equip (+100) cũ trên mọi trang bị RPG (gồm cả giáp/đồ cũ tay phụ)
            // và gắn modifier trung lập 0.0 cho vũ khí đang cầm tay chính
            if (sanitizeAttackSpeedModifier(item, isMainHand)) {
                writeBackEquippedItem(slotIdx, item);
            }

            if (item.getItemMeta().hasDisplayName() && item.getItemMeta().getDisplayName().startsWith("§8§m")) continue;

            // Tay chính: chặn cầm giáp/trinket trong tay để ăn thêm chỉ số
            if (isMainHand && !EquipmentTagUtil.isWeapon(item)) {
                continue;
            }

            // Tay phụ: chỉ chấp nhận Round Shield (tránh cầm 2 kiếm hoặc Tower/Greatshield miễn phạt tốc)
            if (isOffHand) {
                ResolvedWeapon offWeapon = EquipmentTagUtil.resolveWeapon(item);
                if (offWeapon == null || !WeaponType.ROUND_SHIELD.id.equalsIgnoreCase(offWeapon.weaponType())) {
                    continue;
                }
            }

            // Kiểm tra quyền trang bị qua PDC (+ fallback lore cho đồ cũ; Dân Thường được phép cầm mọi vũ khí)
            if (!EquipmentTagUtil.canEquipForStats(playerClassId, playerClassName, item)) continue;

            if (isOffHand) {
                currentStats.hasRoundShieldOffhand = true;
            }

            for (String line : lore) {
                String clean = ChatColor.stripColor(line).trim();
                if (clean.isEmpty()) continue;

                if (!isWeaponSlot && clean.startsWith("✦ Thuộc tính Dòng dõi (")) {
                    int openIdx = clean.indexOf('(');
                    int closeIdx = clean.indexOf(')', openIdx + 1);
                    if (openIdx >= 0 && closeIdx > openIdx) {
                        String lineage = clean.substring(openIdx + 1, closeIdx).toLowerCase(Locale.ROOT);
                        currentStats.setCounts.put(lineage, currentStats.setCounts.getOrDefault(lineage, 0) + 1);
                    }
                    continue;
                }
                if (clean.startsWith("- ") && clean.contains(":")) {
                    String[] parts = clean.substring(2).split(":");
                    if (parts.length == 2) {
                        String statName = parts[0].trim();
                        boolean isPercent = parts[1].contains("%");
                        String valStr = parts[1].split("\\(")[0].replaceAll("[+%★\\s]", "");

                        try {
                            if (valStr.contains("~")) {
                                String[] range = valStr.split("~");
                                if (statName.contains("vật lý")) {
                                    currentStats.minPhysicalDamage += Double.parseDouble(range[0]);
                                    currentStats.maxPhysicalDamage += Double.parseDouble(range[1]);
                                } else if (statName.contains("phép thuật")) {
                                    currentStats.minMagicalDamage += Double.parseDouble(range[0]);
                                    currentStats.maxMagicalDamage += Double.parseDouble(range[1]);
                                }
                            } else {
                                if (statName.equals("Độ bền") || statName.equals("Cơ hội bảo vệ")) continue;
                                double val = Double.parseDouble(valStr);

                                switch (statName) {
                                    case "Máu tối đa":
                                        if (isPercent) currentStats.hpMultiplier += (val / 100.0);
                                        else currentStats.maxHealth += val; break;
                                    case "Giáp": currentStats.armor += val; break;
                                    case "Tỉ lệ Giáp": case "Tổng Giáp": currentStats.armorMultiplier += (val / 100.0); break;
                                    case "Kháng phép": currentStats.magicResistance += val; break;
                                    case "Tỉ lệ Kháng phép": currentStats.magicResistMultiplier += (val / 100.0); break;
                                    case "Tỉ lệ chí mạng": currentStats.critRate += val; break;
                                    case "Sát thương chí mạng": currentStats.critDamage += val; break;
                                    case "Tỉ lệ xuyên giáp": case "Xuyên giáp": currentStats.armorPen += val; break;
                                    case "Tỉ lệ xuyên kháng phép": currentStats.magicArmorPen += val; break;
                                    case "Tỉ lệ hút máu": case "Hút máu": currentStats.lifeSteal += val; break;
                                    case "Tỉ lệ hút máu phép": currentStats.magicLifeSteal += val; break;
                                    case "Tỉ lệ né tránh": currentStats.dodgeRate += val; break;
                                    case "Tỉ lệ đỡ đòn": currentStats.blockRate += val; break;
                                    case "Tỉ lệ hồi phục": currentStats.regenRate += val; break;
                                    case "Tốc độ đánh": currentStats.attackSpeed += val; break;
                                    case "Giảm hồi chiêu": currentStats.cooldownReduction += val; break;
                                    case "Tốc độ di chuyển": case "Tốc độ chạy": currentStats.moveSpeed += val; break;
                                    case "Kháng hiệu ứng": currentStats.effectResistance += val; break;
                                    case "Nhận Kinh nghiệm": currentStats.expBonus += val; break;
                                    case "Hồi Năng lượng": currentStats.manaRegen += val; break;
                                    case "Tỉ lệ rớt đồ": currentStats.dropRate += val; break;
                                    case "Sát thương chuẩn": currentStats.trueDamageRate += val; break;
                                    case "Sát thương lên Boss": currentStats.bossDamageBonus += val; break;
                                    case "Phản sát thương": currentStats.thornsDamage += val; break;
                                    case "Hộ Thể Tuần Hoàn": currentStats.periodicShield += val; break;
                                    case "Giảm tiêu hao Năng lượng": currentStats.manaCostReduction += val; break;
                                    case "Hồi Năng lượng cố định": currentStats.staticManaRegen += val; break;
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
        }
        applySetBonuses();
        updateSetVisuals();
        updateMaxStats();
        Map<String, Double> totalStats = getTotalStatsMap();
        updateMoveSpeed(totalStats);
        updateAttackSpeed(totalStats);
    }

    /** Tự động gỡ modifier cũ "bard_fast_equip" (+100) trên trang bị RPG và gắn modifier trung lập 0.0 cho vũ khí tay chính */
    private boolean sanitizeAttackSpeedModifier(ItemStack item, boolean isMainHand) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        boolean changed = false;

        Multimap<Attribute, AttributeModifier> existing = meta.getAttributeModifiers();
        if (existing != null && existing.containsKey(Attribute.ATTACK_SPEED)) {
            Collection<AttributeModifier> aspdToCheck = meta.getAttributeModifiers(Attribute.ATTACK_SPEED);
            if (aspdToCheck != null) {
                for (AttributeModifier mod : new ArrayList<>(aspdToCheck)) {
                    if ("bard_fast_equip".equalsIgnoreCase(mod.getKey().getKey())) {
                        meta.removeAttributeModifier(Attribute.ATTACK_SPEED, mod);
                        changed = true;
                    }
                }
            }
        }

        // Gắn modifier 0.0 để ghi đè tốc đánh mặc định của vật liệu Vanilla (Rìu -3.0, Chùy -3.4, Kiếm -2.4...)
        if (isMainHand && EquipmentTagUtil.isWeapon(item) && EquipmentTagUtil.KEY_NEUTRAL_ASPD != null) {
            boolean hasNeutral = false;
            Collection<AttributeModifier> aspdMods = meta.getAttributeModifiers(Attribute.ATTACK_SPEED);
            if (aspdMods != null) {
                for (AttributeModifier mod : aspdMods) {
                    if (EquipmentTagUtil.KEY_NEUTRAL_ASPD.equals(mod.getKey())) {
                        hasNeutral = true;
                        break;
                    }
                }
            }
            if (!hasNeutral) {
                AttributeModifier neutral = new AttributeModifier(
                        EquipmentTagUtil.KEY_NEUTRAL_ASPD,
                        0.0,
                        AttributeModifier.Operation.ADD_NUMBER,
                        EquipmentSlotGroup.MAINHAND
                );
                meta.addAttributeModifier(Attribute.ATTACK_SPEED, neutral);
                changed = true;
            }
            if (!meta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)) {
                meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
                changed = true;
            }
        }

        if (changed) {
            item.setItemMeta(meta);
        }
        return changed;
    }

    /** Ghi ngược item đã sửa meta về đúng ô trang bị (an toàn cả khi Bukkit trả bản copy) */
    private void writeBackEquippedItem(int slotIdx, ItemStack item) {
        switch (slotIdx) {
            case 0 -> bukkitPlayer.getInventory().setBoots(item);
            case 1 -> bukkitPlayer.getInventory().setLeggings(item);
            case 2 -> bukkitPlayer.getInventory().setChestplate(item);
            case 3 -> bukkitPlayer.getInventory().setHelmet(item);
            case 4 -> bukkitPlayer.getInventory().setItemInMainHand(item);
            case 5 -> bukkitPlayer.getInventory().setItemInOffHand(item);
            default -> {
                int trinketIdx = slotIdx - 6;
                if (trinketIdx >= 0 && trinketIdx < this.trinkets.length) {
                    this.trinkets[trinketIdx] = item;
                }
            }
        }
    }

    private void applySetBonuses() {
        int vampiric = currentStats.setCounts.getOrDefault("vampiric", 0);
        int hunter = currentStats.setCounts.getOrDefault("hunter", 0);
        int giant = currentStats.setCounts.getOrDefault("giant", 0);
        int armored = currentStats.setCounts.getOrDefault("armored", 0);
        int swift = currentStats.setCounts.getOrDefault("swift", 0);
        int shattering = currentStats.setCounts.getOrDefault("shattering", 0);
        int experienced = currentStats.setCounts.getOrDefault("experienced", 0);
        int magical = currentStats.setCounts.getOrDefault("magical", 0);
        int scavenger = currentStats.setCounts.getOrDefault("scavenger", 0);

        if (vampiric >= 3) { currentStats.lifeSteal += 15.0; currentStats.magicLifeSteal += 15.0; }
        if (hunter >= 3) currentStats.critRate += 10.0;
        if (giant >= 3) currentStats.hpMultiplier += 0.20;
        if (armored >= 3) { currentStats.armorMultiplier += 0.20; currentStats.magicResistMultiplier += 0.20; }
        if (swift >= 3) currentStats.effectResistance += 15.0;
        if (shattering >= 3) { currentStats.armorPen += 15.0; currentStats.magicArmorPen += 15.0; }
        if (experienced >= 3) currentStats.expBonus += 20.0;
        if (magical >= 3) currentStats.manaRegen += 25.0;
        if (scavenger >= 3) currentStats.dropRate += 25.0;
    }

    private void updateSetVisuals() {
        ItemStack[] allEquips = getAllEquippedItems();

        for (ItemStack item : allEquips) {
            if (item == null || item.getType().isAir() || !item.hasItemMeta() || !item.getItemMeta().hasLore()) continue;

            ItemMeta meta = item.getItemMeta();
            List<String> lore = meta.getLore();

            if (!isRpgEquipmentItem(item, lore)) continue;

            boolean updated = false;

            if (!meta.hasItemFlag(ItemFlag.HIDE_ATTRIBUTES)) {
                meta.addItemFlags(
                        ItemFlag.HIDE_ATTRIBUTES,
                        ItemFlag.HIDE_ENCHANTS,
                        ItemFlag.HIDE_UNBREAKABLE
                );
                updated = true;
            }

            String currentLineage = null;
            for (String l : lore) {
                String clean = ChatColor.stripColor(l).trim();
                if (clean.startsWith("✦ Thuộc tính Dòng dõi (")) {
                    int openIdx = clean.indexOf('(');
                    int closeIdx = clean.indexOf(')', openIdx + 1);
                    if (openIdx >= 0 && closeIdx > openIdx) {
                        currentLineage = clean.substring(openIdx + 1, closeIdx).toLowerCase(Locale.ROOT);
                    }
                    break;
                }
            }

            for (int i = 0; i < lore.size(); i++) {
                String line = lore.get(i);
                String clean = ChatColor.stripColor(line).trim();
                if (clean.startsWith("[Set 3 mảnh]:")) {
                    if (currentLineage != null && currentStats.setCounts.getOrDefault(currentLineage, 0) >= 3) {
                        if (!line.startsWith("§a")) { lore.set(i, "§a" + clean); updated = true; }
                    } else {
                        if (!line.startsWith("§8")) { lore.set(i, "§8" + clean); updated = true; }
                    }
                } else if (clean.startsWith("[Set 4 mảnh]:")) {
                    if (currentLineage != null && currentStats.setCounts.getOrDefault(currentLineage, 0) >= 4) {
                        if (!line.startsWith("§a")) { lore.set(i, "§a" + clean); updated = true; }
                    } else {
                        if (!line.startsWith("§8")) { lore.set(i, "§8" + clean); updated = true; }
                    }
                }
            }

            if (updated) {
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
        }
    }

    public void updateMaxStats() {
        double safeMaxHealth = getTotalMaxHealth();
        AttributeInstance maxHpAttr = this.bukkitPlayer.getAttribute(Attribute.MAX_HEALTH);

        if (maxHpAttr != null) {
            if (maxHpAttr.getBaseValue() != safeMaxHealth) {
                maxHpAttr.setBaseValue(safeMaxHealth);
                this.bukkitPlayer.setHealthScale(20.0);
                this.bukkitPlayer.setHealthScaled(true);
            }
        }

        if (this.bukkitPlayer.getHealth() > safeMaxHealth) {
            this.bukkitPlayer.setHealth(safeMaxHealth);
        }
    }

    public double computeFinalAttackSpeed(ItemStack mainHand, double bonusAtkSpeedPct) {
        RPGCore plugin = RPGCore.getInstance();
        double unarmedBase = 1.80;
        double minSpeed = 0.45;
        double maxSpeed = 4.00;
        double baseSpeed;

        ResolvedWeapon w = EquipmentTagUtil.resolveWeapon(mainHand);
        if (plugin != null && plugin.getConfig() != null) {
            unarmedBase = plugin.getConfig().getDouble("attack-speed.unarmed-base", 1.80);
            minSpeed = plugin.getConfig().getDouble("attack-speed.min-speed", 0.45);
            maxSpeed = plugin.getConfig().getDouble("attack-speed.max-speed", 4.00);
            baseSpeed = EquipmentTagUtil.getBaseAttackSpeed(w, unarmedBase);
            if (w != null && plugin.getConfig().isSet("attack-speed.weapon-overrides." + w.weaponType())) {
                baseSpeed = plugin.getConfig().getDouble("attack-speed.weapon-overrides." + w.weaponType(), baseSpeed);
            }
        } else {
            baseSpeed = EquipmentTagUtil.getBaseAttackSpeed(w, unarmedBase);
        }

        double safeBonus = Double.isFinite(bonusAtkSpeedPct) ? bonusAtkSpeedPct : 0.0;
        double multiplier = Math.max(0.20, 1.0 + (safeBonus / 100.0));
        double result = baseSpeed * multiplier;
        return Double.isFinite(result) ? Math.max(minSpeed, Math.min(maxSpeed, result)) : unarmedBase;
    }

    public void updateMoveSpeed() {
        updateMoveSpeed(getTotalStatsMap());
    }

    private void updateMoveSpeed(Map<String, Double> totalStats) {
        AttributeInstance moveSpeedAttr = this.bukkitPlayer.getAttribute(Attribute.MOVEMENT_SPEED);
        if (moveSpeedAttr != null) {
            if (StatusEffectManager.isRooted(this.bukkitPlayer)) {
                moveSpeedAttr.setBaseValue(0.0);
                return;
            }
            double totalSpeedBonus = totalStats.getOrDefault("Tốc độ di chuyển", 0.0);
            double safeBonus = Double.isFinite(totalSpeedBonus) ? totalSpeedBonus : 0.0;
            double desiredSpeed = Math.max(0.0, 0.1 * (1.0 + (safeBonus / 100.0)));
            moveSpeedAttr.setBaseValue(StatusEffectManager.compensateVisualSlowIcon(this.bukkitPlayer, desiredSpeed));
        }
    }

    public void updateAttackSpeed() {
        updateAttackSpeed(getTotalStatsMap());
    }

    private void updateAttackSpeed(Map<String, Double> totalStats) {
        AttributeInstance attackSpeedAttr = this.bukkitPlayer.getAttribute(Attribute.ATTACK_SPEED);
        if (attackSpeedAttr != null) {
            ItemStack mainHand = this.bukkitPlayer.getInventory().getItemInMainHand();
            double bonusAtkSpeed = totalStats.getOrDefault("Tốc độ đánh", 0.0);
            attackSpeedAttr.setBaseValue(Math.max(0.0, computeFinalAttackSpeed(mainHand, bonusAtkSpeed)));
        }
    }

    public static double getFullChargeThreshold() {
        RPGCore plugin = RPGCore.getInstance();
        if (plugin != null && plugin.getConfig() != null) {
            return Math.max(0.50, Math.min(1.0, plugin.getConfig().getDouble("attack-speed.full-charge-threshold", 0.95)));
        }
        return 0.95;
    }

    public static double getMinChargeToHit() {
        RPGCore plugin = RPGCore.getInstance();
        if (plugin != null && plugin.getConfig() != null) {
            return Math.max(0.0, Math.min(1.0, plugin.getConfig().getDouble("attack-speed.min-charge-to-hit", 0.50)));
        }
        return 0.50;
    }

    /**
     * Kiểm tra & cập nhật nhịp ra đòn cho cả cận chiến lẫn đòn thường tầm xa.
     * Chế độ HYBRID (mặc định): dưới 50% hủy hit (không reset timer), 50%..95% trả đúng charge tuyến tính, >= 95% trả 1.0 (cho phép Crit).
     */
    public double consumeSwingCharge(ItemStack mainHand) {
        double bonusAtkSpeed = getTotalStatsMap().getOrDefault("Tốc độ đánh", 0.0);
        double aspd = computeFinalAttackSpeed(mainHand, bonusAtkSpeed);
        double intervalMs = 1000.0 / Math.max(0.1, aspd);

        long now = System.currentTimeMillis();
        double rawCharge = (this.lastAttackMs == 0L) ? 1.0 : ((now - this.lastAttackMs) / intervalMs);
        double charge = Math.min(1.0, Math.max(0.0, rawCharge));

        RPGCore plugin = RPGCore.getInstance();
        String mode = (plugin != null && plugin.getConfig() != null)
                ? plugin.getConfig().getString("attack-speed.enforce-mode", "HYBRID").toUpperCase(Locale.ROOT)
                : "HYBRID";
        double fullThreshold = getFullChargeThreshold();
        double minCharge = getMinChargeToHit();

        if (("HYBRID".equals(mode) || "BLOCK".equals(mode)) && charge < minCharge) {
            return -1.0; // Không reset lastAttackMs để bấm sớm không bị phạt lại từ đầu
        }

        this.lastAttackMs = now;
        if (charge >= fullThreshold) return 1.0;
        if ("SCALE".equals(mode)) return Math.max(0.20, charge);

        // HYBRID: charge^1.5 -> 50% sạc chỉ gây ~35.4% ST, 75% -> 65.0%, >= 95% -> 100% + Crit
        double exponent = (plugin != null && plugin.getConfig() != null)
                ? Math.max(1.0, plugin.getConfig().getDouble("attack-speed.partial-charge-exponent", 1.5))
                : 1.5;
        return Math.pow(charge, exponent);
    }

    public double getTotalMaxHealth() {
        double baseHp = this.currentClass != null ? this.currentClass.getMaxHealth() : 20.0;
        double levelBonus = this.bukkitPlayer.getLevel() * 50.0;
        double vitBonus = this.attributeData.getAttribute("VIT") * 25.0;

        RPGCore plugin = RPGCore.getInstance();
        FoodBuffManager foodManager = (plugin != null) ? plugin.getFoodBuffManager() : null;
        AlchemistBuffManager potionManager = (plugin != null) ? plugin.getAlchemistBuffManager() : null;
        UUID uuid = this.bukkitPlayer.getUniqueId();

        double equipHp = currentStats != null ? (currentStats.maxHealth * currentStats.hpMultiplier) : 0.0;
        double foodMaxHp = safeFoodBonus(foodManager, uuid, FoodBuffManager.StatType.MAX_HP);
        double potionFlatHp = safePotionBonus(potionManager, uuid, "Máu tối đa");

        double totalMaxHp = baseHp + levelBonus + vitBonus + equipHp + foodMaxHp + potionFlatHp;
        double classGlobalMultiplier = this.currentClass != null ? this.currentClass.getGlobalMaxHpMultiplier(this) : 0.0;
        double result = totalMaxHp * (1.0 + classGlobalMultiplier);

        return Double.isFinite(result) ? Math.max(1.0, result) : 20.0;
    }

    public double getRequiredExp() {
        int level = this.bukkitPlayer.getLevel();
        double baseExp = 300 + (level * 150) + (Math.pow(level, 3.0) * 1.5);
        double stageMultiplier = 1.0;

        if (level >= 16 && level < 22) stageMultiplier = 1.5;
        else if (level >= 22 && level < 32) stageMultiplier = 3.0;
        else if (level >= 32 && level < 50) stageMultiplier = 6.0;
        else if (level >= 50 && level < 75) stageMultiplier = 15.0;
        else if (level >= 75 && level < 101) stageMultiplier = 30.0;
        else if (level >= 101 && level < 150) stageMultiplier = 50.0;
        else if (level >= 150) stageMultiplier = 80.0;

        return baseExp * stageMultiplier;
    }

    public void addExp(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) return;
        this.currentExp += amount;
        double req;
        while ((req = getRequiredExp()) > 0.0 && this.currentExp >= req) {
            this.currentExp -= req;
            int newLevel = this.bukkitPlayer.getLevel() + 1;
            this.bukkitPlayer.setLevel(newLevel);
            this.attributeData.addUnspentAttrPoints(4);
            this.skillData.addSkillPoints(1);
            updateMaxStats();
            this.bukkitPlayer.sendMessage("§b§lLEVEL UP! §fBạn đã đạt cấp độ §e" + newLevel);
            this.bukkitPlayer.playSound(this.bukkitPlayer.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
        }
        updateExpBar();
    }

    public void updateExpBar() {
        double req = getRequiredExp();
        float progress = (req > 0.0 && Double.isFinite(this.currentExp)) ? (float) (this.currentExp / req) : 0.0f;
        this.bukkitPlayer.setExp(Math.max(0.0f, Math.min(0.999f, progress)));
    }

    public void loseDeathExp(double percentage) {
        if (this.currentExp <= 0) return;
        double lostAmount = this.currentExp * percentage;
        this.currentExp = Math.max(0, this.currentExp - lostAmount);
        updateExpBar();
        this.bukkitPlayer.sendMessage("§c§lBẠN ĐÃ TỬ VONG!");
        this.bukkitPlayer.sendMessage("§cHình phạt cấp độ > 20: Mất §e" + (int) lostAmount + " EXP §c(15% tiến độ).");
    }

    public void heal(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) return;
        if (!this.bukkitPlayer.isDead()) {
            if (StatusEffectManager.isHealingBlocked(this.bukkitPlayer)) {
                this.bukkitPlayer.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                        net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§cBạn đang bị vết thương sâu, không thể hồi phục!"));
                return;
            }

            AttributeInstance maxAttr = this.bukkitPlayer.getAttribute(Attribute.MAX_HEALTH);
            if (maxAttr == null) return;
            double newHp = Math.min(this.bukkitPlayer.getHealth() + amount, maxAttr.getValue());
            this.bukkitPlayer.setHealth(newHp);
        }
    }

    public void changeClass(RPGClass newClass) {
        if (newClass == null) return;

        boolean alreadyQuitOldClass = false;
        try {
            RPGClass oldClass = this.currentClass;
            boolean isDifferentClass = oldClass != null
                    && oldClass.getId() != null
                    && newClass.getId() != null
                    && !oldClass.getId().equalsIgnoreCase(newClass.getId());

            if (isDifferentClass) {
                // Móc vòng đời chung cho mọi Class (SummonerClass.onPlayerQuit() đã tự gọi clearAllPets())
                if (this.bukkitPlayer != null) {
                    try {
                        oldClass.onPlayerQuit(this.bukkitPlayer, this);
                    } catch (Exception ex) {
                        Bukkit.getLogger().warning("[RPGCore] Loi khi goi onPlayerQuit() cho class cu '" + oldClass.getId() + "': " + ex.getMessage());
                        ex.printStackTrace();
                    }
                }
                alreadyQuitOldClass = true;

                if (this.skillData != null) {
                    this.skillData.clearAllSkills();
                    this.skillData.clearAllBinds();
                }

                if (this.bukkitPlayer != null && this.bukkitPlayer.isOnline()) {
                    int currentLevel = this.bukkitPlayer.getLevel();
                    if (this.skillData != null) this.skillData.setSkillPoints(currentLevel);

                    String rawName = newClass.getDisplayName() != null ? newClass.getDisplayName() : newClass.getId();
                    String translatedClassName = ChatColor.translateAlternateColorCodes('&', rawName);
                    this.bukkitPlayer.sendMessage("§a§l[!] §fBạn đã chuyển sang Chức Nghiệp: §e" + translatedClassName);
                    this.bukkitPlayer.sendMessage("§b⟳ Toàn bộ Kỹ năng và Phím tắt đã được reset! Hoàn trả §e" + currentLevel + " SP§b.");
                }
            }

            if (newClass.getId() != null && newClass.getId().equalsIgnoreCase("mage")) {
                if (this.unlockedElements == null) {
                    this.unlockedElements = new ArrayList<>();
                }

                if (this.unlockedElements.isEmpty()) {
                    String[] availableElements = {"FIRE", "WATER", "WIND", "NATURE", "LIGHT", "DARK"};
                    java.util.Random rand = new java.util.Random();
                    int roll = rand.nextInt(100);
                    int amountToRoll;

                    if (roll < 1) amountToRoll = 6;
                    else if (roll < 3) amountToRoll = 5;
                    else if (roll < 8) amountToRoll = 4;
                    else if (roll < 18) amountToRoll = 3;
                    else if (roll < 50) amountToRoll = 2;
                    else amountToRoll = 1;

                    List<String> elementList = java.util.Arrays.asList(availableElements);
                    java.util.Collections.shuffle(elementList);
                    for (int i = 0; i < amountToRoll; i++) {
                        this.unlockedElements.add(elementList.get(i));
                    }

                    if (this.bukkitPlayer != null && this.bukkitPlayer.isOnline()) {
                        if (amountToRoll >= 4) {
                            Bukkit.broadcastMessage("§e§l[Máy Chủ] §fNgười chơi §a" + this.bukkitPlayer.getName() + " §fvừa thức tỉnh §d" + amountToRoll + " Nguyên Tố §fma thuật!");
                            this.bukkitPlayer.playSound(this.bukkitPlayer.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
                        } else {
                            this.bukkitPlayer.playSound(this.bukkitPlayer.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 0.5f);
                        }
                        this.bukkitPlayer.sendMessage("§d§l[Thức Tỉnh Nguyên Tố] §fMa lực của bạn cộng hưởng với: §a" + String.join(", ", this.unlockedElements));
                    }
                }
            }

            setClass(newClass, !alreadyQuitOldClass);

        } catch (Exception e) {
            Bukkit.getLogger().severe("[RPGCore] Loi nghiem trong khi doi Class cho nguoi choi " + (this.bukkitPlayer != null ? this.bukkitPlayer.getName() : "Unknown"));
            e.printStackTrace();
            if (this.bukkitPlayer != null && this.bukkitPlayer.isOnline()) {
                this.bukkitPlayer.sendMessage("§c§l[!] §cĐã xảy ra lỗi hệ thống khi chuyển Chức Nghiệp. Vui lòng báo cáo cho Admin!");
            }
        }
    }

    public void setClass(RPGClass newClass) {
        setClass(newClass, true);
    }

    private void setClass(RPGClass newClass, boolean quitOldClass) {
        if (newClass == null) return;

        try {
            // Đảm bảo cả nhánh đổi slot / gọi thẳng setClass() (hoặc changeClass lại đúng class cũ)
            // đều gọi onPlayerQuit() trước khi cleanUpClassData() xóa reservedResource = 0
            if (quitOldClass && this.currentClass != null && this.bukkitPlayer != null) {
                try {
                    this.currentClass.onPlayerQuit(this.bukkitPlayer, this);
                } catch (Exception ex) {
                    Bukkit.getLogger().warning("[RPGCore] Loi khi goi onPlayerQuit() cho class cu '" + this.currentClass.getId() + "': " + ex.getMessage());
                    ex.printStackTrace();
                }
            }

            cleanUpClassData();
            this.currentClass = newClass;
            this.currentResource = getTotalMaxResource();
            updateMaxStats();

            if (this.bukkitPlayer != null && this.bukkitPlayer.isOnline()) {
                Map<String, Double> totalStats = getTotalStatsMap();
                updateMoveSpeed(totalStats);
                updateAttackSpeed(totalStats);

                if (!this.bukkitPlayer.isDead()) {
                    double targetHealth = getTotalMaxHealth();
                    AttributeInstance maxHpAttr = this.bukkitPlayer.getAttribute(Attribute.MAX_HEALTH);
                    if (maxHpAttr != null) {
                        targetHealth = Math.min(targetHealth, maxHpAttr.getValue());
                    }
                    this.bukkitPlayer.setHealth(Math.max(0.1, targetHealth));
                }
            }
        } catch (Exception e) {
            Bukkit.getLogger().severe("[RPGCore] Khong the ap dung du lieu Class moi!");
            e.printStackTrace();
        }
    }

    public void setCurrentResource(double currentResource) {
        try {
            double safeVal = Double.isFinite(currentResource) ? currentResource : 0.0;
            this.currentResource = Math.max(0, Math.min(safeVal, getUsableMaxResource()));

            if (this.bukkitPlayer != null && this.bukkitPlayer.isOnline()) {
                RPGCore plugin = RPGCore.getInstance();
                if (plugin != null && plugin.getBossBarManager() != null) {
                    plugin.getBossBarManager().updateBars(this.bukkitPlayer, this);
                }
            }
        } catch (Exception e) {
            Bukkit.getLogger().warning("[RPGCore] Loi cap nhat tai nguyen (Mana/No) tren BossBar.");
            e.printStackTrace();
        }
    }

    public void cleanUpClassData() {
        if (this.bukkitPlayer == null || !this.bukkitPlayer.isOnline()) return;

        org.bukkit.plugin.Plugin plugin = RPGCore.getInstance();
        if (plugin != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.showPlayer(plugin, this.bukkitPlayer);
            }

            String[] keysToClear = {
                    // Nhóm dùng chung / khóa nội bộ Combat & Skill
                    "Is_Casting", "Is_Combo_Casting", "Skill_Just_Cast", "Skill_MoveSpeed_Bonus",
                    "Skill_Damage_Lock", "RPG_Crit_Hook_Lock", "RPG_Bypass_Damage", "RPG_Death_Save_IFrame",
                    // Nhóm Assassin (Thêm key Tàng hình vào để Task của kỹ năng tự động chết)
                    "Assassin_Stealth", "Assassin_Smoke_Bomb_Active", "Assassin_FatalBlow_Level",
                    "Assassin_Bloodlust_Value", "Active_Weapon_Enhancement", "Ghost_L_Blocker",
                    // Nhóm Mage
                    "Mage_Domain_Channeling", "Mage_Domain_Phase", "Light_Blink_Combo",
                    // Nhóm Summoner
                    "Resonance_Stats", "RPG_Absorption_Shield", "Light_Shield_Amount", "Hard_Shield_Active",
                    "Summoner_Pet",
                    // Nhóm Bard
                    "BARD_TONE_VISUALIZER", "BARD_AUTO_TONE_TASK", "BARD_TONES_LIST", "BARD_TONE_COUNT",
                    "PASSIVE_RUNNING_bard_maestro_journey", "BARD_PENDING_DIST"
            };

            for (String key : keysToClear) {
                if (this.bukkitPlayer.hasMetadata(key)) {
                    this.bukkitPlayer.removeMetadata(key, plugin);
                }
            }
        }

        for (PotionEffect effect : this.bukkitPlayer.getActivePotionEffects()) {
            this.bukkitPlayer.removePotionEffect(effect.getType());
        }

        this.bukkitPlayer.setAbsorptionAmount(0.0);
        CombatManager.cleanupPlayer(this.bukkitPlayer.getUniqueId());
        StatusEffectManager.cleanupPlayer(this.bukkitPlayer);

        this.reservedResource = 0;
        this.currentResource = 0;
        this.lastAttackMs = 0L;
    }

    public double getTotalMaxResource() {
        double baseRes = this.currentClass != null ? this.currentClass.getMaxResource() : 100.0;

        boolean isMana = this.currentClass != null && this.currentClass.getResourceType().name().equals("MANA");
        boolean isRage = this.currentClass != null && this.currentClass.getResourceType().name().equals("RAGE");

        double attrBonus;
        if (isMana) {
            attrBonus = this.attributeData.getAttribute("INT") * 1.0;
        } else if (isRage) {
            attrBonus = this.attributeData.getAttribute("STR") * 0.5;
        } else {
            attrBonus = this.attributeData.getAttribute("STR") * 1.0;
        }
        double bonusFromPassives = getTotalStatsMap().getOrDefault("Năng lượng tối đa", 0.0);

        return baseRes + attrBonus + bonusFromPassives;
    }

    public double getReservedResource() { return this.reservedResource; }

    public void addReservedResource(double amount) {
        if (!Double.isFinite(amount)) return;
        this.reservedResource += amount;
        setCurrentResource(this.currentResource);
    }

    public void freeReservedResource(double amount) {
        if (!Double.isFinite(amount)) return;
        this.reservedResource = Math.max(0, this.reservedResource - amount);
    }

    public double getUsableMaxResource() {
        return Math.max(0, getTotalMaxResource() - this.reservedResource);
    }

    public List<String> getUnlockedElements() { return unlockedElements; }
    public void setUnlockedElements(List<String> elements) {
        this.unlockedElements = (elements != null) ? elements : new ArrayList<>();
    }
    public void addElement(String element) {
        if (element == null) return;
        if (this.unlockedElements == null) this.unlockedElements = new ArrayList<>();
        String upper = element.toUpperCase(Locale.ROOT);
        if (!this.unlockedElements.contains(upper)) {
            this.unlockedElements.add(upper);
        }
    }
    public boolean hasElement(String element) {
        if (element == null || this.unlockedElements == null) return false;
        return this.unlockedElements.contains(element.toUpperCase(Locale.ROOT));
    }

    private ItemStack[] trinkets = new ItemStack[4];

    public ItemStack[] getTrinkets() { return trinkets; }
    public ItemStack getTrinket(int index) {
        if (index < 0 || index >= this.trinkets.length) return null;
        return trinkets[index];
    }
    public void setTrinket(int index, ItemStack item) {
        if (index < 0 || index >= this.trinkets.length) return;
        this.trinkets[index] = item;
        updateEquipmentStats();
    }

    /** 0..3: giáp | 4: tay chính | 5: tay phụ (chỉ nhận Round Shield) | 6..9: trinket */
    private ItemStack[] getAllEquippedItems() {
        ItemStack[] armor = bukkitPlayer.getInventory().getArmorContents();
        ItemStack mainHand = bukkitPlayer.getInventory().getItemInMainHand();
        ItemStack offHand = bukkitPlayer.getInventory().getItemInOffHand();

        ItemStack[] allEquips = new ItemStack[10];
        System.arraycopy(armor, 0, allEquips, 0, 4);
        allEquips[4] = mainHand;
        allEquips[5] = offHand;
        System.arraycopy(this.trinkets, 0, allEquips, 6, 4);

        return allEquips;
    }

    public boolean hasSetBonus(String lineage, int requiredPieces) {
        if (lineage == null || this.currentStats == null || this.currentStats.setCounts == null) return false;
        return this.currentStats.setCounts.getOrDefault(lineage.toLowerCase(Locale.ROOT), 0) >= requiredPieces;
    }

    public boolean isSwitchingSlot() { return this.switchingSlot; }
    public void setSwitchingSlot(boolean switchingSlot) { this.switchingSlot = switchingSlot; }

    public int getActiveSlot() { return this.activeSlot; }
    public void setActiveSlot(int activeSlot) { this.activeSlot = Math.max(1, activeSlot); }

    public long getLastSlotSwitch() { return this.lastSlotSwitch; }
    public void setLastSlotSwitch(long lastSlotSwitch) { this.lastSlotSwitch = lastSlotSwitch; }
}