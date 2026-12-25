package vn.minecraft.rPGCore.skills.summoner.dragon.config;

import org.bukkit.Color;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.Locale;

public final class DragonConfig {

    private DragonConfig() {}

    public static final String SKILL_ID = "summoner_dragon_ultimate";
    public static final String META_DRAGON_ULT = "Summoner_Dragon_Ult";
    public static final String META_FALL_IMMUNE = "Dragon_Fall_Immune_Until";
    public static final String META_TARGET_STACK = "Summoner_Target_Stack";

    public enum RefundMode { ZERO, EXCESS_MANA, FULL_PRE_CAST }
    public static final RefundMode REFUND_MODE = RefundMode.EXCESS_MANA;

    public enum ElemKind { FIRE, ICE, WIND, EARTH, SPIRIT, LIGHT }

    public enum DragonState {
        SUMMON_ARRIVAL,
        COMBAT_AIR,
        SPECIAL_BA,
        ELEMENT_SHIFT,
        SKILL_APPROACH,
        SKILL_WINDUP_TURN,
        SKILL_EXECUTE,
        REJOIN_ORBIT,
        LANDED_HOLD,
        MOUNTED,
        ASCEND_BURST_WARNING
    }

    public static final boolean ALLOW_EARLY_DETONATE = true;
    public static final double BASE_MANA_REQUIRED = 350.0;
    public static final double OUTDOOR_BONUS_MANA_STEP = 200.0;
    public static final int OUTDOOR_BONUS_SECONDS_PER_STEP = 5;
    // NOTE: Nếu muốn tổng thời gian outdoor vượt 60s ở Lv3, chỉnh trần này tại đây khi nối DragonSummonUltimateSkill
    //public static final int MAX_OUTDOOR_BONUS_SECONDS = 30;

    // Indoor: cứ mỗi 300 Mana -> +1 rồng con & +5s cho toàn bộ rồng (dừng ở trần 10 con)
    public static final double INDOOR_BONUS_MANA_STEP = 300.0;
    public static final int INDOOR_BONUS_DURATION_SECONDS = 5;
    public static final int MAX_MINI_DRAGONS = 10;

    public static final int SKY_CHECK_HEIGHT = 16;
    public static final double CRUISE_HEIGHT = 16.5;
    public static final double ORBIT_RADIUS = 13.5;
    public static final double MOUNT_RANGE = 10.5;
    public static final double MOUNT_SEAT_OFFSET_Y = 2.8;
    public static final double MOUNT_MAX_SPEED = 0.52;
    public static final double MOUNT_MAX_HEIGHT = 28.0;
    public static final double COMBAT_MOVE_SPEED_BONUS = 15.0;
    public static final double MOUNTED_DAMAGE_REDUCTION = 0.30;
    public static final int MAX_SBA_TARGETS = 6;
    // Cũ: public static final double MINI_DRAGON_SCALE = 0.0625;
    // Mới: Phantom size=0 rộng cánh ~1.8 block -> 0.55 ≈ 1 block
    public static final double MINI_DRAGON_SCALE = 0.55;

    // Rotation ngoài trời: 30s chiến đấu -> 5s chuyển hệ; trong 30s: 2x SubBA (8s) & 2x Special (14s)
    public static final long SUB_BA_CD_MS = 8_000L;
    public static final int SUB_BA_CD_TICKS = 160;
    public static final int MAX_SUB_BA_PER_ROTATION = 2;

    public static final long SUB_SKILL_CD_MS = 14_000L; // Special skill (giữ tên cũ để tương thích DragonSession)
    public static final int SPECIAL_SKILL_CD_TICKS = 280;
    public static final int MAX_SPECIAL_PER_ROTATION = 2;

    public static final int ARRIVAL_TICKS_OUTDOOR = 44;
    public static final int ARRIVAL_TICKS_INDOOR = 26;
    public static final int ROTATION_ACTIVE_TICKS = 600; // 30s
    public static final int ELEMENT_ROTATE_TICKS = 600;  // 30s (alias tương thích ngược)
    public static final int SHIFT_ANIM_TICKS = 100;      // 5s animation đổi nguyên tố
    public static final int SHIFT_BURST_TICK = 50;       // Nổ chuyển hệ ở giữa pha (2.5s)
    public static final int SKILL_APPROACH_TICKS = 20;
    public static final int SKILL_WINDUP_TICKS = 14;
    public static final int REJOIN_ORBIT_TICKS = 14;

    // Special BA kiểu "vọt lên -> khựng gập cổ -> xả quạt"
    public static final int SBA_RISE_END_TICK = 7;
    public static final int SBA_DIP_END_TICK = 12;
    public static final int SBA_TOTAL_TICKS = 22;

    public static final int ASCEND_WARNING_TICKS = 60;
    public static final double ASCEND_APEX_HEIGHT = 26.0;
    public static final int TRAIL_HISTORY = 8;

    public static int getBaseDurationSeconds(int level) { return 15 + (level * 5); }
    public static int getBaseMiniCount(int level) { return 2 + level; }
    public static double getCombatDamageReduction(int level) { return 0.10 + (level * 0.05); }

    // Cooldown gốc (ms) trước CDR: Lv1 = 220s / Lv2 = 210s / Lv3 = 190s
    public static long getCooldownMs(int level) {
        return switch (level) {
            case 1 -> 220_000L;
            case 2 -> 210_000L;
            case 3 -> 190_000L;
            default -> (level <= 0) ? 220_000L : 190_000L;
        };
    }

    public static ElemKind resolveKind(DragonElement elem) {
        String name = elem.name().toUpperCase(Locale.ROOT);
        if (name.contains("FIRE") || name.contains("FLAME") || name.contains("HOA")) return ElemKind.FIRE;
        if (name.contains("ICE") || name.contains("FROST") || name.contains("BANG")) return ElemKind.ICE;
        if (name.contains("WIND") || name.contains("AIR") || name.contains("GIO")) return ElemKind.WIND;
        if (name.contains("EARTH") || name.contains("GROUND") || name.contains("ROCK") || name.contains("DAT")) return ElemKind.EARTH;
        if (name.contains("LIGHT") || name.contains("HOLY") || name.contains("SANG")) return ElemKind.LIGHT;
        return ElemKind.SPIRIT;
    }

    public static Color primaryColor(DragonElement elem) {
        return switch (resolveKind(elem)) {
            case FIRE -> Color.fromRGB(255, 88, 30);
            case ICE -> Color.fromRGB(85, 220, 255);
            case WIND -> Color.fromRGB(215, 255, 238);
            case EARTH -> Color.fromRGB(205, 140, 55);
            case SPIRIT -> Color.fromRGB(165, 90, 255);
            case LIGHT -> Color.fromRGB(255, 240, 125);
        };
    }

    public static Color secondaryColor(DragonElement elem) {
        return switch (resolveKind(elem)) {
            case FIRE -> Color.fromRGB(255, 210, 80);
            case ICE -> Color.fromRGB(220, 250, 255);
            case WIND -> Color.fromRGB(120, 235, 195);
            case EARTH -> Color.fromRGB(125, 88, 52);
            case SPIRIT -> Color.fromRGB(85, 230, 235);
            case LIGHT -> Color.fromRGB(255, 255, 235);
        };
    }
}