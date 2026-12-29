package vn.minecraft.rPGCore.classes.impl;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.List;
import java.util.Map;

public class AssassinClass extends RPGClass {

    private static final String META_STEALTH = "Assassin_Stealth";
    private static final String META_SMOKE_BOMB = "Assassin_Smoke_Bomb_Active";
    private static final String META_BASIC_STEALTH_ATK = "Basic_Stealth_Attack";
    private static final String META_BACKSTAB = "DoubleSlash_Backstab";
    private static final String META_KI_ACTIVE = "Assassin_KillingIntent_Active";
    private static final String META_KI_SUBSTACKS = "Assassin_KillingIntent_SubStacks";
    private static final String META_KI_LEVEL = "Assassin_KillingIntent_Level";
    private static final String META_BLOODLUST = "Assassin_Bloodlust_Value";

    private BukkitTask passiveStealthTask;

    public AssassinClass(String id, String displayName, Material icon, List<String> description,
                         double maxHealth, double maxResource, ResourceType resourceType,
                         double regenRate, boolean isEnchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, isEnchanted);
        startPassiveStealthTask(RPGCore.getInstance());
    }

    private void clearKillingIntent(Player player, RPGCore core) {
        if (player == null || core == null) return;
        player.removeMetadata(META_KI_ACTIVE, core);
        player.removeMetadata(META_KI_SUBSTACKS, core);
        player.removeMetadata(META_KI_LEVEL, core);
    }

    private boolean isKillingIntentExpired(Player player, RPGCore core) {
        if (player == null || core == null) return true;
        if (!player.hasMetadata(META_KI_ACTIVE) || player.getMetadata(META_KI_ACTIVE).isEmpty()) {
            if (player.hasMetadata(META_KI_SUBSTACKS) || player.hasMetadata(META_KI_LEVEL)) {
                clearKillingIntent(player, core);
            }
            return true;
        }
        long expire = player.getMetadata(META_KI_ACTIVE).get(0).asLong();
        if (System.currentTimeMillis() > expire) {
            clearKillingIntent(player, core);
            return true;
        }
        return false;
    }

    private void revealFromStealth(Player player, RPGCore core) {
        if (player == null || core == null) return;
        if (player.hasMetadata(META_STEALTH)) {
            player.removeMetadata(META_STEALTH, core);
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!p.equals(player)) {
                    p.showPlayer(core, player);
                }
            }
        }
        player.removeMetadata(META_SMOKE_BOMB, core);
    }

    private void cleanupTransientState(Player player) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || core == null) return;
        revealFromStealth(player, core);
        player.removeMetadata(META_BASIC_STEALTH_ATK, core);
        player.removeMetadata(META_BACKSTAB, core);
        player.removeMetadata(META_BLOODLUST, core);
        clearKillingIntent(player, core);
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (stats == null) return;
        double currentCrit = stats.getOrDefault("Tỉ lệ chí mạng", 5.0);
        stats.put("Tỉ lệ chí mạng", currentCrit + 15.0);
        super.applyPassiveBonusStats(rpgPlayer, stats);
    }

    @Override
    protected void processCrit(Map<String, Double> combatStats, double critRate) {
        if (combatStats == null) return;
        double safeCrit = Double.isFinite(critRate) ? Math.max(0.0, critRate) : 5.0;
        // LOGIC CHUYỂN HÓA DƯ THỪA CHUẨN MỰC
        if (safeCrit > 100.0) {
            double excess = safeCrit - 100.0;
            double currentCritDmg = combatStats.getOrDefault("Sát thương chí mạng", 50.0);
            combatStats.put("Sát thương chí mạng", currentCritDmg + (excess * 2.0));
            combatStats.put("Tỉ lệ chí mạng", 100.0);
        } else {
            combatStats.put("Tỉ lệ chí mạng", safeCrit);
        }
    }

    @Override
    public double onMeleeHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, double rawDamage) {
        RPGCore core = RPGCore.getInstance();
        if (attacker != null && core != null && attacker.hasMetadata(META_STEALTH)) {
            revealFromStealth(attacker, core);
            attacker.sendMessage("§c§l[!] Đòn đánh bất ngờ! Hiện hình!");

            // Gắn cờ để CombatManager tự bù % Crit cho đủ 100%
            attacker.setMetadata(META_BASIC_STEALTH_ATK, new FixedMetadataValue(core, true));

            if (target != null) {
                attacker.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 20);
            }
            attacker.playSound(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.0f, 1.0f);
        }
        return rawDamage;
    }

    @Override
    public void onAttackLanded(Player attacker, LivingEntity target) {
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || core == null) return;

        // TÍCH LŨY STACK SÁT Ý LĨNH VỰC (Cơ chế 1/3 Stack)
        if (!isKillingIntentExpired(attacker, core)) {
            int subStacks = (attacker.hasMetadata(META_KI_SUBSTACKS) && !attacker.getMetadata(META_KI_SUBSTACKS).isEmpty())
                    ? Math.max(0, attacker.getMetadata(META_KI_SUBSTACKS).get(0).asInt())
                    : 0;

            if (subStacks < 30) {
                subStacks++;
                attacker.setMetadata(META_KI_SUBSTACKS, new FixedMetadataValue(core, subStacks));

                int realStacks = subStacks / 3;
                if (subStacks % 3 == 0) {
                    attacker.playSound(attacker.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.0f + (realStacks * 0.1f));
                }

                if (subStacks < 30) {
                    attacker.setMetadata(META_KI_ACTIVE, new FixedMetadataValue(core, System.currentTimeMillis() + 7000L));
                } else {
                    int kiLevel = (attacker.hasMetadata(META_KI_LEVEL) && !attacker.getMetadata(META_KI_LEVEL).isEmpty())
                            ? attacker.getMetadata(META_KI_LEVEL).get(0).asInt()
                            : 1;
                    long maxDur = (10 + kiLevel) * 1000L;
                    attacker.setMetadata(META_KI_ACTIVE, new FixedMetadataValue(core, System.currentTimeMillis() + maxDur));
                    attacker.sendMessage("§4§l[!] TỤ SÁT Ý TỐI ĐA! (Cuồng nộ trong " + (10 + kiLevel) + "s)");
                }
            }
        }
    }

    @Override
    public void applyDynamicCombatStats(Player attacker, LivingEntity target, Map<String, Double> combatStats) {
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || combatStats == null || core == null) return;

        // 1. TÀNG HÌNH ĐỘT KÍCH (Bù Crit cho đủ 100%)
        if (attacker.hasMetadata(META_BASIC_STEALTH_ATK)) {
            attacker.removeMetadata(META_BASIC_STEALTH_ATK, core);
            double currentBaseCrit = combatStats.getOrDefault("Tỉ lệ chí mạng", 5.0);
            if (currentBaseCrit < 100.0) {
                combatStats.put("Tỉ lệ chí mạng", 100.0);
            }
        }

        // 2. SONG ĐAO ĐOẠT MỆNH (Đâm lén +30% Crit) - không xóa ở đây vì AoE quét nhiều mục tiêu
        if (attacker.hasMetadata(META_BACKSTAB)) {
            combatStats.put("Tỉ lệ chí mạng", combatStats.getOrDefault("Tỉ lệ chí mạng", 5.0) + 30.0);
        }

        // 3. SÁT Ý LĨNH VỰC (Kiểm tra hạn trước khi cộng dồn Crit Rate & Crit Dmg)
        if (!isKillingIntentExpired(attacker, core)
                && attacker.hasMetadata(META_KI_SUBSTACKS)
                && !attacker.getMetadata(META_KI_SUBSTACKS).isEmpty()) {
            int subStacks = Math.max(0, attacker.getMetadata(META_KI_SUBSTACKS).get(0).asInt());
            int realStacks = subStacks / 3;
            int level = (attacker.hasMetadata(META_KI_LEVEL) && !attacker.getMetadata(META_KI_LEVEL).isEmpty())
                    ? attacker.getMetadata(META_KI_LEVEL).get(0).asInt()
                    : 1;

            double currentCrit = combatStats.getOrDefault("Tỉ lệ chí mạng", 5.0);
            double currentCritDmg = combatStats.getOrDefault("Sát thương chí mạng", 50.0);

            combatStats.put("Tỉ lệ chí mạng", currentCrit + (realStacks * (0.5 + (level * 0.4))));
            combatStats.put("Sát thương chí mạng", currentCritDmg + (realStacks * (1.0 + (level * 1.0))));
        }
    }

    @Override
    public double getDynamicLifeSteal(Player attacker, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || core == null) return 0.0;

        // ĐÒN KHÁT MÁU
        if (attacker.hasMetadata(META_BLOODLUST) && !attacker.getMetadata(META_BLOODLUST).isEmpty()) {
            double lifestealBonus = attacker.getMetadata(META_BLOODLUST).get(0).asDouble();
            attacker.removeMetadata(META_BLOODLUST, core);

            if (!Double.isFinite(lifestealBonus)) return 0.0;

            attacker.sendMessage("§c§l[!] §fĐòn Khát Máu chạm đích! Hồi phục sinh lực!");
            attacker.getWorld().playSound(attacker.getLocation(), Sound.ENTITY_WITCH_DRINK, 1.0f, 0.8f);
            attacker.getWorld().spawnParticle(Particle.HEART, attacker.getLocation().add(0, 2, 0), 7, 0.5, 0.5, 0.5, 0.1);

            return lifestealBonus;
        }
        return 0.0;
    }

    // Thêm hàm này để các Kỹ năng tự gọi khi cast thành công
    public void addSkillStack(Player attacker) {
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || core == null) return;

        if (!isKillingIntentExpired(attacker, core)) {
            int subStacks = (attacker.hasMetadata(META_KI_SUBSTACKS) && !attacker.getMetadata(META_KI_SUBSTACKS).isEmpty())
                    ? Math.max(0, attacker.getMetadata(META_KI_SUBSTACKS).get(0).asInt())
                    : 0;

            // Chỉ cộng và đặt thời gian cuồng nộ khi chưa đạt trần 10 stack (chống reset vô hạn)
            if (subStacks < 30) {
                subStacks = Math.min(30, subStacks + 3);
                attacker.setMetadata(META_KI_SUBSTACKS, new FixedMetadataValue(core, subStacks));

                int realStacks = subStacks / 3;
                attacker.playSound(attacker.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.0f + (realStacks * 0.1f));

                if (subStacks < 30) {
                    attacker.setMetadata(META_KI_ACTIVE, new FixedMetadataValue(core, System.currentTimeMillis() + 7000L));
                } else {
                    int kiLevel = (attacker.hasMetadata(META_KI_LEVEL) && !attacker.getMetadata(META_KI_LEVEL).isEmpty())
                            ? attacker.getMetadata(META_KI_LEVEL).get(0).asInt()
                            : 1;
                    long maxDur = (10 + kiLevel) * 1000L;
                    attacker.setMetadata(META_KI_ACTIVE, new FixedMetadataValue(core, System.currentTimeMillis() + maxDur));
                    attacker.sendMessage("§4§l[!] TỤ SÁT Ý TỐI ĐA! (Cuồng nộ trong " + (10 + kiLevel) + "s)");
                }
            }
        }
    }

    // ==========================================
    // ÁO CHOÁNG BÓNG ĐÊM (LỚP 1)
    // ==========================================
    @Override
    public double onTakeDamage(Player victim, RPGPlayer rpgVictim, LivingEntity attacker, double damage) {
        if (victim != null && victim.hasMetadata(META_STEALTH)) {
            damage *= 0.5;
            victim.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    new TextComponent("§8§l[ÁO CHOÁNG BÓNG ĐÊM KÍCH HOẠT: -50% SÁT THƯƠNG]"));
        }
        return super.onTakeDamage(victim, rpgVictim, attacker, damage);
    }

    // ==========================================
    // NỘI TẠI LẨN KHUẤT (10s AUTO-STEALTH) + DỌN SÁT Ý HẾT HẠN
    // ==========================================
    public void cancelPassiveStealthTask() {
        if (passiveStealthTask != null) {
            passiveStealthTask.cancel();
            passiveStealthTask = null;
        }
    }

    public void startPassiveStealthTask(RPGCore core) {
        if (core == null || !core.isEnabled()) return;
        cancelPassiveStealthTask();

        passiveStealthTask = new BukkitRunnable() {
            @Override
            public void run() {
                if (!core.isEnabled() || core.getPlayerManager() == null || core.getSkillManager() == null) {
                    return;
                }
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (!player.isOnline()) continue;
                    RPGPlayer rpg = core.getPlayerManager().getRPGPlayer(player.getUniqueId());
                    if (rpg == null || !(rpg.getCurrentClass() instanceof AssassinClass)) continue;

                    // Dọn Sát Ý đã hết hạn định kỳ ngay trong task 1s sẵn có
                    isKillingIntentExpired(player, core);

                    if (!player.isDead() && !player.hasMetadata(META_STEALTH) && !rpg.isInCombat()) {
                        if (rpg.getSkillData() != null && rpg.getSkillData().getSkillLevel("assassin_smoke_bomb") > 0) {
                            vn.minecraft.rPGCore.skills.ISkill skill = core.getSkillManager().getSkill("assassin_smoke_bomb");
                            if (skill instanceof vn.minecraft.rPGCore.skills.assassin.SmokeBombSkill smokeSkill) {
                                smokeSkill.applyStealth(player, 999999);
                                player.sendMessage("§8§o(Nhịp tim ổn định... Bạn đã lẩn khuất vào bóng đêm)");
                                player.getWorld().spawnParticle(Particle.SMOKE, player.getLocation().add(0, 1, 0), 10, 0.2, 0.5, 0.2, 0.02);
                            }
                        }
                    }
                }
            }
        }.runTaskTimer(core, 0L, 20L);
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        cleanupTransientState(player);
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        cleanupTransientState(player);
    }

    @Override
    public void onDisable() {
        cancelPassiveStealthTask();
    }
}