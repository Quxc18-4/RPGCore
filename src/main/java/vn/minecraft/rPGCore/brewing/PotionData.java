package vn.minecraft.rPGCore.brewing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PotionData {
    public String potionUuid;           // ID duy nhất để lưu collection 'potions' trên MongoDB
    public String name = "§8Dược Phẩm Kì Lạ";
    public int durationMinutes = 10;
    public double toxicityPoints = 0;
    public List<String> potionEffects = new ArrayList<>();

    // Hệ thống Stats nội tại (RPG)
    public Map<String, Double> customStats = new HashMap<>();
    // Các stats đặc biệt: IMMORTAL, CLEANSE, EXECUTE_POISON, RESURRECTION, THERMAL_FLASK...
    public List<String> specialEffects = new ArrayList<>();

    public boolean isRuined = false;
    public boolean isManaPotion = false;

    // Cờ bảo toàn vỏ bình sứ & chống trả vỏ kép (Đợt 2.1)
    public boolean isThermalFlask = false;
    public boolean noBottleReturn = false;

    // Cơ chế cường hóa, tiến hóa nhị phân và màu sắc RGB
    public boolean isEnhanced = false;
    public int enhanceTier = 0;         // 0 = T1, 1 = T2, 2 = T3, 3 = T4 (tăng khi ghép nhị phân)
    public boolean isBound = false;     // Cờ khóa giao dịch (nếu áp dụng)
    public int colorR = 50, colorG = 50, colorB = 200; // Mặc định xanh dương

    public List<String> flavorTags = new ArrayList<>();
    // Lưu metadata thảo dược nguồn (ví dụ: herbId -> số lượng) để truy vết / hiển thị
    public Map<String, String> sourceHerbMeta = new HashMap<>();

    public PotionData(String uuid) {
        this.potionUuid = uuid;
    }
}