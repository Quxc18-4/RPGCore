package vn.minecraft.rPGCore.skills.summoner.dragon.elements;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonContext;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

public interface IDragonElementSkill {
    ElemKind kind();
    String displayName();
    default double telegraphRadius() { return 6.0; }

    Location computeStagingPos(DragonContext ctx, Location targetGround, Vector dir, Vector side, double maxY);

    default Vector windupFaceDirection(DragonContext ctx) {
        Vector toTarget = ctx.skillTargetCenter().toVector().subtract(ctx.skillStagingPos().toVector());
        return toTarget.lengthSquared() < 1e-4 ? ctx.skillDir().clone() : toTarget;
    }

    void tickOutdoor(DragonContext ctx, int execTick);
    void executeIndoor(DragonContext ctx);

    // Chế độ trong hang: mỗi rồng con 1 nguyên tố cố định
    default boolean supportsIndoorSingle() { return false; }

    default void executeIndoorSingle(DragonContext ctx, Location origin, DragonElement elem, double countScale) {}
}