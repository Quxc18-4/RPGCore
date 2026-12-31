package vn.minecraft.rPGCore.listeners;

import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.compat.CombatPacketHook;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static vn.minecraft.rPGCore.RPGCore.getInstance;

public class PlayerListener implements Listener {

    private final PlayerManager playerManager;
    private final BossBarManager bossBarManager;
    private final EquipmentListener equipmentListener;
    private final Map<UUID, Long> lastFireDamageTimers = new HashMap<>();

    private static final Map<UUID, Long> deathSaveIFrameEnd = new ConcurrentHashMap<>();
    private static Object cachedCoreRef;
    private static org.bukkit.NamespacedKey cachedRpgItemIdKey;

    public PlayerListener(PlayerManager playerManager, BossBarManager bossBarManager) {
        this.playerManager = playerManager;
        this.bossBarManager = bossBarManager;
        this.equipmentListener = new EquipmentListener(playerManager);
    }

    private static org.bukkit.NamespacedKey getRpgItemIdKey(RPGCore core) {
        if (cachedRpgItemIdKey == null || cachedCoreRef != core) {
            cachedCoreRef = core;
            cachedRpgItemIdKey = new org.bukkit.NamespacedKey(core, "rpg_item_id");
        }
        return cachedRpgItemIdKey;
    }

    private void pruneFireTimers(long now) {
        if (lastFireDamageTimers.size() <= 256) return;
        lastFireDamageTimers.entrySet().removeIf(entry -> entry.getValue() == null || (now - entry.getValue()) >= 5000L);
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
        if (event.getEntity().getShooter() instanceof Player shooter) {
            RPGPlayer rpgShooter = playerManager.getRPGPlayer(shooter.getUniqueId());

            if (rpgShooter != null && rpgShooter.getCurrentClass() != null) {
                rpgShooter.getCurrentClass().onProjectileHit(shooter, rpgShooter, event.getEntity(), event);
            }
        }
    }

