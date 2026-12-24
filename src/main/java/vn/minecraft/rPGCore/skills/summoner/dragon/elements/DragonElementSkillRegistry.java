package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;

import java.util.EnumMap;
import java.util.Map;

public final class DragonElementSkillRegistry {

    private static final Map<ElemKind, IDragonElementSkill> SKILLS = new EnumMap<>(ElemKind.class);

    static {
        register(new FireElementSkill());
        register(new IceElementSkill());
        register(new WindElementSkill());
        register(new EarthElementSkill());
        register(new SpiritElementSkill());
        register(new LightElementSkill());
    }

    private DragonElementSkillRegistry() {}

    private static void register(IDragonElementSkill skill) {
        SKILLS.put(skill.kind(), skill);
    }

    public static IDragonElementSkill get(ElemKind kind) {
        return SKILLS.getOrDefault(kind, SKILLS.get(ElemKind.FIRE));
    }
}