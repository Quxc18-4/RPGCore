package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.elements.DragonElementSkillRegistry;
import vn.minecraft.rPGCore.skills.summoner.dragon.elements.IDragonElementSkill;
import vn.minecraft.rPGCore.skills.summoner.dragon.nms.PuppetEnderDragon;
import vn.minecraft.rPGCore.skills.summoner.dragon.vfx.DragonVfxRenderer;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;
import java.util.function.Consumer;

public class DragonSession implements DragonContext {

    private static final double DEFAULT_VIRTUAL_MAX_HP = 100_000.0;

    private final JavaPlugin plugin;
    private final ElementalDragonProfile profile;
    private final Runnable onSessionClosed;
    private final Consumer<Player> onApplyRealCooldown;
    private final Map<UUID, DragonSession> activeSessions;
    private final Map<UUID, DragonSession> lockIdMap;

    private final Player owner;
    private final RPGPlayer rpgOwner;
    private final int level;
    private final boolean indoorMode;
    private int maxTicks;
    private int miniCount;
    private double indoorSwarmMult;
    private double indoorSpentManaAccumulator = 0.0;
    private final double lockManaAmount, totalAvailableAtCast, excessManaAtCast;

    private final int baCdTicks;
    private final double baImpactMult, baPoolMult, bombMult, diveMult;
    private double detonateDiveMult;

    private final Random rng = new Random();
    private final DragonFlightController flight = new DragonFlightController();
    private final DragonVfxRenderer vfx;
    private final DragonCombatService combat;
    private final DragonMountController mount;
    private final DragonFinisherController finisher = new DragonFinisherController();
    private final DragonIndoorSwarmController indoor = new DragonIndoorSwarmController();

    private DragonElement currentElement, shiftOldElem;
    private UUID lockEntityId;
    private PuppetEnderDragon mainDragon;
    private final List<PuppetEnderDragon> miniDragons = new ArrayList<>();
    private final List<Phantom> miniPhantoms = new ArrayList<>();
    private final List<BukkitTask> subTasks = new ArrayList<>();
    private final List<Entity> tempEntities = new ArrayList<>();
    private BukkitTask controllerTask;

    private DragonState state = DragonState.SUMMON_ARRIVAL;
    private int elapsedTicks = 0, elementTimer = 0, baTimer = 0, baShotCounter = 0;
    private int subBaUsedInRotation = 0, specialUsedInRotation = 0;
    private long lastSubSkillAt, lastSubBaAt;

    private Location currPos, orbitCenter, arrivalP0, arrivalP1, arrivalP2, sbaBasePos, shiftBaseLoc, rejoinStartPos;
    private Vector currFwd = new Vector(0, 0, 1);
    private double orbitAngle = 0.0;
    private int arrivalTicks = 0, sbaTicks = 0, shiftTicks = 0, rejoinTicks = 0;
    private boolean shiftTriggersSkill = false;
    private List<LivingEntity> sbaTargets = new ArrayList<>();

    private IDragonElementSkill activeSkill = DragonElementSkillRegistry.get(ElemKind.FIRE);
    private Location skillStartPos, skillStagingPos, skillTargetCenter, skillDashEndPos;
    private Vector skillDir = new Vector(0, 0, 1);
    private int skillApproachTicks = 0, skillWindupTicks = 0, skillExecTicks = 0;
    private Map<UUID, Integer> skillHitCounter = new HashMap<>();
    private boolean ended = false;

    public DragonSession(JavaPlugin plugin, ElementalDragonProfile profile,
                         Map<UUID, DragonSession> activeSessions, Map<UUID, DragonSession> lockIdMap,
                         Player owner, RPGPlayer rpgOwner, int level, boolean openSky, int durationSec,
                         int miniCount, double lockManaAmount, double totalAvailable, double excessMana,
                         DragonElement startElem, Consumer<Player> onApplyRealCooldown,
                         Runnable onSessionClosed) {
        this.plugin = plugin;
        this.profile = profile;
        this.activeSessions = activeSessions;
        this.lockIdMap = lockIdMap;
        this.owner = owner;
        this.rpgOwner = rpgOwner;
        this.level = level;
        this.indoorMode = !openSky;
        this.maxTicks = durationSec * 20;
        this.miniCount = miniCount;
        this.lockManaAmount = lockManaAmount;
        this.totalAvailableAtCast = totalAvailable;
        this.excessManaAtCast = excessMana;
        this.currentElement = startElem;
        this.onApplyRealCooldown = onApplyRealCooldown;
        this.onSessionClosed = onSessionClosed;

        this.vfx = new DragonVfxRenderer(plugin, profile, rng);
        this.combat = new DragonCombatService(plugin, profile, vfx, rng);
        this.mount = new DragonMountController(plugin, owner);

        recomputeIndoorSwarmMult(miniCount);
        this.baCdTicks = profile.getBaCooldownTicks(level);
        this.baImpactMult = profile.getBaImpactMult(level);
        this.baPoolMult = profile.getBaPoolTickMult(level);
        this.bombMult = profile.getBombMult(level);
        this.diveMult = profile.getDiveMult(level);
        this.detonateDiveMult = this.diveMult;

        long now = System.currentTimeMillis();
        this.lastSubSkillAt = now - DragonConfig.SUB_SKILL_CD_MS + 2_500L;
        this.lastSubBaAt = now - DragonConfig.SUB_BA_CD_MS + 4_500L;
    }

