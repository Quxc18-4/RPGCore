package vn.minecraft.rPGCore.commands;

import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil.WeaponType;
import vn.minecraft.rPGCore.managers.TrinketGenerator;

import java.util.*;

public class EquipmentCommand implements CommandExecutor, TabCompleter {

    private static final Object[][] TIERS = {
            {"§7", "common", 1.0}, {"§a", "uncommon", 1.2}, {"§b", "rare", 1.5}, {"§5", "epic", 1.8},
            {"§d", "mythical", 2.2}, {"§6", "heroic", 2.8}, {"§c", "legendary", 3.5}, {"§e", "divine", 5.0}
    };

    // Trọng số rớt Tier: Common(5000), Uncommon(2500), Rare(1000), Epic(400), Mythical(150), Heroic(50), Legendary(10), Divine(5)
    private static final int[] TIER_WEIGHTS = { 5000, 2500, 1000, 400, 150, 50, 10, 5 };

    private static final Object[][] QUALITY_DB = {
            {new String[]{"Rusty", "Broken", "Ruined", "Chipped"}, 0.40, 0.70, 100},
            {new String[]{"Old", "Worn", "Dull", "Faded"}, 0.60, 0.85, 80},
            {new String[]{"Normal", "Standard", "Decent", "Common"}, 0.80, 1.00, 60},
            {new String[]{"Fine", "Polished", "Refined", "Sturdy"}, 0.90, 1.05, 40},
            {new String[]{"Reinforced", "Flawless", "Exceptional", "Immaculate"}, 0.95, 1.10, 20},
            {new String[]{"Masterwork", "Heroic", "Glorious", "Majestic"}, 1.00, 1.15, 10},
            {new String[]{"Legendary", "Exquisite", "Perfect", "Peerless"}, 1.05, 1.15, 5},
            {new String[]{"Divine", "Godly", "Ascended", "Transcendent"}, 1.10, 1.20, 2}
    };

    private static final List<String> VALID_CLASSES = Arrays.asList("warrior", "archer", "mage", "assassin", "summoner", "reaper", "tanker", "bard");
    private static final List<String> ALLOWED_CLASS_ARGS = Arrays.asList("warrior", "archer", "mage", "assassin", "summoner", "reaper", "tanker", "bard", "all");
    private static final WeaponType[] UNIVERSAL_WEAPON_POOL = {
            WeaponType.SHORT_SWORD, WeaponType.KNIFE, WeaponType.BATTLE_AXE, WeaponType.APPRENTICE_WAND,
            WeaponType.ROPE_WHIP, WeaponType.SHORTBOW, WeaponType.LIGHT_CROSSBOW, WeaponType.SICKLE,
            WeaponType.ROUND_SHIELD, WeaponType.SPEAR, WeaponType.MACE, WeaponType.TRIDENT, WeaponType.FISHING_ROD
    };
    private static final List<String> VALID_TIERS = Arrays.asList("common", "uncommon", "rare", "epic", "mythical", "heroic", "legendary", "divine");
    private static final List<String> ALL_LINEAGES = Arrays.asList("vampiric", "experienced", "hunter", "magical", "giant", "armored", "scavenger", "swift", "shattering");
    private static final List<String> WEAPON_LINEAGES = Arrays.asList("vampiric", "experienced", "hunter", "magical", "scavenger", "swift", "shattering");

