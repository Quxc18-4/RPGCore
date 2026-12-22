package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Location;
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
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class FrostBearProfile implements IPetProfile {

    private static final double CHARGE_RANGE = 13.0;
    private static final double FROZEN_SEEK_RANGE = 12.0;
    private static final double CHARGE_SPEED = 0.92;
    private static final double CHARGE_DAMAGE_MULT = 1.00;
    private static final int CHARGE_WINDUP_CYCLES = 3;       // 6 ticks = 0.3s lấy đà
    private static final int CHARGE_DURATION_CYCLES = 8;     // 16 ticks = 0.8s lao húc
    private static final double TRAIL_RADIUS = 1.65;
    private static final long TRAIL_DURATION_MS = 4500L;

    @Override public String getId() { return "FrostBear"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getArchetype() { return "Attacker"; }
    @Override public String getElement() { return "Ice"; }
    @Override public String getNameColor() { return "§b"; }
    @Override public String getFusionTargetId() { return "GlacierBear"; }
    @Override public String getFusionTargetName() { return "Băng Hùng Vương"; }

    @Override
    public double getBaseFlatDamage(int level) {
        return 20.0 + (level - 1) * 7.0; // Lv1: 20 | Lv10: 83
    }

    @Override
    public double getWeaponScaling(int level) {
        return 0.85 + (level * 0.25);    // Lv1: 1.10x | Lv10: 3.35x
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        RPGCore plugin = RPGCore.getInstance();
        FrostbiteManager.ensureStarted(plugin);

        double maxHp = 1500.0 + (level * 190.0); // Lv1: 1,690 | Lv10: 3,400
        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(maxHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        AttributeInstance scaleAttr = pet.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) scaleAttr.setBaseValue(1.05);

        AttributeInstance speedAttr = pet.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speedAttr != null) speedAttr.setBaseValue(0.24);

        AttributeInstance kbAttr = pet.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr != null) kbAttr.setBaseValue(0.45);

        AttributeInstance followAttr = pet.getAttribute(Attribute.FOLLOW_RANGE);
        if (followAttr != null) followAttr.setBaseValue(28.0);

        // Chặn sát thương tay thường Vanilla, toàn bộ ST đi qua đòn Húc
        AttributeInstance dmgAttr = pet.getAttribute(Attribute.ATTACK_DAMAGE);
        if (dmgAttr != null) dmgAttr.setBaseValue(0.0);

        final int chargeCooldownTicks = Math.max(44, 64 - (level * 2)); // Lv1: 3.1s -> Lv10: 2.2s
        final Mob mob = (pet instanceof Mob m) ? m : null;

        new BukkitRunnable() {
            int cdTicks = 10;
            int windupCycles = 0;
            int chargeCycles = 0;
            Vector chargeDir = new Vector(0, 0, 1);
            final Set<UUID> hitThisCharge = new HashSet<>();

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    SummonPetManager.clearPetLifeStealPool(pet);
                    this.cancel();
                    return;
                }

                if (owner.isDead()) {
                    windupCycles = 0;
                    chargeCycles = 0;
                    hitThisCharge.clear();
                    if (mob != null) mob.setTarget(null);
                    return;
                }

                // Teleport theo chủ nếu cách quá xa hoặc khác thế giới
                if (!pet.getWorld().equals(owner.getWorld())
                        || pet.getLocation().distanceSquared(owner.getLocation()) > 676.0) { // 26 block
                    pet.teleport(owner.getLocation());
                    windupCycles = 0;
                    chargeCycles = 0;
                    hitThisCharge.clear();
                    return;
                }

                if (cdTicks > 0) cdTicks -= 2;

                // --- GIAI ĐOẠN 1: LẤY ĐÀ TRƯỚC KHI HÚC ---
                if (windupCycles > 0) {
                    windupCycles--;
                    pet.setVelocity(new Vector(0, Math.min(0.0, pet.getVelocity().getY()), 0));
                    pet.getWorld().spawnParticle(Particle.SNOWFLAKE, pet.getLocation().add(0, 0.8, 0), 5, 0.5, 0.3, 0.5, 0.03);
                    if (windupCycles == 0) {
                        chargeCycles = CHARGE_DURATION_CYCLES;
                        hitThisCharge.clear();
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_POLAR_BEAR_WARNING, 0.9f, 1.1f);
                    }
                    return;
                }

                // --- GIAI ĐOẠN 2: ĐANG LAO HÚC & ĐỂ LẠI VỆT HÀN BĂNG ---
                if (chargeCycles > 0) {
                    chargeCycles--;
                    Vector vel = chargeDir.clone().multiply(CHARGE_SPEED);
                    vel.setY(pet.isOnGround() ? 0.08 : -0.15);
                    pet.setVelocity(vel);

                    Location bearLoc = pet.getLocation();
                    World world = bearLoc.getWorld();
                    if (world != null) {
                        Location backLoc = bearLoc.clone().subtract(chargeDir.clone().multiply(0.9));
                        FrostbiteManager.addFrostPatch(backLoc.clone(), TRAIL_RADIUS, owner.getUniqueId(), pet.getUniqueId(), TRAIL_DURATION_MS);
                        world.spawnParticle(Particle.SNOWFLAKE, backLoc.add(0, 0.4, 0), 6, 0.55, 0.25, 0.55, 0.04);
                    }

                    // Kiểm tra va chạm húc địch
                    RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
                    if (rpgOwner != null && SummonPetManager.isOwnerReady(owner) && owner.getWorld().equals(pet.getWorld())) {
                        for (Entity e : pet.getNearbyEntities(1.6, 1.4, 1.6)) {
                            if (!(e instanceof LivingEntity victim) || !victim.isValid() || victim.isDead()) continue;
                            UUID vid = victim.getUniqueId();
                            if (hitThisCharge.contains(vid)) continue;
                            if (!CombatManager.canTarget(owner, victim)) continue;

                            hitThisCharge.add(vid);
                            boolean wasFrozen = FrostbiteManager.consumeFreezeAndGrantImmunity(victim);
                            double skillMult = CHARGE_DAMAGE_MULT * (wasFrozen ? FrostbiteManager.SHATTER_BONUS_MULT : 1.0);
                            double finalDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, victim, 0, skillMult);

                            applyPetDamageWithLock(plugin, owner, pet, victim, finalDmg, true);

                            if (victim.isValid() && !victim.isDead()) {
                                FrostbiteManager.applyKnockback(victim, bearLoc, wasFrozen ? 1.15 : 0.85, 0.36);
                                victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.85f, wasFrozen ? 0.75f : 1.0f);
                            }
                        }
                    }

                    // Ngắt húc nếu đâm tường đặc hoặc tới mép chunk chưa nạp
                    Location frontBlock = bearLoc.clone().add(chargeDir.clone().multiply(1.1)).add(0, 0.9, 0);
                    if (frontBlock.getWorld() == null
                            || !frontBlock.getWorld().isChunkLoaded(frontBlock.getBlockX() >> 4, frontBlock.getBlockZ() >> 4)
                            || !frontBlock.getBlock().isPassable()) {
                        chargeCycles = 0;
                        hitThisCharge.clear();
                    }
                    return;
                }

                // --- GIAI ĐOẠN 3: CHỌN MỤC TIÊU (ƯU TIÊN QUÁI ĐANG ĐÔNG CỨNG) ---
                LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);
                if (smartTarget != null && (!smartTarget.isValid() || smartTarget.isDead()
                        || !pet.getWorld().equals(smartTarget.getWorld()))) {
                    smartTarget = null;
                }

                LivingEntity frozenNear = FrostbiteManager.findNearestFrozenTarget(owner, pet.getLocation(), FROZEN_SEEK_RANGE);
                if (frozenNear != null && (!frozenNear.isValid() || frozenNear.isDead()
                        || !pet.getWorld().equals(frozenNear.getWorld()))) {
                    frozenNear = null;
                }

                LivingEntity target;
                if (smartTarget != null && FrostbiteManager.isFrozen(smartTarget)) {
                    target = smartTarget;
                } else if (frozenNear != null) {
                    target = frozenNear;
                } else {
                    target = smartTarget;
                }

                if (target == null) {
                    if (mob != null && pet.getWorld().equals(owner.getWorld())
                            && pet.getLocation().distanceSquared(owner.getLocation()) > 36.0) {
                        mob.getPathfinder().moveTo(owner, 1.0);
                    }
                    return;
                }

                double distSq = pet.getLocation().distanceSquared(target.getLocation());
                if (cdTicks <= 0 && distSq <= CHARGE_RANGE * CHARGE_RANGE) {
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
                    cdTicks = chargeCooldownTicks;
                } else if (mob != null && distSq > 7.84) { // > 2.8 block
                    mob.getPathfinder().moveTo(target, 1.05);
                }
            }
        }.runTaskTimer(plugin, 2L, 2L);
    }

    private void applyPetDamageWithLock(RPGCore plugin, Player owner, LivingEntity pet,
                                        LivingEntity victim, double damage, boolean applySkillPenalty) {
        if (damage <= 0.0 || !SummonPetManager.isOwnerReady(owner) || pet == null) return;
        if (victim == null || !victim.isValid() || victim.isDead()) return;
        if (!CombatManager.canTarget(owner, victim)) return;

        boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
        if (!hadGhostLock) {
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
        }
        try {
            CombatManager.applyPetSkillDamage(owner, pet, victim, damage, applySkillPenalty, true);
        } finally {
            if (!hadGhostLock) {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }
        }
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        // CombatManager.calculatePetDamage() 6 tham số không gọi hàm này khi truyền skillMult
        return 1.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        if (pet == null) return;
        try {
            World world = pet.getWorld();
            if (world != null) {
                Location loc = pet.getLocation().add(0, 0.8, 0);
                world.spawnParticle(Particle.SNOWFLAKE, loc, 20, 0.7, 0.6, 0.7, 0.05);
                world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 0.9f, 0.8f);
            }
        } finally {
            SummonPetManager.clearPetLifeStealPool(pet);
        }
    }
}