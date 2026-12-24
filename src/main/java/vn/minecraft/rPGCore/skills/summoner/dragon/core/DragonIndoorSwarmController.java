package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.elements.*;
import vn.minecraft.rPGCore.skills.summoner.dragon.nms.PuppetEnderDragon;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;

public class DragonIndoorSwarmController {

    private static final class MiniAgent {
        final PuppetEnderDragon dragon;
        final DragonElement fixedElement;
        Location pos;
        Vector vel;
        Vector roamOffset;
        int roamTimer;
        final double speedScale;

        MiniAgent(PuppetEnderDragon dragon, DragonElement fixedElement, Location startPos, Random rng) {
            this.dragon = dragon;
            this.fixedElement = fixedElement;
            this.pos = startPos.clone();
            this.vel = new Vector(
                    (rng.nextDouble() - 0.5) * 0.25,
                    (rng.nextDouble() - 0.5) * 0.10,
                    (rng.nextDouble() - 0.5) * 0.25
            );
            this.roamOffset = randomSphereOffset(rng, 2.0, 5.2, 1.8, 4.4);
            this.roamTimer = 20 + rng.nextInt(35);
            this.speedScale = 0.85 + rng.nextDouble() * 0.30;
        }
    }

    private final Map<UUID, MiniAgent> agents = new LinkedHashMap<>();
    private final Deque<DragonElement> elementBag = new ArrayDeque<>();
    private final Map<ElemKind, IDragonElementSkill> singleSkillMap = new EnumMap<>(ElemKind.class);

    private int arrivalTicks = 0;
    private long lastIndoorSubBaMs = 0L;
    private boolean fallbackSkillFired = false;

    public DragonIndoorSwarmController() {
        registerSkill(new FireElementSkill());
        registerSkill(new IceElementSkill());
        registerSkill(new WindElementSkill());
        registerSkill(new EarthElementSkill());
        registerSkill(new SpiritElementSkill());
        registerSkill(new LightElementSkill());
    }

    private void registerSkill(IDragonElementSkill skill) {
        singleSkillMap.put(skill.kind(), skill);
    }

    private DragonElement drawNextFixedElement(Random rng) {
        if (elementBag.isEmpty()) {
            List<DragonElement> batch = new ArrayList<>(Arrays.asList(DragonElement.values()));
            Collections.shuffle(batch, rng);
            elementBag.addAll(batch);
        }
        return elementBag.pollFirst();
    }

    private void syncMiniRoster(DragonSession s) {
        World w = s.world();
        List<PuppetEnderDragon> minis = s.miniDragons();
        Set<UUID> aliveIds = new HashSet<>(minis.size());
        Random rng = s.rng();

        for (PuppetEnderDragon m : minis) {
            UUID id = m.getBukkitDragon().getUniqueId();
            aliveIds.add(id);
            if (!agents.containsKey(id)) {
                Location start = m.getBukkitDragon().getLocation();
                if (start.getWorld() == null || !start.getWorld().equals(w)) {
                    start = s.owner().getLocation().clone().add(randomSphereOffset(rng, 0.6, 1.8, 1.8, 3.0));
                }
                DragonElement fixedElem = drawNextFixedElement(rng);
                agents.put(id, new MiniAgent(m, fixedElem, start, rng));
            }
        }
        agents.keySet().removeIf(id -> !aliveIds.contains(id));
    }

