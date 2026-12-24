package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;

public class SpiritWolfProfile implements IPetProfile {

    @Override
    public String getId() { return "SpiritWolf"; }

    @Override
    public boolean isMagicDamage() { return false; }

    @Override
    public String getFusionTargetId() { return "AlphaSpiritWolf"; }

    @Override
    public String getFusionTargetName() { return "Linh Lang Vương"; }

    @Override
    public double getBaseFlatDamage(int level) {
        // Tuyến tính mượt: Lv1 = 18.0 | Lv10 = 90.0 | Lv20 = 170.0
        return 18.0 + (level - 1) * 8.0;
    }

    @Override
    public double getWeaponScaling(int level) {
        // Cân bằng theo mốc T1 Attacker: Lv1 = 1.00x | Lv10 = 2.80x | Lv20 = 4.80x
        return 0.80 + (level * 0.20);
    }

    // Hệ Phái (Attacker, Swift, Defender, Caster, Vanguard)
    @Override
    public String getArchetype() { return "Attacker"; }

    // Thuộc Tính (Spirit, Fire, Ice, Wind, Earth, Light)
    @Override
    public String getElement() { return "Spirit"; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        double baseHp = 1000 + (level * 120);
        double baseDmg = 50 + (level * 15);

        AttributeInstance hpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null) {
            hpAttr.setBaseValue(Math.max(1.0, baseHp));
            pet.setHealth(Math.max(1.0, hpAttr.getValue()));
        }
        AttributeInstance dmgAttr = pet.getAttribute(Attribute.ATTACK_DAMAGE);
        if (dmgAttr != null) {
            dmgAttr.setBaseValue(baseDmg);
        }

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()) {
                    this.cancel();
                    return;
                }

                if (!(pet instanceof Mob mob)) return;

                if (owner.isDead() || !owner.getWorld().equals(pet.getWorld())) {
                    mob.setTarget(null);
                    return;
                }

                LivingEntity smartTarget = SummonPetManager.getSmartTarget(owner);
                if (smartTarget != null && (!smartTarget.isValid() || smartTarget.isDead())) {
                    smartTarget = null;
                }
                mob.setTarget(smartTarget);
            }
        }.runTaskTimer(RPGCore.getInstance(), 0L, 5L);
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        return 1.0;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        // Sói thường chết bình thường, không nổ sấm sét
    }
}