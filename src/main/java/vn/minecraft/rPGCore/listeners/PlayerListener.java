package vn.minecraft.rPGCore.listeners;

import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil;
import vn.minecraft.rPGCore.equipment.EquipmentTagUtil.ResolvedWeapon;
import vn.minecraft.rPGCore.jobs.core.JobManager;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.DurabilityManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.PlayerManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;
import vn.minecraft.rPGCore.ui.BossBarManager;

import static vn.minecraft.rPGCore.RPGCore.getInstance;

public class PlayerListener implements Listener {

    private final PlayerManager playerManager;
    private final BossBarManager bossBarManager;
    private final EquipmentListener equipmentListener;
    private final java.util.Map<java.util.UUID, Long> lastFireDamageTimers = new java.util.HashMap<>();

    public PlayerListener(PlayerManager playerManager, BossBarManager bossBarManager) {
        this.playerManager = playerManager;
        this.bossBarManager = bossBarManager;
        this.equipmentListener = new EquipmentListener(playerManager);
    }

    // ==========================================
    // 1. HÀM KIỂM TRA VŨ KHÍ DÙNG CHUNG (Ủy quyền toàn bộ sang EquipmentTagUtil)
    // ==========================================
    /** Kiểm tra có được phép cầm/đánh thường bằng vũ khí này không (gồm vũ khí "all" và Dân Thường cầm chéo) */
    public static boolean isValidWeaponForClass(ItemStack weapon, String classId) {
        if (weapon == null || weapon.getType().isAir() || classId == null) return false;
        ResolvedWeapon w = EquipmentTagUtil.resolveWeapon(weapon);
        if (w == null) return false;

        // Dân Thường được cầm mọi vũ khí (tất cả lẫn chuyên biệt), phạt 30% ST xử lý ở luồng tính sát thương
        if ("commoner".equalsIgnoreCase(classId)) return true;
        if ("all".equalsIgnoreCase(w.classReq())) return true;
        return classId.equalsIgnoreCase(w.classReq());
    }

    /** Kiểm tra đúng vũ khí CHUYÊN BIỆT của class để cho phép thi triển kỹ năng class & khóa phím F */
    public static boolean isSpecializedClassWeapon(ItemStack weapon, String classId) {
        if (weapon == null || weapon.getType().isAir() || classId == null) return false;
        if ("commoner".equalsIgnoreCase(classId)) return false;
        ResolvedWeapon w = EquipmentTagUtil.resolveWeapon(weapon);
        return w != null && classId.equalsIgnoreCase(w.classReq());
    }

    // ==========================================
    // 2. CỔNG ĐIỀU PHỐI CLICK CHUỘT (Delegation)
    // ==========================================
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;

        if (player.hasMetadata("Is_Casting")) return;