    private void recomputeIndoorSwarmMult(int count) {
        int extraMini = Math.max(0, count - DragonConfig.getBaseMiniCount(level));
        this.indoorSwarmMult = 1.0 + Math.min(0.60, extraMini * 0.12);
    }

    public boolean start(SummonerClass sClass) {
        World w = owner.getWorld();
        Location base = owner.getLocation();
        orbitCenter = base.clone();
        Vector lookFlat = base.getDirection().setY(0);
        if (lookFlat.lengthSquared() < 1e-4) lookFlat = new Vector(0, 0, 1);
        lookFlat.normalize();
        Vector right = lookFlat.clone().crossProduct(new Vector(0, 1, 0)).normalize();

        if (!indoorMode) {
            double endY = Math.min(w.getMaxHeight() - 12.0, base.getY() + DragonConfig.CRUISE_HEIGHT);
            double startY = Math.min(w.getMaxHeight() - 5.0, base.getY() + 34.0);
            arrivalP0 = base.clone().subtract(lookFlat.clone().multiply(28.0)).add(right.clone().multiply(18.0));
            arrivalP0.setY(startY);
            arrivalP1 = base.clone().add(lookFlat.clone().multiply(10.0)).add(right.clone().multiply(14.0));
            arrivalP1.setY((startY + endY) * 0.5 + 3.0);
            arrivalP2 = base.clone().add(lookFlat.clone().multiply(DragonConfig.ORBIT_RADIUS));
            arrivalP2.setY(endY);

            currPos = arrivalP0.clone();
            currFwd = flight.bezierTangent(arrivalP0, arrivalP1, arrivalP2, 0.02);
            flight.initAngles(currFwd);

            Location sp = currPos.clone();
            float[] yp = flight.rawDragonYawPitch(currFwd);
            sp.setYaw(yp[0]); sp.setPitch(yp[1]);

            mainDragon = PuppetEnderDragon.spawn(plugin, sp, owner.getUniqueId().toString(), 1.0);
            if (mainDragon == null) return false;
            mainDragon.initVirtualHealth(DEFAULT_VIRTUAL_MAX_HP);
            mount.spawnSeat(sp);
            lockEntityId = mainDragon.getBukkitDragon().getUniqueId();
            updateDragonName();

            w.playSound(base, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.4f, 0.72f);
            w.playSound(base, Sound.BLOCK_END_PORTAL_SPAWN, 1.2f, 1.3f);
            vfx.spawnSphereBurst(w, arrivalP0, 4.5, 28, DragonConfig.primaryColor(currentElement), 2.2f, currentElement);
            owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §eThượng Cổ Long Vương §fđã giáng lâm! §8| §fHệ: " + currentElement.getBadge()
                    + " §7(" + (maxTicks / 20) + "s • Khóa §b" + (int) lockManaAmount + " Mana§7)");
        } else {
            Location rift = base.clone().add(0, 2.6, 0);
            for (int i = 0; i < miniCount; i++) {
                Phantom m = spawnMiniPhantom(rift.clone());
                if (m != null) miniPhantoms.add(m);
            }
            if (miniPhantoms.isEmpty()) return false;
            miniCount = miniPhantoms.size();
            recomputeIndoorSwarmMult(miniCount);
            lockEntityId = miniPhantoms.get(0).getUniqueId();
            w.playSound(base, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.3f, 1.45f);
            vfx.spawnSphereBurst(w, rift, 2.5, 20, DragonConfig.primaryColor(currentElement), 1.6f, currentElement);
            owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §e" + miniPhantoms.size() + " Ấu Long Lục Nguyên §fđã xuất trận! §8| §fHệ: §eCố định ngẫu nhiên từng con"
                    + " §7(" + (maxTicks / 20) + "s • Khóa §b" + (int) lockManaAmount + " Mana§7)");
        }

        lockIdMap.put(lockEntityId, this);
        sClass.registerPet(lockEntityId, lockManaAmount, rpgOwner, "Thượng Cổ Long Vương");
        rpgOwner.updateMoveSpeed();
        controllerTask = new BukkitRunnable() { @Override public void run() { tick(); } }.runTaskTimer(plugin, 1L, 1L);
        return true;
    }

    /**
     * Hook mở rộng nếu trong lúc bầy rồng con đang hoạt động có tiêu thêm Mana:
     * cứ đủ 300 Mana -> +1 rồng con & +5s cho toàn bộ bầy; đủ 10 con thì dừng hẳn.
     */
    public boolean tryConsumeExtraIndoorMana(double manaSpent) {
        if (!indoorMode || ended || manaSpent <= 0.0) return false;
        if (miniPhantoms.size() >= DragonConfig.MAX_MINI_DRAGONS) {
            indoorSpentManaAccumulator = 0.0;
            return false;
        }
        indoorSpentManaAccumulator += manaSpent;
        boolean spawnedAny = false;
        Location spawnLoc = owner.getLocation().clone().add(0, 2.4, 0);

        while (indoorSpentManaAccumulator >= DragonConfig.INDOOR_BONUS_MANA_STEP) {
            if (miniPhantoms.size() >= DragonConfig.MAX_MINI_DRAGONS) {
                indoorSpentManaAccumulator = 0.0;
                break;
            }
            Phantom extra = spawnMiniPhantom(spawnLoc.clone());
            if (extra == null) break;

            indoorSpentManaAccumulator -= DragonConfig.INDOOR_BONUS_MANA_STEP;
            miniPhantoms.add(extra);
            miniCount = miniPhantoms.size();
            recomputeIndoorSwarmMult(miniCount);
            maxTicks += DragonConfig.INDOOR_BONUS_DURATION_SECONDS * 20;
            spawnedAny = true;

            owner.sendMessage("§6§l[Ấu Long Lục Nguyên] §e+1 Rồng Con §7(" + miniCount + "/" + DragonConfig.MAX_MINI_DRAGONS
                    + ") & §a+" + DragonConfig.INDOOR_BONUS_DURATION_SECONDS + "s §7cho toàn bầy!");
        }
        return spawnedAny;
    }

    private void tick() {
        // Chủ chết hoặc thoát game -> bắt buộc tính hồi chiêu 220/210/190s
        if (ended || !owner.isOnline() || owner.isDead()) { cleanup(true, true); return; }

        boolean badWorld = indoorMode
                ? (miniPhantoms.isEmpty() || !miniPhantoms.get(0).isValid() || !miniPhantoms.get(0).getWorld().equals(owner.getWorld()))
                : (mainDragon == null || !mainDragon.getBukkitDragon().isValid() || !mainDragon.getBukkitDragon().getWorld().equals(owner.getWorld()));
        if (badWorld) { cleanup(true, true); return; }

        if (elapsedTicks % 20 == 0) {
            subTasks.removeIf(BukkitTask::isCancelled);
            tempEntities.removeIf(e -> !e.isValid());
            updateDragonName();
        }
        elapsedTicks++;

        if (state != DragonState.ASCEND_BURST_WARNING && (maxTicks - elapsedTicks) <= DragonConfig.ASCEND_WARNING_TICKS) {
            enterAscendBurstWarning(false);
        }
        if (state == DragonState.ASCEND_BURST_WARNING) {
            if (finisher.tick(this, profile, mount, detonateDiveMult)) cleanup(true, true);
            return;
        }

        if (state == DragonState.COMBAT_AIR) {
            baTimer++;
        }

        // Rotation ngoài trời: đếm đủ 30s xuyên suốt giao chiến -> đợi về COMBAT_AIR mới chuyển hệ 5s
        if (!indoorMode && isActiveCombatState(state)) {
            elementTimer++;
            if (elementTimer >= DragonConfig.ROTATION_ACTIVE_TICKS && state == DragonState.COMBAT_AIR) {
                startElementShift(false);
            }
        }

        if (indoorMode) indoor.tick(this, activeSkill);
        else tickMainDragon();
    }

    private boolean isActiveCombatState(DragonState s) {
        return s == DragonState.COMBAT_AIR
                || s == DragonState.SPECIAL_BA
                || s == DragonState.SKILL_APPROACH
                || s == DragonState.SKILL_WINDUP_TURN
                || s == DragonState.SKILL_EXECUTE
                || s == DragonState.REJOIN_ORBIT;
    }

    private void tickMainDragon() {
        World w = world();
        switch (state) {
            case SUMMON_ARRIVAL -> {
                arrivalTicks++;
                double easeT = 1.0 - Math.pow(1.0 - Math.min(1.0, arrivalTicks / (double) DragonConfig.ARRIVAL_TICKS_OUTDOOR), 2.2);
                Location pos = flight.bezierPoint(arrivalP0, arrivalP1, arrivalP2, easeT);
                currFwd = flight.slerpDirection(currFwd, flight.bezierTangent(arrivalP0, arrivalP1, arrivalP2, easeT), Math.toRadians(14.0));
                moveMainSmooth(pos, currFwd, 0.34f);
                mount.syncUnridden(pos);
                updateTrails(pos, currFwd, true);
                if (arrivalTicks >= DragonConfig.ARRIVAL_TICKS_OUTDOOR) {
                    enterCombatAirAfterArrival();
                    vfx.spawnSphereBurst(w, pos, 5.2, 26, DragonConfig.primaryColor(currentElement), 2.0f, currentElement);
                    w.playSound(pos, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.8f, 0.9f);
                }
            }
            case COMBAT_AIR -> {
                LivingEntity smart = SummonPetManager.getSmartTarget(owner);
                // Ưu tiên 1: Special (14s/lần, max 2 lần / rotation 30s) — không tự chuyển hệ
                if (smart != null && tryTriggerSubSkill(smart, 36.0)) return;
                // Ưu tiên 2: SubBA (8s/lần, max 2 lần / rotation 30s)
                if (smart != null && tryTriggerSpecialBA(smart)) return;

                Location anchor = (smart != null && smart.getWorld().equals(w)) ? smart.getLocation() : owner.getLocation();
                orbitCenter = flight.lerpLocation(orbitCenter, anchor, 0.06);
                orbitAngle += 0.036;
                Location nextPos = flight.computeOrbitPoint(w, orbitCenter, orbitAngle);
                Vector tangent = new Vector(-Math.sin(orbitAngle) * DragonConfig.ORBIT_RADIUS, Math.cos(orbitAngle * 2.0) * 2.2 * 0.036, Math.cos(orbitAngle) * DragonConfig.ORBIT_RADIUS).normalize();
                currFwd = tangent;
                moveMainSmooth(nextPos, tangent, 0.25f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, false);

                // Đánh thường (BA): 60/56/52 ticks (3.0s / 2.8s / 2.6s) -> ~7–9 phát / 30s
                if (isBaReady() && smart != null && smart.isValid() && CombatManager.canTarget(owner, smart)) {
                    consumeBaShot(DragonConfig.resolveKind(currentElement) == ElemKind.WIND ? 8 : 0);
                    combat.fireBreathProjectile(this, currPos.clone().add(0, -1.0, 0), smart.getLocation().add(0, 0.85, 0),
                            baImpactMult, baPoolMult, currentElement, false, true);
                }
            }
            case SPECIAL_BA -> {
                sbaTicks++;
                boolean done = combat.tickSpecialBA(this, sbaBasePos, sbaTargets, sbaTicks, baImpactMult, baPoolMult);
                mount.syncUnridden(currPos);
                if (done) finishSkill();
            }
            case ELEMENT_SHIFT -> {
                shiftTicks++;
                double half = DragonConfig.SHIFT_BURST_TICK;
                double climb = shiftTicks <= DragonConfig.SHIFT_BURST_TICK ? shiftTicks / half
                        : 1.0 - (shiftTicks - DragonConfig.SHIFT_BURST_TICK) / (double) Math.max(1, DragonConfig.SHIFT_ANIM_TICKS - DragonConfig.SHIFT_BURST_TICK);
                Location hover = shiftBaseLoc.clone().add(0, flight.easeInOutQuad(climb) * 3.8, 0);
                moveMainWithPitch(hover, currFwd, (float) (20.0 * climb), 0.3f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, true);
                if (shiftTicks == DragonConfig.SHIFT_BURST_TICK) rotateElementBurst(currPos, 5.8);
                if (shiftTicks >= DragonConfig.SHIFT_ANIM_TICKS) afterElementShift();
            }
            case SKILL_APPROACH -> {
                skillApproachTicks++;
                double t = flight.easeInOutQuad(Math.min(1.0, skillApproachTicks / (double) DragonConfig.SKILL_APPROACH_TICKS));
                Location mid = flight.lerpLocation(skillStartPos, skillStagingPos, 0.5).add(0, 3.0, 0);
                Location pos = flight.bezierPoint(skillStartPos, mid, skillStagingPos, t);
                currFwd = flight.slerpDirection(currFwd, flight.bezierTangent(skillStartPos, mid, skillStagingPos, t), Math.toRadians(14.0));
                moveMainSmooth(pos, currFwd, 0.30f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, true);
                if (skillApproachTicks >= DragonConfig.SKILL_APPROACH_TICKS) {
                    state = DragonState.SKILL_WINDUP_TURN;
                    skillWindupTicks = 0;
                    w.playSound(skillTargetCenter, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.4f, 1.1f);
                }
            }
            case SKILL_WINDUP_TURN -> {
                skillWindupTicks++;
                double p = skillWindupTicks / (double) DragonConfig.SKILL_WINDUP_TICKS;
                currFwd = flight.slerpDirection(currFwd, activeSkill.windupFaceDirection(this), Math.toRadians(22.0));
                moveMainSmooth(skillStagingPos.clone().add(0, Math.sin(p * Math.PI) * 1.1, 0), currFwd, 0.38f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, true);
                if (skillWindupTicks % 2 == 0) vfx.spawnTelegraphSpiral(w, skillTargetCenter, activeSkill.telegraphRadius(), currentElement, skillWindupTicks);
                if (skillWindupTicks >= DragonConfig.SKILL_WINDUP_TICKS) enterSkillExecute();
            }
            case SKILL_EXECUTE -> {
                skillExecTicks++;
                activeSkill.tickOutdoor(this, skillExecTicks);
                mount.syncUnridden(currPos);
            }
            case REJOIN_ORBIT -> {
                rejoinTicks++;
                orbitAngle += 0.025;
                double t = flight.easeInOutQuad(Math.min(1.0, rejoinTicks / (double) DragonConfig.REJOIN_ORBIT_TICKS));
                Location goal = flight.computeOrbitPoint(w, orbitCenter, orbitAngle);
                Location pos = flight.lerpLocation(rejoinStartPos, goal, t);
                Vector blend = goal.toVector().subtract(rejoinStartPos.toVector()).normalize().multiply(1.0 - t)
                        .add(new Vector(-Math.sin(orbitAngle), 0, Math.cos(orbitAngle)).multiply(t));
                if (blend.lengthSquared() > 1e-4) currFwd = flight.slerpDirection(currFwd, blend, Math.toRadians(16.0));
                moveMainSmooth(pos, currFwd, 0.28f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, false);
                if (rejoinTicks >= DragonConfig.REJOIN_ORBIT_TICKS) setCombatAirImmediate();
            }
            case MOUNTED -> {
                if (mainDragon != null) {
                    mount.syncMountHealthBar(mainDragon.getVirtualHp(), mainDragon.getVirtualMaxHp());
                }
                if (mount.tickMounted(this)) onOwnerDismounted();
            }
            case LANDED_HOLD -> {
                Vector back = owner.getLocation().getDirection().setY(0);
                if (back.lengthSquared() < 1e-4) back = new Vector(0, 0, 1);
                Location desired = owner.getLocation().clone().add(back.normalize().multiply(-4.2));
                desired.setY(flight.findGroundY(w, desired.getX(), owner.getLocation().getY() + 2.0, desired.getZ()) + 2.1 + Math.sin(elapsedTicks * 0.1) * 0.25);
                Location next = desired.distance(currPos) > 0.35 ? flight.lerpLocation(currPos, desired, 0.18) : desired;
                Vector face = owner.getLocation().toVector().subtract(next.toVector()).setY(0);
                if (face.lengthSquared() > 1e-4) currFwd = flight.slerpDirection(currFwd, face, Math.toRadians(10.0));
                moveMainSmooth(next, currFwd, 0.25f);
                mount.syncUnridden(currPos);
                if (elapsedTicks % 3 == 0) updateTrails(currPos, currFwd, false);
            }
            default -> {}
        }
    }

    private boolean tryTriggerSpecialBA(LivingEntity smart) {
        if (indoorMode || subBaUsedInRotation >= DragonConfig.MAX_SUB_BA_PER_ROTATION) return false;
        long now = System.currentTimeMillis();
        if (now - lastSubBaAt < DragonConfig.SUB_BA_CD_MS) return false;
        if (!smart.isValid() || smart.isDead() || !smart.getWorld().equals(world())
                || !CombatManager.canTarget(owner, smart)) return false;

        List<LivingEntity> stack = combat.getStackedTargets(owner, DragonConfig.MAX_SBA_TARGETS);
        if (stack.isEmpty()) return false;

        lastSubBaAt = now;
        subBaUsedInRotation++;
        state = DragonState.SPECIAL_BA;
        sbaTicks = 0;
        sbaBasePos = currPos.clone();
        sbaTargets = stack;
        world().playSound(currPos, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.8f, 1.35f);
        updateDragonName();
        return true;
    }

    boolean tryTriggerSubSkill(LivingEntity smart, double maxDist) {
        if (!indoorMode && specialUsedInRotation >= DragonConfig.MAX_SPECIAL_PER_ROTATION) return false;
        if (!smart.isValid() || smart.isDead() || !smart.getWorld().equals(world())) return false;
        if (smart.getLocation().distance(owner.getLocation()) > maxDist) return false;
        if (!CombatManager.canTarget(owner, smart)) return false;

        long now = System.currentTimeMillis();
        if (now - lastSubSkillAt < DragonConfig.SUB_SKILL_CD_MS) return false;

        lastSubSkillAt = now;
        if (!indoorMode) specialUsedInRotation++;
        // Tách khỏi đổi hệ: chạy chiêu Special ngay trong hệ hiện tại
        beginElementSkill(smart);
        return true;
    }

    private void startElementShift(boolean triggerSkill) {
        state = DragonState.ELEMENT_SHIFT;
        shiftTicks = 0; shiftTriggersSkill = triggerSkill; shiftOldElem = currentElement; elementTimer = 0;
        shiftBaseLoc = (!indoorMode && currPos != null) ? currPos.clone() : owner.getLocation().clone().add(0, 2.8, 0);
        world().playSound(shiftBaseLoc, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.3f, 0.85f);
        updateDragonName();
    }

    void rotateElementBurst(Location center, double radius) {
        currentElement = currentElement.next();
        vfx.spawnSphereBurst(world(), center, radius, indoorMode ? 24 : 38, DragonConfig.primaryColor(currentElement), indoorMode ? 1.8f : 2.5f, currentElement);
        if (!indoorMode) {
            world().spawnParticle(Particle.FIREWORK, center, 24, 1.8, 1.3, 1.8, 0.22);
            world().playSound(center, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.6f, 0.85f);
        }
        world().playSound(center, currentElement.sound, indoorMode ? 1.0f : 1.4f, 1.25f);
        updateDragonName();
        owner.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText("§d[Long Vương] §7Chuyển nguyên tố: " + currentElement.getBadge()));
    }

    void afterElementShift() {
        // Reset bộ đếm cho rotation 30s mới
        elementTimer = 0;
        subBaUsedInRotation = 0;
        specialUsedInRotation = 0;
        long now = System.currentTimeMillis();
        lastSubSkillAt = now - DragonConfig.SUB_SKILL_CD_MS + 2_000L;
        lastSubBaAt = now - DragonConfig.SUB_BA_CD_MS + 4_500L;

        LivingEntity t = shiftTriggersSkill ? SummonPetManager.getSmartTarget(owner) : null;
        if (t != null && t.isValid() && t.getWorld().equals(world()) && CombatManager.canTarget(owner, t)) beginElementSkill(t);
        else finishSkill();
    }

    private void beginElementSkill(LivingEntity target) {
        World w = world();
        activeSkill = DragonElementSkillRegistry.get(DragonConfig.resolveKind(currentElement));
        skillTargetCenter = target.getLocation().clone();
        skillTargetCenter.setY(flight.findGroundY(w, skillTargetCenter.getX(), skillTargetCenter.getY() + 2.0, skillTargetCenter.getZ()));

        Vector dir = skillTargetCenter.toVector().subtract(owner.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 1e-4) dir = currFwd.clone().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        skillDir = dir.normalize();
        Vector side = skillDir.clone().crossProduct(new Vector(0, 1, 0)).normalize();

        skillStartPos = currPos != null ? currPos.clone() : owner.getLocation().clone().add(0, DragonConfig.CRUISE_HEIGHT, 0);
        double maxY = w.getMaxHeight() - 6.0;

        if (indoorMode) {
            double h = Math.min(flight.findCeilingY(w, skillTargetCenter.getX(), skillTargetCenter.getY(), skillTargetCenter.getZ(), 6.5) - 0.8, skillTargetCenter.getY() + 3.8);
            skillStagingPos = new Location(w, skillTargetCenter.getX(), h, skillTargetCenter.getZ());
            skillDashEndPos = skillTargetCenter.clone().add(skillDir.clone().multiply(8.0));
            skillDashEndPos.setY(h);
        } else {
            skillStagingPos = activeSkill.computeStagingPos(this, skillTargetCenter, skillDir, side, maxY);
            skillDashEndPos = skillTargetCenter.clone().add(skillDir.clone().multiply(13.0));
            skillDashEndPos.setY(Math.min(maxY, skillTargetCenter.getY() + 10.5));
        }
        skillApproachTicks = 0; skillWindupTicks = 0; skillExecTicks = 0; skillHitCounter = new HashMap<>();
        state = DragonState.SKILL_APPROACH;
        updateDragonName();
        String label = indoorMode ? "Bầy Ấu Long đồng kích!" : activeSkill.displayName() + "!";
        owner.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                TextComponent.fromLegacyText((indoorMode ? "§e[Ấu Long] " : currentElement.getBadge() + " ") + "§f§l" + label));
    }

    public void enterAscendBurstWarning() {
        enterAscendBurstWarning(false);
    }

    public void enterAscendBurstWarning(boolean manualRecast) {
        if (state == DragonState.ASCEND_BURST_WARNING || ended) return;
        if (manualRecast && state == DragonState.SUMMON_ARRIVAL) {
            owner.sendMessage("§6§l[Long Vương] §7Chờ Long Vương giáng lâm xong mới có thể kích nổ sớm!");
            return;
        }
        int remainingTicks = Math.max(0, maxTicks - elapsedTicks);
        double remainingSec = remainingTicks / 20.0;
        // Hết giờ tự nhiên (<= 3s) -> bonus 0%; tái cast sớm -> +2.5% mỗi 1s dư (chưa đặt trần)
        double earlyBonus = (remainingTicks <= DragonConfig.ASCEND_WARNING_TICKS) ? 0.0 : (remainingSec * 0.025);
        this.detonateDiveMult = this.diveMult * (1.0 + earlyBonus);

        if (earlyBonus > 0.0 && owner.isOnline()) {
            owner.sendMessage("§6§l[Long Vương] §cKích nổ sớm! §7Còn §e" + String.format("%.1f", remainingSec)
                    + "s §7→ Tăng §c+" + Math.round(earlyBonus * 100.0) + "% §7ST Thiên Giáng!");
        }

        if (state == DragonState.MOUNTED) mount.ejectOwnerSafely(100, 6_000L);
        state = DragonState.ASCEND_BURST_WARNING;
        cancelCurrentAttacks();
        finisher.begin(this);
        updateDragonName();
    }

    public void toggleRecallHold() {
        if (state == DragonState.ASCEND_BURST_WARNING) { owner.sendMessage("§4§l[Thượng Cổ Long Vương] §cĐang tụ lực Thiên Giáng, không thể thu hồi!"); return; }
        if (state == DragonState.SUMMON_ARRIVAL) { owner.sendMessage("§6§l[Long Vương] §7Chờ Long Vương giáng lâm xong nhé!"); return; }
        if (state == DragonState.MOUNTED) { owner.sendMessage("§6§l[Long Vương] §7Hãy bấm §eShift §7rời lưng rồng trước!"); return; }
        if (state != DragonState.LANDED_HOLD) {
            state = DragonState.LANDED_HOLD;
            cancelCurrentAttacks();
            owner.sendMessage(indoorMode ? "§6§l[Tiểu Long Vương] §fĐã ngừng công kích và tụ về bên chủ. §7(Shift + Chuột phải để tái chiến)"
                    : "§6§l[Long Vương] §fĐã hạ cánh gần bạn! §7(Chuột phải để cưỡi | Shift + Chuột phải để bay lên)");
            owner.playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.2f);
        } else {
            finishSkill();
            baTimer = baCdTicks / 2;
            owner.sendMessage("§6§l[Long Vương] §fĐã trở lại trạng thái chiến đấu!");
            owner.playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.3f);
        }
        updateDragonName();
    }

    public void mountOwner() {
        if (indoorMode || state != DragonState.LANDED_HOLD) return;
        cancelCurrentAttacks();
        state = DragonState.MOUNTED;
        if (mainDragon != null) {
            mount.syncMountHealthBar(mainDragon.getVirtualHp(), mainDragon.getVirtualMaxHp());
        }
        mount.beginMount(this, currPos);
        updateDragonName();
    }

    public void onOwnerDismounted() {
        if (ended) return;
        mount.ejectOwnerSafely(80, 5_000L);
        if (state == DragonState.MOUNTED) {
            finishSkill();
            baTimer = baCdTicks / 2;
            owner.sendMessage("§6§l[Long Vương] §7Đã rời lưng rồng — Long Vương tiếp tục chiến đấu!");
        }
    }

    public boolean canMountNow() {
        return !indoorMode && state == DragonState.LANDED_HOLD
                && mainDragon != null && mainDragon.getBukkitDragon().isValid()
                && owner.getWorld().equals(mainDragon.getBukkitDragon().getWorld())
                && owner.getLocation().distance(mainDragon.getBukkitDragon().getLocation()) <= DragonConfig.MOUNT_RANGE;
    }

    public void cleanup(boolean startRealCooldown, boolean releaseLock) {
        if (ended) return;
        ended = true;
        if (controllerTask != null) controllerTask.cancel();
        subTasks.forEach(BukkitTask::cancel);
        subTasks.clear();
        tempEntities.forEach(e -> { if (e.isValid()) e.remove(); });
        tempEntities.clear();
        vfx.clearTrails();

        indoor.cleanup(owner);
        mount.removeSeat();
        if (mainDragon != null && mainDragon.getBukkitDragon().isValid()) mainDragon.getBukkitDragon().remove();
        miniDragons.forEach(m -> { if (m.getBukkitDragon().isValid()) m.getBukkitDragon().remove(); });
        miniDragons.clear();
        miniPhantoms.forEach(p -> { if (p.isValid()) p.remove(); });
        miniPhantoms.clear();

        ElementalDragonProfile.clearOwnerShield(owner);
        ElementalDragonProfile.cleanupPlayerCache(owner.getUniqueId());
        activeSessions.remove(owner.getUniqueId());
        if (lockEntityId != null) lockIdMap.remove(lockEntityId);

        double refund = switch (DragonConfig.REFUND_MODE) {
            case ZERO -> 0.0;
            case EXCESS_MANA -> excessManaAtCast;
            case FULL_PRE_CAST -> totalAvailableAtCast;
        };
        if (releaseLock && lockEntityId != null && rpgOwner.getCurrentClass() instanceof SummonerClass sClass) {
            sClass.unregisterDragonLock(lockEntityId, rpgOwner, refund);
        }
        if (owner.isOnline()) {
            rpgOwner.updateMoveSpeed();
        }
        if (startRealCooldown) {
            // Chạy cả khi owner vừa offline / tử vong để ghi vào PERSISTENT_COOLDOWNS
            onApplyRealCooldown.accept(owner);
        } else {
            owner.removeMetadata("CD_" + DragonConfig.SKILL_ID, plugin);
        }
        if (onSessionClosed != null) onSessionClosed.run();
    }

    private void cancelCurrentAttacks() { sbaTargets.clear(); skillHitCounter.clear(); baTimer = 0; skillApproachTicks = 0; skillWindupTicks = 0; skillExecTicks = 0; }
    private void updateDragonName() {
        if (indoorMode || mainDragon == null || !mainDragon.getBukkitDragon().isValid()) return;
        int sec = Math.max(0, (maxTicks - elapsedTicks) / 20);
        String tag = switch (state) {
            case SUMMON_ARRIVAL -> "§e[Giáng lâm]";
            case COMBAT_AIR, REJOIN_ORBIT -> "§e(" + sec + "s)";
            case SPECIAL_BA -> "§6[Liên Xạ!]";
            case ELEMENT_SHIFT -> "§b[Chuyển hệ...]";
            case SKILL_APPROACH, SKILL_WINDUP_TURN, SKILL_EXECUTE -> "§c[" + activeSkill.displayName() + "]";
            case LANDED_HOLD -> "§a[Chuột phải cưỡi] §e(" + sec + "s)";
            case MOUNTED -> "§b[Đang cưỡi] §e(" + sec + "s)";
            case ASCEND_BURST_WARNING -> "§c[TỰ BẠO!]";
        };
        mainDragon.getBukkitDragon().setCustomName("§6§lThượng Cổ Long Vương " + currentElement.getBadge() + " §7[Lv " + level + "] " + tag);
        mainDragon.getBukkitDragon().setCustomNameVisible(true);
    }

    // Getters/Setters nội bộ cho Controller & Context
    @Override public JavaPlugin plugin() { return plugin; }
    @Override public Player owner() { return owner; }
    @Override public RPGPlayer rpgOwner() { return rpgOwner; }
    @Override public int level() { return level; }
    @Override public Random rng() { return rng; }
    @Override public World world() { return owner.getWorld(); }
    @Override public DragonElement elem() { return currentElement; }
    @Override public boolean indoorMode() { return indoorMode; }
    @Override public boolean isEnded() { return ended; }
    @Override public double bombMult() { return bombMult; }
    @Override public double indoorSwarmMult() { return indoorSwarmMult; }
    @Override public int miniCount() { return indoorMode ? miniPhantoms.size() : miniCount; }
    @Override public Location currentPos() { return currPos; }
    @Override public Vector currentFwd() { return currFwd; }
    @Override public Location tailTipPos() { return vfx.getLastTailTip(currPos != null ? currPos : owner.getLocation()); }
    @Override public Location skillStartPos() { return skillStartPos; }
    @Override public Location skillStagingPos() { return skillStagingPos; }
    @Override public Location skillTargetCenter() { return skillTargetCenter; }
    @Override public Location skillDashEndPos() { return skillDashEndPos; }
    @Override public Vector skillDir() { return skillDir; }
    @Override public Map<UUID, Integer> skillHitCounter() { return skillHitCounter; }
    @Override public List<PuppetEnderDragon> miniDragons() { return miniDragons; }
    List<Phantom> miniPhantoms() { return miniPhantoms; }
    @Override public DragonFlightController flight() { return flight; }
    @Override public DragonVfxRenderer vfx() { return vfx; }
    @Override public DragonCombatService combat() { return combat; }
    @Override public void trackTask(BukkitTask t) { subTasks.add(t); }
    @Override public void trackTempEntity(Entity e) { tempEntities.add(e); }

    @Override public void moveMainSmooth(Location pos, Vector lookDir, float rotLerp) {
        if (mainDragon == null) return;
        float[] yp = flight.stepSmoothAngles(lookDir, rotLerp);
        mainDragon.applyPose(pos.getX(), pos.getY(), pos.getZ(), yp[0], yp[1]);
        currPos = pos.clone();
    }
    @Override public void moveMainWithPitch(Location pos, Vector horizDir, float pitch, float rotLerp) {
        if (mainDragon == null) return;
        float[] yp = flight.stepWithExplicitPitch(horizDir, pitch, rotLerp);
        mainDragon.applyPose(pos.getX(), pos.getY(), pos.getZ(), yp[0], yp[1]);
        currPos = pos.clone();
    }
    @Override public void updateTrails(Location center, Vector fwd, boolean intense) {
        vfx.updateTrailsAndAura(world(), center, fwd, currentElement, elapsedTicks, flight.getLastYawDelta(), intense);
    }
    @Override public void finishSkill() {
        if (indoorMode) { state = DragonState.COMBAT_AIR; updateDragonName(); return; }
        state = DragonState.REJOIN_ORBIT; rejoinTicks = 0; rejoinStartPos = currPos.clone();
        LivingEntity smart = SummonPetManager.getSmartTarget(owner);
        orbitCenter = (smart != null && smart.getWorld().equals(world())) ? smart.getLocation().clone() : owner.getLocation().clone();
        orbitAngle = Math.atan2(currPos.getZ() - orbitCenter.getZ(), currPos.getX() - orbitCenter.getX());
        updateDragonName();
    }

    DragonState getState() { return state; }
    int getMaxTicks() { return maxTicks; }
    int getElapsedTicks() { return elapsedTicks; }
    int getLevel() { return level; }
    double getBaImpactMult() { return baImpactMult; }
    double getBaPoolMult() { return baPoolMult; }
    double getOrbitAngle() { return orbitAngle; }
    void addOrbitAngle(double delta) { orbitAngle += delta; }
    DragonElement getShiftOldElem() { return shiftOldElem; }
    int incShiftTicks() { return ++shiftTicks; }
    int incSkillWindupTicks() { return ++skillWindupTicks; }
    int incSkillExecTicks() { return ++skillExecTicks; }
    void enterSkillExecute() { state = DragonState.SKILL_EXECUTE; skillExecTicks = 0; }
    void enterCombatAirAfterArrival() {
        state = DragonState.COMBAT_AIR;
        baTimer = baCdTicks / 2;
        elementTimer = 0;
        subBaUsedInRotation = 0;
        specialUsedInRotation = 0;
        long now = System.currentTimeMillis();
        lastSubSkillAt = now - DragonConfig.SUB_SKILL_CD_MS + 2_500L;
        lastSubBaAt = now - DragonConfig.SUB_BA_CD_MS + 4_500L;
        if (!indoorMode && currPos != null) {
            orbitCenter = owner.getLocation().clone();
            orbitAngle = Math.atan2(currPos.getZ() - orbitCenter.getZ(), currPos.getX() - orbitCenter.getX());
        }
        updateDragonName();
    }
    void setCombatAirImmediate() { state = DragonState.COMBAT_AIR; updateDragonName(); }
    boolean isBaReady() { return baTimer >= baCdTicks; }
    boolean consumeBaShot(int resetTo) { baShotCounter++; baTimer = resetTo; return false; }
    boolean toggleMountCruise() { return mount.toggleCruise(); }
    boolean isMainDragon(Entity root) { return mainDragon != null && mainDragon.getBukkitDragon().equals(root); }
    boolean isSeat(Entity e) { return mount.getSeat() != null && mount.getSeat().equals(e); }
    public boolean isMountedState() { return state == DragonState.MOUNTED; }

    private Phantom spawnMiniPhantom(Location loc) {
        World w = loc.getWorld();
        if (w == null) return null;
        Phantom phantom = w.spawn(loc, Phantom.class, p -> {
            p.setSize(0);
            p.setAI(false);
            p.setAware(false);
            p.setGravity(false);
            p.setSilent(true);
            p.setInvulnerable(true);
            p.setCollidable(false);
            p.setPersistent(false);
            p.setRemoveWhenFarAway(false);
            p.setGlowing(true);
            p.setFireTicks(0);
            p.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        });
        AttributeInstance scaleAttr = phantom.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(Math.max(0.0625, Math.min(16.0, DragonConfig.MINI_DRAGON_SCALE)));
        }
        return phantom;
    }
}