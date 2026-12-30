package vn.minecraft.rPGCore.skills.summoner.pets;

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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayList;
import java.util.List;

public class AlphaWolfProfile implements IPetProfile, Listener {

    public static final String META_ALPHA_INVULN = "Alpha_Invuln_Until";
    private static final long RAGE_INVULN_MS = 2000L;

    @Override public String getId() { return "AlphaSpiritWolf"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) { return 50.0 + (level - 1) * 20.0; }

    @Override
    public double getWeaponScaling(int level) {
        // Cân bằng theo mốc T2 Attacker: Lv1 = 2.00x | Lv10 = 5.60x | Lv20 = 9.60x
        return 1.60 + (level * 0.40);
    }

    // Hệ Phái (Attacker, Swift, Defender, Caster, Vanguard)
    @Override
    public String getArchetype() { return "Attacker"; }

    @Override
    public String getElement() { return "Spirit"; }

    @Override public String getNameColor() { return "§d"; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double petCount = extraArgs.length > 0 ? extraArgs[0] : 1;
        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;

        double scale = 1.5 + (petCount * 0.2);
        if (pet.getAttribute(Attribute.SCALE) != null) pet.getAttribute(Attribute.SCALE).setBaseValue(scale);

        double newMaxHp = 2500 + (level * 300) + (finalHpBonus * 0.8);
        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(Math.max(1.0, newMaxHp));
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                if (!(pet instanceof Mob mob)) return;

                if (owner.isDead() || !owner.getWorld().equals(pet.getWorld()) || !pet.getPassengers().isEmpty()) {
                    mob.setTarget(null);
                    return;
                }

                LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);
                if (smartTarget != null && (!smartTarget.isValid() || smartTarget.isDead())) {
                    smartTarget = null;
                }
                mob.setTarget(smartTarget);
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 5L);
    }

    // ==========================================
    // CƠ CHẾ CƯỠI, LÁI (WASD + SPACE) & LEO BLOCK
    // ==========================================
    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        if (item == null || item.getType() != Material.LEAD) return;

        double scale = pet.getAttribute(Attribute.SCALE) != null ? pet.getAttribute(Attribute.SCALE).getValue() : 1.0;
        if (scale < 2.5) {
            player.sendMessage("§c§l[!] §fLinh Lang Vương này còn quá nhỏ để cưỡi!");
            return;
        }

        if (pet.getPassengers().isEmpty()) {
            pet.addPassenger(player);
            player.sendMessage("§a§l[!] §fBạn đã trèo lên lưng Linh Lang Vương! §7(WASD: Di chuyển | Space: Nhảy | Shift: Xuống)");
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_HORSE_SADDLE, 1.0f, 1.0f);

            double stepHeight = Math.min(4.0, Math.max(1.5, scale * 0.75));
            if (pet.getAttribute(Attribute.STEP_HEIGHT) != null) {
                pet.getAttribute(Attribute.STEP_HEIGHT).setBaseValue(stepHeight);
            }

            // Truyền 200% tốc độ của chủ cho Sói
            RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());
            if (rpgPlayer != null && pet.getAttribute(Attribute.MOVEMENT_SPEED) != null) {
                double playerSpeedBonus = rpgPlayer.getTotalStatsMap().getOrDefault("Tốc độ di chuyển", 0.0);
                double newSpeed = 0.3 * (1.0 + ((playerSpeedBonus * 2.0) / 100.0));
                pet.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(newSpeed);
            }

            new BukkitRunnable() {
                int jumpCooldownTicks = 0;

                @Override
                public void run() {
                    if (pet.isDead() || !pet.isValid() || !SummonPetManager.isOwnerReady(player)
                            || pet.getPassengers().isEmpty() || !pet.getPassengers().contains(player)) {
                        resetRideAttributes(pet);
                        this.cancel();
                        return;
                    }

                    if (jumpCooldownTicks > 0) jumpCooldownTicks--;

                    double currentScale = pet.getAttribute(Attribute.SCALE) != null
                            ? pet.getAttribute(Attribute.SCALE).getValue()
                            : scale;
                    double dynamicStep = Math.min(4.0, Math.max(1.5, currentScale * 0.75));
                    if (pet.getAttribute(Attribute.STEP_HEIGHT) != null
                            && Math.abs(pet.getAttribute(Attribute.STEP_HEIGHT).getBaseValue() - dynamicStep) > 0.01) {
                        pet.getAttribute(Attribute.STEP_HEIGHT).setBaseValue(dynamicStep);
                    }

                    if (pet.isOnGround()) {
                        pet.setFallDistance(0.0f);
                        player.setFallDistance(0.0f);
                    }

                    org.bukkit.Input input = player.getCurrentInput();
                    double speed = pet.getAttribute(Attribute.MOVEMENT_SPEED) != null
                            ? pet.getAttribute(Attribute.MOVEMENT_SPEED).getValue()
                            : 0.3;

                    pet.setRotation(player.getLocation().getYaw(), player.getLocation().getPitch());

                    double forwardInput = 0.0;
                    double sideInput = 0.0;
                    if (player.getInventory().getItemInMainHand().getType() == Material.LEAD) {
                        if (input.isForward()) forwardInput += 1.0;
                        if (input.isBackward()) forwardInput -= 0.6;
                        if (input.isLeft()) sideInput += 0.6;
                        if (input.isRight()) sideInput -= 0.6;
                    }

                    Vector forward = player.getLocation().getDirection().setY(0);
                    if (forward.lengthSquared() > 0.0001) {
                        forward.normalize();
                    }
                    Vector left = new Vector(forward.getZ(), 0, -forward.getX());

                    Vector move = forward.multiply(forwardInput).add(left.multiply(sideInput));
                    boolean isMoving = move.lengthSquared() > 0.0001;

                    double vx;
                    double vz;
                    if (isMoving) {
                        move.normalize();
                        vx = move.getX() * speed * 2.5;
                        vz = move.getZ() * speed * 2.5;
                        pet.getWorld().spawnParticle(Particle.CLOUD, pet.getLocation(), 1, 0.2, 0.1, 0.2, 0.01);
                    } else {
                        vx = pet.getVelocity().getX() * 0.2;
                        vz = pet.getVelocity().getZ() * 0.2;
                    }

                    double vy = pet.getVelocity().getY();
                    if (player.getInventory().getItemInMainHand().getType() == Material.LEAD
                            && input.isJump() && pet.isOnGround() && jumpCooldownTicks <= 0) {
                        vy = Math.min(1.15, 0.55 + Math.max(0.0, currentScale - 2.0) * 0.14);
                        jumpCooldownTicks = Math.max(6, 12 - (int) ((currentScale - 2.0) * 1.5));
                        pet.setFallDistance(0.0f);
                        player.setFallDistance(0.0f);
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_WOLF_STEP, 0.8f, 1.3f);
                        pet.getWorld().spawnParticle(Particle.CLOUD, pet.getLocation(), 6, 0.25, 0.05, 0.25, 0.03);
                    }

                    pet.setVelocity(new Vector(vx, vy, vz));
                }
            }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);

        } else {
            pet.eject();
            resetRideAttributes(pet);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onRideFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) return;

        Entity entity = event.getEntity();
        if (entity instanceof LivingEntity living && SummonPetManager.isPetType(living, getId())) {
            living.setFallDistance(0.0f);
            event.setCancelled(true);
            return;
        }

        if (entity instanceof Player player) {
            Entity vehicle = player.getVehicle();
            if (vehicle instanceof LivingEntity living && SummonPetManager.isPetType(living, getId())) {
                player.setFallDistance(0.0f);
                living.setFallDistance(0.0f);
                event.setCancelled(true);
            }
        }
    }

    // Chạy ở LOW để chặn trước BloodBondSkill (HIGH) và onPetDamage (HIGHEST)
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAlphaInvulnDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (!(event.getEntity() instanceof LivingEntity living)) return;
        if (!SummonPetManager.isPetType(living, getId())) return;

        long invulnUntil = SummonPetManager.getLongMeta(living, META_ALPHA_INVULN, 0L);
        if (invulnUntil <= 0L) return;

        if (System.currentTimeMillis() < invulnUntil) {
            event.setCancelled(true);
        } else {
            living.removeMetadata(META_ALPHA_INVULN, RPGCore.getInstance());
        }
    }

    private void resetRideAttributes(LivingEntity pet) {
        if (pet == null) return;
        pet.setFallDistance(0.0f);
        if (pet.getAttribute(Attribute.MOVEMENT_SPEED) != null) {
            pet.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.3);
        }
        if (pet.getAttribute(Attribute.STEP_HEIGHT) != null) {
            pet.getAttribute(Attribute.STEP_HEIGHT).setBaseValue(0.6);
        }
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        if (!SummonPetManager.isOwnerReady(owner) || pet == null || !pet.isValid() || pet.isDead()) return 0.0;
        if (target == null || !target.isValid() || target.isDead()) return 0.0;
        if (!pet.getPassengers().isEmpty()) return 0.0;

        double maxHp = pet.getAttribute(Attribute.MAX_HEALTH) != null ? pet.getAttribute(Attribute.MAX_HEALTH).getValue() : 100;
        double currentHp = pet.getHealth();
        double scale = pet.getAttribute(Attribute.SCALE) != null ? pet.getAttribute(Attribute.SCALE).getValue() : 1.0;

        boolean forceThunder = false;
        RPGCore plugin = RPGCore.getInstance();

        if (currentHp <= maxHp * 0.3 && !pet.hasMetadata("Alpha_Thunder_Used")) {
            pet.setMetadata("Alpha_Thunder_Used", new FixedMetadataValue(plugin, true));
            pet.setMetadata(META_ALPHA_INVULN, new FixedMetadataValue(plugin, System.currentTimeMillis() + RAGE_INVULN_MS));
            pet.setNoDamageTicks(40);
            pet.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, pet.getLocation().add(0, 1.5, 0), 50, 0.5, 0.5, 0.5, 0.2);
            owner.sendMessage("§c§l[Cảnh báo] §fLinh Lang Vương nổi điên (Dưới 30% HP) — Bất tử 2 giây!");
            forceThunder = true;
        }

        double random = Math.random() * 100;

        boolean tryThunder = forceThunder || (random <= 5);
        boolean tryTail    = !tryThunder && (random <= 20);
        boolean tryClaw    = !tryThunder && !tryTail && (random <= 40);
        boolean tryBite    = !tryThunder && !tryTail && !tryClaw && (random <= 60);

        if (tryThunder && (forceThunder || isSkillReady(pet, "Alpha_CD_Thunder", 30000L))) {
            setSkillCooldown(pet, "Alpha_CD_Thunder");

            double radius = 4.0 + (scale * 0.5);
            owner.sendMessage("§e§l[Linh Lang Vương] §fThi triển §cTrận Đồ Sấm Sét§f!");
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.2f);

            StatusEffectManager.applySlow(target, StatusEffectManager.EffectSource.debuff(getId() + "_thunder", 1, owner), 40, 1.0, 7);
            List<LivingEntity> markedTargets = new ArrayList<>();

            for (Entity e : pet.getNearbyEntities(radius, 3, radius)) {
                if (!(e instanceof LivingEntity victim) || !victim.isValid() || victim.isDead()) continue;
                if (!CombatManager.canTarget(owner, victim)) continue;

                Vector diff = victim.getLocation().toVector().subtract(pet.getLocation().toVector());
                Vector push = (diff.lengthSquared() > 0.0001)
                        ? diff.normalize().multiply(1.5).setY(0.5)
                        : new Vector(0, 0.5, 0);
                victim.setVelocity(StatusEffectManager.calculateResistedVelocity(victim, push));
                StatusEffectManager.applySlow(victim, StatusEffectManager.EffectSource.debuff(getId() + "_thunder", 1, owner), 40, 1.0, 7);

                if (!victim.equals(target)) {
                    markedTargets.add(victim);
                }
            }

            new BukkitRunnable() {
                int ticks = 0;

                @Override
                public void run() {
                    if (!pet.isValid() || pet.isDead() || !SummonPetManager.isOwnerReady(owner)
                            || !pet.getWorld().equals(owner.getWorld())) {
                        this.cancel();
                        return;
                    }

                    if (ticks < 20) {
                        Location baseLoc = pet.getLocation();
                        World world = baseLoc.getWorld();
                        if (world != null) {
                            for (int i = 0; i < 360; i += 30) {
                                double rad = Math.toRadians(i + (ticks * 10));
                                Location pLoc = baseLoc.clone().add(Math.cos(rad) * radius, 0.2, Math.sin(rad) * radius);
                                world.spawnParticle(Particle.WITCH, pLoc, 1, 0, 0, 0, 0);
                            }
                        }
                        ticks++;
                    } else {
                        pet.getWorld().strikeLightningEffect(pet.getLocation());
                        for (LivingEntity markedVictim : markedTargets) {
                            if (markedVictim.isValid() && !markedVictim.isDead()
                                    && markedVictim.getWorld().equals(pet.getWorld())
                                    && CombatManager.canTarget(owner, markedVictim)) {
                                markedVictim.getWorld().strikeLightningEffect(markedVictim.getLocation());
                                applyPetDamageWithLock(owner, pet, markedVictim, baseDamage * 3.0, true);
                                StatusEffectManager.applySlow(markedVictim, StatusEffectManager.EffectSource.debuff(getId() + "_thunder", 1, owner), 40, 1.0, 7);
                            }
                        }
                        this.cancel();
                    }
                }
            }.runTaskTimer(plugin, 0L, 1L);

            return 3.0;
        } else if (tryTail && isSkillReady(pet, "Alpha_CD_Tail", 12000L)) {
            setSkillCooldown(pet, "Alpha_CD_Tail");

            double radius = 3.0 + (scale * 0.3);
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.5f);

            StatusEffectManager.applySlow(target, StatusEffectManager.EffectSource.debuff(getId() + "_tail", 1, owner), 40, 1.0, 7);
            Vector targetKnockup = new Vector(0, 0.6 + (scale * 0.2), 0);
            target.setVelocity(target.getVelocity().add(StatusEffectManager.calculateResistedVelocity(target, targetKnockup)));

            double yOffset = 0.5;
            for (int i = 0; i < 360; i += 15) {
                double rad = Math.toRadians(i);
                Location pLoc = pet.getLocation().clone().add(Math.cos(rad) * radius, yOffset, Math.sin(rad) * radius);
                pet.getWorld().spawnParticle(Particle.SWEEP_ATTACK, pLoc, 1, 0, 0, 0, 0);
                pet.getWorld().spawnParticle(Particle.FLAME, pLoc, 1, 0.1, 0.1, 0.1, 0.05);
            }

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!pet.isValid() || pet.isDead() || !SummonPetManager.isOwnerReady(owner)
                            || !pet.getWorld().equals(owner.getWorld())) {
                        return;
                    }

                    World world = pet.getWorld();
                    world.spawnParticle(Particle.EXPLOSION, pet.getLocation().add(0, yOffset, 0), 2, radius * 0.5, 0.5, radius * 0.5, 0);
                    world.playSound(pet.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.2f);

                    Vector aoeKnockup = new Vector(0, 0.6 + (scale * 0.2), 0);
                    for (Entity e : world.getNearbyEntities(pet.getLocation(), radius, 2, radius)) {
                        if (!(e instanceof LivingEntity aoeTarget) || aoeTarget.equals(target)) continue;
                        if (!aoeTarget.isValid() || aoeTarget.isDead() || !CombatManager.canTarget(owner, aoeTarget)) continue;

                        applyPetDamageWithLock(owner, pet, aoeTarget, baseDamage * 1.4, true);
                        aoeTarget.setVelocity(aoeTarget.getVelocity().add(StatusEffectManager.calculateResistedVelocity(aoeTarget, aoeKnockup)));
                        StatusEffectManager.applySlow(aoeTarget, StatusEffectManager.EffectSource.debuff(getId() + "_tail", 1, owner), 40, 1.0, 7);
                    }
                }
            }.runTaskLater(plugin, 2L);

            return 1.4;
        } else if (tryClaw && isSkillReady(pet, "Alpha_CD_Claw", 9000L)) {
            setSkillCooldown(pet, "Alpha_CD_Claw");

            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.2f);
            Vector dir = pet.getLocation().getDirection().setY(0);
            if (dir.lengthSquared() > 0.0001) {
                dir.normalize();
            } else {
                double yawRad = Math.toRadians(pet.getLocation().getYaw());
                dir = new Vector(-Math.sin(yawRad), 0, Math.cos(yawRad));
            }
            final Vector clawDir = dir;

            Location center = pet.getLocation().clone().add(0, 1.2, 0).add(clawDir.clone().multiply(1.5));
            Vector right = clawDir.clone().crossProduct(new Vector(0, 1, 0));
            if (right.lengthSquared() > 0.0001) {
                right.normalize();
            } else {
                right = new Vector(1, 0, 0);
            }
            Vector up = new Vector(0, 1, 0);

            double length = 1.2;
            double spacing = 0.8;
            boolean isLeftClaw = Math.random() < 0.5;
            Particle.DustOptions whiteDust = new Particle.DustOptions(org.bukkit.Color.WHITE, 1.5f);

            for (int i = -1; i <= 1; i++) {
                Location lineCenter = center.clone().add(right.clone().multiply(i * spacing));
                for (double t = -length; t <= length; t += 0.1) {
                    double yDirection = isLeftClaw ? -t : t;
                    Vector offset = right.clone().multiply(t).add(up.clone().multiply(yDirection));
                    Location point = lineCenter.clone().add(offset);

                    pet.getWorld().spawnParticle(Particle.CRIT, point, 1, 0, 0, 0, 0);
                    pet.getWorld().spawnParticle(Particle.DUST, point, 1, 0, 0, 0, 0, whiteDust);
                }
            }

            pet.getWorld().spawnParticle(Particle.SWEEP_ATTACK, center, 5, 1.0, 0.2, 1.0, 0);

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!pet.isValid() || pet.isDead() || !SummonPetManager.isOwnerReady(owner)
                            || !pet.getWorld().equals(owner.getWorld())) {
                        return;
                    }

                    World world = pet.getWorld();
                    for (Entity e : world.getNearbyEntities(pet.getLocation(), 4, 2, 4)) {
                        if (!(e instanceof LivingEntity cleaveTarget) || cleaveTarget.equals(target)) continue;
                        if (!cleaveTarget.isValid() || cleaveTarget.isDead() || !CombatManager.canTarget(owner, cleaveTarget)) continue;

                        Vector toTarget = cleaveTarget.getLocation().toVector().subtract(pet.getLocation().toVector()).setY(0);
                        if (toTarget.lengthSquared() <= 0.0001 || clawDir.dot(toTarget.normalize()) >= 0) {
                            applyPetDamageWithLock(owner, pet, cleaveTarget, baseDamage * 1.6, true);
                        }
                    }
                }
            }.runTaskLater(plugin, 1L);

            return 1.6;
        } else if (tryBite && isSkillReady(pet, "Alpha_CD_Bite", 6000L)) {
            setSkillCooldown(pet, "Alpha_CD_Bite");

            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_WOLF_ANGRY_DEATH, 1.0f, 0.8f);
            Particle.DustOptions dust = new Particle.DustOptions(org.bukkit.Color.RED, 2.0f);
            pet.getWorld().spawnParticle(Particle.DUST, target.getLocation().add(0, 1.2, 0), 30, 0.4, 0.4, 0.4, 0.1, dust);
            pet.getWorld().spawnParticle(Particle.BLOCK, target.getLocation().add(0, 1.2, 0), 20, 0.3, 0.3, 0.3, 0, Material.REDSTONE_BLOCK.createBlockData());

            return 1.5;
        } else {
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_WOLF_ANGRY_DEATH, 1.0f, 1.0f);
            pet.getWorld().spawnParticle(Particle.CLOUD, target.getLocation().add(0, 1, 0), 5, 0.2, 0.2, 0.2, 0.05);

            return 1.0;
        }
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        if (pet == null) return;
        Location deathLoc = pet.getLocation();
        World world = deathLoc.getWorld();

        try {
            if (world == null) return;

            world.playSound(deathLoc, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.5f);
            world.strikeLightningEffect(deathLoc);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, deathLoc, 1);

            if (!SummonPetManager.isOwnerReady(owner) || !world.equals(owner.getWorld())) return;

            double explosionDmg = 5000.0;
            if (pet.hasMetadata("Base_Damage_Snapshot")) {
                List<MetadataValue> snap = pet.getMetadata("Base_Damage_Snapshot");
                if (snap != null && !snap.isEmpty()) {
                    explosionDmg = snap.get(0).asDouble() * 3.0;
                }
            }

            for (Entity e : world.getNearbyEntities(deathLoc, 5, 3, 5)) {
                if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                if (!CombatManager.canTarget(owner, target)) continue;

                applyPetDamageWithLock(owner, pet, target, explosionDmg, true);
                StatusEffectManager.applySlow(target, StatusEffectManager.EffectSource.debuff(getId() + "_death", 1, owner), 30, 1.0, 7);
            }
        } finally {
            SummonPetManager.clearPetLifeStealPool(pet);
        }
    }

    private void applyPetDamageWithLock(Player owner, LivingEntity pet, LivingEntity target,
                                        double damage, boolean applySkillPenalty) {
        if (damage <= 0.0 || !SummonPetManager.isOwnerReady(owner) || pet == null) return;
        if (target == null || !target.isValid() || target.isDead()) return;
        if (!CombatManager.canTarget(owner, target)) return;

        RPGCore plugin = RPGCore.getInstance();
        boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
        if (!hadGhostLock) {
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
        }
        try {
            CombatManager.applyPetSkillDamage(owner, pet, target, damage, applySkillPenalty, true);
        } finally {
            if (!hadGhostLock) {
                owner.removeMetadata("Ghost_L_Blocker", plugin);
            }
        }
    }

    private boolean isSkillReady(LivingEntity pet, String skillName, long cooldownMillis) {
        long lastUsed = SummonPetManager.getLongMeta(pet, skillName, 0L);
        return lastUsed == 0L || (System.currentTimeMillis() - lastUsed) >= cooldownMillis;
    }

    private void setSkillCooldown(LivingEntity pet, String skillName) {
        pet.setMetadata(skillName, new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));
    }
}