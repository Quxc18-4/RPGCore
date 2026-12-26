package vn.minecraft.rPGCore.managers;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.LightSpiritProfile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class StatusEffectManager {

    private static final double EPS = 1e-6;
    private static final String META_ROOTED = "RPGCore_Rooted";
    private static final String META_ROOT_ORIG_KB = "RPGCore_Root_OrigKB";

    private static final class TrueDamageProbe {
        boolean fired = false;
        boolean cancelled = false;
    }

    private static final Map<UUID, TrueDamageProbe> trueDamageProbes = new HashMap<>();
    private static boolean trueDamageListenerRegistered = false;
    private static final Listener TRUE_DAMAGE_LISTENER = new Listener() {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
        public void onTrueDamageProbe(EntityDamageEvent event) {
            TrueDamageProbe probe = trueDamageProbes.get(event.getEntity().getUniqueId());
            if (probe != null) {
                probe.fired = true;
                probe.cancelled = event.isCancelled();
            }
        }
    };

    private static boolean ensureTrueDamageListener(RPGCore core) {
        if (trueDamageListenerRegistered) return true;
        if (core == null || !core.isEnabled()) return false;
        Bukkit.getPluginManager().registerEvents(TRUE_DAMAGE_LISTENER, core);
        trueDamageListenerRegistered = true;
        return true;
    }

    // ==========================================
    // [SIÊU HOOK]: TỰ ĐỘNG TRỪ/CỘNG TỐC CHẠY CHO PLAYER KHI BỊ SLOW/SPEED
    // ==========================================
    static {
        CombatManager.registerStatModifier(new CombatManager.IStatModifier() {
            @Override
            public void applyBonusStats(Player player, Map<String, Double> stats) {
                RPGCore core = RPGCore.getInstance();
                long now = System.currentTimeMillis();

                if (player.hasMetadata("STATUS_SLOW_PERCENT") && player.hasMetadata("STATUS_SLOW_EXPIRE")) {
                    long expire = getLongMeta(player, "STATUS_SLOW_EXPIRE", 0L);
                    if (now <= expire) {
                        double slowPct = getDoubleMeta(player, "STATUS_SLOW_PERCENT", 0.0);
                        // Trừ trực tiếp vào Tốc độ di chuyển (VD: 0.15 = -15%)
                        stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) - (slowPct * 100.0));
                    } else {
                        player.removeMetadata("STATUS_SLOW_PERCENT", core);
                        player.removeMetadata("STATUS_SLOW_EXPIRE", core);
                    }
                }

                if (player.hasMetadata("STATUS_SPEED_PERCENT") && player.hasMetadata("STATUS_SPEED_EXPIRE")) {
                    long expire = getLongMeta(player, "STATUS_SPEED_EXPIRE", 0L);
                    if (now <= expire) {
                        double speedPct = getDoubleMeta(player, "STATUS_SPEED_PERCENT", 0.0);
                        // Cộng trực tiếp vào Tốc độ di chuyển (VD: 0.15 = +15%)
                        stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + (speedPct * 100.0));
                    } else {
                        player.removeMetadata("STATUS_SPEED_PERCENT", core);
                        player.removeMetadata("STATUS_SPEED_EXPIRE", core);
                    }
                }
            }
        });
    }

    // ==========================================
    // HÀM TÍNH TOÁN KHÁNG HIỆU ỨNG CHUNG
    // ==========================================
    public static double getEffectResistance(LivingEntity target, PotionEffectType type) {
        if (target == null) return 0.0;
        double resistance = 0.0;

        if (target instanceof Player player) {
            RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());
            if (rpgPlayer != null) {
                resistance = rpgPlayer.getTotalStatsMap().getOrDefault("Kháng hiệu ứng", 0.0);

                if (player.hasMetadata("Resonance_Stats")) {
                    List<MetadataValue> meta = player.getMetadata("Resonance_Stats");
                    if (meta != null && !meta.isEmpty() && meta.get(0).value() instanceof Map<?, ?> rawMap) {
                        Object er = rawMap.get("EffectResistance");
                        if (er instanceof Number num) {
                            resistance += num.doubleValue();
                        }
                    }
                }

                int swiftCount = rpgPlayer.getStats().setCounts.getOrDefault("swift", 0);
                if (swiftCount >= 4 && type != null && type.equals(PotionEffectType.SLOWNESS)) {
                    return 100.0; // Miễn nhiễm hoàn toàn
                }
            }
        } else if (target.hasMetadata("Effect_Resistance")) {
            resistance = getDoubleMeta(target, "Effect_Resistance", 0.0);
        }

        return Math.max(0.0, Math.min(100.0, resistance));
    }

    // ==========================================
    // 1. HÀM APPLY POTION EFFECT VANILLA
    // ==========================================
    public static void applyEffect(LivingEntity target, PotionEffectType type, int durationTicks, int amplifier) {
        if (target == null || type == null || durationTicks <= 0) return;

        double resistance = getEffectResistance(target, type);
        if (resistance >= 100.0) {
            if (target instanceof Player && type.equals(PotionEffectType.SLOWNESS)) {
                target.sendMessage("§a§l[SWIFT] §fBạn đã miễn nhiễm với hiệu ứng!");
            }
            return;
        }

        int finalDuration = (int) (durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration > 0) {
            target.addPotionEffect(new PotionEffect(type, finalDuration, amplifier));
        }
    }

    // ==========================================
    // LÀM CHẬM UNIVERSAL (CHỈ GHI ĐÈ KHI MỨC CAO HƠN, CÙNG CẤP THÌ THỜI GIAN DÀI HƠN)
    // ==========================================
    public static void applySlow(LivingEntity target, int durationTicks, double slowPercent, int mobAmplifier) {
        if (target == null || durationTicks <= 0 || slowPercent <= 0.0) return;
        if (target.hasMetadata("Immune_To_CC")) return;

        double resistance = getEffectResistance(target, PotionEffectType.SLOWNESS);
        if (resistance >= 100.0) {
            if (target instanceof Player) target.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Làm chậm!");
            return;
        }

        int finalDuration = (int) (durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration <= 0) return;

        // Không cho Slow thường đè ngắn lại Potion khóa cứng của Absolute Root
        if (target.hasMetadata(META_ROOTED)) return;

        RPGCore core = RPGCore.getInstance();
        long now = System.currentTimeMillis();
        long newExpire = now + (finalDuration * 50L);

        if (target instanceof Player p) {
            long existingExpire = getLongMeta(p, "STATUS_SLOW_EXPIRE", 0L);
            double existingPct = getDoubleMeta(p, "STATUS_SLOW_PERCENT", 0.0);

            if (now < existingExpire) {
                if (slowPercent < existingPct - EPS) {
                    return; // Mức thấp hơn -> bỏ qua
                }
                if (Math.abs(slowPercent - existingPct) <= EPS && newExpire <= existingExpire) {
                    return; // Cùng cấp nhưng thời gian không dài hơn -> bỏ qua
                }
            }

            if (slowPercent >= 1.0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, finalDuration, 250, false, false, false), true);
            }

            p.setMetadata("STATUS_SLOW_PERCENT", new FixedMetadataValue(core, slowPercent));
            p.setMetadata("STATUS_SLOW_EXPIRE", new FixedMetadataValue(core, newExpire));

            RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
            if (rpgP != null) rpgP.updateMoveSpeed();

            final long expectedExpire = newExpire;
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!p.isOnline() || !p.hasMetadata("STATUS_SLOW_EXPIRE")) return;
                    long currentExpire = getLongMeta(p, "STATUS_SLOW_EXPIRE", 0L);
                    if (currentExpire != expectedExpire) return;
                    if (System.currentTimeMillis() < currentExpire) return;

                    p.removeMetadata("STATUS_SLOW_PERCENT", core);
                    p.removeMetadata("STATUS_SLOW_EXPIRE", core);

                    if (!p.hasMetadata(META_ROOTED)) {
                        PotionEffect jb = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
                        if (jb != null && (jb.getAmplifier() >= 128 || jb.getAmplifier() < 0)) {
                            p.removePotionEffect(PotionEffectType.JUMP_BOOST);
                        }
                    }

                    RPGPlayer latestRpg = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
                    if (latestRpg != null) latestRpg.updateMoveSpeed();
                }
            }.runTaskLater(core, finalDuration + 1L);

        } else {
            PotionEffect existing = target.getPotionEffect(PotionEffectType.SLOWNESS);
            if (existing != null) {
                int existingAmp = existing.getAmplifier();
                int existingDur = existing.getDuration(); // -1 là vô hạn
                if (mobAmplifier < existingAmp) {
                    return; // Mức thấp hơn -> bỏ qua
                }
                if (mobAmplifier == existingAmp && (existingDur == -1 || finalDuration <= existingDur)) {
                    return; // Cùng cấp nhưng thời gian không dài hơn -> bỏ qua
                }
            }

            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, finalDuration, mobAmplifier), true);
            if (slowPercent >= 1.0) {
                target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, finalDuration, 250, false, false, false), true);
            }
        }
    }

    // ==========================================
    // 2. KHÁNG LỰC KÉO/ĐẨY
    // ==========================================
    // Thay calculateResistedVelocity trong StatusEffectManager.java:
    public static Vector calculateResistedVelocity(LivingEntity target, Vector originalVelocity) {
        if (target == null || originalVelocity == null) return new Vector(0, 0, 0);
        double factor = getCcVelocityMultiplier(target, 0.0);
        return originalVelocity.clone().multiply(factor);
    }

    // ==========================================
    // 3. KHÓA DI CHUYỂN TUYỆT ĐỐI (ROOT - GIỮ NGUYÊN KHI CLEANSE)
    // ==========================================
    public static void applyAbsoluteRoot(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0 || !target.isValid() || target.isDead()) return;

        RPGCore core = RPGCore.getInstance();

        // [SET 4] SWIFT: Miễn nhiễm hoàn toàn với Trói Chân (Root)
        if (target instanceof Player player) {
            RPGPlayer rpgPlayer = core.getPlayerManager().getRPGPlayer(player.getUniqueId());
            if (rpgPlayer != null && rpgPlayer.hasSetBonus("swift", 4)) {
                player.sendMessage("§a§l[SWIFT] §fBạn đã kháng lại hiệu ứng Trói chân!");
                return;
            }
        }

        long now = System.currentTimeMillis();
        long newExpire = now + (durationTicks * 50L);

        // Nếu đang bị Root sẵn -> gia hạn thời gian, không ghi đè KB gốc và không tạo thêm task lặp
        if (target.hasMetadata(META_ROOTED)) {
            long currentExpire = getLongMeta(target, META_ROOTED, 0L);
            long finalExpire = Math.max(currentExpire, newExpire);
            int remainingTicks = Math.max(durationTicks, (int) Math.ceil((finalExpire - now) / 50.0));
            target.setMetadata(META_ROOTED, new FixedMetadataValue(core, finalExpire));
            target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, remainingTicks, 250, false, false, false), true);
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, remainingTicks, 10, false, false, false), true);
            return;
        }

        target.setMetadata(META_ROOTED, new FixedMetadataValue(core, newExpire));
        target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, durationTicks, 250, false, false, false), true);
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, durationTicks, 10, false, false, false), true);

        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr != null && !target.hasMetadata(META_ROOT_ORIG_KB)) {
            target.setMetadata(META_ROOT_ORIG_KB, new FixedMetadataValue(core, kbAttr.getBaseValue()));
            kbAttr.setBaseValue(1.0);
        }

        if (target instanceof Player player) {
            player.setWalkSpeed(0f);
            player.setCollidable(false);
        }

        Location anchor = target.getLocation().clone();

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!target.isValid() || target.isDead() || !target.hasMetadata(META_ROOTED)) {
                    removeAbsoluteRoot(target);
                    this.cancel();
                    return;
                }
                long currentExpire = getLongMeta(target, META_ROOTED, 0L);
                if (System.currentTimeMillis() >= currentExpire) {
                    removeAbsoluteRoot(target);
                    this.cancel();
                    return;
                }

                target.setVelocity(new Vector(0, 0, 0));
                Location current = target.getLocation();
                if (anchor.getWorld() != null && current.getWorld() != null
                        && current.getWorld().equals(anchor.getWorld())
                        && current.distanceSquared(anchor) > 0.01) {
                    Location tp = anchor.clone();
                    tp.setYaw(current.getYaw());
                    tp.setPitch(current.getPitch());
                    target.teleport(tp);
                }
            }
        }.runTaskTimer(core, 0L, 1L);
    }

    public static void removeAbsoluteRoot(LivingEntity target) {
        if (target == null || !target.hasMetadata(META_ROOTED)) return;
        RPGCore core = RPGCore.getInstance();

        target.removeMetadata(META_ROOTED, core);

        PotionEffect jb = target.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (jb != null && (jb.getAmplifier() >= 128 || jb.getAmplifier() < 0)) {
            target.removePotionEffect(PotionEffectType.JUMP_BOOST);
        }
        target.removePotionEffect(PotionEffectType.SLOWNESS);

        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kbAttr != null) {
            double origKb = target.hasMetadata(META_ROOT_ORIG_KB)
                    ? getDoubleMeta(target, META_ROOT_ORIG_KB, 0.0) : 0.0;
            kbAttr.setBaseValue(origKb);
        }
        target.removeMetadata(META_ROOT_ORIG_KB, core);

        if (target instanceof Player player) {
            player.setCollidable(true);
            RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(player.getUniqueId());
            if (rpgP != null) {
                rpgP.updateMoveSpeed();
            } else {
                player.setWalkSpeed(0.2f);
            }
        }
    }

    // ==========================================
    // 4. BAY LƠ LỬNG AN TOÀN
    // ==========================================
    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall) {
        applyCustomHover(player, durationTicks, flySpeed, safeFall, true);
    }

    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall, boolean cancelOnSneak) {
        if (player == null || !player.isOnline() || durationTicks <= 0) return;
        RPGCore core = RPGCore.getInstance();

        player.setAllowFlight(true);
        player.setFlying(true);
        player.setFlySpeed(flySpeed);

        if (safeFall) {
            player.setMetadata("RPGCore_SafeFall", new FixedMetadataValue(core, true));
        }

        if (!cancelOnSneak) {
            player.setMetadata("RPGCore_NoSneakCancel", new FixedMetadataValue(core, true));
        }

        player.setMetadata("RPGCore_Hovering", new FixedMetadataValue(core, System.currentTimeMillis() + (durationTicks * 50L)));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata("RPGCore_Hovering")) {
                    this.cancel();
                    return;
                }
                long expire = getLongMeta(player, "RPGCore_Hovering", 0L);
                if (System.currentTimeMillis() >= expire) {
                    removeCustomHover(player);
                    this.cancel();
                }
            }
        }.runTaskTimer(core, 0L, 2L);
    }

    public static void removeCustomHover(Player player, boolean grantSafeFall) {
        if (player == null || !player.hasMetadata("RPGCore_Hovering")) return;
        RPGCore core = RPGCore.getInstance();

        player.removeMetadata("RPGCore_Hovering", core);
        player.removeMetadata("RPGCore_NoSneakCancel", core);

        if (player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
            player.setFlying(false);
            player.setAllowFlight(false);
        }
        player.setFlySpeed(0.1f);

        if (grantSafeFall) {
            player.setFallDistance(0f);
        } else {
            player.removeMetadata("RPGCore_SafeFall", core);
        }
    }

    public static void removeCustomHover(Player player) {
        removeCustomHover(player, true);
    }

    // ==========================================
    // 5. SÁT THƯƠNG CHUẨN (TRUE DAMAGE - ĐI QUA EVENT & TÔN TRỌNG BẤT TỬ / KHIÊN / SAFEZONE)
    // ==========================================
    public static void applyTrueDamage(LivingEntity target, double amount) {
        applyTrueDamage(target, amount, null, false);
    }

    public static void applyTrueDamage(LivingEntity target, double amount, LivingEntity attacker) {
        applyTrueDamage(target, amount, attacker, false);
    }

    public static void applyTrueDamage(LivingEntity target, double amount, LivingEntity attacker, boolean ignoreShield) {
        if (target == null || amount <= 0.0 || target.isDead() || !target.isValid()) return;

        RPGCore core = RPGCore.getInstance();

        // Nhánh Player: đẩy qua CombatManager.applyDamageToPlayer để tôn trọng EntityDamageEvent,
        // SafeZone/PvP, Light_Totem_Invuln_Until, RPG_Absorption_Shield, Armored 4 và cứu mạng/Totem.
        if (target instanceof Player victim) {
            if (!victim.isOnline() || LightSpiritProfile.isTotemInvulnerable(victim)) return;

            CombatManager.DamageContext ctx = ignoreShield
                    ? CombatManager.DamageContext.of(
                    attacker,
                    CombatManager.DamageFlag.IGNORE_DEFENSE,
                    CombatManager.DamageFlag.UNAVOIDABLE,
                    CombatManager.DamageFlag.IGNORE_SHIELD,
                    CombatManager.DamageFlag.NO_THORNS)
                    : CombatManager.DamageContext.of(
                    attacker,
                    CombatManager.DamageFlag.IGNORE_DEFENSE,
                    CombatManager.DamageFlag.UNAVOIDABLE,
                    CombatManager.DamageFlag.NO_THORNS);

            Player atkPlayer = (attacker instanceof Player p) ? p : null;
            boolean hadLock = (atkPlayer != null) && atkPlayer.hasMetadata("Skill_Damage_Lock");
            if (atkPlayer != null && !hadLock) {
                atkPlayer.setMetadata("Skill_Damage_Lock", new FixedMetadataValue(core, true));
            }
            try {
                CombatManager.applyDamageToPlayer(victim, amount, ctx);
            } finally {
                if (atkPlayer != null && !hadLock) {
                    atkPlayer.removeMetadata("Skill_Damage_Lock", core);
                }
            }
            return;
        }

        // Nhánh quái/mob: probe damage(0.0001) để kiểm tra sự kiện có bị hủy (SafeZone/NPC/bất tử) không
        if (target.isInvulnerable() || !ensureTrueDamageListener(core)) return;

        UUID targetId = target.getUniqueId();
        TrueDamageProbe probe = new TrueDamageProbe();
        TrueDamageProbe prevProbe = trueDamageProbes.put(targetId, probe);

        int prevNoDamageTicks = target.getNoDamageTicks();
        int maxNoDamageTicks = target.getMaximumNoDamageTicks();
        double beforeHp = target.getHealth();

        Player atkPlayer = (attacker instanceof Player p) ? p : null;
        boolean hadLock = (atkPlayer != null) && atkPlayer.hasMetadata("Skill_Damage_Lock");
        if (atkPlayer != null && !hadLock) {
            atkPlayer.setMetadata("Skill_Damage_Lock", new FixedMetadataValue(core, true));
        }

        try {
            target.setNoDamageTicks(0);
            if (attacker != null) {
                target.damage(0.0001, attacker);
            } else {
                target.damage(0.0001);
            }
        } finally {
            if (prevProbe != null) {
                trueDamageProbes.put(targetId, prevProbe);
            } else {
                trueDamageProbes.remove(targetId);
            }
            if (atkPlayer != null && !hadLock) {
                atkPlayer.removeMetadata("Skill_Damage_Lock", core);
            }
            if (!target.isDead() && target.getNoDamageTicks() <= maxNoDamageTicks) {
                target.setNoDamageTicks(prevNoDamageTicks);
            }
        }

        if (!probe.fired || probe.cancelled || target.isDead() || !target.isValid()) return;

        double targetHp = Math.max(0.0, beforeHp - amount);
        target.setHealth(Math.min(target.getHealth(), targetHp));
    }

    // ==========================================
    // 6. QUẢN LÝ VẾT THƯƠNG SÂU (ANTI-HEAL)
    // ==========================================
    public static final String META_ANTI_HEAL = "STATUS_ANTI_HEAL";
    private static final String META_ANTI_HEAL_START = "STATUS_ANTI_HEAL_START";
    private static final String META_ANTI_HEAL_REFRESHED = "STATUS_ANTI_HEAL_REFRESHED";
    private static final String META_ANTI_HEAL_PENDING_IMMUNITY = "STATUS_ANTI_HEAL_PENDING_IMMUNITY";
    private static final String META_ANTI_HEAL_IMMUNE = "STATUS_ANTI_HEAL_IMMUNE";

    public enum AntiHealResult {
        APPLIED,
        REFRESHED,
        BLOCKED_IMMUNE,
        BLOCKED_MAX_REFRESH
    }

    public static void applyAntiHeal(LivingEntity target, int durationTicks) {
        if (target == null || durationTicks <= 0) return;

        RPGCore core = RPGCore.getInstance();
        long expireTime = System.currentTimeMillis() + (durationTicks * 50L);

        // Dọn metadata cũ từ nhánh tryApplyOrRefreshAntiHeal để không lẫn trạng thái
        target.removeMetadata(META_ANTI_HEAL_START, core);
        target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
        target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);
        target.setMetadata(META_ANTI_HEAL, new FixedMetadataValue(core, expireTime));

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (!p.isOnline() || !p.hasMetadata(META_ANTI_HEAL)) return;
                    long currentExpire = getLongMeta(p, META_ANTI_HEAL, 0L);
                    if (currentExpire != expireTime) return;
                    if (System.currentTimeMillis() < currentExpire) return;

                    p.removeMetadata(META_ANTI_HEAL, core);
                    if (!isHealingBlocked(p)) {
                        p.sendMessage("§a§l[!] §fVết thương dần lành lại, khả năng hồi phục được khôi phục.");
                        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
                    }
                }
            }.runTaskLater(core, durationTicks + 1L);
        }
    }

    public static AntiHealResult tryApplyOrRefreshAntiHeal(
            LivingEntity target,
            int durationTicks,
            int maxRefreshes,
            long maxTotalMs,
            long immunityMs
    ) {
        if (target == null || durationTicks <= 0) return AntiHealResult.BLOCKED_IMMUNE;

        RPGCore core = RPGCore.getInstance();
        long now = System.currentTimeMillis();
        long durationMs = durationTicks * 50L;

        // 1. Đang dính Vết Thương Sâu -> xét tái kích hoạt
        if (isAntiHealActive(target)) {
            int usedRefreshes = getIntMeta(target, META_ANTI_HEAL_REFRESHED, 0);
            if (usedRefreshes >= maxRefreshes) {
                return AntiHealResult.BLOCKED_MAX_REFRESH;
            }

            long start = getLongMeta(target, META_ANTI_HEAL_START, now);
            long currentExpire = getLongMeta(target, META_ANTI_HEAL, now);
            long maxExpire = start + maxTotalMs;

            if (currentExpire >= maxExpire) {
                target.setMetadata(META_ANTI_HEAL_REFRESHED, new FixedMetadataValue(core, maxRefreshes));
                return AntiHealResult.BLOCKED_MAX_REFRESH;
            }

            long newExpire = Math.min(maxExpire, Math.max(currentExpire, currentExpire + durationMs));
            target.setMetadata(META_ANTI_HEAL, new FixedMetadataValue(core, newExpire));
            target.setMetadata(META_ANTI_HEAL_REFRESHED, new FixedMetadataValue(core, usedRefreshes + 1));
            target.setMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, new FixedMetadataValue(core, immunityMs));

            if (target instanceof Player p) {
                p.sendMessage("§4§l[!] §fVết thương sâu bị §cđào sâu thêm§f!");
                p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.7f);
            }
            scheduleAntiHealEnd(target, newExpire, immunityMs);
            return AntiHealResult.REFRESHED;
        }

        // 2. Đang trong thời gian miễn nhiễm
        if (isAntiHealImmune(target)) {
            return AntiHealResult.BLOCKED_IMMUNE;
        }

        // 3. Gắn mới Vết Thương Sâu
        long expireTime = Math.min(now + maxTotalMs, now + durationMs);
        target.setMetadata(META_ANTI_HEAL, new FixedMetadataValue(core, expireTime));
        target.setMetadata(META_ANTI_HEAL_START, new FixedMetadataValue(core, now));
        target.setMetadata(META_ANTI_HEAL_REFRESHED, new FixedMetadataValue(core, 0));
        target.setMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, new FixedMetadataValue(core, immunityMs));

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);
        }
        scheduleAntiHealEnd(target, expireTime, immunityMs);
        return AntiHealResult.APPLIED;
    }

    private static void scheduleAntiHealEnd(LivingEntity target, long expectedExpire, long immunityMs) {
        RPGCore core = RPGCore.getInstance();
        long delayTicks = Math.max(1L, (long) Math.ceil((expectedExpire - System.currentTimeMillis()) / 50.0)) + 1L;
        new BukkitRunnable() {
            @Override
            public void run() {
                if (target instanceof Player p && !p.isOnline()) return;
                if (!target.isValid() || target.isDead()) return;

                if (target.hasMetadata(META_ANTI_HEAL)) {
                    long currentExpire = getLongMeta(target, META_ANTI_HEAL, 0L);
                    if (currentExpire != expectedExpire) return;
                    if (System.currentTimeMillis() < currentExpire) return;

                    target.removeMetadata(META_ANTI_HEAL, core);
                    target.removeMetadata(META_ANTI_HEAL_START, core);
                    target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
                    target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);

                    if (immunityMs > 0L) {
                        target.setMetadata(META_ANTI_HEAL_IMMUNE, new FixedMetadataValue(core, expectedExpire + immunityMs));
                    }
                    notifyAntiHealRecovered(target, immunityMs);
                    return;
                }

                if (immunityMs > 0L && target.hasMetadata(META_ANTI_HEAL_IMMUNE)) {
                    long immuneExpire = getLongMeta(target, META_ANTI_HEAL_IMMUNE, 0L);
                    if (immuneExpire == expectedExpire + immunityMs) {
                        notifyAntiHealRecovered(target, immunityMs);
                        return;
                    }
                }

                target.removeMetadata(META_ANTI_HEAL_START, core);
                target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
                target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);
            }
        }.runTaskLater(core, delayTicks);
    }

    private static void notifyAntiHealRecovered(LivingEntity target, long immunityMs) {
        if (!(target instanceof Player p)) return;
        int immuneSec = (int) (immunityMs / 1000L);
        String suffix = immuneSec > 0 ? " (Miễn nhiễm Vết thương sâu §e" + immuneSec + "s§f)." : ".";
        p.sendMessage("§a§l[!] §fVết thương dần lành lại, khả năng hồi phục được khôi phục" + suffix);
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
    }

    public static boolean isAntiHealActive(LivingEntity target) {
        if (target == null || !target.hasMetadata(META_ANTI_HEAL)) return false;
        long expire = getLongMeta(target, META_ANTI_HEAL, 0L);
        if (System.currentTimeMillis() < expire) return true;

        RPGCore core = RPGCore.getInstance();
        long pendingImmunityMs = getLongMeta(target, META_ANTI_HEAL_PENDING_IMMUNITY, 0L);

        target.removeMetadata(META_ANTI_HEAL, core);
        target.removeMetadata(META_ANTI_HEAL_START, core);
        target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
        target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);

        if (pendingImmunityMs > 0L && System.currentTimeMillis() < expire + pendingImmunityMs) {
            target.setMetadata(META_ANTI_HEAL_IMMUNE, new FixedMetadataValue(core, expire + pendingImmunityMs));
        }
        return false;
    }

    public static boolean isAntiHealImmune(LivingEntity target) {
        if (target == null || isAntiHealActive(target)) return false;
        if (!target.hasMetadata(META_ANTI_HEAL_IMMUNE)) return false;

        long immuneExpire = getLongMeta(target, META_ANTI_HEAL_IMMUNE, 0L);
        if (System.currentTimeMillis() < immuneExpire) return true;

        target.removeMetadata(META_ANTI_HEAL_IMMUNE, RPGCore.getInstance());
        return false;
    }

    public static boolean isAntiHealRefreshCapped(LivingEntity target, int maxRefreshes) {
        if (!isAntiHealActive(target)) return false;
        return getIntMeta(target, META_ANTI_HEAL_REFRESHED, 0) >= maxRefreshes;
    }

    public static boolean isHealingBlocked(LivingEntity target) {
        if (target == null) return false;
        if (target.hasMetadata("RPG_True_Heal_Priority")) {
            long priorityExpire = getLongMeta(target, "RPG_True_Heal_Priority", 0L);
            if (System.currentTimeMillis() < priorityExpire) {
                return false;
            }
            target.removeMetadata("RPG_True_Heal_Priority", RPGCore.getInstance());
        }

        return isAntiHealActive(target);
    }

    // ==========================================
    // HỆ THỐNG KÉO (PULL) CÓ TÍNH KHÁNG HIỆU ỨNG
    // ==========================================
    // Thay phần đầu của applyPullWithResistance trong StatusEffectManager.java:
    public static void applyPullWithResistance(LivingEntity target, Location destination, double baseForce) {
        if (target == null || destination == null || target.isDead() || !target.isValid()) return;
        if (target.getWorld() == null || destination.getWorld() == null || !target.getWorld().equals(destination.getWorld())) return;

        AttributeInstance kbAttr = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        double vanillaKb = (kbAttr != null) ? kbAttr.getValue() : 0.0;
        double effectiveness = getCcVelocityMultiplier(target, vanillaKb);
        if (effectiveness <= 0.01) return;

        Vector dir = destination.toVector().subtract(target.getLocation().toVector());
        if (dir.length() < 0.5) return;

        dir.normalize();
        Vector velocity = dir.multiply(baseForce * effectiveness);
        velocity.setY(velocity.getY() + (0.3 * effectiveness));
        target.setVelocity(velocity);
    }

    /**
     * Giải trừ hiệu ứng xấu (Debuffs), làm chậm và hỏa thiêu.
     * Giữ nguyên RPGCore_Rooted (khóa chân cố định) và META_ANTI_HEAL_IMMUNE (buff miễn nhiễm).
     */
    public static void cleanseNegativeEffects(LivingEntity target) {
        if (target == null) return;

        boolean isRooted = target.hasMetadata(META_ROOTED);

        PotionEffectType[] debuffs = {
                PotionEffectType.SLOWNESS,            // Chậm chạp
                PotionEffectType.MINING_FATIGUE,      // Đào chậm
                PotionEffectType.NAUSEA,              // Chóng mặt
                PotionEffectType.BLINDNESS,           // Mù lòa
                PotionEffectType.HUNGER,              // Đói khát
                PotionEffectType.WEAKNESS,            // Yếu ớt
                PotionEffectType.POISON,              // Thuốc độc
                PotionEffectType.WITHER,              // Héo mòn
                PotionEffectType.DARKNESS,            // Bóng tối (1.19+)
                PotionEffectType.UNLUCK,              // Xui xẻo
                PotionEffectType.BAD_OMEN             // Điềm gở
        };

        for (PotionEffectType type : debuffs) {
            if (isRooted && type.equals(PotionEffectType.SLOWNESS)) continue;
            if (target.hasPotionEffect(type)) {
                target.removePotionEffect(type);
            }
        }

        // Dập lửa ngay lập tức
        target.setFireTicks(0);

        // Gỡ Slow (nếu đang RPGCore_Rooted thì clearSlow vẫn giữ SLOWNESS/JUMP_BOOST của Root)
        clearSlow(target);

        // Xóa hiệu ứng Vết thương sâu (giữ nguyên META_ANTI_HEAL_IMMUNE nếu đang có)
        RPGCore core = RPGCore.getInstance();
        target.removeMetadata(META_ANTI_HEAL, core);
        target.removeMetadata(META_ANTI_HEAL_START, core);
        target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
        target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);
    }

    // ==========================================
    // BUFF TỐC ĐỘ CHẠY THÔNG QUA STATS (CHỈ GHI ĐÈ KHI MỨC CAO HƠN, CÙNG CẤP THÌ THỜI GIAN DÀI HƠN)
    // ==========================================
    public static void applySpeed(Player p, int durationTicks, double speedPercent) {
        if (p == null || !p.isOnline() || durationTicks <= 0 || speedPercent <= 0.0) return;

        RPGCore core = RPGCore.getInstance();
        long now = System.currentTimeMillis();
        long newExpire = now + (durationTicks * 50L);

        long existingExpire = getLongMeta(p, "STATUS_SPEED_EXPIRE", 0L);
        double existingPct = getDoubleMeta(p, "STATUS_SPEED_PERCENT", 0.0);

        if (now < existingExpire) {
            if (speedPercent < existingPct - EPS) {
                return; // Mức thấp hơn -> bỏ qua
            }
            if (Math.abs(speedPercent - existingPct) <= EPS && newExpire <= existingExpire) {
                return; // Cùng cấp nhưng thời gian không dài hơn -> bỏ qua
            }
        }

        p.setMetadata("STATUS_SPEED_PERCENT", new FixedMetadataValue(core, speedPercent));
        p.setMetadata("STATUS_SPEED_EXPIRE", new FixedMetadataValue(core, newExpire));

        RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
        if (rpgP != null) rpgP.updateMoveSpeed();

        final long expectedExpire = newExpire;
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!p.isOnline() || !p.hasMetadata("STATUS_SPEED_EXPIRE")) return;
                long currentExpire = getLongMeta(p, "STATUS_SPEED_EXPIRE", 0L);
                if (currentExpire != expectedExpire) return;
                if (System.currentTimeMillis() < currentExpire) return;

                p.removeMetadata("STATUS_SPEED_PERCENT", core);
                p.removeMetadata("STATUS_SPEED_EXPIRE", core);

                RPGPlayer latestRpg = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
                if (latestRpg != null) latestRpg.updateMoveSpeed();
            }
        }.runTaskLater(core, durationTicks + 1L);
    }

    // ==========================================
    // MIỄN SÁT THƯƠNG RƠI TẠM THỜI (DÙNG CHO KỸ NĂNG NẢY/LƯỚT)
    // ==========================================
    public static void grantTemporarySafeFall(Player player, int durationTicks) {
        if (player == null || !player.isOnline() || durationTicks <= 0) return;

        JavaPlugin core = RPGCore.getInstance();
        long now = System.currentTimeMillis();
        long currentExpire = getLongMeta(player, "RPGCore_SafeFall_Expire", 0L);
        long myExpire = Math.max(currentExpire, now + (durationTicks * 50L));

        player.setMetadata("RPGCore_SafeFall", new FixedMetadataValue(core, true));
        player.setMetadata("RPGCore_SafeFall_Expire", new FixedMetadataValue(core, myExpire));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata("RPGCore_SafeFall_Expire")) return;
                long latestExpire = getLongMeta(player, "RPGCore_SafeFall_Expire", 0L);
                if (myExpire >= latestExpire) {
                    player.setFallDistance(0f);
                    player.removeMetadata("RPGCore_SafeFall_Expire", core);
                    if (!player.hasMetadata("RPGCore_Hovering")) {
                        player.removeMetadata("RPGCore_SafeFall", core);
                    }
                }
            }
        }.runTaskLater(core, durationTicks + 1L);
    }

    public static void clearSlow(LivingEntity target) {
        if (target == null) return;
        RPGCore core = RPGCore.getInstance();
        boolean isRooted = target.hasMetadata(META_ROOTED);

        // Chỉ gỡ JUMP_BOOST khóa nhảy nếu không bị RPGCore_Rooted
        if (!isRooted) {
            PotionEffect jumpBoost = target.getPotionEffect(PotionEffectType.JUMP_BOOST);
            if (jumpBoost != null && (jumpBoost.getAmplifier() >= 128 || jumpBoost.getAmplifier() < 0)) {
                target.removePotionEffect(PotionEffectType.JUMP_BOOST);
            }
        }

        if (target instanceof Player p) {
            boolean hadSlowMeta = p.hasMetadata("STATUS_SLOW_PERCENT") || p.hasMetadata("STATUS_SLOW_EXPIRE");
            p.removeMetadata("STATUS_SLOW_PERCENT", core);
            p.removeMetadata("STATUS_SLOW_EXPIRE", core);
            if (hadSlowMeta && !isRooted) {
                RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
                if (rpgP != null) rpgP.updateMoveSpeed();
            }
        } else if (!isRooted) {
            target.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }

    private static long getLongMeta(LivingEntity entity, String key, long fallback) {
        if (entity == null || !entity.hasMetadata(key)) return fallback;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asLong() : fallback;
    }

    private static double getDoubleMeta(LivingEntity entity, String key, double fallback) {
        if (entity == null || !entity.hasMetadata(key)) return fallback;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asDouble() : fallback;
    }

    private static int getIntMeta(LivingEntity entity, String key, int fallback) {
        if (entity == null || !entity.hasMetadata(key)) return fallback;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asInt() : fallback;
    }

    // Thêm vào StatusEffectManager.java:
    public static boolean isImmuneToCC(LivingEntity target) {
        if (target == null || !target.isValid() || target.isDead()) return true;
        return target.hasMetadata("Immune_To_CC") || target.hasMetadata(META_ROOTED);
    }

    /**
     * Hệ số lực kéo/đẩy/hất tung [0.0 .. 1.0], kết hợp đủ 3 lớp:
     * Immune_To_CC / Rooted + Attribute KNOCKBACK_RESISTANCE + Effect_Resistance ("Kháng hiệu ứng").
     */
    public static double getCcVelocityMultiplier(LivingEntity target, double vanillaKbResist) {
        if (isImmuneToCC(target)) return 0.0;
        double kbFactor = Math.max(0.0, 1.0 - Math.max(0.0, Math.min(1.0, vanillaKbResist)));
        double effectFactor = Math.max(0.0, 1.0 - (getEffectResistance(target, null) / 100.0));
        return kbFactor * effectFactor;
    }
}