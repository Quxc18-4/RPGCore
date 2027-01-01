package vn.minecraft.rPGCore.brewing;

import vn.minecraft.rPGCore.managers.ItemManager;
import vn.minecraft.rPGCore.managers.ItemManager.ItemData;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FlavorStats {
    public double bitter = 0;    // Đắng (Sát thương, Hút máu...)
    public double sweet = 0;     // Ngọt (Hồi phục, Điều vị khử độc)
    public double sour = 0;      // Chua (Tốc độ di chuyển, Debuff)
    public double spicy = 0;     // Cay (Bạo kích, Xuyên giáp, Lửa)
    public double salty = 0;     // Mặn (Phòng thủ, Sinh tồn)
    public double tasteless = 0; // Vô vị (Dung môi, Chất kết dính)

    // Khử vị đặc thù của Cam Thảo Dại (herb_wild_licorice - RARE)
    public double licoriceBitterNeutralize = 0;
    public double licoriceSourNeutralize = 0;

    // Chỉ đếm số lượng Thảo Dược Chính để tính phạt trùng > 3
    public Map<String, Integer> itemCounts = new HashMap<>();

    /**
     * Constructor cũ giữ tương thích ngược (tự tách MISC/SPICE/dung môi khỏi itemCounts).
     */
    @Deprecated
    public FlavorStats(List<ItemData> ingredients) {
        if (ingredients == null) return;
        for (ItemData data : ingredients) {
            if (data == null || data.id == null) continue;
            String id = data.id.toLowerCase(Locale.ROOT);
            if (id.startsWith("herb_solvent_")) continue;

            boolean countForDup = data.category != ItemManager.Category.MISC
                    && data.category != ItemManager.Category.SPICE
                    && !id.startsWith("water_")
                    && !id.startsWith("alch_thermal_flask_water_");

            processItem(data, countForDup);
        }
    }

    /**
     * Constructor chuẩn Đợt 1: tách rõ Thảo Dược Chính, Ô Điều Vị và Nước Nền.
     */
    public FlavorStats(List<ItemData> mainIngredients, List<ItemData> flavorIngredients, ItemData waterItem) {
        if (waterItem != null && waterItem.id != null) {
            processItem(waterItem, false);
        }
        if (mainIngredients != null) {
            for (ItemData data : mainIngredients) {
                if (data == null || data.id == null) continue;
                String id = data.id.toLowerCase(Locale.ROOT);
                if (id.startsWith("herb_solvent_")) continue;
                processItem(data, true);
            }
        }
        if (flavorIngredients != null) {
            for (ItemData data : flavorIngredients) {
                if (data == null || data.id == null) continue;
                String id = data.id.toLowerCase(Locale.ROOT);
                if (id.startsWith("herb_solvent_")) continue;
                processItem(data, false);
            }
        }
    }

    public FlavorStats(List<ItemData> mainIngredients, List<ItemData> flavorIngredients) {
        this(mainIngredients, flavorIngredients != null ? flavorIngredients : Collections.emptyList(), null);
    }

    private void processItem(ItemData data, boolean countForDuplicate) {
        String id = data.id.toLowerCase(Locale.ROOT);

        if (countForDuplicate) {
            itemCounts.put(id, itemCounts.getOrDefault(id, 0) + 1);
        }

        // Khử Đắng / Chua đặc thù của herb_wild_licorice (áp dụng cả ô chính lẫn ô điều vị)
        if ("herb_wild_licorice".equals(id)) {
            licoriceBitterNeutralize += 2.0;
            licoriceSourNeutralize += 2.0;
        }

        // Nếu là SPICE có ID cứng thì xử lý 1 lần để tránh cộng trùng với mô tả effect
        if (data.category == ItemManager.Category.SPICE && applySpiceById(id)) {
            return;
        }

        String effectDesc = data.effect != null ? data.effect.toLowerCase(Locale.ROOT) : "";
        if (effectDesc.contains("vị đắng")) bitter += 1.0;
        else if (effectDesc.contains("vị ngọt")) sweet += 1.0;
        else if (effectDesc.contains("vị chua")) sour += 1.0;
        else if (effectDesc.contains("vị cay")) spicy += 1.0;
        else if (effectDesc.contains("vị mặn")) salty += 1.0;
        else if (effectDesc.contains("vô vị")) tasteless += 1.0;
    }

    private boolean applySpiceById(String id) {
        switch (id) {
            case "spice_sugar":
            case "spice_honey":
                sweet += 2.0; // Đã sửa khớp comment: cung cấp +2.0 Vị Ngọt
                return true;
            case "spice_salt":
                salty += 1.0;
                return true;
            case "spice_sour":
                sour += 1.0;
                return true;
            case "spice_chili":
            case "spice_pepper":
                spicy += 1.0;
                return true;
            case "spice_garlic":
                spicy += 0.5;
                return true;
            case "spice_all_in_one":
                sweet += 0.5;
                salty += 0.5;
                sour += 0.5;
                spicy += 0.5;
                bitter += 0.5;
                return true;
            default:
                return false;
        }
    }

    public double getHarshFlavors() {
        return bitter + sour + spicy;
    }

    public boolean isCompletelyTasteless() {
        return bitter == 0 && sweet == 0 && sour == 0 && spicy == 0 && salty == 0;
    }
}