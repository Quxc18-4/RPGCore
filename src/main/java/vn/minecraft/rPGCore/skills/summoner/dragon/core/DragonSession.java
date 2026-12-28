package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
// [TẠM TẮT RỒNG CON]
// import org.bukkit.attribute.Attribute;
// import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
// [TẠM TẮT RỒNG CON]
// import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.ElemKind;
import vn.minecraft.rPGCore.skills.summoner.dragon.core.DragonAction.Type;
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
    private static final int SHIFT_LUT_SAMPLES = 64;
    private static final double ORBIT_OMEGA_MAG = 0.032;
    private double[] shiftArcLut = new double[SHIFT_LUT_SAMPLES + 1];

    private static final class AbsorbWisp {
        final double startAngle;
        final double startRadius;
        final double startY;
        final double swirlDelta;
        final int lifeTicks;
        final boolean useNewElem;
        int age = 0;

        AbsorbWisp(double startAngle, double startRadius, double startY,
                   double swirlDelta, int lifeTicks, boolean useNewElem) {
            this.startAngle = startAngle;
            this.startRadius = startRadius;
            this.startY = startY;
            this.swirlDelta = swirlDelta;
            this.lifeTicks = lifeTicks;
            this.useNewElem = useNewElem;
        }
    }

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
    // [TẠM TẮT RỒNG CON]
    // private int indoorOvercapStacks = 0;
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
    // [TẠM TẮT RỒNG CON]
    // private final DragonIndoorSwarmController indoor = new DragonIndoorSwarmController();
    private final DragonBrain brain;

    private DragonElement currentElement, shiftOldElem, shiftNextElem;
    private final Deque<DragonElement> elementBag = new ArrayDeque<>();
    private UUID lockEntityId;
    private SummonerClass pendingSummonerClass;
    private PuppetEnderDragon mainDragon;
    private final List<PuppetEnderDragon> miniDragons = new ArrayList<>();
    // [TẠM TẮT RỒNG CON]
    // private final List<Phantom> miniPhantoms = new ArrayList<>();
    private final List<BukkitTask> subTasks = new ArrayList<>();
    private final List<Entity> tempEntities = new ArrayList<>();
    private BukkitTask controllerTask;

    private DragonState state = DragonState.SUMMON_ARRIVAL;
    private int elapsedTicks = 0, elementTimer = 0, baTimer = 0;
    private int subBaUsedInRotation = 0, specialUsedInRotation = 0;
    private long lastSubSkillAt, lastSubBaAt;

    private Location currPos, orbitCenter, sbaBasePos, rejoinStartPos;
    private Location arrivalFlybyCenter, arrivalRiftCenter;
    private Location arrP1Start, arrP1End, arrP2_1, arrP2_2, arrP2_3, arrP3_1, arrP3_2, arrP3_3;
    private double arrivalExitAngle = 0.0;
    private boolean arrivalRiftBreached = false, arrivalFlybyFired = false, arrivalPullupFired = false;
    private Location shiftBaseLoc, shiftGroundCenter, shiftApexLoc, shiftOrbApexLoc;
    private double shiftStartRadius = 0.0, shiftStartAngle = 0.0, shiftStartY = 0.0, shiftSweepSign = 1.0;
    private double shiftInnerAngle = 0.0;
    private BlockDisplay shiftOrbDisplay;
    private final List<AbsorbWisp> absorbWisps = new ArrayList<>();
    private final Set<UUID> shiftTrackedEnemies = new HashSet<>();
    private Map<UUID, Integer> activeRainHitMap = null;

    private Vector currFwd = new Vector(0, 0, 1);
    private Vector lastMoveVel = new Vector(0, 0, 0);
    private int lastMoveTick = -10;
    private double orbitAngle = 0.0;
    private double orbitDirSign = 1.0;
    private int arrivalTicks = 0, sbaTicks = 0, shiftTicks = 0, rejoinTicks = 0;
    private Location rejoinStartCenter;
    private double rejoinStartRadius = 0.0, rejoinStartAngle = 0.0, rejoinStartY = 0.0;
    private double rejoinStartOmega = ORBIT_OMEGA_MAG, rejoinAngle = 0.0;
    private Vector rejoinStartFwd = new Vector(0, 0, 1);
    private double rejoinStartHandle = 4.0, rejoinEndHandle = 5.0, rejoinGoalAngle = 0.0;
    private int rejoinTotalTicks = DragonConfig.REJOIN_ORBIT_TICKS;
    private boolean rejoinFromShift = false;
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
        // [TẠM TẮT RỒNG CON]
        this.indoorMode = false;
        this.maxTicks = durationSec * 20 + DragonConfig.ARRIVAL_TICKS_OUTDOOR;
        this.miniCount = miniCount;
        /*
        this.indoorMode = !openSky;
        if (!openSky) {
            int baseMini = DragonConfig.getBaseMiniCount(level);
            int expectedSteps = (int) Math.floor(Math.max(0.0, excessMana) / DragonConfig.INDOOR_BONUS_MANA_STEP);
            int expectedDurationSec = DragonConfig.getBaseDurationSeconds(level)
                    + expectedSteps * DragonConfig.INDOOR_BONUS_DURATION_SECONDS;
            this.maxTicks = Math.max(durationSec, expectedDurationSec) * 20;

            int effectiveRawMini = Math.max(miniCount, baseMini + expectedSteps);
            this.indoorOvercapStacks = Math.max(0, effectiveRawMini - DragonConfig.MAX_MINI_DRAGONS);
            this.miniCount = Math.min(effectiveRawMini, DragonConfig.MAX_MINI_DRAGONS);
        } else {
            this.maxTicks = durationSec * 20 + DragonConfig.ARRIVAL_TICKS_OUTDOOR;
            this.miniCount = miniCount;
        }
        */
        this.lockManaAmount = lockManaAmount;
        this.totalAvailableAtCast = totalAvailable;
        this.excessManaAtCast = excessMana;
        this.currentElement = startElem;
        this.onApplyRealCooldown = onApplyRealCooldown;
        this.onSessionClosed = onSessionClosed;

        this.brain = new DragonBrain(this::debugAi);
        initFirstElementBag(startElem);

        this.vfx = new DragonVfxRenderer(plugin, profile, rng);
        this.combat = new DragonCombatService(plugin, profile, vfx, rng);
        this.mount = new DragonMountController(plugin, owner);

        // [TẠM TẮT RỒNG CON]
        this.indoorSwarmMult = 1.0;
        // recomputeIndoorSwarmMult(this.miniCount);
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

    private void debugAi(String msg) {
        if (!DragonConfig.DEBUG_AI_LOG) return;
        String full = "[DragonBrain] " + msg;
        plugin.getLogger().info(full);
        if (owner.isOnline()) {
            owner.sendMessage("§8[Brain] §7" + msg);
        }
    }

    /** Nạp 5 hệ còn lại vào túi vòng 1 để đảm bảo 6 hệ đầu đi đủ không trùng lặp. */
    private void initFirstElementBag(DragonElement firstElem) {
        elementBag.clear();
        List<DragonElement> rest = new ArrayList<>();
        for (DragonElement e : DragonElement.values()) {
            if (e != firstElem) rest.add(e);
        }
        Collections.shuffle(rest, rng);
        elementBag.addAll(rest);
    }

    /** Vòng mới nạp đủ 6 hệ đã xáo trộn; tránh trùng liền kề (#6 == #7). */
    private void refillElementBagAvoiding(DragonElement avoidFirst) {
        List<DragonElement> batch = new ArrayList<>(Arrays.asList(DragonElement.values()));
        Collections.shuffle(batch, rng);
        if (batch.size() > 1 && batch.get(0) == avoidFirst) {
            Collections.swap(batch, 0, 1 + rng.nextInt(batch.size() - 1));
        }
        elementBag.addAll(batch);
    }

    private DragonElement peekNextElement() {
        if (elementBag.isEmpty()) refillElementBagAvoiding(currentElement);
        return elementBag.peekFirst();
    }

    private DragonElement drawNextElement() {
        if (elementBag.isEmpty()) refillElementBagAvoiding(currentElement);
        DragonElement next = elementBag.pollFirst();
        return next != null ? next : currentElement.next();
    }

    // [TẠM TẮT RỒNG CON]
    /*
    private void recomputeIndoorSwarmMult(int count) {
        int cappedCount = Math.min(count, DragonConfig.MAX_MINI_DRAGONS);
        int extraMini = Math.max(0, cappedCount - DragonConfig.getBaseMiniCount(level));
        double baseBonus = Math.min(0.60, extraMini * 0.12);
        double overcapBonus = indoorOvercapStacks * DragonConfig.INDOOR_OVERCAP_DMG_BONUS;
        this.indoorSwarmMult = 1.0 + baseBonus + overcapBonus;
    }
    */

    public boolean start(SummonerClass sClass) {
        World w = owner.getWorld();
        Location base = owner.getLocation();
        orbitCenter = base.clone();
        Vector lookFlat = base.getDirection().setY(0);
        if (lookFlat.lengthSquared() < 1e-4) lookFlat = new Vector(0, 0, 1);
        lookFlat.normalize();
        Vector right = lookFlat.clone().crossProduct(new Vector(0, 1, 0)).normalize();

        if (!indoorMode) {
            arrivalTicks = 0;
            arrivalRiftBreached = false;
            arrivalFlybyFired = false;
            arrivalPullupFired = false;

            LivingEntity smart = SummonPetManager.getSmartTarget(owner);
            boolean hasSmart = smart != null && smart.isValid() && !smart.isDead()
                    && smart.getWorld().equals(w) && CombatManager.canTarget(owner, smart)
                    && smart.getLocation().distanceSquared(base) <= 32.0 * 32.0;
            Location rawAnchor = hasSmart ? smart.getLocation().clone() : base.clone();
            double gY = flight.findGroundY(w, rawAnchor.getX(), rawAnchor.getY() + 2.0, rawAnchor.getZ());
            arrivalFlybyCenter = new Location(w, rawAnchor.getX(), gY, rawAnchor.getZ());
            orbitCenter = arrivalFlybyCenter.clone();

            double sideSign = rng.nextBoolean() ? 1.0 : -1.0;
            Vector riftDir = lookFlat.clone().multiply(0.985).add(right.clone().multiply(sideSign * 0.17)).normalize();
            Vector flightDir = riftDir.clone().multiply(-1.0);
            Vector riftRight = riftDir.clone().crossProduct(new Vector(0, 1, 0)).normalize();

            double riftY = Math.min(w.getMaxHeight() - 12.0,
                    Math.max(gY + 18.0, gY + DragonConfig.ARRIVAL_RIFT_HEIGHT_OFFSET));
            double hScale = Math.max(0.65, (riftY - gY) / DragonConfig.ARRIVAL_RIFT_HEIGHT_OFFSET);

            arrivalRiftCenter = arrivalFlybyCenter.clone()
                    .add(riftDir.clone().multiply(DragonConfig.ARRIVAL_RIFT_DIST))
                    .add(0, riftY - gY, 0);

            // Pha 1: xuất phát sau mặt khe 2.5b -> xuyên thẳng qua rãnh ra trước 7b
            arrP1Start = arrivalFlybyCenter.clone()
                    .add(riftDir.clone().multiply(DragonConfig.ARRIVAL_RIFT_DIST + 2.5))
                    .add(0, (riftY - gY) + 1.8, 0);
            arrP1End = arrivalFlybyCenter.clone()
                    .add(riftDir.clone().multiply(DragonConfig.ARRIVAL_RIFT_DIST - 7.0))
                    .add(0, 25.0 * hScale, 0);

            // Pha 2: lao xiên -33° -> lướt Low Flyby sát y+6.5 qua tâm bãi quái
            arrP2_1 = arrivalFlybyCenter.clone().add(riftDir.clone().multiply(16.0)).add(0, 19.0 * hScale, 0);
            arrP2_2 = arrivalFlybyCenter.clone().add(riftDir.clone().multiply(4.0)).add(0, 1.8, 0);
            arrP2_3 = arrivalFlybyCenter.clone().add(flightDir.clone().multiply(7.5)).add(0, DragonConfig.ARRIVAL_FLYBY_HEIGHT, 0);

            // Pha 3: bốc cong kéo pitch +24° -> 0°, mở ra quỹ đạo r=19 và nối khít tốc độ góc +0.032
            double exitAng0 = Math.atan2(arrP2_3.getZ() - arrivalFlybyCenter.getZ(), arrP2_3.getX() - arrivalFlybyCenter.getX());
            arrivalExitAngle = exitAng0 + 0.55;
            arrP3_1 = arrP2_3.clone().add(flightDir.clone().multiply(6.8)).add(0, 3.1, 0);
            arrP3_3 = flight.computeOrbitPoint(w, arrivalFlybyCenter, arrivalExitAngle);
            Vector orbitTang = new Vector(-Math.sin(arrivalExitAngle), 0, Math.cos(arrivalExitAngle));
            arrP3_2 = arrP3_3.clone().subtract(orbitTang.clone().multiply(4.5));

            currPos = arrP1Start.clone();
            currFwd = arrP1End.toVector().subtract(arrP1Start.toVector()).normalize();
            flight.initAngles(currFwd);

            mainDragon = null;
            lockEntityId = null;

            vfx.spawnDimensionalRift(this, arrivalRiftCenter, riftRight, flightDir,
                    currentElement, DragonConfig.ARRIVAL_RIFT_LIFE_TICKS);
            vfx.spawnRiftBeaconPillar(this, arrivalFlybyCenter, gY + 26.0, currentElement, 38);
            playSkyCue(arrivalRiftCenter, Sound.BLOCK_END_PORTAL_SPAWN, 0.80f, 1.15f, 80.0, "rift_open");
            playSkyCue(arrivalRiftCenter, Sound.ENTITY_WARDEN_ROAR, 0.55f, 0.50f, 85.0, "rift_roar");
            debugAi("Arrival RIFT OPEN | elem=" + currentElement.name() + " | target=" + hasSmart
                    + " | riftY=" + String.format("%.1f", riftY) + " | gY=" + String.format("%.1f", gY));

            int combatSec = Math.max(0, (maxTicks - DragonConfig.ARRIVAL_TICKS_OUTDOOR) / 20);
            String arrivalSec = String.format(Locale.ROOT, "%.1f", DragonConfig.ARRIVAL_TICKS_OUTDOOR / 20.0);
            owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §eThượng Cổ Long Vương §fđang xé khe nứt giáng lâm! §8| §fHệ: " + currentElement.getBadge()
                    + " §7(" + combatSec + "s chiến đấu • Hấp thụ §b" + (int) lockManaAmount + " Mana§7)");
        }
        // [TẠM TẮT RỒNG CON]
        /*
        else {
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
            String overcapTag = indoorOvercapStacks > 0
                    ? " §8| §c+" + (int) Math.round(indoorOvercapStacks * DragonConfig.INDOOR_OVERCAP_DMG_BONUS * 100.0) + "% ST"
                    : "";
            owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §e" + miniPhantoms.size() + " Tiểu Long Vương §fđã xuất trận!"
                    + overcapTag + " §7(" + (maxTicks / 20) + "s • Khóa §b" + (int) lockManaAmount + " Mana§7)");
            state = DragonState.COMBAT_AIR;
            baTimer = baCdTicks / 2;
        }
        */

        if (lockEntityId != null) {
            lockIdMap.put(lockEntityId, this);
            sClass.registerPet(lockEntityId, lockManaAmount, rpgOwner, "Thượng Cổ Long Vương");
        } else {
            this.pendingSummonerClass = sClass;
        }
        rpgOwner.updateMoveSpeed();
        controllerTask = new BukkitRunnable() { @Override public void run() { tick(); } }.runTaskTimer(plugin, 1L, 1L);
        return true;
    }

    private void tick() {
        if (ended || !owner.isOnline() || owner.isDead()) { cleanup(true, true); return; }

        boolean isPreOpenRift = state == DragonState.SUMMON_ARRIVAL
                && arrivalTicks < DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS;
        boolean badWorld = isPreOpenRift
                ? (arrivalRiftCenter == null || !arrivalRiftCenter.getWorld().equals(owner.getWorld()))
                : (mainDragon == null || !mainDragon.getBukkitDragon().isValid() || !mainDragon.getBukkitDragon().getWorld().equals(owner.getWorld()));
        // [TẠM TẮT RỒNG CON]
        /*
        boolean isPreOpenRift = !indoorMode
                && state == DragonState.SUMMON_ARRIVAL
                && arrivalTicks < DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS;
        boolean badWorld = indoorMode
                ? (miniPhantoms.isEmpty() || !miniPhantoms.get(0).isValid() || !miniPhantoms.get(0).getWorld().equals(owner.getWorld()))
                : (isPreOpenRift
                ? (arrivalRiftCenter == null || !arrivalRiftCenter.getWorld().equals(owner.getWorld()))
                : (mainDragon == null || !mainDragon.getBukkitDragon().isValid() || !mainDragon.getBukkitDragon().getWorld().equals(owner.getWorld())));
        */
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

        // Rotation ngoài trời: vẫn đếm 30s cả khi không có quái (tạm dừng khi hạ cánh / cưỡi / đang đổi hệ)
        if (!indoorMode && isActiveCombatState(state)) {
            elementTimer++;
        }

        // [TẠM TẮT RỒNG CON]
        // if (indoorMode) {
        //     indoor.tick(this);
        // } else {
        brain.tickElapsed();
        tickMainDragon();
        // }
    }

    private boolean isActiveCombatState(DragonState s) {
        return s == DragonState.COMBAT_AIR
                || s == DragonState.SPECIAL_BA
                || s == DragonState.SKILL_APPROACH
                || s == DragonState.SKILL_WINDUP_TURN
                || s == DragonState.SKILL_EXECUTE
                || s == DragonState.REJOIN_ORBIT;
    }

    private double currentDistFromOrbitCenter() {
        if (currPos == null || orbitCenter == null || !currPos.getWorld().equals(orbitCenter.getWorld())) return 0.0;
        return Math.hypot(currPos.getX() - orbitCenter.getX(), currPos.getZ() - orbitCenter.getZ());
    }

    private double currentHeightAboveGround() {
        if (currPos == null) return 0.0;
        double gY = flight.findGroundY(world(), currPos.getX(), currPos.getY() + 2.0, currPos.getZ());
        return currPos.getY() - gY;
    }

    private void tickMainDragon() {
        World w = world();
        switch (state) {
            case SUMMON_ARRIVAL -> {
                arrivalTicks++;
                // Pha 0 (1..16): chỉ có khe nứt đang xé từ tâm, chưa có rồng
                if (arrivalTicks <= DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS) {
                    if (arrivalTicks == DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS && !spawnMainDragonAtRift()) {
                        cleanup(false, true);
                        return;
                    }
                    return;
                }
                if (mainDragon == null) return;

                Location prevPos = (currPos != null) ? currPos.clone() : arrP1Start.clone();
                Location pos;
                boolean intenseTrail = true;

                if (arrivalTicks <= DragonConfig.ARRIVAL_RIFT_HOLD_TICKS) {
                    int p1Len = Math.max(1, DragonConfig.ARRIVAL_RIFT_HOLD_TICKS - DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS);
                    double u = (arrivalTicks - DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS) / (double) p1Len;
                    double s = 0.25 * u + 0.75 * u * u;
                    pos = flight.lerpLocation(arrP1Start, arrP1End, s);
                    Vector dir = arrP1End.toVector().subtract(arrP1Start.toVector()).normalize();
                    currFwd = flight.slerpDirection(currFwd, dir, Math.toRadians(12.0));
                    moveMainSmooth(pos, currFwd, 0.34f);

                    if (!arrivalRiftBreached && s >= 0.26) {
                        arrivalRiftBreached = true;
                        vfx.spawnRiftBreachFlash(w, arrivalRiftCenter, currentElement);
                        playSkyCue(arrivalRiftCenter, currentElement.sound, 0.70f, 0.90f, 80.0, null);
                        playSkyCue(arrivalRiftCenter, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.70f, 0.75f, 80.0, null);
                    }
                } else if (arrivalTicks <= DragonConfig.ARRIVAL_FLYBY_END_TICK) {
                    int p2Len = Math.max(1, DragonConfig.ARRIVAL_FLYBY_END_TICK - DragonConfig.ARRIVAL_RIFT_HOLD_TICKS);
                    double t = (arrivalTicks - DragonConfig.ARRIVAL_RIFT_HOLD_TICKS) / (double) p2Len;
                    double tw = Math.max(0.0, Math.min(1.0, t - 0.055 * Math.sin(2.0 * Math.PI * t)));
                    pos = cubicBezier(w, arrP1End, arrP2_1, arrP2_2, arrP2_3, tw);
                    double minSafeY = flight.findGroundY(w, pos.getX(), pos.getY() + 3.0, pos.getZ()) + 3.5;
                    if (pos.getY() < minSafeY) pos.setY(minSafeY);
                    Vector tan = cubicBezierTangent(arrP1End, arrP2_1, arrP2_2, arrP2_3, tw);
                    currFwd = flight.slerpDirection(currFwd, tan, Math.toRadians(18.0));
                    moveMainSmooth(pos, currFwd, 0.42f);

                    if (!arrivalFlybyFired && arrivalTicks >= DragonConfig.ARRIVAL_RIFT_HOLD_TICKS + 16) {
                        arrivalFlybyFired = true;
                        playSkyCue(pos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.95f, 0.70f, 76.0, "flyby_flap");
                        playSkyCue(pos, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.90f, 0.92f, 76.0, "flyby_growl");
                        playSkyCue(pos, currentElement.sound, 0.85f, 1.05f, 76.0, null);
                        vfx.spawnLowFlybyShockwave(this, arrivalFlybyCenter, currentElement);
                    }
                } else {
                    int p3Len = Math.max(1, DragonConfig.ARRIVAL_TICKS_OUTDOOR - DragonConfig.ARRIVAL_FLYBY_END_TICK);
                    double u = Math.min(1.0, (arrivalTicks - DragonConfig.ARRIVAL_FLYBY_END_TICK) / (double) p3Len);
                    pos = cubicBezier(w, arrP2_3, arrP3_1, arrP3_2, arrP3_3, u);
                    Vector tan = cubicBezierTangent(arrP2_3, arrP3_1, arrP3_2, arrP3_3, u);
                    currFwd = flight.slerpDirection(currFwd, tan, Math.toRadians(16.0));
                    moveMainSmooth(pos, currFwd, 0.36f);
                    intenseTrail = u < 0.35;

                    if (!arrivalPullupFired && arrivalTicks >= DragonConfig.ARRIVAL_FLYBY_END_TICK + 4) {
                        arrivalPullupFired = true;
                        playSkyCue(pos, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.65f, 0.85f, 76.0, null);
                    }
                }

                mount.syncUnridden(currPos);
                vfx.updateTrailsAndAura(w, currPos, currFwd, currentElement, elapsedTicks, flight.getLastYawDelta(), intenseTrail, true);

                if (DragonConfig.DEBUG_AI_LOG && (arrivalTicks == DragonConfig.ARRIVAL_RIFT_PREOPEN_TICKS + 1
                        || arrivalTicks == 24 || arrivalTicks == DragonConfig.ARRIVAL_RIFT_HOLD_TICKS
                        || arrivalTicks == 42 || arrivalTicks == DragonConfig.ARRIVAL_RIFT_HOLD_TICKS + 16
                        || arrivalTicks == DragonConfig.ARRIVAL_FLYBY_END_TICK
                        || arrivalTicks == 64 || arrivalTicks == DragonConfig.ARRIVAL_TICKS_OUTDOOR)) {
                    double spd = currPos.distance(prevPos);
                    Location dLoc = mainDragon.getBukkitDragon().getLocation();
                    debugAi("Arrival t=" + arrivalTicks + "/" + DragonConfig.ARRIVAL_TICKS_OUTDOOR
                            + " | spd=" + String.format("%.2f", spd) + " b/t"
                            + " | y=" + String.format("%.1f", currPos.getY())
                            + " | pitch=" + String.format("%.1f", dLoc.getPitch()));
                }

                if (arrivalTicks >= DragonConfig.ARRIVAL_TICKS_OUTDOOR) {
                    enterCombatAirAfterArrival();
                }
            }
            case COMBAT_AIR -> {
                LivingEntity smart = SummonPetManager.getSmartTarget(owner);
                boolean hasValidTarget = smart != null && smart.isValid() && !smart.isDead()
                        && smart.getWorld().equals(w) && CombatManager.canTarget(owner, smart);

                Location anchor = hasValidTarget ? smart.getLocation() : owner.getLocation();
                orbitCenter = flight.lerpLocation(orbitCenter, anchor, 0.06);
                orbitAngle += ORBIT_OMEGA_MAG * orbitDirSign;
                Location nextPos = flight.computeOrbitPoint(w, orbitCenter, orbitAngle);
                Vector tangent = new Vector(
                        -Math.sin(orbitAngle) * DragonConfig.ORBIT_RADIUS * orbitDirSign,
                        Math.cos(orbitAngle * 2.0) * 2.2 * ORBIT_OMEGA_MAG * orbitDirSign,
                        Math.cos(orbitAngle) * DragonConfig.ORBIT_RADIUS * orbitDirSign
                ).normalize();
                currFwd = flight.slerpDirection(currFwd, tangent, Math.toRadians(12.0));
                moveMainSmooth(nextPos, currFwd, 0.25f);
                mount.syncUnridden(currPos);
                updateTrails(currPos, currFwd, false);

                // AI Brain chạy mỗi 0.5s (10 ticks)
                int remaining = Math.max(0, maxTicks - elapsedTicks);
                double distR = currentDistFromOrbitCenter();
                double heightG = currentHeightAboveGround();
                if (elapsedTicks % DragonConfig.BRAIN_THINK_INTERVAL_TICKS == 0) {
                    boolean canSpecial = hasValidTarget && canTriggerSubSkillNow(smart, 36.0);
                    boolean canSubBa = hasValidTarget && canTriggerSpecialBANow(smart);
                    brain.think(elementTimer, remaining, distR, heightG, hasValidTarget, canSubBa, canSpecial, true);
                }

                DragonAction nextAction = brain.popNext(remaining, distR, heightG, hasValidTarget);
                if (nextAction != null) {
                    if (executeBrainAction(nextAction, smart)) return;
                }

                // Hơi thở đánh thường (BA) chạy song song khi đang lượn WANDER_ORBIT
                if (isBaReady() && hasValidTarget) {
                    consumeBaShot(DragonConfig.resolveKind(currentElement) == ElemKind.WIND ? 8 : 0);
                    combat.fireBreathProjectile(this, currPos.clone().add(0, -1.0, 0), smart.getLocation().add(0, 0.85, 0),
                            baImpactMult, baPoolMult, currentElement, false, true);
                }
            }
            case SPECIAL_BA -> {
                sbaTicks++;
                boolean done = combat.tickSpecialBA(this, sbaBasePos, sbaTargets, sbaTicks, baImpactMult, baPoolMult);
                mount.syncUnridden(currPos);
                if (done) {
                    brain.notifyActionFinished(Type.SPECIAL_BA);
                    finishSkill();
                }
            }
            case ELEMENT_SHIFT -> tickElementShift(w);
            case SKILL_APPROACH -> {
                // Nếu mục tiêu đã chết và không còn quái trong tầm khi chưa kịp ra chiêu -> hủy gọn
                LivingEntity aliveCheck = SummonPetManager.getSmartTarget(owner);
                if (skillApproachTicks >= 4 && (aliveCheck == null || !aliveCheck.isValid() || aliveCheck.isDead()
                        || !aliveCheck.getWorld().equals(w))) {
                    debugAi("Abort ELEMENT_SKILL during SKILL_APPROACH (no target) -> WANDER_ORBIT");
                    brain.notifyActionFinished(Type.ELEMENT_SKILL);
                    finishSkill();
                    return;
                }

                skillApproachTicks++;
                if (skillStartPos.distanceSquared(skillStagingPos) < 1.0) {
                    Location hover = skillStagingPos.clone().add(0, Math.sin(skillApproachTicks * 0.28) * 0.25, 0);
                    currFwd = flight.slerpDirection(currFwd, skillDir, Math.toRadians(14.0));
                    moveMainSmooth(hover, currFwd, 0.30f);
                } else {
                    double t = flight.easeInOutQuad(Math.min(1.0, skillApproachTicks / (double) DragonConfig.SKILL_APPROACH_TICKS));
                    Location mid = flight.lerpLocation(skillStartPos, skillStagingPos, 0.5).add(0, 3.0, 0);
                    Location pos = flight.bezierPoint(skillStartPos, mid, skillStagingPos, t);
                    currFwd = flight.slerpDirection(currFwd, flight.bezierTangent(skillStartPos, mid, skillStagingPos, t), Math.toRadians(14.0));
                    moveMainSmooth(pos, currFwd, 0.30f);
                }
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
                LivingEntity smart = SummonPetManager.getSmartTarget(owner);
                boolean hasTarget = smart != null && smart.isValid() && !smart.isDead()
                        && smart.getWorld().equals(w) && CombatManager.canTarget(owner, smart);
                Location anchor = hasTarget ? smart.getLocation() : owner.getLocation();
                orbitCenter = flight.lerpLocation(orbitCenter, anchor, 0.06);

                if (rejoinFromShift) {
                    double u = Math.min(1.0, rejoinTicks / (double) Math.max(1, rejoinTotalTicks));
                    double ss = u * u * (3.0 - 2.0 * u);

                    // Tốc độ góc nối khít cùng chiều từ cuối P3b (shiftSweepSign * 0.05) về COMBAT_AIR
                    double targetOmega = ORBIT_OMEGA_MAG * orbitDirSign;
                    double omega = rejoinStartOmega + (targetOmega - rejoinStartOmega) * ss;
                    rejoinAngle += omega;

                    double r = rejoinStartRadius + (DragonConfig.ORBIT_RADIUS - rejoinStartRadius) * ss;
                    Location centerNow = flight.lerpLocation(rejoinStartCenter, orbitCenter, ss);
                    double goalOrbitY = flight.computeOrbitPoint(w, orbitCenter, rejoinAngle).getY();
                    double y = rejoinStartY + (goalOrbitY - rejoinStartY) * ss;

                    Location nextPos = new Location(w,
                            centerNow.getX() + Math.cos(rejoinAngle) * r,
                            y,
                            centerNow.getZ() + Math.sin(rejoinAngle) * r);
                    Vector prevVec = (currPos != null) ? currPos.toVector() : rejoinStartPos.toVector();
                    Vector moveDir = nextPos.toVector().subtract(prevVec);
                    double stepSpeed = moveDir.length();
                    if (stepSpeed > 1e-4) {
                        currFwd = flight.slerpDirection(currFwd, moveDir.multiply(1.0 / stepSpeed), Math.toRadians(12.0));
                    }
                    moveMainSmooth(nextPos, currFwd, 0.30f);
                    mount.syncUnridden(currPos);
                    updateTrails(currPos, currFwd, false);

                    if (DragonConfig.DEBUG_AI_LOG && (rejoinTicks == 1 || rejoinTicks == rejoinTotalTicks / 2 || rejoinTicks == rejoinTotalTicks)) {
                        Location dLoc = mainDragon.getBukkitDragon().getLocation();
                        debugAi("Shift REJOIN t=" + rejoinTicks + "/" + rejoinTotalTicks
                                + " | spd=" + String.format("%.2f", stepSpeed) + " b/t"
                                + " | r=" + String.format("%.1f", r)
                                + " | y=" + String.format("%.1f", y)
                                + " | pitch=" + String.format("%.1f", dLoc.getPitch()));
                    }

                    if (rejoinTicks >= rejoinTotalTicks) {
                        orbitAngle = rejoinAngle;
                        rejoinFromShift = false;
                        setCombatAirImmediate();
                    }
                } else {
                    // Cubic Bezier nối C1 mượt từ hướng & tốc độ rời chiêu thẳng vào tiếp tuyến orbit
                    double u = Math.min(1.0, rejoinTicks / (double) Math.max(1, rejoinTotalTicks));
                    Location goal = flight.computeOrbitPoint(w, orbitCenter, rejoinGoalAngle);
                    Vector endTang = new Vector(
                            -Math.sin(rejoinGoalAngle) * orbitDirSign,
                            0.0,
                            Math.cos(rejoinGoalAngle) * orbitDirSign
                    ).normalize();

                    double p0Ground = flight.findGroundY(w, rejoinStartPos.getX(), rejoinStartPos.getY() + 3.0, rejoinStartPos.getZ());
                    Location p1 = rejoinStartPos.clone().add(rejoinStartFwd.clone().multiply(rejoinStartHandle));
                    if (p1.getY() < p0Ground + 2.4) p1.setY(p0Ground + 2.4);
                    Location p2 = goal.clone().subtract(endTang.clone().multiply(rejoinEndHandle));

                    Location pos = cubicBezier(w, rejoinStartPos, p1, p2, goal, u);
                    double minY = flight.findGroundY(w, pos.getX(), pos.getY() + 3.0, pos.getZ()) + 2.2;
                    if (pos.getY() < minY) pos.setY(minY);

                    Vector prevVec = (currPos != null) ? currPos.toVector() : rejoinStartPos.toVector();
                    Vector moveDir = pos.toVector().subtract(prevVec);
                    double stepSpeed = moveDir.length();
                    if (stepSpeed > 1e-4) {
                        Vector moveUnit = moveDir.multiply(1.0 / stepSpeed);
                        double turnDeg = 8.0 + 10.0 * u;
                        currFwd = flight.slerpDirection(currFwd, moveUnit, Math.toRadians(turnDeg));
                    } else {
                        Vector tan = cubicBezierTangent(rejoinStartPos, p1, p2, goal, u);
                        currFwd = flight.slerpDirection(currFwd, tan, Math.toRadians(10.0));
                    }

                    moveMainSmooth(pos, currFwd, 0.32f);
                    mount.syncUnridden(currPos);
                    updateTrails(currPos, currFwd, false);

                    if (DragonConfig.DEBUG_AI_LOG && (rejoinTicks == 1 || rejoinTicks == rejoinTotalTicks / 2 || rejoinTicks == rejoinTotalTicks)) {
                        Location dLoc = mainDragon.getBukkitDragon().getLocation();
                        debugAi("Skill REJOIN t=" + rejoinTicks + "/" + rejoinTotalTicks
                                + " | spd=" + String.format("%.2f", stepSpeed) + " b/t"
                                + " | y=" + String.format("%.1f", pos.getY())
                                + " | pitch=" + String.format("%.1f", dLoc.getPitch()));
                    }

                    if (rejoinTicks >= rejoinTotalTicks) {
                        orbitAngle = rejoinGoalAngle;
                        setCombatAirImmediate();
                    }
                }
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

    private boolean executeBrainAction(DragonAction action, LivingEntity smart) {
        return switch (action.type) {
            case ELEMENT_SHIFT -> {
                startElementShift();
                yield true;
            }
            case ELEMENT_SKILL -> {
                if (smart != null && tryTriggerSubSkill(smart, 36.0)) yield true;
                brain.notifyActionFinished(Type.ELEMENT_SKILL);
                yield false;
            }
            case SPECIAL_BA -> {
                if (smart != null && tryTriggerSpecialBA(smart)) yield true;
                brain.notifyActionFinished(Type.SPECIAL_BA);
                yield false;
            }
            default -> false;
        };
    }

    /**
     * Pha chuyển hệ 9.3s (186 ticks):
     * 1..70    (3.5s): Lượn xoắn đỏ LUT tốc độ đằm từ vòng ngoài về vòng nhỏ tâm r=5.0 (apex groundY + 31).
     * 71..130  (3.0s): Hút luồng hạt AbsorbWisp từ bán kính 20..26 vào ngực rồng.
     * 131..140 (0.5s): Đổi hệ + nâng lõi orb BlockDisplay phát sáng lên +6 block phía trên rồng.
     * 141..186 (2.3s): Mưa 18 tia vòm ô cubic Bezier gối đầu (6 mở màn + 12 nối đuôi, max 1 track/quái, cap 2 hit).
     */
    private void tickElementShift(World w) {
        shiftTicks++;
        DragonElement previewNext = (shiftNextElem != null) ? shiftNextElem : peekNextElement();

        if (shiftTicks <= DragonConfig.SHIFT_APPROACH_TICKS) {
            // Pha 1: LUT độ dài cung + giảm tốc mượt từ ~1.05 b/t -> ~0.40 b/t khớp Pha 2
            double t = shiftTicks / (double) DragonConfig.SHIFT_APPROACH_TICKS;
            double sFrac = (t - 0.62 * (t * t * t - 0.5 * t * t * t * t)) / 0.69;
            double u = sampleShiftLutParam(Math.max(0.0, Math.min(1.0, sFrac)));

            Location nextPos = evalShiftSpiral(w, u);
            Vector prevVec = (currPos != null) ? currPos.toVector() : shiftBaseLoc.toVector();
            Vector moveDir = nextPos.toVector().subtract(prevVec);
            double stepSpeed = moveDir.length();
            if (stepSpeed > 1e-4) {
                currFwd = flight.slerpDirection(currFwd, moveDir.multiply(1.0 / stepSpeed), Math.toRadians(14.0));
            }
            moveMainSmooth(nextPos, currFwd, 0.48f);
            mount.syncUnridden(currPos);
            updateTrails(currPos, currFwd, true);
            shiftInnerAngle = shiftStartAngle + shiftSweepSign * u * DragonConfig.SHIFT_CONE_SWEEP_RAD;

            if (DragonConfig.DEBUG_AI_LOG && (shiftTicks == 1 || shiftTicks == 24 || shiftTicks == 48 || shiftTicks == DragonConfig.SHIFT_APPROACH_TICKS)) {
                Location dLoc = mainDragon.getBukkitDragon().getLocation();
                double r = Math.hypot(nextPos.getX() - shiftGroundCenter.getX(), nextPos.getZ() - shiftGroundCenter.getZ());
                debugAi("Shift P1 t=" + shiftTicks + "/" + DragonConfig.SHIFT_APPROACH_TICKS
                        + " | spd=" + String.format("%.2f", stepSpeed) + " b/t"
                        + " | r=" + String.format("%.1f", r)
                        + " | y=" + String.format("%.1f", nextPos.getY())
                        + " | yaw=" + String.format("%.1f", dLoc.getYaw())
                        + " pitch=" + String.format("%.1f", dLoc.getPitch()));
            }
        } else if (shiftTicks < DragonConfig.SHIFT_BURST_TICK) {
            // Pha 2 (3.0s): bay vòng tâm r=5.0 tốc độ khớp cuối Pha 1 + hút hạt xa vào người
            int chargeTick = shiftTicks - DragonConfig.SHIFT_APPROACH_TICKS;
            int chargeTotal = Math.max(1, DragonConfig.SHIFT_BURST_TICK - DragonConfig.SHIFT_APPROACH_TICKS);
            double p = chargeTick / (double) chargeTotal;

            shiftInnerAngle += shiftSweepSign * 0.072; // 5.0 * 0.072 = 0.36 b/t (nối liền Pha 1)
            Location hover = new Location(w,
                    shiftGroundCenter.getX() + Math.cos(shiftInnerAngle) * DragonConfig.SHIFT_INNER_RADIUS,
                    shiftApexLoc.getY() + Math.sin(p * Math.PI * 0.5) * 1.1,
                    shiftGroundCenter.getZ() + Math.sin(shiftInnerAngle) * DragonConfig.SHIFT_INNER_RADIUS);
            Vector tang = new Vector(
                    -Math.sin(shiftInnerAngle) * shiftSweepSign,
                    0,
                    Math.cos(shiftInnerAngle) * shiftSweepSign
            ).normalize();
            currFwd = flight.slerpDirection(currFwd, tang, Math.toRadians(12.0));
            moveMainWithPitch(hover, currFwd, (float) (20.0 * p), 0.38f);
            mount.syncUnridden(currPos);
            updateTrails(currPos, currFwd, true);

            stepAbsorbWisps(w, currPos, p, shiftOldElem, previewNext, chargeTick);
            if (chargeTick % 3 == 0) {
                vfx.spawnTelegraphSpiral(w, shiftGroundCenter, DragonConfig.SHIFT_RAIN_RADIUS, previewNext, chargeTick);
            }
            if (chargeTick == 1) {
                playSkyCue(shiftApexLoc, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.95f, 1.05f, 76.0, "warden_charge");
                debugAi("Shift P2 absorb start (3.0s) old=" + shiftOldElem.name() + " -> next=" + previewNext.name());
            } else if (chargeTick % 15 == 0) {
                playSkyCue(currPos, Sound.BLOCK_BEACON_AMBIENT, 0.65f, 0.9f + (float) p * 0.7f, 76.0, null);
            }
        } else if (shiftTicks <= DragonConfig.SHIFT_ORB_RISE_END_TICK) {
            // Pha 3a (0.5s): Đổi hệ + nâng lõi orb BlockDisplay lên +6 block
            if (shiftTicks == DragonConfig.SHIFT_BURST_TICK) {
                absorbWisps.clear();
                DragonElement committed = previewNext;
                if (!elementBag.isEmpty() && elementBag.peekFirst() == committed) {
                    elementBag.pollFirst();
                } else if (elementBag.isEmpty() || committed == shiftOldElem) {
                    committed = drawNextElement();
                }
                rotateElementBurst(currPos, 6.8, committed);
                spawnShiftOrbDisplay(w, currPos.clone().add(0, 1.8, 0), currentElement);
                activeRainHitMap = new HashMap<>();
                shiftTrackedEnemies.clear();

                owner.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(
                        "§d[Long Vương] " + shiftOldElem.getBadge() + " §7→ " + currentElement.getBadge() + " §f§lLõi Nguyên Tố!"));
                debugAi("Shift P3a burst+orb rise | elem=" + currentElement.name() + " | orbApexY=" + String.format("%.1f", shiftOrbApexLoc.getY()));
            }

            int riseTick = shiftTicks - DragonConfig.SHIFT_BURST_TICK;
            int riseTotal = Math.max(1, DragonConfig.SHIFT_ORB_RISE_END_TICK - DragonConfig.SHIFT_BURST_TICK);
            double rp = Math.min(1.0, riseTick / (double) riseTotal);
            double easeRp = flight.easeInOutQuad(rp);

            shiftInnerAngle += shiftSweepSign * 0.055;
            double underR = DragonConfig.SHIFT_INNER_RADIUS * (1.0 - 0.15 * easeRp);
            double underY = shiftApexLoc.getY() + 1.1 * (1.0 - easeRp);
            Location underLoc = new Location(w,
                    shiftGroundCenter.getX() + Math.cos(shiftInnerAngle) * underR,
                    underY,
                    shiftGroundCenter.getZ() + Math.sin(shiftInnerAngle) * underR);
            Vector tang = new Vector(
                    -Math.sin(shiftInnerAngle) * shiftSweepSign, 0, Math.cos(shiftInnerAngle) * shiftSweepSign
            ).normalize();
            currFwd = flight.slerpDirection(currFwd, tang, Math.toRadians(12.0));
            moveMainWithPitch(underLoc, currFwd, (float) (20.0 - 16.0 * easeRp), 0.36f);
            mount.syncUnridden(currPos);
            updateTrails(currPos, currFwd, true);

            Location orbPos = flight.lerpLocation(shiftApexLoc.clone().add(0, 1.8, 0), shiftOrbApexLoc, easeRp);
            if (shiftOrbDisplay != null && shiftOrbDisplay.isValid()) {
                shiftOrbDisplay.teleport(orbPos);
                float scale = (float) (0.45 + 1.55 * easeRp);
                updateOrbDisplayTransform(scale, shiftTicks * 0.22f, shiftTicks * 0.14f);
            }
            spawnOrbHalo(w, orbPos, currentElement, 0.9 + 1.25 * easeRp, 11);

            if (shiftTicks == DragonConfig.SHIFT_ORB_RISE_END_TICK) {
                fireUnifiedSkyBarrage(w, DragonConfig.SHIFT_RAIN_BOLT_COUNT);
            }
        } else {
            // Pha 3b (1.6s): Orb nổ xòe và thu dần trong lúc toàn bộ 18 tia đang rơi đồng loạt
            int beamElapsed = shiftTicks - DragonConfig.SHIFT_ORB_RISE_END_TICK;
            int beamTotal = Math.max(1, DragonConfig.SHIFT_ANIM_TICKS - DragonConfig.SHIFT_ORB_RISE_END_TICK);
            double bp = Math.min(1.0, beamElapsed / (double) beamTotal);

            shiftInnerAngle += shiftSweepSign * 0.05;
            Location hoverUnder = new Location(w,
                    shiftGroundCenter.getX() + Math.cos(shiftInnerAngle) * (DragonConfig.SHIFT_INNER_RADIUS * 0.85),
                    shiftApexLoc.getY(),
                    shiftGroundCenter.getZ() + Math.sin(shiftInnerAngle) * (DragonConfig.SHIFT_INNER_RADIUS * 0.85));
            Vector tang = new Vector(
                    -Math.sin(shiftInnerAngle) * shiftSweepSign, 0, Math.cos(shiftInnerAngle) * shiftSweepSign
            ).normalize();
            currFwd = flight.slerpDirection(currFwd, tang, Math.toRadians(12.0));
            moveMainWithPitch(hoverUnder, currFwd, (float) (-14.0 * Math.sin(bp * Math.PI)), 0.35f);
            mount.syncUnridden(currPos);
            updateTrails(currPos, currFwd, bp < 0.65);

            if (shiftOrbDisplay != null && shiftOrbDisplay.isValid()) {
                shiftOrbDisplay.teleport(shiftOrbApexLoc);
                float scale = bp < 0.25 ? (float) (2.0 + 0.55 * Math.sin(bp / 0.25 * Math.PI))
                        : (float) Math.max(0.08, 2.0 * (1.0 - (bp - 0.25) / 0.75));
                updateOrbDisplayTransform(scale, shiftTicks * 0.28f, shiftTicks * 0.18f);
            }
            spawnOrbHalo(w, shiftOrbApexLoc, currentElement, 2.3 * (1.0 - bp * 0.45), bp < 0.5 ? 12 : 4);
        }

        if (shiftTicks >= DragonConfig.SHIFT_ANIM_TICKS) {
            removeShiftOrb();
            absorbWisps.clear();
            shiftTrackedEnemies.clear();
            shiftNextElem = null;
            activeRainHitMap = null;
            brain.notifyActionFinished(Type.ELEMENT_SHIFT);
            afterElementShift();
        }
    }

    /** Hút luồng hạt thật từ bán kính 20..26 vào ngực rồng với gia tốc tăng dần ở đoạn cuối. */
    private void stepAbsorbWisps(World w, Location core, double p,
                                 DragonElement oldElem, DragonElement nextElem, int chargeTick) {
        int spawnPerTick = p < 0.33 ? 3 : (p < 0.82 ? 5 : 4);
        double minR = DragonConfig.SHIFT_ABSORB_MIN_RADIUS;
        double maxR = DragonConfig.SHIFT_ABSORB_MAX_RADIUS;
        double minY = shiftGroundCenter.getY() + 1.0;
        double maxY = core.getY() + 5.0;

        for (int i = 0; i < spawnPerTick; i++) {
            if (absorbWisps.size() >= DragonConfig.SHIFT_ABSORB_MAX_WISPS) break;
            double ang = rng.nextDouble() * Math.PI * 2.0;
            double r = minR + rng.nextDouble() * (maxR - minR);
            double y = minY + rng.nextDouble() * Math.max(4.0, maxY - minY);
            double swirl = (0.55 + rng.nextDouble() * 0.65) * shiftSweepSign;
            int life = 14 + rng.nextInt(5);
            boolean useNew = (p > 0.35 && rng.nextDouble() < Math.min(1.0, (p - 0.30) * 1.6));
            absorbWisps.add(new AbsorbWisp(ang, r, y, swirl, life, useNew));
        }

        Color oldCol = DragonConfig.primaryColor(oldElem);
        Color newCol = DragonConfig.primaryColor(nextElem);
        Color newSec = DragonConfig.secondaryColor(nextElem);

        absorbWisps.removeIf(wisp -> {
            wisp.age++;
            double u = Math.min(1.0, wisp.age / (double) wisp.lifeTicks);
            Color col = wisp.useNewElem ? newCol : oldCol;

            for (int seg = 0; seg < 2; seg++) {
                double su = Math.max(0.0, u - seg * 0.085);
                double pull = Math.pow(su, 2.2);
                double curR = wisp.startRadius * (1.0 - pull);
                double curAng = wisp.startAngle + wisp.swirlDelta * su;
                double curY = wisp.startY + (core.getY() - wisp.startY) * pull;
                Location pt = new Location(w,
                        core.getX() + Math.cos(curAng) * curR,
                        curY,
                        core.getZ() + Math.sin(curAng) * curR);
                float sz = seg == 0 ? 1.55f : 1.05f;
                vfx.spawnDust(w, pt, seg == 0 ? col : newSec, sz, 1, 0.03, 0.03, 0.03);
            }
            return wisp.age >= wisp.lifeTicks;
        });

        // Particle vanilla có animation co vào tâm + cột sáng mảnh dẫn mắt từ đất lên rồng
        w.spawnParticle(Particle.REVERSE_PORTAL, core, 6, 2.2, 1.8, 2.2, 0.15);
        if (chargeTick % 2 == 0) {
            double botY = shiftGroundCenter.getY() + 0.5;
            double topY = core.getY() - 1.5;
            for (int step = 0; step < 5; step++) {
                double py = botY + (topY - botY) * ((step + (chargeTick * 0.2 % 1.0)) / 5.0);
                vfx.spawnDust(w, new Location(w, shiftGroundCenter.getX(), py, shiftGroundCenter.getZ()),
                        p < 0.5 ? oldCol : newSec, 1.25f, 1, 0.12, 0.12, 0.12);
            }
        }
    }

    private void spawnShiftOrbDisplay(World w, Location loc, DragonElement elem) {
        removeShiftOrb();
        Material mat = pickShiftOrbMaterial(elem);
        shiftOrbDisplay = w.spawn(loc, BlockDisplay.class, bd -> {
            bd.setBlock(mat.createBlockData());
            bd.setBrightness(new Display.Brightness(15, 15));
            bd.setBillboard(Display.Billboard.FIXED);
            bd.setTeleportDuration(1);
            bd.setShadowRadius(0.0f);
            bd.setShadowStrength(0.0f);
        });
        updateOrbDisplayTransform(0.45f, 0f, 0f);
        trackTempEntity(shiftOrbDisplay);
    }

    private void updateOrbDisplayTransform(float scale, float yawRad, float pitchRad) {
        if (shiftOrbDisplay == null || !shiftOrbDisplay.isValid()) return;
        Quaternionf rot = new Quaternionf().rotateYXZ(yawRad, pitchRad, yawRad * 0.55f);
        Vector3f trans = rot.transform(new Vector3f(-scale * 0.5f, -scale * 0.5f, -scale * 0.5f));
        shiftOrbDisplay.setInterpolationDelay(0);
        shiftOrbDisplay.setInterpolationDuration(1);
        shiftOrbDisplay.setTransformation(new Transformation(
                trans,
                rot,
                new Vector3f(scale, scale, scale),
                new Quaternionf()
        ));
    }

    private static Material pickShiftOrbMaterial(DragonElement elem) {
        return switch (DragonConfig.resolveKind(elem)) {
            case FIRE -> Material.MAGMA_BLOCK;
            case ICE -> Material.BLUE_ICE;
            case WIND -> Material.WHITE_STAINED_GLASS;
            case EARTH -> Material.HONEYCOMB_BLOCK;
            case SPIRIT -> Material.CRYING_OBSIDIAN;
            case LIGHT -> Material.GLOWSTONE;
        };
    }

    private void removeShiftOrb() {
        if (shiftOrbDisplay != null) {
            if (shiftOrbDisplay.isValid()) shiftOrbDisplay.remove();
            shiftOrbDisplay = null;
        }
    }

    private void spawnOrbHalo(World w, Location orbLoc, DragonElement elem, double radius, int count) {
        Color mainCol = DragonConfig.primaryColor(elem);
        Color secCol = DragonConfig.secondaryColor(elem);
        for (int i = 0; i < count; i++) {
            double ang = rng.nextDouble() * Math.PI * 2.0;
            double elev = (rng.nextDouble() - 0.5) * Math.PI;
            double r = radius * (0.75 + rng.nextDouble() * 0.35);
            Location pt = orbLoc.clone().add(
                    Math.cos(elev) * Math.cos(ang) * r,
                    Math.sin(elev) * r,
                    Math.cos(elev) * Math.sin(ang) * r
            );
            if (i % 3 == 0) profile.spawnElementParticle(w, pt, elem, 1, 0.08, 0.08, 0.08, 0.02);
            else vfx.spawnDust(w, pt, i % 2 == 0 ? mainCol : secCol, 1.45f, 1, 0.06, 0.06, 0.06);
        }
    }

    private Location evalShiftSpiral(World w, double u) {
        double ss = u * u * (3.0 - 2.0 * u); // smoothstep: dr/du = 0 và dy/du = 0 ở cả 2 đầu
        double r = DragonConfig.SHIFT_INNER_RADIUS + (shiftStartRadius - DragonConfig.SHIFT_INNER_RADIUS) * (1.0 - ss);
        double ang = shiftStartAngle + shiftSweepSign * u * DragonConfig.SHIFT_CONE_SWEEP_RAD;
        double y = shiftStartY + (shiftApexLoc.getY() - shiftStartY) * ss;
        return new Location(w,
                shiftGroundCenter.getX() + Math.cos(ang) * r,
                y,
                shiftGroundCenter.getZ() + Math.sin(ang) * r);
    }

    private void buildShiftArcLut(World w) {
        shiftArcLut = new double[SHIFT_LUT_SAMPLES + 1];
        shiftArcLut[0] = 0.0;
        Location prev = evalShiftSpiral(w, 0.0);
        for (int i = 1; i <= SHIFT_LUT_SAMPLES; i++) {
            Location cur = evalShiftSpiral(w, i / (double) SHIFT_LUT_SAMPLES);
            shiftArcLut[i] = shiftArcLut[i - 1] + cur.distance(prev);
            prev = cur;
        }
        double total = Math.max(1e-4, shiftArcLut[SHIFT_LUT_SAMPLES]);
        for (int i = 1; i <= SHIFT_LUT_SAMPLES; i++) {
            shiftArcLut[i] /= total;
        }
    }

    private double sampleShiftLutParam(double targetFrac) {
        if (targetFrac <= 0.0) return 0.0;
        if (targetFrac >= 1.0) return 1.0;
        for (int i = 1; i <= SHIFT_LUT_SAMPLES; i++) {
            if (shiftArcLut[i] >= targetFrac) {
                double seg = Math.max(1e-6, shiftArcLut[i] - shiftArcLut[i - 1]);
                double alpha = (targetFrac - shiftArcLut[i - 1]) / seg;
                return ((i - 1) + alpha) / (double) SHIFT_LUT_SAMPLES;
            }
        }
        return 1.0;
    }

    private void fireUnifiedSkyBarrage(World w, int boltCount) {
        if (activeRainHitMap == null) return;

        List<LivingEntity> candidates = new ArrayList<>();
        for (LivingEntity le : combat.getNearbyEnemies(owner, shiftGroundCenter, DragonConfig.SHIFT_RAIN_RADIUS + 2.0)) {
            if (!shiftTrackedEnemies.contains(le.getUniqueId())) candidates.add(le);
        }
        Collections.shuffle(candidates, rng);

        vfx.spawnSphereBurst(w, shiftOrbApexLoc, 4.2, 28, DragonConfig.primaryColor(currentElement), 2.1f, currentElement);
        playSkyCue(shiftOrbApexLoc, Sound.ENTITY_GENERIC_EXPLODE, 0.95f, 1.25f, 80.0, "barrage_explode");
        playSkyCue(shiftOrbApexLoc, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.95f, 1.10f, 80.0, null);

        int maxTracked = Math.min(candidates.size(), Math.max(1, boltCount / 2));
        int untrackedCount = Math.max(1, boltCount - maxTracked);
        int tracked = 0;
        int ringIdx = 0;
        double baseAngOffset = rng.nextDouble() * Math.PI * 2.0;

        List<Location> targetPoints = new ArrayList<>(boltCount);
        for (int i = 0; i < boltCount; i++) {
            double x, z;
            // Giữ nguyên chống cháy sườn: tối đa 1 tia khóa thẳng mỗi quái / Dummy
            if (tracked < maxTracked) {
                LivingEntity chosen = candidates.get(tracked++);
                shiftTrackedEnemies.add(chosen.getUniqueId());
                double jA = rng.nextDouble() * Math.PI * 2.0;
                double jD = rng.nextDouble() * 0.55;
                x = chosen.getLocation().getX() + Math.cos(jA) * jD;
                z = chosen.getLocation().getZ() + Math.sin(jA) * jD;
            } else {
                boolean outerRing = (ringIdx % 2 == 0);
                double minR = outerRing ? 6.8 : 2.6;
                double maxR = outerRing ? DragonConfig.SHIFT_RAIN_RADIUS : 6.4;
                double ang = baseAngOffset + ringIdx * (Math.PI * 2.0 / untrackedCount) + (rng.nextDouble() - 0.5) * 0.24;
                ringIdx++;
                double rad = minR + rng.nextDouble() * (maxR - minR);
                x = shiftGroundCenter.getX() + Math.cos(ang) * rad;
                z = shiftGroundCenter.getZ() + Math.sin(ang) * rad;
            }
            double y = flight.findGroundY(w, x, shiftGroundCenter.getY() + 4.0, z);
            targetPoints.add(new Location(w, x, y, z));
        }

        // Trộn để tia khóa quái lẫn đều giữa pha mở màn và chuỗi mưa gối đầu
        Collections.shuffle(targetPoints, rng);

        int openingCount = Math.min(DragonConfig.SHIFT_RAIN_OPENING_BOLTS, boltCount);
        int tailCount = Math.max(1, boltCount - openingCount);
        int minTailDelay = Math.min(4, DragonConfig.SHIFT_RAIN_MAX_LAUNCH_JITTER);
        int maxTailDelay = Math.max(minTailDelay, DragonConfig.SHIFT_RAIN_MAX_LAUNCH_JITTER);
        int travelSpan = Math.max(1, DragonConfig.SHIFT_BOLT_TRAVEL_MAX_TICKS - DragonConfig.SHIFT_BOLT_TRAVEL_MIN_TICKS + 1);

        debugAi("Shift P3b CASCADE BARRAGE bolts=" + boltCount
                + " open=" + openingCount
                + " jitter=" + DragonConfig.SHIFT_RAIN_MAX_LAUNCH_JITTER + "t"
                + " untargetedEnemies=" + candidates.size());

        for (int k = 0; k < targetPoints.size(); k++) {
            int delay;
            if (k < openingCount) {
                delay = (k * 4) / Math.max(1, openingCount); // 6 tia đầu: 0, 0, 1, 2, 2, 3 ticks
            } else {
                int tailIdx = k - openingCount;
                delay = (tailCount == 1)
                        ? minTailDelay
                        : minTailDelay + Math.round((tailIdx / (float) (tailCount - 1)) * (maxTailDelay - minTailDelay));
            }
            int travel = DragonConfig.SHIFT_BOLT_TRAVEL_MIN_TICKS + rng.nextInt(travelSpan);
            boolean playImpactSound = (k % 2 == 0); // 9/18 tia phát tiếng rải đều suốt cả đợt mưa
            spawnUmbrellaBeam(w, shiftOrbApexLoc.clone(), targetPoints.get(k),
                    currentElement, activeRainHitMap, playImpactSound, delay, travel);
        }
    }

    private void spawnUmbrellaBeam(World w, Location p0, Location p3, DragonElement boltElem,
                                   Map<UUID, Integer> rainHits, boolean playSound,
                                   int launchDelay, int travelTicks) {
        Color mainCol = DragonConfig.primaryColor(boltElem);
        Color secCol = DragonConfig.secondaryColor(boltElem);

        Vector horiz = new Vector(p3.getX() - p0.getX(), 0, p3.getZ() - p0.getZ());
        double horizDist = horiz.length();
        Vector horizDir = horizDist > 1e-3 ? horiz.normalize() : new Vector(1, 0, 0);

        Location p1 = p0.clone()
                .add(horizDir.clone().multiply(Math.max(1.8, horizDist * 0.30)))
                .add(0, DragonConfig.SHIFT_BEAM_ARCH_HEIGHT, 0);
        Location p2 = new Location(w, p3.getX(), p3.getY() + (p0.getY() - p3.getY()) * 0.72, p3.getZ());
        int fadeTicks = Math.max(2, DragonConfig.SHIFT_BEAM_AFTERGLOW_TICKS);

        trackTask(new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                if (ended || !owner.isOnline() || !plugin.isEnabled() || !w.equals(world())) {
                    cancel();
                    return;
                }
                tick++;
                if (tick <= travelTicks) {
                    double prevT = (tick - 1) / (double) travelTicks;
                    double curT = tick / (double) travelTicks;
                    for (int s = 1; s <= 5; s++) {
                        double st = prevT + (curT - prevT) * (s / 5.0);
                        Location pt = cubicBezier(w, p0, p1, p2, p3, st);
                        w.spawnParticle(Particle.END_ROD, pt, 1, 0.03, 0.03, 0.03, 0.01);
                        vfx.spawnDust(w, pt, secCol, 1.75f, 1, 0.06, 0.06, 0.06);
                        vfx.spawnDust(w, pt, mainCol, 1.45f, 1, 0.08, 0.08, 0.08);
                    }
                    Location head = cubicBezier(w, p0, p1, p2, p3, curT);
                    profile.spawnElementParticle(w, head, boltElem, 2, 0.12, 0.12, 0.12, 0.02);

                    if (tick == travelTicks) {
                        vfx.spawnHeavyImpact(w, p3, boltElem, 0.80, false, false);
                        if (playSound) {
                            w.playSound(p3, boltElem.sound, 1.25f, 1.05f + rng.nextFloat() * 0.25f);
                        }
                        combat.dealElementalAoE(
                                DragonSession.this, p3,
                                DragonConfig.SHIFT_RAIN_IMPACT_RADIUS,
                                bombMult * DragonConfig.SHIFT_RAIN_BOLT_BOMB_RATIO,
                                boltElem, false, rainHits,
                                DragonConfig.SHIFT_RAIN_MAX_HITS_PER_TARGET,
                                DragonConfig.SHIFT_RAIN_SUBSEQUENT_MULT
                        );
                    }
                } else if (tick <= travelTicks + fadeTicks) {
                    if (tick % 2 == 0) {
                        for (int i = 0; i <= 10; i++) {
                            Location pt = cubicBezier(w, p0, p1, p2, p3, i / 10.0);
                            vfx.spawnDust(w, pt, mainCol, 1.15f, 1, 0.05, 0.05, 0.05);
                        }
                    }
                } else {
                    cancel();
                }
            }
        }.runTaskTimer(plugin, launchDelay, 1L));
    }

    private static Location cubicBezier(World w, Location p0, Location p1, Location p2, Location p3, double t) {
        double u = 1.0 - t;
        double b0 = u * u * u;
        double b1 = 3.0 * u * u * t;
        double b2 = 3.0 * u * t * t;
        double b3 = t * t * t;
        return new Location(w,
                b0 * p0.getX() + b1 * p1.getX() + b2 * p2.getX() + b3 * p3.getX(),
                b0 * p0.getY() + b1 * p1.getY() + b2 * p2.getY() + b3 * p3.getY(),
                b0 * p0.getZ() + b1 * p1.getZ() + b2 * p2.getZ() + b3 * p3.getZ());
    }

    private static Vector cubicBezierTangent(Location p0, Location p1, Location p2, Location p3, double t) {
        double u = 1.0 - t;
        double c0 = 3.0 * u * u;
        double c1 = 6.0 * u * t;
        double c2 = 3.0 * t * t;
        Vector v = new Vector(
                c0 * (p1.getX() - p0.getX()) + c1 * (p2.getX() - p1.getX()) + c2 * (p3.getX() - p2.getX()),
                c0 * (p1.getY() - p0.getY()) + c1 * (p2.getY() - p1.getY()) + c2 * (p3.getY() - p2.getY()),
                c0 * (p1.getZ() - p0.getZ()) + c1 * (p2.getZ() - p1.getZ()) + c2 * (p3.getZ() - p2.getZ()));
        return v.lengthSquared() > 1e-6 ? v.normalize() : new Vector(0, 0, 1);
    }

    private boolean canTriggerSpecialBANow(LivingEntity smart) {
        if (indoorMode || subBaUsedInRotation >= DragonConfig.MAX_SUB_BA_PER_ROTATION) return false;
        if (System.currentTimeMillis() - lastSubBaAt < DragonConfig.SUB_BA_CD_MS) return false;
        return smart.isValid() && !smart.isDead() && smart.getWorld().equals(world())
                && CombatManager.canTarget(owner, smart)
                && !combat.getStackedTargets(owner, DragonConfig.MAX_SBA_TARGETS).isEmpty();
    }

    private boolean tryTriggerSpecialBA(LivingEntity smart) {
        if (!canTriggerSpecialBANow(smart)) return false;
        List<LivingEntity> stack = combat.getStackedTargets(owner, DragonConfig.MAX_SBA_TARGETS);
        if (stack.isEmpty()) return false;

        lastSubBaAt = System.currentTimeMillis();
        subBaUsedInRotation++;
        state = DragonState.SPECIAL_BA;
        sbaTicks = 0;
        sbaBasePos = currPos.clone();
        sbaTargets = stack;
        world().playSound(currPos, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.8f, 1.35f);
        updateDragonName();
        return true;
    }

    private boolean canTriggerSubSkillNow(LivingEntity smart, double maxDist) {
        if (!indoorMode && specialUsedInRotation >= DragonConfig.MAX_SPECIAL_PER_ROTATION) return false;
        if (!smart.isValid() || smart.isDead() || !smart.getWorld().equals(world())) return false;
        if (smart.getLocation().distance(owner.getLocation()) > maxDist) return false;
        if (!CombatManager.canTarget(owner, smart)) return false;
        return System.currentTimeMillis() - lastSubSkillAt >= DragonConfig.SUB_SKILL_CD_MS;
    }

    boolean tryTriggerSubSkill(LivingEntity smart, double maxDist) {
        if (!canTriggerSubSkillNow(smart, maxDist)) return false;
        lastSubSkillAt = System.currentTimeMillis();
        if (!indoorMode) specialUsedInRotation++;
        beginElementSkill(smart);
        return true;
    }

    // [TẠM TẮT RỒNG CON]
    /*
    void prepareIndoorSingleSkill(LivingEntity target) {
        World w = world();
        skillTargetCenter = target.getLocation().clone();
        skillTargetCenter.setY(flight.findGroundY(w, skillTargetCenter.getX(), skillTargetCenter.getY() + 2.0, skillTargetCenter.getZ()));
        Vector dir = skillTargetCenter.toVector().subtract(owner.getLocation().toVector()).setY(0);
        skillDir = dir.lengthSquared() < 1e-4 ? new Vector(0, 0, 1) : dir.normalize();
        skillHitCounter = new HashMap<>();
    }
    */

    private void startElementShift() {
        World w = world();
        state = DragonState.ELEMENT_SHIFT;
        shiftTicks = 0;
        shiftOldElem = currentElement;
        shiftNextElem = peekNextElement();
        absorbWisps.clear();
        shiftTrackedEnemies.clear();
        activeRainHitMap = null;
        elementTimer = 0;

        shiftBaseLoc = (!indoorMode && currPos != null)
                ? currPos.clone()
                : owner.getLocation().clone().add(0, 2.8, 0);

        Location rawCenter = (orbitCenter != null && orbitCenter.getWorld().equals(w))
                ? orbitCenter.clone()
                : owner.getLocation().clone();
        LivingEntity smart = SummonPetManager.getSmartTarget(owner);
        if (smart != null && smart.isValid() && !smart.isDead()
                && smart.getWorld().equals(w)
                && smart.getLocation().distanceSquared(owner.getLocation()) <= 36.0 * 36.0) {
            Vector pull = smart.getLocation().toVector().subtract(rawCenter.toVector()).setY(0);
            double pullDist = pull.length();
            if (pullDist > DragonConfig.SHIFT_CENTER_MAX_PULL) {
                pull.multiply(DragonConfig.SHIFT_CENTER_MAX_PULL / pullDist);
            }
            rawCenter.add(pull);
        }

        double gY = flight.findGroundY(w, rawCenter.getX(), rawCenter.getY() + 3.0, rawCenter.getZ());
        shiftGroundCenter = new Location(w, rawCenter.getX(), gY, rawCenter.getZ());
        double apexY = Math.min(w.getMaxHeight() - 8.0,
                Math.max(gY + DragonConfig.SHIFT_APEX_HEIGHT, shiftBaseLoc.getY() + 8.0));
        shiftApexLoc = new Location(w, rawCenter.getX(), apexY, rawCenter.getZ());
        double orbY = Math.min(w.getMaxHeight() - 2.0, apexY + DragonConfig.SHIFT_ORB_OFFSET_Y);
        shiftOrbApexLoc = new Location(w, rawCenter.getX(), orbY, rawCenter.getZ());

        double dx = shiftBaseLoc.getX() - shiftGroundCenter.getX();
        double dz = shiftBaseLoc.getZ() - shiftGroundCenter.getZ();
        shiftStartRadius = Math.max(DragonConfig.SHIFT_INNER_RADIUS + 1.0, Math.hypot(dx, dz));
        shiftStartAngle = Math.atan2(dz, dx);
        shiftInnerAngle = shiftStartAngle;
        shiftStartY = shiftBaseLoc.getY();

        // Chọn chiều xoắn trùng chiều mũi rồng hiện tại để tuyệt đối không ankle-break
        double tangX = -Math.sin(shiftStartAngle);
        double tangZ = Math.cos(shiftStartAngle);
        shiftSweepSign = (currFwd.getX() * tangX + currFwd.getZ() * tangZ) >= 0.0 ? 1.0 : -1.0;

        buildShiftArcLut(w);

        playSkyCue(shiftBaseLoc, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.80f, 0.80f, 72.0, null);
        debugAi("Shift START | old=" + shiftOldElem.name() + " next=" + shiftNextElem.name()
                + " | startR=" + String.format("%.1f", shiftStartRadius)
                + " startAng=" + String.format("%.1f", Math.toDegrees(shiftStartAngle)) + "°"
                + " sign=" + (shiftSweepSign > 0 ? "+CW" : "-CCW")
                + " | y=" + String.format("%.1f", shiftStartY) + "->" + String.format("%.1f", apexY)
                + " orbY=" + String.format("%.1f", orbY));
        updateDragonName();
    }

    private void rotateElementBurst(Location center, double radius, DragonElement targetElem) {
        currentElement = targetElem;
        vfx.spawnSphereBurst(world(), center, radius, indoorMode ? 24 : 42,
                DragonConfig.primaryColor(currentElement), indoorMode ? 1.8f : 2.6f, currentElement);
        if (!indoorMode) {
            world().spawnParticle(Particle.FIREWORK, center, 28, 2.0, 1.5, 2.0, 0.24);
            playSkyCue(center, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1.0f, 0.85f, 76.0, "shift_burst");
            playSkyCue(center, Sound.BLOCK_END_PORTAL_SPAWN, 0.55f, 1.35f, 76.0, null);
            playSkyCue(center, currentElement.sound, 0.95f, 1.15f, 76.0, null);
        } else {
            world().playSound(center, currentElement.sound, 1.0f, 1.2f);
        }
        updateDragonName();
        owner.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                TextComponent.fromLegacyText("§d[Long Vương] §7Chuyển nguyên tố: " + currentElement.getBadge()));
    }

    void afterElementShift() {
        elementTimer = 0;
        subBaUsedInRotation = 0;
        specialUsedInRotation = 0;
        long now = System.currentTimeMillis();
        lastSubSkillAt = now - DragonConfig.SUB_SKILL_CD_MS + 2_000L;
        lastSubBaAt = now - DragonConfig.SUB_BA_CD_MS + 4_500L;
        beginShiftRejoin();
    }

    private void beginShiftRejoin() {
        if (indoorMode) { finishSkill(); return; }
        state = DragonState.REJOIN_ORBIT;
        rejoinTicks = 0;
        rejoinTotalTicks = DragonConfig.SHIFT_REJOIN_TICKS;
        rejoinFromShift = true;
        orbitDirSign = shiftSweepSign;
        rejoinStartPos = currPos.clone();
        rejoinStartCenter = (shiftGroundCenter != null && shiftGroundCenter.getWorld().equals(world()))
                ? shiftGroundCenter.clone()
                : owner.getLocation().clone();
        rejoinStartRadius = Math.hypot(
                rejoinStartPos.getX() - rejoinStartCenter.getX(),
                rejoinStartPos.getZ() - rejoinStartCenter.getZ());
        rejoinStartAngle = Math.atan2(
                rejoinStartPos.getZ() - rejoinStartCenter.getZ(),
                rejoinStartPos.getX() - rejoinStartCenter.getX());
        rejoinAngle = rejoinStartAngle;
        rejoinStartY = rejoinStartPos.getY();
        rejoinStartOmega = shiftSweepSign * 0.05;

        LivingEntity smart = SummonPetManager.getSmartTarget(owner);
        orbitCenter = (smart != null && smart.isValid() && !smart.isDead() && smart.getWorld().equals(world()))
                ? smart.getLocation().clone()
                : owner.getLocation().clone();
        orbitAngle = rejoinAngle;
        updateDragonName();
    }

    private void beginElementSkill(LivingEntity target) {
        World w = world();
        activeSkill = DragonElementSkillRegistry.get(DragonConfig.resolveKind(currentElement));
        skillTargetCenter = target.getLocation().clone();
        skillTargetCenter.setY(flight.findGroundY(w, skillTargetCenter.getX(), skillTargetCenter.getY() + 2.0, skillTargetCenter.getZ()));

        Location origin = (!indoorMode && currPos != null) ? currPos : owner.getLocation();
        Vector dir = skillTargetCenter.toVector().subtract(origin.toVector()).setY(0);
        if (dir.lengthSquared() < 1e-4) dir = currFwd.clone().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        skillDir = dir.normalize();
        Vector side = skillDir.clone().crossProduct(new Vector(0, 1, 0)).normalize();

        skillStartPos = currPos != null ? currPos.clone() : owner.getLocation().clone().add(0, DragonConfig.CRUISE_HEIGHT, 0);
        double maxY = w.getMaxHeight() - 6.0;

        // [TẠM TẮT RỒNG CON]
        /*
        if (indoorMode) {
            double h = Math.min(flight.findCeilingY(w, skillTargetCenter.getX(), skillTargetCenter.getY(), skillTargetCenter.getZ(), 6.5) - 0.8, skillTargetCenter.getY() + 3.8);
            skillStagingPos = new Location(w, skillTargetCenter.getX(), h, skillTargetCenter.getZ());
            skillDashEndPos = skillTargetCenter.clone().add(skillDir.clone().multiply(8.0));
            skillDashEndPos.setY(h);
        } else {
        */
        skillStagingPos = activeSkill.computeStagingPos(this, skillTargetCenter, skillDir, side, maxY);
        skillDashEndPos = skillTargetCenter.clone().add(skillDir.clone().multiply(13.0));
        skillDashEndPos.setY(Math.min(maxY, skillTargetCenter.getY() + 10.5));
        // }
        skillApproachTicks = 0; skillWindupTicks = 0; skillExecTicks = 0; skillHitCounter = new HashMap<>();
        state = DragonState.SKILL_APPROACH;
        updateDragonName();
        // [TẠM TẮT RỒNG CON]
        // String label = indoorMode ? "Bầy Ấu Long đồng kích!" : activeSkill.displayName() + "!";
        // owner.spigot().sendMessage(ChatMessageType.ACTION_BAR,
        //         TextComponent.fromLegacyText((indoorMode ? "§e[Ấu Long] " : currentElement.getBadge() + " ") + "§f§l" + label));
        String label = activeSkill.displayName() + "!";
        owner.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                TextComponent.fromLegacyText(currentElement.getBadge() + " §f§l" + label));
    }