    public void tick(DragonSession s, IDragonElementSkill activeSkill) {
        World w = s.world();
        List<PuppetEnderDragon> minis = s.miniDragons();
        int count = minis.size();
        if (count == 0) {
            agents.clear();
            return;
        }
        syncMiniRoster(s);
        List<MiniAgent> activeList = new ArrayList<>(agents.values());
        if (activeList.isEmpty()) return;

        // Rồng con cố định hệ: bỏ qua hoàn toàn pha nghỉ 5s chuyển nguyên tố
        if (s.getState() == DragonState.ELEMENT_SHIFT) {
            s.afterElementShift();
        }
        if (s.getState() != DragonState.SKILL_EXECUTE) {
            fallbackSkillFired = false;
        }

        switch (s.getState()) {
            case SUMMON_ARRIVAL -> {
                arrivalTicks++;
                Location ownerLoc = s.owner().getLocation();
                for (int i = 0; i < activeList.size(); i++) {
                    MiniAgent a = activeList.get(i);
                    Location goal = ownerLoc.clone().add(a.roamOffset);
                    stepFreeFlight(s, a, activeList, goal, ownerLoc, 0.34, null, i);
                    s.vfx().spawnDust(w, a.pos, DragonConfig.primaryColor(a.fixedElement), 1.15f, 1, 0.1, 0.1, 0.1);
                }
                if (arrivalTicks >= DragonConfig.ARRIVAL_TICKS_INDOOR) {
                    lastIndoorSubBaMs = System.currentTimeMillis();
                    s.enterCombatAirAfterArrival();
                }
            }
            case SKILL_APPROACH, SKILL_WINDUP_TURN -> {
                int wt = s.incSkillWindupTicks();
                Location targetCenter = s.skillTargetCenter();
                for (int i = 0; i < activeList.size(); i++) {
                    MiniAgent a = activeList.get(i);
                    refreshRoamIfNeeded(a, s.rng(), 1.8, 4.6, 2.2, 4.2);
                    Location goal = targetCenter.clone().add(a.roamOffset);
                    stepFreeFlight(s, a, activeList, goal, targetCenter, 0.40, targetCenter.clone().add(0, 1.0, 0), i);
                    s.vfx().spawnDust(w, a.pos, DragonConfig.primaryColor(a.fixedElement), 1.2f, 1, 0.08, 0.08, 0.08);
                }
                if (wt % 2 == 0) s.vfx().spawnTelegraphSpiral(w, targetCenter, 5.0, s.elem(), wt);
                if (wt >= 12) s.enterSkillExecute();
            }
            case SKILL_EXECUTE -> {
                int et = s.incSkillExecTicks();
                Location targetCenter = s.skillTargetCenter();
                for (int i = 0; i < activeList.size(); i++) {
                    MiniAgent a = activeList.get(i);
                    refreshRoamIfNeeded(a, s.rng(), 2.2, 5.2, 2.0, 4.5);
                    Location goal = targetCenter.clone().add(a.roamOffset);
                    stepFreeFlight(s, a, activeList, goal, targetCenter, 0.36, targetCenter.clone().add(0, 1.0, 0), i);
                }
                if (et == 1) {
                    double countScale = 1.0 / Math.max(1, activeList.size());
                    boolean usedSingle = false;
                    for (MiniAgent a : activeList) {
                        IDragonElementSkill ownSkill = singleSkillMap.get(DragonConfig.resolveKind(a.fixedElement));
                        if (ownSkill != null && ownSkill.supportsIndoorSingle()) {
                            ownSkill.executeIndoorSingle(s, a.pos.clone(), a.fixedElement, countScale);
                            usedSingle = true;
                        }
                    }
                    // Fallback an toàn: nếu 6 file *ElementSkill chưa dán executeIndoorSingle -> chỉ gọi 1 lần
                    if (!usedSingle && !fallbackSkillFired && activeSkill != null) {
                        fallbackSkillFired = true;
                        activeSkill.executeIndoor(s);
                    }
                }
                if (et >= 16) s.finishSkill();
            }
            default -> {
                if (s.getState() == DragonState.REJOIN_ORBIT) s.setCombatAirImmediate();

                boolean inCombat = (s.getState() == DragonState.COMBAT_AIR);
                LivingEntity smart = inCombat ? SummonPetManager.getSmartTarget(s.owner()) : null;
                if (smart != null && s.tryTriggerSubSkill(smart, 28.0)) return;

                boolean landed = (s.getState() == DragonState.LANDED_HOLD);
                Location ownerLoc = s.owner().getLocation();
                List<LivingEntity> stack = inCombat ? s.combat().getStackedTargets(s.owner(), DragonConfig.MAX_SBA_TARGETS) : Collections.emptyList();

                for (int i = 0; i < activeList.size(); i++) {
                    MiniAgent a = activeList.get(i);
                    LivingEntity focus = !stack.isEmpty() ? stack.get(i % stack.size()) : smart;
                    boolean hasFocus = (focus != null && focus.isValid() && !focus.isDead() && focus.getWorld().equals(w));

                    if (landed) {
                        refreshRoamIfNeeded(a, s.rng(), 1.1, 2.5, 1.5, 3.0);
                    } else if (hasFocus) {
                        refreshRoamIfNeeded(a, s.rng(), 2.2, 5.4, 1.8, 4.4);
                    } else {
                        refreshRoamIfNeeded(a, s.rng(), 1.8, 5.6, 2.0, 4.6);
                    }

                    Location anchor = hasFocus ? focus.getLocation() : ownerLoc;
                    Location goal = anchor.clone().add(a.roamOffset);
                    Location lookAt = hasFocus ? focus.getLocation().clone().add(0, 1.0, 0) : null;
                    double maxSpd = landed ? 0.18 : (hasFocus ? 0.40 : 0.26);

                    stepFreeFlight(s, a, activeList, goal, anchor, maxSpd, lookAt, i);
                }

                if (!inCombat || smart == null || !smart.isValid() || !CombatManager.canTarget(s.owner(), smart)) {
                    return;
                }

                // SubBA (8s/lần): mỗi rồng con bắn 1 chùm tia đúng hệ cố định vào mục tiêu Stack
                long now = System.currentTimeMillis();
                if (lastIndoorSubBaMs == 0L) {
                    lastIndoorSubBaMs = now;
                } else if (now - lastIndoorSubBaMs >= DragonConfig.SUB_BA_CD_MS && !stack.isEmpty()) {
                    lastIndoorSubBaMs = now;
                    double perImp = (s.getBaImpactMult() * s.indoorSwarmMult() * 0.85) / count;
                    double perPool = (s.getBaPoolMult() * s.indoorSwarmMult()) / count;
                    for (int i = 0; i < activeList.size(); i++) {
                        MiniAgent a = activeList.get(i);
                        LivingEntity t = stack.get(i % stack.size());
                        s.combat().fireBreathProjectile(s, a.pos.clone(),
                                t.getLocation().add(0, 0.7, 0), perImp, perPool, a.fixedElement, true, i == 0);
                    }
                    return;
                }

                // Đánh thường (BA) theo nhịp ElementalDragonProfile.getBaCooldownTicks (60/56/52 ticks)
                if (s.isBaReady()) {
                    s.consumeBaShot(0);
                    double perImp = (s.getBaImpactMult() * s.indoorSwarmMult()) / count;
                    double perPool = (s.getBaPoolMult() * s.indoorSwarmMult()) / count;
                    for (int i = 0; i < activeList.size(); i++) {
                        MiniAgent a = activeList.get(i);
                        LivingEntity t = !stack.isEmpty() ? stack.get(i % stack.size()) : smart;
                        s.combat().fireBreathProjectile(s, a.pos.clone(),
                                t.getLocation().add(0, 0.7, 0), perImp, perPool, a.fixedElement, false, i == 0);
                    }
                }
            }
        }
    }

