package vn.minecraft.rPGCore.managers.effect;

import org.bukkit.potion.PotionEffectType;

public final class EffectModels {

    private EffectModels() {}

    public enum CustomEffectType {
        // Đợt 1 — 5 debuff
        WEAKNESS(PotionEffectType.WEAKNESS, "Suy Nhược", false),
        INFESTED(PotionEffectType.INFESTED, "Ký Sinh", false),
        OOZING(PotionEffectType.OOZING, "Nhớt Axit", false),
        WEAVING(PotionEffectType.WEAVING, "Trói Tơ", false),
        WIND_CHARGED(PotionEffectType.WIND_CHARGED, "Tụ Khí Bộc Phá", false),

        // Đợt 2 — 4 buff & 2 DoT debuff
        RESISTANCE(PotionEffectType.RESISTANCE, "Đề Kháng", true),
        STRENGTH(PotionEffectType.STRENGTH, "Sức Mạnh", true),
        SPEED(PotionEffectType.SPEED, "Tăng Tốc", true),
        REGENERATION(PotionEffectType.REGENERATION, "Hồi Phục", true),
        POISON(PotionEffectType.POISON, "Trúng Độc", false),
        WITHER(PotionEffectType.WITHER, "Héo Úa", false);

        private final PotionEffectType vanillaType;
        private final String displayName;
        private final boolean buff;

        CustomEffectType(PotionEffectType vanillaType, String displayName, boolean buff) {
            this.vanillaType = vanillaType;
            this.displayName = displayName;
            this.buff = buff;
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