    // KHÓA SÁT THƯƠNG VẬT LÝ GỐC CỦA MŨI TÊN (Chống lỗi dame ảo)
    @EventHandler
    public void onVanillaArrowDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Arrow arrow) {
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
    // Hạ xuống NORMAL để DuelListener (HIGH) nhân hệ số trước khi onReceiveEntityDamage (HIGHEST) xử lý
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.NORMAL, ignoreCancelled = true)
    public void onDealDamage(EntityDamageByEntityEvent event) {
        RPGCore core = getInstance();

        // [CỔNG VIP]: CHO PHÉP "NGÒI NỔ" CỦA RPGCORE ĐI THẲNG VÀO MÁU
        if (event.getEntity().hasMetadata("RPG_Bypass_Damage")) {
            event.setDamage(0.01);
            return;
        }

        // Chặn sớm nếu nạn nhân đang bất tử cứu tử (tránh tiêu hao FatalBlow / hút máu vô ích)
        if (event.getEntity() instanceof Player protectedVictim && protectedVictim.hasMetadata("RPG_Death_Save_IFrame")) {
            event.setCancelled(true);
            return;
        }

        // XỬ LÝ SÁT THƯƠNG TỪ THÚ TRIỆU HỒI GÂY RA
        if (event.getDamager().hasMetadata("Summoner_Pet")) {
            List<org.bukkit.metadata.MetadataValue> metaList = event.getDamager().getMetadata("Summoner_Pet");
            if (metaList == null || metaList.isEmpty()) return;

            event.setCancelled(true);
            if (core == null) return;
            if (!(event.getDamager() instanceof LivingEntity pet)) return;
            if (!(event.getEntity() instanceof LivingEntity target) || !target.isValid() || target.isDead()) return;

            String ownerUuidStr = metaList.get(0).asString();
            try {
                UUID ownerUuid = UUID.fromString(ownerUuidStr);
                RPGPlayer rpgOwner = playerManager.getRPGPlayer(ownerUuid);
                if (rpgOwner == null) return;

                Player owner = rpgOwner.getBukkitPlayer();
                if (owner == null || !owner.isOnline() || owner.isDead()) return;
                if (!CombatManager.canTarget(owner, target)) return;

                double finalPetDamage = CombatManager.calculatePetDamage(
                        owner, rpgOwner, pet, target, event.getDamage()
                );

                if (Double.isFinite(finalPetDamage) && finalPetDamage > 0) {
                    boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
                    if (!hadGhostLock) {
                        owner.setMetadata("Ghost_L_Blocker", new org.bukkit.metadata.FixedMetadataValue(core, true));
                    }
                    try {
                        CombatManager.applyPetSkillDamage(owner, pet, target, finalPetDamage, false, true);
                    } finally {
                        if (!hadGhostLock) {
                            owner.removeMetadata("Ghost_L_Blocker", core);
                        }
                    }
                }
            } catch (IllegalArgumentException ignored) {
                return;
            }
            return;
        }

        // Chỉ kích hoạt khi Damager trực tiếp là Player (Đánh cận chiến, quất roi...)
        if (event.getDamager() instanceof Player attacker && event.getEntity() instanceof LivingEntity target) {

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
                    if (!Double.isFinite(swingCharge) || swingCharge < 0.0) {
                        event.setCancelled(true);
                        return;
                    }

                    boolean isFullCharge = swingCharge >= RPGPlayer.getFullChargeThreshold();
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
                            : (rpgAttacker.getStats() != null && rpgAttacker.getStats().maxMagicalDamage > 0);

                    double extraCritRate = 0.0;
                    double extraCritDmg = 0.0;

                    // Fatal Blow (Cường hóa - chỉ tiêu thụ khi cầm đúng vũ khí chuyên biệt và đạt full charge)
                    if (isClassWeapon && isFullCharge && attacker.hasMetadata("Assassin_FatalBlow_Level")) {
                        List<org.bukkit.metadata.MetadataValue> fbMeta = attacker.getMetadata("Assassin_FatalBlow_Level");
                        if (fbMeta != null && !fbMeta.isEmpty()) {
                            int fbLevel = fbMeta.get(0).asInt();
                            extraCritRate = 50.0 + ((fbLevel - 1) * 10.0);
                            extraCritDmg = 300.0 + ((fbLevel - 1) * 20.0);

                            if (core != null) {
                                attacker.removeMetadata("Assassin_FatalBlow_Level", core);
                            }
                            if (target.getWorld() != null) {
                                target.getWorld().spawnParticle(Particle.ENCHANTED_HIT, target.getLocation().add(0, 1, 0), 20, 0.3, 0.3, 0.3, 0.1);
                            }
                            attacker.sendMessage("§c§l[!] §fĐòn đánh thường được Cường hóa!");
                        }
                    }

                    double finalDamage = CombatManager.calculateDamage(
                            attacker, rpgAttacker, target, classDmgMultiplier, 0.0, extraCritRate, extraCritDmg, isMagicWeapon, false, swingCharge
                    );
                    if (!Double.isFinite(finalDamage) || finalDamage < 0.0) finalDamage = 0.0;

                    // Đòn chưa full charge hoặc PvP đang trong cooldown knockback -> không đẩy lùi
                    if (!isFullCharge || !CombatManager.consumePlayerKnockbackSlot(target)) {
                        CombatManager.suppressKnockbackOneTick(target);
                    }

                    event.setDamage(finalDamage);
                    CombatManager.applyLifeSteal(attacker, rpgAttacker, finalDamage, 0.0, isMagicWeapon, false);
                    DurabilityManager.damageItem(attacker, rpgAttacker, mainItem, 1);

                    if (isClassWeapon) {
                        rpgAttacker.getCurrentClass().onAttackLanded(attacker, target);
                    }

                    // Gỡ i-frame mặc định của quái để class đánh nhanh (> 2.0 đòn/s) không bị nuốt hit;
                    // Không đụng Player để giữ nguyên logic PvP & i-frame cứu tử 40 tick (RPG_Death_Save_IFrame)
                    if (!(target instanceof Player)
                            && core != null
                            && core.getConfig().getBoolean("attack-speed.reset-target-no-damage-ticks", true)) {
                        new org.bukkit.scheduler.BukkitRunnable() {
                            @Override
                            public void run() {
                                if (target.isValid() && !target.isDead() && !target.hasMetadata("RPG_Death_Save_IFrame")) {
                                    target.setNoDamageTicks(0);
                                }
                            }
                        }.runTaskLater(core, 1L);
                    }
                }
            }
        }
    }

    // ==========================================
    // 3b. XỬ LÝ KHI NGƯỜI CHƠI BỊ ĐÁNH TRÚNG (HIGHEST)
    // Chạy sau DuelListener (HIGH) để giữ đúng hệ số sát thương Duel
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onReceiveEntityDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        if (victim.hasMetadata("RPG_Bypass_Damage")) return;

        // Bỏ qua hit rỗng 0.0 của mũi tên xuyên thấu (sát thương thực do ArcherClass.onProjectileHit xử lý)
        if (event.getDamager() instanceof Arrow arrow
                && arrow.hasMetadata("Is_Piercing_Arrow")
                && event.getDamage() <= 0.0) {
            return;
        }

        if (victim.hasMetadata("RPG_Death_Save_IFrame")) {
            event.setCancelled(true);
            return;
        }

        if (victim.hasMetadata("Assassin_Stealth") && event.getDamager() instanceof Projectile) {
            event.setCancelled(true);
            victim.playSound(victim.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 2.0f);
            if (victim.getWorld() != null) {
                victim.getWorld().spawnParticle(Particle.SQUID_INK, victim.getLocation().add(0, 1, 0), 5, 0.2, 0.2, 0.2, 0.05);
            }
            return;
        }

        RPGCore core = getInstance();
        RPGPlayer rpgVictim = playerManager.getRPGPlayer(victim.getUniqueId());

        if (rpgVictim != null) {
            rpgVictim.setInCombat();

            LivingEntity attackerEntity = null;
            Entity rawAttacker = event.getDamager();

            if (rawAttacker instanceof Projectile proj) {
                org.bukkit.projectiles.ProjectileSource shooter = proj.getShooter();
                if (shooter instanceof LivingEntity livingShooter) {
                    attackerEntity = livingShooter;
                }
            } else if (rawAttacker instanceof LivingEntity livingAttacker) {
                attackerEntity = livingAttacker;

                try {
                    java.util.Optional<io.lumine.mythic.core.mobs.ActiveMob> amOpt =
                            io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().getActiveMob(rawAttacker.getUniqueId());

                    if (amOpt.isPresent()) {
                        io.lumine.mythic.core.mobs.ActiveMob am = amOpt.get();
                        if (am.getParent().isPresent()) {
                            Entity parentEntity = org.bukkit.Bukkit.getEntity(am.getParent().get().getUniqueId());
                            if (parentEntity instanceof LivingEntity livingParent && parentEntity.isValid()) {
                                attackerEntity = livingParent;
                            }
                        } else if (am.getOwner().isPresent()) {
                            Entity ownerEntity = org.bukkit.Bukkit.getEntity(am.getOwner().get().getUniqueId());
                            if (ownerEntity instanceof LivingEntity livingOwner && ownerEntity.isValid()) {
                                attackerEntity = livingOwner;
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }

            if (attackerEntity != null && rpgVictim.getCurrentClass() instanceof SummonerClass) {
                SummonPetManager.recordDefendTarget(victim, attackerEntity);
            }

            CombatManager.DamageContext ctx = CombatManager.getCurrentDamageContext(victim, attackerEntity);
            double initialDamage = Double.isFinite(event.getDamage()) ? Math.max(0.0, event.getDamage()) : 0.0;
            double modifiedDamage = (!ctx.has(CombatManager.DamageFlag.IGNORE_DEFENSE) && rpgVictim.getCurrentClass() != null)
                    ? rpgVictim.getCurrentClass().onTakeDamage(victim, rpgVictim, attackerEntity, initialDamage)
                    : initialDamage;
            double finalDamage = CombatManager.calculateDamageTaken(victim, rpgVictim, modifiedDamage, ctx);

            if (!Double.isFinite(finalDamage) || finalDamage <= 0.0) {
                event.setCancelled(true);
            } else {
                boolean resetIFrame = initialDamage <= 20.0 && !(attackerEntity instanceof Slime);
                applyProcessedDamageToPlayer(core, victim, rpgVictim, finalDamage, resetIFrame);
                event.setCancelled(true);
            }
        }
    }

    // ==========================================
    // 4. QUÁI MẤT MỤC TIÊU KHI TÀNG HÌNH
    // ==========================================
    @EventHandler
    public void onEntityTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() instanceof Player player) {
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
        UUID playerId = player.getUniqueId();
        lastFireDamageTimers.remove(playerId);
        deathSaveIFrameEnd.remove(playerId);

        RPGCore core = getInstance();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(playerId);

        if (rpgPlayer != null) {
            // Gọi hook chung cho mọi Class (SummonerClass.onPlayerQuit() đã tự gọi clearAllPets())
            if (rpgPlayer.getCurrentClass() != null) {
                rpgPlayer.getCurrentClass().onPlayerQuit(player, rpgPlayer);
            }

            if (player.hasMetadata("RPGCore_Hovering")) {
                StatusEffectManager.removeCustomHover(player, false);
            }
        }

        if (core != null) {
            player.removeMetadata("RPG_Death_Save_IFrame", core);
            player.removeMetadata("RPG_Bypass_Damage", core);
            player.removeMetadata("Ghost_L_Blocker", core);
            player.removeMetadata("RPG_Crit_Hook_Lock", core);
            player.removeMetadata("Skill_Damage_Lock", core);
        }

        CombatManager.cleanupPlayer(playerId);

        if (core != null && core.isProtocolLibHooked()) {
            CombatPacketHook.cleanupPlayer(playerId);
        }

        if (bossBarManager != null) {
            bossBarManager.removeBars(player);
        }

        if (rpgPlayer != null) {
            playerManager.savePlayer(playerId, true, true);
            JobManager.savePlayerData(playerId, true);
            if (core != null) {
                if (core.getMountDataManager() != null) {
                    core.getMountDataManager().saveProfile(playerId, true, true);
                }
                if (core.getMountManager() != null) {
                    core.getMountManager().despawnMount(player, false);
                }
            }
        }
    }

    @EventHandler
    public void onVanillaRegen(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player
                && (event.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED
                || event.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onExpGain(org.bukkit.event.player.PlayerExpChangeEvent event) {
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(event.getPlayer().getUniqueId());
        if (rpgPlayer != null) {
            rpgPlayer.addExp(event.getAmount());
            event.setAmount(0);
        }
    }

    @EventHandler
    public void onLevelChange(org.bukkit.event.player.PlayerLevelChangeEvent event) {
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(event.getPlayer().getUniqueId());
        if (rpgPlayer != null) {
            rpgPlayer.updateMaxStats();
            if (bossBarManager != null) {
                bossBarManager.updateBars(event.getPlayer(), rpgPlayer);
            }
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        lastFireDamageTimers.remove(player.getUniqueId());
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer != null) {
            if (rpgPlayer.getCurrentClass() != null) {
                rpgPlayer.getCurrentClass().onPlayerDeath(player, rpgPlayer);
            }
            if (player.getLevel() > 20) rpgPlayer.loseDeathExp(0.15);
        }
    }

    @EventHandler
    public void onEnvironmentDamage(EntityDamageEvent event) {
        if (event.getEntity().hasMetadata("RPG_Bypass_Damage")) return;

        RPGCore core = getInstance();
        EntityDamageEvent.DamageCause cause = event.getCause();

        if (event.getEntity() instanceof LivingEntity entity) {
            if (cause == EntityDamageEvent.DamageCause.FIRE || cause == EntityDamageEvent.DamageCause.FIRE_TICK) {
                long now = System.currentTimeMillis();
                pruneFireTimers(now);
                long lastDmgTime = lastFireDamageTimers.getOrDefault(entity.getUniqueId(), 0L);
                if (now - lastDmgTime < 500) {
                    event.setCancelled(true);
                    return;
                }
                lastFireDamageTimers.put(entity.getUniqueId(), now);
                event.setDamage(50.0);
                if (core != null) {
                    new org.bukkit.scheduler.BukkitRunnable() {
                        @Override
                        public void run() {
                            if (entity.isValid() && !entity.isDead()) entity.setNoDamageTicks(0);
                        }
                    }.runTaskLater(core, 1L);
                }
            } else if (cause == EntityDamageEvent.DamageCause.POISON || cause == EntityDamageEvent.DamageCause.WITHER) {
                // Đã chuyển trọn sang RPG_OVERRIDE tick 1s trong CustomEffectHandler.
                // Hủy tick Vanilla còn sót (khi reload hoặc áp trước hook) để tránh nhân đôi sát thương.
                event.setCancelled(true);
                return;
            }
        }

        if (event.getEntity() instanceof Player player) {
            if (player.hasMetadata("RPG_Death_Save_IFrame")) {
                event.setCancelled(true);
                return;
            }

            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer == null) return;

            // Định tuyến DamageCause.CUSTOM khi gọi applyDamageToPlayer() với attacker == null
            if (cause == EntityDamageEvent.DamageCause.CUSTOM && CombatManager.hasActiveDamageContext(player)) {
                CombatManager.DamageContext ctx = CombatManager.getCurrentDamageContext(player, null);
                double raw = Double.isFinite(event.getDamage()) ? Math.max(0.0, event.getDamage()) : 0.0;
                double mod = (!ctx.has(CombatManager.DamageFlag.IGNORE_DEFENSE) && rpgPlayer.getCurrentClass() != null)
                        ? rpgPlayer.getCurrentClass().onTakeDamage(player, rpgPlayer, null, raw)
                        : raw;
                double finalDmg = CombatManager.calculateDamageTaken(player, rpgPlayer, mod, ctx);
                event.setCancelled(true);
                if (Double.isFinite(finalDmg) && finalDmg > 0.0) {
                    rpgPlayer.setInCombat();
                    applyProcessedDamageToPlayer(core, player, rpgPlayer, finalDmg, false);
                }
                return;
            }

            rpgPlayer.setInCombat();
            double maxHp = rpgPlayer.getTotalMaxHealth();
            double multiplier = (Double.isFinite(maxHp) && maxHp > 0.0) ? (maxHp / 20.0) : 1.0;

            if (cause == EntityDamageEvent.DamageCause.FALL) {
                if (player.hasMetadata("RPGCore_SafeFall")) {
                    event.setCancelled(true);
                    player.setFallDistance(0);
                    if (core != null) {
                        player.removeMetadata("RPGCore_SafeFall", core);
                    }
                    return;
                }
                if (player.hasMetadata("RPGCore_SafeFall_Distance")) {
                    List<org.bukkit.metadata.MetadataValue> meta = player.getMetadata("RPGCore_SafeFall_Distance");
                    if (meta != null && !meta.isEmpty()) {
                        double safeDistance = meta.get(0).asDouble();
                        if (Double.isFinite(safeDistance) && player.getFallDistance() <= safeDistance) {
                            event.setCancelled(true);
                            return;
                        }
                    }
                }

                double fallDmg = computeReworkedFallDamage(player, rpgPlayer, event);
                event.setCancelled(true);
                if (fallDmg <= 0.0) return;

                CombatManager.DamageContext fallCtx = CombatManager.DamageContext.of(
                        null,
                        CombatManager.DamageFlag.IGNORE_DEFENSE,
                        CombatManager.DamageFlag.UNAVOIDABLE,
                        CombatManager.DamageFlag.NO_THORNS
                );
                double finalFall = CombatManager.calculateDamageTaken(player, rpgPlayer, fallDmg, fallCtx);
                if (Double.isFinite(finalFall) && finalFall > 0.0) {
                    applyProcessedDamageToPlayer(core, player, rpgPlayer, finalFall, false);
                }
                return;
            }

            if (cause == EntityDamageEvent.DamageCause.LAVA
                    || cause == EntityDamageEvent.DamageCause.DROWNING
                    || cause == EntityDamageEvent.DamageCause.STARVATION
                    || cause == EntityDamageEvent.DamageCause.SUFFOCATION
                    || cause == EntityDamageEvent.DamageCause.FREEZE) {
                event.setDamage(event.getDamage() * multiplier);
            }

            if (core != null && bossBarManager != null) {
                new org.bukkit.scheduler.BukkitRunnable() {
                    @Override
                    public void run() {
                        if (player.isOnline()) {
                            bossBarManager.updateBars(player, rpgPlayer);
                        }
                    }
                }.runTaskLater(core, 1L);
            }
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerConsumeMilk(org.bukkit.event.player.PlayerItemConsumeEvent event) {
        if (event.getItem().getType() != org.bukkit.Material.MILK_BUCKET) return;
        StatusEffectManager.clearAllCustomOnMilk(event.getPlayer());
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

        List<org.bukkit.metadata.MetadataValue> metaList = pet.getMetadata("Summoner_Pet");
        if (metaList == null || metaList.isEmpty()) return;

        UUID ownerUuid;
        try {
            ownerUuid = UUID.fromString(metaList.get(0).asString());
        } catch (IllegalArgumentException e) {
            return;
        }

        if (pet.hasMetadata("Pet_Type")) {
            List<org.bukkit.metadata.MetadataValue> typeMeta = pet.getMetadata("Pet_Type");
            if (typeMeta != null && !typeMeta.isEmpty()) {
                IPetProfile profile = SummonPetManager.getProfile(typeMeta.get(0).asString());
                if (profile != null) {
                    Player owner = org.bukkit.Bukkit.getPlayer(ownerUuid);
                    if (owner != null && owner.isOnline()) profile.onDeath(owner, pet);
                }
            }
        }

        RPGPlayer rpgOwner = playerManager.getRPGPlayer(ownerUuid);
        if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass summoner) {
            summoner.unregisterPet(pet.getUniqueId(), rpgOwner);
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
    public void onPetInteract(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;
        Entity ent = event.getRightClicked();
        if (!ent.isValid() || ent.isDead()) return;

        if (ent.hasMetadata("Summoner_Pet") && ent.hasMetadata("Pet_Type")) {
            List<org.bukkit.metadata.MetadataValue> ownerMeta = ent.getMetadata("Summoner_Pet");
            List<org.bukkit.metadata.MetadataValue> typeMeta = ent.getMetadata("Pet_Type");
            if (ownerMeta == null || ownerMeta.isEmpty() || typeMeta == null || typeMeta.isEmpty()) return;

            String ownerId = ownerMeta.get(0).asString();
            if (event.getPlayer().getUniqueId().toString().equals(ownerId)) {
                IPetProfile profile = SummonPetManager.getProfile(typeMeta.get(0).asString());
                if (profile != null && ent instanceof LivingEntity livingPet) {
                    profile.onInteract(event.getPlayer(), livingPet, event.getPlayer().getInventory().getItemInMainHand());
                    event.setCancelled(true);
                }
            }
        }
    }

    // ==========================================
    // CƠ CHẾ: GIẾT QUÁI HỒI NỘ KHÍ CHO WARRIOR & DỌN TIMER CHÁY
    // ==========================================
    @org.bukkit.event.EventHandler
    public void onEntityKilledByPlayer(EntityDeathEvent event) {
        // Dọn timer cháy của mọi entity chết để chống rò rỉ bộ nhớ
        lastFireDamageTimers.remove(event.getEntity().getUniqueId());

        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            RPGPlayer rpgKiller = playerManager.getRPGPlayer(killer.getUniqueId());

            if (rpgKiller != null && rpgKiller.getCurrentClass() != null) {
                if (rpgKiller.getCurrentClass().getResourceType() == ResourceType.RAGE) {
                    rpgKiller.setCurrentResource(rpgKiller.getCurrentResource() + 8);
                    if (killer.getWorld() != null) {
                        killer.getWorld().spawnParticle(Particle.FLAME, killer.getLocation().add(0, 1, 0), 10, 0.3, 0.3, 0.3, 0.05);
                    }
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
        RPGCore core = getInstance();
        if (!event.isCancelled() && rpgPlayer != null && core != null) {
            new org.bukkit.scheduler.BukkitRunnable() {
                @Override
                public void run() {
                    if (player.isOnline()) {
                        rpgPlayer.updateEquipmentStats();
                    }
                }
            }.runTaskLater(core, 1L);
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

        if (event.getDamager() instanceof Projectile proj) {
            if (proj.getShooter() instanceof Player shooter) {
                attacker = shooter;
            }
        } else if (event.getDamager() instanceof Player p) {
            attacker = p;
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
        RPGCore core = getInstance();
        if (core == null) return;

        if (event.getEntity() instanceof Player player) {
            Item itemEntity = event.getItem();

            if (itemEntity.getThrower() != null) return;
            if (itemEntity.hasMetadata("Dropped_By_Machine")) return;

            ItemStack item = itemEntity.getItemStack();
            if (!item.hasItemMeta() || item.getItemMeta() == null
                    || !item.getItemMeta().getPersistentDataContainer().has(getRpgItemIdKey(core), org.bukkit.persistence.PersistentDataType.STRING)) {
                return;
            }

            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer == null) return;

            if (rpgPlayer.hasSetBonus("scavenger", 4)) {
                if (Math.random() <= 0.10) {
                    player.getInventory().addItem(item.clone());
                    player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 2f);
                    String itemName = item.getItemMeta().hasDisplayName() ? item.getItemMeta().getDisplayName() : "§f" + item.getType().name();
                    player.sendMessage("§6§l[SCAVENGER] §eKích hoạt Nội tại: x2 " + itemName + "§e!");
                }
            }

            if (rpgPlayer.hasSetBonus("experienced", 4) && core.getCurrencyManager() != null) {
                if (Math.random() <= 0.05) {
                    core.getCurrencyManager().givePhysicalCurrency(player, 10);
                    player.sendMessage("§e§l[EXPERIENCED] §fKích hoạt Nội tại: §6Nhặt được thêm 10 Đồng!");
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                }
            }
        }
    }

    @org.bukkit.event.EventHandler
    public void onItemSpawn(ItemSpawnEvent event) {
        RPGCore core = getInstance();
        if (core == null) return;

        org.bukkit.Location loc = event.getLocation();
        org.bukkit.World world = loc.getWorld();
        if (world == null) return;

        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    org.bukkit.Material type = world.getBlockAt(bx + x, by + y, bz + z).getType();
                    if (type == org.bukkit.Material.DISPENSER || type == org.bukkit.Material.DROPPER) {
                        event.getEntity().setMetadata("Dropped_By_Machine", new org.bukkit.metadata.FixedMetadataValue(core, true));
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
        if (!(event.getEntity() instanceof Player player)) return;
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
        RPGCore core = getInstance();
        if (player == null || core == null || core.getPlayerManager() == null) return false;

        RPGPlayer rpgPlayer = core.getPlayerManager().getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null || rpgPlayer.getCurrentClass() == null) return false;

        boolean prevented = rpgPlayer.getCurrentClass().onFatalDamage(player, rpgPlayer, event);
        if (prevented) {
            if (event != null) {
                event.setCancelled(true);
                event.setDamage(0.0);
            }

            UUID playerId = player.getUniqueId();
            long expectedEnd = System.currentTimeMillis() + 2000L;
            deathSaveIFrameEnd.put(playerId, expectedEnd);

            player.setNoDamageTicks(40);
            player.setMetadata("RPG_Death_Save_IFrame", new org.bukkit.metadata.FixedMetadataValue(core, true));
            new org.bukkit.scheduler.BukkitRunnable() {
                @Override
                public void run() {
                    long currentEnd = deathSaveIFrameEnd.getOrDefault(playerId, 0L);
                    if (currentEnd <= expectedEnd) {
                        deathSaveIFrameEnd.remove(playerId);
                        if (player.hasMetadata("RPG_Death_Save_IFrame")) {
                            player.removeMetadata("RPG_Death_Save_IFrame", core);
                        }
                    }
                }
            }.runTaskLater(core, 40L);
        }
        return prevented;
    }
    private void applyProcessedDamageToPlayer(RPGCore core, Player victim, RPGPlayer rpgVictim,
                                              double finalDamage, boolean resetNoDamageTicks) {
        if (victim.getAttribute(Attribute.ARMOR) != null) {
            victim.getAttribute(Attribute.ARMOR).setBaseValue(0.0);
        }
        if (victim.getAttribute(Attribute.ARMOR_TOUGHNESS) != null) {
            victim.getAttribute(Attribute.ARMOR_TOUGHNESS).setBaseValue(0.0);
        }
        if (resetNoDamageTicks) {
            victim.setNoDamageTicks(0);
        }
        if (core != null) {
            final double damageToApply = finalDamage;
            new org.bukkit.scheduler.BukkitRunnable() {
                @Override
                public void run() {
                    if (!victim.isOnline() || !victim.isValid() || victim.isDead()
                            || victim.hasMetadata("RPG_Death_Save_IFrame")) {
                        return;
                    }
                    victim.setMetadata("RPG_Bypass_Damage", new org.bukkit.metadata.FixedMetadataValue(core, true));
                    try {
                        victim.damage(damageToApply);
                    } finally {
                        victim.removeMetadata("RPG_Bypass_Damage", core);
                    }
                    if (bossBarManager != null) {
                        bossBarManager.updateBars(victim, rpgVictim);
                    }
                }
            }.runTaskLater(core, 1L);
        }
    }

    private double computeReworkedFallDamage(Player player, RPGPlayer rpgPlayer, EntityDamageEvent event) {
        double rawFallDist = player.getFallDistance();
        if (!Double.isFinite(rawFallDist) || rawFallDist <= 0.0) {
            rawFallDist = event.getDamage() + 3.0;
        }

        double vanillaSafe = 3.0;
        org.bukkit.attribute.AttributeInstance safeAttr = player.getAttribute(Attribute.SAFE_FALL_DISTANCE);
        if (safeAttr != null && Double.isFinite(safeAttr.getValue())) {
            vanillaSafe = safeAttr.getValue();
        }

        int ffLevel = 0;
        ItemStack boots = player.getInventory().getBoots();
        if (boots != null && boots.hasItemMeta()) {
            ffLevel = Math.max(0, boots.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.FEATHER_FALLING));
        }

        int jumpLevel = 0;
        org.bukkit.potion.PotionEffect jumpEff = player.getPotionEffect(org.bukkit.potion.PotionEffectType.JUMP_BOOST);
        if (jumpEff != null && jumpEff.getAmplifier() >= 0 && jumpEff.getAmplifier() < 100) {
            jumpLevel = jumpEff.getAmplifier() + 1;
        }

        double safeThreshold = Math.max(5.0, vanillaSafe) + (ffLevel * 1.5) + (jumpLevel * 1.0);
        double effectiveDist = rawFallDist - safeThreshold;
        if (effectiveDist <= 0.0) return 0.0;

        double maxHp = rpgPlayer.getTotalMaxHealth();
        if (!Double.isFinite(maxHp) || maxHp <= 0.0) return 0.0;

        double basePct;
        if (effectiveDist <= 20.0) {
            basePct = effectiveDist * 0.015;
        } else if (effectiveDist <= 45.0) {
            basePct = 0.30 + ((effectiveDist - 20.0) * 0.018);
        } else {
            basePct = Math.min(1.20, 0.75 + ((effectiveDist - 45.0) * 0.012));
        }

        double damage = maxHp * basePct;

        // Giảm thêm theo bùa Feather Falling (8% / cấp, trần 40%)
        if (ffLevel > 0) {
            damage *= (1.0 - Math.min(0.40, ffLevel * 0.08));
        }

        // Giáp giảm sát thương rơi (60% hiệu quả công thức MOBA)
        Map<String, Double> stats = rpgPlayer.getTotalStatsMap();
        double armor = (stats != null) ? stats.getOrDefault("Giáp", 0.0) : 0.0;
        if (!Double.isFinite(armor)) armor = 0.0;
        double kConst = CombatManager.getPlayerDefenseConstant(player.getLevel());
        damage *= (kConst / Math.max(10.0, kConst + (armor * 0.60)));

        // RESISTANCE / giảm ST nhận vào toàn cục (Hard Cap 65%)
        damage *= CombatManager.getIncomingDamageMultiplier(player, null);

        return Double.isFinite(damage) ? Math.max(1.0, damage) : 0.0;
    }
}