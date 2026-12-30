package vn.minecraft.rPGCore.classes.impl;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.warrior.WarriorAuraSkill;
import vn.minecraft.rPGCore.skills.warrior.WarriorSunderArmor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class WarriorClass extends RPGClass {

    private static final String META_BLOOD_SHIELD = "BloodShield_Active";
    private static final String META_ABSORPTION_SHIELD = "RPG_Absorption_Shield";
    private static final String META_PARRY_WINDOW = "Warrior_Parry_Window";
    private static final String META_PARRY_CD_TIME = "Warrior_Parry_CD_Time";
    private static final String META_JUDGMENT_STACKS = "Warrior_Judgment_Stacks";
    private static final String META_KNOCKUP_BUFF = "Warrior_Knockup_Buff";
    private static final String META_GHOST_BLOCKER = "Ghost_L_Blocker";

    public WarriorClass(String id, String displayName, Material icon, List<String> description,
                        double maxHealth, double maxResource, ResourceType resourceType,
                        double regenRate, boolean enchanted) {
        super(id, displayName, icon, description, maxHealth, maxResource, resourceType, regenRate, enchanted);
        this.lifeStealCap = 80.0;
    }

    private void applyWarriorSkillDamage(Player attacker, LivingEntity target, double dmg) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || attacker == null || target == null || !Double.isFinite(dmg)) return;
        boolean alreadyBlocked = attacker.hasMetadata(META_GHOST_BLOCKER);
        if (!alreadyBlocked) {
            attacker.setMetadata(META_GHOST_BLOCKER, new FixedMetadataValue(core, true));
        }
        try {
            CombatManager.applySkillDamage(attacker, target, dmg);
        } finally {
            if (!alreadyBlocked) {
                attacker.removeMetadata(META_GHOST_BLOCKER, core);
            }
        }
    }

    private Vector safeDirectionVector(Location from, Location to, Vector fallback) {
        Vector diff = to.toVector().subtract(from.toVector());
        if (diff.lengthSquared() >= 1.0E-6) {
            return diff.normalize();
        }
        if (fallback != null) {
            Vector fb = fallback.clone().setY(0);
            if (fb.lengthSquared() >= 1.0E-6) {
                return fb.normalize();
            }
        }
        return new Vector(0, 0, 1);
    }

    private void spawnKnockupImpact(Player attacker, LivingEntity target) {
        if (target.getWorld() == null) return;
        Location impactLoc = target.getLocation();
        target.getWorld().spawnParticle(Particle.EXPLOSION, impactLoc, 4, 1.0, 0.2, 1.0, 0);
        target.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, impactLoc, 60, 3.0, 1.0, 3.0, 0.1);
        target.getWorld().spawnParticle(Particle.CLOUD, impactLoc, 50, 2.0, 0.5, 2.0, 0.2);
        target.getWorld().playSound(impactLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.8f);

        for (Entity nearby : target.getNearbyEntities(2.5, 2.5, 2.5)) {
            if (nearby instanceof LivingEntity living && CombatManager.canTarget(attacker, nearby)) {
                StatusEffectManager.applyEffect(living, PotionEffectType.SLOWNESS, 60, 10);
            }
        }
    }

    @Override
    public void applyPassiveBonusStats(RPGPlayer rpgPlayer, Map<String, Double> stats) {
        if (stats == null || rpgPlayer == null) return;
        stats.put("Tỉ lệ hút máu", stats.getOrDefault("Tỉ lệ hút máu", 0.0) + 12.0);

        // NỘI TẠI: LƯỠI GƯƠM NHUỘM MÁU
        if (rpgPlayer.getSkillData() != null) {
            int bloodBladeLevel = rpgPlayer.getSkillData().getSkillLevel("warrior_bloodbathed_blade");
            if (bloodBladeLevel > 0) {
                double passiveLifesteal = bloodBladeLevel * 2.0;
                stats.put("Tỉ lệ hút máu", stats.getOrDefault("Tỉ lệ hút máu", 0.0) + passiveLifesteal);
            }
        }

        Player player = rpgPlayer.getBukkitPlayer();
        if (player != null) {
            // HUYẾT GIÁP BẠO PHÁ
            if (player.hasMetadata(META_BLOOD_SHIELD) && !player.getMetadata(META_BLOOD_SHIELD).isEmpty()) {
                int level = player.getMetadata(META_BLOOD_SHIELD).get(0).asInt();
                double extraLifesteal = 12.0 + (level - 1) * 2.0;
                stats.put("Tỉ lệ hút máu", stats.getOrDefault("Tỉ lệ hút máu", 0.0) + extraLifesteal);
            }

            // Cộng 8% Hút máu nếu đang có Giáp Ảo (RPG_Absorption_Shield)
            if (player.hasMetadata(META_ABSORPTION_SHIELD) && !player.getMetadata(META_ABSORPTION_SHIELD).isEmpty()) {
                double currentShield = player.getMetadata(META_ABSORPTION_SHIELD).get(0).asDouble();
                if (Double.isFinite(currentShield) && currentShield > 0) {
                    stats.put("Tỉ lệ hút máu", stats.getOrDefault("Tỉ lệ hút máu", 0.0) + 8.0);
                }
            }
        }

        super.applyPassiveBonusStats(rpgPlayer, stats);
    }

    // ==========================================
    // GỌI KỸ NĂNG PARRY THÔNG QUA PHÍM F
    // ==========================================
    @Override
    public boolean onSwapItem(Player player, RPGPlayer rpgPlayer, ItemStack weapon) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || rpgPlayer == null || core == null || core.getSkillManager() == null) {
            return true;
        }
        int rawLevel = (rpgPlayer.getSkillData() != null) ? rpgPlayer.getSkillData().getSkillLevel("warrior_parry") : 0;
        int skillLevel = Math.max(1, rawLevel);

        ISkill skill = core.getSkillManager().getSkill("warrior_parry");
        if (skill != null) {
            skill.execute(player, rpgPlayer, skillLevel);
        }
        // LUÔN LUÔN trả về TRUE để chặn vứt vũ khí sang tay trái
        return true;
    }

    // ==========================================
    // NHẬN SÁT THƯƠNG -> CHECK PARRY -> TĂNG NỘ -> VFX/SFX
    // ==========================================
    @Override
    public double onTakeDamage(Player victim, RPGPlayer rpgVictim, LivingEntity attacker, double incomingDamage) {
        double finalDamage = super.onTakeDamage(victim, rpgVictim, attacker, incomingDamage);
        RPGCore core = RPGCore.getInstance();
        if (victim == null || core == null) return finalDamage;

        if (victim.hasMetadata(META_PARRY_WINDOW)) {
            victim.removeMetadata(META_PARRY_WINDOW, core);
            finalDamage *= 0.5;

            Location loc = victim.getLocation().add(0, 1.2, 0);

            victim.getWorld().playSound(loc, Sound.ITEM_SHIELD_BLOCK, 1.5f, 0.8f);
            victim.getWorld().playSound(loc, Sound.BLOCK_BELL_USE, 1.2f, 2.0f);
            victim.getWorld().playSound(loc, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, 1.0f, 1.5f);
            victim.getWorld().playSound(loc, Sound.BLOCK_ANVIL_USE, 0.8f, 1.2f);

            victim.getWorld().spawnParticle(Particle.FIREWORK, loc, 30, 0.4, 0.4, 0.4, 0.1);
            victim.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, loc, 15, 0.2, 0.2, 0.2, 0.2);
            victim.getWorld().spawnParticle(Particle.ENCHANTED_HIT, loc, 25, 0.6, 0.6, 0.6, 0.2);
            victim.getWorld().spawnParticle(Particle.EXPLOSION, loc, 1, 0, 0, 0, 0);

            victim.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    new TextComponent("§a§l[PARRY THÀNH CÔNG!] §c-50% CD"));

            if (rpgVictim != null) {
                // Giữ nguyên tổng +16 Nộ gốc (+15 khi Parry thành công, +1 bị đánh trúng khi đang Parry)
                rpgVictim.setCurrentResource(rpgVictim.getCurrentResource() + 15);
                rpgVictim.setCurrentResource(rpgVictim.getCurrentResource() + 1);
            }

            if (victim.hasMetadata(META_PARRY_CD_TIME) && !victim.getMetadata(META_PARRY_CD_TIME).isEmpty()) {
                long currentCdEnd = victim.getMetadata(META_PARRY_CD_TIME).get(0).asLong();
                long now = System.currentTimeMillis();
                long remaining = currentCdEnd - now;
                if (remaining > 0) {
                    long newCdEnd = now + (remaining / 2);
                    victim.setMetadata(META_PARRY_CD_TIME, new FixedMetadataValue(core, newCdEnd));
                }
            }
        }
        return finalDamage;
    }

    // ==========================================
    // CHÉM TRÚNG -> TĂNG NỘ -> GỌI BỘ ĐẾM KIẾM KHÍ & TOÁI GIÁP
    // ==========================================
    @Override
    public void onAttackLanded(Player attacker, LivingEntity target) {
        super.onAttackLanded(attacker, target);
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || target == null || core == null
                || core.getPlayerManager() == null || core.getSkillManager() == null) {
            return;
        }

        RPGPlayer rpgPlayer = core.getPlayerManager().getRPGPlayer(attacker.getUniqueId());
        if (rpgPlayer != null) {
            // Chém trúng địch hồi 2 Nộ (giữ nguyên số gốc để không lệch balance)
            rpgPlayer.setCurrentResource(rpgPlayer.getCurrentResource() + 2);

            if (rpgPlayer.getSkillData() != null) {
                int skillLevel = rpgPlayer.getSkillData().getSkillLevel("warrior_aura");
                if (skillLevel > 0) {
                    ISkill skill = core.getSkillManager().getSkill("warrior_aura");
                    if (skill instanceof WarriorAuraSkill auraSkill) {
                        auraSkill.addStack(attacker, rpgPlayer, target, skillLevel);
                    }
                }

                int sunderLevel = rpgPlayer.getSkillData().getSkillLevel("warrior_sunder_armor");
                if (sunderLevel > 0) {
                    ISkill skill = core.getSkillManager().getSkill("warrior_sunder_armor");
                    if (skill instanceof WarriorSunderArmor sunderSkill) {
                        sunderSkill.processAttackLanded(attacker, target, sunderLevel);
                    }
                }
            }
        }
    }

    // ==========================================
    // CAN THIỆP SÁT THƯƠNG ĐÁNH TAY (MELEE HIT HOOK)
    // ==========================================
    @Override
    public double onMeleeHit(Player attacker, RPGPlayer rpgAttacker, LivingEntity target, double rawDamage) {
        RPGCore core = RPGCore.getInstance();
        if (attacker == null || target == null || rpgAttacker == null || core == null) {
            return super.onMeleeHit(attacker, rpgAttacker, target, rawDamage);
        }

        // [KIẾM ĐIỆN STATIKK] - MẢNH SẤM SÉT (TỐI ĐA 8 STACK)
        if (attacker.hasMetadata(META_JUDGMENT_STACKS) && !attacker.getMetadata(META_JUDGMENT_STACKS).isEmpty()) {
            int stacks = attacker.getMetadata(META_JUDGMENT_STACKS).get(0).asInt();
            if (stacks <= 1) {
                attacker.removeMetadata(META_JUDGMENT_STACKS, core);
            } else {
                attacker.setMetadata(META_JUDGMENT_STACKS, new FixedMetadataValue(core, stacks - 1));
            }

            double statikkDmg = CombatManager.calculateDamage(attacker, rpgAttacker, target, 1.45, 0.0, false, false);

            List<LivingEntity> chainTargets = new ArrayList<>();
            chainTargets.add(target);
            for (Entity e : target.getNearbyEntities(6, 6, 6)) {
                if (chainTargets.size() >= 3) break;
                if (e instanceof LivingEntity living && e != target && living.isValid() && !living.isDead()
                        && CombatManager.canTarget(attacker, e)) {
                    chainTargets.add(living);
                }
            }

            boolean alreadyBlocked = attacker.hasMetadata(META_GHOST_BLOCKER);
            if (!alreadyBlocked) {
                attacker.setMetadata(META_GHOST_BLOCKER, new FixedMetadataValue(core, true));
            }
            try {
                Location prevLoc = attacker.getLocation().clone().add(0, 1.2, 0);

                for (LivingEntity chainTarget : chainTargets) {
                    if (!chainTarget.isValid() || chainTarget.isDead()) continue;
                    CombatManager.applySkillDamage(attacker, chainTarget, statikkDmg);
                    chainTarget.getWorld().playSound(chainTarget.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.8f, 2.0f);

                    Location currentLoc = chainTarget.getLocation().clone().add(0, 1.0, 0);
                    if (prevLoc.getWorld() != null && prevLoc.getWorld().equals(currentLoc.getWorld())) {
                        Vector dir = currentLoc.toVector().subtract(prevLoc.toVector());
                        double length = dir.length();
                        if (length > 1.0E-4) {
                            dir.normalize();
                            for (double i = 0; i < length; i += 0.3) {
                                Location lineLoc = prevLoc.clone().add(dir.clone().multiply(i));
                                double offsetX = (Math.random() - 0.5) * 0.5;
                                double offsetY = (Math.random() - 0.5) * 0.5;
                                double offsetZ = (Math.random() - 0.5) * 0.5;
                                lineLoc.add(offsetX, offsetY, offsetZ);
                                chainTarget.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, lineLoc, 3, 0.05, 0.05, 0.05, 0);
                                chainTarget.getWorld().spawnParticle(Particle.END_ROD, lineLoc, 1, 0, 0, 0, 0);
                            }
                        }
                    }
                    prevLoc = currentLoc;
                }
            } finally {
                if (!alreadyBlocked) {
                    attacker.removeMetadata(META_GHOST_BLOCKER, core);
                }
            }

            attacker.playSound(attacker.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 1.8f);
            return 0.0;
        }

        // [ĐÁNH BẬT / HẤT VĂNG] - Đã xóa khối vật lý/nổ trùng, giữ bản delay 1 tick
        if (attacker.hasMetadata(META_KNOCKUP_BUFF) && !attacker.getMetadata(META_KNOCKUP_BUFF).isEmpty()) {
            String buffData = attacker.getMetadata(META_KNOCKUP_BUFF).get(0).asString();
            attacker.removeMetadata(META_KNOCKUP_BUFF, core);

            String[] parts = buffData != null ? buffData.split("_") : new String[0];
            if (parts.length < 2) {
                return super.onMeleeHit(attacker, rpgAttacker, target, rawDamage);
            }
            int level;
            try {
                level = Integer.parseInt(parts[0]);
            } catch (NumberFormatException ex) {
                return super.onMeleeHit(attacker, rpgAttacker, target, rawDamage);
            }
            boolean isEmpowered = Boolean.parseBoolean(parts[1]);
            double dmgMulti = isEmpowered ? (2.2 + (level - 1) * 0.25) : (0.4 + (level - 1) * 0.1);

            // VFX: ĐƯỜNG KIẾM CRIT HẤT CHÉO 30 ĐỘ LÊN TRÊN
            Location startLoc = attacker.getLocation().clone().add(0, 0.2, 0);
            Vector forward = startLoc.getDirection().setY(0);
            if (forward.lengthSquared() >= 1.0E-6) {
                forward.normalize();
            } else {
                forward = new Vector(0, 0, 1);
            }

            for (int i = 0; i <= 20; i++) {
                double t = i / 20.0;
                double distance = t * 3.5;
                double height = Math.sin(t * Math.PI / 2) * 1.8;
                Location pLoc = startLoc.clone()
                        .add(forward.clone().multiply(distance))
                        .add(0, height, 0);
                attacker.getWorld().spawnParticle(Particle.CRIT, pLoc, 2, 0.1, 0.1, 0.1, 0.05);
            }

            // 1. TÍNH TOÁN VÀ GÂY SÁT THƯƠNG TRƯỚC
            double finalDmg = CombatManager.calculateDamage(attacker, rpgAttacker, target, dmgMulti, 0.0, false, false);
            applyWarriorSkillDamage(attacker, target, finalDmg);

            final Vector fallbackForward = forward.clone();

            // 2. DELAY 1 TICK RỒI MỚI ÁP DỤNG VẬT LÝ (bản tinh chỉnh -30% cao, +50% xa)
            new BukkitRunnable() {
                @Override
                public void run() {
                    if (target.isDead() || !target.isValid()) return;
                    if (!attacker.getWorld().equals(target.getWorld())) return;

                    if (isEmpowered) {
                        Vector trajectory = safeDirectionVector(attacker.getLocation(), target.getLocation(), fallbackForward);
                        trajectory.multiply(2.25).setY(1.54);
                        target.setVelocity(StatusEffectManager.calculateResistedVelocity(target, trajectory));
                        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_IRON_GOLEM_ATTACK, 1.5f, 0.5f);

                        new BukkitRunnable() {
                            int elapsedTicks = 10;

                            @Override
                            public void run() {
                                if (!target.isValid() || elapsedTicks >= 120) {
                                    this.cancel();
                                    return;
                                }
                                if (target.isOnGround() || target.isDead()) {
                                    spawnKnockupImpact(attacker, target);
                                    this.cancel();
                                    return;
                                }
                                elapsedTicks += 2;
                            }
                        }.runTaskTimer(core, 10L, 2L);
                    } else {
                        Vector push = safeDirectionVector(attacker.getLocation(), target.getLocation(), fallbackForward);
                        push.multiply(5.25).setY(0.42);
                        target.setVelocity(StatusEffectManager.calculateResistedVelocity(target, push));
                        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.0f, 0.8f);
                    }
                }
            }.runTaskLater(core, 1L);

            return 0.0;
        }

        return super.onMeleeHit(attacker, rpgAttacker, target, rawDamage);
    }

    @Override
    public void onPlayerDeath(Player player, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || core == null) return;
        player.removeMetadata(META_PARRY_WINDOW, core);
        player.removeMetadata(META_PARRY_CD_TIME, core);
        player.removeMetadata(META_JUDGMENT_STACKS, core);
        player.removeMetadata(META_KNOCKUP_BUFF, core);
        player.removeMetadata(META_BLOOD_SHIELD, core);
        player.removeMetadata(META_GHOST_BLOCKER, core);
    }

    @Override
    public void onPlayerQuit(Player player, RPGPlayer rpgPlayer) {
        RPGCore core = RPGCore.getInstance();
        if (player == null || core == null) return;
        player.removeMetadata(META_PARRY_WINDOW, core);
        player.removeMetadata(META_JUDGMENT_STACKS, core);
        player.removeMetadata(META_KNOCKUP_BUFF, core);
        player.removeMetadata(META_BLOOD_SHIELD, core);
        player.removeMetadata(META_GHOST_BLOCKER, core);
    }
}