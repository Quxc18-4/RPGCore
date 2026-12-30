package vn.minecraft.rPGCore.classes.impl.bard;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.*;

public class BardClass extends RPGClass {

    // Hằng số Metadata Keys dựa theo GDD
    public static final String META_VALOR_BUFF = "Bard_Valor_Buff";
    public static final String META_AEGIS_BUFF = "Bard_Aegis_Buff";
    public static final String META_GLOOM_DEBUFF = "Bard_Gloom_Debuff";
    public static final String META_DISSONANCE_DEBUFF = "Bard_Dissonance_Debuff";
    public static final String META_SIPHON_MARK = "Bard_Siphon_Mark";

    private static final String META_OVERTONE_ACTIVE = "BARD_OVERTONE_ACTIVE";
    private static final String META_TONE_COUNT = "BARD_TONE_COUNT";
    private static final String META_SHARP_ATTACK = "BARD_SHARP_ATTACK";
    public static final String META_UPBEAT_BUFF = "BARD_UPBEAT_BUFF";
    private static final String META_GHOST_BLOCKER = "Ghost_L_Blocker";

    // Modifier tĩnh tránh nhân bản khi khởi tạo lại BardClass
    private static final CombatManager.ICombatModifier VALOR_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity target) {
            return (attacker != null && attacker.hasMetadata(META_VALOR_BUFF)) ? 0.20 : 0.0;
        }
    };

    private static final CombatManager.ICombatModifier AEGIS_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
            return (victim != null && victim.hasMetadata(META_AEGIS_BUFF)) ? 0.12 : 0.0;
        }
    };

    private static final CombatManager.ICombatModifier GLOOM_DISSONANCE_MODIFIER = new CombatManager.ICombatModifier() {
        @Override
        public double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity target) {
            return (attacker != null && attacker.hasMetadata(META_GLOOM_DEBUFF)) ? -0.10 : 0.0;
        }

        @Override
        public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
            return (victim != null && victim.hasMetadata(META_DISSONANCE_DEBUFF)) ? -0.15 : 0.0;
        }
    };

    private final Random random = new Random();
    private final Sound[] BARD_INSTRUMENTS = {
            Sound.BLOCK_NOTE_BLOCK_GUITAR,
            Sound.BLOCK_NOTE_BLOCK_FLUTE,
            Sound.BLOCK_NOTE_BLOCK_CHIME,
            Sound.BLOCK_NOTE_BLOCK_BELL,
            Sound.BLOCK_NOTE_BLOCK_XYLOPHONE,
            Sound.BLOCK_NOTE_BLOCK_HARP
    };

    private final Map<UUID, Long> siphonHealCooldowns = new HashMap<>();
    private final Map<UUID, Long> nextAttackTime = new HashMap<>();

    public BardClass(String id, String displayName, Material icon, List<String> description,
                     double maxHealth, double maxResource, ResourceType resourceType,
                     double regenRate, boolean isEnchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, isEnchanted);

        this.moveSpeedCap = 600.0;
        this.effectResistCap = 100.0;

        registerModifierIfAbsent(VALOR_MODIFIER);
        registerModifierIfAbsent(AEGIS_MODIFIER);
        registerModifierIfAbsent(GLOOM_DISSONANCE_MODIFIER);
    }

    private static void registerModifierIfAbsent(CombatManager.ICombatModifier modifier) {
        if (!CombatManager.combatModifiers.contains(modifier)) {
            CombatManager.registerCombatModifier(modifier);
        }
    }

    private void pruneExpiredMapEntries(Map<UUID, Long> map, long expireBefore) {
        if (map.size() <= 64) return;
        map.entrySet().removeIf(entry -> {
            UUID id = entry.getKey();
            Long ts = entry.getValue();
            if (id == null || ts == null || ts < expireBefore) return true;
            Player p = Bukkit.getPlayer(id);
            return p == null || !p.isOnline();
        });
    }

    private void applyBardSkillDamage(Player player, LivingEntity target, double dmg) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player == null || target == null || !Double.isFinite(dmg)) return;
        boolean alreadyBlocked = player.hasMetadata(META_GHOST_BLOCKER);
        if (!alreadyBlocked) {
            player.setMetadata(META_GHOST_BLOCKER, new FixedMetadataValue(core, true));
        }
        try {
            CombatManager.applySkillDamage(player, target, dmg);
        } finally {
            if (!alreadyBlocked) {
                player.removeMetadata(META_GHOST_BLOCKER, core);
            }
        }
    }

    private Vector safeNormalize(Vector vec, Vector fallback) {
        if (vec != null && vec.lengthSquared() >= 1.0E-6) {
            return vec.normalize();
        }
        if (fallback != null && fallback.lengthSquared() >= 1.0E-6) {
            return fallback.clone().normalize();
        }
        return new Vector(0, 0, 1);
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (stats == null || rpgPlayer == null) return;
        Player player = rpgPlayer.getBukkitPlayer();

        // Nội tại khởi đầu của Bard (Positioning & Resist)
        stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + 20.0);
        stats.put("Kháng hiệu ứng", stats.getOrDefault("Kháng hiệu ứng", 0.0) + 15.0);

        if (player != null) {
            // LÕI 5: BỘI ÂM (OVERTONE)
            if (player.hasMetadata(META_OVERTONE_ACTIVE)
                    && player.hasMetadata(META_TONE_COUNT)
                    && !player.getMetadata(META_TONE_COUNT).isEmpty()) {
                int toneCount = player.getMetadata(META_TONE_COUNT).get(0).asInt();
                if (toneCount > 0) {
                    stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + (20.0 * toneCount));
                    stats.put("Kháng hiệu ứng", stats.getOrDefault("Kháng hiệu ứng", 0.0) + (15.0 * toneCount));
                }
            }

            // ÂM SẮC (SHARP TONE) - Xuyên Thấu
            if (player.hasMetadata(META_SHARP_ATTACK)) {
                stats.put("Tỉ lệ xuyên giáp", stats.getOrDefault("Tỉ lệ xuyên giáp", 0.0) + 10.0);
                stats.put("Tỉ lệ xuyên kháng phép", stats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0) + 10.0);
            }

            // GIAI ĐIỆU DỒN DẬP (UPBEAT)
            if (player.hasMetadata(META_UPBEAT_BUFF)) {
                stats.put("Tốc độ đánh", stats.getOrDefault("Tốc độ đánh", 0.0) + 15.0);
                stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + 30.0);
            }
        }

        super.applyPassiveBonusStats(rpgPlayer, stats);
    }

    // ==========================================
    // HOOK SỰ KIỆN TẤN CÔNG (ON ATTACK LANDED)
    // ==========================================
    @Override
    public void onAttackLanded(Player attacker, LivingEntity target) {
        if (attacker == null || target == null) return;
        RPGCore core = RPGCore.getInstance();
        if (core == null || core.getPlayerManager() == null) return;

        if (target.hasMetadata(META_SIPHON_MARK)) {
            long currentTime = System.currentTimeMillis();
            pruneExpiredMapEntries(siphonHealCooldowns, currentTime - 60000L);
            long lastHealTime = siphonHealCooldowns.getOrDefault(attacker.getUniqueId(), 0L);

            RPGPlayer rpgAttacker = core.getPlayerManager().getRPGPlayer(attacker.getUniqueId());
            if (rpgAttacker != null) {
                if (currentTime - lastHealTime >= 200L) {
                    double maxHp = rpgAttacker.getTotalMaxHealth();
                    double healAmount = maxHp * 0.005; // 0.5% Max HP
                    rpgAttacker.heal(healAmount);
                    attacker.getWorld().spawnParticle(Particle.HEART, attacker.getLocation().add(0, 1, 0), 1, 0.3, 0.3, 0.3, 0);
                    siphonHealCooldowns.put(attacker.getUniqueId(), currentTime);
                }

                // LÕI 2: NHỊP ĐIỆU DỒN DẬP (Đánh trúng giảm 0.5s hồi chiêu kỹ năng)
                if (rpgAttacker.getSkillData() != null
                        && rpgAttacker.getSkillData().getSkillLevel("BARD_CORE_2") > 0
                        && rpgAttacker.getSkillData().getSkills() != null) {
                    for (String skillId : rpgAttacker.getSkillData().getSkills().keySet()) {
                        String cdKey = "CD_" + skillId;
                        if (attacker.hasMetadata(cdKey) && !attacker.getMetadata(cdKey).isEmpty()) {
                            long currentExpire = attacker.getMetadata(cdKey).get(0).asLong();
                            if (currentExpire > currentTime) {
                                attacker.setMetadata(cdKey, new FixedMetadataValue(core, Math.max(currentTime, currentExpire - 500L)));
                            }
                        }
                    }
                }
            }
        }
    }

    @Override
    public boolean performMeleeAttack(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, ItemStack weapon) {
        this.onLeftClick(attacker, rpgAttacker, weapon);
        return false;
    }

    // ==========================================
    // PHÂN LUỒNG 1 CỬA (SINGLE ENTRY POINT)
    // ==========================================
    @Override
    public boolean onLeftClick(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null) return false;
        RPGCore core = RPGCore.getInstance();
        if (core == null) return false;

        boolean isMaestro = player.hasMetadata(vn.minecraft.rPGCore.skills.bard.MaestroState.ACTIVE_META);
        if (isMaestro && tryExecuteMaestroSpecialAttack(player, rpgPlayer)) {
            return true;
        }

        long currentTime = System.currentTimeMillis();
        pruneExpiredMapEntries(nextAttackTime, currentTime - 10000L);
        long allowedTime = nextAttackTime.getOrDefault(player.getUniqueId(), 0L);
        if (currentTime < allowedTime) return false;

        long attackCooldown = getScaledAttackCooldown(rpgPlayer, 1200L, 200L, 4800L);
        nextAttackTime.put(player.getUniqueId(), currentTime + attackCooldown);

        fireAdaptiveChords(player, rpgPlayer);
        return true;
    }

    // ==========================================
    // LOGIC MAESTRO: CHỈ TIÊU HAO ĐẠN (VANG/SẮC/TRẦM)
    // ==========================================
    private boolean tryExecuteMaestroSpecialAttack(Player player, RPGPlayer rpgPlayer) {
        if (player.hasMetadata(META_GHOST_BLOCKER)) return false;

        List<vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType> tones =
                vn.minecraft.rPGCore.classes.impl.bard.tones.ToneManager.getCurrentTones(player);
        if (tones == null || tones.isEmpty()) return false;

        int highCount = 0;
        vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType executeTone = null;

        for (vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType t : tones) {
            if (t == vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType.HIGH) {
                highCount++;
            } else if (executeTone == null) {
                executeTone = t;
            }
        }

        if (executeTone != null) {
            vn.minecraft.rPGCore.classes.impl.bard.tones.ToneManager.consumeTone(player, rpgPlayer, executeTone);
            double damageMultiplier = 1.0 + (highCount * 1.5);

            switch (executeTone) {
                case ECHO -> executeEchoTone(player, rpgPlayer, damageMultiplier);
                case SHARP -> executeSharpTone(player, rpgPlayer, damageMultiplier);
                case LOW -> executeLowTone(player, rpgPlayer, damageMultiplier);
                default -> { return false; }
            }
            return true;
        }
        return false;
    }

    // ========================================================
    // ÂM TRẦM (LOW TONE) - HỐ ĐEN DƯỚI CHÂN & ĐA HẠT
    // ========================================================
    private void executeLowTone(Player player, RPGPlayer rpgPlayer, double baseMulti) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player.getWorld() == null) return;

        final Location startLoc = player.getEyeLocation();
        final Vector direction = safeNormalize(startLoc.getDirection(), new Vector(0, 0, 1));
        final double tickDmgMulti = baseMulti * 0.20;

        new BukkitRunnable() {
            final Location currentLoc = startLoc.clone();
            int distance = 0;

            @Override
            public void run() {
                if (!player.isOnline() || currentLoc.getWorld() == null) {
                    this.cancel();
                    return;
                }
                if (distance > 20 || currentLoc.getBlock().getType().isSolid()) {
                    Location floorLoc = currentLoc.clone();
                    floorLoc.setY(Math.floor(floorLoc.getY()) + 0.1);
                    triggerLowTonePuddle(player, rpgPlayer, floorLoc, tickDmgMulti);
                    this.cancel();
                    return;
                }

                currentLoc.add(direction);
                currentLoc.getWorld().spawnParticle(Particle.DUST, currentLoc, 2, new Particle.DustOptions(Color.PURPLE, 1.2f));

                for (Entity e : currentLoc.getWorld().getNearbyEntities(currentLoc, 0.5, 0.5, 0.5)) {
                    if (e instanceof LivingEntity && CombatManager.canTarget(player, e)) {
                        Location floorLoc = e.getLocation().clone();
                        floorLoc.setY(Math.floor(floorLoc.getY()) + 0.1);
                        triggerLowTonePuddle(player, rpgPlayer, floorLoc, tickDmgMulti);
                        this.cancel();
                        return;
                    }
                }
                distance++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    private void triggerLowTonePuddle(Player player, RPGPlayer rpgPlayer, Location center, double dmgMulti) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || center.getWorld() == null) return;

        center.getWorld().playSound(center, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 0.5f);
        final double radius = 4.0;

        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (ticks >= 60 || !player.isOnline() || center.getWorld() == null) {
                    this.cancel();
                    return;
                }

                if (ticks % 2 == 0) {
                    double shrinkRadius = radius - ((ticks % 20) / 20.0) * radius;
                    for (int i = 0; i < 4; i++) {
                        double angle = (ticks * Math.PI / 10.0) + (i * Math.PI / 2.0);
                        double x = Math.cos(angle) * shrinkRadius;
                        double z = Math.sin(angle) * shrinkRadius;

                        Location noteLoc = center.clone().add(x, 0, z);
                        center.getWorld().spawnParticle(Particle.NOTE, noteLoc, 0, 0.1, 0, 0, 1);
                        center.getWorld().spawnParticle(Particle.WITCH, noteLoc, 1, 0, 0, 0, 0);
                    }
                }

                if (ticks % 10 == 0) {
                    for (Entity e : center.getWorld().getNearbyEntities(center, radius, 1.5, radius)) {
                        if (e instanceof LivingEntity target && CombatManager.canTarget(player, e)) {
                            StatusEffectManager.applySlow(
                                    target,
                                    StatusEffectManager.EffectSource.debuff("bard_low_tone_puddle", 1, player),
                                    20, 1.0, 4
                            );
                            double dmg = CombatManager.calculateDamage(player, rpgPlayer, target, dmgMulti, 0.0, true, false);
                            applyBardSkillDamage(player, target, dmg);
                        }
                    }
                }
                ticks++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    // ========================================================
    // ÂM SẮC (SHARP TONE) - CHARGE VÀ MŨI KHOAN ĐỘNG NĂNG
    // ========================================================
    private void executeSharpTone(Player player, RPGPlayer rpgPlayer, double baseMulti) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player.getWorld() == null) return;

        final double burstMulti = baseMulti * 3.0;
        player.getWorld().playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 2.0f);

        new BukkitRunnable() {
            int chargeTicks = 0;

            @Override
            public void run() {
                if (!player.isOnline() || player.isDead() || player.getWorld() == null) {
                    this.cancel();
                    return;
                }

                if (chargeTicks < 40) {
                    Location eye = player.getEyeLocation();
                    Vector dir = safeNormalize(eye.getDirection(), new Vector(0, 0, 1));
                    for (double i = 1; i <= 15; i += 1.0) {
                        player.getWorld().spawnParticle(Particle.DUST, eye.clone().add(dir.clone().multiply(i)), 1, new Particle.DustOptions(Color.RED, 0.8f));
                    }
                    if (chargeTicks % 10 == 0) {
                        player.getWorld().playSound(eye, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f, 2.0f);
                    }
                } else if (chargeTicks == 40) {
                    player.getWorld().playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.5f);
                    player.getWorld().playSound(player.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 1.0f, 1.2f);

                    Vector recoilDir = safeNormalize(player.getLocation().getDirection(), new Vector(0, 0, 1));
                    player.setVelocity(recoilDir.multiply(-1.5).setY(0.4));

                    fireHelixBeam(player, rpgPlayer, burstMulti);
                    this.cancel();
                }
                chargeTicks++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    private void fireHelixBeam(Player player, RPGPlayer rpgPlayer, double dmgMulti) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player.getWorld() == null) return;

        Location startLoc = player.getEyeLocation();
        Vector dir = safeNormalize(startLoc.getDirection(), new Vector(0, 0, 1));
        Set<UUID> hitTargets = new HashSet<>();

        final double speed = 1.5;
        final double maxDistance = 15.0;

        new BukkitRunnable() {
            double currentDist = 0.0;
            int ticks = 0;

            @Override
            public void run() {
                if (currentDist > maxDistance || !player.isOnline() || startLoc.getWorld() == null) {
                    this.cancel();
                    return;
                }

                Location headLoc = startLoc.clone().add(dir.clone().multiply(currentDist));
                if (headLoc.getBlock().getType().isSolid()) {
                    headLoc.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, headLoc, 1);
                    headLoc.getWorld().playSound(headLoc, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1.0f, 1.5f);
                    this.cancel();
                    return;
                }

                for (double d = currentDist; d < currentDist + speed && d <= maxDistance; d += 0.25) {
                    Location point = startLoc.clone().add(dir.clone().multiply(d));
                    double distanceTwist = d * (Math.PI / 1.5);
                    double timeSpin = ticks * (Math.PI / 3.0);

                    for (int i = 0; i < 8; i++) {
                        double r = (i % 2 == 0) ? 2.0 : 1.0;
                        double finalAngle = distanceTwist + timeSpin + (i * (Math.PI / 4.0));
                        double x = Math.cos(finalAngle) * r;
                        double y = Math.sin(finalAngle) * r;
                        Vector v = getPerpendicularVectors(dir, x, y);

                        if (i % 2 == 0) {
                            point.getWorld().spawnParticle(Particle.DUST, point.clone().add(v), 1, new Particle.DustOptions(Color.ORANGE, 1.5f));
                        } else {
                            point.getWorld().spawnParticle(Particle.END_ROD, point.clone().add(v), 1, 0, 0, 0, 0);
                        }
                    }
                }

                for (Entity e : headLoc.getWorld().getNearbyEntities(headLoc, 2.0, 2.0, 2.0)) {
                    if (e instanceof LivingEntity target && CombatManager.canTarget(player, e) && hitTargets.add(e.getUniqueId())) {
                        double dmg = CombatManager.calculateDamage(player, rpgPlayer, target, dmgMulti, 15.0, true, false);
                        applyBardSkillDamage(player, target, dmg);
                        headLoc.getWorld().spawnParticle(Particle.ENCHANTED_HIT, e.getLocation().add(0, 1, 0), 30, 0.5, 0.5, 0.5, 0.2);
                    }
                }

                currentDist += speed;
                ticks++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    // ========================================================
    // ÂM VANG (ECHO TONE) - LỰU ĐẠN SÓNG ÂM
    // ========================================================
    private void executeEchoTone(Player player, RPGPlayer rpgPlayer, double baseMulti) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player.getWorld() == null) return;

        final Location startLoc = player.getEyeLocation();
        final Vector velocity = safeNormalize(startLoc.getDirection(), new Vector(0, 0, 1)).multiply(1.2);
        final Vector gravity = new Vector(0, -0.06, 0);

        new BukkitRunnable() {
            final Location nadeLoc = startLoc.clone();
            int ticks = 0;
            boolean isOnGround = false;

            @Override
            public void run() {
                if (!player.isOnline() || nadeLoc.getWorld() == null) {
                    this.cancel();
                    return;
                }
                if (ticks >= 60) {
                    explodeEchoTone(player, rpgPlayer, nadeLoc, baseMulti, isOnGround);
                    this.cancel();
                    return;
                }

                if (!isOnGround) {
                    nadeLoc.add(velocity);
                    velocity.add(gravity);
                    if (nadeLoc.getBlock().getType().isSolid()) {
                        isOnGround = true;
                        nadeLoc.setY(nadeLoc.getBlockY() + 1.2);
                    }
                }

                nadeLoc.getWorld().spawnParticle(Particle.NOTE, nadeLoc, 0, (ticks % 24) / 24.0, 0, 0, 1);
                if (ticks % 5 == 0) {
                    nadeLoc.getWorld().spawnParticle(Particle.DUST, nadeLoc, 1, new Particle.DustOptions(Color.BLUE, 1.2f));
                }
                ticks++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    private void explodeEchoTone(Player player, RPGPlayer rpgPlayer, Location explodeLoc, double baseMulti, boolean isGround) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || explodeLoc.getWorld() == null) return;

        explodeLoc.getWorld().playSound(explodeLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1.0f);
        explodeLoc.getWorld().playSound(explodeLoc, Sound.BLOCK_BELL_RESONATE, 2.0f, 0.8f);

        final int noteCount = 40;
        List<Location> noteLocs = new ArrayList<>(noteCount);
        List<Vector> noteDirs = new ArrayList<>(noteCount);
        boolean[] active = new boolean[noteCount];
        Map<UUID, Integer> hitMap = new HashMap<>();

        for (int i = 0; i < noteCount; i++) {
            noteLocs.add(explodeLoc.clone());
            active[i] = true;
            double u = Math.random();
            double v = Math.random();
            double theta = 2 * Math.PI * u;
            double phi = Math.acos(2 * v - 1);

            double x = Math.sin(phi) * Math.cos(theta);
            double y = Math.sin(phi) * Math.sin(theta);
            double z = Math.cos(phi);

            if (isGround && y < 0) y = Math.abs(y);
            noteDirs.add(safeNormalize(new Vector(x, y, z), new Vector(0, 1, 0)).multiply(1.2));
        }

        new BukkitRunnable() {
            int travelTicks = 0;

            @Override
            public void run() {
                if (travelTicks > 15 || !player.isOnline() || explodeLoc.getWorld() == null) {
                    this.cancel();
                    return;
                }

                boolean anyActive = false;
                for (int i = 0; i < noteLocs.size(); i++) {
                    if (!active[i]) continue;
                    anyActive = true;

                    Location loc = noteLocs.get(i);
                    Vector dir = noteDirs.get(i);

                    dir.setY(dir.getY() - 0.12);
                    loc.add(dir);

                    loc.getWorld().spawnParticle(Particle.NOTE, loc, 0, Math.random(), 0, 0, 1);
                    loc.getWorld().spawnParticle(Particle.FIREWORK, loc, 1, 0, 0, 0, 0);

                    for (Entity e : loc.getWorld().getNearbyEntities(loc, 0.8, 0.8, 0.8)) {
                        if (e instanceof LivingEntity target && CombatManager.canTarget(player, e)) {
                            UUID targetID = e.getUniqueId();
                            int hits = hitMap.getOrDefault(targetID, 0);

                            double currentMulti = (hits == 0) ? baseMulti : (baseMulti * 0.05);
                            double dmg = CombatManager.calculateDamage(player, rpgPlayer, target, currentMulti, 0.0, true, false);
                            applyBardSkillDamage(player, target, dmg);

                            hitMap.put(targetID, hits + 1);
                            active[i] = false; // Tắt hẳn hạt đạn thay vì phóng lên Y=999
                            break;
                        }
                    }
                }

                if (!anyActive) {
                    this.cancel();
                    return;
                }
                travelTicks++;
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    // ========================================================
    // TOÁN HỌC TRỢ GIÚP (HELPER: VECTOR MATH)
    // ========================================================
    private Vector getPerpendicularVectors(Vector direction, double xOff, double yOff) {
        Vector dir = safeNormalize(direction, new Vector(0, 0, 1));
        Vector up = (Math.abs(dir.getY()) > 0.99) ? new Vector(1, 0, 0) : new Vector(0, 1, 0);

        Vector right = safeNormalize(dir.clone().crossProduct(up), new Vector(1, 0, 0));
        Vector realUp = safeNormalize(right.clone().crossProduct(dir), new Vector(0, 1, 0));

        return right.multiply(xOff).add(realUp.multiply(yOff));
    }

    private void fireAdaptiveChords(Player player, RPGPlayer rpgPlayer) {
        List<vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType> tones =
                vn.minecraft.rPGCore.classes.impl.bard.tones.ToneManager.getCurrentTones(player);

        int sharpCount = 0, lowCount = 0, echoCount = 0, highCount = 0;
        if (tones != null) {
            for (vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType t : tones) {
                if (t == vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType.SHARP) sharpCount++;
                else if (t == vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType.LOW) lowCount++;
                else if (t == vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType.ECHO) echoCount++;
                else if (t == vn.minecraft.rPGCore.classes.impl.bard.tones.ToneType.HIGH) highCount++;
            }
        }

        int projCount = Math.min(4, echoCount + 1);
        double baseDmgMulti = 1.0;
        if (projCount == 2) baseDmgMulti = 0.50;
        else if (projCount == 3) baseDmgMulti = 0.33;
        else if (projCount == 4) baseDmgMulti = 0.30;

        double finalDmgMulti = baseDmgMulti + (sharpCount * 0.10);
        if (player.hasMetadata(vn.minecraft.rPGCore.skills.bard.MaestroState.ACTIVE_META)) {
            finalDmgMulti += (highCount * 1.5);
        }

        double slowPercent = lowCount * 0.15;
        boolean hasAoE = highCount > 0;

        Sound instrument = BARD_INSTRUMENTS[random.nextInt(BARD_INSTRUMENTS.length)];
        player.getWorld().playSound(player.getLocation(), instrument, 1.0f, 1.5f);

        double[] spreadAngles;
        if (projCount == 1) spreadAngles = new double[]{0};
        else if (projCount == 2) spreadAngles = new double[]{-12, 12};
        else if (projCount == 3) spreadAngles = new double[]{-15, 0, 15};
        else spreadAngles = new double[]{-20, -7, 7, 20};

        Set<UUID> lockedTargets = new HashSet<>();
        for (int i = 0; i < projCount; i++) {
            launchAdaptiveProjectile(player, rpgPlayer, finalDmgMulti, slowPercent, hasAoE, spreadAngles[i], lockedTargets);
        }
    }

    private void launchAdaptiveProjectile(Player player, RPGPlayer rpgPlayer, double dmgMulti, double slowPercent,
                                          boolean hasAoE, double yawOffsetDegrees, Set<UUID> lockedTargets) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || player.getWorld() == null) return;

        new BukkitRunnable() {
            final Location currentLoc = player.getEyeLocation().clone().add(0, -0.3, 0);
            Vector direction = safeNormalize(player.getEyeLocation().getDirection(), new Vector(0, 0, 1));
            int ticksLived = 0;
            final double noteColor = Math.random();
            LivingEntity homingTarget = null;

            {
                double radians = Math.toRadians(yawOffsetDegrees);
                double cos = Math.cos(radians);
                double sin = Math.sin(radians);
                double x = direction.getX() * cos - direction.getZ() * sin;
                double z = direction.getX() * sin + direction.getZ() * cos;
                direction = safeNormalize(new Vector(x, direction.getY(), z), new Vector(0, 0, 1)).multiply(0.85);
            }

            @Override
            public void run() {
                if (currentLoc.getWorld() == null || !player.isOnline()) {
                    this.cancel();
                    return;
                }
                if (ticksLived++ > 25 || currentLoc.getBlock().getType().isSolid()) {
                    currentLoc.getWorld().spawnParticle(Particle.ENCHANTED_HIT, currentLoc, 3, 0.1, 0.1, 0.1, 0.05);
                    this.cancel();
                    return;
                }

                if (homingTarget == null || !homingTarget.isValid() || homingTarget.isDead()
                        || !homingTarget.getWorld().equals(currentLoc.getWorld())) {
                    homingTarget = null;
                    double closestUnlockedDist = 12.25;
                    double closestLockedDist = 12.25;
                    LivingEntity bestUnlocked = null;
                    LivingEntity bestLocked = null;

                    for (Entity e : currentLoc.getWorld().getNearbyEntities(currentLoc, 3.5, 3.5, 3.5)) {
                        if (e instanceof LivingEntity candidate && !e.equals(player) && CombatManager.canTarget(player, e)) {
                            double d = e.getLocation().distanceSquared(currentLoc);
                            if (lockedTargets.contains(e.getUniqueId())) {
                                if (d < closestLockedDist) {
                                    closestLockedDist = d;
                                    bestLocked = candidate;
                                }
                            } else {
                                if (d < closestUnlockedDist) {
                                    closestUnlockedDist = d;
                                    bestUnlocked = candidate;
                                }
                            }
                        }
                    }

                    if (bestUnlocked != null) {
                        homingTarget = bestUnlocked;
                        lockedTargets.add(homingTarget.getUniqueId());
                    } else if (bestLocked != null) {
                        homingTarget = bestLocked;
                    }
                }

                if (homingTarget != null) {
                    Location targetEye = homingTarget.getLocation().add(0, homingTarget.getHeight() / 2.0, 0);
                    Vector toTarget = safeNormalize(targetEye.toVector().subtract(currentLoc.toVector()), direction).multiply(0.85);
                    direction = safeNormalize(direction.multiply(0.75).add(toTarget.multiply(0.25)), new Vector(0, 0, 1)).multiply(0.85);
                }

                currentLoc.add(direction);

                if (ticksLived % 2 == 0) {
                    Vector right = direction.clone().crossProduct(new Vector(0, 1, 0));
                    if (right.lengthSquared() < 1.0E-6) {
                        right = direction.clone().crossProduct(new Vector(1, 0, 0));
                    }
                    right = safeNormalize(right, new Vector(1, 0, 0));
                    double waveOffset = Math.sin(ticksLived * 0.4) * 0.4;
                    Location visualLoc = currentLoc.clone().add(right.multiply(waveOffset));
                    currentLoc.getWorld().spawnParticle(Particle.NOTE, visualLoc.clone().add(0, -0.4, 0), 0, noteColor, 0, 0, 1);
                }

                for (Entity e : currentLoc.getWorld().getNearbyEntities(currentLoc, 0.8, 0.8, 0.8)) {
                    if (e instanceof LivingEntity hitTarget && !e.equals(player) && CombatManager.canTarget(player, e)) {
                        processOnHitEffects(player, rpgPlayer, hitTarget, dmgMulti, slowPercent, hasAoE, currentLoc);
                        this.cancel();
                        return;
                    }
                }
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    private void processOnHitEffects(Player player, RPGPlayer rpgPlayer, LivingEntity primaryTarget,
                                     double dmgMulti, double slowPercent, boolean hasAoE, Location hitLoc) {
        if (hitLoc.getWorld() == null) return;

        double mainDmg = CombatManager.calculateDamage(player, rpgPlayer, primaryTarget, dmgMulti, 0.0, true, false);
        applyBardSkillDamage(player, primaryTarget, mainDmg);

        if (slowPercent > 0) {
            StatusEffectManager.applySlow(
                    primaryTarget,
                    StatusEffectManager.EffectSource.debuff("bard_basic_low_slow", 1, player),
                    40, slowPercent, 1
            );
        }

        hitLoc.getWorld().playSound(hitLoc, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1.0f, 1.5f);
        hitLoc.getWorld().spawnParticle(Particle.ENCHANTED_HIT, hitLoc, 10, 0.2, 0.2, 0.2, 0.1);

        if (hasAoE) {
            hitLoc.getWorld().spawnParticle(Particle.SONIC_BOOM, hitLoc, 1);
            for (Entity e : hitLoc.getWorld().getNearbyEntities(hitLoc, 1.5, 1.5, 1.5)) {
                if (e instanceof LivingEntity secondaryTarget && !e.equals(player) && !e.equals(primaryTarget)
                        && CombatManager.canTarget(player, e)) {
                    double secDmg = CombatManager.calculateDamage(player, rpgPlayer, secondaryTarget, dmgMulti * 0.5, 0.0, true, false);
                    applyBardSkillDamage(player, secondaryTarget, secDmg);

                    if (slowPercent > 0) {
                        StatusEffectManager.applySlow(
                                secondaryTarget,
                                StatusEffectManager.EffectSource.debuff("bard_basic_low_slow", 1, player),
                                40, slowPercent, 1
                        );
                    }
                }
            }
        }
    }

    @Override
    public boolean onSwapItem(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        if (player == null || rpgPlayer == null || rpgPlayer.getSkillData() == null) return false;
        int unspent = rpgPlayer.getSkillData().getSkillLevel("BARD_UNSPENT_CORES");
        boolean isAdmin = player.hasPermission("rpgcore.admin");

        if (unspent > 0 || isAdmin) {
            vn.minecraft.rPGCore.skills.bard.BardCoreGUI.openSelectionMenu(player, rpgPlayer);
            return true;
        }

        vn.minecraft.rPGCore.skills.bard.BardCoreGUI.sendPreviewPrompt(player);
        return true;
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        siphonHealCooldowns.remove(id);
        nextAttackTime.remove(id);
        RPGCore core = RPGCore.getInstance();
        if (core != null) {
            player.removeMetadata(META_GHOST_BLOCKER, core);
            player.removeMetadata(META_SHARP_ATTACK, core);
            player.removeMetadata(META_UPBEAT_BUFF, core);
        }
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        siphonHealCooldowns.remove(id);
        nextAttackTime.remove(id);
        RPGCore core = RPGCore.getInstance();
        if (core != null) {
            player.removeMetadata(META_GHOST_BLOCKER, core);
        }
    }
}