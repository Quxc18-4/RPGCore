package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class MagmaGolemProfile implements IPetProfile, Listener {
    private static boolean isReflecting = false;
    private static final Map<Location, java.util.Set<UUID>> MAGMA_OWNERS = new HashMap<>();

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
        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());
        if (rpgOwner == null) return;

        // [TOÁN HỌC]: Đã cộng dồn lượng máu khổng lồ của các thú hiến tế (extraArgs[1])
        org.bukkit.attribute.AttributeInstance ownerHpAttr = owner.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        // Đồng bộ nguồn máu tối đa của chủ giống hệt CopperGolemProfile
        double ownerMaxHp = ownerHpAttr != null ? ownerHpAttr.getValue() : 1000.0;

        double finalHpBonus = extraArgs.length > 1 ? extraArgs[1] : 0;
        double cappedBonusHp = Math.min(finalHpBonus * 0.35, 600_000.0);
        double rawBaseHp = 15500 + (level * 1050) + cappedBonusHp;
        double baseHp = Math.max(1.0, Math.min(rawBaseHp, ownerMaxHp));

        org.bukkit.attribute.AttributeInstance hpAttr = pet.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(baseHp);
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(RPGCore.getInstance(), owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(RPGCore.getInstance(), getId()));
        pet.setCollidable(false);

        pet.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE, 999999, 0, false, false));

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
                if (!pet.isValid() || pet.isDead() || !owner.isOnline() || rpgOwner == null) {
                    revertAllBlocks();
                    this.cancel();
                    return;
                }

                if (owner.isDead()) {
                    if (pet instanceof org.bukkit.entity.Mob) {
                        ((org.bukkit.entity.Mob) pet).setTarget(null);
                    }
                    isLeaping = false;
                    leapTicks = 0;
                    return;
                }
                ticks++;

                if (ticks % 4 == 0) {
                    pet.getWorld().spawnParticle(Particle.FLAME, pet.getLocation().add(0, 1.0, 0), 2, 0.6, 1.0, 0.6, 0.02);
                }

                Block blockUnderOwner = owner.getLocation().getBlock().getRelative(BlockFace.DOWN);
                if (blockUnderOwner.getType() == Material.MAGMA_BLOCK && transformationTimestamps.containsKey(blockUnderOwner.getLocation())) {
                    owner.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE, 10, 0, false, false));
                }

                // [BƯỚC 4]: ĐỌC LỆNH TỪ TRẠM CHỈ HUY
                LivingEntity bestTarget = vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager.getSmartTarget(owner);

                if (bestTarget != null) {
                    // Nếu cách quá xa (25 block) hoặc khác thế giới thì Golem không thèm nhảy tới
                    if (!bestTarget.getWorld().equals(pet.getWorld()) || pet.getLocation().distance(bestTarget.getLocation()) > 25.0) {
                        bestTarget = null;
                    }
                }

                // Set mục tiêu cho hệ thống Vanilla hỗ trợ
                if (pet instanceof org.bukkit.entity.Mob) {
                    ((org.bukkit.entity.Mob) pet).setTarget(bestTarget);
                }

                // ==========================================
                // AI ĐI THEO CHỦ (Khi không có mục tiêu)
                // ==========================================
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
                    handleTerrainTransformation(1); // Chỉ lây lan 1 block mỗi 0.5s để đỡ lag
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

                        for (org.bukkit.entity.Entity e : pet.getNearbyEntities(5.0, 4.0, 5.0)) {
                            if (e instanceof LivingEntity && !e.isDead() && e.isValid() && CombatManager.canTarget(owner, e)) {
                                LivingEntity hitTarget = (LivingEntity) e;
                                double baseDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, hitTarget, 0);

                                owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                                try {
                                    CombatManager.applySkillDamage(owner, hitTarget, baseDmg * 1.50);
                                } finally {
                                    owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                                }

                                hitTarget.setVelocity(new Vector(0, 0.8, 0));
                                hitTarget.setFireTicks(100);
                            }
                        }
                    }
                } else {
                    if (leapCooldown > 0) {
                        leapCooldown--;
                    } else if (bestTarget != null) {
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
                if (!isLeaping && bestTarget != null && System.currentTimeMillis() - lastActiveSkillTime >= 12000) {
                    Location shootLoc = pet.getLocation().add(0, pet.getHeight() * 0.8, 0);
                    Vector diff = bestTarget.getLocation().add(0, bestTarget.getHeight() / 2, 0).toVector().subtract(shootLoc.toVector());
                    if (diff.lengthSquared() > 0.0001) {
                        lastActiveSkillTime = System.currentTimeMillis();
                        Vector dir = diff.normalize();

                        Location lookLoc = pet.getLocation().setDirection(dir);
                        pet.setRotation(lookLoc.getYaw(), lookLoc.getPitch());

                        pet.getWorld().playSound(shootLoc, Sound.ENTITY_GHAST_SHOOT, 1.5f, 0.5f);
                        shootMagmaChunk(owner, rpgOwner, pet, shootLoc, dir.multiply(1.5));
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
                            && !(b.getState() instanceof org.bukkit.block.TileState)
                            && b.getRelative(BlockFace.UP).getType().isAir()) {
                        Location bLoc = b.getLocation();
                        transformationTimestamps.put(bLoc, System.currentTimeMillis());

                        if (!originalBlocks.containsKey(bLoc)) {
                            originalBlocks.put(bLoc, b.getType());
                            b.setType(Material.MAGMA_BLOCK);
                            MAGMA_OWNERS.computeIfAbsent(bLoc, k -> new java.util.HashSet<>()).add(owner.getUniqueId());
                        }
                    }
                }
            }

            // Hàm tạo bãi dung nham ngay lập tức khi nhảy dậm đất
            private void instantTransformTerrain(Location loc, int radius) {
                Location center = loc.clone().subtract(0, 1, 0);
                for (int x = -radius; x <= radius; x++) {
                    for (int z = -radius; z <= radius; z++) {
                        Block b = center.clone().add(x, 0, z).getBlock();
                        if (b.getType().isOccluding()
                                && b.getType().getHardness() >= 0
                                && b.getType() != Material.BEDROCK
                                && b.getType() != Material.MAGMA_BLOCK
                                && !(b.getState() instanceof org.bukkit.block.TileState)
                                && b.getRelative(BlockFace.UP).getType().isAir()) {
                            Location bLoc = b.getLocation();
                            transformationTimestamps.put(bLoc, System.currentTimeMillis());
                            if (!originalBlocks.containsKey(bLoc)) {
                                originalBlocks.put(bLoc, b.getType());
                                b.setType(Material.MAGMA_BLOCK);
                                MAGMA_OWNERS.computeIfAbsent(bLoc, k -> new java.util.HashSet<>()).add(owner.getUniqueId());
                            }
                        }
                    }
                }
            }

            private void handleMagmaBlockDamage() {
                for (org.bukkit.entity.Entity e : pet.getNearbyEntities(10.0, 4.0, 10.0)) {
                    if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                        LivingEntity target = (LivingEntity) e;
                        Block bUnder = target.getLocation().getBlock().getRelative(BlockFace.DOWN);

                        if (bUnder.getType() == Material.MAGMA_BLOCK && transformationTimestamps.containsKey(bUnder.getLocation())) {
                            // Giới hạn kép: 0.8% máu tối đa Golem và không vượt quá 35% sát thương cơ bản
                            org.bukkit.attribute.AttributeInstance hpAttr = pet.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                            double golemMaxHp = hpAttr != null ? hpAttr.getValue() : 15500.0;
                            double baseDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, target, 0);
                            double finalMagmaDmg = Math.min(golemMaxHp * 0.008, baseDmg * 0.35);

                            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                            try {
                                CombatManager.applySkillDamage(owner, target, finalMagmaDmg);
                            } finally {
                                owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                            }

                            target.setFireTicks(60); // Bốc cháy 3s
                        }
                    }
                }
            }

            private void revertAllBlocks() {
                for (Map.Entry<Location, Material> entry : originalBlocks.entrySet()) {
                    Location bLoc = entry.getKey();
                    bLoc.getBlock().setType(entry.getValue());
                    java.util.Set<UUID> owners = MAGMA_OWNERS.get(bLoc);
                    if (owners != null) {
                        owners.remove(owner.getUniqueId());
                        if (owners.isEmpty()) MAGMA_OWNERS.remove(bLoc);
                    }
                }
                originalBlocks.clear();
                transformationTimestamps.clear();
            }

        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    // ==========================================
    // ĐÒN ĐÁNH TAY AOE CỦA GOLEM
    // ==========================================
    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        if (owner == null || !owner.isOnline() || owner.isDead() || !target.getWorld().equals(pet.getWorld())) {
            return 1.0;
        }
        Location hitLoc = target.getLocation();
        pet.getWorld().playSound(hitLoc, Sound.ITEM_FIRECHARGE_USE, 1.0f, 0.8f);
        pet.getWorld().spawnParticle(Particle.LAVA, hitLoc.add(0, 1.0, 0), 3, 0.3, 0.3, 0.3, 0.05);

        RPGPlayer rpgOwner = RPGCore.getInstance().getPlayerManager().getRPGPlayer(owner.getUniqueId());

        for (org.bukkit.entity.Entity e : pet.getWorld().getNearbyEntities(hitLoc, 3.0, 3.0, 3.0)) {
            if (e instanceof LivingEntity && !e.isDead() && e.isValid() && CombatManager.canTarget(owner, e)) {
                LivingEntity aoeTarget = (LivingEntity) e;

                Vector diff = aoeTarget.getLocation().toVector().subtract(pet.getLocation().toVector());
                Vector kn = diff.lengthSquared() > 0.0001 ? diff.normalize().multiply(0.8) : new Vector(0, 0, 0);
                kn.setY(1.2);
                aoeTarget.setVelocity(kn);
                aoeTarget.setFireTicks(100);

                if (!aoeTarget.equals(target) && rpgOwner != null) {
                    owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                    try {
                        CombatManager.applySkillDamage(owner, aoeTarget, baseDamage);
                    } finally {
                        owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                    }
                }
            }
        }
        return 1.0;
    }

    // ==========================================
    // KỸ NĂNG NÉM MAGMA KHỔNG LỒ (ĐÃ TĂNG KÍCH CỠ)
    // ==========================================
    private void shootMagmaChunk(Player owner, RPGPlayer rpgOwner, LivingEntity pet, Location start, Vector dir) {
        new BukkitRunnable() {
            Location current = start.clone();
            int ticks = 0;

            @Override
            public void run() {
                if (ticks++ > 30 || !pet.isValid() || pet.isDead() || !owner.isOnline() || owner.isDead()
                        || !current.getWorld().equals(pet.getWorld()) || !current.getWorld().equals(owner.getWorld())) {
                    this.cancel();
                    return;
                }

                current.add(dir);
                // Tạo một quả cầu lửa cực kỳ dày đặc để dễ nhìn thấy
                pet.getWorld().spawnParticle(Particle.FLAME, current, 30, 0.7, 0.7, 0.7, 0.05);
                pet.getWorld().spawnParticle(Particle.LAVA, current, 5, 0.4, 0.4, 0.4, 0);

                if (current.getBlock().getType().isSolid()) {
                    triggerMeteorExplosion(owner, rpgOwner, pet, current);
                    this.cancel(); return;
                }

                for (org.bukkit.entity.Entity e : pet.getWorld().getNearbyEntities(current, 1.5, 1.5, 1.5)) {
                    if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                        triggerMeteorExplosion(owner, rpgOwner, pet, current);
                        this.cancel(); return;
                    }
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    private void triggerMeteorExplosion(Player owner, RPGPlayer rpgOwner, LivingEntity pet, Location loc) {
        pet.getWorld().spawnParticle(Particle.EXPLOSION, loc, 1);
        pet.getWorld().spawnParticle(Particle.LAVA, loc, 30, 2.0, 2.0, 2.0, 0.2);
        pet.getWorld().playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.8f);

        for (org.bukkit.entity.Entity e : pet.getWorld().getNearbyEntities(loc, 4.0, 4.0, 4.0)) {
            if (e instanceof LivingEntity && CombatManager.canTarget(owner, e)) {
                LivingEntity target = (LivingEntity) e;
                double calculatedDmg = CombatManager.calculatePetDamage(owner, rpgOwner, pet, target, 0);

                owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
                try {
                    CombatManager.applySkillDamage(owner, target, calculatedDmg * 1.40);
                } finally {
                    owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                }

                target.setFireTicks(100);
            }
        }
    }

    // ==========================================
    // LOGIC PHẢN SÁT THƯƠNG 10%
    // ==========================================
    @EventHandler
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        if (event.isCancelled() || isReflecting || !(event.getEntity() instanceof LivingEntity)) return;
        LivingEntity pet = (LivingEntity) event.getEntity();

        if (!pet.hasMetadata("Pet_Type") || pet.getMetadata("Pet_Type").isEmpty()
                || !pet.getMetadata("Pet_Type").get(0).asString().equals(getId())) return;
        if (!pet.hasMetadata("Summoner_Pet") || pet.getMetadata("Summoner_Pet").isEmpty()) return;

        if (!(event.getDamager() instanceof LivingEntity)) return;
        LivingEntity attacker = (LivingEntity) event.getDamager();
        if (attacker.equals(pet) || !attacker.isValid() || attacker.isDead()
                || !attacker.getWorld().equals(pet.getWorld())) return;

        Player owner;
        try {
            owner = RPGCore.getInstance().getServer().getPlayer(UUID.fromString(pet.getMetadata("Summoner_Pet").get(0).asString()));
        } catch (IllegalArgumentException e) {
            return;
        }

        if (owner != null && owner.isOnline() && !owner.isDead() && CombatManager.canTarget(owner, attacker)) {
            double reflectedDmg = event.getDamage() * 0.10;
            if (reflectedDmg <= 0) return;

            isReflecting = true;
            owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(RPGCore.getInstance(), true));
            try {
                CombatManager.applySkillDamage(owner, attacker, reflectedDmg);
            } finally {
                owner.removeMetadata("Ghost_L_Blocker", RPGCore.getInstance());
                isReflecting = false;
            }

            attacker.getWorld().spawnParticle(Particle.FLAME, attacker.getLocation().add(0, 1.0, 0), 2, 0.2, 0.2, 0.2, 0.02);
        }
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        pet.getWorld().spawnParticle(Particle.EXPLOSION, pet.getLocation(), 1);
        pet.getWorld().spawnParticle(Particle.LAVA, pet.getLocation(), 40, 2.0, 2.0, 2.0, 0.2);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 1.5f, 0.5f);
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void onPetHitOwner(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player victim = (Player) event.getEntity();

        org.bukkit.entity.Entity damager = event.getDamager();
        if (damager instanceof org.bukkit.entity.Projectile) {
            Object shooter = ((org.bukkit.entity.Projectile) damager).getShooter();
            if (shooter instanceof org.bukkit.entity.Entity) {
                damager = (org.bukkit.entity.Entity) shooter;
            }
        }

        if (!damager.hasMetadata("Pet_Type") || damager.getMetadata("Pet_Type").isEmpty()
                || !damager.getMetadata("Pet_Type").get(0).asString().equals(getId())) return;
        if (!damager.hasMetadata("Summoner_Pet") || damager.getMetadata("Summoner_Pet").isEmpty()) return;

        if (damager.getMetadata("Summoner_Pet").get(0).asString().equals(victim.getUniqueId().toString())) {
            event.setCancelled(true);
            if (damager instanceof org.bukkit.entity.Mob) {
                ((org.bukkit.entity.Mob) damager).setTarget(null);
            }
        }
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void onOwnerHotFloor(org.bukkit.event.entity.EntityDamageEvent event) {
        if (event.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.HOT_FLOOR) return;
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();

        Location base = player.getLocation();
        double halfWidth = 0.31;
        double[] offsets = {-halfWidth, halfWidth};
        for (double ox : offsets) {
            for (double oz : offsets) {
                Location checkLoc = base.clone().add(ox, -0.1, oz).getBlock().getLocation();
                java.util.Set<UUID> owners = MAGMA_OWNERS.get(checkLoc);
                if (owners != null && owners.contains(player.getUniqueId())) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }
}