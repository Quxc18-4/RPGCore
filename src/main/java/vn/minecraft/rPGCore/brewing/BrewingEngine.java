package vn.minecraft.rPGCore.brewing;

import org.bukkit.entity.Player;
import vn.minecraft.rPGCore.jobs.core.JobManager;
import vn.minecraft.rPGCore.jobs.core.PlayerJobData;
import vn.minecraft.rPGCore.jobs.types.AlchemistJob;
import vn.minecraft.rPGCore.managers.ItemManager;
import vn.minecraft.rPGCore.managers.ItemManager.ItemData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BrewingEngine {

    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(\\.\\d+)?");
    private static final double BINDER_MISSING_PENALTY = 10.0;

    // Chuẩn hóa alias cũ sang hằng số PaperMC 1.21.11 (đối soát StatusEffect Doc v1.3)
    private static final Map<String, String> EFFECT_ALIASES = Map.of(
            "JUMP", "JUMP_BOOST",
            "SLOW", "SLOWNESS",
            "FAST_DIGGING", "HASTE",
            "SLOW_DIGGING", "MINING_FATIGUE",
            "INCREASE_DAMAGE", "STRENGTH",
            "HEAL", "INSTANT_HEALTH",
            "HARM", "INSTANT_DAMAGE",
            "CONFUSION", "NAUSEA",
            "DAMAGE_RESISTANCE", "RESISTANCE"
    );

    // Trần cấp tối đa khi tiến hóa thuốc (tránh mất cân bằng PvP/Boss với nhóm RPG_OVERRIDE)
    private static final Map<String, Integer> MAX_EFFECT_LEVELS = Map.ofEntries(
            Map.entry("JUMP_BOOST", 4),
            Map.entry("SLOWNESS", 3),
            Map.entry("POISON", 3),
            Map.entry("WITHER", 3),
            Map.entry("WEAKNESS", 3),
            Map.entry("BLINDNESS", 3),
            Map.entry("MINING_FATIGUE", 3),
            Map.entry("NAUSEA", 2),
            Map.entry("DARKNESS", 2),
            Map.entry("FIRE_RESISTANCE", 1),
            Map.entry("INVISIBILITY", 1),
            Map.entry("WATER_BREATHING", 1),
            Map.entry("NIGHT_VISION", 1),
            Map.entry("SLOW_FALLING", 1)
    );

    // ==========================================
    // KHỞI TẠO 10 CÔNG THỨC THẤT TRUYỀN
    // ==========================================
    public static class SecretRecipe {
        public String recipeId;
        public String potionName;
        public List<String> requiredItems;
        public String specialEffect;
        public Map<String, Double> customStats = new HashMap<>();
        public int r, g, b;

        public SecretRecipe(String id, String name, int r, int g, int b, String effect, String... items) {
            this.recipeId = id;
            this.potionName = name;
            this.r = r;
            this.g = g;
            this.b = b;
            this.specialEffect = effect;
            this.requiredItems = Arrays.asList(items);
        }
    }

    public static final List<SecretRecipe> SECRET_RECIPES = new ArrayList<>();
    static {
        SECRET_RECIPES.add(new SecretRecipe("RECIPE_IMMORTAL", "§e§lThần Dược Bất Tử", 255, 215, 0, "IMMORTAL",
                "water_tasteless", "herb_phoenix_tear", "herb_immortal_bloom"));

        SECRET_RECIPES.add(new SecretRecipe("RECIPE_RESURRECT", "§d§lGiọt Lệ Niết Bàn", 255, 105, 180, "RESURRECTION",
                "water_cave", "herb_feather_leaf", "herb_yggdrasil_sprout"));

        SECRET_RECIPES.add(new SecretRecipe("RECIPE_CLEANSE", "§b§lThánh Thủy Tinh Khiết", 0, 255, 255, "CLEANSE",
                "water_tasteless", "herb_fairy_tear", "herb_prism_orchid"));

        SECRET_RECIPES.add(new SecretRecipe("RECIPE_EXECUTE", "§5§lĐộc Tử Thần", 75, 0, 130, "EXECUTE_POISON",
                "water_cave", "herb_toxic_toadstool", "herb_dark_lotus"));

        SecretRecipe heal100 = new SecretRecipe("RECIPE_HEAL_100", "§a§lThần Dược Hồi Sinh Cơ", 50, 255, 50, null,
                "water_tasteless", "herb_vitality_shroom", "herb_blood_grass");
        heal100.customStats.put("Hồi máu tức thì (%)", 100.0);
        SECRET_RECIPES.add(heal100);

        SecretRecipe mana100 = new SecretRecipe("RECIPE_MANA_100", "§3§lBình Ma Lực Tối Thượng", 0, 191, 255, null,
                "water_cave", "herb_mana_shroom", "herb_astral_fruit");
        mana100.customStats.put("Hồi năng lượng tức thì (%)", 100.0);
        SECRET_RECIPES.add(mana100);

        SecretRecipe speed = new SecretRecipe("RECIPE_SPEED", "§f§lCuồng Phong Dược", 255, 255, 255, null,
                "water_sweet", "herb_swift_maple", "herb_spring_leaf");
        speed.customStats.put("Tốc độ di chuyển", 50.0);
        SECRET_RECIPES.add(speed);

        SecretRecipe shield = new SecretRecipe("RECIPE_SHIELD", "§8§lThiết Giáp Tinh Trạch", 105, 105, 105, null,
                "water_salty", "herb_stone_root", "herb_thorn_daisy");
        shield.customStats.put("Tỉ lệ Giáp", 40.0);
        SECRET_RECIPES.add(shield);

        SecretRecipe berserk = new SecretRecipe("RECIPE_BERSERK", "§4§lHuyết Sát Dược", 139, 0, 0, null,
                "water_cave", "herb_muscle_root", "herb_crimson_lotus");
        berserk.customStats.put("Sát thương", 30.0);
        berserk.customStats.put("Tỉ lệ chí mạng", 20.0);
        SECRET_RECIPES.add(berserk);

        SecretRecipe luck = new SecretRecipe("RECIPE_LUCK", "§6§lPhúc Lộc Dược", 255, 204, 0, null,
                "water_tasteless", "herb_mirage_leaf", "herb_glow_bloom");
        luck.customStats.put("Tỉ lệ né tránh", 30.0);
        SECRET_RECIPES.add(luck);
    }

    // ==========================================
    // OVERLOAD TƯƠNG THÍCH NGƯỢC (cho BrewingManager_5 trước Đợt 2)
    // ==========================================
    @Deprecated
    public double getSuccessRate(List<ItemData> ingredients, Player alchemist, boolean isEnhancing) {
        SplitInputs split = splitLegacyList(ingredients);
        return getSuccessRate(split.main, split.flavors, split.solvents, alchemist, isEnhancing);
    }

    @Deprecated
    public PotionData evaluate(List<ItemData> ingredients, Player alchemist, PotionData basePotion) {
        SplitInputs split = splitLegacyList(ingredients);
        return evaluate(split.main, split.flavors, split.solvents, split.waterItem, alchemist, basePotion);
    }

    // ==========================================
    // HÀM CHUẨN ĐỢT 1: TÍNH TỈ LỆ THÀNH CÔNG
    // ==========================================
    public double getSuccessRate(
            List<ItemData> mainIngredients,
            List<ItemData> flavorIngredients,
            List<ItemData> solvents,
            Player alchemist,
            boolean isEnhancing
    ) {
        List<ItemData> safeMain = mainIngredients != null ? mainIngredients : Collections.emptyList();
        List<ItemData> safeSolvents = solvents != null ? solvents : Collections.emptyList();

        if (safeMain.isEmpty() && !isEnhancing) return 0.0;

        boolean isAlchemist = isAlchemistJob(alchemist);

        double successRate = 100.0;
        double penaltyMultiplier = isAlchemist ? 1.0 : 2.5;

        int mainHerbCount = 0;
        boolean hasDryVine = false;

        // CHỈ Thảo Dược Chính mới bị trừ % tỉ lệ thành công
        for (ItemData ing : safeMain) {
            if (ing == null || ing.id == null) continue;
            if (ing.category == ItemManager.Category.MISC
                    || ing.category == ItemManager.Category.SPICE
                    || ing.id.startsWith("herb_solvent_")) {
                continue;
            }

            mainHerbCount++;
            if ("herb_dry_vine".equalsIgnoreCase(ing.id)) {
                hasDryVine = true;
            }

            double drop = 0.0;
            if (ing.rarity != null) {
                switch (ing.rarity) {
                    case COMMON: drop = 5.0; break;
                    case UNCOMMON: drop = 10.0; break;
                    case RARE: drop = 15.0; break;
                    case EPIC: drop = 20.0; break;
                    case MYTHIC:
                    case LEGENDARY: drop = 30.0; break;
                }
            }
            successRate -= (drop * penaltyMultiplier);
        }

        // Phạt thiếu chất kết dính herb_dry_vine khi kết hợp >= 2 thảo dược chính
        if (mainHerbCount >= 2 && !hasDryVine) {
            successRate -= BINDER_MISSING_PENALTY;
        }

        if (isAlchemist) {
            successRate += AlchemistJob.getSuccessRateBonus(alchemist);
        }

        if (isEnhancing) {
            successRate -= 20.0;
        }

        // Xử lý Dung Môi sau cùng (Huyết Tế chốt cứng 100%)
        for (ItemData solv : safeSolvents) {
            if (solv == null || solv.id == null) continue;
            if ("herb_solvent_dilution".equals(solv.id)) successRate += 20.0;
            else if ("herb_solvent_volatile".equals(solv.id)) successRate -= 15.0;
            else if ("herb_solvent_twin".equals(solv.id)) successRate -= 30.0;
            else if ("herb_solvent_sacrifice".equals(solv.id)) return 100.0;
        }

        return Math.max(5.0, Math.min(100.0, successRate));
    }

    // ==========================================
    // HÀM CHUẨN ĐỢT 1: ĐÁNH GIÁ & TIẾN HÓA THUỐC
    // ==========================================
    public PotionData evaluate(
            List<ItemData> mainIngredients,
            List<ItemData> flavorIngredients,
            List<ItemData> solvents,
            ItemData waterItem,
            Player alchemist,
            PotionData basePotion
    ) {
        PotionData result = new PotionData(UUID.randomUUID().toString());
        List<ItemData> safeMain = filterNonNull(mainIngredients);
        List<ItemData> safeFlavors = filterNonNull(flavorIngredients);
        List<ItemData> safeSolvents = filterNonNull(solvents);

        if (safeMain.isEmpty() && basePotion == null) {
            return makeRuined(result, "§8Dược Phẩm Phế Thải", "§c[Kinh Tởm]");
        }

        PlayerJobData jobData = alchemist != null ? JobManager.getPlayerData(alchemist) : null;
        boolean isAlchemist = jobData != null && "ALCHEMIST".equals(jobData.getJobId());
        int alchLevel = isAlchemist ? Math.max(0, jobData.getLevel("ALCHEMIST")) : 0;

        String waterId = waterItem != null ? waterItem.id : null;
        boolean isThermalFlask = isFilledThermalFlask(waterId);
        String normalizedWaterId = normalizeWaterId(waterId);

        // 1. Kiểm tra Công thức Thất truyền (so khớp multiset, hỗ trợ bình sứ cách nhiệt)
        if (basePotion == null && safeSolvents.isEmpty() && safeFlavors.isEmpty() && normalizedWaterId != null) {
            SecretRecipe matchedRecipe = matchSecretRecipe(normalizedWaterId, safeMain);
            if (matchedRecipe != null) {
                if (isAlchemist && jobData.hasUnlockedSkill("ALCH_RECIPE", matchedRecipe.recipeId)) {
                    result.name = matchedRecipe.potionName;
                    result.colorR = matchedRecipe.r;
                    result.colorG = matchedRecipe.g;
                    result.colorB = matchedRecipe.b;
                    result.durationMinutes = 30;
                    result.toxicityPoints = 0.0; // SecretRecipe không tích độc nền
                    if (matchedRecipe.specialEffect != null) {
                        result.specialEffects.add(matchedRecipe.specialEffect);
                    }
                    if (isThermalFlask) {
                        result.specialEffects.add("THERMAL_FLASK");
                    }
                    result.customStats.putAll(matchedRecipe.customStats);
                    result.flavorTags.add("§d[Thần Dược Thất Truyền]");
                    recordSourceHerbs(result, safeMain);
                    return result;
                } else {
                    return makeRuined(result, "§8Hỗn Hợp Bất Ổn",
                            "§c[Sai Cấu Trúc Ma Thuật] §7- Bạn chưa đủ kiến thức để tinh chế công thức này.");
                }
            }
        }

        // 2. Nhận diện dung môi trước để xử lý đúng thứ tự
        boolean hasDilution = false;
        boolean hasVolatile = false;
        boolean hasResonance = false;
        boolean hasPurifying = false;
        boolean hasStasis = false;
        boolean hasTwin = false;
        boolean hasSacrifice = false;

        for (ItemData solv : safeSolvents) {
            if (solv.id == null) continue;
            switch (solv.id) {
                case "herb_solvent_dilution": hasDilution = true; break;
                case "herb_solvent_volatile": hasVolatile = true; break;
                case "herb_solvent_resonance": hasResonance = true; break;
                case "herb_solvent_purifying": hasPurifying = true; break;
                case "herb_solvent_stasis": hasStasis = true; break;
                case "herb_solvent_twin": hasTwin = true; break;
                case "herb_solvent_sacrifice": hasSacrifice = true; break;
            }
        }

        // 3. Quay tỉ lệ thành công TRƯỚC khi gắn bất kỳ tag nào (chống rò tag sang thuốc hỏng)
        double successRate = getSuccessRate(safeMain, safeFlavors, safeSolvents, alchemist, basePotion != null);
        if (Math.random() * 100.0 > successRate) {
            return makeRuined(result, "§8Dược Phẩm Phế Thải", "§c[Kinh Tởm]");
        }

        // 4. Kế thừa dữ liệu gốc nếu là Cường Hóa / Tiến Hóa thuốc
        Map<String, Integer> effectLevels = new LinkedHashMap<>();
        int baseDuration = 10;

        if (basePotion != null) {
            result.isEnhanced = true;
            result.enhanceTier = basePotion.enhanceTier + 1;
            baseDuration = Math.max(1, basePotion.durationMinutes);
            result.toxicityPoints = basePotion.toxicityPoints;
            result.isManaPotion = basePotion.isManaPotion;
            if (basePotion.customStats != null) result.customStats.putAll(basePotion.customStats);
            if (basePotion.specialEffects != null) {
                for (String spec : basePotion.specialEffects) {
                    if (spec != null && !result.specialEffects.contains(spec)) {
                        result.specialEffects.add(spec);
                    }
                }
            }
            if (basePotion.sourceHerbMeta != null) {
                result.sourceHerbMeta.putAll(basePotion.sourceHerbMeta);
            }
            if (basePotion.flavorTags != null) {
                for (String tag : basePotion.flavorTags) {
                    if (tag == null || tag.trim().isEmpty()) continue;
                    // Không kế thừa [Song Sinh] để tránh dupe x2 miễn phí khi cường hóa lại
                    if (tag.contains("[Song Sinh]")) continue;
                    // Dung môi purifying dọn tag vị gắt cũ
                    if (hasPurifying && isHarshTag(tag)) continue;
                    addUniqueTag(result.flavorTags, tag);
                }
            }
            // Nạp toàn bộ potionEffects cũ vào Map để tiến hóa cộng dồn cấp bậc (không trùng dòng)
            if (basePotion.potionEffects != null) {
                for (String eff : basePotion.potionEffects) {
                    if (eff == null || eff.isBlank()) continue;
                    String[] parts = eff.split(":");
                    String key = normalizeEffectKey(parts[0]);
                    if (key == null) continue;
                    int lvl = 1;
                    if (parts.length > 1) {
                        try {
                            lvl = Math.max(1, Integer.parseInt(parts[1].trim()));
                        } catch (NumberFormatException ignored) {
                            lvl = 1;
                        }
                    }
                    effectLevels.put(key, effectLevels.getOrDefault(key, 0) + lvl);
                }
            }
        }

        // 5. Phân tích Ngũ Vị (chỉ Thảo Dược Chính chịu phạt trùng > 3)
        FlavorStats flavors = new FlavorStats(safeMain, safeFlavors, waterItem);

        double efficiencyMultiplier = 0.5;
        if (isAlchemist) {
            boolean[] isCritEnhanced = new boolean[]{false};
            efficiencyMultiplier = AlchemistJob.getStatMultiplier(alchemist, isCritEnhanced);
            if (isCritEnhanced[0]) result.isEnhanced = true;
        }

        for (int count : flavors.itemCounts.values()) {
            if (count > 3) {
                efficiencyMultiplier *= Math.pow(0.5, count - 3);
            }
        }

        // 6. Tính Độc Tính & Hình Phạt Vị Gắt (vị ngọt gánh 0.5; Cam Thảo Dại khử riêng Đắng/Chua)
        double harshPoints = flavors.getHarshFlavors();
        double sweetCap = flavors.sweet * 0.5;

        double overSpicy = Math.max(0.0, flavors.spicy - sweetCap);
        double overBitter = Math.max(0.0, flavors.bitter - sweetCap - flavors.licoriceBitterNeutralize);
        double overSour = Math.max(0.0, flavors.sour - sweetCap - flavors.licoriceSourNeutralize);
        double finalToxicity = overSpicy + overBitter + overSour;

        // Độc tính nền 3.0 - 5.0 điểm/bình (chặn spam bình ngọt)
        double baseToxicity = safeMain.isEmpty() ? 3.0 : Math.min(5.0, 3.0 + Math.max(0, safeMain.size() - 1) * 0.5);

        boolean hasHarshPenalty = false;
        if (!hasPurifying) {
            result.toxicityPoints += baseToxicity + (finalToxicity * 10.0);

            // Rà bậc an toàn theo RPG_OVERRIDE (WITHER:1 / POISON:1 thay vì :2 tránh DoT giết tức khắc)
            if (overSpicy > 2.0) {
                addEffectLevel(effectLevels, "WITHER", 1);
                addUniqueTag(result.flavorTags, "§c[Rát Dạ Dày]");
                hasHarshPenalty = true;
            }
            if (overBitter > 2.0) {
                addEffectLevel(effectLevels, "BLINDNESS", 1);
                addUniqueTag(result.flavorTags, "§8[Mờ Mắt]");
                hasHarshPenalty = true;
            }
            if (overSour > 2.0) {
                addEffectLevel(effectLevels, "POISON", 1);
                addUniqueTag(result.flavorTags, "§2[Trào Ngược]");
                hasHarshPenalty = true;
            }

            if (hasHarshPenalty) {
                efficiencyMultiplier *= 0.6; // Mất 40% chỉ số nếu dính debuff vị gắt
            } else if (finalToxicity > 3.0) {
                efficiencyMultiplier *= 0.8;
                addUniqueTag(result.flavorTags, "§c[Quá Khó Uống] §7- Bị giảm dược tính");
            }
        }

        // 7. THỨ TỰ DUNG MÔI (1): Hệ số nhân hiệu quả
        if (hasDilution) efficiencyMultiplier *= 0.8;
        if (hasVolatile) efficiencyMultiplier *= 1.3;
        if (hasResonance) efficiencyMultiplier *= 0.7;

        // 8. THỨ TỰ DUNG MÔI (2): Thời lượng vị Mặn & bảo toàn duration gốc khi cường hóa
        int addedDuration = (int) (flavors.salty * 2);
        if (basePotion != null) {
            int scaledAdded = efficiencyMultiplier < 1.0 ? (int) Math.floor(addedDuration * efficiencyMultiplier) : addedDuration;
            result.durationMinutes = Math.max(1, baseDuration + scaledAdded);
        } else {
            int rawDuration = 10 + addedDuration;
            result.durationMinutes = efficiencyMultiplier < 1.0
                    ? Math.max(1, (int) (rawDuration * efficiencyMultiplier))
                    : Math.max(1, rawDuration);
        }

        // 9. Đổ dữ liệu stats & effects CHỈ từ Thảo Dược Chính
        for (ItemData item : safeMain) {
            if (item.id == null) continue;
            String id = item.id.toLowerCase(Locale.ROOT);
            String effect = item.effect != null ? item.effect.toLowerCase(Locale.ROOT) : "";
            double value = 0.0;
            Matcher m = NUMBER_PATTERN.matcher(effect);
            if (m.find()) {
                try {
                    value = Double.parseDouble(m.group());
                } catch (NumberFormatException ignored) {
                    value = 0.0;
                }
            }
            double finalVal = value * efficiencyMultiplier;

            if (effect.contains("tỉ lệ hồi phục")) addStat(result, "Tỉ lệ hồi phục", finalVal);
            else if (effect.contains("tỉ lệ hồi năng lượng")) addStat(result, "Hồi Năng lượng", finalVal);
            else if (effect.contains("tốc độ di chuyển")) addStat(result, "Tốc độ di chuyển", finalVal);
            else if (effect.contains("sát thương") && !effect.contains("phép thuật") && !effect.contains("chí mạng")) addStat(result, "Sát thương", finalVal);
            else if (effect.contains("% giáp")) addStat(result, "Tỉ lệ Giáp", finalVal);
            else if (effect.contains("tỉ lệ đỡ đòn")) addStat(result, "Tỉ lệ đỡ đòn", finalVal);
            else if (effect.contains("kháng hiệu ứng")) addStat(result, "Kháng hiệu ứng", finalVal);
            else if (effect.contains("xuyên giáp")) addStat(result, "Tỉ lệ xuyên giáp", finalVal);
            else if (effect.contains("kháng phép") && !effect.contains("xuyên")) addStat(result, "Tỉ lệ Kháng phép", finalVal);
            else if (effect.contains("né tránh")) addStat(result, "Tỉ lệ né tránh", finalVal);
            else if (effect.contains("chí mạng")) addStat(result, "Tỉ lệ chí mạng", finalVal);
            else if (effect.contains("hút máu")) addStat(result, "Tỉ lệ hút máu", finalVal);
            else if (effect.contains("máu tối đa")) addStat(result, "Máu tối đa", finalVal);
            else if (effect.contains("tốc độ đánh")) addStat(result, "Tốc độ đánh", finalVal);
            else if (effect.contains("xuyên kháng phép")) addStat(result, "Tỉ lệ xuyên kháng phép", finalVal);
            else if (effect.contains("hồi máu tức thì")) addStat(result, "Hồi máu tức thì (%)", finalVal);
            else if (effect.contains("hồi năng lượng tức thì")) addStat(result, "Hồi năng lượng tức thì (%)", finalVal);
                // Bổ sung herb_venom_tongue: Sát thương phép thuật
            else if ((effect.contains("sát thương phép thuật") || effect.contains("sát thương phép") || "herb_venom_tongue".equals(id))
                    && !effect.contains("xuyên")) {
                if (value > 0.0) {
                    addStat(result, "Sát thương phép thuật", finalVal);
                }
            }
            // Bổ sung herb_wisdom_fruit: +100% Kinh nghiệm
            else if (effect.contains("kinh nghiệm") || "herb_wisdom_fruit".equals(id)) {
                double expBase = value > 0.0 ? value : 100.0;
                addStat(result, "Kinh nghiệm", expBase * efficiencyMultiplier);
            }

            if (effect.contains("bất tử") && !result.specialEffects.contains("IMMORTAL")) result.specialEffects.add("IMMORTAL");
            if (effect.contains("thanh tẩy siêu cấp") && !result.specialEffects.contains("CLEANSE")) result.specialEffects.add("CLEANSE");
            if (effect.contains("độc tử thần") && !result.specialEffects.contains("EXECUTE_POISON")) result.specialEffects.add("EXECUTE_POISON");
            if (effect.contains("hồi sinh tại chỗ") && !result.specialEffects.contains("RESURRECTION")) result.specialEffects.add("RESURRECTION");

            // Hiệu ứng thể chất (chuẩn hóa JUMP_BOOST + bổ sung 4 thảo dược còn thiếu)
            if (effect.contains("nhảy cao")) addEffectLevel(effectLevels, "JUMP_BOOST", 1);
            if (effect.contains("kháng lửa")) addEffectLevel(effectLevels, "FIRE_RESISTANCE", 1);
            if (effect.contains("tàng hình")) addEffectLevel(effectLevels, "INVISIBILITY", 1);
            if (effect.contains("thở dưới nước")) addEffectLevel(effectLevels, "WATER_BREATHING", 1);
            if ("herb_toxic_toadstool".equals(id)) addEffectLevel(effectLevels, "POISON", 1);
            if ("herb_wither_weed".equals(id)) addEffectLevel(effectLevels, "SLOWNESS", 1);
            if ("herb_glow_bloom".equals(id)) addEffectLevel(effectLevels, "NIGHT_VISION", 1);
            if ("herb_feather_leaf".equals(id)) addEffectLevel(effectLevels, "SLOW_FALLING", 1);

            if (id.contains("mana_shroom") || id.contains("mana_root")) {
                result.isManaPotion = true;
            }
        }

        // Xuất lại potionEffects từ Map duy nhất (đã kẹp trần cấp)
        result.potionEffects.clear();
        for (Map.Entry<String, Integer> entry : effectLevels.entrySet()) {
            int maxLvl = MAX_EFFECT_LEVELS.getOrDefault(entry.getKey(), 3);
            int capped = Math.max(1, Math.min(maxLvl, entry.getValue()));
            result.potionEffects.add(entry.getKey() + ":" + capped);
        }

        recordSourceHerbs(result, safeMain);

        // 10. THỨ TỰ DUNG MÔI (3): Thời lượng, độc tính và tag đặc biệt
        if (hasStasis) {
            result.durationMinutes *= 2;
            result.toxicityPoints += 10.0;
        }
        if (hasPurifying) {
            result.toxicityPoints = 0.0;
            result.durationMinutes = Math.max(1, result.durationMinutes / 2);
        }
        if (hasSacrifice) {
            result.toxicityPoints += 20.0;
            addUniqueTag(result.flavorTags, "§4[Huyết Tế]");
        }
        if (hasResonance) {
            addUniqueTag(result.flavorTags, "§a[Lan Tỏa Đồng Minh]");
        }
        if (hasTwin) {
            addUniqueTag(result.flavorTags, "§d[Song Sinh]");
        }

        // 11. THỨ TỰ DUNG MÔI (4): Bình sứ cách nhiệt giảm 20% độc cuối cùng
        if (isThermalFlask) {
            if (!hasPurifying) {
                result.toxicityPoints *= 0.8;
            }
            if (!result.specialEffects.contains("THERMAL_FLASK")) {
                result.specialEffects.add("THERMAL_FLASK");
            }
        }

        // 12. THỨ TỰ DUNG MÔI (5): Pha màu (sửa màu mặc định hợp lý cho thuốc hoàn toàn Vô vị)
        if (flavors.isCompletelyTasteless()) {
            result.colorR = 130;
            result.colorG = 180;
            result.colorB = 220;
        } else if (flavors.spicy > 0 && flavors.spicy >= Math.max(flavors.sweet, Math.max(flavors.bitter, Math.max(flavors.salty, flavors.sour)))) {
            result.colorR = 255; result.colorG = 50; result.colorB = 50;
        } else if (flavors.sweet >= Math.max(flavors.bitter, Math.max(flavors.salty, flavors.sour))) {
            result.colorR = 255; result.colorG = 150; result.colorB = 200;
        } else if (flavors.bitter >= Math.max(flavors.salty, flavors.sour)) {
            result.colorR = 50; result.colorG = 200; result.colorB = 50;
        } else if (flavors.salty >= flavors.sour) {
            result.colorR = 200; result.colorG = 255; result.colorB = 255;
        } else {
            result.colorR = 255; result.colorG = 255; result.colorB = 50;
        }

        // 13. Định danh tên thuốc
        boolean hasHeal = result.customStats.containsKey("Hồi máu tức thì (%)") || result.specialEffects.contains("HEAL_INSTANT");
        boolean hasMana = result.customStats.containsKey("Hồi năng lượng tức thì (%)") || result.specialEffects.contains("RESTORE_MANA");
        boolean hasVanilla = !result.potionEffects.isEmpty();
        boolean hasStats = false;
        for (String key : result.customStats.keySet()) {
            if (!key.contains("tức thì")) {
                hasStats = true;
                break;
            }
        }

        int types = (hasHeal ? 1 : 0) + (hasMana ? 1 : 0) + (hasVanilla ? 1 : 0) + (hasStats ? 1 : 0);
        String baseName = "Thuốc Sắc Thảo Dược";
        if (types > 1) baseName = "Thuốc Hỗn Hợp";
        else if (hasHeal) baseName = "Thuốc Hồi Phục";
        else if (hasMana) baseName = "Bình Ma Lực";
        else if (hasStats) baseName = "Thuốc Tăng Cường";
        else if (hasVanilla) baseName = "Thuốc Đa Dụng";

        if (basePotion != null) result.name = "§d§l" + baseName + " Cường Hóa";
        else if (result.isEnhanced && alchemist != null && AlchemistJob.hasUltimate(alchemist, "ALCH_ULT_1")) result.name = "§5§l" + baseName + " Siêu Cấp";
        else if (isAlchemist && alchLevel >= 40) result.name = "§6" + baseName + " Cô Đặc";
        else if (isAlchemist && alchLevel >= 20) result.name = "§e" + baseName + " Tinh Khiết";
        else if (!isAlchemist) result.name = "§f" + baseName + " Pha Loãng";
        else result.name = "§a" + baseName;

        if (basePotion == null && isAlchemist && finalToxicity == 0.0 && harshPoints > 0 && !hasHarshPenalty) {
            addUniqueTag(result.flavorTags, "§a[Cân Bằng Hoàn Hảo]");
        }

        return result;
    }

    // ==========================================
    // HELPERS
    // ==========================================
    private static boolean isAlchemistJob(Player player) {
        if (player == null) return false;
        PlayerJobData data = JobManager.getPlayerData(player);
        return data != null && "ALCHEMIST".equals(data.getJobId());
    }

    private static boolean isFilledThermalFlask(String itemId) {
        return itemId != null
                && itemId.startsWith("alch_thermal_flask_water_")
                && !"alch_thermal_flask_water_empty".equals(itemId);
    }

    private static String normalizeWaterId(String itemId) {
        if (itemId == null) return null;
        if (isFilledThermalFlask(itemId)) {
            return "water_" + itemId.substring("alch_thermal_flask_water_".length());
        }
        return itemId.startsWith("water_") ? itemId : null;
    }

    private static SecretRecipe matchSecretRecipe(String normalizedWaterId, List<ItemData> mainHerbs) {
        List<String> inputIds = new ArrayList<>();
        inputIds.add(normalizedWaterId);
        for (ItemData ing : mainHerbs) {
            if (ing.id != null) inputIds.add(ing.id);
        }
        Collections.sort(inputIds);

        for (SecretRecipe recipe : SECRET_RECIPES) {
            if (inputIds.size() != recipe.requiredItems.size()) continue;
            List<String> requiredSorted = new ArrayList<>(recipe.requiredItems);
            Collections.sort(requiredSorted);
            if (inputIds.equals(requiredSorted)) {
                return recipe;
            }
        }
        return null;
    }

    private static PotionData makeRuined(PotionData result, String name, String tag) {
        result.isRuined = true;
        result.name = name;
        result.toxicityPoints = 0.0;
        result.customStats.clear();
        result.potionEffects.clear();
        result.specialEffects.clear();
        result.flavorTags.clear();
        result.flavorTags.add(tag);
        return result;
    }

    private static void addStat(PotionData result, String key, double value) {
        result.customStats.put(key, result.customStats.getOrDefault(key, 0.0) + value);
    }

    private static void addEffectLevel(Map<String, Integer> map, String key, int add) {
        String normalized = normalizeEffectKey(key);
        if (normalized == null) return;
        map.put(normalized, map.getOrDefault(normalized, 0) + add);
    }

    private static String normalizeEffectKey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return EFFECT_ALIASES.getOrDefault(upper, upper);
    }

    private static void addUniqueTag(List<String> tags, String tag) {
        if (tag == null || tag.trim().isEmpty()) return;
        String clean = tag.trim();
        if (!tags.contains(clean)) tags.add(clean);
    }

    private static boolean isHarshTag(String tag) {
        return tag.contains("[Rát Dạ Dày]")
                || tag.contains("[Mờ Mắt]")
                || tag.contains("[Trào Ngược]")
                || tag.contains("[Quá Khó Uống]");
    }

    private static void recordSourceHerbs(PotionData result, List<ItemData> mainHerbs) {
        for (ItemData ing : mainHerbs) {
            if (ing.id == null) continue;
            int prev = 0;
            String raw = result.sourceHerbMeta.get(ing.id);
            if (raw != null) {
                try {
                    prev = Integer.parseInt(raw);
                } catch (NumberFormatException ignored) {
                    prev = 0;
                }
            }
            result.sourceHerbMeta.put(ing.id, String.valueOf(prev + 1));
        }
    }

    private static List<ItemData> filterNonNull(List<ItemData> list) {
        List<ItemData> out = new ArrayList<>();
        if (list == null) return out;
        for (ItemData item : list) {
            if (item != null) out.add(item);
        }
        return out;
    }

    private static class SplitInputs {
        final List<ItemData> main = new ArrayList<>();
        final List<ItemData> flavors = new ArrayList<>();
        final List<ItemData> solvents = new ArrayList<>();
        ItemData waterItem = null;
    }

    private static SplitInputs splitLegacyList(List<ItemData> ingredients) {
        SplitInputs split = new SplitInputs();
        if (ingredients == null) return split;
        for (ItemData ing : ingredients) {
            if (ing == null || ing.id == null) continue;
            if (ing.id.startsWith("herb_solvent_")) {
                split.solvents.add(ing);
            } else if (ing.category == ItemManager.Category.SPICE) {
                split.flavors.add(ing);
            } else if (ing.id.startsWith("water_") || isFilledThermalFlask(ing.id)) {
                split.waterItem = ing;
            } else {
                split.main.add(ing);
            }
        }
        return split;
    }
}