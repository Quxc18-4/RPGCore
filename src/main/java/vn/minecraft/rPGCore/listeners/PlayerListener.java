package vn.minecraft.rPGCore.listeners;

import org.bukkit.Material;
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
    private final java.util.Map<java.util.UUID, Long> lastFireDamageTimers = new java.util.HashMap<>();

    public PlayerListener(PlayerManager playerManager, BossBarManager bossBarManager) {
        this.playerManager = playerManager;
        this.bossBarManager = bossBarManager;
    }

    // ==========================================
    // 1. HÀM KIỂM TRA VŨ KHÍ DÙNG CHUNG (Cực kỳ quan trọng cho Phase 3)
    // ==========================================
    public static boolean isValidWeaponForClass(ItemStack weapon, String classId) {
        if (weapon == null || weapon.getType() == Material.AIR) return false;

        // [BỔ SUNG]: Bỏ qua Cuốc Thu Hoạch của Nông Dân, không tính là vũ khí
        if (weapon.hasItemMeta()) {
            org.bukkit.persistence.PersistentDataContainer pdc = weapon.getItemMeta().getPersistentDataContainer();
            org.bukkit.NamespacedKey key = new org.bukkit.NamespacedKey(getInstance(), "rpg_item_id");
            if (pdc.has(key, org.bukkit.persistence.PersistentDataType.STRING)) {
                if ("tool_harvest_hoe".equals(pdc.get(key, org.bukkit.persistence.PersistentDataType.STRING))) {
                    return false;
                }
            }
        }

        Material mainType = weapon.getType();
        String cId = classId.toLowerCase();

        if (mainType == Material.BOW || mainType == Material.CROSSBOW) return cId.equals("archer");
        if (mainType == Material.SHEARS) return cId.equals("assassin");
        if (mainType == Material.STICK || mainType == Material.BLAZE_ROD || mainType == Material.BREEZE_ROD) return cId.equals("mage");
        if (mainType == Material.LEAD) return cId.equals("summoner");
        if (mainType.name().endsWith("_AXE")) return cId.equals("bard") || cId.equals("commoner");
        if (mainType.name().endsWith("_HOE")) return cId.equals("reaper") || cId.equals("commoner");
        if (mainType.name().endsWith("_SWORD")) return cId.equals("warrior") || cId.equals("commoner");
        if (mainType.name().endsWith("_SHOVEL")) return cId.equals("paladin") || cId.equals("commoner");
        if (mainType == Material.SHIELD) return cId.equals("tanker") || cId.equals("commoner");

        return false; // Cầm đất, đá, lúa mì... không tính là vũ khí
    }

    // ==========================================
    // 2. CỔNG ĐIỀU PHỐI CLICK CHUỘT (Delegation)
    // ==========================================
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;

        if (player.hasMetadata("Is_Casting")) return;

        // [MỚI THÊM]: Chặn tuyệt đối việc gọi đòn đánh cơ bản (như Bắn cung, Quất roi) khi đang múa Combo
        // [ĐÃ SỬA]: Chặn tuyệt đối đòn đánh cơ bản (LEFT CLICK) khi đang múa Combo.
        // Nhưng CHO PHÉP Chuột Phải đi qua để dùng các kỹ năng đặc biệt của Class (như Unsummon).
        if (player.hasMetadata("Is_Combo_Casting")) {
            if (event.getAction().name().contains("LEFT")) {
                return;
            }
        }

        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null) return;

        ItemStack weapon = player.getInventory().getItemInMainHand();

        // Chỉ chuyển giao cho Class nếu đang cầm đúng vũ khí phái mình
        if (isValidWeaponForClass(weapon, rpgPlayer.getCurrentClass().getId())) {
            // Đã dọn dẹp hàm check Equipment ở đây vì Phễu lọc đã lo!

            if (event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
                event.setCancelled(true);
            }
            if (event.getAction().name().contains("LEFT")) {
                rpgPlayer.getCurrentClass().executeLeftClick(player, rpgPlayer, weapon); // Gọi qua execute
            } else if (event.getAction().name().contains("RIGHT")) {
                rpgPlayer.getCurrentClass().executeRightClick(player, rpgPlayer, weapon); // Gọi qua execute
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
                // Gọi Trưởng phòng tự xử lý mũi tên của mình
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

                // [FIX LỖI XUYÊN THẤU]: Nếu là đạn xuyên, KHÔNG ĐƯỢC CANCEL vì sẽ làm đạn bị dội ngược (Bounce)
                if (arrow.hasMetadata("Is_Piercing_Arrow")) {
                    event.setDamage(0.0); // Ép sát thương Vanilla về 0, nhưng vẫn cho phép sự kiện tiếp tục để đạn xuyên qua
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

        // ==========================================
        // [CỔNG VIP]: CHO PHÉP "NGÒI NỔ" CỦA RPGCORE ĐI THẲNG VÀO MÁU
        // ==========================================
        if (event.getEntity().hasMetadata("RPG_Bypass_Damage")) {
            // Giữ lại một xíu sát thương Vanilla để tạo Knockback và chớp đỏ!
            event.setDamage(0.01);
            return; // Dừng code tại đây, cho phép Bukkit trừ máu trực tiếp!
        }

        // ==========================================
        // XỬ LÝ SÁT THƯƠNG TỪ THÚ TRIỆU HỒI GÂY RA
        // ==========================================
        if (event.getDamager().hasMetadata("Summoner_Pet")) {
            java.util.List<org.bukkit.metadata.MetadataValue> metaList = event.getDamager().getMetadata("Summoner_Pet");
            if (metaList == null || metaList.isEmpty()) return;

            event.setCancelled(true); // Hủy đòn vật lý gốc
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

                // [CHỐNG ĐÁNH ĐÔI]: Chỉ gây sát thương nếu > 0
                if (finalPetDamage > 0) {
                    boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
                    if (!hadGhostLock) {
                        owner.setMetadata("Ghost_L_Blocker", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
                    }
                    try {
                        // applySkillPenalty = false vì đây là đòn cận chiến đơn mục tiêu chính của thú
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

            // ==========================================
            // DÙNG BỘ LỌC CHUẨN (Thay thế đoạn chặn đánh đệ tử cũ)
            // Lọc chính xác địch/ta/Guild
            // ==========================================
            if (!CombatManager.canTarget(attacker, target)) {
                event.setCancelled(true); // Hủy sát thương nếu đánh vào Pet phe mình hoặc người cùng Guild
                return;
            }

            // Ngoại lệ: Cho phép sát thương từ Kỹ năng (Skill) được đi qua
            if (attacker.hasMetadata("Skill_Damage_Lock") || attacker.hasMetadata("Skill_Just_Cast") || attacker.hasMetadata("Is_Casting")) {
                if (!attacker.hasMetadata("Skill_Damage_Lock")) event.setCancelled(true);
                return;
            }

            RPGPlayer rpgAttacker = playerManager.getRPGPlayer(attacker.getUniqueId());
            if (rpgAttacker != null) {
                String classId = rpgAttacker.getCurrentClass().getId();
                ItemStack mainItem = attacker.getInventory().getItemInMainHand();

                // ==========================================
                // KHÓA ĐÁNH THƯỜNG KHI ĐANG BẤM COMBO
                // ==========================================
                if (attacker.hasMetadata("Is_Combo_Casting")) {
                    event.setCancelled(true);
                    return;
                }

                // Lọc rác vũ khí (Không cho Chiến binh dùng Cung đập quái)
                if (!isValidWeaponForClass(mainItem, classId)) {
                    event.setCancelled(true);
                    return;
                }

                // ==========================================
                // [CHUẨN SOLID]: GIAO QUYỀN QUYẾT ĐỊNH CHO TỪNG CLASS
                // ==========================================
                if (!rpgAttacker.getCurrentClass().performMeleeAttack(attacker, rpgAttacker, target, mainItem)) {
                    event.setCancelled(true);
                    return; // Nếu Class (như Archer/Summoner) trả về false -> Hủy ngay sát thương tay
                }

                EquipmentListener eqListener = new EquipmentListener(playerManager);
                if (!eqListener.canPlayerUse(attacker, mainItem)) {
                    event.setCancelled(true);
                    return;
                }

                rpgAttacker.setInCombat();

                // [FIX LỖI AOE]: Chặn hoàn toàn sát thương lan (Sweep Attack) của kiếm Vanilla
                if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {
                    event.setCancelled(true);
                    return;
                }

                if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {

                    // ==========================================
                    // TRƯỞNG PHÒNG NHÚNG TAY: Lấy hệ số nhân sát thương từ Class (Đa hình)
                    // ==========================================
                    double classDmgMultiplier = rpgAttacker.getCurrentClass().onMeleeHit(attacker, rpgAttacker, target, 1.0);

                    boolean isMagicWeapon = rpgAttacker.getStats().maxMagicalDamage > 0;
                    double extraCritRate = 0.0;
                    double extraCritDmg = 0.0;

                    // Fatal Blow (Cường hóa)
                    if (attacker.hasMetadata("Assassin_FatalBlow_Level")) {
                        int fbLevel = attacker.getMetadata("Assassin_FatalBlow_Level").get(0).asInt();
                        extraCritRate = 50.0 + ((fbLevel - 1) * 10.0);
                        extraCritDmg = 300.0 + ((fbLevel - 1) * 20.0);

                        attacker.removeMetadata("Assassin_FatalBlow_Level", getInstance());
                        attacker.getWorld().spawnParticle(org.bukkit.Particle.ENCHANTED_HIT, target.getLocation().add(0, 1, 0), 20, 0.3, 0.3, 0.3, 0.1);
                        attacker.sendMessage("§c§l[!] §fĐòn đánh thường được Cường hóa!");
                    }

                    // TÍNH SÁT THƯƠNG TỔNG
                    double finalDamage = CombatManager.calculateDamage(
                            attacker, rpgAttacker, target, classDmgMultiplier, 0.0, extraCritRate, extraCritDmg, isMagicWeapon, false
                    );

                    event.setDamage(finalDamage);
                    CombatManager.applyLifeSteal(attacker, rpgAttacker, finalDamage, 0.0, isMagicWeapon, false);
                    DurabilityManager.damageItem(attacker, rpgAttacker, mainItem, 1);

                    // [CHUẨN SOLID]: BÁO CÁO ĐÒN ĐÁNH TAY TRÚNG ĐÍCH CHO CLASS XỬ LÝ
                    rpgAttacker.getCurrentClass().onAttackLanded(attacker, target);
                }
            }
        }

        // --- XỬ LÝ KHI NGƯỜI CHƠI BỊ ĐÁNH TRÚNG ---
        if (event.getEntity() instanceof Player) {
            Player victim = (Player) event.getEntity();

            // Đang trong 2s bất tử sau khi vừa được cứu mạng -> bỏ qua đòn đánh
            if (victim.hasMetadata("RPG_Death_Save_IFrame")) {
                event.setCancelled(true);
                return;
            }

            // ==========================================
            // [BƯỚC 3]: NÉ 100% ĐẠN ĐẠO KHI TÀNG HÌNH
            // ==========================================
            if (victim.hasMetadata("Assassin_Stealth") && event.getDamager() instanceof Projectile) {
                event.setCancelled(true); // Hủy hoàn toàn sát thương từ mũi tên/phép

                // Hiệu ứng lách người né đạn (Tùy chọn)
                victim.playSound(victim.getLocation(), org.bukkit.Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 2.0f);
                victim.getWorld().spawnParticle(org.bukkit.Particle.SQUID_INK, victim.getLocation().add(0, 1, 0), 5, 0.2, 0.2, 0.2, 0.05);
                return; // Dừng xử lý luôn, không cho đi tiếp vào các hàm tính giáp
            }

            RPGPlayer rpgVictim = playerManager.getRPGPlayer(victim.getUniqueId());

            if (rpgVictim != null) {
                rpgVictim.setInCombat();

                LivingEntity attackerEntity = null;
                org.bukkit.entity.Entity rawAttacker = event.getDamager();

                // 1. XỬ LÝ ĐẠN ĐẠO (PROJECTILES) NHƯ CŨ
                if (rawAttacker instanceof Projectile) {
                    org.bukkit.projectiles.ProjectileSource shooter = ((Projectile) rawAttacker).getShooter();
                    if (shooter instanceof LivingEntity) {
                        attackerEntity = (LivingEntity) shooter;
                    }
                }
                // 2. XỬ LÝ CẬN CHIẾN & [LỘT MẶT NẠ ARMOR STAND / ĐỆ TỬ]
                else if (rawAttacker instanceof LivingEntity) {
                    attackerEntity = (LivingEntity) rawAttacker; // Mặc định thủ phạm là kẻ trực tiếp đánh

                    java.util.Optional<io.lumine.mythic.core.mobs.ActiveMob> amOpt = io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().getActiveMob(rawAttacker.getUniqueId());

                    if (amOpt.isPresent()) {
                        io.lumine.mythic.core.mobs.ActiveMob am = amOpt.get();
                        // 2a. Kiểm tra xem nó có Parent không (Cơ chế summon)
                        if (am.getParent().isPresent()) {
                            // [ĐÃ SỬA]: Gọi thẳng .getUniqueId() từ getParent().get()
                            org.bukkit.entity.Entity parentEntity = org.bukkit.Bukkit.getEntity(am.getParent().get().getUniqueId());

                            if (parentEntity instanceof LivingEntity && parentEntity.isValid()) {
                                attackerEntity = (LivingEntity) parentEntity; // LỘT MẶT NẠ! Thủ phạm là con Boss!
                            }
                        }
                        // 2b. Dự phòng: Kiểm tra Owner
                        else if (am.getOwner().isPresent()) {
                            // [ĐÃ SỬA]: Gọi thẳng .getUniqueId() từ getOwner().get()
                            org.bukkit.entity.Entity ownerEntity = org.bukkit.Bukkit.getEntity(am.getOwner().get().getUniqueId());

                            if (ownerEntity instanceof LivingEntity && ownerEntity.isValid()) {
                                attackerEntity = (LivingEntity) ownerEntity; // LỘT MẶT NẠ!
                            }
                        }
                    }
                }

                // ==========================================
                // [BƯỚC 1]: CẢM BIẾN PHÒNG VỆ AI SUMMONER
                // ==========================================
                if (attackerEntity != null && rpgVictim.getCurrentClass() instanceof SummonerClass) {
                    SummonPetManager.recordDefendTarget(victim, attackerEntity);
                }

                // ==========================================
                // LẤY ĐÚNG SÁT THƯƠNG TỪ SỰ KIỆN
                // ==========================================
                double initialDamage = event.getDamage();

                // Chuyển mức sát thương vào cho Class xử lý (Khôi phục Multiplier, Trừ Giáp, Khiên...)
                double modifiedDamage = rpgVictim.getCurrentClass().onTakeDamage(victim, rpgVictim, attackerEntity, initialDamage);

                // Đi qua CombatManager để tính Né Tránh / Đỡ đòn
                double finalDamage = CombatManager.calculateDamageTaken(victim, rpgVictim, attackerEntity, modifiedDamage);

                // ==========================================
                // [MÔ HÌNH NGÒI NỔ]: BIẾN MYTHICMOBS THÀNH KẺ CHỈ ĐIỂM
                // ==========================================
                if (finalDamage <= 0) {
                    event.setCancelled(true);
                } else {
                    // 1. Tịch thu giáp chìm Vanilla
                    if (victim.getAttribute(Attribute.ARMOR) != null) {
                        java.util.Objects.requireNonNull(victim.getAttribute(Attribute.ARMOR)).setBaseValue(0.0);
                        java.util.Objects.requireNonNull(victim.getAttribute(Attribute.ARMOR_TOUGHNESS)).setBaseValue(0.0);
                    }

                    // 2. [FIX SÚNG MÁY SLIME]: Xóa thời gian bất tử
                    // CHỈ xóa I-Frames đối với các đòn Kỹ năng (Hệ số initialDamage < 20.0).
                    // VÀ TUYỆT ĐỐI BỎ QUA Slime/Magma Cube vì bọn này gây sát thương bằng va chạm!
                    if (initialDamage <= 20.0 && !(attackerEntity instanceof org.bukkit.entity.Slime)) {
                        victim.setNoDamageTicks(0);
                    }
                    // 3 & 4. Gắn cờ VIP ngay lúc kích nổ và luôn gỡ trong finally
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

                    // 5. [TUYỆT CHIÊU KẾT LIỄU]: HỦY sự kiện gốc để MythicMobs tịt ngòi!
                    event.setCancelled(true);
                }
            }
        }
    }

    // ==========================================
    // 4. QUÁI MẤT MỤC TIÊU KHI TÀNG HÌNH (Dời từ AssassinListener)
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

    // --- CÁC SỰ KIỆN CŨ GIỮ NGUYÊN (Không đổi) ---
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        // XÓA DÒNG NÀY: playerManager.loadPlayer(player);
        // XÓA DÒNG NÀY: bossBarManager.createBars(player, rpgPlayer);

        // Chỉ để lại thông báo chào mừng cơ bản hoặc không làm gì cả.
        // Việc load dữ liệu sẽ được chuyển sang AuthManager thực hiện sau khi login thành công.
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());

        // Chỉ lưu nếu họ đã đăng nhập (đang tồn tại trong activePlayers)
        if (rpgPlayer != null) {
            if (rpgPlayer.getCurrentClass() instanceof SummonerClass) {
                ((SummonerClass) rpgPlayer.getCurrentClass()).clearAllPets(player);
            }

            // Dọn dẹp trạng thái bay
            if (player.hasMetadata("RPGCore_Hovering")) {
                StatusEffectManager.removeCustomHover(player, false);
            }

            CombatManager.cleanupPlayer(event.getPlayer().getUniqueId());

            bossBarManager.removeBars(player);

            // ==========================================
            // QUAN TRỌNG: GỌI LƯU CẢ 3 HỆ THỐNG CÙNG LÚC
            // ==========================================

            // 1. Lưu dữ liệu Người chơi (Túi đồ, Chỉ số, Class...)
            playerManager.savePlayer(player.getUniqueId(), true, true);

            // 2. Lưu dữ liệu Nghề nghiệp (Job)
            JobManager.savePlayerData(player.getUniqueId(), true);

            // 3. Lưu dữ liệu Thú cưỡi (Mount) và Xóa rác trên RAM (Tham số thứ 3 là true)
            getInstance().getMountDataManager().saveProfile(player.getUniqueId(), true, true);

            // Thu hồi thú cưỡi nếu đang gọi ra ngoài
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
        // [Toàn bộ logic môi trường lửa/độc/rơi của bạn giữ nguyên, tôi không sửa gì thêm ở đây]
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
            }
            else if (cause == EntityDamageEvent.DamageCause.POISON || cause == EntityDamageEvent.DamageCause.WITHER) {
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
            // ==========================================
            // [CƠ CHẾ UNIVERSAL]: CHỐNG SỐC SÁT THƯƠNG NGÃ
            // ==========================================
            if (cause == EntityDamageEvent.DamageCause.FALL) {
                if (player.hasMetadata("RPGCore_SafeFall")) {
                    event.setCancelled(true);
                    player.setFallDistance(0);
                    // Xóa cờ sau khi đã tiếp đất an toàn
                    player.removeMetadata("RPGCore_SafeFall", getInstance());
                    return;
                }
            }

            // 2. Cờ SafeFall Linh Hoạt (Miễn sát thương ngã theo giới hạn độ cao)
            if (player.hasMetadata("RPGCore_SafeFall_Distance")) {
                // Lấy ngưỡng an toàn do các Skill tự quy định
                double safeDistance = player.getMetadata("RPGCore_SafeFall_Distance").get(0).asDouble();

                if (player.getFallDistance() <= safeDistance) {
                    event.setCancelled(true);
                    // KHÔNG XÓA cờ ở đây vì nó là buff duy trì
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
    // CỔNG ĐIỀU PHỐI TƯƠNG TÁC ENTITY (CHẶN DÂY DẮT, MỞ KHO ĐỒ LÀNG...)
    // ==========================================
    @EventHandler
    public void onPlayerInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;

        Player player = event.getPlayer();
        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
        if (rpgPlayer == null) return;

        ItemStack weapon = player.getInventory().getItemInMainHand();
        String classId = rpgPlayer.getCurrentClass().getId();

        if (isValidWeaponForClass(weapon, classId)) {
            event.setCancelled(true);
            // Báo cáo qua phễu lọc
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

        // 1. GỌI PROFILE ĐỂ XỬ LÝ HIỆU ỨNG NỔ/CHẾT (CHUẨN SOLID)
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

        // 2. HOÀN TRẢ MANA THẾ CHẤP CHO CHỦ NHÂN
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

            // Chỉ chủ nhân mới được tương tác
            if (event.getPlayer().getUniqueId().toString().equals(ownerId)) {
                IPetProfile profile = SummonPetManager.getProfile(typeMeta.get(0).asString());
                if (profile != null && ent instanceof LivingEntity) {
                    profile.onInteract(event.getPlayer(), (LivingEntity) ent, event.getPlayer().getInventory().getItemInMainHand());
                    event.setCancelled(true); // Chặn hành động mặc định của Vanilla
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
                // Nếu là phái xài Nộ (Warrior) -> Thưởng 15 Nộ Khí khi kết liễu!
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

            // Lấy trực tiếp vũ khí đang cầm Ở TAY PHẢI lúc bấm F
            ItemStack weapon = player.getInventory().getItemInMainHand();

            // 1. Kiểm tra xem có đang cầm đúng vũ khí phái mình không
            if (isValidWeaponForClass(weapon, rpgPlayer.getCurrentClass().getId())) {

                // [FIX TRIỆT ĐỂ]: Đã cầm vũ khí chính của phái thì TUYỆT ĐỐI KHÔNG CHO quăng sang tay trái (phím F).
                // Bất kể kỹ năng có đang cooldown hay không, phải cản lại ngay lập tức!
                event.setCancelled(true);

                // 2. Sau khi đã cản, mới giao quyền cho Class xử lý kỹ năng (Đổi nguyên tố, buff, v.v...)
                // Kỹ năng chạy được hay không (do Cooldown) giờ không còn ảnh hưởng tới việc văng đồ nữa.
                rpgPlayer.getCurrentClass().onSwapItem(player, rpgPlayer, weapon);
            }
        }
    }

    @EventHandler
    public void onPlayerSneak(org.bukkit.event.player.PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        if (event.isSneaking() && player.hasMetadata("RPGCore_Hovering")) {
            // Nếu có cờ NoSneakCancel (của Mage) thì không được tự ý hủy bay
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

        // Bắt các đòn tấn công bằng Đạn đạo (Cung tên, Cầu tuyết, Bình thuốc...)
        if (event.getDamager() instanceof Projectile) {
            Projectile proj = (Projectile) event.getDamager();
            if (proj.getShooter() instanceof Player) {
                attacker = (Player) proj.getShooter();
            }
        }
        // Bắt dự phòng các đòn sát thương trực tiếp khác (Nếu onDealDamage bỏ sót)
        else if (event.getDamager() instanceof Player) {
            attacker = (Player) event.getDamager();
        }

        // KÍCH HOẠT GIAO TRANH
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

            // [ANTI-ABUSE 1]: Nếu đồ có Thrower (nghĩa là do Player vứt ra) -> Bỏ qua
            if (itemEntity.getThrower() != null) return;

            // [ANTI-ABUSE 2]: Nếu đồ do Máy thả (Dropper/Dispenser) nhả ra -> Bỏ qua
            if (itemEntity.hasMetadata("Dropped_By_Machine")) return;

            ItemStack item = itemEntity.getItemStack();

            // [ANTI-ABUSE 3]: Chỉ kích hoạt nếu là vật phẩm RPG (nằm trong ItemManager)
            if (!item.hasItemMeta() || !item.getItemMeta().getPersistentDataContainer().has(new org.bukkit.NamespacedKey(getInstance(), "rpg_item_id"), org.bukkit.persistence.PersistentDataType.STRING)) {
                return;
            }

            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
            if (rpgPlayer == null) return;

            // [Set 4] Scavenger: 10% x2 vật phẩm nhặt được
            if (rpgPlayer.hasSetBonus("scavenger", 4)) {
                if (Math.random() <= 0.10) {
                    player.getInventory().addItem(item.clone());
                    player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, 1f, 2f);

                    // Lấy tên vật phẩm (Có màu mè đàng hoàng)
                    String itemName = item.getItemMeta().hasDisplayName() ? item.getItemMeta().getDisplayName() : "§f" + item.getType().name();

                    // Thông báo chuẩn xịn, ngầu đét
                    player.sendMessage("§6§l[SCAVENGER] §eKích hoạt Nội tại: x2 " + itemName + "§e!");
                }
            }

            // [Set 4] Experienced: 5% phát hiện Xu vật lý
            if (rpgPlayer.hasSetBonus("experienced", 4)) {
                if (Math.random() <= 0.05) {
                    getInstance().getCurrencyManager().givePhysicalCurrency(player, 10);

                    // Thông báo đồng bộ với Scavenger
                    player.sendMessage("§e§l[EXPERIENCED] §fKích hoạt Nội tại: §6Nhặt được thêm 10 Đồng!");
                    player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                }
            }
        }
    }

    // ==========================================
    // [ANTI-ABUSE]: GẮN MÁC ĐỒ TỪ MÁY PHÂN PHÁT (BẤT CHẤP API VERSION)
    // ==========================================
    @org.bukkit.event.EventHandler
    public void onItemSpawn(ItemSpawnEvent event) {
        org.bukkit.Location loc = event.getLocation();
        org.bukkit.World world = loc.getWorld();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();

        // Quét không gian 3x3 xung quanh vật phẩm vừa rơi ra
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    org.bukkit.Material type = world.getBlockAt(bx + x, by + y, bz + z).getType();
                    if (type == org.bukkit.Material.DISPENSER || type == org.bukkit.Material.DROPPER) {
                        // Nếu phát hiện nhả ra từ máy -> Gắn mác rác công nghiệp ngay!
                        event.getEntity().setMetadata("Dropped_By_Machine", new org.bukkit.metadata.FixedMetadataValue(getInstance(), true));
                        return;
                    }
                }
            }
        }
    }
//    // ==========================================
//    // CAMERA QUÉT SỰ KIỆN CUỐI CÙNG CỦA BUKKIT
//    // ==========================================
//    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
//    public void onFinalDamageCheck(EntityDamageByEntityEvent event) {
//        if (event.getEntity() instanceof Player) {
//            Player p = (Player) event.getEntity();
//            p.sendMessage("§d[BUKKIT CHỐT SỔ] Sát thương thực tế chuẩn bị trừ: " + event.getDamage());
//        }
//    }
    // ==========================================
    // CỔNG CHẶN TỬ VONG DÙNG CHUNG CHO MỌI CLASS
    // ==========================================
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFatalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        if (player.isDead()) return;

        // Cửa sổ bất tử thực tế 2s sau khi vừa kích hoạt cứu mạng (chặn 2 hit runTaskLater dồn cục)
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