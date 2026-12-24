package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.elements.IDragonElementSkill;
import vn.minecraft.rPGCore.skills.summoner.dragon.nms.PuppetEnderDragon;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.List;

public class DragonIndoorSwarmController {

    private int arrivalTicks = 0;

    public void tick(DragonSession s, IDragonElementSkill activeSkill) {
        World w = s.world();
        List<PuppetEnderDragon> minis = s.miniDragons();
        int count = minis.size();
        if (count == 0) return;

        switch (s.getState()) {
            case SUMMON_ARRIVAL -> {
                arrivalTicks++;
                double ease = 1.0 - Math.pow(1.0 - Math.min(1.0, arrivalTicks / (double) DragonConfig.ARRIVAL_TICKS_INDOOR), 2.0);
                s.addOrbitAngle(0.14);
                double r = 0.4 + ease * 2.6;
                for (int i = 0; i < count; i++) {
                    double a = s.getOrbitAngle() + (2.0 * Math.PI * i) / count;
                    Location loc = s.owner().getLocation().clone().add(Math.cos(a) * r, 2.5 + ease * 0.8, Math.sin(a) * r);
                    float[] yp = s.flight().rawDragonYawPitch(new Vector(-Math.sin(a), 0, Math.cos(a)));
                    minis.get(i).applyPose(loc.getX(), loc.getY(), loc.getZ(), yp[0], yp[1]);
                    s.vfx().spawnDust(w, loc, DragonConfig.primaryColor(s.elem()), 1.2f, 1, 0.1, 0.1, 0.1);
                }
                if (arrivalTicks >= DragonConfig.ARRIVAL_TICKS_INDOOR) s.enterCombatAirAfterArrival();
            }
            case ELEMENT_SHIFT -> {
                int st = s.incShiftTicks();
                double gY = s.flight().findGroundY(w, s.owner().getX(), s.owner().getY() + 1.0, s.owner().getZ());
                double ceilY = s.flight().findCeilingY(w, s.owner().getX(), gY, s.owner().getZ(), 6.5) - 0.8;
                double climb = st <= DragonConfig.SHIFT_BURST_TICK ? st / (double) DragonConfig.SHIFT_BURST_TICK
                        : 1.0 - (st - DragonConfig.SHIFT_BURST_TICK) / (double) Math.max(1, DragonConfig.SHIFT_ANIM_TICKS - DragonConfig.SHIFT_BURST_TICK);
                double hoverY = Math.min(ceilY, gY + 3.0 + climb * 1.4), r = 2.6 - 1.6 * climb;
                s.addOrbitAngle(0.24);
                Color col = DragonConfig.primaryColor(st < DragonConfig.SHIFT_BURST_TICK ? s.getShiftOldElem() : s.elem());
                for (int i = 0; i < count; i++) {
                    double a = s.getOrbitAngle() + (2.0 * Math.PI * i) / count;
                    Location loc = new Location(w, s.owner().getX() + Math.cos(a) * r, hoverY, s.owner().getZ() + Math.sin(a) * r);
                    float[] yp = s.flight().rawDragonYawPitch(new Vector(-Math.sin(a), 0, Math.cos(a)));
                    minis.get(i).applyPose(loc.getX(), loc.getY(), loc.getZ(), yp[0], yp[1]);
                    s.vfx().spawnDust(w, loc, col, 1.3f, 1, 0.08, 0.08, 0.08);
                }
                if (st == DragonConfig.SHIFT_BURST_TICK) s.rotateElementBurst(new Location(w, s.owner().getX(), hoverY, s.owner().getZ()), 3.0);
                if (st >= DragonConfig.SHIFT_ANIM_TICKS) s.afterElementShift();
            }
            case SKILL_APPROACH, SKILL_WINDUP_TURN -> {
                int wt = s.incSkillWindupTicks();
                double gY = s.skillTargetCenter().getY();
                double h = Math.min(s.flight().findCeilingY(w, s.skillTargetCenter().getX(), gY, s.skillTargetCenter().getZ(), 6.5) - 0.8, gY + 3.8);
                s.addOrbitAngle(0.22);
                for (int i = 0; i < count; i++) {
                    double a = s.getOrbitAngle() + (2.0 * Math.PI * i) / count;
                    Location loc = new Location(w, s.skillTargetCenter().getX() + Math.cos(a) * 2.4, h, s.skillTargetCenter().getZ() + Math.sin(a) * 2.4);
                    float[] yp = s.flight().rawDragonYawPitch(s.skillTargetCenter().toVector().subtract(loc.toVector()));
                    minis.get(i).applyPose(loc.getX(), loc.getY(), loc.getZ(), yp[0], yp[1]);
                    s.vfx().spawnDust(w, loc, DragonConfig.primaryColor(s.elem()), 1.25f, 1, 0.08, 0.08, 0.08);
                }
                if (wt % 2 == 0) s.vfx().spawnTelegraphSpiral(w, s.skillTargetCenter(), 5.0, s.elem(), wt);
                if (wt >= 12) s.enterSkillExecute();
            }
            case SKILL_EXECUTE -> {
                int et = s.incSkillExecTicks();
                if (et == 1) activeSkill.executeIndoor(s);
                if (et >= 16) s.finishSkill();
            }
            default -> {
                if (s.getState() == DragonState.REJOIN_ORBIT) s.setCombatAirImmediate();
                LivingEntity smart = s.getState() == DragonState.COMBAT_AIR ? SummonPetManager.getSmartTarget(s.owner()) : null;
                if (smart != null && s.tryTriggerSubSkill(smart, 28.0)) return;

                s.addOrbitAngle(s.getState() == DragonState.LANDED_HOLD ? 0.06 : 0.095);
                double r = s.getState() == DragonState.LANDED_HOLD ? 1.55 : 2.8;
                double hBase = s.getState() == DragonState.LANDED_HOLD ? 2.2 : 3.2;

                for (int i = 0; i < count; i++) {
                    double a = s.getOrbitAngle() + (2.0 * Math.PI * i) / count;
                    Location loc = s.owner().getLocation().clone().add(Math.cos(a) * r, hBase + Math.sin(s.getElapsedTicks() * 0.14 + i) * 0.28, Math.sin(a) * r);
                    Vector dir = (smart != null && smart.getWorld().equals(w))
                            ? smart.getLocation().add(0, 1.0, 0).toVector().subtract(loc.toVector())
                            : new Vector(-Math.sin(a), 0, Math.cos(a));
                    float[] yp = s.flight().rawDragonYawPitch(dir);
                    minis.get(i).applyPose(loc.getX(), loc.getY(), loc.getZ(), yp[0], yp[1]);
                    if (s.getElapsedTicks() % 3 == i % 3) s.vfx().spawnDust(w, loc, DragonConfig.primaryColor(s.elem()), 1.15f, 1, 0.08, 0.08, 0.08);
                }

                if (s.getState() == DragonState.COMBAT_AIR && s.isBaReady() && smart != null && smart.isValid() && CombatManager.canTarget(s.owner(), smart)) {
                    DragonElement elem = s.elem();
                    boolean isSba = s.consumeBaShot(DragonConfig.resolveKind(elem) == ElemKind.WIND ? 8 : 0);
                    if (isSba) {
                        List<LivingEntity> stack = s.combat().getStackedTargets(s.owner(), DragonConfig.MAX_SBA_TARGETS);
                        if (!stack.isEmpty()) {
                            double per = (s.getBaImpactMult() * s.indoorSwarmMult() * 0.85) / count;
                            for (int i = 0; i < count; i++) {
                                s.combat().fireBreathProjectile(s, minis.get(i).getBukkitDragon().getLocation(),
                                        stack.get(i % stack.size()).getLocation().add(0, 0.7, 0), per, s.getBaPoolMult() / count, elem, true, false);
                            }
                            return;
                        }
                    }
                    double perImp = (s.getBaImpactMult() * s.indoorSwarmMult()) / count;
                    double perPool = (s.getBaPoolMult() * s.indoorSwarmMult()) / count;
                    for (PuppetEnderDragon m : minis) {
                        s.combat().fireBreathProjectile(s, m.getBukkitDragon().getLocation(), smart.getLocation().add(0, 0.7, 0), perImp, perPool, elem, false, true);
                    }
                }
            }
        }
    }
}