        // Chặn tuyệt đối đòn đánh cơ bản (LEFT CLICK) khi đang múa Combo.
        // Nhưng CHO PHÉP Chuột Phải đi qua để dùng các kỹ năng đặc biệt của Class (như Unsummon).
        if (player.hasMetadata("Is_Combo_Casting")) {
            if (event.getAction().name().contains("LEFT")) {
                return;
            }
        }

        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null || rpgPlayer.getCurrentClass() == null) return;

        ItemStack weapon = player.getInventory().getItemInMainHand();

        // Chỉ chuyển giao cast kỹ năng cho Class nếu đang cầm đúng vũ khí CHUYÊN BIỆT phái mình
        // (Vũ khí "all" như Round Shield / Shortbow / Mace không kích hoạt skill của 8 class chuyên biệt)
        if (isSpecializedClassWeapon(weapon, rpgPlayer.getCurrentClass().getId())) {
            if (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
            }
            if (event.getAction().name().contains("LEFT")) {
                rpgPlayer.getCurrentClass().executeLeftClick(player, rpgPlayer, weapon);
            } else if (event.getAction().name().contains("RIGHT")) {
                rpgPlayer.getCurrentClass().executeRightClick(player, rpgPlayer, weapon);
            }
        }
    }

    // ==========================================
    // CỔNG ĐIỀU PHỐI ĐÒN ĐÁNH XA (PROJECTILES)
    // ==========================================
    @EventHandler
    public void onProjectileHit(ProjectileHitEvent event) {
        if (event.getEntity().getShooter() instanceof Player) {
            Player shooter = (Player) event.getEntity().getShooter();
            RPGPlayer rpgShooter = playerManager.getRPGPlayer(shooter.getUniqueId());

            if (rpgShooter != null && rpgShooter.getCurrentClass() != null) {
                rpgShooter.getCurrentClass().onProjectileHit(shooter, rpgShooter, event.getEntity(), event);
            }
        }
    }

    // KHÓA SÁT THƯƠNG VẬT LÝ GỐC CỦA MŨI TÊN (Chống lỗi dame ảo)
    @EventHandler
    public void onVanillaArrowDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Arrow) {
            Arrow arrow = (Arrow) event.getDamager();
            if (arrow.hasMetadata("WeaponType") || arrow.hasMetadata("Is_Custom_Skill") || arrow.hasMetadata("CustomArrowType")) {
                if (arrow.hasMetadata("Is_Piercing_Arrow")) {
                    event.setDamage(0.0);
                } else {
                    event.setCancelled(true);
                }
            }
        }
    }

    // CHẶN KÉO CUNG VANILLA (Bắt buộc click chuột theo cơ chế RPG)
    @EventHandler
    public void onVanillaShoot(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player) {
            event.setCancelled(true);
        }
    }

    // ==========================================
    // 3. CỔNG ĐIỀU PHỐI SÁT THƯƠNG (KIẾN TRÚC NGÒI NỔ)
    // Đổi priority sang MONITOR để chốt sổ sau cùng
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onDealDamage(EntityDamageByEntityEvent event) {

        // [CỔNG VIP]: CHO PHÉP "NGÒI NỔ" CỦA RPGCORE ĐI THẲNG VÀO MÁU
        if (event.getEntity().hasMetadata("RPG_Bypass_Damage")) {
            event.setDamage(0.01);
            return;
        }

        // XỬ LÝ SÁT THƯƠNG TỪ THÚ TRIỆU HỒI GÂY RA
        if (event.getDamager().hasMetadata("Summoner_Pet")) {
            java.util.List<org.bukkit.metadata.MetadataValue> metaList = event.getDamager().getMetadata("Summoner_Pet");
            if (metaList == null || metaList.isEmpty()) return;

            event.setCancelled(true);
            if (!(event.getDamager() instanceof LivingEntity pet)) return;
            if (!(event.getEntity() instanceof LivingEntity target) || !target.isValid() || target.isDead()) return;

            String ownerUuidStr = metaList.get(0).asString();
            try {
                java.util.UUID ownerUuid = java.util.UUID.fromString(ownerUuidStr);
                RPGPlayer rpgOwner = playerManager.getRPGPlayer(ownerUuid);
                if (rpgOwner == null) return;

                Player owner = rpgOwner.getBukkitPlayer();
                if (owner == null || !owner.isOnline() || owner.isDead()) return;
                if (!CombatManager.canTarget(owner, target)) return;

                double finalPetDamage = CombatManager.calculatePetDamage(
                        owner, rpgOwner, pet, target, event.getDamage()
                );

                if (finalPetDamage > 0) {
                    boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
                    if (!hadGhostLock) {
                        owner.setMetadata("Ghost_L_Blocker", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
                    }
                    try {
                        CombatManager.applyPetSkillDamage(owner, pet, target, finalPetDamage, false, true);
                    } finally {
                        if (!hadGhostLock) {
                            owner.removeMetadata("Ghost_L_Blocker", getInstance());
                        }
                    }
                }
            } catch (IllegalArgumentException ignored) {
                return;
            }
            return;
        }

        // Chỉ kích hoạt khi Damager trực tiếp là Player (Đánh cận chiến, quất roi...)
        if (event.getDamager() instanceof Player && event.getEntity() instanceof LivingEntity) {
            Player attacker = (Player) event.getDamager();
            LivingEntity target = (LivingEntity) event.getEntity();

            if (!CombatManager.canTarget(attacker, target)) {
                event.setCancelled(true);
                return;
            }

            if (attacker.hasMetadata("Skill_Damage_Lock") || attacker.hasMetadata("Skill_Just_Cast") || attacker.hasMetadata("Is_Casting")) {
                if (!attacker.hasMetadata("Skill_Damage_Lock")) event.setCancelled(true);
                return;
            }

            RPGPlayer rpgAttacker = playerManager.getRPGPlayer(attacker.getUniqueId());
            if (rpgAttacker != null && rpgAttacker.getCurrentClass() != null) {
                String classId = rpgAttacker.getCurrentClass().getId();
                ItemStack mainItem = attacker.getInventory().getItemInMainHand();

                if (attacker.hasMetadata("Is_Combo_Casting")) {
                    event.setCancelled(true);
                    return;
                }

                // Lọc rác vũ khí (vẫn cho phép vũ khí "all" và Dân Thường cầm chéo)
                if (!isValidWeaponForClass(mainItem, classId)) {
                    event.setCancelled(true);
                    return;
                }

                boolean isClassWeapon = isSpecializedClassWeapon(mainItem, classId);

                // Chỉ chặn cận chiến theo luật Class (vd Archer/Summoner) khi đang cầm đúng vũ khí chuyên biệt của phái đó
                if (isClassWeapon && !rpgAttacker.getCurrentClass().performMeleeAttack(attacker, rpgAttacker, target, mainItem)) {
                    event.setCancelled(true);
                    return;
                }

                if (!equipmentListener.canPlayerUse(attacker, mainItem)) {
                    event.setCancelled(true);
                    return;
                }

                rpgAttacker.setInCombat();

                // [FIX LỖI AOE]: Chặn hoàn toàn sát thương lan (Sweep Attack) của kiếm Vanilla
                if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {
                    event.setCancelled(true);
                    return;
                }

                if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
                    double swingCharge = rpgAttacker.consumeSwingCharge(mainItem);
                    if (swingCharge < 0.0) {
                        event.setCancelled(true);
                        return;
                    }

                    ResolvedWeapon resolvedWeapon = EquipmentTagUtil.resolveWeapon(mainItem);

                    // Đúng vũ khí chuyên biệt -> lấy hệ số/hiệu ứng onMeleeHit của Class;
                    // Dân Thường cầm bất kỳ vũ khí nào -> 0.70; Class chuyên biệt cầm vũ khí "all" -> 1.00
                    double baseClassMulti = isClassWeapon
                            ? rpgAttacker.getCurrentClass().onMeleeHit(attacker, rpgAttacker, target, 1.0)
                            : EquipmentTagUtil.getBaseWeaponEfficiency(classId, resolvedWeapon);
                    double weaponMeleeMulti = EquipmentTagUtil.getMeleeAtkMulti(resolvedWeapon);
                    double classDmgMultiplier = baseClassMulti * weaponMeleeMulti * swingCharge;

                    boolean isMagicWeapon = (resolvedWeapon != null)
                            ? "magic".equalsIgnoreCase(resolvedWeapon.dmgType())
                            : (rpgAttacker.getStats().maxMagicalDamage > 0);

                    double extraCritRate = 0.0;
                    double extraCritDmg = 0.0;

                    // Fatal Blow (Cường hóa - chỉ tiêu thụ khi cầm đúng vũ khí chuyên biệt và vung >= 75% lực)
                    if (isClassWeapon && swingCharge >= 0.75 && attacker.hasMetadata("Assassin_FatalBlow_Level")) {
                        int fbLevel = attacker.getMetadata("Assassin_FatalBlow_Level").get(0).asInt();
                        extraCritRate = 50.0 + ((fbLevel - 1) * 10.0);
                        extraCritDmg = 300.0 + ((fbLevel - 1) * 20.0);

                        attacker.removeMetadata("Assassin_FatalBlow_Level", getInstance());
                        attacker.getWorld().spawnParticle(org.bukkit.Particle.ENCHANTED_HIT, target.getLocation().add(0, 1, 0), 20, 0.3, 0.3, 0.3, 0.1);
                        attacker.sendMessage("§c§l[!] §fĐòn đánh thường được Cường hóa!");
                    }

                    double finalDamage = CombatManager.calculateDamage(
                            attacker, rpgAttacker, target, classDmgMultiplier, 0.0, extraCritRate, extraCritDmg, isMagicWeapon, false
                    );

                    event.setDamage(finalDamage);
                    CombatManager.applyLifeSteal(attacker, rpgAttacker, finalDamage, 0.0, isMagicWeapon, false);
                    DurabilityManager.damageItem(attacker, rpgAttacker, mainItem, 1);

                    if (isClassWeapon) {
                        rpgAttacker.getCurrentClass().onAttackLanded(attacker, target);
                    }

                    // Gỡ i-frame mặc định của quái để class đánh nhanh (> 2.0 đòn/s) không bị nuốt hit;
                    // Không đụng Player để giữ nguyên logic PvP & i-frame cứu tử 40 tick (RPG_Death_Save_IFrame)
                    if (!(target instanceof Player)
                            && getInstance() != null
                            && getInstance().getConfig().getBoolean("attack-speed.reset-target-no-damage-ticks", true)) {
                        new org.bukkit.scheduler.BukkitRunnable() {
                            @Override
                            public void run() {
                                if (target.isValid() && !target.isDead() && !target.hasMetadata("RPG_Death_Save_IFrame")) {
                                    target.setNoDamageTicks(0);
                                }
                            }
                        }.runTaskLater(getInstance(), 1L);
                    }
                }
            }
        }

        // --- XỬ LÝ KHI NGƯỜI CHƠI BỊ ĐÁNH TRÚNG ---
        if (event.getEntity() instanceof Player) {
            Player victim = (Player) event.getEntity();

            if (victim.hasMetadata("RPG_Death_Save_IFrame")) {
                event.setCancelled(true);
                return;
            }

            if (victim.hasMetadata("Assassin_Stealth") && event.getDamager() instanceof Projectile) {
                event.setCancelled(true);
                victim.playSound(victim.getLocation(), org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 2.0f);
                victim.getWorld().spawnParticle(org.bukkit.Particle.SQUID_INK, victim.getLocation().add(0, 1, 0), 5, 0.2, 0.2, 0.2, 0.05);
                return;
            }

            RPGPlayer rpgVictim = playerManager.getRPGPlayer(victim.getUniqueId());

            if (rpgVictim != null) {
                rpgVictim.setInCombat();

                LivingEntity attackerEntity = null;
                org.bukkit.entity.Entity rawAttacker = event.getDamager();

                if (rawAttacker instanceof Projectile) {
                    org.bukkit.projectiles.ProjectileSource shooter = ((Projectile) rawAttacker).getShooter();
                    if (shooter instanceof LivingEntity) {
                        attackerEntity = (LivingEntity) shooter;
                    }
                } else if (rawAttacker instanceof LivingEntity) {
                    attackerEntity = (LivingEntity) rawAttacker;

                    java.util.Optional<io.lumine.mythic.core.mobs.ActiveMob> amOpt = io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().getActiveMob(rawAttacker.getUniqueId());

                    if (amOpt.isPresent()) {
                        io.lumine.mythic.core.mobs.ActiveMob am = amOpt.get();
                        if (am.getParent().isPresent()) {
                            org.bukkit.entity.Entity parentEntity = org.bukkit.Bukkit.getEntity(am.getParent().get().getUniqueId());
                            if (parentEntity instanceof LivingEntity && parentEntity.isValid()) {
                                attackerEntity = (LivingEntity) parentEntity;
                            }
                        } else if (am.getOwner().isPresent()) {
                            org.bukkit.entity.Entity ownerEntity = org.bukkit.Bukkit.getEntity(am.getOwner().get().getUniqueId());
                            if (ownerEntity instanceof LivingEntity && ownerEntity.isValid()) {
                                attackerEntity = (LivingEntity) ownerEntity;
                            }
                        }
                    }
                }

                if (attackerEntity != null && rpgVictim.getCurrentClass() instanceof SummonerClass) {
                    SummonPetManager.recordDefendTarget(victim, attackerEntity);
                }

                double initialDamage = event.getDamage();
                double modifiedDamage = rpgVictim.getCurrentClass().onTakeDamage(victim, rpgVictim, attackerEntity, initialDamage);
                double finalDamage = CombatManager.calculateDamageTaken(victim, rpgVictim, attackerEntity, modifiedDamage);

                if (finalDamage <= 0) {
                    event.setCancelled(true);
                } else {
                    if (victim.getAttribute(Attribute.ARMOR) != null) {
                        java.util.Objects.requireNonNull(victim.getAttribute(Attribute.ARMOR)).setBaseValue(0.0);
                        java.util.Objects.requireNonNull(victim.getAttribute(Attribute.ARMOR_TOUGHNESS)).setBaseValue(0.0);
                    }

                    if (initialDamage <= 20.0 && !(attackerEntity instanceof org.bukkit.entity.Slime)) {
                        victim.setNoDamageTicks(0);
                    }

                    new org.bukkit.scheduler.BukkitRunnable() {
                        @Override
                        public void run() {
                            if (!victim.isOnline() || victim.isDead() || victim.hasMetadata("RPG_Death_Save_IFrame")) {
                                return;
                            }
                            victim.setMetadata("RPG_Bypass_Damage", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
                            try {
                                victim.damage(finalDamage);
                            } finally {
                                victim.removeMetadata("RPG_Bypass_Damage", getInstance());
                            }
                            bossBarManager.updateBars(victim, rpgVictim);
                        }
                    }.runTaskLater(getInstance(), 1L);

                    event.setCancelled(true);
                }
            }
        }
    }

    // ==========================================
    // 4. QUÁI MẤT MỤC TIÊU KHI TÀNG HÌNH
    // ==========================================
    @EventHandler
    public void onEntityTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() instanceof Player) {
            Player player = (Player) event.getTarget();
            if (player.hasMetadata("Assassin_Stealth")) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        // Việc load dữ liệu chuyển sang AuthManager thực hiện sau khi login thành công.
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        lastFireDamageTimers.remove(player.getUniqueId());
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());

        if (rpgPlayer != null) {
            if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                ((SummonerClass) rpgPlayer.getCurrentClass()).clearAllPets(player);
            }

            if (player.hasMetadata("RPGCore_Hovering")) {
                StatusEffectManager.removeCustomHover(player, false);
            }

            CombatManager.cleanupPlayer(player.getUniqueId());
            bossBarManager.removeBars(player);

            playerManager.savePlayer(player.getUniqueId(), true, true);
            JobManager.savePlayerData(player.getUniqueId(), true);
            getInstance().getMountDataManager().saveProfile(player.getUniqueId(), true, true);
            getInstance().getMountManager().despawnMount(player, false);
        }
    }

    @EventHandler public void onVanillaRegen(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player && (event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN)) {
            event.setCancelled(true);
        }
    }

    @EventHandler public void onExpGain(org.bukkit.event.player.PlayerExpChangeEvent event) {
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(event.getPlayer().getUniqueId());
        if (rpgPlayer != null) { rpgPlayer.addExp(event.getAmount()); event.setAmount(0); }
    }

    @EventHandler public void onLevelChange(org.bukkit.event.player.PlayerLevelChangeEvent event) {
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(event.getPlayer().getUniqueId());
        if (rpgPlayer != null) { rpgPlayer.updateMaxStats(); bossBarManager.updateBars(event.getPlayer(), rpgPlayer); }
    }

    @EventHandler public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer != null) {
            if (rpgPlayer.getCurrentClass() != null) {
                rpgPlayer.getCurrentClass().onPlayerDeath(player, rpgPlayer);
            }
            if (player.getLevel() > 20) rpgPlayer.loseDeathExp(0.15);
        }
    }

    @EventHandler public void onEnvironmentDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof LivingEntity) {
            LivingEntity entity = (LivingEntity) event.getEntity();
            EntityDamageEvent.DamageCause cause = event.getCause();
            boolean isCustomDoT = false;
            if (cause == EntityDamageEvent.DamageCause.FIRE || cause == EntityDamageEvent.DamageCause.FIRE_TICK) {
                long now = System.currentTimeMillis();
                long lastDmgTime = lastFireDamageTimers.getOrDefault(entity.getUniqueId(), 0L);
                if (now - lastDmgTime < 500) { event.setCancelled(true); return; }
                lastFireDamageTimers.put(entity.getUniqueId(), now);
                event.setDamage(50.0);
                isCustomDoT = true;
            } else if (cause == EntityDamageEvent.DamageCause.POISON || cause == EntityDamageEvent.DamageCause.WITHER) {
                org.bukkit.potion.PotionEffectType type = (cause == EntityDamageEvent.DamageCause.POISON) ? org.bukkit.potion.PotionEffectType.POISON : org.bukkit.potion.PotionEffectType.WITHER;
                org.bukkit.potion.PotionEffect effect = entity.getPotionEffect(type);
                if (effect != null) event.setDamage(50.0 * Math.pow(2, effect.getAmplifier()));
                else event.setDamage(50.0);
                isCustomDoT = true;
            }
            if (isCustomDoT) {
                new org.bukkit.scheduler.BukkitRunnable() {
                    @Override public void run() { if (entity.isValid() && !entity.isDead()) entity.setNoDamageTicks(0); }
                }.runTaskLater(getInstance(), 1L);
            }
        }
        if (event.getEntity() instanceof Player) {
            Player player = (Player) event.getEntity();
            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer == null) return;
            rpgPlayer.setInCombat();
            EntityDamageEvent.DamageCause cause = event.getCause();
            double multiplier = rpgPlayer.getTotalMaxHealth() / 20.0;

            if (cause == EntityDamageEvent.DamageCause.FALL) {
                if (player.hasMetadata("RPGCore_SafeFall")) {
                    event.setCancelled(true);
                    player.setFallDistance(0);
                    player.removeMetadata("RPGCore_SafeFall", getInstance());
                    return;
                }
            }

            if (player.hasMetadata("RPGCore_SafeFall_Distance")) {
                double safeDistance = player.getMetadata("RPGCore_SafeFall_Distance").get(0).asDouble();
                if (player.getFallDistance() <= safeDistance) {
                    event.setCancelled(true);
                    return;
                }
            }

            if (cause == EntityDamageEvent.DamageCause.FALL || cause == EntityDamageEvent.DamageCause.LAVA || cause == EntityDamageEvent.DamageCause.DROWNING || cause == EntityDamageEvent.DamageCause.STARVATION || cause == EntityDamageEvent.DamageCause.SUFFOCATION || cause == EntityDamageEvent.DamageCause.FREEZE) {
                event.setDamage(event.getDamage() * multiplier);
            }

            new org.bukkit.scheduler.BukkitRunnable() {
                @Override public void run() { bossBarManager.updateBars(player, rpgPlayer); }
            }.runTaskLater(getInstance(), 1L);
        }
    }

    // ==========================================
    // CỔNG ĐIỀU PHỐI TƯƠNG TÁC ENTITY
    // ==========================================
    @EventHandler
    public void onPlayerInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;

        Player player = event.getPlayer();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null || rpgPlayer.getCurrentClass() == null) return;

        ItemStack weapon = player.getInventory().getItemInMainHand();
        String classId = rpgPlayer.getCurrentClass().getId();

        if (isSpecializedClassWeapon(weapon, classId)) {
            event.setCancelled(true);
            rpgPlayer.getCurrentClass().executeRightClick(player, rpgPlayer, weapon);
        }
    }

    // ==========================================
    // CƠ CHẾ: HOÀN TRẢ MANA & KÍCH HOẠT HIỆU ỨNG CHẾT
    // ==========================================
    @EventHandler
    public void onPetDeath(EntityDeathEvent event) {
        if (!event.getEntity().hasMetadata("Summoner_Pet")) return;
        LivingEntity pet = event.getEntity();

        java.util.List<org.bukkit.metadata.MetadataValue> metaList = pet.getMetadata("Summoner_Pet");
        if (metaList == null || metaList.isEmpty()) return;

        java.util.UUID ownerUuid;
        try {
            ownerUuid = java.util.UUID.fromString(metaList.get(0).asString());
        } catch (IllegalArgumentException e) {
            return;
        }

        if (pet.hasMetadata("Pet_Type")) {
            java.util.List<org.bukkit.metadata.MetadataValue> typeMeta = pet.getMetadata("Pet_Type");
            if (typeMeta != null && !typeMeta.isEmpty()) {
                IPetProfile profile = SummonPetManager.getProfile(typeMeta.get(0).asString());
                if (profile != null) {
                    Player owner = org.bukkit.Bukkit.getPlayer(ownerUuid);
                    if (owner != null) profile.onDeath(owner, pet);
                }
            }
        }

        RPGPlayer rpgOwner = playerManager.getRPGPlayer(ownerUuid);
        if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass) {
            ((SummonerClass) rpgOwner.getCurrentClass()).unregisterPet(pet.getUniqueId(), rpgOwner);
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
    public void onPetInteract(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;
        Entity ent = event.getRightClicked();
        if (!ent.isValid() || ent.isDead()) return;

        if (ent.hasMetadata("Summoner_Pet") && ent.hasMetadata("Pet_Type")) {
            java.util.List<org.bukkit.metadata.MetadataValue> ownerMeta = ent.getMetadata("Summoner_Pet");
            java.util.List<org.bukkit.metadata.MetadataValue> typeMeta = ent.getMetadata("Pet_Type");
            if (ownerMeta == null || ownerMeta.isEmpty() || typeMeta == null || typeMeta.isEmpty()) return;

            String ownerId = ownerMeta.get(0).asString();
            if (event.getPlayer().getUniqueId().toString().equals(ownerId)) {
                IPetProfile profile = SummonPetManager.getProfile(typeMeta.get(0).asString());
                if (profile != null && ent instanceof LivingEntity) {
                    profile.onInteract(event.getPlayer(), (LivingEntity) ent, event.getPlayer().getInventory().getItemInMainHand());
                    event.setCancelled(true);
                }
            }
        }
    }

    // ==========================================
    // CƠ CHẾ: GIẾT QUÁI HỒI NỘ KHÍ CHO WARRIOR
    // ==========================================
    @org.bukkit.event.EventHandler
    public void onEntityKilledByPlayer(EntityDeathEvent event) {
        if (event.getEntity().getKiller() != null) {
            Player killer = event.getEntity().getKiller();
            RPGPlayer rpgKiller = playerManager.getRPGPlayer(killer.getUniqueId());

            if (rpgKiller != null && rpgKiller.getCurrentClass() != null) {
                if (rpgKiller.getCurrentClass().getResourceType() == ResourceType.RAGE) {
                    rpgKiller.setCurrentResource(rpgKiller.getCurrentResource() + 8);
                    killer.getWorld().spawnParticle(Particle.FLAME, killer.getLocation().add(0, 1, 0), 10, 0.3, 0.3, 0.3, 0.05);
                    killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.5f);
                }
            }
        }
    }

    // ==========================================
    // CỔNG ĐIỀU PHỐI ĐỔI TAY (PHÍM F - SWAP ITEM)
    // ==========================================
    @org.bukkit.event.EventHandler
    public void onPlayerSwapHandItems(org.bukkit.event.player.PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());

        if (rpgPlayer != null && rpgPlayer.getCurrentClass() != null) {
            ItemStack weapon = player.getInventory().getItemInMainHand();

            // Chỉ chặn phím F khi cầm đúng vũ khí CHUYÊN BIỆT của phái mình.
            // Round Shield và vũ khí "all" vẫn cho đổi sang tay phụ bình thường!
            if (isSpecializedClassWeapon(weapon, rpgPlayer.getCurrentClass().getId())) {
                event.setCancelled(true);
                rpgPlayer.getCurrentClass().onSwapItem(player, rpgPlayer, weapon);
                return;
            }
        }

        // Sau khi đổi tay hoàn tất (1 tick), tính lại giáp/kháng phép, phạt tốc Round Shield và tốc đánh
        if (!event.isCancelled() && rpgPlayer != null) {
            new org.bukkit.scheduler.BukkitRunnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        rpgPlayer.updateEquipmentStats();
                    }
                }
            }.runTaskLater(getInstance(), 1L);
        }
    }

    @EventHandler
    public void onPlayerSneak(org.bukkit.event.player.PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        if (event.isSneaking() && player.hasMetadata("RPGCore_Hovering")) {
            if (player.hasMetadata("RPGCore_NoSneakCancel")) return;

            StatusEffectManager.removeCustomHover(player, true);
            player.sendMessage("§a§o(Đã hủy trạng thái lơ lửng)");
        }
    }

    // ==========================================
    // [CẢM BIẾN 2]: BẮT GIAO TRANH TỪ ĐẠN ĐẠO VÀ VANILLA TỔNG HỢP
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerCombatEngage(EntityDamageByEntityEvent event) {
        Player attacker = null;

        if (event.getDamager() instanceof Projectile) {
            Projectile proj = (Projectile) event.getDamager();
            if (proj.getShooter() instanceof Player) {
                attacker = (Player) proj.getShooter();
            }
        } else if (event.getDamager() instanceof Player) {
            attacker = (Player) event.getDamager();
        }

        if (attacker != null) {
            RPGPlayer rpgAttacker = playerManager.getRPGPlayer(attacker.getUniqueId());
            if (rpgAttacker != null) {
                rpgAttacker.setInCombat();
            }
        }
    }

    // ==========================================
    // [SET BONUS]: XỬ LÝ NHẶT ĐỒ (SCAVENGER & EXPERIENCED)
    // ==========================================
    @org.bukkit.event.EventHandler
    public void onEntityPickupItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player) {
            Player player = (Player) event.getEntity();
            Item itemEntity = event.getItem();

            if (itemEntity.getThrower() != null) return;
            if (itemEntity.hasMetadata("Dropped_By_Machine")) return;

            ItemStack item = itemEntity.getItemStack();
            if (!item.hasItemMeta() || !item.getItemMeta().getPersistentDataContainer().has(new org.bukkit.NamespacedKey(getInstance(), "rpg_item_id"), org.bukkit.persistence.PersistentDataType.STRING)) {
                return;
            }

            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer == null) return;

            if (rpgPlayer.hasSetBonus("scavenger", 4)) {
                if (Math.random() <= 0.10) {
                    player.getInventory().addItem(item.clone());
                    player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, 1f, 2f);
                    String itemName = item.getItemMeta().hasDisplayName() ? item.getItemMeta().getDisplayName() : "§f" + item.getType().name();
                    player.sendMessage("§6§l[SCAVENGER] §eKích hoạt Nội tại: x2 " + itemName + "§e!");
                }
            }

            if (rpgPlayer.hasSetBonus("experienced", 4)) {
                if (Math.random() <= 0.05) {
                    getInstance().getCurrencyManager().givePhysicalCurrency(player, 10);
                    player.sendMessage("§e§l[EXPERIENCED] §fKích hoạt Nội tại: §6Nhặt được thêm 10 Đồng!");
                    player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                }
            }
        }
    }

    @org.bukkit.event.EventHandler
    public void onItemSpawn(ItemSpawnEvent event) {
        org.bukkit.Location loc = event.getLocation();
        org.bukkit.World world = loc.getWorld();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    org.bukkit.Material type = world.getBlockAt(bx + x, by + y, bz + z).getType();
                    if (type == org.bukkit.Material.DISPENSER || type == org.bukkit.Material.DROPPER) {
                        event.getEntity().setMetadata("Dropped_By_Machine", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
                        return;
                    }
                }
            }
        }
    }

    // ==========================================
    // CỔNG CHẶN TỬ VONG DÙNG CHUNG CHO MỌI CLASS
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFatalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        if (player.isDead()) return;

        if (player.hasMetadata("RPG_Death_Save_IFrame")) {
            event.setCancelled(true);
            event.setDamage(0.0);
            return;
        }

        // Bỏ qua đòn EntityDamageByEntityEvent thô chưa đi qua lọc đồng đội/né/giáp của onDealDamage
        if (event instanceof EntityDamageByEntityEvent && !player.hasMetadata("RPG_Bypass_Damage")) {
            return;
        }

        if (event.getFinalDamage() <= 0) return;
        // Không chặn rơi khỏi Void để tránh kẹt rơi vô hạn
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) return;

        if (player.getHealth() - event.getFinalDamage() > 0.0) return;

        tryInterceptFatalDamage(player, event);
    }

    /**
     * Gọi được trực tiếp từ CombatManager / Skill nếu có hiệu ứng trừ thẳng setHealth()
     * bỏ qua EntityDamageEvent (truyền event = null).
     */
    public static boolean tryInterceptFatalDamage(Player player, EntityDamageEvent event) {
        RPGPlayer rpgPlayer = getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null || rpgPlayer.getCurrentClass() == null) return false;

        boolean prevented = rpgPlayer.getCurrentClass().onFatalDamage(player, rpgPlayer, event);
        if (prevented) {
            if (event != null) {
                event.setCancelled(true);
                event.setDamage(0.0);
            }

            player.setNoDamageTicks(40);
            player.setMetadata("RPG_Death_Save_IFrame", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
            new org.bukkit.scheduler.BukkitRunnable() {
                @Override
                public void run() {
                    player.removeMetadata("RPG_Death_Save_IFrame", getInstance());
                }
            }.runTaskLater(getInstance(), 40L);
        }
        return prevented;
    }
}