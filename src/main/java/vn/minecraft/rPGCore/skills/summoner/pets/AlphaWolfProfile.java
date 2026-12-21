package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

public class AlphaWolfProfile implements IPetProfile, Listener {

    @Override public String getId() { return "AlphaSpiritWolf"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) { return 50.0 + (level - 1) * 20.0; }

    @Override
    public double getWeaponScaling(int level) { return 2.0 + (level * 0.8); }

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
                // Nếu thú đã chết hoặc biến mất thì tự hủy vòng lặp
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);

                // Ép Vanilla AI phải khóa mục tiêu này để chạy tới cắn
                if (pet instanceof org.bukkit.entity.Mob) {
                    if (!pet.getPassengers().isEmpty()) {
                        ((org.bukkit.entity.Mob) pet).setTarget(null);
                    } else {
                        ((org.bukkit.entity.Mob) pet).setTarget(smartTarget);
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 5L);
    }

    // ==========================================
    // CƠ CHẾ CƯỠI, LÁI (WASD + SPACE) & LEO 2 BLOCK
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
                    // Hủy vòng lặp và trả chỉ số gốc nếu sói chết hoặc người chơi xuống xe
                    if (pet.isDead() || !pet.isValid() || !player.isOnline()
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

                    // Xoay đầu sói theo góc nhìn người chơi
                    pet.setRotation(player.getLocation().getYaw(), player.getLocation().getPitch());

                    // 1. Tính vector di chuyển từ phím WASD (không cầm LEAD cũng có thể dừng ngay)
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
                        // Buông phím -> phanh đứng yên mượt (không trượt tự do)
                        vx = pet.getVelocity().getX() * 0.2;
                        vz = pet.getVelocity().getZ() * 0.2;
                    }

                    // 2. Nhảy khi bấm Space (khi sói chạm đất)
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
        if (entity instanceof LivingEntity living && isAlphaWolf(living)) {
            living.setFallDistance(0.0f);
            event.setCancelled(true);
            return;
        }

        if (entity instanceof Player player) {
            Entity vehicle = player.getVehicle();
            if (vehicle instanceof LivingEntity living && isAlphaWolf(living)) {
                player.setFallDistance(0.0f);
                living.setFallDistance(0.0f);
                event.setCancelled(true);
            }
        }
    }

    private boolean isAlphaWolf(LivingEntity entity) {
        return entity.hasMetadata("Pet_Type")
                && !entity.getMetadata("Pet_Type").isEmpty()
                && getId().equals(entity.getMetadata("Pet_Type").get(0).asString());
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
        if (!pet.getPassengers().isEmpty()) return 0.0;

        double maxHp = pet.getAttribute(Attribute.MAX_HEALTH) != null ? pet.getAttribute(Attribute.MAX_HEALTH).getValue() : 100;
        double currentHp = pet.getHealth();
        double scale = pet.getAttribute(Attribute.SCALE) != null ? pet.getAttribute(Attribute.SCALE).getValue() : 1.0;

        boolean forceThunder = false;

        if (currentHp <= maxHp * 0.3 && !pet.hasMetadata("Alpha_Thunder_Used")) {
            pet.setMetadata("Alpha_Thunder_Used", new FixedMetadataValue(RPGCore.getInstance(), true));
            pet.setNoDamageTicks(40);
            pet.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, pet.getLocation().add(0, 1.5, 0), 50, 0.5, 0.5, 0.5, 0.2);
            owner.sendMessage("§c§l[Cảnh báo] §fLinh Lang Vương nổi điên (Dưới 30% HP)!");
            forceThunder = true;
        }

        double random = Math.random() * 100;

        boolean tryThunder = forceThunder || (random <= 5);
        boolean tryTail    = !tryThunder && (random <= 20);
        boolean tryClaw    = !tryThunder && !tryTail && (random <= 40);
        boolean tryBite    = !tryThunder && !tryTail && !tryClaw && (random <= 60);

        if (tryThunder && (forceThunder || isSkillReady(pet, "Alpha_CD_Thunder", 30000))) {
            setSkillCooldown(pet, "Alpha_CD_Thunder");

            double radius = 4.0 + (scale * 0.5);
            owner.sendMessage("§e§l[Linh Lang Vương] §fThi triển §cTrận Đồ Sấm Sét§f!");
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.2f);

            StatusEffectManager.applyEffect(target, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 7);
            java.util.List<LivingEntity> markedTargets = new java.util.ArrayList<>();

            for (Entity e : pet.getNearbyEntities(radius, 3, radius)) {
                if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                    LivingEntity victim = (LivingEntity) e;
                    Vector push = victim.getLocation().toVector().subtract(pet.getLocation().toVector()).normalize().multiply(1.5).setY(0.5);
                    victim.setVelocity(push);
                    StatusEffectManager.applyEffect(victim, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 7);

                    if (victim != target) {
                        markedTargets.add(victim);
                    }
                }
            }

            new BukkitRunnable() {
                int ticks = 0;
                @Override
                public void run() {
                    if (ticks < 20) {
                        for (int i = 0; i < 360; i += 30) {
                            double rad = Math.toRadians(i + (ticks * 10));
                            Location pLoc = pet.getLocation().clone().add(Math.cos(rad) * radius, 0.2, Math.sin(rad) * radius);
                            pet.getWorld().spawnParticle(Particle.WITCH, pLoc, 1, 0, 0, 0, 0);
                        }
                        ticks++;
                    } else {
                        pet.getWorld().strikeLightningEffect(pet.getLocation());
                        for (LivingEntity markedVictim : markedTargets) {
                            if (markedVictim.isValid() && !markedVictim.isDead() && CombatManager.canTarget(owner, markedVictim)) {
                                markedVictim.getWorld().strikeLightningEffect(markedVictim.getLocation());
                                CombatManager.applySkillDamage(owner, markedVictim, baseDamage * 3.0);
                                StatusEffectManager.applyEffect(markedVictim, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 7);
                            }
                        }
                        this.cancel();
                    }
                }
            }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);

            return 3.0;
        } else if (tryTail && isSkillReady(pet, "Alpha_CD_Tail", 12000)) {
            setSkillCooldown(pet, "Alpha_CD_Tail");

            double radius = 3.0 + (scale * 0.3);
            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.0f, 0.5f);

            StatusEffectManager.applyEffect(target, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 7);
            target.setVelocity(target.getVelocity().add(new Vector(0, 0.6 + (scale * 0.2), 0)));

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
                    pet.getWorld().spawnParticle(Particle.EXPLOSION, pet.getLocation().add(0, yOffset, 0), 2, radius * 0.5, 0.5, radius * 0.5, 0);
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.2f);

                    for (Entity e : pet.getWorld().getNearbyEntities(pet.getLocation(), radius, 2, radius)) {
                        if (e instanceof LivingEntity && e != target && CombatManager.canTarget(owner, e)) {
                            LivingEntity aoeTarget = (LivingEntity) e;
                            CombatManager.applySkillDamage(owner, aoeTarget, baseDamage * 1.4);
                            aoeTarget.setVelocity(aoeTarget.getVelocity().add(new Vector(0, 0.6 + (scale * 0.2), 0)));
                            StatusEffectManager.applyEffect(aoeTarget, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 7);
                        }
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), 2L);

            return 1.4;
        } else if (tryClaw && isSkillReady(pet, "Alpha_CD_Claw", 9000)) {
            setSkillCooldown(pet, "Alpha_CD_Claw");

            pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.2f);
            Vector dir = pet.getLocation().getDirection().setY(0).normalize();
            Location center = pet.getLocation().clone().add(0, 1.2, 0).add(dir.clone().multiply(1.5));

            Vector right = dir.clone().crossProduct(new Vector(0, 1, 0)).normalize();
            Vector up = new Vector(0, 1, 0);

            double length = 1.2;
            double spacing = 0.8;

            // [MỚI]: 50% cơ hội quào bằng tay trái (\), 50% bằng tay phải (/)
            boolean isLeftClaw = Math.random() < 0.5;

            for (int i = -1; i <= 1; i++) {
                Location lineCenter = center.clone().add(right.clone().multiply(i * spacing));

                for (double t = -length; t <= length; t += 0.1) {
                    // Toán học Vector: Nếu là tay trái thì đổi dấu chiều Y để đường cào ngược lại
                    double yDirection = isLeftClaw ? -t : t;
                    Vector offset = right.clone().multiply(t).add(up.clone().multiply(yDirection));
                    Location point = lineCenter.clone().add(offset);

                    pet.getWorld().spawnParticle(Particle.CRIT, point, 1, 0, 0, 0, 0);
                    Particle.DustOptions whiteDust = new Particle.DustOptions(org.bukkit.Color.WHITE, 1.5f);
                    pet.getWorld().spawnParticle(Particle.DUST, point, 1, 0, 0, 0, 0, whiteDust);
                }
            }

            pet.getWorld().spawnParticle(Particle.SWEEP_ATTACK, center, 5, 1.0, 0.2, 1.0, 0);

            new BukkitRunnable() {
                @Override
                public void run() {
                    for (Entity e : pet.getWorld().getNearbyEntities(pet.getLocation(), 4, 2, 4)) {
                        if (e instanceof LivingEntity && e != target && CombatManager.canTarget(owner, e)) {
                            Vector toTarget = e.getLocation().toVector().subtract(pet.getLocation().toVector()).setY(0).normalize();
                            if (dir.dot(toTarget) >= 0) {
                                CombatManager.applySkillDamage(owner, (LivingEntity) e, baseDamage * 1.6);
                            }
                        }
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), 1L);

            return 1.6;
        } else if (tryBite && isSkillReady(pet, "Alpha_CD_Bite", 6000)) {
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
        // [Giữ nguyên logic nổ tung khi chết]
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.5f);
        pet.getWorld().strikeLightningEffect(pet.getLocation());
        pet.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, pet.getLocation(), 1);

        double explosionDmg = pet.hasMetadata("Base_Damage_Snapshot") ? pet.getMetadata("Base_Damage_Snapshot").get(0).asDouble() * 3.0 : 5000;

        for (Entity e : pet.getWorld().getNearbyEntities(pet.getLocation(), 5, 3, 5)) {
            if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                LivingEntity target = (LivingEntity) e;

                owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                CombatManager.applySkillDamage(owner, target, explosionDmg);
                owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());

                // Sói gầm/nổ: Khống chế nặng (Root 100% tốc chạy vì Amp 7)
                StatusEffectManager.applySlow(target, 30, 1.0, 7);
            }
        }
    }

    // ==========================================
    // HELPER: QUẢN LÝ HỒI CHIÊU KỸ NĂNG (COOLDOWN)
    // ==========================================
    private boolean isSkillReady(LivingEntity pet, String skillName, long cooldownMillis) {
        if (!pet.hasMetadata(skillName)) return true;
        long lastUsed = pet.getMetadata(skillName).get(0).asLong();
        return (System.currentTimeMillis() - lastUsed) >= cooldownMillis;
    }

    private void setSkillCooldown(LivingEntity pet, String skillName) {
        pet.setMetadata(skillName, new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));
    }
}