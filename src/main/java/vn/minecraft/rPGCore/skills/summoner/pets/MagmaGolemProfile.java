package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MagmaGolemProfile implements IPetProfile, Listener {
    private static boolean isReflecting = false;
    private static final Map<Location, Set<UUID>> MAGMA_OWNERS = new HashMap<>();

    public MagmaGolemProfile() {
        RPGCore.getInstance().getServer().getPluginManager().registerEvents(this, RPGCore.getInstance());
    }

    @Override public String getId() { return "MagmaGolem"; }
    @Override public boolean isMagicDamage() { return false; }
    @Override public String getFusionTargetId() { return null; }
    @Override public String getFusionTargetName() { return null; }
    @Override public String getArchetype() { return "Vanguard"; }
    @Override public String getElement() { return "Fire"; }
    @Override public String getNameColor() { return "§4"; }

    @Override
    public double getBaseFlatDamage(int level) {
        return 50.0 + (level - 1) * 20.0; // Lv1: 50 | Lv10: 230 | Lv20: 430
    }

    @Override
    public double getWeaponScaling(int level) {
        return Math.min(1.0, 0.20 + (level * 0.04)); // Max 1.0x Scaling
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        RPGCore plugin = RPGCore.getInstance();
        RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
        if (rpgOwner == null) return;

        AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
        double ownerMaxHp = ownerHpAttr != null ? ownerHpAttr.getValue() : 1000.0;

        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;
        double cappedBonusHp = Math.min(finalHpBonus * 0.35, 600_000.0);
        double rawBaseHp = 15500 + (level * 1050) + cappedBonusHp;
        double baseHp = Math.max(1.0, Math.min(rawBaseHp, ownerMaxHp));

        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(baseHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));
        pet.setCollidable(false);

        pet.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 999999, 0, false, false));

        pet.getWorld().spawnParticle(Particle.EXPLOSION, pet.getLocation(), 1);
        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 50, 2.0, 2.0, 2.0, 0.1);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 1.0f, 0.5f);

        // ==========================================
        // MAIN AI LOOP
        // ==========================================
        new BukkitRunnable() {
            private final Map<Location, Material> originalBlocks = new HashMap<>();
            private final Map<Location, Long> transformationTimestamps = new HashMap<>();

            int leapCooldown = 100;
            long lastActiveSkillTime = System.currentTimeMillis();
            boolean isLeaping = false;
            int leapTicks = 0;
            int ticks = 0;

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    revertAllBlocks();
                    SummonPetManager.clearPetLifeStealPool(pet);
                    this.cancel();
                    return;
                }

                if (owner.isDead()) {
                    if (pet instanceof Mob mob) {
                        mob.setTarget(null);
                    }
                    isLeaping = false;
                    leapTicks = 0;
                    return;
                }
                ticks++;

                if (ticks % 4 == 0) {
                    pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation().add(0, 1.0, 0), 2, 0.6, 1.0, 0.6, 0.02);
                }

                if (owner.getWorld().equals(pet.getWorld())) {
                    Block blockUnderOwner = owner.getLocation().getBlock().getRelative(BlockFace.DOWN);
                    if (blockUnderOwner.getType() == Material.MAGMA_BLOCK
                            && transformationTimestamps.containsKey(blockUnderOwner.getLocation())) {
                        owner.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 10, 0, false, false));
                    }
                }

                LivingEntity bestTarget = SummonPetManager.getSmartTarget(owner);
                if (bestTarget != null) {
                    if (!bestTarget.isValid() || bestTarget.isDead()
                            || !bestTarget.getWorld().equals(pet.getWorld())
                            || pet.getLocation().distance(bestTarget.getLocation()) > 25.0) {
                        bestTarget = null;
                    }
                }

                if (pet instanceof Mob mob) {
                    mob.setTarget(bestTarget);
                }

                // AI đi theo chủ khi không có mục tiêu
                if (bestTarget == null && !isLeaping) {
                    if (!owner.getWorld().equals(pet.getWorld())) {
                        revertAllBlocks();
                        pet.teleport(owner.getLocation());
                    } else {
                        double dist = pet.getLocation().distance(owner.getLocation());
                        if (dist > 30.0) {
                            revertAllBlocks();
                            pet.teleport(owner.getLocation());
                        } else if (dist > 10.0) {
                            Vector diffOwner = owner.getLocation().toVector().subtract(pet.getLocation().toVector());
                            if (diffOwner.lengthSquared() > 0.0001) {
                                Vector dirToOwner = diffOwner.normalize();
                                pet.setVelocity(pet.getVelocity().setX(dirToOwner.getX() * 0.25).setZ(dirToOwner.getZ() * 0.25));
                            }
                        }
                    }
                }

                // 2. BIẾN ĐỔI ĐỊA HÌNH (Lây lan chậm)
                if (ticks % 10 == 0) {
                    handleTerrainTransformation(1);
                }

                // 3. SÁT THƯƠNG TỪ MAGMA
                if (ticks % 20 == 0) {
                    handleMagmaBlockDamage();
                }

                // 4. LOGIC NHẢY ĐẬP ĐẤT (CÀN LƯỚT)
                if (isLeaping) {
                    leapTicks++;
                    if (leapTicks >= 6 && (pet.isOnGround() || leapTicks >= 60)) {
                        isLeaping = false;
                        leapTicks = 0;

                        pet.getWorld().spawnParticle(Particle.EXPLOSION, pet.getLocation(), 2);
                        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 40, 2.0, 0.5, 2.0, 0.1);
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DAMAGE, 1.5f, 0.5f);
                        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 0.8f);

                        instantTransformTerrain(pet.getLocation(), 2);

                        if (owner.getWorld().equals(pet.getWorld())) {
                            Vector knockup = new Vector(0, 0.8, 0);
                            for (Entity e : pet.getNearbyEntities(5.0, 4.0, 5.0)) {
                                if (!(e instanceof LivingEntity hitTarget) || !hitTarget.isValid() || hitTarget.isDead()) continue;
                                if (!CombatManager.canTarget(owner, hitTarget)) continue;

                                // Truyền hệ số qua dealPetSkillDamage (overload 6 tham số) -> KHÔNG kích hoạt lồng onAttack()
                                SummonPetManager.dealPetSkillDamage(owner, pet, hitTarget, 1.50, true);
                                if (hitTarget.isValid() && !hitTarget.isDead()) {
                                    hitTarget.setVelocity(StatusEffectManager.calculateResistedVelocity(hitTarget, knockup));
                                    StatusEffectManager.applyBurn(hitTarget, 100);
                                }
                            }
                        }
                    }
                } else {
                    if (leapCooldown > 0) {
                        leapCooldown--;
                    } else if (bestTarget != null && owner.getWorld().equals(pet.getWorld())) {
                        double dist = pet.getLocation().distance(bestTarget.getLocation());
                        if (dist > 3.0 && dist < 15.0) {
                            Vector diff = bestTarget.getLocation().toVector().subtract(pet.getLocation().toVector());
                            if (diff.lengthSquared() > 0.0001) {
                                isLeaping = true;
                                leapTicks = 0;
                                leapCooldown = 100;
                                pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.5f, 0.8f);

                                Vector dir = diff.normalize().multiply(Math.max(1.0, dist * 0.18)).setY(0.7);
                                pet.setVelocity(dir);
                            }
                        }
                    }
                }

                // 5. KỸ NĂNG NÉM THIÊN THẠCH MAGMA
                if (!isLeaping && bestTarget != null && owner.getWorld().equals(pet.getWorld())
                        && System.currentTimeMillis() - lastActiveSkillTime >= 12000L) {
                    Location shootLoc = pet.getLocation().add(0, pet.getHeight() * 0.8, 0);
                    Vector diff = bestTarget.getLocation().add(0, bestTarget.getHeight() / 2.0, 0).toVector().subtract(shootLoc.toVector());
                    if (diff.lengthSquared() > 0.0001) {
                        lastActiveSkillTime = System.currentTimeMillis();
                        Vector dir = diff.normalize();

                        Location lookLoc = pet.getLocation().setDirection(dir);
                        pet.setRotation(lookLoc.getYaw(), lookLoc.getPitch());

                        pet.getWorld().playSound(shootLoc, Sound.ENTITY_GHAST_SHOOT, 1.5f, 0.5f);
                        shootMagmaChunk(owner, pet, shootLoc, dir.multiply(1.5));
                    }
                }
            }

            // ==========================================
            // CÁC HÀM XỬ LÝ ĐỊA HÌNH CỤC BỘ
            // ==========================================
            private void handleTerrainTransformation(int blocksPerTick) {
                Location center = pet.getLocation().clone().subtract(0, 1, 0);
                for (int i = 0; i < blocksPerTick; i++) {
                    double xX = Math.random() * 8 - 4;
                    double zZ = Math.random() * 8 - 4;
                    Block b = center.clone().add(xX, 0, zZ).getBlock();

                    if (b.getType().isOccluding()
                            && b.getType().getHardness() >= 0
                            && b.getType() != Material.BEDROCK
                            && b.getType() != Material.MAGMA_BLOCK
                            && !(b.getState() instanceof TileState)
                            && b.getRelative(BlockFace.UP).getType().isAir()) {
                        Location bLoc = b.getLocation();
                        transformationTimestamps.put(bLoc, System.currentTimeMillis());

                        if (!originalBlocks.containsKey(bLoc)) {
                            originalBlocks.put(bLoc, b.getType());
                            b.setType(Material.MAGMA_BLOCK);
                            MAGMA_OWNERS.computeIfAbsent(bLoc, k -> new HashSet<>()).add(owner.getUniqueId());
                        }
                    }
                }
            }

            private void instantTransformTerrain(Location loc, int radius) {
                Location center = loc.clone().subtract(0, 1, 0);
                for (int x = -radius; x <= radius; x++) {
                    for (int z = -radius; z <= radius; z++) {
                        Block b = center.clone().add(x, 0, z).getBlock();
                        if (b.getType().isOccluding()
                                && b.getType().getHardness() >= 0
                                && b.getType() != Material.BEDROCK
                                && b.getType() != Material.MAGMA_BLOCK
                                && !(b.getState() instanceof TileState)
                                && b.getRelative(BlockFace.UP).getType().isAir()) {
                            Location bLoc = b.getLocation();
                            transformationTimestamps.put(bLoc, System.currentTimeMillis());
                            if (!originalBlocks.containsKey(bLoc)) {
                                originalBlocks.put(bLoc, b.getType());
                                b.setType(Material.MAGMA_BLOCK);
                                MAGMA_OWNERS.computeIfAbsent(bLoc, k -> new HashSet<>()).add(owner.getUniqueId());
                            }
                        }
                    }
                }
            }

            private void handleMagmaBlockDamage() {
                if (!owner.getWorld().equals(pet.getWorld())) return;

                AttributeInstance currentHpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
                double golemMaxHp = currentHpAttr != null ? currentHpAttr.getValue() : 15500.0;

                for (Entity e : pet.getNearbyEntities(10.0, 4.0, 10.0)) {
                    if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
                    if (!CombatManager.canTarget(owner, target)) continue;

                    Block bUnder = target.getLocation().getBlock().getRelative(BlockFace.DOWN);
                    if (bUnder.getType() == Material.MAGMA_BLOCK && transformationTimestamps.containsKey(bUnder.getLocation())) {
                        // Overload 6 tham số (0.35): tránh kích hoạt lồng onAttack(), sau đó áp trần 0.8% máu tối đa Golem
                        double scaledDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, target, 0, 0.35);
                        double finalMagmaDmg = Math.min(golemMaxHp * 0.008, scaledDmg);

                        applyPetDamageWithLock(owner, pet, target, finalMagmaDmg, true);
                        if (target.isValid() && !target.isDead()) {
                            StatusEffectManager.applyBurn(target, 60);
                        }
                    }
                }
            }

            private void revertAllBlocks() {
                for (Map.Entry<Location, Material> entry : originalBlocks.entrySet()) {
                    Location bLoc = entry.getKey();
                    if (bLoc.getWorld() != null) {
                        bLoc.getBlock().setType(entry.getValue());
                    }
                    Set<UUID> owners = MAGMA_OWNERS.get(bLoc);
                    if (owners != null) {
                        owners.remove(owner.getUniqueId());
                        if (owners.isEmpty()) MAGMA_OWNERS.remove(bLoc);
                    }
                }
                originalBlocks.clear();
                transformationTimestamps.clear();
            }

        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ==========================================
    // ĐÒN ĐÁNH TAY AOE CỦA GOLEM
    // ==========================================
    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        if (!SummonPetManager.isOwnerReady(owner) || pet == null || !pet.isValid() || pet.isDead()) return 0.0;
        if (target == null || !target.isValid() || target.isDead()
                || !target.getWorld().equals(pet.getWorld())
                || !owner.getWorld().equals(pet.getWorld())) {
            return 1.0;
        }

        Location hitLoc = target.getLocation();
        pet.getWorld().playSound(hitLoc, Sound.ITEM_FIRECHARGE_USE, 1.0f, 0.8f);
        pet.getWorld().spawnParticle(Particle.LAVA, hitLoc.add(0, 1.0, 0), 3, 0.3, 0.3, 0.3, 0.05);

        for (Entity e : pet.getWorld().getNearbyEntities(hitLoc, 3.0, 3.0, 3.0)) {
            if (!(e instanceof LivingEntity aoeTarget) || !aoeTarget.isValid() || aoeTarget.isDead()) continue;
            if (!CombatManager.canTarget(owner, aoeTarget)) continue;

            if (!aoeTarget.equals(target)) {
                applyPetDamageWithLock(owner, pet, aoeTarget, baseDamage, true);
            }

            if (aoeTarget.isValid() && !aoeTarget.isDead()) {
                Vector diff = aoeTarget.getLocation().toVector().subtract(pet.getLocation().toVector());
                Vector kn = diff.lengthSquared() > 0.0001 ? diff.normalize().multiply(0.8) : new Vector(0, 0, 0);
                kn.setY(1.2);
                aoeTarget.setVelocity(StatusEffectManager.calculateResistedVelocity(aoeTarget, kn));
                StatusEffectManager.applyBurn(aoeTarget, 100);
            }
        }
        return 1.0;
    }

    // ==========================================
    // KỸ NĂNG NÉM MAGMA KHỔNG LỒ
    // ==========================================
    private void shootMagmaChunk(Player owner, LivingEntity pet, Location start, Vector dir) {
        new BukkitRunnable() {
            final Location current = start.clone();
            int ticks = 0;

            @Override
            public void run() {
                World world = current.getWorld();
                if (ticks++ > 30 || world == null || !pet.isValid() || pet.isDead()
                        || !SummonPetManager.isOwnerReady(owner)
                        || !world.equals(pet.getWorld()) || !world.equals(owner.getWorld())
                        || !world.isChunkLoaded(current.getBlockX() >> 4, current.getBlockZ() >> 4)) {
                    this.cancel();
                    return;
                }

                current.add(dir);
                world.spawnParticle(Particle.FLAME, current, 30, 0.7, 0.7, 0.7, 0.05);
                world.spawnParticle(Particle.LAVA, current, 5, 0.4, 0.4, 0.4, 0);

                if (current.getBlock().getType().isSolid()) {
                    triggerMeteorExplosion(owner, pet, current);
                    this.cancel();
                    return;
                }

                for (Entity e : world.getNearbyEntities(current, 1.5, 1.5, 1.5)) {
                    if (e instanceof LivingEntity hit && hit.isValid() && !hit.isDead()
                            && CombatManager.canTarget(owner, hit)) {
                        triggerMeteorExplosion(owner, pet, current);
                        this.cancel();
                        return;
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    private void triggerMeteorExplosion(Player owner, LivingEntity pet, Location loc) {
        World world = loc.getWorld();
        if (world == null || !SummonPetManager.isOwnerReady(owner) || !world.equals(owner.getWorld())) return;

        world.spawnParticle(Particle.EXPLOSION, loc, 1);
        world.spawnParticle(Particle.LAVA, loc, 30, 2.0, 2.0, 2.0, 0.2);
        world.playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.8f);

        for (Entity e : world.getNearbyEntities(loc, 4.0, 4.0, 4.0)) {
            if (!(e instanceof LivingEntity target) || !target.isValid() || target.isDead()) continue;
            if (!CombatManager.canTarget(owner, target)) continue;

            // Truyền hệ số qua dealPetSkillDamage (overload 6 tham số) -> KHÔNG kích hoạt lồng onAttack()
            SummonPetManager.dealPetSkillDamage(owner, pet, target, 1.40, true);
            if (target.isValid() && !target.isDead()) {
                StatusEffectManager.applyBurn(target, 100);
            }
        }
    }

    // ==========================================
    // LOGIC PHẢN SÁT THƯƠNG 10%
    // ==========================================
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (isReflecting || !(event.getEntity() instanceof LivingEntity pet)) return;
        if (!pet.isValid() || pet.isDead()) return;
        if (!SummonPetManager.isPetType(pet, getId())) return;
        if (!pet.hasMetadata("Summoner_Pet") || pet.getMetadata("Summoner_Pet").isEmpty()) return;

        if (!(event.getDamager() instanceof LivingEntity attacker)) return;
        if (attacker.equals(pet) || !attacker.isValid() || attacker.isDead()
                || !attacker.getWorld().equals(pet.getWorld())) return;

        Player owner;
        try {
            owner = RPGCore.getInstance().getServer().getPlayer(UUID.fromString(pet.getMetadata("Summoner_Pet").get(0).asString()));
        } catch (IllegalArgumentException e) {
            return;
        }

        if (!SummonPetManager.isOwnerReady(owner) || !owner.getWorld().equals(pet.getWorld())) return;
        if (!CombatManager.canTarget(owner, attacker)) return;

        double reflectedDmg = event.getDamage() * 0.10;
        if (reflectedDmg <= 0.0) return;

        isReflecting = true;
        try {
            applyPetDamageWithLock(owner, pet, attacker, reflectedDmg, true);
        } finally {
            isReflecting = false;
        }

        if (attacker.isValid() && !attacker.isDead()) {
            attacker.getWorld().spawnParticle(Particle.FLAME, attacker.getLocation().add(0, 1.0, 0), 2, 0.2, 0.2, 0.2, 0.02);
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

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        if (pet == null) return;
        try {
            World world = pet.getWorld();
            if (world != null) {
                world.spawnParticle(Particle.EXPLOSION, pet.getLocation(), 1);
                world.spawnParticle(Particle.LAVA, pet.getLocation(), 40, 2.0, 2.0, 2.0, 0.2);
                world.playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 1.5f, 0.5f);
            }
        } finally {
            SummonPetManager.clearPetLifeStealPool(pet);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPetHitOwner(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Entity damager = event.getDamager();
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }

        if (!damager.hasMetadata("Pet_Type") || damager.getMetadata("Pet_Type").isEmpty()
                || !damager.getMetadata("Pet_Type").get(0).asString().equals(getId())) return;
        if (!damager.hasMetadata("Summoner_Pet") || damager.getMetadata("Summoner_Pet").isEmpty()) return;

        if (damager.getMetadata("Summoner_Pet").get(0).asString().equals(victim.getUniqueId().toString())) {
            event.setCancelled(true);
            if (damager instanceof Mob mob) {
                mob.setTarget(null);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOwnerHotFloor(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.HOT_FLOOR) return;
        if (!(event.getEntity() instanceof Player player)) return;

        Location base = player.getLocation();
        double halfWidth = 0.31;
        double[] offsets = {-halfWidth, halfWidth};
        for (double ox : offsets) {
            for (double oz : offsets) {
                Location checkLoc = base.clone().add(ox, -0.1, oz).getBlock().getLocation();
                Set<UUID> owners = MAGMA_OWNERS.get(checkLoc);
                if (owners != null && owners.contains(player.getUniqueId())) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }
}