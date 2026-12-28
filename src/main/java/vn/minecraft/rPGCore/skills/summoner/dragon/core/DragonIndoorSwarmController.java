package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.elements.*;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;

public class DragonIndoorSwarmController {

    // [TẠM TẮT RỒNG CON] Giữ hàm rỗng để DragonSession không lỗi biên dịch
    public DragonIndoorSwarmController() {}
    void updateNames(DragonSession s) {}
    public void tick(DragonSession s) {}
    public void cleanup() {}

//    private static final double COMBAT_SPIN_RAD_PER_TICK = 0.055; // ~5.7s / vòng khi đánh quái
//    private static final double IDLE_SPIN_RAD_PER_TICK = 0.024;   // ~13s / vòng quanh chủ
//    private static final double LANDED_SPIN_RAD_PER_TICK = 0.012;
//    private static final double SEPARATION_RADIUS = 2.4;
//    private static final double SEPARATION_WEIGHT = 0.12;
//    private static final double MAX_SEPARATION_FORCE = 0.14;
//
//    private static final double MAX_TARGET_RANGE = 28.0;
//    private static final double MAX_TARGET_RANGE_SQ = MAX_TARGET_RANGE * MAX_TARGET_RANGE;
//    // Giữ tâm bay của rồng con trong vòng 14b quanh chủ, Hard Leash kéo về ở 22b để không ping-pong
//    private static final double MAX_ANCHOR_OWNER_DIST = 14.0;
//    private static final double HARD_LEASH_OWNER_DIST_SQ = 22.0 * 22.0;
//    private static final int STUCK_TELEPORT_TICKS = 8;
//
//    // CD kép cho kỹ năng nguyên tố: 1 con ra chiêu -> 5 con còn lại khóa 5s + xếp vòng không trùng
//    private static final long GLOBAL_SKILL_CD_MS = 5_000L;
//    private static final long INITIAL_SKILL_DELAY_MS = 2_500L;
//    // 6 lần cast đơn / 30s * (1/3) = 2.0 chu kỳ đầy đủ / 30s (không nhân indoorSwarmMult ở đây)
//    private static final double SINGLE_SKILL_SCALE = 1.0 / 3.0;
//    private static final long SKILL_TAG_DISPLAY_MS = 2_000L;
//
//    // Giãn nhịp bắn thường & SubBA mỗi con cách nhau 5 ticks để mượt và đỡ lag
//    private static final int BA_STAGGER_TICKS = 5;
//    private static final int SUB_BA_STAGGER_TICKS = 5;
//    private static final int TRAIL_INTERVAL_TICKS = 6;
//
//    private static final class MiniAgent {
//        final Phantom phantom;
//        final DragonElement fixedElement;
//        Location pos;
//        Vector vel;
//        final double phaseSeed;
//        final double speedScale;
//        UUID assignedTargetId = null;
//        int stuckTicks = 0;
//        long personalSkillReadyAtMs = 0L;
//        String activeSkillTag = null;
//        long activeSkillTagUntilMs = 0L;
//        String lastRenderedName = null;
//        float lastYaw = 0.0f;
//        float lastPitch = 0.0f;
//        boolean hasRot = false;
//
//        MiniAgent(Phantom phantom, DragonElement fixedElement, Location startPos, double phaseSeed, Random rng) {
//            this.phantom = phantom;
//            this.fixedElement = fixedElement;
//            this.pos = startPos.clone();
//            this.vel = new Vector();
//            this.phaseSeed = phaseSeed;
//            this.speedScale = 0.92 + rng.nextDouble() * 0.16;
//        }
//    }
//
//    private final Map<UUID, MiniAgent> agents = new LinkedHashMap<>();
//    private final Deque<DragonElement> elementBag = new ArrayDeque<>();
//    private final Map<ElemKind, IDragonElementSkill> singleSkillMap = new EnumMap<>(ElemKind.class);
//    private final Set<UUID> usedSkillIds = new HashSet<>();
//
//    private double combatPhase = 0.0;
//    private double idlePhase = 0.0;
//    private int arrivalTicks = 0;
//    private long lastIndoorSubBaMs = 0L;
//    private long nextGlobalSkillAtMs = 0L;
//    private UUID lastSkillCasterId = null;
//
//    public DragonIndoorSwarmController() {
//        registerSkill(new FireElementSkill());
//        registerSkill(new IceElementSkill());
//        registerSkill(new WindElementSkill());
//        registerSkill(new EarthElementSkill());
//        registerSkill(new SpiritElementSkill());
//        registerSkill(new LightElementSkill());
//    }
//
//    private void registerSkill(IDragonElementSkill skill) {
//        singleSkillMap.put(skill.kind(), skill);
//    }
//
//    private DragonElement drawNextUniqueElement(Random rng) {
//        Set<ElemKind> usedKinds = new HashSet<>();
//        for (MiniAgent a : agents.values()) {
//            usedKinds.add(DragonConfig.resolveKind(a.fixedElement));
//        }
//
//        if (elementBag.isEmpty()) {
//            List<DragonElement> batch = new ArrayList<>(Arrays.asList(DragonElement.values()));
//            Collections.shuffle(batch, rng);
//            elementBag.addAll(batch);
//        }
//
//        List<DragonElement> skipped = new ArrayList<>();
//        DragonElement picked = null;
//        while (!elementBag.isEmpty()) {
//            DragonElement candidate = elementBag.pollFirst();
//            if (!usedKinds.contains(DragonConfig.resolveKind(candidate))) {
//                picked = candidate;
//                break;
//            }
//            skipped.add(candidate);
//        }
//        elementBag.addAll(skipped);
//
//        if (picked == null) {
//            List<DragonElement> rest = new ArrayList<>();
//            for (DragonElement e : DragonElement.values()) {
//                if (!usedKinds.contains(DragonConfig.resolveKind(e))) rest.add(e);
//            }
//            if (!rest.isEmpty()) {
//                picked = rest.get(rng.nextInt(rest.size()));
//            } else {
//                DragonElement[] all = DragonElement.values();
//                picked = all[rng.nextInt(all.length)];
//            }
//        }
//        return picked;
//    }
//
//    private void syncMiniRoster(DragonSession s) {
//        World w = s.world();
//        Location ownerLoc = s.owner().getLocation();
//        List<Phantom> minis = s.miniPhantoms();
//        Set<UUID> aliveIds = new HashSet<>(minis.size());
//        Random rng = s.rng();
//        long now = System.currentTimeMillis();
//        int totalExpected = Math.max(1, minis.size());
//
//        for (int idx = 0; idx < minis.size(); idx++) {
//            Phantom p = minis.get(idx);
//            if (p == null || !p.isValid() || p.isDead()) continue;
//            if (p.getFireTicks() > 0) p.setFireTicks(0);
//
//            UUID id = p.getUniqueId();
//            aliveIds.add(id);
//            if (!agents.containsKey(id)) {
//                p.setGlowing(false);
//                DragonElement fixedElem = drawNextUniqueElement(rng);
//                double phaseSeed = rng.nextDouble() * Math.PI * 2.0;
//                // Phân bổ sẵn mỗi con ra đúng góc vòng để không bị đẩy bung khỏi 1 điểm khi spawn
//                Location start = findSafeSlotAround(w, ownerLoc, idx, totalExpected, s.getElapsedTicks(), phaseSeed, 3.0, 2.0, 2.9);
//                MiniAgent created = new MiniAgent(p, fixedElem, start, phaseSeed, rng);
//                p.teleport(start);
//                agents.put(id, created);
//                updateAgentName(s, created, now);
//            }
//        }
//
//        agents.entrySet().removeIf(entry -> {
//            UUID id = entry.getKey();
//            if (!aliveIds.contains(id)) {
//                usedSkillIds.remove(id);
//                if (id.equals(lastSkillCasterId)) lastSkillCasterId = null;
//                return true;
//            }
//            return false;
//        });
//    }
//
//    void updateNames(DragonSession s) {
//        if (agents.isEmpty()) return;
//        long now = System.currentTimeMillis();
//        for (MiniAgent a : agents.values()) {
//            updateAgentName(s, a, now);
//        }
//    }
//
//    private void updateAgentName(DragonSession s, MiniAgent a, long now) {
//        if (a.phantom == null || !a.phantom.isValid()) return;
//        int sec = s.getRemainingSeconds();
//        String tag;
//        if (now < a.activeSkillTagUntilMs && a.activeSkillTag != null) {
//            tag = " §c[" + a.activeSkillTag + "]";
//        } else {
//            tag = switch (s.getState()) {
//                case SUMMON_ARRIVAL -> " §e...";
//                case LANDED_HOLD -> " §a[Tụ] §e" + sec + "s";
//                case ASCEND_BURST_WARNING -> " §c§l[NỔ!]";
//                default -> " §e" + sec + "s";
//            };
//        }
//        String name = a.fixedElement.getBadge() + tag;
//        if (!name.equals(a.lastRenderedName)) {
//            a.phantom.setCustomName(name);
//            a.phantom.setCustomNameVisible(true);
//            a.lastRenderedName = name;
//        }
//    }
//
//    public void tick(DragonSession s) {
//        World w = s.world();
//        List<Phantom> minis = s.miniPhantoms();
//        if (minis.isEmpty()) {
//            cleanup();
//            return;
//        }
//        syncMiniRoster(s);
//        List<MiniAgent> activeList = new ArrayList<>(agents.values());
//        if (activeList.isEmpty()) return;
//        int count = activeList.size();
//        int elapsed = s.getElapsedTicks();
//
//        // Rồng con cố định hệ: bỏ qua hoàn toàn pha nghỉ chuyển nguyên tố
//        if (s.getState() == DragonState.ELEMENT_SHIFT) {
//            s.afterElementShift();
//        }
//        // Không để trạng thái cast cũ khóa toàn đội
//        if (s.getState() == DragonState.SKILL_APPROACH
//                || s.getState() == DragonState.SKILL_WINDUP_TURN
//                || s.getState() == DragonState.SKILL_EXECUTE) {
//            s.finishSkill();
//        }
//
//        if (s.getState() == DragonState.LANDED_HOLD) {
//            idlePhase += LANDED_SPIN_RAD_PER_TICK;
//        } else {
//            combatPhase += COMBAT_SPIN_RAD_PER_TICK;
//            idlePhase += IDLE_SPIN_RAD_PER_TICK;
//        }
//
//        Location ownerLoc = s.owner().getLocation();
//        if (s.getState() == DragonState.SUMMON_ARRIVAL) {
//            arrivalTicks++;
//            for (int i = 0; i < count; i++) {
//                MiniAgent a = activeList.get(i);
//                Location goal = computeSectorGoal(ownerLoc, i, count, elapsed, a.phaseSeed, idlePhase, 3.2, 2.0, 2.9, false);
//                stepFreeFlight(s, a, activeList, goal, ownerLoc, ownerLoc, 0.34, null, i, count);
//                if (arrivalTicks % 4 == i % 4) {
//                    s.vfx().spawnDust(w, a.pos, DragonConfig.primaryColor(a.fixedElement), 0.62f, 1, 0.06, 0.06, 0.06);
//                }
//            }
//            if (arrivalTicks >= DragonConfig.ARRIVAL_TICKS_INDOOR) {
//                long now = System.currentTimeMillis();
//                lastIndoorSubBaMs = now;
//                nextGlobalSkillAtMs = now + INITIAL_SKILL_DELAY_MS;
//                s.enterCombatAirAfterArrival();
//            }
//            return;
//        }
//
//        if (s.getState() == DragonState.REJOIN_ORBIT) s.setCombatAirImmediate();
//
//        boolean inCombat = (s.getState() == DragonState.COMBAT_AIR);
//        boolean landed = (s.getState() == DragonState.LANDED_HOLD);
//        LivingEntity smart = inCombat ? SummonPetManager.getSmartTarget(s.owner()) : null;
//        List<LivingEntity> liveStack = inCombat ? resolveDistinctTargets(s, smart) : Collections.emptyList();
//
//        // Gán mục tiêu bám dính cân bằng tải: không đảo lộn khi SummonerClass đẩy quái mới lên đầu stack
//        reassignBalancedTargets(activeList, liveStack);
//
//        Map<UUID, LivingEntity> validById = new HashMap<>(liveStack.size());
//        for (LivingEntity e : liveStack) {
//            validById.put(e.getUniqueId(), e);
//        }
//
//        // Nhóm các con cùng bám 1 mục tiêu để chia góc vòng đều nhau quanh đúng mục tiêu đó
//        Map<UUID, List<MiniAgent>> targetGroups = new LinkedHashMap<>();
//        List<MiniAgent> idleGroup = new ArrayList<>();
//        for (MiniAgent a : activeList) {
//            if (a.assignedTargetId != null && validById.containsKey(a.assignedTargetId)) {
//                targetGroups.computeIfAbsent(a.assignedTargetId, k -> new ArrayList<>()).add(a);
//            } else {
//                idleGroup.add(a);
//            }
//        }
//
//        for (Map.Entry<UUID, List<MiniAgent>> entry : targetGroups.entrySet()) {
//            LivingEntity target = validById.get(entry.getKey());
//            List<MiniAgent> group = entry.getValue();
//            int gSize = group.size();
//            Location clampedAnchor = clampAnchorToOwner(ownerLoc, target.getLocation(), MAX_ANCHOR_OWNER_DIST);
//            double ringR = gSize == 1 ? 3.4 : (gSize <= 3 ? 4.0 : 4.8);
//            Location lookAt = target.getLocation().clone().add(0, 1.0, 0);
//
//            for (int gIdx = 0; gIdx < gSize; gIdx++) {
//                MiniAgent a = group.get(gIdx);
//                Location goal = computeSectorGoal(clampedAnchor, gIdx, gSize, elapsed, a.phaseSeed, combatPhase, ringR, 2.4, 3.5, true);
//                stepFreeFlight(s, a, activeList, goal, clampedAnchor, ownerLoc, 0.40, lookAt, gIdx, gSize);
//            }
//        }
//
//        if (!idleGroup.isEmpty()) {
//            int iSize = idleGroup.size();
//            double ringR = landed ? 2.6 : 3.4;
//            double evenY = landed ? 1.6 : 2.1;
//            double oddY = landed ? 2.4 : 3.0;
//            double maxSpd = landed ? 0.20 : 0.30;
//            for (int idx = 0; idx < iSize; idx++) {
//                MiniAgent a = idleGroup.get(idx);
//                Location goal = computeSectorGoal(ownerLoc, idx, iSize, elapsed, a.phaseSeed, idlePhase, ringR, evenY, oddY, false);
//                stepFreeFlight(s, a, activeList, goal, ownerLoc, ownerLoc, maxSpd, null, idx, iSize);
//            }
//        }
//
//        if (!inCombat || liveStack.isEmpty()) {
//            return;
//        }
//
//        long now = System.currentTimeMillis();
//
//        // 1. Kỹ năng nguyên tố xoay vòng đơn lẻ: 1 con cast -> 5 con còn lại khóa CD chung 5s
//        if (tryCastSingleMiniSkill(s, activeList, validById, liveStack, smart, now)) {
//            return;
//        }
//
//        // 2. SubBA (8s/lần): reset luôn baTimer để KHÔNG double-fire chung tick kế tiếp với BA
//        if (lastIndoorSubBaMs == 0L) {
//            lastIndoorSubBaMs = now;
//        } else if (now - lastIndoorSubBaMs >= DragonConfig.SUB_BA_CD_MS) {
//            lastIndoorSubBaMs = now;
//            s.consumeBaShot(0);
//            double perImp = (s.getBaImpactMult() * s.indoorSwarmMult() * 0.85) / count;
//            double perPool = (s.getBaPoolMult() * s.indoorSwarmMult()) / count;
//            fireStaggeredVolley(s, activeList, validById, liveStack, smart, perImp, perPool, true, SUB_BA_STAGGER_TICKS);
//            return;
//        }
//
//        // 3. Đánh thường (BA) giãn đều mỗi con cách nhau 5 ticks
//        if (s.isBaReady()) {
//            s.consumeBaShot(0);
//            double perImp = (s.getBaImpactMult() * s.indoorSwarmMult()) / count;
//            double perPool = (s.getBaPoolMult() * s.indoorSwarmMult()) / count;
//            fireStaggeredVolley(s, activeList, validById, liveStack, smart, perImp, perPool, false, BA_STAGGER_TICKS);
//        }
//    }
//
//    private List<LivingEntity> resolveDistinctTargets(DragonSession s, LivingEntity smart) {
//        World w = s.world();
//        Player owner = s.owner();
//        Location ownerLoc = owner.getLocation();
//        Map<UUID, LivingEntity> unique = new LinkedHashMap<>();
//
//        for (LivingEntity e : s.combat().getStackedTargets(owner, DragonConfig.MAX_SBA_TARGETS)) {
//            addIfValidTarget(unique, owner, w, ownerLoc, e);
//        }
//
//        // Dự phòng đọc trực tiếp Summoner_Target_Stack nếu getStackedTargets trả thiếu
//        if (unique.size() < DragonConfig.MAX_SBA_TARGETS && owner.hasMetadata(DragonConfig.META_TARGET_STACK)) {
//            List<MetadataValue> meta = owner.getMetadata(DragonConfig.META_TARGET_STACK);
//            if (!meta.isEmpty() && meta.get(0).value() instanceof List<?> rawList) {
//                for (Object obj : rawList) {
//                    if (unique.size() >= DragonConfig.MAX_SBA_TARGETS) break;
//                    if (obj instanceof LivingEntity le) {
//                        addIfValidTarget(unique, owner, w, ownerLoc, le);
//                    }
//                }
//            }
//        }
//
//        if (smart != null) {
//            addIfValidTarget(unique, owner, w, ownerLoc, smart);
//        }
//        return new ArrayList<>(unique.values());
//    }
//
//    private static void addIfValidTarget(Map<UUID, LivingEntity> map, Player owner, World w,
//                                         Location ownerLoc, LivingEntity e) {
//        if (e == null || !e.isValid() || e.isDead()) return;
//        if (!w.equals(e.getWorld())) return;
//        if (e.getLocation().distanceSquared(ownerLoc) > MAX_TARGET_RANGE_SQ) return;
//        if (!CombatManager.canTarget(owner, e)) return;
//        map.putIfAbsent(e.getUniqueId(), e);
//    }
//
//    private void reassignBalancedTargets(List<MiniAgent> activeList, List<LivingEntity> liveStack) {
//        if (liveStack.isEmpty()) {
//            for (MiniAgent a : activeList) a.assignedTargetId = null;
//            return;
//        }
//
//        Map<UUID, Integer> load = new LinkedHashMap<>(liveStack.size());
//        for (LivingEntity e : liveStack) {
//            load.put(e.getUniqueId(), 0);
//        }
//
//        for (MiniAgent a : activeList) {
//            if (a.assignedTargetId != null && load.containsKey(a.assignedTargetId)) {
//                load.put(a.assignedTargetId, load.get(a.assignedTargetId) + 1);
//            } else {
//                a.assignedTargetId = null;
//            }
//        }
//
//        for (MiniAgent a : activeList) {
//            if (a.assignedTargetId != null) continue;
//            UUID least = pickLeastLoaded(load);
//            a.assignedTargetId = least;
//            load.put(least, load.get(least) + 1);
//        }
//
//        while (true) {
//            UUID maxId = null, minId = null;
//            int maxVal = Integer.MIN_VALUE, minVal = Integer.MAX_VALUE;
//            for (Map.Entry<UUID, Integer> entry : load.entrySet()) {
//                int v = entry.getValue();
//                if (v > maxVal) { maxVal = v; maxId = entry.getKey(); }
//                if (v < minVal) { minVal = v; minId = entry.getKey(); }
//            }
//            if (maxId == null || minId == null || maxVal - minVal <= 1) break;
//
//            MiniAgent mover = null;
//            for (int i = activeList.size() - 1; i >= 0; i--) {
//                MiniAgent a = activeList.get(i);
//                if (maxId.equals(a.assignedTargetId)) {
//                    mover = a;
//                    break;
//                }
//            }
//            if (mover == null) break;
//            mover.assignedTargetId = minId;
//            load.put(maxId, maxVal - 1);
//            load.put(minId, minVal + 1);
//        }
//    }
//
//    private static UUID pickLeastLoaded(Map<UUID, Integer> load) {
//        UUID bestId = null;
//        int bestVal = Integer.MAX_VALUE;
//        for (Map.Entry<UUID, Integer> entry : load.entrySet()) {
//            if (entry.getValue() < bestVal) {
//                bestVal = entry.getValue();
//                bestId = entry.getKey();
//            }
//        }
//        return bestId;
//    }
//
//    private boolean tryCastSingleMiniSkill(DragonSession s, List<MiniAgent> activeList,
//                                           Map<UUID, LivingEntity> validById,
//                                           List<LivingEntity> liveStack,
//                                           LivingEntity smart, long now) {
//        if (now < nextGlobalSkillAtMs) return false;
//        MiniAgent caster = pickNextSkillCaster(activeList, now, s.rng());
//        if (caster == null) return false;
//
//        int casterIdx = activeList.indexOf(caster);
//        LivingEntity target = (caster.assignedTargetId != null) ? validById.get(caster.assignedTargetId) : null;
//        if (!isValidCombatTarget(s, target)) {
//            target = findFallbackTarget(s, liveStack, casterIdx, smart);
//        }
//        if (target == null) return false;
//
//        IDragonElementSkill ownSkill = singleSkillMap.get(DragonConfig.resolveKind(caster.fixedElement));
//        if (ownSkill == null || !ownSkill.supportsIndoorSingle()) return false;
//
//        UUID casterId = caster.phantom.getUniqueId();
//        usedSkillIds.add(casterId);
//        lastSkillCasterId = casterId;
//        caster.personalSkillReadyAtMs = now + Math.max(GLOBAL_SKILL_CD_MS, DragonConfig.SUB_SKILL_CD_MS);
//        nextGlobalSkillAtMs = now + GLOBAL_SKILL_CD_MS;
//
//        caster.activeSkillTag = ownSkill.displayName();
//        caster.activeSkillTagUntilMs = now + SKILL_TAG_DISPLAY_MS;
//        updateAgentName(s, caster, now);
//
//        s.prepareIndoorSingleSkill(target);
//
//        World w = s.world();
//        s.vfx().spawnSphereBurst(w, caster.pos, 1.35, 8, DragonConfig.primaryColor(caster.fixedElement), 1.0f, caster.fixedElement);
//        w.playSound(caster.pos, caster.fixedElement.sound, 0.85f, 1.25f);
//        ownSkill.executeIndoorSingle(s, caster.pos.clone(), caster.fixedElement, SINGLE_SKILL_SCALE);
//        return true;
//    }
//
//    private boolean isValidCombatTarget(DragonSession s, LivingEntity t) {
//        if (t == null || !t.isValid() || t.isDead()) return false;
//        if (!s.world().equals(t.getWorld())) return false;
//        if (t.getLocation().distanceSquared(s.owner().getLocation()) > MAX_TARGET_RANGE_SQ) return false;
//        return CombatManager.canTarget(s.owner(), t);
//    }
//
//    private LivingEntity findFallbackTarget(DragonSession s, List<LivingEntity> candidates,
//                                            int seedIndex, LivingEntity smart) {
//        if (!candidates.isEmpty()) {
//            int n = candidates.size();
//            int start = Math.max(0, seedIndex) % n;
//            for (int off = 0; off < n; off++) {
//                LivingEntity cand = candidates.get((start + off) % n);
//                if (isValidCombatTarget(s, cand)) return cand;
//            }
//        }
//        return isValidCombatTarget(s, smart) ? smart : null;
//    }
//
//    private boolean canCastSingleSkill(MiniAgent a) {
//        IDragonElementSkill sk = singleSkillMap.get(DragonConfig.resolveKind(a.fixedElement));
//        return sk != null && sk.supportsIndoorSingle();
//    }
//
//    private MiniAgent pickNextSkillCaster(List<MiniAgent> activeList, long now, Random rng) {
//        List<MiniAgent> pool = new ArrayList<>();
//        int eligibleCount = 0;
//
//        for (MiniAgent a : activeList) {
//            if (!canCastSingleSkill(a)) continue;
//            eligibleCount++;
//            if (!usedSkillIds.contains(a.phantom.getUniqueId()) && now >= a.personalSkillReadyAtMs) {
//                pool.add(a);
//            }
//        }
//        if (eligibleCount == 0) return null;
//
//        if (pool.isEmpty()) {
//            boolean allUsed = true;
//            for (MiniAgent a : activeList) {
//                if (canCastSingleSkill(a) && !usedSkillIds.contains(a.phantom.getUniqueId())) {
//                    allUsed = false;
//                    break;
//                }
//            }
//            if (!allUsed) return null;
//
//            // Cả bầy đều đã tới lượt -> mở vòng mới, tránh con vừa bắn lặp ngay đầu vòng sau
//            usedSkillIds.clear();
//            for (MiniAgent a : activeList) {
//                if (!canCastSingleSkill(a) || now < a.personalSkillReadyAtMs) continue;
//                if (eligibleCount == 1 || !a.phantom.getUniqueId().equals(lastSkillCasterId)) {
//                    pool.add(a);
//                }
//            }
//            if (pool.isEmpty()) {
//                for (MiniAgent a : activeList) {
//                    if (canCastSingleSkill(a) && now >= a.personalSkillReadyAtMs) {
//                        pool.add(a);
//                    }
//                }
//            }
//        }
//
//        if (pool.isEmpty()) return null;
//        return pool.get(rng.nextInt(pool.size()));
//    }
//
//    private void fireStaggeredVolley(DragonSession s, List<MiniAgent> activeList,
//                                     Map<UUID, LivingEntity> validById,
//                                     List<LivingEntity> liveStack,
//                                     LivingEntity fallbackSmart,
//                                     double perImp, double perPool,
//                                     boolean isSubBa, int staggerTicks) {
//        World w = s.world();
//        int count = activeList.size();
//        final List<LivingEntity> snapshotStack = new ArrayList<>(liveStack);
//
//        for (int i = 0; i < count; i++) {
//            final int idx = i;
//            final MiniAgent a = activeList.get(i);
//            final LivingEntity assigned = (a.assignedTargetId != null)
//                    ? validById.get(a.assignedTargetId)
//                    : findFallbackTarget(s, snapshotStack, idx, fallbackSmart);
//            final boolean playSfx = (i == 0);
//            final long delay = (long) i * staggerTicks;
//
//            Runnable shot = () -> {
//                if (s.isEnded() || !s.owner().isOnline() || s.getState() != DragonState.COMBAT_AIR) return;
//                if (!w.equals(s.world()) || !a.phantom.isValid() || a.phantom.isDead()) return;
//
//                LivingEntity t = isValidCombatTarget(s, assigned)
//                        ? assigned
//                        : findFallbackTarget(s, snapshotStack, idx, SummonPetManager.getSmartTarget(s.owner()));
//                if (t == null) return;
//
//                s.combat().fireBreathProjectile(s, a.pos.clone(),
//                        t.getLocation().add(0, 0.7, 0), perImp, perPool, a.fixedElement, isSubBa, playSfx);
//            };
//
//            if (delay == 0L) {
//                shot.run();
//            } else {
//                s.trackTask(new BukkitRunnable() {
//                    @Override public void run() { shot.run(); }
//                }.runTaskLater(s.plugin(), delay));
//            }
//        }
//    }
//
//    private static Location clampAnchorToOwner(Location ownerLoc, Location targetLoc, double maxDist) {
//        World w = ownerLoc.getWorld();
//        if (w == null || !w.equals(targetLoc.getWorld())) return ownerLoc.clone();
//        double dSq = targetLoc.distanceSquared(ownerLoc);
//        if (dSq <= maxDist * maxDist) return targetLoc.clone();
//        Vector dir = targetLoc.toVector().subtract(ownerLoc.toVector()).normalize();
//        return ownerLoc.clone().add(dir.multiply(maxDist));
//    }
//
//    private Location computeSectorGoal(Location anchor, int index, int count, int elapsed,
//                                       double phaseSeed, double phaseAngle,
//                                       double baseRadius, double evenY, double oddY,
//                                       boolean combatWave) {
//        double slice = (Math.PI * 2.0) / Math.max(1, count);
//        double angWobble = combatWave ? 0.22 : 0.12;
//        double radAmp = combatWave ? 0.65 : 0.32;
//        double yAmp = combatWave ? 0.55 : 0.25;
//        double angFreq = combatWave ? 0.07 : 0.04;
//        double radFreq = combatWave ? 0.09 : 0.05;
//        double yFreq = combatWave ? 0.10 : 0.065;
//
//        double ang = index * slice + phaseAngle + Math.sin(elapsed * angFreq + phaseSeed) * angWobble;
//        double r = baseRadius + Math.sin(elapsed * radFreq + phaseSeed * 1.7) * radAmp;
//        double yBase = (index % 2 == 0) ? evenY : oddY;
//        double y = yBase + Math.sin(elapsed * yFreq + phaseSeed * 1.3) * yAmp;
//        return anchor.clone().add(Math.cos(ang) * r, y, Math.sin(ang) * r);
//    }
//
//    private Location findSafeSlotAround(World w, Location ownerLoc, int idx, int total,
//                                        int elapsed, double phaseSeed, double radius, double evenY, double oddY) {
//        Location goal = computeSectorGoal(ownerLoc, idx, total, elapsed, phaseSeed, idlePhase, radius, evenY, oddY, false);
//        if (!isBlocked(w, goal)) return goal;
//        Location mid = ownerLoc.clone().add(0, 2.0, 0);
//        if (!isBlocked(w, mid)) return mid;
//        return ownerLoc.clone().add(0, 1.2, 0);
//    }
//
//    private static boolean isBlocked(World w, Location loc) {
//        return w.getBlockAt(loc).getType().isSolid();
//    }
//
//    public void cleanup() {
//        agents.clear();
//        elementBag.clear();
//        usedSkillIds.clear();
//        combatPhase = 0.0;
//        idlePhase = 0.0;
//        arrivalTicks = 0;
//        lastIndoorSubBaMs = 0L;
//        nextGlobalSkillAtMs = 0L;
//        lastSkillCasterId = null;
//    }
//
//    private void stepFreeFlight(DragonSession s, MiniAgent a, List<MiniAgent> all, Location goal,
//                                Location leashAnchor, Location ownerLoc, double baseMaxSpeed,
//                                Location lookAt, int slotIndex, int groupSize) {
//        World w = s.world();
//        if (a.pos.getWorld() == null || !a.pos.getWorld().equals(w)
//                || a.pos.distanceSquared(ownerLoc) > HARD_LEASH_OWNER_DIST_SQ) {
//            Location safe = findSafeSlotAround(w, ownerLoc, slotIndex, groupSize,
//                    s.getElapsedTicks(), a.phaseSeed, 3.0, 2.0, 2.8);
//            a.pos = safe;
//            a.vel.zero();
//            a.stuckTicks = 0;
//            a.phantom.teleport(safe);
//            return;
//        }
//
//        // Damped arrival steering: bám đích nhạy hơn và hãm tốc gọn khi gần tới
//        Vector toGoal = goal.toVector().subtract(a.pos.toVector());
//        double dist = toGoal.length();
//        double maxSpd = baseMaxSpeed * a.speedScale;
//        Vector desiredVel;
//        if (dist > 1e-4) {
//            double desiredSpd = maxSpd * Math.min(1.0, dist / 1.2);
//            desiredVel = toGoal.multiply(desiredSpd / dist);
//        } else {
//            desiredVel = new Vector();
//        }
//        Vector steer = desiredVel.subtract(a.vel).multiply(0.36);
//
//        // Tách nhẹ và kẹp trần lực đẩy để không tự hất nhau văng khỏi vòng
//        Vector sep = new Vector();
//        double sepSq = SEPARATION_RADIUS * SEPARATION_RADIUS;
//        for (MiniAgent other : all) {
//            if (other == a || other.pos.getWorld() == null || !other.pos.getWorld().equals(w)) continue;
//            Vector diff = a.pos.toVector().subtract(other.pos.toVector());
//            double dSq = diff.lengthSquared();
//            if (dSq > 1e-4 && dSq < sepSq) {
//                double d = Math.sqrt(dSq);
//                sep.add(diff.multiply(((SEPARATION_RADIUS - d) / (d * SEPARATION_RADIUS)) * SEPARATION_WEIGHT));
//            }
//        }
//        if (sep.lengthSquared() > MAX_SEPARATION_FORCE * MAX_SEPARATION_FORCE) {
//            sep.normalize().multiply(MAX_SEPARATION_FORCE);
//        }
//
//        a.vel.add(steer).add(sep);
//        if (a.vel.lengthSquared() > maxSpd * maxSpd) {
//            a.vel.normalize().multiply(maxSpd);
//        }
//
//        Location next = a.pos.clone().add(a.vel);
//
//        // Chặn findGroundY nhảy vọt lên nóc hang / tụt xuống hầm khi bay sát tường hoặc trần
//        double refY = Math.max(ownerLoc.getY(), leashAnchor.getY());
//        double probeY = Math.min(a.pos.getY() + 0.8, refY + 3.0);
//        double gY = s.flight().findGroundY(w, next.getX(), probeY, next.getZ());
//        if (gY > refY + 3.0 || gY < refY - 6.0) {
//            gY = refY;
//        }
//        double ceilY = s.flight().findCeilingY(w, next.getX(), gY, next.getZ(), 6.0) - 0.7;
//        if (ceilY < gY + 1.2) ceilY = gY + 2.0;
//        double minAllowedY = Math.max(gY + 1.0, refY - 1.5);
//        double maxAllowedY = Math.min(ceilY, refY + 5.0);
//        if (maxAllowedY < minAllowedY) maxAllowedY = minAllowedY + 0.5;
//        next.setY(Math.max(minAllowedY, Math.min(maxAllowedY, next.getY())));
//
//        if (isBlocked(w, next)) {
//            a.stuckTicks++;
//            Vector toOwner = ownerLoc.clone().add(0, 2.0, 0).toVector().subtract(a.pos.toVector());
//            if (a.stuckTicks >= STUCK_TELEPORT_TICKS || toOwner.lengthSquared() < 1e-4) {
//                Location safe = findSafeSlotAround(w, ownerLoc, slotIndex, groupSize,
//                        s.getElapsedTicks(), a.phaseSeed, 2.6, 2.0, 2.6);
//                a.pos = safe;
//                a.vel.zero();
//                a.stuckTicks = 0;
//                next = safe;
//            } else {
//                a.vel = toOwner.normalize().multiply(0.22);
//                Location retry = a.pos.clone().add(a.vel);
//                next = isBlocked(w, retry) ? a.pos.clone() : retry;
//            }
//        } else {
//            a.stuckTicks = 0;
//        }
//
//        a.pos = next;
//        Vector faceDir = (a.vel.lengthSquared() > 1e-4)
//                ? a.vel.clone()
//                : ((lookAt != null && lookAt.getWorld() != null && lookAt.getWorld().equals(w))
//                ? lookAt.toVector().subtract(a.pos.toVector())
//                : new Vector(0, 0, 1));
//        if (faceDir.lengthSquared() < 1e-6) faceDir = new Vector(0, 0, 1);
//
//        float[] targetYp = mobYawPitch(faceDir);
//        targetYp[1] = Math.max(-28.0f, Math.min(28.0f, targetYp[1]));
//        if (!a.hasRot) {
//            a.lastYaw = targetYp[0];
//            a.lastPitch = targetYp[1];
//            a.hasRot = true;
//        } else {
//            float dy = wrapAngleDeg(targetYp[0] - a.lastYaw);
//            a.lastYaw += dy * 0.35f;
//            a.lastPitch += (targetYp[1] - a.lastPitch) * 0.25f;
//        }
//
//        Location tpLoc = a.pos.clone();
//        tpLoc.setYaw(a.lastYaw);
//        tpLoc.setPitch(a.lastPitch);
//        a.phantom.teleport(tpLoc);
//
//        if (s.getElapsedTicks() % TRAIL_INTERVAL_TICKS == slotIndex % TRAIL_INTERVAL_TICKS) {
//            s.vfx().spawnDust(w, a.pos, DragonConfig.primaryColor(a.fixedElement), 0.58f, 1, 0.05, 0.05, 0.05);
//        }
//    }
//
//    private static float[] mobYawPitch(Vector dir) {
//        double x = dir.getX(), y = dir.getY(), z = dir.getZ();
//        double horiz = Math.sqrt(x * x + z * z);
//        float yaw = (float) Math.toDegrees(Math.atan2(-x, z));
//        float pitch = (float) -Math.toDegrees(Math.atan2(y, Math.max(1e-6, horiz)));
//        return new float[]{yaw, pitch};
//    }
//
//    private static float wrapAngleDeg(float deg) {
//        while (deg > 180.0f) deg -= 360.0f;
//        while (deg < -180.0f) deg += 360.0f;
//        return deg;
//    }
}