    private void stepFreeFlight(DragonSession s, MiniAgent a, List<MiniAgent> all, Location goal,
                                Location leashAnchor, double baseMaxSpeed, Location lookAt, int index) {
        World w = s.world();
        if (a.pos.getWorld() == null || !a.pos.getWorld().equals(w)) {
            a.pos = leashAnchor.clone().add(0, 2.5, 0);
            a.vel.zero();
        }

        // 1. Lực hướng tới điểm bay tự do
        Vector toGoal = goal.toVector().subtract(a.pos.toVector());
        if (toGoal.lengthSquared() > 1e-4) {
            toGoal.normalize().multiply(0.065 * a.speedScale);
        } else {
            toGoal.zero();
        }

        // 2. Lực kéo nhẹ nếu bay quá xa chủ/mục tiêu (chống lạc khỏi hang)
        Vector toLeash = leashAnchor.toVector().subtract(a.pos.toVector());
        double leashDistSq = toLeash.lengthSquared();
        if (leashDistSq > 9.0 * 9.0) {
            toGoal.add(toLeash.normalize().multiply(0.22));
        }

        // 3. Lực tách đàn (boids separation) để không chồng cục
        Vector sep = new Vector();
        for (MiniAgent other : all) {
            if (other == a || other.pos.getWorld() == null || !other.pos.getWorld().equals(w)) continue;
            Vector diff = a.pos.toVector().subtract(other.pos.toVector());
            double dSq = diff.lengthSquared();
            if (dSq > 1e-4 && dSq < 1.85 * 1.85) {
                double d = Math.sqrt(dSq);
                sep.add(diff.multiply(((1.85 - d) / d) * 0.085));
            }
        }

        a.vel.multiply(0.84).add(toGoal).add(sep);
        double maxSpd = baseMaxSpeed * a.speedScale;
        if (a.vel.lengthSquared() > maxSpd * maxSpd) {
            a.vel.normalize().multiply(maxSpd);
        }

        Location next = a.pos.clone().add(a.vel);
        double gY = s.flight().findGroundY(w, next.getX(), a.pos.getY() + 1.0, next.getZ());
        double ceilY = s.flight().findCeilingY(w, next.getX(), gY, next.getZ(), 6.5) - 0.7;
        if (ceilY < gY + 1.2) ceilY = gY + 1.8;
        next.setY(Math.max(gY + 1.0, Math.min(ceilY, next.getY())));

        if (w.getBlockAt(next).getType().isSolid()) {
            // Đụng tường -> bẻ lái về phía chủ/mục tiêu
            Vector recover = leashAnchor.clone().add(0, 2.0, 0).toVector().subtract(a.pos.toVector());
            if (recover.lengthSquared() > 1e-4) {
                a.vel = recover.normalize().multiply(0.18);
                next = a.pos.clone().add(a.vel);
                if (w.getBlockAt(next).getType().isSolid()) next = a.pos.clone();
            } else {
                next = a.pos.clone();
            }
        }

        a.pos = next;
        Vector faceDir;
        if (lookAt != null && lookAt.getWorld() != null && lookAt.getWorld().equals(w)) {
            faceDir = lookAt.toVector().subtract(a.pos.toVector());
        } else {
            faceDir = a.vel.clone();
        }
        if (faceDir.lengthSquared() < 1e-6) faceDir = new Vector(0, 0, 1);

        float[] yp = s.flight().rawDragonYawPitch(faceDir);
        a.dragon.applyPose(a.pos.getX(), a.pos.getY(), a.pos.getZ(), yp[0], yp[1]);

        if (s.getElapsedTicks() % 3 == index % 3) {
            s.vfx().spawnDust(w, a.pos, DragonConfig.primaryColor(a.fixedElement), 1.05f, 1, 0.08, 0.08, 0.08);
        }
    }

    private void refreshRoamIfNeeded(MiniAgent a, Random rng, double minR, double maxR, double minY, double maxY) {
        if (--a.roamTimer <= 0) {
            a.roamOffset = randomSphereOffset(rng, minR, maxR, minY, maxY);
            a.roamTimer = 22 + rng.nextInt(34);
        }
    }

    private static Vector randomSphereOffset(Random rng, double minR, double maxR, double minY, double maxY) {
        double angle = rng.nextDouble() * Math.PI * 2.0;
        double r = minR + rng.nextDouble() * (maxR - minR);
        double y = minY + rng.nextDouble() * (maxY - minY);
        return new Vector(Math.cos(angle) * r, y, Math.sin(angle) * r);
    }
}