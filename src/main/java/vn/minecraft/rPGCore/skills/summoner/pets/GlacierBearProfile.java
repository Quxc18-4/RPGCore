package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class GlacierBearProfile implements IPetProfile {

    private static final double BLIZZARD_RADIUS = 8.0;
    private static final int BLIZZARD_SLOW_INTERVAL_CYCLES = 10;   // 20 ticks = 1s
    private static final int BLIZZARD_FROST_INTERVAL_CYCLES = 30;  // 60 ticks = 3s
    private static final int BLIZZARD_FROST_AMOUNT = 20;

    private static final double CHARGE_RANGE = 15.0;
    private static final double CHARGE_SPEED = 0.95;
    private static final int CHARGE_WINDUP_CYCLES = 3;             // 0.3s
    private static final int CHARGE_DURATION_CYCLES = 9;           // 0.9s
    private static final int CHARGE_COOLDOWN_TICKS = 80;           // 4s
    private static final double TRAIL_RADIUS = 2.0;
    private static final long TRAIL_DURATION_MS = 5500L;

    private static final double SLAM_MIN_RANGE = 3.0;
    private static final double SLAM_MAX_RANGE = 14.0;
    private static final double SLAM_RADIUS = 4.5;
    private static final int SLAM_COOLDOWN_TICKS = 200;            // 10s
    private static final int SLAM_WARNING_CYCLES = 10;             // 20 ticks = 1.0s bụi đỏ cảnh báo
    private static final int SLAM_AIR_CYCLES = 6;                  // 12 ticks = 0.6s nhảy đập
    private static final int CLAW_DELAY_CYCLES = 5;                // 10 ticks = 0.5s sau cú dậm
    private static final double CLAW_RANGE = 5.0;

    private static final Particle.DustOptions RED_WARN_DUST =
            new Particle.DustOptions(Color.fromRGB(235, 35, 35), 1.35f);
    private static final Particle.DustOptions CLAW_DUST =
            new Particle.DustOptions(Color.fromRGB(165, 240, 255), 1.25f);
    private static final Particle.DustOptions BLIZZARD_DUST =
            new Particle.DustOptions(Color.fromRGB(180, 230, 255), 1.1f);

    @Override public String getId() { return "GlacierBear"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getArchetype() { return "Attacker"; }
    @Override public String getElement() { return "Ice"; }
    @Override public String getNameColor() { return "§3"; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) {
        return 45.0 + (level - 1) * 16.0; // Lv1: 45 | Lv10: 189 | Lv20: 349
    }

    @Override
    public double getWeaponScaling(int level) {
        return Math.min(7.5, 1.50 + (level * 0.45)); // Lv1: 1.95x | Lv10: 6.00x | Lv14+: 7.50x
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        RPGCore plugin = RPGCore.getInstance();
        FrostbiteManager.ensureStarted(plugin);

        double petCount = extraArgs.length > 0 ? extraArgs[0] : 3.0;
        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0.0;
        double maxHp = 3500.0 + (level * 380.0) + (finalHpBonus * 0.8);

        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(maxHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        double scale = Math.min(2.6, 1.55 + (petCount * 0.12));
        AttributeInstance scaleAttr = pet.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) scaleAttr.setBaseValue(scale);

        AttributeInstance speedAttr = pet.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speedAttr != null) speedAttr.setBaseValue(0.25);

        AttributeInstance kbAttr = pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr != null) kbAttr.setBaseValue(0.85);

        AttributeInstance followAttr = pet.getAttribute(Attribute.FOLLOW_RANGE);
        if (followAttr != null) followAttr.setBaseValue(32.0);

        AttributeInstance dmgAttr = pet.getAttribute(Attribute.ATTACK_DAMAGE);
        if (dmgAttr != null) dmgAttr.setBaseValue(0.0);

        final RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
        final Mob mob = (pet instanceof Mob m) ? m : null;

        new BukkitRunnable() {
            int cycleCount = 0;
            int chargeCd = 20;
            int slamCd = 50;

            // Trạng thái Húc
            int windupCycles = 0;
            int chargeCycles = 0;
            Vector chargeDir = new Vector(0, 0, 1);
            final Set<UUID> hitThisCharge = new HashSet<>();

            // Trạng thái Combo Dậm Nhảy -> Cào Mạnh
            int slamWarningCycles = 0;
            int slamAirCycles = 0;
            int clawDelayCycles = 0;
            Location slamStartLoc = null;
            Location slamLandingLoc = null;

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline() || owner.isDead()) {
                    this.cancel();
                    return;
                }
                cycleCount++;
                pet.setFallDistance(0f);

                if (!pet.getWorld().equals(owner.getWorld())
                        || pet.getLocation().distanceSquared(owner.getLocation()) > 900.0) { // 30 block
                    pet.teleport(owner.getLocation());
                    resetCombatStates();
                    return;
                }

                // ==========================================
                // HÀO QUANG BÃO TUYẾT (r = 8) LUÔN QUAY QUANH BĂNG HÙNG VƯƠNG
                // ==========================================
                tickBlizzardAura(plugin, owner, pet, cycleCount);

                if (chargeCd > 0) chargeCd -= 2;
                if (slamCd > 0) slamCd -= 2;

                // ==========================================
                // COMBO 1A: CẢNH BÁO BỤI ĐỎ TRƯỚC KHI DẬM NHẢY
                // ==========================================
                if (slamWarningCycles > 0) {
                    slamWarningCycles--;
                    pet.setVelocity(new Vector(0, Math.min(0.0, pet.getVelocity().getY()), 0));
                    if (slamLandingLoc != null && slamLandingLoc.getWorld() != null
                            && slamLandingLoc.getWorld().equals(pet.getWorld())) {
                        drawWarningRing(slamLandingLoc, SLAM_RADIUS);
                        Vector look = slamLandingLoc.toVector().subtract(pet.getLocation().toVector()).setY(0);
                        if (look.lengthSquared() > 0.0001) {
                            float yaw = (float) Math.toDegrees(Math.atan2(-look.getX(), look.getZ()));
                            pet.setRotation(yaw, 0f);
                        }
                    }
                    if (slamWarningCycles == 0) {
                        slamStartLoc = pet.getLocation().clone();
                        slamAirCycles = SLAM_AIR_CYCLES;
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.9f, 0.7f);
                    }
                    return;
                }

                // ==========================================
                // COMBO 1B: ĐANG NHẢY ĐÁP VÀO TÂM VÒNG ĐỎ
                // ==========================================
                if (slamAirCycles > 0) {
                    slamAirCycles--;
                    if (slamStartLoc != null && slamLandingLoc != null
                            && slamLandingLoc.getWorld() != null
                            && slamLandingLoc.getWorld().equals(pet.getWorld())) {
                        double progress = (double) (SLAM_AIR_CYCLES - slamAirCycles) / SLAM_AIR_CYCLES;
                        double x = slamStartLoc.getX() + (slamLandingLoc.getX() - slamStartLoc.getX()) * progress;
                        double z = slamStartLoc.getZ() + (slamLandingLoc.getZ() - slamStartLoc.getZ()) * progress;
                        double y = slamStartLoc.getY() + (slamLandingLoc.getY() - slamStartLoc.getY()) * progress
                                + Math.sin(progress * Math.PI) * 3.5;

                        Location next = new Location(pet.getWorld(), x, y, z, pet.getLocation().getYaw(), 0f);
                        pet.teleport(next);
                        drawWarningRing(slamLandingLoc, SLAM_RADIUS);
                    }
                    if (slamAirCycles == 0) {
                        executeSlamImpact(plugin, owner, rpgOwner, pet, slamLandingLoc);
                        clawDelayCycles = CLAW_DELAY_CYCLES;
                    }
                    return;
                }

                // ==========================================
                // COMBO 1C: CHỜ NGẮN 0.5s RỒI TUNG ĐÒN CÀO MẠNH PHÁ BĂNG
                // ==========================================
                if (clawDelayCycles > 0) {
                    clawDelayCycles--;
                    pet.setVelocity(new Vector(0, Math.min(0.0, pet.getVelocity().getY()), 0));
                    if (clawDelayCycles == 0) {
                        executeHeavyClawCombo(plugin, owner, rpgOwner, pet);
                        slamStartLoc = null;
                        slamLandingLoc = null;
                    }
                    return;
                }

                // ==========================================
                // ĐÒN 2: HÚC TỚI + VỆT HÀN BĂNG
                // ==========================================
                if (windupCycles > 0) {
                    windupCycles--;
                    pet.setVelocity(new Vector(0, Math.min(0.0, pet.getVelocity().getY()), 0));
                    pet.getWorld().spawnParticle(Particle.SNOWFLAKE, pet.getLocation().add(0, 1.0, 0), 8, 0.7, 0.4, 0.7, 0.04);
                    if (windupCycles == 0) {
                        chargeCycles = CHARGE_DURATION_CYCLES;
                        hitThisCharge.clear();
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 1.0f, 0.85f);
                    }
                    return;
                }

                if (chargeCycles > 0) {
                    chargeCycles--;
                    Vector vel = chargeDir.clone().multiply(CHARGE_SPEED);
                    vel.setY(pet.isOnGround() ? 0.08 : -0.15);
                    pet.setVelocity(vel);

                    Location bearLoc = pet.getLocation();
                    Location backLoc = bearLoc.clone().subtract(chargeDir.clone().multiply(1.1));
                    FrostbiteManager.addFrostPatch(backLoc, TRAIL_RADIUS, owner.getUniqueId(), pet.getUniqueId(), TRAIL_DURATION_MS);
                    pet.getWorld().spawnParticle(Particle.SNOWFLAKE, backLoc.add(0, 0.5, 0), 8, 0.7, 0.3, 0.7, 0.04);

                    if (rpgOwner != null) {
                        for (Entity e : pet.getNearbyEntities(2.0, 1.6, 2.0)) {
                            if (!(e instanceof LivingEntity victim)) continue;
                            UUID vid = victim.getUniqueId();
                            if (hitThisCharge.contains(vid)) continue;
                            if (!CombatManager.canTarget(owner, victim)) continue;

                            hitThisCharge.add(vid);
                            boolean wasFrozen = FrostbiteManager.consumeFreezeAndGrantImmunity(victim);
                            double baseDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, victim, 0);
                            double finalDmg = wasFrozen ? baseDmg * FrostbiteManager.SHATTER_BONUS_MULT : baseDmg;

                            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
                            try {
                                CombatManager.applySkillDamage(owner, victim, finalDmg);
                            } finally {
                                owner.removeMetadata("Ghost_L_Blocker", plugin);
                            }
                            FrostbiteManager.applyKnockback(victim, bearLoc, wasFrozen ? 1.3 : 1.0, 0.40);
                        }
                    }

                    Location frontBlock = bearLoc.clone().add(chargeDir.clone().multiply(1.3)).add(0, 1.0, 0);
                    if (!frontBlock.getBlock().isPassable()) {
                        chargeCycles = 0;
                        hitThisCharge.clear();
                    }
                    return;
                }

                // ==========================================
                // CHỌN MỤC TIÊU & QUYẾT ĐỊNH CHIÊU
                // ==========================================
                LivingEntity target = SummonPetManager.getSmartTarget(owner);
                if (target == null || !target.isValid() || target.isDead() || !pet.getWorld().equals(target.getWorld())) {
                    if (mob != null && pet.getLocation().distanceSquared(owner.getLocation()) > 49.0) { // 7 block
                        mob.getPathfinder().moveTo(owner, 1.05);
                    }
                    return;
                }

                double dist = pet.getLocation().distance(target.getLocation());

                // Ưu tiên combo Dậm Nhảy -> Cào Mạnh khi hồi xong
                if (slamCd <= 0 && dist >= SLAM_MIN_RANGE && dist <= SLAM_MAX_RANGE) {
                    slamLandingLoc = target.getLocation().clone();
                    slamWarningCycles = SLAM_WARNING_CYCLES;
                    slamCd = SLAM_COOLDOWN_TICKS;
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 1.1f, 0.65f);
                    return;
                }

                if (chargeCd <= 0 && dist <= CHARGE_RANGE) {
                    Vector dir = target.getLocation().toVector().subtract(pet.getLocation().toVector()).setY(0);
                    if (dir.lengthSquared() < 0.0001) {
                        dir = pet.getLocation().getDirection().setY(0);
                    }
                    if (dir.lengthSquared() < 0.0001) {
                        dir = new Vector(1, 0, 0);
                    }
                    chargeDir = dir.normalize();
                    float yaw = (float) Math.toDegrees(Math.atan2(-chargeDir.getX(), chargeDir.getZ()));
                    pet.setRotation(yaw, 0f);
                    windupCycles = CHARGE_WINDUP_CYCLES;
                    chargeCd = CHARGE_COOLDOWN_TICKS;
                    return;
                }

                if (mob != null && dist > 3.2) {
                    mob.getPathfinder().moveTo(target, 1.05);
                }
            }

            private void resetCombatStates() {
                windupCycles = 0;
                chargeCycles = 0;
                hitThisCharge.clear();
                slamWarningCycles = 0;
                slamAirCycles = 0;
                clawDelayCycles = 0;
                slamStartLoc = null;
                slamLandingLoc = null;
            }
        }.runTaskTimer(plugin, 2L, 2L);
    }

    private void tickBlizzardAura(RPGCore plugin, Player owner, LivingEntity pet, int cycleCount) {
        World world = pet.getWorld();
        Location center = pet.getLocation();

        // Hạt tuyết xoáy nhẹ mỗi 6 ticks (3 cycles)
        if (cycleCount % 3 == 0) {
            double baseAngle = cycleCount * 0.35;
            for (int i = 0; i < 12; i++) {
                double angle = baseAngle + (i * (Math.PI * 2.0 / 12.0));
                double r = (i % 2 == 0) ? BLIZZARD_RADIUS : BLIZZARD_RADIUS * 0.55;
                double yOff = 0.5 + ((cycleCount + i) % 5) * 0.45;
                Location pLoc = center.clone().add(Math.cos(angle) * r, yOff, Math.sin(angle) * r);
                world.spawnParticle(Particle.SNOWFLAKE, pLoc, 1, 0.25, 0.2, 0.25, 0.02);
                if (i % 3 == 0) {
                    world.spawnParticle(Particle.DUST, pLoc, 1, 0, 0, 0, 0, BLIZZARD_DUST);
                }
            }
        }

        boolean applySlowPulse = (cycleCount % BLIZZARD_SLOW_INTERVAL_CYCLES == 0);
        boolean applyFrostPulse = (cycleCount % BLIZZARD_FROST_INTERVAL_CYCLES == 0);
        if (!applySlowPulse && !applyFrostPulse) return;

        for (Entity e : pet.getNearbyEntities(BLIZZARD_RADIUS, 4.0, BLIZZARD_RADIUS)) {
            if (!(e instanceof LivingEntity victim)) continue;
            if (!CombatManager.canTarget(owner, victim)) continue;
            if (victim.getLocation().distanceSquared(center) > BLIZZARD_RADIUS * BLIZZARD_RADIUS) continue;

            // Slow 2 (mob amp = 1) và -40% tốc chạy (Player). Bỏ qua nếu đang Đông Cứng 200% để không bị ghi đè!
            if (applySlowPulse && !FrostbiteManager.isFrozen(victim)) {
                StatusEffectManager.applySlow(victim, 40, 0.40, 1);
            }

            if (applyFrostPulse) {
                FrostbiteManager.addFrostbite(victim, BLIZZARD_FROST_AMOUNT);
            }
        }
    }

    private void drawWarningRing(Location center, double radius) {
        World world = center.getWorld();
        if (world == null) return;
        int points = 24;
        for (int i = 0; i < points; i++) {
            double angle = (Math.PI * 2.0 * i) / points;
            Location pLoc = center.clone().add(Math.cos(angle) * radius, 0.15, Math.sin(angle) * radius);
            world.spawnParticle(Particle.DUST, pLoc, 1, 0, 0, 0, 0, RED_WARN_DUST);
        }
        world.spawnParticle(Particle.DUST, center.clone().add(0, 0.18, 0), 3, 1.0, 0.05, 1.0, 0, RED_WARN_DUST);
    }

    private void executeSlamImpact(RPGCore plugin, Player owner, RPGPlayer rpgOwner, LivingEntity pet, Location impactLoc) {
        Location center = (impactLoc != null && impactLoc.getWorld() != null && impactLoc.getWorld().equals(pet.getWorld()))
                ? impactLoc : pet.getLocation();
        World world = center.getWorld();
        if (world == null) return;

        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.8f);
        world.playSound(center, Sound.BLOCK_GLASS_BREAK, 1.0f, 0.7f);
        world.spawnParticle(Particle.BLOCK, center.clone().add(0, 0.3, 0), 45, 2.2, 0.4, 2.2, 0.15, Material.BLUE_ICE.createBlockData());
        world.spawnParticle(Particle.SNOWFLAKE, center.clone().add(0, 0.5, 0), 35, 2.5, 0.5, 2.5, 0.08);
        world.spawnParticle(Particle.EXPLOSION, center.clone().add(0, 0.6, 0), 2, 1.2, 0.3, 1.2, 0.0);

        if (rpgOwner == null) return;

        // Cú dậm KHÔNG phá băng để nhường đòn Cào Mạnh tiếp theo kích nổ +40% ST
        for (Entity e : world.getNearbyEntities(center, SLAM_RADIUS, 3.0, SLAM_RADIUS)) {
            if (!(e instanceof LivingEntity victim)) continue;
            if (!CombatManager.canTarget(owner, victim)) continue;

            double baseDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, victim, 0);
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
            try {
                CombatManager.applySkillDamage(owner, victim, baseDmg * 1.25);
            } finally {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }

            FrostbiteManager.addFrostbite(victim, 15);
            if (!FrostbiteManager.isFrozen(victim)) {
                FrostbiteManager.applyKnockback(victim, center, 0.35, 0.28);
            }
        }
    }

    private void executeHeavyClawCombo(RPGCore plugin, Player owner, RPGPlayer rpgOwner, LivingEntity pet) {
        World world = pet.getWorld();
        Location origin = pet.getLocation();

        LivingEntity aimTarget = SummonPetManager.getSmartTarget(owner);
        Vector forward;
        if (aimTarget != null && aimTarget.isValid() && !aimTarget.isDead() && aimTarget.getWorld().equals(world)) {
            forward = aimTarget.getLocation().toVector().subtract(origin.toVector()).setY(0);
        } else {
            forward = origin.getDirection().setY(0);
        }
        if (forward.lengthSquared() < 0.0001) {
            forward = new Vector(1, 0, 0);
        }
        forward.normalize();
        pet.setRotation((float) Math.toDegrees(Math.atan2(-forward.getX(), forward.getZ())), 0f);

        // Hiệu ứng 3 vệt cào băng hình quạt phía trước
        double baseAngle = Math.atan2(forward.getZ(), forward.getX());
        for (int line = -1; line <= 1; line++) {
            double yOffset = 1.0 + (line * 0.35);
            for (int i = -6; i <= 6; i++) {
                double a = baseAngle + (i * 0.14);
                Location pLoc = origin.clone().add(Math.cos(a) * 3.4, yOffset, Math.sin(a) * 3.4);
                world.spawnParticle(Particle.DUST, pLoc, 1, 0, 0, 0, 0, CLAW_DUST);
            }
        }
        world.spawnParticle(Particle.SWEEP_ATTACK, origin.clone().add(forward.clone().multiply(2.4)).add(0, 1.2, 0), 3, 0.8, 0.3, 0.8, 0);
        world.playSound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.1f, 0.6f);
        world.playSound(origin, Sound.ENTITY_POLAR_BEAR_AMBIENT, 1.0f, 0.6f);

        if (rpgOwner == null) return;

        for (Entity e : pet.getNearbyEntities(CLAW_RANGE, 3.0, CLAW_RANGE)) {
            if (!(e instanceof LivingEntity victim)) continue;
            if (!CombatManager.canTarget(owner, victim)) continue;

            Vector toVictim = victim.getLocation().toVector().subtract(origin.toVector()).setY(0);
            double distSq = toVictim.lengthSquared();
            if (distSq > 6.25) { // > 2.5 block mới lọc góc hình quạt phía trước
                if (toVictim.normalize().dot(forward) < 0.15) continue;
            }

            boolean wasFrozen = FrostbiteManager.consumeFreezeAndGrantImmunity(victim);
            double baseDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, victim, 0);
            double finalDmg = baseDmg * 1.35 * (wasFrozen ? FrostbiteManager.SHATTER_BONUS_MULT : 1.0);

            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
            try {
                CombatManager.applySkillDamage(owner, victim, finalDmg);
            } finally {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }

            FrostbiteManager.applyKnockback(victim, origin, 1.45, 0.45);
        }
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        // CombatManager.calculatePetDamage() gọi hàm này để lấy hệ số nhân kỹ năng (skillMultiplier)
        return 1.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        World world = pet.getWorld();
        Location loc = pet.getLocation().add(0, 1.2, 0);
        world.spawnParticle(Particle.BLOCK, loc, 45, 1.2, 1.0, 1.2, 0.15, Material.BLUE_ICE.createBlockData());
        world.spawnParticle(Particle.SNOWFLAKE, loc, 35, 1.5, 1.0, 1.5, 0.08);
        world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.6f);
    }
}