//    public void enterAscendBurstWarning() {
//        enterAscendBurstWarning(false);
//    }

    public void enterAscendBurstWarning(boolean manualRecast) {
        if (state == DragonState.ASCEND_BURST_WARNING || ended) return;
        if (manualRecast && state == DragonState.SUMMON_ARRIVAL) {
            owner.sendMessage("§6§l[Long Vương] §7Chờ Long Vương giáng lâm xong mới có thể kích nổ sớm!");
            return;
        }
        int remainingTicks = Math.max(0, maxTicks - elapsedTicks);
        double remainingSec = remainingTicks / 20.0;
        double earlyBonus = (remainingTicks <= DragonConfig.ASCEND_WARNING_TICKS)
                ? 0.0
                : Math.min(DragonConfig.MAX_EARLY_DETONATE_BONUS,
                remainingSec * DragonConfig.EARLY_DETONATE_BONUS_PER_SEC);
        this.detonateDiveMult = this.diveMult * (1.0 + earlyBonus);

        if (earlyBonus > 0.0 && owner.isOnline()) {
            String capTag = earlyBonus >= DragonConfig.MAX_EARLY_DETONATE_BONUS - 1e-6 ? " §8(Tối đa)" : "";
            owner.sendMessage("§6§l[Long Vương] §cKích nổ sớm! §7Còn §e" + String.format("%.1f", remainingSec)
                    + "s §7→ Tăng §c+" + Math.round(earlyBonus * 100.0) + "% §7ST Thiên Giáng" + capTag + "!");
        }

        if (state == DragonState.MOUNTED) mount.ejectOwnerSafely(100, 6_000L);
        brain.forceFinisher();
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
            brain.notifyPlayerOverride(Type.LANDED_HOLD, "recall");
            cancelCurrentAttacks();
            // [TẠM TẮT RỒNG CON]
            // owner.sendMessage(indoorMode ? "§6§l[Tiểu Long Vương] §fĐã ngừng công kích và tụ về bên chủ. §7(Shift + Chuột phải để tái chiến)"
            //         : "§6§l[Long Vương] §fĐã hạ cánh gần bạn! §7(Chuột phải để cưỡi | Shift + Chuột phải để bay lên)");
            owner.sendMessage("§6§l[Long Vương] §fĐã hạ cánh gần bạn! §7(Chuột phải để cưỡi | Shift + Chuột phải để bay lên)");
            owner.playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.2f);
        } else {
            brain.resumeCombatFromOverride();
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
        brain.notifyPlayerOverride(Type.MOUNTED, "mount");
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
            brain.resumeCombatFromOverride();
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
        pendingSummonerClass = null;
        if (controllerTask != null) controllerTask.cancel();
        subTasks.forEach(BukkitTask::cancel);
        subTasks.clear();
        removeShiftOrb();
        absorbWisps.clear();
        shiftTrackedEnemies.clear();
        activeRainHitMap = null;
        tempEntities.forEach(e -> { if (e.isValid()) e.remove(); });
        tempEntities.clear();
        vfx.clearTrails();
        elementBag.clear();
        brain.clear();

        // [TẠM TẮT RỒNG CON]
        // indoor.cleanup();
        mount.removeSeat();
        if (mainDragon != null && mainDragon.getBukkitDragon().isValid()) mainDragon.getBukkitDragon().remove();
        miniDragons.forEach(m -> { if (m.getBukkitDragon().isValid()) m.getBukkitDragon().remove(); });
        miniDragons.clear();
        // [TẠM TẮT RỒNG CON]
        // miniPhantoms.forEach(p -> { if (p.isValid()) p.remove(); });
        // miniPhantoms.clear();
        // indoorOvercapStacks = 0;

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
            onApplyRealCooldown.accept(owner);
        } else {
            owner.removeMetadata("CD_" + DragonConfig.SKILL_ID, plugin);
        }
        if (onSessionClosed != null) onSessionClosed.run();
    }

    private void cancelCurrentAttacks() {
        sbaTargets.clear();
        skillHitCounter.clear();
        baTimer = 0;
        skillApproachTicks = 0;
        skillWindupTicks = 0;
        skillExecTicks = 0;
        shiftTicks = 0;
        shiftNextElem = null;
        activeRainHitMap = null;
        absorbWisps.clear();
        shiftTrackedEnemies.clear();
        rejoinFromShift = false;
        removeShiftOrb();
    }

    private void recordMainMotion(Location nextPos) {
        if (currPos != null && currPos.getWorld() != null && nextPos.getWorld() != null
                && currPos.getWorld().equals(nextPos.getWorld())) {
            Vector delta = nextPos.toVector().subtract(currPos.toVector());
            if (delta.lengthSquared() <= 36.0) {
                lastMoveVel = lastMoveVel.multiply(0.45).add(delta.multiply(0.55));
                lastMoveTick = elapsedTicks;
            }
        }
    }

    private static Vector dirFromHorizAndPitch(Vector horizDir, float pitchDeg) {
        Vector flat = (horizDir != null) ? horizDir.clone().setY(0) : new Vector(0, 0, 1);
        if (flat.lengthSquared() < 1e-6) flat = new Vector(0, 0, 1);
        flat.normalize();
        double pitchRad = Math.toRadians(Math.max(-89.0, Math.min(89.0, pitchDeg)));
        double cos = Math.cos(pitchRad);
        return new Vector(flat.getX() * cos, Math.sin(pitchRad), flat.getZ() * cos).normalize();
    }

    private void updateDragonName() {
        // [TẠM TẮT RỒNG CON]
        /*
        if (indoorMode) {
            indoor.updateNames(this);
            return;
        }
        */
        if (mainDragon == null || !mainDragon.getBukkitDragon().isValid()) return;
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
    // [TẠM TẮT RỒNG CON]
    @Override public int miniCount() { return miniCount; }
    // @Override public int miniCount() { return indoorMode ? miniPhantoms.size() : miniCount; }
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
    // [TẠM TẮT RỒNG CON]
    // List<Phantom> miniPhantoms() { return miniPhantoms; }
    @Override public DragonFlightController flight() { return flight; }
    @Override public DragonVfxRenderer vfx() { return vfx; }
    @Override public DragonCombatService combat() { return combat; }
    @Override public void trackTask(BukkitTask t) { subTasks.add(t); }
    @Override public void trackTempEntity(Entity e) { tempEntities.add(e); }

    @Override public void moveMainSmooth(Location pos, Vector lookDir, float rotLerp) {
        if (mainDragon == null) return;
        recordMainMotion(pos);
        if (lookDir != null && lookDir.lengthSquared() > 1e-6 && lookDir != currFwd) {
            double blend = Math.max(0.15, Math.min(1.0, rotLerp));
            currFwd = flight.slerpDirection(currFwd, lookDir, Math.toRadians(Math.max(14.0, Math.min(60.0, blend * 75.0))));
        }
        float[] yp = flight.stepSmoothAngles(lookDir, rotLerp);
        mainDragon.applyPose(pos.getX(), pos.getY(), pos.getZ(), yp[0], yp[1]);
        currPos = pos.clone();
    }
    @Override public void moveMainWithPitch(Location pos, Vector horizDir, float pitch, float rotLerp) {
        if (mainDragon == null) return;
        recordMainMotion(pos);
        Vector desired = dirFromHorizAndPitch(horizDir, pitch);
        double blend = Math.max(0.20, Math.min(1.0, rotLerp));
        currFwd = flight.slerpDirection(currFwd, desired, Math.toRadians(Math.max(14.0, Math.min(60.0, blend * 75.0))));
        float[] yp = flight.stepWithExplicitPitch(horizDir, pitch, rotLerp);
        mainDragon.applyPose(pos.getX(), pos.getY(), pos.getZ(), yp[0], yp[1]);
        currPos = pos.clone();
    }
    @Override public void updateTrails(Location center, Vector fwd, boolean intense) {
        vfx.updateTrailsAndAura(world(), center, fwd, currentElement, elapsedTicks, flight.getLastYawDelta(), intense);
    }
    @Override public void finishSkill() {
        // [TẠM TẮT RỒNG CON]
        // if (indoorMode) { state = DragonState.COMBAT_AIR; updateDragonName(); return; }
        brain.notifyActionFinished(Type.ELEMENT_SKILL);
        if (currPos == null) {
            currPos = owner.getLocation().clone().add(0, DragonConfig.CRUISE_HEIGHT, 0);
        }
        World w = world();
        state = DragonState.REJOIN_ORBIT;
        rejoinTicks = 0;
        rejoinFromShift = false;
        rejoinStartPos = currPos.clone();

        LivingEntity smart = SummonPetManager.getSmartTarget(owner);
        boolean hasTarget = smart != null && smart.isValid() && !smart.isDead()
                && smart.getWorld().equals(w) && CombatManager.canTarget(owner, smart);
        orbitCenter = hasTarget ? smart.getLocation().clone() : owner.getLocation().clone();

        double r = DragonConfig.ORBIT_RADIUS;
        Vector fromCenter = rejoinStartPos.toVector().subtract(orbitCenter.toVector()).setY(0);
        double startDist = fromCenter.length();
        Vector flatFwd = currFwd.clone().setY(0);
        if (flatFwd.lengthSquared() < 1e-4) {
            flatFwd = (startDist > 1e-2) ? fromCenter.clone().normalize() : new Vector(0, 0, 1);
        } else {
            flatFwd.normalize();
        }
        rejoinStartFwd = (currFwd.lengthSquared() > 1e-4) ? currFwd.clone().normalize() : flatFwd.clone();

        double actualSpeed = (elapsedTicks - lastMoveTick <= 2) ? lastMoveVel.length() : 0.0;
        double entrySpeed = Math.max(0.32, Math.min(0.95, actualSpeed));
        double vOrbit = Math.max(0.45, r * ORBIT_OMEGA_MAG);

        if (startDist < r * 0.55) {
            double fwdAng = Math.atan2(flatFwd.getZ(), flatFwd.getX());
            rejoinGoalAngle = fwdAng + orbitDirSign * 0.45;
        } else {
            double curAng = Math.atan2(fromCenter.getZ(), fromCenter.getX());
            Vector ccwTang = new Vector(-Math.sin(curAng), 0, Math.cos(curAng));
            double align = flatFwd.dot(ccwTang);
            orbitDirSign = (align >= 0.0) ? 1.0 : -1.0;
            double lead = (Math.abs(align) > 0.65) ? 0.65 : 0.85;
            rejoinGoalAngle = curAng + orbitDirSign * lead;
        }
        orbitAngle = rejoinGoalAngle;

        Location initGoal = flight.computeOrbitPoint(w, orbitCenter, rejoinGoalAngle);
        double chord = rejoinStartPos.distance(initGoal);
        int baseMin = Math.max(18, Math.min(24, DragonConfig.REJOIN_ORBIT_TICKS));
        rejoinTotalTicks = Math.max(baseMin, Math.min(36, (int) Math.round((chord * 1.15) / Math.max(0.50, vOrbit))));

        rejoinStartHandle = Math.max(2.2, Math.min(Math.max(2.5, chord * 0.42), (entrySpeed * rejoinTotalTicks) / 3.0));
        rejoinEndHandle = Math.max(2.5, (vOrbit * rejoinTotalTicks) / 3.0);

        if (DragonConfig.DEBUG_AI_LOG) {
            debugAi("REJOIN START | startDist=" + String.format("%.1f", startDist)
                    + " | actualSpd=" + String.format("%.2f", actualSpeed)
                    + " | entrySpd=" + String.format("%.2f", entrySpeed)
                    + " | dirSign=" + (orbitDirSign > 0 ? "+CCW" : "-CW")
                    + " | ticks=" + rejoinTotalTicks
                    + " | chord=" + String.format("%.1f", chord));
        }
        updateDragonName();
    }

    DragonState getState() { return state; }
    int getElapsedTicks() { return elapsedTicks; }
    int getRemainingSeconds() { return Math.max(0, (maxTicks - elapsedTicks) / 20); }
    int getLevel() { return level; }
    double getBaImpactMult() { return baImpactMult; }
    double getBaPoolMult() { return baPoolMult; }
    void enterSkillExecute() { state = DragonState.SKILL_EXECUTE; skillExecTicks = 0; }
    void enterCombatAirAfterArrival() {
        state = DragonState.COMBAT_AIR;
        orbitDirSign = 1.0;
        baTimer = baCdTicks / 2;
        elementTimer = 0;
        subBaUsedInRotation = 0;
        specialUsedInRotation = 0;
        long now = System.currentTimeMillis();
        lastSubSkillAt = now - DragonConfig.SUB_SKILL_CD_MS + 2_500L;
        lastSubBaAt = now - DragonConfig.SUB_BA_CD_MS + 4_500L;
        if (!indoorMode && currPos != null) {
            if (arrivalFlybyCenter != null && arrivalFlybyCenter.getWorld().equals(world())) {
                orbitCenter = arrivalFlybyCenter.clone();
                orbitAngle = arrivalExitAngle;
            } else {
                orbitCenter = owner.getLocation().clone();
                orbitAngle = Math.atan2(currPos.getZ() - orbitCenter.getZ(), currPos.getX() - orbitCenter.getX());
            }
        }
        updateDragonName();
    }
    private boolean spawnMainDragonAtRift() {
        Location sp = arrP1Start.clone();
        float[] yp = flight.rawDragonYawPitch(currFwd);
        sp.setYaw(yp[0]);
        sp.setPitch(yp[1]);

        mainDragon = PuppetEnderDragon.spawn(plugin, sp, owner.getUniqueId().toString(), 1.0);
        if (mainDragon == null) return false;
        mainDragon.initVirtualHealth(DEFAULT_VIRTUAL_MAX_HP);
        mount.spawnSeat(sp);
        lockEntityId = mainDragon.getBukkitDragon().getUniqueId();
        lockIdMap.put(lockEntityId, this);
        if (pendingSummonerClass != null) {
            pendingSummonerClass.registerPet(lockEntityId, lockManaAmount, rpgOwner, "Thượng Cổ Long Vương");
            pendingSummonerClass = null;
        }
        updateDragonName();

        playSkyCue(arrivalRiftCenter, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.90f, 0.72f, 85.0, "rift_spawn_growl");
        playSkyCue(arrivalRiftCenter, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.75f, 0.70f, 85.0, null);
        debugAi("Arrival DRAGON SPAWNED at t=" + arrivalTicks + " | pos=" + String.format("%.1f, %.1f, %.1f",
                sp.getX(), sp.getY(), sp.getZ()));
        return true;
    }
    void setCombatAirImmediate() { state = DragonState.COMBAT_AIR; updateDragonName(); }
    boolean isBaReady() { return baTimer >= baCdTicks; }
    void consumeBaShot(int resetTo) { baTimer = resetTo; }
    boolean toggleMountCruise() { return mount.toggleCruise(); }
    boolean isMainDragon(Entity root) { return mainDragon != null && mainDragon.getBukkitDragon().equals(root); }
    boolean isSeat(Entity e) { return mount.getSeat() != null && mount.getSeat().equals(e); }
    public boolean isMountedState() { return state == DragonState.MOUNTED; }

    // [TẠM TẮT RỒNG CON]
    /*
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
            p.setFireTicks(0);
            p.setShouldBurnInDay(false);
            p.setVisualFire(false);
            p.setGlowing(false);
            p.setCustomNameVisible(true);
            p.setMetadata(DragonConfig.META_DRAGON_ULT,
                    new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        });
        AttributeInstance scaleAttr = phantom.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(Math.max(0.0625, Math.min(16.0, DragonConfig.MINI_DRAGON_SCALE)));
        }
        return phantom;
    }
    */
    private void playSkyCue(Location sourceLoc, Sound sound, float baseVol, float pitch, double maxRange, String logTag) {
        World w = sourceLoc.getWorld();
        if (w == null) return;
        for (Player p : w.getPlayers()) {
            double dist = p.getLocation().distance(sourceLoc);
            if (dist > maxRange) continue;
            float falloff = (float) Math.max(0.30, 1.0 - (dist / maxRange) * 0.65);
            float gain = Math.min(1.0f, baseVol * falloff);
            p.playSound(p.getLocation(), sound, SoundCategory.MASTER, gain, pitch);
            if (logTag != null && DragonConfig.DEBUG_AI_LOG && p.equals(owner)) {
                debugAi("SFX " + logTag + " | dist=" + String.format("%.1f", dist)
                        + " | gain=" + String.format("%.2f", gain));
            }
        }
    }
}