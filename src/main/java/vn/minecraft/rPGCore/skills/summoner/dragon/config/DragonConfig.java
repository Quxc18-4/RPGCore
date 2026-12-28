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

    // Debug AI Brain & góc bay (bật true để đọc log chi tiết trong console & chat chủ)
    public static final boolean DEBUG_AI_LOG = false;
    public static final int BRAIN_THINK_INTERVAL_TICKS = 10; // 0.5s / lần ra quyết định

    public static final boolean ALLOW_EARLY_DETONATE = true;
    public static final double EARLY_DETONATE_BONUS_PER_SEC = 0.025; // +2.5% mỗi 1s còn dư
    public static final double MAX_EARLY_DETONATE_BONUS = 2.00;      // Trần tối đa +200%

    public static final double BASE_MANA_REQUIRED = 350.0;
    public static final double OUTDOOR_BONUS_MANA_STEP = 200.0;
    public static final int OUTDOOR_BONUS_SECONDS_PER_STEP = 5;

    // Indoor: tối đa 6 rồng con (đủ 6 hệ không trùng).
    // Cứ mỗi 300 Mana -> +1 rồng con & +5s; sau mốc 6/6 -> +10% ST & +5s cho toàn bầy.
    public static final double INDOOR_BONUS_MANA_STEP = 300.0;
    public static final int INDOOR_BONUS_DURATION_SECONDS = 5;
    public static final int MAX_MINI_DRAGONS = 6;
    public static final double INDOOR_OVERCAP_DMG_BONUS = 0.10;

    public static final int SKY_CHECK_HEIGHT = 16;
    public static final double CRUISE_HEIGHT = 16.5;
    public static final double ORBIT_RADIUS = 19.0; // Nâng 13.5 -> 19.0 để lượn rộng & xoắn nón rõ nét
    public static final double MOUNT_RANGE = 10.5;
    public static final double MOUNT_SEAT_OFFSET_Y = 2.8;
    public static final double MOUNT_MAX_SPEED = 0.52;
    public static final double MOUNT_MAX_HEIGHT = 28.0;
    public static final double COMBAT_MOVE_SPEED_BONUS = 15.0;
    public static final double MOUNTED_DAMAGE_REDUCTION = 0.30;
    public static final int MAX_SBA_TARGETS = 6;
    // Phantom size=0 rộng cánh ~1.8 block -> 0.55 ≈ 1 block
    public static final double MINI_DRAGON_SCALE = 0.55;

    // Rotation ngoài trời: 30s chiến đấu -> 9.3s đổi hệ (3.5s xoắn đỏ -> 3.0s hút xa -> 0.5s nâng orb -> 2.3s mưa beam)
    public static final long SUB_BA_CD_MS = 8_000L;
    public static final int MAX_SUB_BA_PER_ROTATION = 2;

    public static final long SUB_SKILL_CD_MS = 14_000L;
    public static final int MAX_SPECIAL_PER_ROTATION = 2;

    public static final int ARRIVAL_RIFT_PREOPEN_TICKS = 16;   // 0.0 -> 0.8s: chỉ mở khe nứt từ tâm, chưa spawn rồng
    public static final int ARRIVAL_RIFT_HOLD_TICKS = 32;      // 0.8 -> 1.6s: spawn rồng ở t=16 & trồi xuyên khe
    public static final int ARRIVAL_FLYBY_END_TICK = 54;       // 1.6 -> 2.7s: lao xiên & low flyby (giữ 22t)
    public static final int ARRIVAL_TICKS_OUTDOOR = 74;        // 2.7 -> 3.7s: bốc cong nối quỹ đạo r=19 (giữ 20t)
    public static final int ARRIVAL_TICKS_INDOOR = 26;

    // Thông số Rift giáng lâm (chỉ ngoài trời, ~43b 3D từ người chơi)
    public static final double ARRIVAL_RIFT_DIST = 32.0;
    public static final double ARRIVAL_RIFT_HEIGHT_OFFSET = 29.0;
    public static final double ARRIVAL_FLYBY_HEIGHT = 6.5;
    public static final double ARRIVAL_RIFT_HALF_HEIGHT = 8.5; // cao tổng ~17 block
    public static final double ARRIVAL_RIFT_HALF_WIDTH = 2.6;  // rộng tổng ~5.2 block (chưa tính tia sóng)
    public static final int ARRIVAL_RIFT_LIFE_TICKS = 70;      // mở -> giữ -> khép ngược về tâm (age 56..70)
    public static final int ROTATION_ACTIVE_TICKS = 600; // 30s

    // Precondition & buffer AI cho ELEMENT_SHIFT
    public static final int SHIFT_MIN_REMAINING_TICKS = 200; // Còn < 10s -> hủy đổi hệ, giữ form tới khi tự hủy
    public static final double SHIFT_READY_RADIUS_RATIO = 0.72; // r >= 13.68 block
    public static final double SHIFT_READY_MIN_HEIGHT = 11.0;
    public static final int SHIFT_BUFFER_MIN_TICKS = 24; // 1.2s tối thiểu
    public static final int SHIFT_BUFFER_MAX_TICKS = 60; // 3.0s tối đa

    // Timeline ELEMENT_SHIFT 9.3s = 186 ticks (vẫn < ngưỡng hủy 10.0s)
    public static final int SHIFT_APPROACH_TICKS = 70;       // 0 -> 3.5s: xoắn đỏ mượt tốc độ đằm
    public static final int SHIFT_BURST_TICK = 130;          // 3.5 -> 6.5s: 3.0s hút hạt xa vào người
    public static final int SHIFT_ORB_RISE_END_TICK = 140;   // 6.5 -> 7.0s: 0.5s nâng orb +6 block
    public static final int SHIFT_ANIM_TICKS = 186;          // 7.0 -> 9.3s: 2.3s mưa beam gối đầu liên thanh

    public static final double SHIFT_APEX_HEIGHT = 31.0;
    public static final double SHIFT_ORB_OFFSET_Y = 6.0;
    public static final double SHIFT_INNER_RADIUS = 5.0;     // Nới 2.6 -> 5.0 để hết gắt cổ ở vòng tâm
    public static final double SHIFT_CONE_SWEEP_RAD = Math.PI * 1.25; // ~225° gọn và đều lực
    public static final double SHIFT_CENTER_MAX_PULL = 10.0; // Không kéo tâm xoắn quá xa khỏi orbitCenter

    // Hút hạt xa trong 3.0s (giữ nguyên bản đã ổn)
    public static final double SHIFT_ABSORB_MIN_RADIUS = 20.0;
    public static final double SHIFT_ABSORB_MAX_RADIUS = 26.0;
    public static final int SHIFT_ABSORB_MAX_WISPS = 72;

    // Orb -> Beam bộc phát 1 lượt thành mái vòm mưa đạn
    public static final int SHIFT_RAIN_BOLT_COUNT = 18;
    public static final int SHIFT_RAIN_OPENING_BOLTS = 6;      // 6 tia bung mở màn (0..3 ticks)
    public static final int SHIFT_RAIN_MAX_LAUNCH_JITTER = 22; // Đuôi 12 tia rải từ 4..22 ticks (1.1s)
    public static final int SHIFT_BOLT_TRAVEL_MIN_TICKS = 12;  // 0.60s
    public static final int SHIFT_BOLT_TRAVEL_MAX_TICKS = 17;  // 0.85s (chạm đất liên hoàn ~1.35s)
    public static final int SHIFT_BEAM_AFTERGLOW_TICKS = 12;   // 0.60s lưu vệt tán ô
    public static final double SHIFT_BEAM_ARCH_HEIGHT = 5.5;
    public static final double SHIFT_RAIN_RADIUS = 10.5;
    public static final double SHIFT_RAIN_IMPACT_RADIUS = 2.6;
    public static final double SHIFT_RAIN_BOLT_BOMB_RATIO = 0.25;
    //public static final int SHIFT_RAIN_MAX_TRACK_PER_ENEMY = 1;
    public static final int SHIFT_RAIN_MAX_HITS_PER_TARGET = 2;
    public static final double SHIFT_RAIN_SUBSEQUENT_MULT = 0.50;

    public static final int SKILL_APPROACH_TICKS = 20;
    public static final int SKILL_WINDUP_TICKS = 14;
    public static final int REJOIN_ORBIT_TICKS = 14;
    public static final int SHIFT_REJOIN_TICKS = 50; // 2.5s xoắn mượt từ đỉnh tâm về lại quỹ đạo ngoài

    // Special BA kiểu "vọt lên -> khựng gập cổ -> xả quạt"
    public static final int SBA_RISE_END_TICK = 7;
    public static final int SBA_DIP_END_TICK = 12;
    public static final int SBA_TOTAL_TICKS = 22;

    public static final int ASCEND_WARNING_TICKS = 60;
    public static final double ASCEND_APEX_HEIGHT = 26.0;
    public static final int TRAIL_HISTORY = 8;

    // Thời gian tồn tại gốc chưa tính Mana: Lv1 = 30s / Lv2 = 40s / Lv3 = 50s
    public static int getBaseDurationSeconds(int level) {
        return switch (level) {
            case 1 -> 30;
            case 2 -> 40;
            case 3 -> 50;
            default -> (level <= 0) ? 30 : 50;
        };
    }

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