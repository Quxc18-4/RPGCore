package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.potion.PotionEffectType;

public final class EffectModels {

    private EffectModels() {}

    public enum CustomEffectType {
        // Đợt 1 — 5 debuff
        WEAKNESS(PotionEffectType.WEAKNESS, "Suy Nhược", false, false),
        INFESTED(PotionEffectType.INFESTED, "Ký Sinh", false, false),
        OOZING(PotionEffectType.OOZING, "Nhớt Axit", false, false),
        WEAVING(PotionEffectType.WEAVING, "Trói Tơ", false, false),
        WIND_CHARGED(PotionEffectType.WIND_CHARGED, "Tụ Khí Bộc Phá", false, false),

        // Đợt 2 — 4 buff & 2 DoT debuff
        RESISTANCE(PotionEffectType.RESISTANCE, "Đề Kháng", true, false),
        STRENGTH(PotionEffectType.STRENGTH, "Sức Mạnh", true, false),
        SPEED(PotionEffectType.SPEED, "Gia Tốc", true, false),
        REGENERATION(PotionEffectType.REGENERATION, "Hồi Phục", true, false),
        POISON(PotionEffectType.POISON, "Trúng Độc", false, false),
        WITHER(PotionEffectType.WITHER, "Mục Rữa", false, false),

        // Đợt 3 — 3 buff, 5 debuff & 2 instant
        HASTE(PotionEffectType.HASTE, "Khéo Tay", true, false),
        LUCK(PotionEffectType.LUCK, "May Mắn", true, false),
        HEALTH_BOOST(PotionEffectType.HEALTH_BOOST, "Tăng Sinh Lực", true, false),
        MINING_FATIGUE(PotionEffectType.MINING_FATIGUE, "Kiệt Sức", false, false),
        UNLUCK(PotionEffectType.UNLUCK, "Xui Xẻo", false, false),
        BLINDNESS(PotionEffectType.BLINDNESS, "Mù Lòa", false, false),
        DARKNESS(PotionEffectType.DARKNESS, "Bóng Tối", false, false),
        NAUSEA(PotionEffectType.NAUSEA, "Choáng Váng", false, false),
        INSTANT_HEALTH(PotionEffectType.INSTANT_HEALTH, "Hồi Máu Tức Thì", true, true),
        INSTANT_DAMAGE(PotionEffectType.INSTANT_DAMAGE, "Sát Thương Tức Thì", false, true);

        private final PotionEffectType vanillaType;
        private final String displayName;
        private final boolean buff;
        private final boolean instant;

        CustomEffectType(PotionEffectType vanillaType, String displayName, boolean buff, boolean instant) {
            this.vanillaType = vanillaType;
            this.displayName = displayName;
            this.buff = buff;
            this.instant = instant;
        }

        public PotionEffectType getVanillaType() {
            return vanillaType;
        }

        public String getDisplayName() {
            return displayName;
        }

        public boolean isBuff() {
            return buff;
        }

        public boolean isInstant() {
            return instant;
        }

        public static CustomEffectType fromVanilla(PotionEffectType type) {
            if (type == null) return null;
            for (CustomEffectType c : values()) {
                if (c.vanillaType != null && c.vanillaType.equals(type)) {
                    return c;
                }
            }
            return null;
        }
    }
}