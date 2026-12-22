package vn.minecraft.rPGCore.managers;

import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.Map;

public class StatusEffectManager {

    // ==========================================
    // [SIÊU HOOK]: TỰ ĐỘNG TRỪ TỐC CHẠY CHO PLAYER KHI BỊ SLOW
    // ==========================================
    static {
        CombatManager.registerStatModifier(new CombatManager.IStatModifier() {
            @Override
            public void applyBonusStats(Player player, Map<String, Double> stats) {
                if (player.hasMetadata("STATUS_SLOW_PERCENT") && player.hasMetadata("STATUS_SLOW_EXPIRE")) {
                    long expire = player.getMetadata("STATUS_SLOW_EXPIRE").get(0).asLong();
                    if (System.currentTimeMillis() <= expire) {
                        double slowPct = player.getMetadata("STATUS_SLOW_PERCENT").get(0).asDouble();
                        // Trừ trực tiếp vào Tốc độ di chuyển (VD: 0.15 = -15%)
                        stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) - (slowPct * 100.0));
                    } else {
                        // Dọn rác nếu hết hạn
                        player.removeMetadata("STATUS_SLOW_PERCENT", RPGCore.getInstance());
                        player.removeMetadata("STATUS_SLOW_EXPIRE", RPGCore.getInstance());
                    }
                }
                // [BỔ SUNG]: Đọc Metadata Tốc chạy
                if (player.hasMetadata("STATUS_SPEED_PERCENT") && player.hasMetadata("STATUS_SPEED_EXPIRE")) {
                    long expire = player.getMetadata("STATUS_SPEED_EXPIRE").get(0).asLong();
                    if (System.currentTimeMillis() <= expire) {
                        double speedPct = player.getMetadata("STATUS_SPEED_PERCENT").get(0).asDouble();
                        // Cộng trực tiếp vào Tốc độ di chuyển (VD: 0.15 = +15%)
                        stats.put("Tốc độ di chuyển", stats.getOrDefault("Tốc độ di chuyển", 0.0) + (speedPct * 100.0));
                    } else {
                        player.removeMetadata("STATUS_SPEED_PERCENT", RPGCore.getInstance());
                        player.removeMetadata("STATUS_SPEED_EXPIRE", RPGCore.getInstance());
                    }
                }
            }
        });
    }

    // ==========================================
    // HÀM TÍNH TOÁN KHÁNG HIỆU ỨNG CHUNG
    // ==========================================
    public static double getEffectResistance(LivingEntity target, PotionEffectType type) {
        double resistance = 0.0;
        if (target instanceof Player) {
            Player player = (Player) target;
            RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());

            if (rpgPlayer != null) {
                resistance = rpgPlayer.getTotalStatsMap().getOrDefault("Kháng hiệu ứng", 0.0);

                if (player.hasMetadata("Resonance_Stats")) {
                    Object val = player.getMetadata("Resonance_Stats").get(0).value();
                    if (val instanceof java.util.Map) {
                        @SuppressWarnings("unchecked")
                        java.util.Map<String, Double> buffs = (java.util.Map<String, Double>) val;
                        resistance += buffs.getOrDefault("EffectResistance", 0.0);
                    }
                }

                int swiftCount = rpgPlayer.getStats().setCounts.getOrDefault("swift", 0);
                if (swiftCount >= 4 && type != null && type.equals(PotionEffectType.SLOWNESS)) {
                    return 100.0; // Miễn nhiễm hoàn toàn
                }
            }
        }
        return Math.min(resistance, 100.0);
    }

    // ==========================================
    // 1. HÀM APPLY POTION EFFECT VANILLA (Đã Refactor)
    // ==========================================
    public static void applyEffect(LivingEntity target, PotionEffectType type, int durationTicks, int amplifier) {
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
    // [HÀM MỚI]: LÀM CHẬM UNIVERSAL (PLAYER DÙNG STATS, QUÁI DÙNG POTION)
    // ==========================================
    public static void applySlow(LivingEntity target, int durationTicks, double slowPercent, int mobAmplifier) {
        double resistance = getEffectResistance(target, PotionEffectType.SLOWNESS);

        if (resistance >= 100.0) {
            if (target instanceof Player) target.sendMessage("§a§l[MIỄN NHIỄM] §fBạn đã kháng lại hiệu ứng Làm chậm!");
            return;
        }

        int finalDuration = (int) (durationTicks * (1.0 - (resistance / 100.0)));
        if (finalDuration <= 0) return;

        if (target instanceof Player) {
            Player p = (Player) target;

            // Không cho slow yếu hơn (VD: Bão tuyết 0.40) ghi đè slow mạnh đang còn hạn (VD: Đông cứng 2.0)
            if (p.hasMetadata("STATUS_SLOW_EXPIRE") && p.hasMetadata("STATUS_SLOW_PERCENT")) {
                long existingExpire = p.getMetadata("STATUS_SLOW_EXPIRE").get(0).asLong();
                double existingPct = p.getMetadata("STATUS_SLOW_PERCENT").get(0).asDouble();
                if (System.currentTimeMillis() < existingExpire && slowPercent < existingPct) {
                    return;
                }
            }

            long expireTime = System.currentTimeMillis() + (finalDuration * 50L);

            // [MỚI]: Nếu bị Root (Slow >= 100%), ép thêm Jump Boost âm để không thể nhảy
            if (slowPercent >= 1.0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, finalDuration, 250, false, false, false));
            }

            // Ghi đè chỉ số Slow mới
            p.setMetadata("STATUS_SLOW_PERCENT", new FixedMetadataValue(RPGCore.getInstance(), slowPercent));
            p.setMetadata("STATUS_SLOW_EXPIRE", new FixedMetadataValue(RPGCore.getInstance(), expireTime));

            // Cập nhật tốc chạy ngay lập tức
            RPGPlayer rpgP = RPGCore.getInstance().getPlayerManager().getRPGPlayer(p.getUniqueId());
            if (rpgP != null) rpgP.updateMoveSpeed();

            // Lên lịch gỡ Slow
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (p.isOnline() && p.hasMetadata("STATUS_SLOW_EXPIRE")) {
                        long currentExpire = p.getMetadata("STATUS_SLOW_EXPIRE").get(0).asLong();
                        // Chỉ xóa nếu thời gian hiện tại đã vượt qua Expire mới nhất (Chống dính spam)
                        if (System.currentTimeMillis() >= currentExpire) {
                            p.removeMetadata("STATUS_SLOW_PERCENT", RPGCore.getInstance());
                            p.removeMetadata("STATUS_SLOW_EXPIRE", RPGCore.getInstance());
                            if (rpgP != null) rpgP.updateMoveSpeed(); // Phục hồi tốc độ
                        }
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), finalDuration);

        } else {
            // Đối với quái thì ném PotionEffect Vanilla
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, finalDuration, mobAmplifier));
            if (slowPercent >= 1.0) {
                target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, finalDuration, 250, false, false, false));
            }
        }
    }

    // ==========================================
    // 2. KHÁNG LỰC KÉO/ĐẨY (Giữ nguyên)
    // ==========================================
    public static Vector calculateResistedVelocity(LivingEntity target, Vector originalVelocity) {
        if (!(target instanceof Player)) return originalVelocity;

        double resistance = getEffectResistance(target, null);
        double factor = Math.max(0.0, 1.0 - (resistance / 100.0));
        return originalVelocity.multiply(factor);
    }

    // ==========================================
    // 3. KHÓA DI CHUYỂN TUYỆT ĐỐI (ROOT)
    // ==========================================
    public static void applyAbsoluteRoot(LivingEntity target, int durationTicks) {
        // [SET 4] SWIFT: Miễn nhiễm hoàn toàn với Trói Chân (Root)
        if (target instanceof Player) {
            Player player = (Player) target;
            RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());
            if (rpgPlayer != null && rpgPlayer.hasSetBonus("swift", 4)) {
                player.sendMessage("§a§l[SWIFT] §fBạn đã kháng lại hiệu ứng Trói chân!");
                return; // Thoát hàm ngay lập tức, không cho Root
            }
        }
        long expireTime = System.currentTimeMillis() + (durationTicks * 50L);
        target.setMetadata("RPGCore_Rooted", new FixedMetadataValue(RPGCore.getInstance(), expireTime));

        target.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, durationTicks, 250, false, false, false));
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, durationTicks, 10, false, false, false));

        if (target instanceof Player) {
            Player player = (Player) target;
            player.setWalkSpeed(0f);
            player.setCollidable(false);
            org.bukkit.attribute.AttributeInstance kbAttr = player.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) kbAttr.setBaseValue(1.0);
        } else {
            org.bukkit.attribute.AttributeInstance kbAttr = target.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) kbAttr.setBaseValue(1.0);
        }

        org.bukkit.Location anchor = target.getLocation().clone();

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!target.isValid() || target.isDead() || !target.hasMetadata("RPGCore_Rooted")) {
                    this.cancel();
                    return;
                }
                long currentExpire = target.getMetadata("RPGCore_Rooted").get(0).asLong();
                if (System.currentTimeMillis() >= currentExpire) {
                    removeAbsoluteRoot(target);
                    this.cancel();
                    return;
                }

                target.setVelocity(new Vector(0, 0, 0));
                org.bukkit.Location current = target.getLocation();
                if (current.distanceSquared(anchor) > 0.01) {
                    org.bukkit.Location tp = anchor.clone();
                    tp.setYaw(current.getYaw());
                    tp.setPitch(current.getPitch());
                    target.teleport(tp);
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 1L);
    }

    public static void removeAbsoluteRoot(LivingEntity target) {
        if (target.hasMetadata("RPGCore_Rooted")) {
            target.removeMetadata("RPGCore_Rooted", RPGCore.getInstance());
            target.removePotionEffect(PotionEffectType.JUMP_BOOST);
            target.removePotionEffect(PotionEffectType.SLOWNESS);

            org.bukkit.attribute.AttributeInstance kbAttr = target.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) kbAttr.setBaseValue(0.0);

            if (target instanceof Player) {
                Player player = (Player) target;
                player.setWalkSpeed(0.2f);
                player.setCollidable(true);
            }
        }
    }

    // ==========================================
    // 4. BAY LƠ LỬNG AN TOÀN
    // ==========================================
    // Hàm cũ: Giữ nguyên để không gây lỗi cho các Kỹ năng khác đang xài
    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall) {
        applyCustomHover(player, durationTicks, flySpeed, safeFall, true); // Mặc định là cho phép tắt bằng Shift
    }

    // Hàm mới: Bổ sung tham số cancelOnSneak (Không tắt khi bấm Shift)
    public static void applyCustomHover(Player player, int durationTicks, float flySpeed, boolean safeFall, boolean cancelOnSneak) {
        player.setAllowFlight(true);
        player.setFlying(true);
        player.setFlySpeed(flySpeed);

        if (safeFall) {
            player.setMetadata("RPGCore_SafeFall", new FixedMetadataValue(RPGCore.getInstance(), true));
        }

        if (!cancelOnSneak) {
            player.setMetadata("RPGCore_NoSneakCancel", new FixedMetadataValue(RPGCore.getInstance(), true));
        }

        player.setMetadata("RPGCore_Hovering", new FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis() + (durationTicks * 50L)));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata("RPGCore_Hovering")) {
                    this.cancel();
                    return;
                }
                long expire = player.getMetadata("RPGCore_Hovering").get(0).asLong();
                if (System.currentTimeMillis() >= expire) {
                    removeCustomHover(player);
                    this.cancel();
                }
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 2L);
    }

    public static void removeCustomHover(Player player, boolean grantSafeFall) {
        if (player.hasMetadata("RPGCore_Hovering")) {
            player.removeMetadata("RPGCore_Hovering", RPGCore.getInstance());
            player.removeMetadata("RPGCore_NoSneakCancel", RPGCore.getInstance()); // Dọn cờ của Mage nếu có

            if (player.getGameMode() != org.bukkit.GameMode.CREATIVE && player.getGameMode() != org.bukkit.GameMode.SPECTATOR) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
            player.setFlySpeed(0.1f);

            // [CHỈNH SỬA]: Nếu grantSafeFall = true thì mới reset FallDistance và giữ Meta SafeFall
            if (grantSafeFall) {
                player.setFallDistance(0f);
            } else {
                // Nếu cạn mana hoặc out game -> Tước quyền miễn sát thương rơi
                player.removeMetadata("RPGCore_SafeFall", RPGCore.getInstance());
            }
        }
    }

    // Giữ lại hàm cũ (Overload) để không làm lỗi các class cũ đang gọi
    public static void removeCustomHover(Player player) {
        removeCustomHover(player, true);
    }

    // ==========================================
    // 5. SÁT THƯƠNG CHUẨN (TRUE DAMAGE)
    // ==========================================
    public static void applyTrueDamage(LivingEntity target, double amount) {
        if (target == null || target.isDead() || !target.isValid()) return;
        double currentHp = target.getHealth();
        double finalHp = Math.max(0, currentHp - amount);
        target.damage(0.0001);
        target.setHealth(finalHp);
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

    // Giữ nguyên hành vi gốc cho toàn bộ skill cũ
    public static void applyAntiHeal(LivingEntity target, int durationTicks) {
        if (target == null) return;
        long expireTime = System.currentTimeMillis() + (durationTicks * 50L);
        target.setMetadata(META_ANTI_HEAL, new FixedMetadataValue(RPGCore.getInstance(), expireTime));

        if (target instanceof Player p) {
            p.sendMessage("§c§l[!] §fBạn đang bị §4Vết thương sâu§f, khả năng hồi phục bị đình trệ!");
            p.playSound(p.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CURE, 0.5f, 0.5f);

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (p.isOnline() && !isHealingBlocked(p)) {
                        p.sendMessage("§a§l[!] §fVết thương dần lành lại, khả năng hồi phục được khôi phục.");
                        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), durationTicks);
        }
    }

    // Nhánh universal có giới hạn refresh, trần tổng thời gian và miễn nhiễm sau khi hết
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
            int usedRefreshes = target.hasMetadata(META_ANTI_HEAL_REFRESHED)
                    ? target.getMetadata(META_ANTI_HEAL_REFRESHED).get(0).asInt() : 0;

            if (usedRefreshes >= maxRefreshes) {
                return AntiHealResult.BLOCKED_MAX_REFRESH;
            }

            long start = target.hasMetadata(META_ANTI_HEAL_START)
                    ? target.getMetadata(META_ANTI_HEAL_START).get(0).asLong() : now;
            long currentExpire = target.getMetadata(META_ANTI_HEAL).get(0).asLong();
            long maxExpire = start + maxTotalMs;

            // Không làm cụt nếu skill cũ đã gắn Anti-Heal dài hơn trần maxTotalMs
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
        long delayTicks = Math.max(1L, (long) Math.ceil((expectedExpire - System.currentTimeMillis()) / 50.0)) + 1L;
        new BukkitRunnable() {
            @Override
            public void run() {
                if (target instanceof Player p && !p.isOnline()) return;
                if (!target.isValid() || target.isDead()) return;

                RPGCore core = RPGCore.getInstance();

                // Trường hợp task chạy trước khi isAntiHealActive() kịp dọn
                if (target.hasMetadata(META_ANTI_HEAL)) {
                    long currentExpire = target.getMetadata(META_ANTI_HEAL).get(0).asLong();
                    if (currentExpire != expectedExpire) return; // Đã bị refresh hoặc skill cũ ghi đè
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

                // Trường hợp isAntiHealActive() vừa dọn ngay tick trước đó -> chỉ gửi thông báo nếu đúng mốc miễn nhiễm
                if (immunityMs > 0L && target.hasMetadata(META_ANTI_HEAL_IMMUNE)) {
                    long immuneExpire = target.getMetadata(META_ANTI_HEAL_IMMUNE).get(0).asLong();
                    if (immuneExpire == expectedExpire + immunityMs) {
                        notifyAntiHealRecovered(target, immunityMs);
                        return;
                    }
                }

                // Bị thanh tẩy hoặc skill cũ removeMetadata tay trước hạn -> dọn rác, không cấp miễn nhiễm
                target.removeMetadata(META_ANTI_HEAL_START, core);
                target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
                target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);
            }
        }.runTaskLater(RPGCore.getInstance(), delayTicks);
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
        long expire = target.getMetadata(META_ANTI_HEAL).get(0).asLong();
        if (System.currentTimeMillis() < expire) return true;

        RPGCore core = RPGCore.getInstance();
        long pendingImmunityMs = target.hasMetadata(META_ANTI_HEAL_PENDING_IMMUNITY)
                ? target.getMetadata(META_ANTI_HEAL_PENDING_IMMUNITY).get(0).asLong() : 0L;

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

        long immuneExpire = target.getMetadata(META_ANTI_HEAL_IMMUNE).get(0).asLong();
        if (System.currentTimeMillis() < immuneExpire) return true;

        target.removeMetadata(META_ANTI_HEAL_IMMUNE, RPGCore.getInstance());
        return false;
    }

    public static boolean isAntiHealRefreshCapped(LivingEntity target, int maxRefreshes) {
        if (!isAntiHealActive(target)) return false;
        int used = target.hasMetadata(META_ANTI_HEAL_REFRESHED)
                ? target.getMetadata(META_ANTI_HEAL_REFRESHED).get(0).asInt() : 0;
        return used >= maxRefreshes;
    }

    public static boolean isHealingBlocked(LivingEntity target) {
        if (target == null) return false;
        if (target.hasMetadata("RPG_True_Heal_Priority")) {
            long priorityExpire = target.getMetadata("RPG_True_Heal_Priority").get(0).asLong();
            if (System.currentTimeMillis() < priorityExpire) {
                return false;
            }
            target.removeMetadata("RPG_True_Heal_Priority", RPGCore.getInstance());
        }

        return isAntiHealActive(target);
    }

    // ==========================================
    // [RPGCORE V2]: HỆ THỐNG KÉO (PULL) CÓ TÍNH KHÁNG HIỆU ỨNG
    // ==========================================
    public static void applyPullWithResistance(LivingEntity target, org.bukkit.Location destination, double baseForce) {
        double resistance = 0.0;

        // 1. Đọc Kháng hiệu ứng của Người chơi (Nếu mục tiêu là Player)
        if (target instanceof org.bukkit.entity.Player) {
            vn.minecraft.rPGCore.player.RPGPlayer rpgVictim = vn.minecraft.rPGCore.RPGCore.getInstance().getPlayerManager().getRPGPlayer(target.getUniqueId());
            if (rpgVictim != null) {
                resistance = rpgVictim.getTotalStatsMap().getOrDefault("Kháng hiệu ứng", 0.0);
            }
        }
        // 2. Đọc Kháng hiệu ứng của Quái/Boss (Thông qua Metadata)
        else if (target.hasMetadata("Effect_Resistance")) {
            resistance = target.getMetadata("Effect_Resistance").get(0).asDouble();
        }

        // 3. Tính toán Hệ số tác động (Effectiveness)
        resistance = Math.min(100.0, Math.max(0.0, resistance)); // Cap 0 - 100%
        double effectiveness = 1.0 - (resistance / 100.0);

        // Nếu kháng 100% (Hoặc kháng sát thương khống chế cứng), miễn nhiễm kéo
        if (effectiveness <= 0.01 || target.hasMetadata("Immune_To_CC")) {
            return;
        }

        // 4. Tính toán Vector Lực kéo
        org.bukkit.util.Vector dir = destination.toVector().subtract(target.getLocation().toVector());
        double distance = dir.length();

        // Tránh lỗi chia cho 0 nếu đứng quá sát
        if (distance < 0.5) return;

        dir.normalize(); // Lấy hướng chuẩn

        // Ép lực kéo dựa trên Kháng hiệu ứng
        org.bukkit.util.Vector velocity = dir.multiply(baseForce * effectiveness);

        // Thêm một chút lực nẩy Y (Jump bump) để mục tiêu không bị kẹt mặt đất khi bị kéo
        velocity.setY(velocity.getY() + (0.3 * effectiveness));

        target.setVelocity(velocity);
    }

    /**
     * Giải trừ toàn bộ hiệu ứng xấu (Debuffs), làm chậm và hỏa thiêu.
     * Không ảnh hưởng đến các chỉ số cộng thêm hoặc cơ chế tăng/giảm sát thương từ Metadata.
     */
    public static void cleanseNegativeEffects(LivingEntity target) {
        if (target == null) return;

        // Danh sách các PotionEffect xấu (Debuffs)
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
            if (target.hasPotionEffect(type)) {
                target.removePotionEffect(type);
            }
        }

        // Dập lửa ngay lập tức
        target.setFireTicks(0);

        // Gỡ Slow từ stats/metadata và JUMP_BOOST khóa nhảy của applySlow
        clearSlow(target);

        // Xóa hiệu ứng Vết thương sâu (Anti-heal) do chính Manager này quản lý
        RPGCore core = RPGCore.getInstance();
        target.removeMetadata(META_ANTI_HEAL, core);
        target.removeMetadata(META_ANTI_HEAL_START, core);
        target.removeMetadata(META_ANTI_HEAL_REFRESHED, core);
        target.removeMetadata(META_ANTI_HEAL_PENDING_IMMUNITY, core);
        target.removeMetadata(META_ANTI_HEAL_IMMUNE, core);
    }
    // ==========================================
    // [HÀM MỚI]: BUFF TỐC ĐỘ CHẠY THÔNG QUA STATS
    // ==========================================
    public static void applySpeed(Player p, int durationTicks, double speedPercent) {
        long expireTime = System.currentTimeMillis() + (durationTicks * 50L);

        p.setMetadata("STATUS_SPEED_PERCENT", new FixedMetadataValue(RPGCore.getInstance(), speedPercent));
        p.setMetadata("STATUS_SPEED_EXPIRE", new FixedMetadataValue(RPGCore.getInstance(), expireTime));

        // Cập nhật tốc chạy ngay lập tức
        RPGPlayer rpgP = RPGCore.getInstance().getPlayerManager().getRPGPlayer(p.getUniqueId());
        if (rpgP != null) rpgP.updateMoveSpeed();

        // Lên lịch gỡ Buff
        new BukkitRunnable() {
            @Override
            public void run() {
                if (p.isOnline() && p.hasMetadata("STATUS_SPEED_EXPIRE")) {
                    long currentExpire = p.getMetadata("STATUS_SPEED_EXPIRE").get(0).asLong();
                    if (System.currentTimeMillis() >= currentExpire) {
                        p.removeMetadata("STATUS_SPEED_PERCENT", RPGCore.getInstance());
                        p.removeMetadata("STATUS_SPEED_EXPIRE", RPGCore.getInstance());
                        if (rpgP != null) rpgP.updateMoveSpeed(); // Phục hồi tốc độ
                    }
                }
            }
        }.runTaskLater(RPGCore.getInstance(), durationTicks);
    }
    // ==========================================
    // [HÀM MỚI]: MIỄN SÁT THƯƠNG RƠI TẠM THỜI (DÙNG CHO KỸ NĂNG NẢY/LƯỚT)
    // ==========================================
    public static void grantTemporarySafeFall(Player player, int durationTicks) {
        JavaPlugin core = RPGCore.getInstance();
        long now = System.currentTimeMillis();
        long currentExpire = player.hasMetadata("RPGCore_SafeFall_Expire")
                ? player.getMetadata("RPGCore_SafeFall_Expire").get(0).asLong() : 0L;
        long myExpire = Math.max(currentExpire, now + (durationTicks * 50L));

        player.setMetadata("RPGCore_SafeFall", new FixedMetadataValue(core, true));
        player.setMetadata("RPGCore_SafeFall_Expire", new FixedMetadataValue(core, myExpire));

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!player.isOnline() || !player.hasMetadata("RPGCore_SafeFall_Expire")) return;
                long latestExpire = player.getMetadata("RPGCore_SafeFall_Expire").get(0).asLong();
                if (myExpire >= latestExpire) {
                    player.setFallDistance(0f);
                    player.removeMetadata("RPGCore_SafeFall", core);
                    player.removeMetadata("RPGCore_SafeFall_Expire", core);
                }
            }
        }.runTaskLater(core, durationTicks);
    }

    public static void clearSlow(LivingEntity target) {
        if (target == null) return;
        RPGCore core = RPGCore.getInstance();

        // Chỉ gỡ JUMP_BOOST dạng khóa nhảy (amplifier 250 / >= 128 hoặc âm), tránh xóa nhầm buff nhảy thường
        PotionEffect jumpBoost = target.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (jumpBoost != null && (jumpBoost.getAmplifier() >= 128 || jumpBoost.getAmplifier() < 0)) {
            target.removePotionEffect(PotionEffectType.JUMP_BOOST);
        }

        if (target instanceof Player p) {
            boolean hadSlowMeta = p.hasMetadata("STATUS_SLOW_PERCENT") || p.hasMetadata("STATUS_SLOW_EXPIRE");
            p.removeMetadata("STATUS_SLOW_PERCENT", core);
            p.removeMetadata("STATUS_SLOW_EXPIRE", core);
            if (hadSlowMeta) {
                RPGPlayer rpgP = core.getPlayerManager().getRPGPlayer(p.getUniqueId());
                if (rpgP != null) rpgP.updateMoveSpeed();
            }
        } else {
            target.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }
}