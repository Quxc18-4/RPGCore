package vn.minecraft.rPGCore.skills.summoner;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class DragonSummonUltimateSkill implements ISkill, Listener {

    public static final String META_DRAGON_ULT = "Summoner_Dragon_Ult";
    private static final String META_DRAGON_FALL_IMMUNE = "Dragon_Fall_Immune_Until";

    private enum RefundMode { ZERO, EXCESS_MANA, FULL_PRE_CAST }
    private static final RefundMode REFUND_MODE = RefundMode.EXCESS_MANA;

    private static final boolean MINI_USE_REAL_DRAGON = true;
    private static final boolean ALLOW_EARLY_DETONATE = false;

    private static final double BASE_MANA_REQUIRED = 350.0;
    private static final double OUTDOOR_BONUS_MANA_STEP = 200.0;
    private static final int OUTDOOR_BONUS_SECONDS_PER_STEP = 5;
    private static final int MAX_OUTDOOR_BONUS_SECONDS = 30;
    private static final double INDOOR_BONUS_MANA_STEP = 250.0;
    private static final int MAX_MINI_DRAGONS = 10;

    private static final int SKY_CHECK_HEIGHT = 14;
    private static final double CRUISE_HEIGHT = 9.0;
    private static final double MOUNT_RANGE = 10.0;
    private static final double COMBAT_MOVE_SPEED_BONUS = 15.0;
    private static final double MOUNTED_DAMAGE_REDUCTION = 0.30;

    private static final long SUB_SKILL_CD_MS = 8_000L;
    private static final int ELEMENT_ROTATE_TICKS = 100; // Xoay nguyên tố mỗi 5s
    private static final int DIVE_WARNING_TICKS = 60;
    private static final int DIVE_FLIGHT_TICKS = 14;

    private final JavaPlugin plugin;
    private final ElementalDragonProfile profile = new ElementalDragonProfile();

    private static final Map<UUID, DragonSession> ACTIVE_SESSIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, DragonSession> LOCK_ID_TO_SESSION = new ConcurrentHashMap<>();
    private static boolean hooksRegistered = false;

    private enum DragonState { COMBAT_AIR, LANDED_HOLD, MOUNTED, DIVE_WARNING }

    public DragonSummonUltimateSkill(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        registerGlobalHooks();
    }

    private static void registerGlobalHooks() {
        if (hooksRegistered) return;
        hooksRegistered = true;

        CombatManager.registerCombatModifier(new CombatManager.ICombatModifier() {
            @Override
            public double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) {
                if (!(victim instanceof Player player)) return 0.0;
                DragonSession s = ACTIVE_SESSIONS.get(player.getUniqueId());
                if (s == null || s.ended) return 0.0;
                return (s.state == DragonState.MOUNTED) ? MOUNTED_DAMAGE_REDUCTION : getCombatDamageReduction(s.level);
            }
        });

        CombatManager.registerStatModifier((player, stats) -> {
            DragonSession s = ACTIVE_SESSIONS.get(player.getUniqueId());
            if (s == null || s.ended) return;
            stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + COMBAT_MOVE_SPEED_BONUS);
        });
    }

    // ==========================================
    // THÔNG SỐ KỸ NĂNG (ISkill)
    // ==========================================
    @Override public String getId() { return "summoner_dragon_ultimate"; }
    @Override public String getName() { return "§6§l[TUYỆT KỸ TỐI THƯỢNG: THƯỢNG CỔ LONG VƯƠNG]"; }
    @Override public String getRequiredClass() { return "summoner"; }
    @Override public Material getIcon() { return Material.DRAGON_HEAD; }
    @Override public int getMaxLevel() { return 3; }
    @Override public int getUpgradeCost(int currentLevel) { return 2; }
    @Override public int getRequiredPlayerLevel() { return 50; }
    @Override public Map<String, Integer> getRequiredSkills() { return new HashMap<>(); }
    @Override public double getManaCost(int level) { return BASE_MANA_REQUIRED; }
    @Override public long getCooldown(int level) { return (50L - (level * 5L)) * 1000L; }

    @Override
    public void onServerDisable() {
        cleanupAll();
    }

    private int getBaseDurationSeconds(int level) { return 15 + (level * 5); }
    private int getBaseMiniCount(int level) { return 2 + level; }
    private static double getCombatDamageReduction(int level) { return 0.10 + (level * 0.05); }

    @Override
    public List<String> getDescription(int level) {
        int dur = getBaseDurationSeconds(level);
        int cdSec = (int) (getCooldown(level) / 1000L);
        int mini = getBaseMiniCount(level);
        int drPct = (int) Math.round(getCombatDamageReduction(level) * 100);
        int baPct = (int) Math.round(profile.getBaImpactMult(level) * 100);
        int poolPct = (int) Math.round(profile.getBaPoolTickMult(level) * 100);
        int bombPct = (int) Math.round(profile.getBombMult(level) * 100);
        int divePct = (int) Math.round(profile.getDiveMult(level) * 100);

        return Arrays.asList(
                "§6§o\"Khi bầu trời rực cháy dưới đôi cánh cổ đại, mọi vương quốc đều phải quỳ gối...\"",
                "",
                "§7Thu hồi toàn bộ linh thú và dâng hiến trọn nguồn ma lực",
                "§7để phá vỡ phong ấn cổ, triệu hồi Chúa Rồng từ tầng mây",
                "§7— hoặc đánh thức bầy rồng con giữa lòng hang sâu.",
                "",
                "§f§l[THÔNG SỐ TUYỆT KỸ]",
                "§f▪ Tiêu hao: §bKhóa toàn bộ Mana §8(Tối thiểu 350)",
                "§f▪ Thời gian: §a" + dur + " giây §8| §fHồi chiêu: §b" + cdSec + " giây §8(Sau cú lao nổ)",
                "§f▪ Ngoài trời: §61 Chúa Rồng §8(+5s mỗi 200 Mana dư, tối đa +30s)",
                "§f▪ Trong hang: §e" + mini + " Rồng Con §8(+1 con mỗi 250 Mana dư, tối đa 10)",
                "§f▪ Buff chủ nhân: §a+" + drPct + "% Miễn thương §8| §a+15% Tốc chạy",
                "§f▪ Hơi thở: §c" + baPct + "% §fST phép + vũng §c" + poolPct + "%§f/0.5s §8(2 giây)",
                "",
                "§b§l❖ VÒNG XOAY NGUYÊN TỐ ❖",
                "§7Chuyển đổi mỗi §a5 giây §7hoặc khi Oanh Tạc:",
                "§cHỏa §8(cháy) • §bBăng §8(chậm) • §fGió §8(đẩy lùi) • §6Đất §8(khiên)",
                "§3Tâm Linh §8(+8% xuyên phép) • §eÁnh Sáng §8(hồi máu)",
                "",
                "§6§l❖ OANH TẠC TRÊN KHÔNG ❖",
                "§7Mỗi §a8 giây§7, lướt qua rải §e7 bom phép §7gây §c" + bombPct + "% §7ST phép",
                "§7lên kẻ địch §8(Tối đa 3 bom; bom 2–3 còn 45% sát thương).",
                "",
                "§4§l❖ ĐÒN HỦY DIỆT ❖",
                "§7Trong §a3 giây cuối§7, gầm báo hiệu rồi bổ nhào xuống đất",
                "§7nổ bán kính §e8 block§7, gây §c" + divePct + "% §7ST phép và khóa cứng §e2 giây§7.",
                "",
                "§8▪ Shift+Chuột phải: Gọi hạ / Tiếp tục đánh (Không thể hủy sớm)",
                "§8▪ Chuột phải khi hạ thấp: Cưỡi (0 DPS, +30% Miễn thương)",
                "",
                "§8§o(Khế ước trói buộc bằng toàn bộ ma lực, kết thúc trong ngọn lửa hủy diệt)"
        );
    }

    // ==========================================
    // THỰC THI KỸ NĂNG
    // ==========================================
    @Override
    public boolean execute(Player player, RPGPlayer rpgPlayer, int level) {
        UUID ownerId = player.getUniqueId();
        DragonSession active = ACTIVE_SESSIONS.get(ownerId);
        if (active != null && !active.ended) {
            if (ALLOW_EARLY_DETONATE && active.state != DragonState.DIVE_WARNING) {
                active.enterDiveWarning();
            } else {
                int secLeft = Math.max(0, (active.maxTicks - active.elapsedTicks) / 20);
                player.sendMessage("§6§l[Thượng Cổ Long Vương] §fKhông thể thu hồi cho tới khi Thiên Giáng kết thúc! §7(Còn §e" + secLeft + "s§7)");
            }
            return false;
        }

        if (!(rpgPlayer.getCurrentClass() instanceof SummonerClass sClass)) return false;

        String cdKey = "CD_" + getId();
        long cdLeftMs = readLongMeta(player, cdKey) - System.currentTimeMillis();
        if (cdLeftMs > 0) {
            player.sendMessage("§cKỹ năng đang hồi chiêu (" + String.format("%.1f", cdLeftMs / 1000.0) + "s)");
            return false;
        }
        player.removeMetadata(cdKey, plugin);

        double maxManaAtCast = rpgPlayer.getTotalMaxResource();
        double totalAvailable = Math.min(maxManaAtCast, rpgPlayer.getCurrentResource() + sClass.previewRecalledPetMana(ownerId));
        if (totalAvailable < BASE_MANA_REQUIRED) {
            player.sendMessage("§c§l[!] §fCần tối thiểu §b" + (int) BASE_MANA_REQUIRED
                    + " Mana §f(Hiện có + thú thu hồi: §e" + (int) totalAvailable + "§f)!");
            return false;
        }

        sClass.recallAllPetsForDragon(player);

        double excessMana = Math.max(0.0, totalAvailable - BASE_MANA_REQUIRED);
        boolean openSky = hasOpenSky(player.getLocation());
        int durationSec = getBaseDurationSeconds(level);
        int miniCount = 1;

        if (openSky) {
            int bonusSec = ((int) Math.floor(excessMana / OUTDOOR_BONUS_MANA_STEP)) * OUTDOOR_BONUS_SECONDS_PER_STEP;
            durationSec += Math.min(MAX_OUTDOOR_BONUS_SECONDS, bonusSec);
        } else {
            miniCount = Math.min(MAX_MINI_DRAGONS, getBaseMiniCount(level) + (int) Math.floor(excessMana / INDOOR_BONUS_MANA_STEP));
        }

        player.setMetadata(cdKey, new FixedMetadataValue(plugin, System.currentTimeMillis() + (durationSec + 15L) * 1000L));

        DragonElement startElement = profile.pickStartingElement(player);
        DragonSession session = new DragonSession(
                player, rpgPlayer, level, openSky, durationSec, miniCount,
                maxManaAtCast, totalAvailable, excessMana, startElement
        );
        ACTIVE_SESSIONS.put(ownerId, session);
        if (!session.start(sClass)) {
            ACTIVE_SESSIONS.remove(ownerId);
            player.removeMetadata(cdKey, plugin);
            return false;
        }
        return true;
    }

    // ==========================================
    // PUBLIC HOOKS CHO SummonerClass
    // ==========================================
    public static boolean isDragonActive(Player player) {
        DragonSession s = (player != null) ? ACTIVE_SESSIONS.get(player.getUniqueId()) : null;
        return s != null && !s.ended;
    }

    public static boolean isMountedOnDragon(Player player) {
        DragonSession s = (player != null) ? ACTIVE_SESSIONS.get(player.getUniqueId()) : null;
        return s != null && !s.ended && s.state == DragonState.MOUNTED;
    }

    public static boolean isDragonLockEntity(UUID petId) {
        return petId != null && LOCK_ID_TO_SESSION.containsKey(petId);
    }

    public static boolean handleShiftRightClick(Player player) {
        DragonSession s = (player != null) ? ACTIVE_SESSIONS.get(player.getUniqueId()) : null;
        if (s == null || s.ended) return false;
        s.toggleRecallHold();
        return true;
    }

    public static boolean tryMountNearbyDragon(Player player) {
        DragonSession s = (player != null) ? ACTIVE_SESSIONS.get(player.getUniqueId()) : null;
        if (s == null || s.ended) return false;
        if (s.state == DragonState.MOUNTED) return true;
        if (!s.indoorMode && s.state == DragonState.LANDED_HOLD && s.mainDragon != null && s.mainDragon.isValid()
                && player.getLocation().distance(s.mainDragon.getLocation()) <= MOUNT_RANGE) {
            s.mountOwner();
            return true;
        }
        return false;
    }

    public static void handleExternalUnregister(UUID lockPetId, SummonerClass sClass, RPGPlayer owner) {
        DragonSession s = LOCK_ID_TO_SESSION.get(lockPetId);
        if (s != null && !s.ended) {
            s.cleanup(false, false);
        }
        if (sClass != null) {
            sClass.unregisterDragonLock(lockPetId, owner, 0.0);
        }
    }

    public static void forceCleanupForOwner(UUID ownerId, boolean startRealCooldown) {
        DragonSession s = ACTIVE_SESSIONS.get(ownerId);
        if (s != null && !s.ended) s.cleanup(startRealCooldown, true);
    }

    public static void cleanupAll() {
        for (DragonSession s : new ArrayList<>(ACTIVE_SESSIONS.values())) {
            s.cleanup(false, true);
        }
        ACTIVE_SESSIONS.clear();
        LOCK_ID_TO_SESSION.clear();
    }

    // ==========================================
    // HELPER CHUNG
    // ==========================================
    private long readLongMeta(Entity e, String key) {
        if (!e.hasMetadata(key)) return 0L;
        List<MetadataValue> list = e.getMetadata(key);
        return list.isEmpty() ? 0L : list.get(0).asLong();
    }

    private boolean hasOpenSky(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        int[][] offsets = {{0, 0}, {5, 0}, {-5, 0}, {0, 5}, {0, -5}};
        int blocked = 0;
        for (int[] off : offsets) {
            int bx = loc.getBlockX() + off[0];
            int bz = loc.getBlockZ() + off[1];
            for (int dy = 2; dy <= SKY_CHECK_HEIGHT; dy++) {
                Material type = world.getBlockAt(bx, loc.getBlockY() + dy, bz).getType();
                if (type.isSolid() && !Tag.LEAVES.isTagged(type)) {
                    blocked++;
                    break;
                }
            }
        }
        return blocked <= 1;
    }

    private double findGroundY(World world, double x, double startY, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int top = Math.min(world.getMaxHeight() - 1, (int) Math.floor(startY) + 4);
        int bottom = Math.max(world.getMinHeight(), (int) Math.floor(startY) - 28);
        for (int y = top; y >= bottom; y--) {
            if (world.getBlockAt(bx, y, bz).getType().isSolid()) return y + 1.0;
        }
        return startY - 6.0;
    }

    private double findCeilingY(World world, double x, double groundY, double z, double maxSearch) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int start = (int) Math.floor(groundY) + 2;
        int end = Math.min(world.getMaxHeight() - 1, (int) Math.floor(groundY + maxSearch));
        for (int y = start; y <= end; y++) {
            if (world.getBlockAt(bx, y, bz).getType().isSolid()) return y;
        }
        return groundY + maxSearch;
    }

    private void applyDragonRotation(Location loc, Vector direction) {
        if (direction.lengthSquared() < 1e-6) return;
        Vector dir = direction.clone().normalize();
        float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
        float pitch = (float) Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, -dir.getY()))));
        loc.setYaw(yaw + 180f);
        loc.setPitch(-pitch);
    }

    private void dealElementalAoE(Player owner, RPGPlayer rpgOwner, int level, Location center, double radius,
                                  double baseMult, DragonElement element, boolean fromDive,
                                  Map<UUID, Integer> multiHitCounter) {
        World world = center.getWorld();
        if (world == null || !owner.isOnline()) return;

        double summonBonusMult = 1.0 + (rpgOwner.getTotalStatsMap().getOrDefault("Sát thương Triệu hồi", 0.0) / 100.0);
        double extraMagicPen = profile.getExtraMagicPen(element);
        String markKey = "Summoner_Mark_" + owner.getUniqueId();
        boolean hitAny = false;

        for (Entity e : world.getNearbyEntities(center, radius, radius * 0.85, radius)) {
            if (!(e instanceof LivingEntity target) || target.isDead() || !target.isValid()) continue;
            if (!CombatManager.canTarget(owner, target)) continue;

            double adjustedMult = baseMult * summonBonusMult;
            long markExpire = readLongMeta(target, markKey);
            if (markExpire > System.currentTimeMillis()) {
                adjustedMult *= 1.30;
            } else if (markExpire > 0L) {
                target.removeMetadata(markKey, plugin);
            }

            if (multiHitCounter != null) {
                int hits = multiHitCounter.merge(target.getUniqueId(), 1, Integer::sum);
                if (hits > 3) continue;
                if (hits >= 2) adjustedMult *= 0.45;
            }

            // Kiểm tra thứ tự tham số 9-arg của CombatManager.calculateDamage nếu slot #6 không phải extraMagicPen
            double dmg = CombatManager.calculateDamage(owner, rpgOwner, target, adjustedMult, 0.0, extraMagicPen, 0.0, true, false);
            boolean hadGhostLock = owner.hasMetadata("Ghost_L_Blocker");
            if (!hadGhostLock) owner.setMetadata("Ghost_L_Blocker", new FixedMetadataValue(plugin, true));
            try {
                CombatManager.applySkillDamage(owner, target, dmg);
            } finally {
                if (!hadGhostLock) owner.removeMetadata("Ghost_L_Blocker", plugin);
            }

            hitAny = true;
            if (!target.isValid() || target.isDead()) continue;
            if (fromDive) {
                StatusEffectManager.applySlow(target, 40, 1.0, 5); // 2s khống chế cứng
            }
            profile.applyElementOnTarget(owner, target, center, element, fromDive);
        }

        if (hitAny || fromDive) {
            profile.triggerOwnerElementEffect(owner, rpgOwner, level, element, fromDive);
        }
    }

    // ==========================================
    // LISTENER BẢO VỆ & TƯƠNG TÁC
    // ==========================================
    private boolean isOurDragonPart(Entity entity) {
        return entity.hasMetadata(META_DRAGON_ULT)
                || (entity instanceof ComplexEntityPart part && part.getParent().hasMetadata(META_DRAGON_ULT));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDragonExplode(EntityExplodeEvent event) {
        if (!isOurDragonPart(event.getEntity())) return;
        event.blockList().clear();
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDragonChangeBlock(EntityChangeBlockEvent event) {
        if (isOurDragonPart(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDragonVanillaDamage(EntityDamageByEntityEvent event) {
        if (isOurDragonPart(event.getDamager()) || isOurDragonPart(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL || !(event.getEntity() instanceof Player player)) return;
        if (isMountedOnDragon(player)) {
            event.setCancelled(true);
            return;
        }
        long expire = readLongMeta(player, META_DRAGON_FALL_IMMUNE);
        if (expire > System.currentTimeMillis()) {
            event.setCancelled(true);
        } else if (expire > 0L) {
            player.removeMetadata(META_DRAGON_FALL_IMMUNE, plugin);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractDragon(PlayerInteractAtEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isOurDragonPart(event.getRightClicked())) return;
        Player player = event.getPlayer();
        DragonSession s = ACTIVE_SESSIONS.get(player.getUniqueId());
        if (s == null || s.ended || s.indoorMode || s.state == DragonState.DIVE_WARNING) return;

        Entity root = (event.getRightClicked() instanceof ComplexEntityPart part) ? part.getParent() : event.getRightClicked();
        if (s.mainDragon == null || !s.mainDragon.equals(root)) return;

        event.setCancelled(true);
        if (s.state == DragonState.LANDED_HOLD) {
            s.mountOwner();
        } else if (s.state == DragonState.COMBAT_AIR) {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    TextComponent.fromLegacyText("§6[Long Vương] §7Bấm §eShift + Chuột phải §7để gọi hạ xuống rồi cưỡi!"));
        }
    }

    @EventHandler
    public void onMountedInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isMountedOnDragon(event.getPlayer())) return;
        if (event.getAction() == Action.PHYSICAL) return;
        event.setCancelled(true);
        event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR,
                TextComponent.fromLegacyText("§6[Long Vương] §7Đang cưỡi — chỉ di chuyển, bấm §eShift §7để xuống!"));
    }

    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        DragonSession s = ACTIVE_SESSIONS.get(player.getUniqueId());
        if (s != null && s.seat != null && s.seat.equals(event.getDismounted())) s.onOwnerDismounted();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        forceCleanupForOwner(event.getPlayer().getUniqueId(), false);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        forceCleanupForOwner(event.getEntity().getUniqueId(), false);
    }

    // ==========================================
    // PHIÊN ĐIỀU KHIỂN LỤC NGUYÊN LONG ĐẾ
    // ==========================================
    private class DragonSession {
        final Player owner;
        final RPGPlayer rpgOwner;
        final int level;
        final boolean indoorMode;
        final int maxTicks;
        final int miniCount;
        final double indoorSwarmMult;
        final double lockManaAmount;
        final double totalAvailableAtCast;
        final double excessManaAtCast;

        final int baCdTicks;
        final double baImpactMult;
        final double baPoolTickMult;
        final double bombMult;
        final double diveMult;

        DragonElement currentElement;
        UUID lockEntityId;
        EnderDragon mainDragon;
        ArmorStand seat;
        final List<Entity> miniDragons = new ArrayList<>();
        final List<BukkitTask> subTasks = new ArrayList<>();
        BukkitTask controllerTask;

        DragonState state = DragonState.COMBAT_AIR;
        int elapsedTicks = 0;
        int baTimer = 0;
        long lastSubSkillAt = 0L;

        boolean bombing = false;
        boolean bombApproach = false;
        int bombApproachTicks = 0;
        int bombTicks = 0;
        Vector bombDir = new Vector(0, 0, 1);
        Location bombEntryLoc;
        Location bombTargetCenter;
        Map<UUID, Integer> currentBombHits;

        int diveTicks = 0;
        Location diveTarget;
        Location diveStart;
        final Map<Entity, Location> miniDiveStarts = new HashMap<>();

        boolean ended = false;
        double orbitAngle = 0.0;

        DragonSession(Player owner, RPGPlayer rpgOwner, int level, boolean openSky, int durationSec,
                      int miniCount, double lockManaAmount, double totalAvailableAtCast,
                      double excessManaAtCast, DragonElement startElement) {
            this.owner = owner;
            this.rpgOwner = rpgOwner;
            this.level = level;
            this.indoorMode = !openSky;
            this.maxTicks = durationSec * 20;
            this.miniCount = miniCount;
            this.lockManaAmount = lockManaAmount;
            this.totalAvailableAtCast = totalAvailableAtCast;
            this.excessManaAtCast = excessManaAtCast;
            this.currentElement = startElement;

            int extraMini = Math.max(0, miniCount - getBaseMiniCount(level));
            this.indoorSwarmMult = 1.0 + Math.min(0.60, extraMini * 0.12);

            this.baCdTicks = profile.getBaCooldownTicks(level);
            this.baImpactMult = profile.getBaImpactMult(level);
            this.baPoolTickMult = profile.getBaPoolTickMult(level);
            this.bombMult = profile.getBombMult(level);
            this.diveMult = profile.getDiveMult(level);
        }

        boolean start(SummonerClass sClass) {
            World world = owner.getWorld();
            Location baseLoc = owner.getLocation();

            if (!indoorMode) {
                Location spawnLoc = baseLoc.clone().add(0, CRUISE_HEIGHT, 0);
                applyDragonRotation(spawnLoc, baseLoc.getDirection());

                mainDragon = world.spawn(spawnLoc, EnderDragon.class, d -> {
                    d.setPhase(EnderDragon.Phase.HOVER);
                    d.setSilent(true);
                    d.setInvulnerable(true);
                    d.setPersistent(false);
                    d.setMetadata(META_DRAGON_ULT, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
                });
                if (mainDragon == null) return false;

                // setMarker(false) + setGravity(false) để di chuyển mượt bằng setVelocity (không cần TeleportFlag)
                seat = world.spawn(spawnLoc.clone().add(0, 2.0, 0), ArmorStand.class, as -> {
                    as.setInvisible(true);
                    as.setMarker(false);
                    as.setGravity(false);
                    as.setInvulnerable(true);
                    as.setSilent(true);
                    as.setCollidable(false);
                    as.setSmall(true);
                    as.setPersistent(false);
                    as.setMetadata(META_DRAGON_ULT, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
                });

                lockEntityId = mainDragon.getUniqueId();
                updateDragonName();
                world.playSound(spawnLoc, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.8f, 0.85f);
                profile.spawnElementParticle(world, spawnLoc, currentElement, 65, 2.5, 1.5, 2.5, 0.25);
                owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §eThượng Cổ Long Vương §fđã giáng lâm! §8| §fHệ: " + currentElement.getBadge()
                        + " §7(" + (maxTicks / 20) + "s • Khóa §b" + (int) lockManaAmount + " Mana§7)");
            } else {
                for (int i = 0; i < miniCount; i++) {
                    double angle = (2.0 * Math.PI * i) / miniCount;
                    Entity mini = spawnMiniDragon(world, baseLoc.clone().add(Math.cos(angle) * 2.5, 2.8, Math.sin(angle) * 2.5));
                    if (mini != null) miniDragons.add(mini);
                }
                if (miniDragons.isEmpty()) return false;

                lockEntityId = miniDragons.get(0).getUniqueId();
                world.playSound(baseLoc, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.2f, 1.5f);
                owner.sendMessage("§6§l[TUYỆT KỸ TỐI THƯỢNG] §e" + miniDragons.size() + " Ấu Long Lục Nguyên §fđã xuất trận! §8| §fHệ: " + currentElement.getBadge()
                        + " §7(" + (maxTicks / 20) + "s • Khóa §b" + (int) lockManaAmount + " Mana§7)");
            }

            LOCK_ID_TO_SESSION.put(lockEntityId, this);
            sClass.registerPet(lockEntityId, lockManaAmount, rpgOwner, "Thượng Cổ Long Vương");
            rpgOwner.updateMoveSpeed();

            controllerTask = new BukkitRunnable() {
                @Override public void run() { tick(); }
            }.runTaskTimer(plugin, 1L, 1L);
            return true;
        }

        private Entity spawnMiniDragon(World world, Location loc) {
            if (MINI_USE_REAL_DRAGON) {
                return world.spawn(loc, EnderDragon.class, d -> {
                    d.setPhase(EnderDragon.Phase.HOVER);
                    d.setSilent(true);
                    d.setInvulnerable(true);
                    d.setPersistent(false);
                    AttributeInstance scaleAttr = d.getAttribute(Attribute.SCALE);
                    if (scaleAttr != null) scaleAttr.setBaseValue(0.22);
                    d.setMetadata(META_DRAGON_ULT, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
                });
            }
            return world.spawn(loc, ItemDisplay.class, id -> {
                id.setItemStack(new ItemStack(Material.DRAGON_HEAD));
                id.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1f, 1f, 1f), new AxisAngle4f()));
                id.setPersistent(false);
                id.setMetadata(META_DRAGON_ULT, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
            });
        }

        private void cycleElement() {
            currentElement = currentElement.next();
            updateDragonName();
            owner.getWorld().playSound(owner.getLocation(), currentElement.sound, 0.7f, 1.3f);
            owner.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    TextComponent.fromLegacyText("§d[Long Vương] §7Chuyển nguyên tố: " + currentElement.getBadge()));
        }

        private void toggleRecallHold() {
            if (state == DragonState.DIVE_WARNING) {
                owner.sendMessage("§4§l[Thượng Cổ Long Vương] §cĐang tụ lực Thiên Giáng, không thể thu hồi!");
                return;
            }
            if (state == DragonState.MOUNTED) {
                owner.sendMessage("§6§l[Long Vương] §7Hãy bấm §eShift §7rời lưng rồng trước!");
                return;
            }
            if (state == DragonState.COMBAT_AIR) {
                state = DragonState.LANDED_HOLD;
                cancelCurrentAttacks();
                // COMBAT_AIR -> LANDED_HOLD
                owner.sendMessage(indoorMode
                        ? "§6§l[Tiểu Long Vương] §fĐã ngừng công kích và tụ về bên chủ. §7(Shift + Chuột phải để tái chiến)"
                        : "§6§l[Long Vương] §fĐã hạ cánh gần bạn! §7(Chuột phải để cưỡi | Shift + Chuột phải để bay lên)");
                owner.playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.2f);
            } else {
                state = DragonState.COMBAT_AIR;
                baTimer = baCdTicks / 2;
                owner.sendMessage("§6§l[Long Vương] §fĐã trở lại trạng thái chiến đấu!");
                owner.playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.3f);
            }
            updateDragonName();
        }

        private void cancelCurrentAttacks() {
            bombing = false;
            bombApproach = false;
            currentBombHits = null;
            baTimer = 0;
        }

        private void mountOwner() {
            if (indoorMode || state != DragonState.LANDED_HOLD || seat == null || !seat.isValid()) return;
            cancelCurrentAttacks();
            seat.setVelocity(new Vector());
            seat.addPassenger(owner);
            state = DragonState.MOUNTED;
            updateDragonName();
            owner.getWorld().playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.0f);
            owner.sendMessage("§6§l[Long Vương] §fĐang cưỡi — không thể tấn công§f, bấm §eShift §fđể xuống!");
        }

        private void onOwnerDismounted() {
            if (ended) return;
            if (seat != null && seat.isValid()) seat.setVelocity(new Vector());
            grantFallProtection(80, 5_000L);
            if (state == DragonState.MOUNTED) {
                state = DragonState.COMBAT_AIR;
                baTimer = baCdTicks / 2;
                updateDragonName();
                owner.sendMessage("§6§l[Long Vương] §7Đã rời lưng rồng — Long Vương tiếp tục chiến đấu!");
            }
        }

        private void grantFallProtection(int slowFallTicks, long immuneMs) {
            if (!owner.isOnline() || owner.isDead()) return;
            owner.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, slowFallTicks, 0, false, false, true));
            owner.setMetadata(META_DRAGON_FALL_IMMUNE, new FixedMetadataValue(plugin, System.currentTimeMillis() + immuneMs));
        }

        private void updateDragonName() {
            if (indoorMode || mainDragon == null || !mainDragon.isValid()) return;
            int secLeft = Math.max(0, (maxTicks - elapsedTicks) / 20);
            String tag = switch (state) {
                case COMBAT_AIR -> "§e(" + secLeft + "s)";
                case LANDED_HOLD -> "§a[Chuột phải cưỡi] §e(" + secLeft + "s)";
                case MOUNTED -> "§b[Đang cưỡi] §e(" + secLeft + "s)";
                case DIVE_WARNING -> "§c[TỰ BẠO!]";
            };
            mainDragon.setCustomName("§6§lThượng Cổ Long Vương " + currentElement.getBadge() + " §7[Lv " + level + "] " + tag);
            mainDragon.setCustomNameVisible(true);
        }

        private void tick() {
            if (ended || !owner.isOnline() || owner.isDead()) {
                cleanup(false, true);
                return;
            }
            boolean worldMismatch = indoorMode
                    ? (miniDragons.isEmpty() || !miniDragons.get(0).isValid() || !miniDragons.get(0).getWorld().equals(owner.getWorld()))
                    : (mainDragon == null || !mainDragon.isValid() || !mainDragon.getWorld().equals(owner.getWorld()));
            if (worldMismatch) {
                cleanup(true, true);
                return;
            }

            if (elapsedTicks % 20 == 0) {
                subTasks.removeIf(BukkitTask::isCancelled);
                updateDragonName();
            }

            elapsedTicks++;
            if (state == DragonState.COMBAT_AIR && elapsedTicks % ELEMENT_ROTATE_TICKS == 0) {
                cycleElement();
            }

            if (state != DragonState.DIVE_WARNING && (maxTicks - elapsedTicks) <= DIVE_WARNING_TICKS) {
                enterDiveWarning();
            }

            if (state == DragonState.DIVE_WARNING) {
                tickDiveWarning();
                return;
            }

            if (state == DragonState.COMBAT_AIR) baTimer++;
            if (indoorMode) tickIndoorSwarm();
            else tickMainDragon();
        }

        private void tickMainDragon() {
            World world = mainDragon.getWorld();
            Location curr = mainDragon.getLocation();

            if (state == DragonState.MOUNTED) {
                if (seat == null || !seat.isValid()) return;
                Location seatLoc = seat.getLocation();
                Vector look = owner.getLocation().getDirection();
                Vector horiz = look.clone().setY(0);
                if (horiz.lengthSquared() < 1e-4) horiz = new Vector(0, 0, 1);
                horiz.normalize().multiply(0.80);

                double groundY = findGroundY(world, seatLoc.getX() + horiz.getX(), seatLoc.getY(), seatLoc.getZ() + horiz.getZ());
                double vy = look.getY() * 0.50;
                if (seatLoc.getY() < groundY + 2.5 && vy < 0) vy = 0.25;
                if (seatLoc.getY() > groundY + 18.0 && vy > 0) vy = -0.15;

                // Chống bay xuyên trần hang / mái nhà
                if (world.getBlockAt(seatLoc.clone().add(horiz.getX(), 2.6, horiz.getZ())).getType().isSolid()) {
                    seat.setVelocity(new Vector());
                    if (!seat.getPassengers().isEmpty()) {
                        grantFallProtection(80, 5_000L);
                        seat.eject();
                    }
                    state = DragonState.COMBAT_AIR;
                    owner.sendMessage("§c§l[!] §fVa phải trần — đã tự động rời khỏi lưng Long Vương!");
                    return;
                }

                // Di chuyển seat bằng velocity thay cho TeleportFlag.EntityState (deprecated từ 1.21.10)
                seat.setVelocity(new Vector(horiz.getX(), vy, horiz.getZ()));
                seat.setRotation(owner.getLocation().getYaw(), owner.getLocation().getPitch());

                Location dragonLoc = seat.getLocation().clone().add(0, -2.0, 0);
                applyDragonRotation(dragonLoc, look);
                mainDragon.teleport(dragonLoc);
                return;
            }

            if (state == DragonState.LANDED_HOLD) {
                Vector back = owner.getLocation().getDirection().setY(0);
                if (back.lengthSquared() < 1e-4) back = new Vector(0, 0, 1);
                Location desired = owner.getLocation().clone().add(back.normalize().multiply(-3.5));
                desired.setY(findGroundY(world, desired.getX(), owner.getLocation().getY() + 2, desired.getZ()) + 1.8);

                Vector delta = desired.toVector().subtract(curr.toVector());
                Vector moveDir = (delta.lengthSquared() > 0.04) ? delta.clone().normalize() : owner.getLocation().getDirection();
                Location next = curr.clone().add(moveDir.multiply(Math.min(delta.length(), 0.95)));
                applyDragonRotation(next, owner.getLocation().toVector().subtract(next.toVector()));
                mainDragon.teleport(next);
                syncUnriddenSeat(next);
                return;
            }

            if (bombing) {
                tickOutdoorBombing(world, curr);
                return;
            }

            LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);
            if (smartTarget != null && smartTarget.getWorld().equals(world)
                    && smartTarget.getLocation().distance(owner.getLocation()) <= 32.0
                    && System.currentTimeMillis() - lastSubSkillAt >= SUB_SKILL_CD_MS) {
                startBombingRun(smartTarget);
                return;
            }

            Location anchor = (smartTarget != null && smartTarget.getWorld().equals(world))
                    ? smartTarget.getLocation() : owner.getLocation();

            orbitAngle += 0.048;
            double groundY = findGroundY(world, anchor.getX(), anchor.getY() + 2, anchor.getZ());
            Location desired = new Location(world,
                    anchor.getX() + Math.cos(orbitAngle) * 8.0,
                    Math.max(anchor.getY() + CRUISE_HEIGHT, groundY + CRUISE_HEIGHT),
                    anchor.getZ() + Math.sin(orbitAngle) * 8.0);

            Vector delta = desired.toVector().subtract(curr.toVector());
            Vector moveDir = (delta.lengthSquared() > 0.01) ? delta.clone().normalize() : new Vector(-Math.sin(orbitAngle), 0, Math.cos(orbitAngle));
            Location next = curr.clone().add(moveDir.multiply(Math.min(delta.length(), 0.75)));
            applyDragonRotation(next, moveDir);
            mainDragon.teleport(next);
            syncUnriddenSeat(next);

            if (elapsedTicks % 3 == 0) {
                profile.spawnElementParticle(world, next.clone().add(0, -0.5, 0), currentElement, 3, 1.1, 0.4, 1.1, 0.02);
            }

            if (baTimer >= baCdTicks && smartTarget != null && smartTarget.isValid() && CombatManager.canTarget(owner, smartTarget)) {
                baTimer = (currentElement == DragonElement.WIND) ? 8 : 0; // Hệ Gió bắn nhịp kế nhanh hơn
                fireBreathProjectile(curr.clone().add(0, -1.2, 0), smartTarget.getLocation().add(0, 0.8, 0),
                        baImpactMult, baPoolTickMult, currentElement);
            }
        }

        private void startBombingRun(LivingEntity target) {
            World world = owner.getWorld();
            lastSubSkillAt = System.currentTimeMillis();
            cycleElement();
            bombing = true;
            bombApproach = true;
            bombApproachTicks = 0;
            bombTicks = 0;
            currentBombHits = new HashMap<>();

            bombTargetCenter = target.getLocation().clone();
            Vector dir = bombTargetCenter.toVector().subtract(owner.getLocation().toVector()).setY(0);
            if (dir.lengthSquared() < 1e-4) dir = owner.getLocation().getDirection().setY(0);
            if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
            bombDir = dir.normalize();

            double baseY = findGroundY(world, bombTargetCenter.getX(), bombTargetCenter.getY() + 2, bombTargetCenter.getZ());
            bombEntryLoc = bombTargetCenter.clone().subtract(bombDir.clone().multiply(10.5));
            bombEntryLoc.setY(indoorMode
                    ? Math.min(baseY + 3.2, findCeilingY(world, bombEntryLoc.getX(), baseY, bombEntryLoc.getZ(), 6.0) - 0.8)
                    : Math.max(bombTargetCenter.getY() + 9.0, baseY + 9.0));
            world.playSound(bombTargetCenter, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.4f, 0.7f);
        }

        private void tickOutdoorBombing(World world, Location curr) {
            final DragonElement elem = currentElement;
            if (bombApproach) {
                bombApproachTicks++;
                Vector delta = bombEntryLoc.toVector().subtract(curr.toVector());
                if (delta.length() <= 2.2 || bombApproachTicks >= 16) {
                    bombApproach = false;
                } else {
                    Vector step = delta.normalize().multiply(Math.min(delta.length(), 2.0));
                    Location next = curr.clone().add(step);
                    applyDragonRotation(next, step);
                    mainDragon.teleport(next);
                    syncUnriddenSeat(next);
                    profile.spawnElementParticle(world, next, elem, 5, 0.8, 0.4, 0.8, 0.08);
                    return;
                }
            }

            Location next = curr.clone().add(bombDir);
            next.setY(Math.max(findGroundY(world, next.getX(), curr.getY(), next.getZ()) + 7.0, curr.getY()));
            applyDragonRotation(next, bombDir);
            mainDragon.teleport(next);
            syncUnriddenSeat(next);
            profile.spawnElementParticle(world, curr, elem, 5, 0.7, 0.3, 0.7, 0.02);

            if (bombTicks % 3 == 0 && bombTicks <= 18) {
                launchBomb(curr.clone().add(0, -1.5, 0), bombMult, currentBombHits, elem, false);
            }
            if (++bombTicks > 21) bombing = false;
        }

        private void tickIndoorSwarm() {
            World world = owner.getWorld();
            int count = miniDragons.size();
            if (count == 0) return;

            LivingEntity smartTarget = (state == DragonState.COMBAT_AIR) ? SummonPetManager.getSmartTarget(owner) : null;
            if (state == DragonState.COMBAT_AIR && !bombing && smartTarget != null
                    && smartTarget.getWorld().equals(world)
                    && smartTarget.getLocation().distance(owner.getLocation()) <= 28.0
                    && System.currentTimeMillis() - lastSubSkillAt >= SUB_SKILL_CD_MS) {
                startBombingRun(smartTarget);
            }

            final DragonElement elem = currentElement;
            if (bombing && state == DragonState.COMBAT_AIR) {
                double sweepT = bombTicks / 18.0;
                Location center = bombTargetCenter.clone().add(bombDir.clone().multiply((sweepT - 0.5) * 14.0));
                double gY = findGroundY(world, center.getX(), bombTargetCenter.getY() + 2, center.getZ());
                center.setY(Math.min(gY + 3.2, findCeilingY(world, center.getX(), gY, center.getZ(), 6.0) - 0.8));

                Vector right = bombDir.clone().crossProduct(new Vector(0, 1, 0)).normalize();
                for (int i = 0; i < count; i++) {
                    Entity mini = miniDragons.get(i);
                    if (!mini.isValid()) continue;
                    Location mLoc = center.clone().add(right.clone().multiply((i - (count - 1) / 2.0) * 0.8));
                    if (MINI_USE_REAL_DRAGON) applyDragonRotation(mLoc, bombDir);
                    else mLoc.setDirection(bombDir);
                    mini.teleport(mLoc);
                }
                if (bombTicks % 3 == 0 && bombTicks <= 18) {
                    Entity dropper = miniDragons.get((bombTicks / 3) % count);
                    if (dropper.isValid()) {
                        launchBomb(dropper.getLocation().add(0, -0.3, 0), bombMult * indoorSwarmMult, currentBombHits, elem, true);
                    }
                }
                if (++bombTicks > 20) bombing = false;
                return;
            }

            orbitAngle += (state == DragonState.LANDED_HOLD) ? 0.06 : 0.10;
            double orbitR = (state == DragonState.LANDED_HOLD) ? 1.45 : 2.6;
            double heightBase = (state == DragonState.LANDED_HOLD) ? 2.1 : 2.75;

            for (int i = 0; i < count; i++) {
                Entity mini = miniDragons.get(i);
                if (!mini.isValid()) continue;
                double angle = orbitAngle + (2.0 * Math.PI * i) / count;
                Location targetLoc = owner.getLocation().clone().add(
                        Math.cos(angle) * orbitR,
                        heightBase + Math.sin(elapsedTicks * 0.15 + i) * 0.25,
                        Math.sin(angle) * orbitR);
                Vector dir = (smartTarget != null && smartTarget.getWorld().equals(world))
                        ? smartTarget.getLocation().add(0, 1.0, 0).toVector().subtract(targetLoc.toVector())
                        : new Vector(-Math.sin(angle), 0, Math.cos(angle));
                if (MINI_USE_REAL_DRAGON) applyDragonRotation(targetLoc, dir);
                else if (dir.lengthSquared() > 1e-4) targetLoc.setDirection(dir);
                mini.teleport(targetLoc);
                if (elapsedTicks % 6 == i % 6) {
                    profile.spawnElementParticle(world, targetLoc, elem, 1, 0.15, 0.15, 0.15, 0.01);
                }
            }

            if (state == DragonState.COMBAT_AIR && baTimer >= baCdTicks
                    && smartTarget != null && smartTarget.isValid() && CombatManager.canTarget(owner, smartTarget)) {
                baTimer = (elem == DragonElement.WIND) ? 8 : 0;
                double perMiniImpact = (baImpactMult * indoorSwarmMult) / count;
                double perMiniPool = (baPoolTickMult * indoorSwarmMult) / count;
                for (Entity mini : miniDragons) {
                    if (mini.isValid()) {
                        fireBreathProjectile(mini.getLocation(), smartTarget.getLocation().add(0, 0.7, 0),
                                perMiniImpact, perMiniPool, elem);
                    }
                }
            }
        }

        private void enterDiveWarning() {
            if (state == DragonState.DIVE_WARNING || ended) return;
            boolean wasMounted = (state == DragonState.MOUNTED);
            state = DragonState.DIVE_WARNING;
            cancelCurrentAttacks();
            diveTicks = 0;

            if (wasMounted && seat != null && !seat.getPassengers().isEmpty()) {
                seat.setVelocity(new Vector());
                grantFallProtection(100, 6_000L);
                seat.eject();
            }

            World world = owner.getWorld();
            LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);
            Location target;
            if (smartTarget != null && smartTarget.getWorld().equals(world)) {
                target = smartTarget.getLocation().clone();
            } else {
                RayTraceResult rt = world.rayTraceBlocks(owner.getEyeLocation(), owner.getEyeLocation().getDirection(), 32.0, FluidCollisionMode.NEVER, true);
                target = (rt != null) ? rt.getHitPosition().toLocation(world) : owner.getLocation().clone();
            }
            target.setY(findGroundY(world, target.getX(), target.getY() + 2, target.getZ()));
            this.diveTarget = target;

            if (!indoorMode && mainDragon != null && mainDragon.isValid()) {
                diveStart = mainDragon.getLocation().clone();
            } else {
                for (Entity mini : miniDragons) {
                    if (mini.isValid()) miniDiveStarts.put(mini, mini.getLocation().clone());
                }
            }

            updateDragonName();
            world.playSound(target, Sound.ENTITY_ENDER_DRAGON_GROWL, 3.0f, 0.55f);
            world.playSound(target, Sound.ENTITY_WARDEN_ROAR, 2.0f, 0.8f);
            owner.sendMessage("§4§l[LỤC NGUYÊN THIÊN GIÁNG] §cLong Vương gầm vang tụ lực — §e3 giây §csau sẽ lao xuống tự bạo!");
        }

        private void tickDiveWarning() {
            World world = diveTarget.getWorld();
            if (world == null) {
                cleanup(true, true);
                return;
            }
            diveTicks++;

            if (diveTicks <= DIVE_WARNING_TICKS) {
                double progress = diveTicks / (double) DIVE_WARNING_TICKS;
                if (diveTicks % 2 == 0) {
                    spawnRing(world, diveTarget.clone().add(0, 0.25, 0), 8.0, 28, currentElement);
                    spawnRing(world, diveTarget.clone().add(0, 0.35, 0), Math.max(0.5, 8.0 * (1.0 - progress)), 18, DragonElement.LIGHT);
                }
                if (!indoorMode && mainDragon != null && mainDragon.isValid()) {
                    Location hover = diveTarget.clone().add(0, CRUISE_HEIGHT + 4.5 + Math.sin(diveTicks * 0.6) * 0.4, 0);
                    applyDragonRotation(hover, diveTarget.toVector().subtract(hover.toVector()));
                    mainDragon.teleport(hover);
                    syncUnriddenSeat(hover);
                } else {
                    int idx = 0;
                    double hoverY = Math.min(diveTarget.getY() + 4.5, findCeilingY(world, diveTarget.getX(), diveTarget.getY(), diveTarget.getZ(), 7.0) - 0.8);
                    for (Entity mini : miniDragons) {
                        if (!mini.isValid()) continue;
                        double angle = (diveTicks * 0.22) + (2.0 * Math.PI * idx++) / Math.max(1, miniDragons.size());
                        Location hover = new Location(world, diveTarget.getX() + Math.cos(angle) * 2.2, hoverY, diveTarget.getZ() + Math.sin(angle) * 2.2);
                        if (MINI_USE_REAL_DRAGON) applyDragonRotation(hover, diveTarget.toVector().subtract(hover.toVector()));
                        mini.teleport(hover);
                    }
                }
                if (diveTicks == DIVE_WARNING_TICKS) {
                    if (!indoorMode && mainDragon != null) diveStart = mainDragon.getLocation().clone();
                    for (Entity mini : miniDragons) {
                        if (mini.isValid()) miniDiveStarts.put(mini, mini.getLocation().clone());
                    }
                    world.playSound(diveTarget, Sound.ENTITY_ENDER_DRAGON_SHOOT, 2.5f, 0.5f);
                }
                return;
            }

            int flightTick = diveTicks - DIVE_WARNING_TICKS;
            double ease = Math.min(1.0, flightTick / (double) DIVE_FLIGHT_TICKS);
            ease *= ease;

            if (!indoorMode && mainDragon != null && mainDragon.isValid() && diveStart != null) {
                Location pos = lerpLocation(diveStart, diveTarget, ease);
                applyDragonRotation(pos, diveTarget.toVector().subtract(diveStart.toVector()));
                mainDragon.teleport(pos);
                syncUnriddenSeat(pos);
                profile.spawnElementParticle(world, pos, currentElement, 10, 1.0, 0.8, 1.0, 0.05);
            } else {
                for (Entity mini : miniDragons) {
                    Location st = miniDiveStarts.get(mini);
                    if (mini.isValid() && st != null) {
                        Location pos = lerpLocation(st, diveTarget, ease);
                        if (MINI_USE_REAL_DRAGON) applyDragonRotation(pos, diveTarget.toVector().subtract(st.toVector()));
                        mini.teleport(pos);
                    }
                }
            }

            if (flightTick >= DIVE_FLIGHT_TICKS) {
                world.spawnParticle(Particle.EXPLOSION_EMITTER, diveTarget.clone().add(0, 1.0, 0), 3, 1.5, 0.8, 1.5, 0);
                profile.spawnAllElementsBurst(world, diveTarget, 8.0);
                world.playSound(diveTarget, Sound.ENTITY_GENERIC_EXPLODE, 2.5f, 0.55f);
                world.playSound(diveTarget, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2.0f, 0.7f);

                double finalDiveMult = indoorMode ? (diveMult * indoorSwarmMult) : diveMult;
                dealElementalAoE(owner, rpgOwner, level, diveTarget, 8.0, finalDiveMult, currentElement, true, null);
                cleanup(true, true);
            }
        }

        private void syncUnriddenSeat(Location dragonLoc) {
            if (seat == null || !seat.isValid() || !seat.getPassengers().isEmpty()) return;
            seat.setVelocity(new Vector());
            Location seatLoc = dragonLoc.clone().add(0, 2.0, 0);
            seatLoc.setYaw(owner.getLocation().getYaw());
            seatLoc.setPitch(owner.getLocation().getPitch());
            seat.teleport(seatLoc); // Không có passenger -> không cần TeleportFlag
        }

        private void fireBreathProjectile(Location from, Location to, double impactMult, double poolMult, DragonElement elem) {
            World world = from.getWorld();
            if (world == null) return;
            world.playSound(from, Sound.ENTITY_ENDER_DRAGON_SHOOT, indoorMode ? 0.5f : 1.0f, 1.15f);

            final Location start = from.clone();
            final Location end = to.clone();
            final int totalSteps = Math.max(6, (int) Math.min(20, Math.max(1.0, start.distance(end)) / 1.4));

            BukkitTask task = new BukkitRunnable() {
                int step = 0;
                @Override
                public void run() {
                    if (ended || !owner.isOnline()) {
                        this.cancel();
                        return;
                    }
                    Location pos = lerpLocation(start, end, Math.min(1.0, ++step / (double) totalSteps));
                    profile.spawnElementParticle(world, pos, elem, indoorMode ? 3 : 7, 0.2, 0.2, 0.2, 0.02);
                    if (step >= totalSteps) {
                        this.cancel();
                        world.spawnParticle(Particle.EXPLOSION, end, 1);
                        world.playSound(end, elem.sound, indoorMode ? 0.45f : 0.8f, 1.3f);
                        dealElementalAoE(owner, rpgOwner, level, end, 3.5, impactMult, elem, false, null);
                        if (poolMult > 0) spawnBreathPool(end.clone(), poolMult, elem);
                    }
                }
            }.runTaskTimer(plugin, 0L, 1L);
            subTasks.add(task);
        }

        private void spawnBreathPool(Location center, double tickMult, DragonElement elem) {
            World world = center.getWorld();
            if (world == null) return;
            BukkitTask task = new BukkitRunnable() {
                int ticks = 0;
                @Override
                public void run() {
                    if (!owner.isOnline() || ticks >= 40) {
                        this.cancel();
                        return;
                    }
                    if (ticks % 4 == 0) spawnRing(world, center.clone().add(0, 0.2, 0), 3.0, indoorMode ? 8 : 14, elem);
                    if (ticks % 10 == 0) dealElementalAoE(owner, rpgOwner, level, center, 3.5, tickMult, elem, false, null);
                    ticks += 2;
                }
            }.runTaskTimer(plugin, 10L, 2L);
            subTasks.add(task);
        }

        private void launchBomb(Location from, double mult, Map<UUID, Integer> hitCounter, DragonElement elem, boolean isMini) {
            World world = from.getWorld();
            if (world == null) return;
            final double groundY = findGroundY(world, from.getX(), from.getY(), from.getZ());
            final Location pos = from.clone();

            BukkitTask task = new BukkitRunnable() {
                double vy = -0.35;
                @Override
                public void run() {
                    if (ended && pos.getY() - groundY > 20) {
                        this.cancel();
                        return;
                    }
                    vy -= 0.08;
                    pos.add(0, vy, 0);
                    profile.spawnElementParticle(world, pos, elem, isMini ? 2 : 4, 0.15, 0.15, 0.15, 0.01);
                    if (pos.getY() <= groundY) {
                        this.cancel();
                        pos.setY(groundY + 0.2);
                        world.spawnParticle(isMini ? Particle.EXPLOSION : Particle.EXPLOSION_EMITTER, pos, 1);
                        profile.spawnElementParticle(world, pos, elem, isMini ? 10 : 18, 1.4, 0.4, 1.4, 0.05);
                        world.playSound(pos, Sound.ENTITY_GENERIC_EXPLODE, isMini ? 0.65f : 1.0f, 1.2f);
                        dealElementalAoE(owner, rpgOwner, level, pos, 3.5, mult, elem, false, hitCounter);
                    }
                }
            }.runTaskTimer(plugin, 0L, 1L);
            subTasks.add(task);
        }

        private void spawnRing(World world, Location center, double radius, int points, DragonElement elem) {
            for (int i = 0; i < points; i++) {
                double angle = (2.0 * Math.PI * i) / points;
                Location p = new Location(world, center.getX() + Math.cos(angle) * radius, center.getY(), center.getZ() + Math.sin(angle) * radius);
                profile.spawnElementParticle(world, p, elem, 1, 0, 0, 0, 0);
            }
        }

        private Location lerpLocation(Location a, Location b, double t) {
            return new Location(a.getWorld(),
                    a.getX() + (b.getX() - a.getX()) * t,
                    a.getY() + (b.getY() - a.getY()) * t,
                    a.getZ() + (b.getZ() - a.getZ()) * t);
        }

        void cleanup(boolean startRealCooldown, boolean releaseLockInSummonerClass) {
            if (ended) return;
            ended = true;

            if (controllerTask != null) controllerTask.cancel();
            for (BukkitTask task : subTasks) task.cancel();
            subTasks.clear();

            if (seat != null && seat.isValid()) {
                seat.setVelocity(new Vector());
                if (!seat.getPassengers().isEmpty()) {
                    grantFallProtection(80, 5_000L);
                    seat.eject();
                }
                seat.remove();
            }
            if (mainDragon != null && mainDragon.isValid()) mainDragon.remove();
            for (Entity mini : miniDragons) {
                if (mini.isValid()) mini.remove();
            }
            miniDragons.clear();

            ElementalDragonProfile.clearOwnerShield(owner);
            ElementalDragonProfile.cleanupPlayerCache(owner.getUniqueId());
            ACTIVE_SESSIONS.remove(owner.getUniqueId());
            if (lockEntityId != null) LOCK_ID_TO_SESSION.remove(lockEntityId);

            double refundMana = switch (REFUND_MODE) {
                case ZERO -> 0.0;
                case EXCESS_MANA -> excessManaAtCast;
                case FULL_PRE_CAST -> totalAvailableAtCast;
            };
            if (releaseLockInSummonerClass && lockEntityId != null
                    && rpgOwner.getCurrentClass() instanceof SummonerClass sClass) {
                sClass.unregisterDragonLock(lockEntityId, rpgOwner, refundMana);
            }

            if (owner.isOnline()) {
                rpgOwner.updateMoveSpeed();
                if (startRealCooldown) applyGlobalCooldown(owner, rpgOwner, level);
                else owner.removeMetadata("CD_" + getId(), plugin);
            }
        }
    }
}