    private static final Object[][] RANDOM_STATS_DB = {
            {"Tỉ lệ chí mạng", 100, 50}, {"Sát thương chí mạng", 0, 50}, {"Tỉ lệ xuyên giáp", 80, 30},
            {"Tỉ lệ xuyên kháng phép", 80, 30}, {"Tỉ lệ hút máu", 50, 15}, {"Tỉ lệ hút máu phép", 50, 15},
            {"Tỉ lệ đỡ đòn", 50, 60}, {"Tỉ lệ né tránh", 50, 60}, {"Tỉ lệ hồi phục", 0, 100},
            {"Tốc độ đánh", 100, 40}, {"Giảm hồi chiêu", 40, 10}, {"Tốc độ di chuyển", 0, 80},
            {"Kháng hiệu ứng", 80, 30}, {"Tỉ lệ Giáp", 0, 40}, {"Tỉ lệ Kháng phép", 0, 40},
            {"Nhận Kinh nghiệm", 0, 60}, {"Tỉ lệ rớt đồ", 0, 50}, {"Hồi Năng lượng", 0, 70}
    };

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) return true;
        Player player = (Player) sender;
        if (!player.hasPermission("rpgcore.admin")) return true;

        if (args.length < 3 || !args[0].equalsIgnoreCase("roll")) {
            player.sendMessage("§eCú pháp: /eq roll <weapon|armor|ring|necklace|bracelet> <level> [class|all] [wt:<weapon_type>] [tier] [lineage] [sub:X] [set:1|2|3|4] [quality:0-7] [num:X]");
            return true;
        }

        try {
            String type = args[1].toLowerCase();
            int level = Integer.parseInt(args[2]);

            String inputClass = null;
            String inputWeaponType = null;
            int inputTier = -1;
            String inputLineage = null;
            int inputSubStats = -1;
            int inputArmorPiece = -1;
            int inputQuality = -1;
            int amount = 1;

            for (int i = 3; i < args.length; i++) {
                String arg = args[i].toLowerCase();
                if (arg.startsWith("sub:")) inputSubStats = Integer.parseInt(arg.substring(4));
                else if (arg.startsWith("set:")) inputArmorPiece = Integer.parseInt(arg.substring(4));
                else if (arg.startsWith("num:")) amount = Integer.parseInt(arg.substring(4));
                else if (arg.startsWith("wt:")) {
                    String wtId = arg.substring(3);
                    if (WeaponType.byId(wtId) == null) {
                        player.sendMessage("§cWeaponType không hợp lệ: " + wtId + " (dùng Tab sau wt: để xem danh sách).");
                        return true;
                    }
                    inputWeaponType = wtId;
                } else if (arg.startsWith("quality:")) {
                    int q = Integer.parseInt(arg.substring(8));
                    if (q < 0 || q >= QUALITY_DB.length) {
                        player.sendMessage("§cQuality không hợp lệ! Nhập từ 0 đến " + (QUALITY_DB.length - 1) + " (0 = Rusty, 1 = Old, ..., 7 = Divine).");
                        return true;
                    }
                    inputQuality = q;
                } else if (ALLOWED_CLASS_ARGS.contains(arg)) inputClass = arg;
                else if (VALID_TIERS.contains(arg)) inputTier = VALID_TIERS.indexOf(arg);
                else if (ALL_LINEAGES.contains(arg)) inputLineage = arg;
            }

            boolean isTrinket = type.equals("ring") || type.equals("necklace") || type.equals("bracelet");

            for (int n = 0; n < amount; n++) {
                ItemStack item;
                if (isTrinket) {
                    item = TrinketGenerator.createTrinket(type, level, inputLineage, inputTier, inputSubStats, inputQuality);
                } else {
                    item = createGachaItem(type, level, inputClass, inputTier, inputLineage, inputSubStats, inputArmorPiece, inputQuality, inputWeaponType);
                }
                player.getInventory().addItem(item);
            }
            player.sendMessage("§aĐã roll thành công " + amount + " trang bị!");
        } catch (Exception e) {
            player.sendMessage("§cLỗi cú pháp! Vui lòng nhập đúng format.");
        }
        return true;
    }

    // =========================================================================
    // API CÔNG KHAI (GIỮ OVERLOAD 7 & 8 THAM SỐ ĐỂ TƯƠNG THÍCH NGƯỢC)
    // =========================================================================
    public static ItemStack createGachaItem(String type, int level, String inputClass, int inputTier, String inputLineage, int inputSubStats, int inputArmorPiece) {
        return createGachaItem(type, level, inputClass, inputTier, inputLineage, inputSubStats, inputArmorPiece, -1, null);
    }

    public static ItemStack createGachaItem(String type, int level, String inputClass, int inputTier, String inputLineage, int inputSubStats, int inputArmorPiece, int inputQuality) {
        return createGachaItem(type, level, inputClass, inputTier, inputLineage, inputSubStats, inputArmorPiece, inputQuality, null);
    }

    public static ItemStack createGachaItem(String type, int level, String inputClass, int inputTier, String inputLineage, int inputSubStats, int inputArmorPiece, int inputQuality, String inputWeaponType) {
        Random rand = new Random();
        boolean isWeapon = type.equals("weapon");

        // Nếu chỉ định wt:<weapon_type>, đồng bộ luôn classReq theo WeaponType đó
        WeaponType forcedWt = isWeapon ? WeaponType.byId(inputWeaponType) : null;
        String rpgClass;
        if (forcedWt != null) {
            rpgClass = forcedWt.classReq;
        } else if (inputClass != null) {
            rpgClass = inputClass.toLowerCase();
        } else {
            rpgClass = VALID_CLASSES.get(rand.nextInt(VALID_CLASSES.size()));
        }

        int tierIndex = inputTier;
        if (tierIndex == -1) {
            int totalWeight = 0;
            for (int w : TIER_WEIGHTS) totalWeight += w;
            int roll = rand.nextInt(totalWeight);
            int currentWeightRoll = 0;
            for (int i = 0; i < TIER_WEIGHTS.length; i++) {
                currentWeightRoll += TIER_WEIGHTS[i];
                if (roll < currentWeightRoll) {
                    tierIndex = i;
                    break;
                }
            }
            if (tierIndex == -1) tierIndex = 0;
        } else {
            tierIndex = Math.min(TIERS.length - 1, Math.max(0, tierIndex));
        }

        int subStats = inputSubStats != -1 ? inputSubStats : getSubStatsCount(tierIndex, rand);
        int armorPiece = inputArmorPiece != -1 ? inputArmorPiece : rand.nextInt(4) + 1;

        // Xác định material & WeaponType trước để cho phép khiên roll dòng dõi giant/armored
        Material mat;
        String baseItemName;
        WeaponType weaponType = null;
        if (isWeapon) {
            Object[] weaponData = generateWeaponData(rpgClass, tierIndex, rand, forcedWt);
            mat = (Material) weaponData[0];
            weaponType = (WeaponType) weaponData[1];
            baseItemName = weaponType.displayName;
        } else {
            Object[] armorData = generateArmorMaterial(armorPiece, tierIndex);
            mat = (Material) armorData[0];
            baseItemName = (String) armorData[1];
        }

        boolean isShield = isWeapon && "shield".equals(weaponType.family);
        boolean allowTankLineage = !isWeapon || isShield;

        String lineage = inputLineage;
        if (lineage == null) {
            List<String> pool = allowTankLineage ? ALL_LINEAGES : WEAPON_LINEAGES;
            lineage = pool.get(rand.nextInt(pool.size()));
        } else if (!allowTankLineage && (lineage.equals("giant") || lineage.equals("armored"))) {
            lineage = WEAPON_LINEAGES.get(rand.nextInt(WEAPON_LINEAGES.size()));
        }

        String tierColor = (String) TIERS[tierIndex][0];
        double tierMulti = (double) TIERS[tierIndex][2];

        // Gacha Quality (hỗ trợ ép cố định quality:0-7)
        Object[] chosenQuality;
        if (inputQuality >= 0 && inputQuality < QUALITY_DB.length) {
            chosenQuality = QUALITY_DB[inputQuality];
        } else {
            int totalQualityWeight = 0;
            for (Object[] q : QUALITY_DB) totalQualityWeight += (int) q[3];
            int qualityRoll = rand.nextInt(totalQualityWeight);
            int currentWeight = 0;
            chosenQuality = QUALITY_DB[0];
            for (Object[] q : QUALITY_DB) {
                currentWeight += (int) q[3];
                if (qualityRoll < currentWeight) { chosenQuality = q; break; }
            }
        }

        String[] qualityNames = (String[]) chosenQuality[0];
        String qualityName = qualityNames[rand.nextInt(qualityNames.length)];
        double minVar = (double) chosenQuality[1];
        double maxVar = (double) chosenQuality[2];
        double qualityMod = minVar + (rand.nextDouble() * (maxVar - minVar));

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(tierColor + "§l" + qualityName + " " + capitalize(lineage) + " " + baseItemName);

        String classDisplay = (isWeapon && !weaponType.isUniversal()) ? capitalize(weaponType.classReq) : "Tất cả";
        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add("§8▶ Thuộc class: §f" + classDisplay);
        lore.add("§8▶ Yêu cầu cấp độ: " + level);
        lore.add("");

        lore.add(tierColor + "§l✦ Chỉ số chính:");
        int maxDurability;

        if (isWeapon) {
            if (isShield) {
                double baseDef = level * 1.5 * tierMulti * qualityMod * weaponType.baseDmgMulti;
                double finalArmor = (baseDef / 2.0) * (0.85 + (rand.nextDouble() * 0.30));
                double finalMR = (baseDef / 2.0) * (0.85 + (rand.nextDouble() * 0.30));
                lore.add("§7 - Giáp: §f+" + Math.max(1L, Math.round(finalArmor)));
                lore.add("§7 - Kháng phép: §b+" + Math.max(1L, Math.round(finalMR)));
                maxDurability = (int) (2500 * (tierMulti * 0.3 + qualityMod * 0.7));
            } else {
                double baseAtk = level * 4.5 * tierMulti * qualityMod * weaponType.baseDmgMulti;
                double minAtk = baseAtk * 0.75;
                double maxAtk = baseAtk * 1.25;
                boolean isMagicWeapon = "magic".equals(weaponType.dmgType);
                String dmgType = isMagicWeapon ? "Sát thương phép thuật" : "Sát thương vật lý";
                lore.add("§7 - " + dmgType + ": §f" + String.format("%.1f", minAtk) + " §8~ §f" + String.format("%.1f", maxAtk));
                maxDurability = (int) (1500 * (tierMulti * 0.3 + qualityMod * 0.7));
            }
        } else {
            double baseHp = level * 15 * tierMulti * qualityMod;
            double baseDef = level * 1.5 * tierMulti * qualityMod;
            double finalHp = baseHp * (0.85 + (rand.nextDouble() * 0.30));
            lore.add("§7 - Máu tối đa: §a+" + Math.round(finalHp));

            int armorType = rand.nextInt(3);
            if (armorType == 0) {
                double finalArmor = baseDef * (0.85 + (rand.nextDouble() * 0.30));
                lore.add("§7 - Giáp: §f+" + Math.round(finalArmor));
            } else if (armorType == 1) {
                double finalMR = baseDef * (0.85 + (rand.nextDouble() * 0.30));
                lore.add("§7 - Kháng phép: §b+" + Math.round(finalMR));
            } else {
                double finalArmor = (baseDef / 2.0) * (0.85 + (rand.nextDouble() * 0.30));
                double finalMR = (baseDef / 2.0) * (0.85 + (rand.nextDouble() * 0.30));
                lore.add("§7 - Giáp: §f+" + Math.round(finalArmor));
                lore.add("§7 - Kháng phép: §b+" + Math.round(finalMR));
            }
            maxDurability = (int) (2500 * (tierMulti * 0.3 + qualityMod * 0.7));
        }

        lore.add("§7 - Độ bền: §a" + maxDurability + "§8/§a" + maxDurability);
        lore.add("§7 - Cơ hội bảo vệ: §e3§8/§e3");
        lore.add("");

        double levelFactor = Math.min(level, 100) / 100.0;
        double tierFactor = (double) tierIndex / (TIERS.length - 1);
        double qualityFactor = (qualityMod - 0.4) / (1.2 - 0.4);
        double powerRating = (levelFactor * 0.45) + (tierFactor * 0.35) + (qualityFactor * 0.20);
        double statMulti = 1.0 + (14.0 * powerRating);

        lore.add(tierColor + "§l✦ Thuộc tính Dòng dõi (" + capitalize(lineage) + "):");
        List<String> excludedStats = applyLineageStats(lore, lineage.toLowerCase(), statMulti);
        lore.add("");

        if (subStats > 0) {
            lore.add("§d§l✦ Thuộc tính Phụ:");
            List<Integer> availableIndices = new ArrayList<>();
            for (int i = 0; i < RANDOM_STATS_DB.length; i++) {
                String statName = (String) RANDOM_STATS_DB[i][0];
                if (!excludedStats.contains(statName)) availableIndices.add(i);
            }

            List<Integer> selectedIndices = new ArrayList<>();
            int actualSubStats = Math.min(subStats, availableIndices.size());
            List<String> preferredStats = getPreferredStats(lineage.toLowerCase());

            // Tier càng cao, Bể roll càng bị ép chặt vào Lineage
            // Tier 0 (x2 Trọng số) -> Tier 7 (x16 Trọng số)
            int synergyBoost = 2 + (tierIndex * 2);

            for (int i = 0; i < actualSubStats; i++) {
                int totalWeight = 0;

                for (int index : availableIndices) {
                    String statName = (String) RANDOM_STATS_DB[index][0];
                    int baseWeight = (int) RANDOM_STATS_DB[index][2];
                    if (preferredStats.contains(statName)) baseWeight *= synergyBoost;
                    totalWeight += baseWeight;
                }

                int roll = rand.nextInt(totalWeight);
                int currentWeightRoll = 0;
                int chosenIndex = -1;

                for (int j = 0; j < availableIndices.size(); j++) {
                    int index = availableIndices.get(j);
                    String statName = (String) RANDOM_STATS_DB[index][0];
                    int baseWeight = (int) RANDOM_STATS_DB[index][2];
                    if (preferredStats.contains(statName)) baseWeight *= synergyBoost;

                    currentWeightRoll += baseWeight;
                    if (roll < currentWeightRoll) {
                        chosenIndex = index;
                        availableIndices.remove(j);
                        break;
                    }
                }
                if (chosenIndex != -1) selectedIndices.add(chosenIndex);
            }

            Collections.sort(selectedIndices);
            for (int index : selectedIndices) {
                String statName = (String) RANDOM_STATS_DB[index][0];
                double value = ((0.5 + rand.nextDouble() * 1.25) * statMulti) * 0.75;
                lore.add("§7 - " + statName + ": §e+" + String.format("%.1f", value) + "%");
            }
            lore.add("");
        }

        if (!isWeapon) {
            applySetBonus(lore, lineage.toLowerCase());
            lore.add("");
        }

        // Gắn modifier tốc đánh trung lập 0.0 để ghi đè tốc đánh mặc định của vật liệu Vanilla
        // (Rìu -3.0, Chùy -3.4, Kiếm -2.4...), nhường quyền điều khiển cho RPGPlayer.updateAttackSpeed()
        if (isWeapon && EquipmentTagUtil.KEY_NEUTRAL_ASPD != null) {
            AttributeModifier neutralSpeedMod = new AttributeModifier(
                    EquipmentTagUtil.KEY_NEUTRAL_ASPD,
                    0.0,
                    AttributeModifier.Operation.ADD_NUMBER,
                    EquipmentSlotGroup.MAINHAND
            );
            meta.addAttributeModifier(Attribute.ATTACK_SPEED, neutralSpeedMod);
        }

        // Gắn thẻ PDC chuẩn hóa cho hệ thống dùng chéo & Thành Thạo
        if (isWeapon) {
            EquipmentTagUtil.applyWeaponTags(meta, weaponType, level);
        } else {
            EquipmentTagUtil.applyNonWeaponTags(meta, "armor", "all", level);
        }

        meta.setUnbreakable(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ATTRIBUTES);
        meta.setLore(lore);
        item.setItemMeta(meta);

        return item;
    }

    private static List<String> applyLineageStats(List<String> lore, String lineage, double statMulti) {
        List<String> excluded = new ArrayList<>();
        switch (lineage) {
            case "vampiric":
                lore.add("§c - Tỉ lệ hút máu: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                lore.add("§c - Tỉ lệ hút máu phép: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tỉ lệ hút máu", "Tỉ lệ hút máu phép")); break;
            case "experienced":
                lore.add("§b - Nhận Kinh nghiệm: +" + String.format("%.1f", 2.5 * statMulti) + "%");
                lore.add("§b - Tỉ lệ rớt đồ: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Nhận Kinh nghiệm", "Tỉ lệ rớt đồ")); break;
            case "hunter":
                lore.add("§e - Tỉ lệ chí mạng: +" + String.format("%.1f", 1.0 * statMulti) + "%");
                lore.add("§e - Sát thương chí mạng: +" + String.format("%.1f", 4.0 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tỉ lệ chí mạng", "Sát thương chí mạng")); break;
            case "magical":
                lore.add("§9 - Hồi Năng lượng: +" + String.format("%.1f", 2.5 * statMulti) + "%");
                lore.add("§9 - Giảm hồi chiêu: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Hồi Năng lượng", "Giảm hồi chiêu")); break;
            case "giant":
                lore.add("§a - Máu tối đa: +" + String.format("%.1f", 2.5 * statMulti) + "%");
                lore.add("§a - Tỉ lệ hồi phục: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Máu tối đa", "Tỉ lệ hồi phục")); break;
            case "armored":
                lore.add("§6 - Tỉ lệ Giáp: +" + String.format("%.1f", 2.0 * statMulti) + "%");
                lore.add("§6 - Tỉ lệ Kháng phép: +" + String.format("%.1f", 2.0 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tỉ lệ Giáp", "Tỉ lệ Kháng phép")); break;
            case "scavenger":
                lore.add("§e - Tỉ lệ rớt đồ: +" + String.format("%.1f", 2.0 * statMulti) + "%");
                lore.add("§e - Tốc độ di chuyển: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tỉ lệ rớt đồ", "Tốc độ di chuyển")); break;
            case "swift":
                lore.add("§f - Tốc độ di chuyển: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                lore.add("§f - Kháng hiệu ứng: +" + String.format("%.1f", 1.5 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tốc độ di chuyển", "Kháng hiệu ứng")); break;
            case "shattering":
                lore.add("§4 - Tỉ lệ xuyên giáp: +" + String.format("%.1f", 2.0 * statMulti) + "%");
                lore.add("§4 - Tỉ lệ xuyên kháng phép: +" + String.format("%.1f", 2.0 * statMulti) + "%");
                excluded.addAll(Arrays.asList("Tỉ lệ xuyên giáp", "Tỉ lệ xuyên kháng phép")); break;
        }
        return excluded;
    }

    private static void applySetBonus(List<String> lore, String lineage) {
        switch (lineage) {
            case "vampiric":
                lore.add("§8[Set 3 mảnh]: +15% Hút máu và Hút máu phép");
                lore.add("§8[Set 4 mảnh]: Hút máu dư chuyển thành Máu ảo (Tối đa 30% Máu tối đa)"); break;
            case "experienced":
                lore.add("§8[Set 3 mảnh]: +20% Kinh nghiệm nhận được");
                lore.add("§8[Set 4 mảnh]: Khi nhặt đồ có 5% rơi ra thêm Xu ngẫu nhiên"); break;
            case "hunter":
                lore.add("§8[Set 3 mảnh]: +10% Tỉ lệ chí mạng");
                lore.add("§8[Set 4 mảnh]: Đòn bạo kích tăng 15% Tốc chạy trong 3 giây"); break;
            case "magical":
                lore.add("§8[Set 3 mảnh]: +25% Tốc độ hồi Năng lượng");
                lore.add("§8[Set 4 mảnh]: Kỹ năng tiêu hao giảm 20% Năng lượng"); break;
            case "giant":
                lore.add("§8[Set 3 mảnh]: +20% Máu tối đa");
                lore.add("§8[Set 4 mảnh]: Đứng yên 3s sẽ tự động hồi 2% Máu/s"); break;
            case "armored":
                lore.add("§8[Set 3 mảnh]: +20% Tỉ lệ Giáp và Kháng Phép");
                lore.add("§8[Set 4 mảnh]: Chặn 1 đòn sát thương chí mạng mỗi 30 giây"); break;
            case "scavenger":
                lore.add("§8[Set 3 mảnh]: +25% Tỉ lệ rớt đồ");
                lore.add("§8[Set 4 mảnh]: Có 10% tỉ lệ x2 số lượng vật phẩm nhặt được"); break;
            case "swift":
                lore.add("§8[Set 3 mảnh]: +15% Kháng hiệu ứng");
                lore.add("§8[Set 4 mảnh]: Miễn nhiễm hoàn toàn với Trói Chân và Làm Chậm"); break;
            case "shattering":
                lore.add("§8[Set 3 mảnh]: +15% Xuyên Giáp và Xuyên Kháng Phép");
                lore.add("§8[Set 4 mảnh]: Gây thêm 10% Sát thương chuẩn"); break;
        }
    }

    private static Object[] generateWeaponData(String rpgClass, int tier, Random rand, WeaponType forcedWt) {
        String[] prefixes = {"WOODEN_", "STONE_", "COPPER_", "IRON_", "GOLDEN_", "DIAMOND_", "NETHERITE_", "NETHERITE_"};
        String prefix = prefixes[Math.min(prefixes.length - 1, Math.max(0, tier))];

        WeaponType wt;
        if (forcedWt != null) {
            wt = forcedWt;
        } else {
            switch (rpgClass) {
                case "archer":   wt = rand.nextBoolean() ? WeaponType.LONGBOW : WeaponType.WAR_CROSSBOW; break;
                case "mage":     wt = WeaponType.ARCANE_STAFF; break;
                case "summoner": wt = WeaponType.SPIRIT_WHIP; break;
                case "assassin": wt = WeaponType.STILETTO; break;
                case "reaper":   wt = WeaponType.SOUL_SCYTHE; break;
                case "bard":     wt = WeaponType.FLUTE; break;
                case "warrior":  wt = rand.nextBoolean() ? WeaponType.BROADSWORD : WeaponType.GREATSWORD; break;
                case "tanker":   wt = rand.nextBoolean() ? WeaponType.TOWER_SHIELD : WeaponType.GREATSHIELD; break;
                case "all":      wt = UNIVERSAL_WEAPON_POOL[rand.nextInt(UNIVERSAL_WEAPON_POOL.length)]; break;
                default:         wt = WeaponType.SHORT_SWORD; break;
            }
        }

        Material mat = switch (wt) {
            case LONGBOW, SHORTBOW -> Material.BOW;
            case WAR_CROSSBOW, LIGHT_CROSSBOW -> Material.CROSSBOW;
            case ARCANE_STAFF, APPRENTICE_WAND -> rand.nextBoolean() ? Material.STICK : Material.BLAZE_ROD;
            case SPIRIT_WHIP, ROPE_WHIP -> Material.LEAD;
            case STILETTO, KNIFE -> Material.SHEARS;
            case SOUL_SCYTHE, SICKLE -> Material.valueOf(prefix + "HOE");
            case FLUTE, BATTLE_AXE -> Material.valueOf(prefix + "AXE");
            case BROADSWORD, GREATSWORD, SHORT_SWORD -> Material.valueOf(prefix + "SWORD");
            case TOWER_SHIELD, GREATSHIELD, ROUND_SHIELD -> Material.SHIELD;
            case MACE -> Material.MACE;
            case TRIDENT -> Material.TRIDENT;
            case FISHING_ROD -> Material.FISHING_ROD;
            case SPEAR -> {
                // Kiểm tra tên enum chính xác trong Paper 1.21.11 JAR (vd COPPER_SPEAR, IRON_SPEAR...)
                Material spearMat = Material.matchMaterial(prefix + "SPEAR");
                if (spearMat == null) spearMat = Material.matchMaterial("IRON_SPEAR");
                yield spearMat != null ? spearMat : Material.TRIDENT;
            }
        };
        return new Object[]{mat, wt};
    }

    private static Object[] generateArmorMaterial(int piece, int tier) {
        String[] matPrefixes = {"LEATHER_", "COPPER_", "CHAINMAIL_", "IRON_", "GOLDEN_", "DIAMOND_", "NETHERITE_", "NETHERITE_"};
        String prefix = matPrefixes[tier];
        Material mat; String name;
        switch (piece) {
            case 1: mat = Material.valueOf(prefix + "HELMET"); name = "Helmet"; break;
            case 3: mat = Material.valueOf(prefix + "LEGGINGS"); name = "Leggings"; break;
            case 4: mat = Material.valueOf(prefix + "BOOTS"); name = "Boots"; break;
            default: mat = Material.valueOf(prefix + "CHESTPLATE"); name = "Chestplate"; break;
        }
        return new Object[]{mat, name};
    }

    private static String capitalize(String str) {
        return str == null || str.isEmpty() ? str : str.substring(0, 1).toUpperCase() + str.substring(1).toLowerCase();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        String current = args.length > 0 ? args[args.length - 1].toLowerCase() : "";

        if (args.length == 2) {
            for (String opt : Arrays.asList("weapon", "armor", "ring", "necklace", "bracelet")) {
                if (opt.startsWith(current)) completions.add(opt);
            }
        } else if (args.length == 3) {
            for (String opt : Arrays.asList("1", "10", "50", "100")) {
                if (opt.startsWith(current)) completions.add(opt);
            }
        } else if (args.length >= 4) {
            if (current.startsWith("quality:")) {
                for (int i = 0; i < QUALITY_DB.length; i++) {
                    String opt = "quality:" + i;
                    if (opt.startsWith(current)) completions.add(opt);
                }
                return completions;
            }
            if (current.startsWith("wt:")) {
                for (WeaponType wt : WeaponType.values()) {
                    String opt = "wt:" + wt.id;
                    if (opt.startsWith(current)) completions.add(opt);
                }
                return completions;
            }

            List<String> allOptions = new ArrayList<>();
            allOptions.addAll(ALLOWED_CLASS_ARGS);
            allOptions.addAll(VALID_TIERS);
            allOptions.addAll(ALL_LINEAGES);
            for (int i = 0; i < QUALITY_DB.length; i++) allOptions.add("quality:" + i);
            for (WeaponType wt : WeaponType.values()) allOptions.add("wt:" + wt.id);

            for (String opt : allOptions) {
                if (current.isEmpty() || opt.startsWith(current)) completions.add(opt);
            }
        }
        return completions;
    }

    private static List<String> getPreferredStats(String lineage) {
        switch (lineage.toLowerCase()) {
            case "vampiric": return Arrays.asList("Tỉ lệ hồi phục", "Tỉ lệ Giáp", "Tỉ lệ Kháng phép");
            case "experienced": return Arrays.asList("Tốc độ di chuyển", "Giảm hồi chiêu", "Hồi Năng lượng");
            case "hunter": return Arrays.asList("Tốc độ đánh", "Tỉ lệ xuyên giáp", "Sát thương chí mạng");
            case "magical": return Arrays.asList("Hồi Năng lượng", "Giảm hồi chiêu", "Tỉ lệ xuyên kháng phép");
            case "giant": return Arrays.asList("Tỉ lệ đỡ đòn", "Kháng hiệu ứng", "Tỉ lệ Kháng phép");
            case "armored": return Arrays.asList("Tỉ lệ đỡ đòn", "Kháng hiệu ứng", "Tỉ lệ Giáp");
            case "scavenger": return Arrays.asList("Tỉ lệ né tránh", "Nhận Kinh nghiệm", "Tốc độ di chuyển", "Hồi Năng lượng");
            case "swift": return Arrays.asList("Tỉ lệ né tránh", "Tốc độ đánh", "Giảm hồi chiêu", "Tỉ lệ chí mạng");
            case "shattering": return Arrays.asList("Tỉ lệ chí mạng", "Tỉ lệ xuyên giáp", "Sát thương chí mạng");
            default: return new ArrayList<>();
        }
    }

    private static int getSubStatsCount(int tierIndex, Random rand) {
        int[][] chances = {
                {60, 30, 9, 1, 0},   // 0: Common (Max 4, tỉ lệ ra 4 cực thấp 1%)
                {40, 40, 15, 5, 0},  // 1: Uncommon
                {20, 45, 25, 10, 0}, // 2: Rare
                {5,  35, 40, 20, 0}, // 3: Epic
                {0,  25, 45, 30, 0}, // 4: Mythical
                {0,  15, 45, 35, 5}, // 5: Heroic (Bắt đầu có tỉ lệ ra 5 dòng)
                {0,  5,  40, 45, 10},// 6: Legendary
                {0,  0,  20, 60, 20} // 7: Divine (Chắc chắn >= 3 dòng, 20% ra 5 dòng)
        };
        int[] weights = chances[Math.min(7, Math.max(0, tierIndex))];
        int roll = rand.nextInt(100);
        int current = 0;
        for (int i = 0; i < weights.length; i++) {
            current += weights[i];
            if (roll < current) return i + 1;
        }
        return 1;
    }
}