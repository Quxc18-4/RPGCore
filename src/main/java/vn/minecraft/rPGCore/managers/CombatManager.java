package vn.minecraft.rPGCore.managers;

import org.bukkit.ChatColor;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class CombatManager {

    // ==========================================
    // HỆ THỐNG NGỮ CẢNH SÁT THƯƠNG (CHUẨN SOLID)
    // ==========================================
    public enum DamageFlag {
        IGNORE_DEFENSE, // Đã tính giảm giáp/kháng phép ở nguồn khác (pet, true damage...)
        UNAVOIDABLE,    // Không thể Né tránh / Đỡ đòn
        IGNORE_SHIELD,  // Bỏ qua khiên ảo (dùng cho skill tự hiến máu nếu cần)
        NO_THORNS       // Không kích hoạt phản sát thương (chống vòng lặp ping-pong)
    }

    public record DamageContext(LivingEntity attacker, EnumSet<DamageFlag> flags) {
        public DamageContext {
            flags = (flags == null) ? EnumSet.noneOf(DamageFlag.class) : EnumSet.copyOf(flags);
        }

        public boolean has(DamageFlag flag) {
            return flags.contains(flag);
        }

        public static DamageContext normal(LivingEntity attacker) {
            return new DamageContext(attacker, EnumSet.noneOf(DamageFlag.class));
        }

        public static DamageContext of(LivingEntity attacker, DamageFlag... flags) {
            EnumSet<DamageFlag> set = EnumSet.noneOf(DamageFlag.class);
            if (flags != null) {
                for (DamageFlag f : flags) {
                    if (f != null) set.add(f);
                }
            }
            return new DamageContext(attacker, set);
        }
    }

    // Stack theo UUID để an toàn khi sát thương gọi lồng nhau
    private static final Map<UUID, Deque<DamageContext>> activeDamageContexts = new HashMap<>();

    public static DamageContext getCurrentDamageContext(Player victim, LivingEntity fallbackAttacker) {
        if (victim == null) return DamageContext.normal(fallbackAttacker);
        Deque<DamageContext> stack = activeDamageContexts.get(victim.getUniqueId());
        if (stack != null && !stack.isEmpty()) {
            return stack.peek();
        }
        return DamageContext.normal(fallbackAttacker);
    }

    /**
     * Cửa duy nhất để Skill/Hệ thống gây sát thương lên Player mà vẫn đi qua
     * đầy đủ EntityDamageEvent -> calculateDamageTaken -> onFatalDamage (cứu mạng / Totem).
     */
    public static void applyDamageToPlayer(Player victim, double amount, DamageContext context) {
        if (victim == null || amount <= 0.0 || victim.isDead()) return;

        UUID id = victim.getUniqueId();
        Deque<DamageContext> stack = activeDamageContexts.computeIfAbsent(id, k -> new ArrayDeque<>());
        DamageContext ctx = (context != null) ? context : DamageContext.normal(null);
        stack.push(ctx);

        int prevNoDamageTicks = victim.getNoDamageTicks();
        int maxNoDamageTicks = victim.getMaximumNoDamageTicks();
        try {
            victim.setNoDamageTicks(0);
            if (ctx.attacker() != null) {
                victim.damage(amount, ctx.attacker());
            } else {
                victim.damage(amount);
            }
        } finally {
            stack.pop();
            if (stack.isEmpty()) {
                activeDamageContexts.remove(id);
            }
            // Không ghi đè nếu hiệu ứng cứu mạng vừa cấp I-frames dài hơn mức mặc định
            if (!victim.isDead() && victim.getNoDamageTicks() <= maxNoDamageTicks) {
                victim.setNoDamageTicks(prevNoDamageTicks);
            }
        }
    }

    public static double calculateDamage(Player attacker, RPGPlayer rpgPlayer, LivingEntity target, double dmgMultiplier, double extraArmorPen, boolean isMagic, boolean isCrossbow) {
        return calculateDamage(attacker, rpgPlayer, target, dmgMultiplier, extraArmorPen, 0.0, 0.0, isMagic, isCrossbow);
    }

    public static double calculateDamage(Player attacker, RPGPlayer rpgPlayer, LivingEntity target, double dmgMultiplier, double extraArmorPen, double extraCritRate, boolean isMagic, boolean isCrossbow) {
        return calculateDamage(attacker, rpgPlayer, target, dmgMultiplier, extraArmorPen, extraCritRate, 0.0, isMagic, isCrossbow);
    }

    public static double calculateDamage(Player attacker, RPGPlayer rpgPlayer, LivingEntity target, double dmgMultiplier, double extraArmorPen, double extraCritRate, double extraCritDamage, boolean isMagic, boolean isCrossbow) {

        Map<String, Double> combatStats = new HashMap<>(rpgPlayer.getTotalStatsMap());

        // Đưa các chỉ số bổ sung cơ bản từ Kỹ năng vào Map
        combatStats.put("Tỉ lệ chí mạng", combatStats.getOrDefault("Tỉ lệ chí mạng", 5.0) + extraCritRate);
        combatStats.put("Sát thương chí mạng", combatStats.getOrDefault("Sát thương chí mạng", 50.0) + extraCritDamage);
        // [ĐÃ SỬA]: Phân luồng Xuyên Giáp và Xuyên Kháng Phép rõ ràng
        if (isMagic) {
            combatStats.put("Tỉ lệ xuyên kháng phép", combatStats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0) + extraArmorPen);
        } else {
            combatStats.put("Tỉ lệ xuyên giáp", combatStats.getOrDefault("Tỉ lệ xuyên giáp", 0.0) + extraArmorPen);
        }

        // ==========================================
        // 2. [CHUẨN SOLID]: GỌI CLASS TỰ SỬA ĐỔI CHỈ SỐ LINH HOẠT
        // ==========================================
        if (rpgPlayer.getCurrentClass() != null) {
            rpgPlayer.getCurrentClass().applyDynamicCombatStats(attacker, target, combatStats);
        }

        // NỘI TẠI CLASS CHUYỂN HÓA CRIT & ÉP CAP VỀ MỨC GIỚI HẠN
        if (rpgPlayer.getCurrentClass() != null) {
            rpgPlayer.getCurrentClass().applyOffensivePassives(combatStats);
        }

        // Lấy lại dữ liệu "Thành phẩm" sau khi Class đã nhào nặn xong
        double finalCritRate = combatStats.getOrDefault("Tỉ lệ chí mạng", 5.0);
        double finalCritDamage = combatStats.getOrDefault("Sát thương chí mạng", 50.0);
        double finalArmorPen = combatStats.getOrDefault("Tỉ lệ xuyên giáp", 0.0);
        double finalMagicPen = combatStats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0);

        // ==========================================
        // 5. TÍNH TOÁN SÁT THƯƠNG THỰC TẾ
        // ==========================================
        double minDmg = combatStats.getOrDefault(isMagic ? "Sát thương phép thuật (Nhỏ nhất)" : "Sát thương vật lý (Nhỏ nhất)", 5.0);
        double maxDmg = combatStats.getOrDefault(isMagic ? "Sát thương phép thuật (Lớn nhất)" : "Sát thương vật lý (Lớn nhất)", 10.0);

        double rawDamage = minDmg + (Math.random() * (maxDmg - minDmg));
        if (isCrossbow) rawDamage *= 1.55;

        // Bạo kích
        boolean isCritical = false;
        if ((Math.random() * 100) <= finalCritRate) {
            isCritical = true;
            rawDamage *= (1.0 + (finalCritDamage / 100.0));
            target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 15, 0.5, 0.5, 0.5, 0.1);
            attacker.playSound(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.2f);
            // [SET 4] HUNTER: Tăng 15% Tốc chạy trong 3 giây (60 ticks) bằng Stats
            if (rpgPlayer.hasSetBonus("hunter", 4)) {
                StatusEffectManager.applySpeed(attacker, 60, 0.15);
            }
        }

        // [TRINKET]: SÁT THƯƠNG LÊN BOSS MYTHICMOBS
        double bossDamageBonus = combatStats.getOrDefault("Sát thương lên Boss", 0.0);
        if (bossDamageBonus > 0) {
            boolean isBoss = false;
            // NOTE DÀNH CHO BẠN: Có thể check thêm theo điều kiện của MythicMobs API ở đây
            if (target.hasMetadata("isBoss") || target.getCustomName() != null) {
                try {
                    if (io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager().isActiveMob(target.getUniqueId())) {
                        isBoss = true;
                    }
                } catch (Exception ignored) {}
            }
            if (isBoss) {
                dmgMultiplier *= (1.0 + (bossDamageBonus / 100.0));
            }
        }

        // [TRINKET]: BÓC TÁCH SÁT THƯƠNG CHUẨN (TRUE DAMAGE)
        double trueDamageRate = combatStats.getOrDefault("Sát thương chuẩn", 0.0);
        // [SET 4] SHATTERING: Cộng thẳng 10% Sát thương chuẩn
        if (rpgPlayer.hasSetBonus("shattering", 4)) {
            trueDamageRate += 10.0;
        }
        double trueDamagePortion = 0.0;
        if (trueDamageRate > 0) {
            trueDamagePortion = rawDamage * (trueDamageRate / 100.0); // Cắt 1 phần rawDamage ra
            rawDamage -= trueDamagePortion; // Phần còn lại (rawDamage) mới bị trừ Giáp
        }

        double targetDefense = 0;

        if (isMagic) {
            if (target instanceof Player) {
                RPGPlayer targetRpg = RPGCore.getInstance().getPlayerManager().getRPGPlayer(target.getUniqueId());
                if (targetRpg != null) targetDefense = targetRpg.getTotalStatsMap().getOrDefault("Kháng phép", 0.0);
            } else {
                // ĐỌC KHÁNG PHÉP CỦA QUÁI VẬT TỪ METADATA
                if (target.hasMetadata("RPG_Magic_Resist")) {
                    targetDefense = target.getMetadata("RPG_Magic_Resist").get(0).asDouble();
                }
            }
        } else {
            AttributeInstance armorAttr = target.getAttribute(Attribute.ARMOR);
            if (armorAttr != null) targetDefense = armorAttr.getValue();
        }

        // [LỚP 1 - CHUẨN SOLID]: Áp dụng Phá Giáp Toàn Cục TRƯỚC
        double totalReductionPct = 0.0;
        for (ICombatModifier modifier : combatModifiers) {
            if (isMagic) {
                totalReductionPct += modifier.getTargetMagicResistReductionPercentage(target);
            } else {
                totalReductionPct += modifier.getTargetArmorReductionPercentage(target);
            }
        }
        if (totalReductionPct > 0) {
            totalReductionPct = Math.min(1.0, totalReductionPct);
            targetDefense *= (1.0 - totalReductionPct);
        }

        // [LỚP 2]: Xuyên Giáp Cá Nhân Của Người Chơi Áp dụng SAU
        double penToUse = isMagic ? finalMagicPen : finalArmorPen;
        targetDefense *= (1.0 - (penToUse / 100.0));

        // ==========================================
        // [CÔNG THỨC MỚI]: Giảm sát thương theo tỉ lệ % (Áp dụng cho PvP / PvE)
        // ==========================================
        double defenseMultiplier = 100.0 / (100.0 + targetDefense);
        double reducedDamage = rawDamage * defenseMultiplier;

        // TÍNH SÁT THƯƠNG CUỐI CÙNG (Cộng lại phần True Damage đã bóc ra lúc nãy)
        double finalDamage = Math.max(1.0, (reducedDamage + trueDamagePortion) * dmgMultiplier);

        // [HOOK 6 - UNIVERSAL]: Gọi sự kiện Chí mạng cho Class hiện tại và ICombatModifier toàn cục
        if (isCritical && !attacker.hasMetadata("RPG_Crit_Hook_Lock")) {
            attacker.setMetadata("RPG_Crit_Hook_Lock", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), true));
            try {
                if (rpgPlayer.getCurrentClass() != null) {
                    rpgPlayer.getCurrentClass().onCriticalHit(attacker, rpgPlayer, target, isMagic, finalDamage);
                }
                for (ICombatModifier modifier : combatModifiers) {
                    modifier.onCriticalHit(attacker, rpgPlayer, target, isMagic, finalDamage);
                }
            } finally {
                attacker.removeMetadata("RPG_Crit_Hook_Lock", RPGCore.getInstance());
            }
        }

        // Code Dummy Test
        if (target.getCustomName() != null && ChatColor.stripColor(target.getCustomName()).contains("Dummy")) {
            int currentStacks = attacker.hasMetadata("Assassin_KillingIntent_SubStacks") ? attacker.getMetadata("Assassin_KillingIntent_SubStacks").get(0).asInt() / 3 : 0;
            attacker.sendMessage("§e§l[DUMMY] §8[Stack Sát Ý: " + currentStacks + "] §fSát thương: §c" + String.format("%.1f", finalDamage) + " ⚔");

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (target.isValid() && !target.isDead()) {
                        AttributeInstance maxHp = target.getAttribute(Attribute.MAX_HEALTH);
                        if (maxHp != null) target.setHealth(maxHp.getValue());
                        target.setFireTicks(0);
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), 1L);
        }

        return finalDamage;
    }

    // Overload tương thích ngược: tự động lấy DamageContext đang active (nếu có)
    public static double calculateDamageTaken(Player victim, RPGPlayer rpgVictim, LivingEntity attacker, double incomingDamage) {
        return calculateDamageTaken(victim, rpgVictim, incomingDamage, getCurrentDamageContext(victim, attacker));
    }

    public static double calculateDamageTaken(Player victim, RPGPlayer rpgVictim, double incomingDamage, DamageContext ctx) {
        DamageContext safeCtx = (ctx != null) ? ctx : DamageContext.normal(null);
        LivingEntity attacker = safeCtx.attacker();
        Map<String, Double> totalStats = rpgVictim.getTotalStatsMap();

        // ==========================================
        // LỚP 0: NÉ TRÁNH (Dodge)
        // ==========================================
        if (!safeCtx.has(DamageFlag.UNAVOIDABLE)) {
            double dodgeRate = totalStats.getOrDefault("Tỉ lệ né tránh", 0.0);
            if (dodgeRate > 0 && (Math.random() * 100) <= dodgeRate) {
                victim.getWorld().spawnParticle(Particle.CLOUD, victim.getLocation().add(0, 1, 0), 10, 0.3, 0.3, 0.3, 0.1);
                victim.playSound(victim.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 2.0f);
                victim.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§a§l[NÉ THÀNH CÔNG]"));
                return 0.0;
            }
        }

        // LƯU Ý: Sát thương incomingDamage truyền vào đây ĐÃ ĐƯỢC RPGClass trừ Giáp và Miễn thương (trừ khi có IGNORE_DEFENSE)!
        double finalDamage = incomingDamage;

        // ==========================================
        // LỚP 3: ĐỠ ĐÒN (Chỉ số tĩnh từ Trang bị/Vũ khí)
        // ==========================================
        if (!safeCtx.has(DamageFlag.UNAVOIDABLE)) {
            double blockRate = totalStats.getOrDefault("Tỉ lệ đỡ đòn", 0.0);
            if (blockRate > 0 && (Math.random() * 100) <= blockRate) {
                victim.getWorld().spawnParticle(Particle.ITEM, victim.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.1, new org.bukkit.inventory.ItemStack(org.bukkit.Material.SHIELD));
                victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1.0f, 1.0f);
                finalDamage *= 0.7; // Giảm 30% sát thương
                victim.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§9§l[ĐỠ ĐÒN: -30% SÁT THƯƠNG]"));
            }
        }

        // ==========================================
        // LỚP 4: [CHUẨN SOLID] HỆ THỐNG KHIÊN ẢO DÙNG CHUNG (Absorption)
        // ==========================================
        if (!safeCtx.has(DamageFlag.IGNORE_SHIELD)
                && victim.hasMetadata("RPG_Absorption_Shield")
                && !victim.getMetadata("RPG_Absorption_Shield").isEmpty()) {
            double currentShield = victim.getMetadata("RPG_Absorption_Shield").get(0).asDouble();

            if (currentShield > 0) {
                if (finalDamage <= currentShield) {
                    currentShield -= finalDamage;
                    finalDamage = 0;
                    victim.setMetadata("RPG_Absorption_Shield", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), currentShield));
                } else {
                    finalDamage -= currentShield;
                    victim.removeMetadata("RPG_Absorption_Shield", RPGCore.getInstance());

                    // Cập nhật lại UI ngay lập tức khi giáp vỡ (Tránh đợi 1 giây của RegenTask)
                    victim.setAbsorptionAmount(0);
                    victim.removePotionEffect(org.bukkit.potion.PotionEffectType.ABSORPTION);

                    victim.playSound(victim.getLocation(), Sound.ITEM_SHIELD_BREAK, 1.0f, 1.2f);
                }
            }
        }

        // ==========================================
        // [SET 4] ARMORED: CHẶN ĐÒN SÁT THƯƠNG CHÍ TỬ (Hồi chiêu 30s)
        // ==========================================
        if (finalDamage >= victim.getHealth() && rpgVictim.hasSetBonus("armored", 4)) {
            long lastTrigger = victim.hasMetadata("Armored_Cooldown") ? victim.getMetadata("Armored_Cooldown").get(0).asLong() : 0;
            if (System.currentTimeMillis() - lastTrigger >= 30000) { // 30.000 ms = 30s
                finalDamage = 0; // Hủy hoàn toàn sát thương kết liễu
                victim.setMetadata("Armored_Cooldown", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), System.currentTimeMillis()));

                victim.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, victim.getLocation().add(0, 1, 0), 40, 0.5, 0.5, 0.5, 0.1);
                victim.playSound(victim.getLocation(), Sound.ITEM_TOTEM_USE, 0.6f, 1.2f);
                victim.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText("§6§l[ÁO GIÁP THẦN CHẶN ĐÒN]"));
            }
        }

        // ==========================================
        // [TRINKET]: PHẢN SÁT THƯƠNG (THORNS) - CAP THEO % MÁU MAX
        // ==========================================
        if (!safeCtx.has(DamageFlag.NO_THORNS)) {
            double thornsRate = totalStats.getOrDefault("Phản sát thương", 0.0);
            if (thornsRate > 0 && finalDamage > 0 && attacker != null && !attacker.hasMetadata("Damage_From_Thorns")) {
                double rawThornsDmg = finalDamage * (thornsRate / 100.0);

                // Giới hạn (Cap) lượng sát thương phản = 10% Máu tối đa của bản thân
                double maxThornsCap = rpgVictim.getTotalMaxHealth() * 0.10;
                double actualThornsDmg = Math.min(rawThornsDmg, maxThornsCap);

                if (actualThornsDmg > 0) {
                    // Đánh dấu để tránh vòng lặp Phản Đòn vô tận (Ping-pong)
                    attacker.setMetadata("Damage_From_Thorns", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), true));
                    try {
                        attacker.damage(actualThornsDmg, victim);
                    } finally {
                        attacker.removeMetadata("Damage_From_Thorns", RPGCore.getInstance());
                    }

                    victim.getWorld().spawnParticle(Particle.ENCHANTED_HIT, victim.getLocation().add(0, 1, 0), 10, 0.5, 0.5, 0.5, 0.1);
                }
            }
        }

        return finalDamage;
    }

    // ==========================================
    // MÁY ÉP HÚT MÁU 12 TẦNG (12-TIER LIFESTEAL COMPRESSOR)
    // Thêm tham số boolean isSkill vào cuối
    // ==========================================
    public static void applyLifeSteal(Player attacker, RPGPlayer rpgPlayer, double damageDealt, double extraLifeStealPct, boolean isMagic, boolean isSkill) {
        // [CHUẨN SOLID]: Tôn trọng hệ thống Vết Thương Sâu
        if (StatusEffectManager.isHealingBlocked(attacker)) return;

        double finalExtraLifesteal = extraLifeStealPct;

        if (rpgPlayer.getCurrentClass() != null) {
            finalExtraLifesteal += rpgPlayer.getCurrentClass().getDynamicLifeSteal(attacker, rpgPlayer);
        }

        Map<String, Double> totalStats = rpgPlayer.getTotalStatsMap();
        String stealType = isMagic ? "Tỉ lệ hút máu phép" : "Tỉ lệ hút máu";
        double totalLifeSteal = totalStats.getOrDefault(stealType, 0.0) + finalExtraLifesteal;

        if (totalLifeSteal <= 0) return;

        double effectiveDamage = 0;
        double remaining = damageDealt;

        // Mảng 11 mốc đầu (Đạt đỉnh 1 Triệu sát thương)
        double[][] tiers = {
                {2000, 1.00},   // Mốc 1: 0 - 2k
                {3000, 0.85},   // Mốc 2: 2k - 5k (Size: 3k)
                {5000, 0.70},   // Mốc 3: 5k - 10k (Size: 5k)
                {10000, 0.55},  // Mốc 4: 10k - 20k (Size: 10k)
                {20000, 0.40},  // Mốc 5: 20k - 40k (Size: 20k)
                {30000, 0.25},  // Mốc 6: 40k - 70k (Size: 30k)
                {50000, 0.15},  // Mốc 7: 70k - 120k (Size: 50k)
                {80000, 0.10},  // Mốc 8: 120k - 200k (Size: 80k)
                {150000, 0.06}, // Mốc 9: 200k - 350k (Size: 150k)
                {250000, 0.03}, // Mốc 10: 350k - 600k (Size: 250k)
                {400000, 0.01}  // Mốc 11: 600k - 1M (Size: 400k)
        };

        for (double[] tier : tiers) {
            if (remaining <= 0) break;
            double chunk = Math.min(remaining, tier[0]);
            effectiveDamage += chunk * tier[1];
            remaining -= chunk;
        }

        // Mốc 12: Trên 1 Triệu sát thương
        if (remaining > 0) {
            effectiveDamage += remaining * 0.002; // Chỉ còn 0.2%
        }

        double theoreticalHeal = effectiveDamage * (totalLifeSteal / 100.0);

        // Kỹ năng bị bóp nghẹt chỉ còn 10% hiệu suất
        if (isSkill) theoreticalHeal *= 0.10;

        if (theoreticalHeal <= 0) return;

        // CỘNG DỒN VÀO HỒ CHỨA MÁU (POOL) THAY VÌ HỒI TRỰC TIẾP
        double currentPool = 0.0;
        if (attacker.hasMetadata("Lifesteal_Pool")) {
            currentPool = attacker.getMetadata("Lifesteal_Pool").get(0).asDouble();
        }
        attacker.setMetadata("Lifesteal_Pool", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), currentPool + theoreticalHeal));
    }

    // ==========================================
    // HỆ THỐNG GÂY SÁT THƯƠNG KỸ NĂNG (DÙNG CHUNG CHO MỌI CLASS)
    // ==========================================
    public static void applySkillDamage(Player attacker, LivingEntity target, double finalDamage) {
        target.setNoDamageTicks(0);
        attacker.setMetadata("Skill_Damage_Lock", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), true));
        target.damage(finalDamage, attacker);
        attacker.removeMetadata("Skill_Damage_Lock", RPGCore.getInstance());

        // ==========================================
        // [CẢM BIẾN GIAO TRANH SỐ 1]: KỸ NĂNG & THÚ TRIỆU HỒI
        // ==========================================
        RPGPlayer rpgAttacker = RPGCore.getInstance().getPlayerManager().getRPGPlayer(attacker.getUniqueId());
        if (rpgAttacker != null) {
            // Chỉ cần Kỹ năng hoặc Đệ tử gây sát thương -> Bật đồng hồ cho Chủ nhân!
            rpgAttacker.setInCombat();
            applyLifeSteal(attacker, rpgAttacker, finalDamage, 0.0, false, true);
        }

        // Bật đồng hồ cho Nạn nhân (Nếu nạn nhân là Player)
        if (target instanceof Player) {
            RPGPlayer rpgVictim = RPGCore.getInstance().getPlayerManager().getRPGPlayer(target.getUniqueId());
            if (rpgVictim != null) {
                rpgVictim.setInCombat();
            }
        }
    }

    // ==========================================
    // HỆ THỐNG TÍNH TOÁN SÁT THƯƠNG CHO THÚ TRIỆU HỒI
    // ==========================================
    public static double calculatePetDamage(Player owner, RPGPlayer rpgOwner, org.bukkit.entity.Entity pet, LivingEntity target, double eventDamage) {
        return calculatePetDamage(owner, rpgOwner, pet, target, eventDamage, -1.0);
    }

    public static double calculatePetDamage(Player owner, RPGPlayer rpgOwner, org.bukkit.entity.Entity pet, LivingEntity target, double eventDamage, double explicitSkillMultiplier) {
        // 1. LẤY THÔNG TIN PROFILE
        String petType = pet.hasMetadata("Pet_Type") ? pet.getMetadata("Pet_Type").get(0).asString() : "Unknown";
        vn.minecraft.rPGCore.skills.summoner.pets.IPetProfile profile = vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager.getProfile(petType);
        int skillLevel = pet.hasMetadata("Summon_Level") ? pet.getMetadata("Summon_Level").get(0).asInt() : 1;

        if (profile == null) return 1.0;

        Map<String, Double> playerStats = rpgOwner.getTotalStatsMap();

        // 2. TÍNH TOÁN SÁT THƯƠNG GỐC THEO PROFILE (mặc định 0.0 để lướt sang tay không không bị tăng ảo)
        double minMagic = playerStats.getOrDefault("Sát thương phép thuật (Nhỏ nhất)", 1.0);
        double maxMagic = playerStats.getOrDefault("Sát thương phép thuật (Lớn nhất)", 1.0);
        double avgMasterDamage = (minMagic + maxMagic) / 2.0;

        double flatBase = profile.getBaseFlatDamage(skillLevel);
        double scaling = profile.getWeaponScaling(skillLevel);
        double finalBasePetDamage = flatBase + (avgMasterDamage * scaling);

        // Áp dụng Bội số Dung hợp (Nếu có)
        if (pet.hasMetadata("Fusion_Multiplier")) {
            finalBasePetDamage *= pet.getMetadata("Fusion_Multiplier").get(0).asDouble();
        }

        // Lưu Snapshot lại cho hàm onDeath nổ
        pet.setMetadata("Base_Damage_Snapshot", new org.bukkit.metadata.FixedMetadataValue(RPGCore.getInstance(), finalBasePetDamage));

        // 3. XỬ LÝ KỸ NĂNG VÀ PHÂN LOẠI
        boolean isMagicPet = profile.isMagicDamage();
        double skillMultiplier = (explicitSkillMultiplier >= 0.0)
                ? explicitSkillMultiplier
                : profile.onAttack(owner, (LivingEntity) pet, target, finalBasePetDamage);

        // 4. ĐẾM THÚ VÀ CHIA SẺ SUB-STATS
        int petCount = 0;
        for (org.bukkit.entity.Entity e : owner.getNearbyEntities(30, 20, 30)) {
            if (e.hasMetadata("Summoner_Pet") && e.getMetadata("Summoner_Pet").get(0).asString().equals(owner.getUniqueId().toString())) {
                petCount++;
            }
        }
        petCount = Math.max(1, petCount);

        // ==========================================
        // [CHUẨN SOLID] 4.5. LẤY CHỈ SỐ ĐỘNG CHO ĐỆ TỬ TỪ CLASS
        // ==========================================
        Map<String, Double> petDynamicStats = new HashMap<>();
        if (rpgOwner.getCurrentClass() != null) {
            rpgOwner.getCurrentClass().applyPetDynamicStats(owner, rpgOwner, pet, petDynamicStats);
        }

        double resonanceDmgBonus = petDynamicStats.getOrDefault("DamageMultiplier", 0.0);
        double resonancePen = petDynamicStats.getOrDefault("ArmorPen", 0.0);
        double resonanceLifesteal = petDynamicStats.getOrDefault("Lifesteal", 0.0);
        double resonanceHealOnHit = petDynamicStats.getOrDefault("HealOnHit", 0.0);
        double resonanceBurnChance = petDynamicStats.getOrDefault("BurnChance", 0.0);
        double resonanceSlowChance = petDynamicStats.getOrDefault("SlowChance", 0.0);

        double petArmorPen = 0.0;
        double petMagicPen = 0.0;
        double petLifeSteal = 0.0;

        if (isMagicPet) {
            double shareFactor = 0.5 / petCount;
            petMagicPen = (playerStats.getOrDefault("Tỉ lệ xuyên kháng phép", 0.0) * shareFactor) + resonancePen;
            petLifeSteal = (playerStats.getOrDefault("Tỉ lệ hút máu phép", 0.0) * shareFactor) + resonanceLifesteal;
        } else {
            double shareFactor = 1.0 / petCount;
            petArmorPen = (playerStats.getOrDefault("Tỉ lệ xuyên giáp", 0.0) * shareFactor) + resonancePen;
            petLifeSteal = (playerStats.getOrDefault("Tỉ lệ hút máu", 0.0) * shareFactor) + resonanceLifesteal;
        }

        // 5. NỘI TẠI, MARK ROI (+30%, kiểm tra hạn 5s) VÀ CHÍ MẠNG
        double summonDmgBonusPct = playerStats.getOrDefault("Sát thương Triệu hồi", 0.0);

        // [CỘNG HƯỞNG]: Nhồi Buff Sát Thương (Attacker) vào Hệ số tổng
        double rpgMultiplier = 1.0 + (summonDmgBonusPct / 100.0) + resonanceDmgBonus;

        String markKey = "Summoner_Mark_" + owner.getUniqueId().toString();
        boolean hasMark = false;
        if (target.hasMetadata(markKey) && !target.getMetadata(markKey).isEmpty()) {
            long markExpire = target.getMetadata(markKey).get(0).asLong();
            if (System.currentTimeMillis() < markExpire) {
                hasMark = true;
            } else {
                target.removeMetadata(markKey, RPGCore.getInstance());
            }
        }
        if (hasMark) rpgMultiplier *= 1.3;

        double rawDamage = finalBasePetDamage * skillMultiplier * rpgMultiplier;

        double critRate = playerStats.getOrDefault("Tỉ lệ chí mạng", 5.0) * (1.0 / petCount);
        double critDamage = playerStats.getOrDefault("Sát thương chí mạng", 50.0);
        if ((Math.random() * 100) <= critRate) {
            rawDamage *= (1.0 + (critDamage / 100.0));
            target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 15, 0.5, 0.5, 0.5, 0.1);
            owner.playSound(owner.getLocation(), Sound.ENTITY_WOLF_GROWL, 0.5f, 1.5f);
        }

        // 6. TRỪ PHÒNG THỦ VÀ PHÁ GIÁP
        double targetDefense = 0;
        if (isMagicPet) {
            if (target instanceof Player) {
                RPGPlayer targetRpg = RPGCore.getInstance().getPlayerManager().getRPGPlayer(target.getUniqueId());
                if (targetRpg != null) targetDefense = targetRpg.getTotalStatsMap().getOrDefault("Kháng phép", 0.0);
            } else {
                // ĐỌC KHÁNG PHÉP CỦA QUÁI VẬT TỪ METADATA
                if (target.hasMetadata("RPG_Magic_Resist")) {
                    targetDefense = target.getMetadata("RPG_Magic_Resist").get(0).asDouble();
                }
            }
        } else {
            AttributeInstance armorAttr = target.getAttribute(Attribute.ARMOR);
            if (armorAttr != null) targetDefense = armorAttr.getValue();
        }

        // [LỚP 1 - CHUẨN SOLID]: Áp dụng Phá Giáp Toàn Cục TRƯỚC
        double totalReductionPct = 0.0;
        for (ICombatModifier modifier : combatModifiers) {
            if (isMagicPet) {
                totalReductionPct += modifier.getTargetMagicResistReductionPercentage(target);
            } else {
                totalReductionPct += modifier.getTargetArmorReductionPercentage(target);
            }
        }
        if (totalReductionPct > 0) {
            totalReductionPct = Math.min(1.0, totalReductionPct);
            targetDefense *= (1.0 - totalReductionPct);
        }

        // [LỚP 2]: Xuyên Giáp Cá Nhân Của Pet Áp dụng SAU
        double penToUse = isMagicPet ? petMagicPen : petArmorPen;
        targetDefense *= (1.0 - (penToUse / 100.0));

        // ==========================================
        // [CÔNG THỨC MỚI]: Giảm sát thương theo tỉ lệ % cho Đệ Tử
        // ==========================================
        double defenseMultiplier = 100.0 / (100.0 + targetDefense);
        double reducedDamage = rawDamage * defenseMultiplier;

        // Tính sát thương cuối cùng
        double finalDamage = Math.max(1.0, reducedDamage);

        // ==========================================
        // 7. HÚT MÁU CHÉO & HIỆU ỨNG ĐÒN ĐÁNH (CỘNG HƯỞNG)
        // ==========================================
        double totalHeal = 0.0;
        if (petLifeSteal > 0) {
            totalHeal += finalDamage * (petLifeSteal / 100.0);
        }
        if (resonanceHealOnHit > 0) {
            totalHeal += resonanceHealOnHit; // Hồi máu chuẩn từ hệ Light
        }

        // [CỘNG HƯỞNG]: Hiệu ứng Nguyên Tố (Thiêu Đốt, Làm Chậm)
        if (resonanceBurnChance > 0 && (Math.random() * 100) <= resonanceBurnChance) {
            target.setFireTicks(60); // Đốt 3s
        }
        if (resonanceSlowChance > 0 && (Math.random() * 100) <= resonanceSlowChance) {
            StatusEffectManager.applyEffect(target, org.bukkit.potion.PotionEffectType.SLOWNESS, 40, 1);
        }

        if (totalHeal > 0 && !StatusEffectManager.isHealingBlocked(owner)) {
            AttributeInstance maxHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
            if (maxHpAttr != null) {
                owner.setHealth(Math.min(maxHpAttr.getValue(), owner.getHealth() + totalHeal));
                owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 2, 0), 1, 0.3, 0.3, 0.3, 0);
            }
        }

        // 8. KIỂM TRA & XỬ LÝ DUMMY (Báo DMG + Bất tử Dummy)
        if (target.getCustomName() != null && ChatColor.stripColor(target.getCustomName()).contains("Dummy")) {
            String petNameRaw = pet.getCustomName() != null ? ChatColor.stripColor(pet.getCustomName()).replaceAll("\\[.*?\\]", "").trim() : "Linh Lang";
            String prefix = hasMark ? "§d[" + petNameRaw + " - Cuồng Nộ]" : "§b[" + petNameRaw + "]";

            String skillName = "";
            if (skillMultiplier > 1.0) {
                if (skillMultiplier >= 2.0) skillName = " §e[Sét]";
                else skillName = " §6[Đuôi]";
            } else if (skillMultiplier < 0.99) {
                skillName = " §7[" + (int) Math.round(skillMultiplier * 100.0) + "%]";
            }

            owner.sendMessage("§e§l[DUMMY] " + prefix + skillName + " §fSát thương: §c" + String.format("%.1f", finalDamage) + " ⚔");

            new BukkitRunnable() {
                @Override
                public void run() {
                    if (target.isValid() && !target.isDead()) {
                        AttributeInstance maxHp = target.getAttribute(Attribute.MAX_HEALTH);
                        if (maxHp != null) target.setHealth(maxHp.getValue());
                        target.setFireTicks(0);
                    }
                }
            }.runTaskLater(RPGCore.getInstance(), 1L);
        }

        return finalDamage;
    }

    public static boolean canTarget(Player attacker, org.bukkit.entity.Entity victim) {
        if (attacker == null || victim == null) return false;
        if (attacker.equals(victim)) return false; // Không tự đánh mình

        Player victimOwner = null;

        // 1. Nếu mục tiêu là Người chơi
        if (victim instanceof Player) {
            victimOwner = (Player) victim;
        }
        // 2. Nếu mục tiêu là Thú triệu hồi
        else if (victim.hasMetadata("Summoner_Pet")) {
            try {
                // [FIX LỖI CONSOLE]: Kiểm tra list rỗng trước khi get(0)
                if (victim.getMetadata("Summoner_Pet").isEmpty()) return true;

                String ownerId = victim.getMetadata("Summoner_Pet").get(0).asString();

                // KHÔNG đánh thú của chính mình
                if (ownerId.equals(attacker.getUniqueId().toString())) {
                    return false;
                }
                victimOwner = org.bukkit.Bukkit.getPlayer(UUID.fromString(ownerId));
            } catch (Exception ignored) {}
        }

        // 3. Nếu mục tiêu CÓ CHỦ (Là người chơi khác hoặc Thú của họ) -> Check Guild
        if (victimOwner != null && victimOwner.isOnline()) {

            // ==========================================
            // [TÍCH HỢP API RPGGUILD CỦA BẠN VÀO ĐÂY]
            // boolean isSameGuild = RPGGuildAPI.isSameGuild(attacker, victimOwner);
            // if (isSameGuild) return false;
            // ==========================================
            for (IAllyChecker checker : allyCheckers) {
                if (checker.isAlly(attacker, victimOwner)) {
                    return false; // Nếu 1 trong các plugin (Guild/Party) bảo là Đồng Minh -> Cấm đánh!
                }
            }

            return true; // Khác Guild -> Cho phép tàn sát
        }

        // 4. Nếu là quái vật hoang dã bình thường
        return true;
    }

    // ==========================================
    // [HỆ THỐNG HOOK ĐỒNG MINH - DECOUPLED API]
    // ==========================================
    public interface IAllyChecker {
        boolean isAlly(Player p1, Player p2);
    }

    public static final java.util.List<IAllyChecker> allyCheckers = new java.util.ArrayList<>();

    // Các Plugin con (Party, Guild) sẽ gọi hàm này để đăng ký logic của họ vào đây
    public static void registerAllyChecker(IAllyChecker checker) {
        allyCheckers.add(checker);
    }

    // ==========================================
    // [HỆ THỐNG HOOK BUFF/DEBUFF SÁT THƯƠNG]
    // ==========================================
    public interface ICombatModifier {
        // Kích hoạt khi đòn đánh hoặc kỹ năng của Player gây Chí mạng (cho Set đồ, Trinket, Skill dùng chung)
        default void onCriticalHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, boolean isMagic, double finalDamage) {}
        // Trả về lượng % sát thương GÂY RA cộng thêm (VD: +0.2 là tăng 20%)
        default double getOutgoingDamageModifier(LivingEntity attacker, LivingEntity victim) { return 0.0; }

        // Trả về lượng % sát thương NHẬN VÀO được giảm (VD: 0.15 là giảm 15%)
        default double getIncomingDamageReduction(LivingEntity victim, LivingEntity attacker) { return 0.0; }

        // [CHUẨN SOLID]: Tách bạch Phá Giáp (Vật lý) và Phân Rã (Phép thuật)
        default double getTargetArmorReductionPercentage(LivingEntity target) { return 0.0; }
        default double getTargetMagicResistReductionPercentage(LivingEntity target) { return 0.0; }
    }

    public static final java.util.List<ICombatModifier> combatModifiers = new java.util.ArrayList<>();

    // Các Kỹ năng (Skill) sẽ tự gọi hàm này để đăng ký Buff của nó vào Core
    public static void registerCombatModifier(ICombatModifier modifier) {
        combatModifiers.add(modifier);
    }

    // ==========================================
    // 2. [HỆ THỐNG HOOK CHỈ SỐ TĨNH]
    // ==========================================
    public interface IStatModifier {
        void applyBonusStats(Player player, Map<String, Double> stats);
    }
    public static final java.util.List<IStatModifier> statModifiers = new java.util.ArrayList<>();
    public static void registerStatModifier(IStatModifier modifier) {
        statModifiers.add(modifier);
    }
}