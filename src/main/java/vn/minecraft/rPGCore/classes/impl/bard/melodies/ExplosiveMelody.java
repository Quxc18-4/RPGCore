package vn.minecraft.rPGCore.classes.impl.bard.melodies;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.classes.impl.bard.tones.ToneModifier;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;

public class ExplosiveMelody implements IMelody {
    @Override
    public void cast(Player player, RPGPlayer rpgPlayer, Location targetLocation) {
        double radius = 5.0 * ToneModifier.getEchoRadiusMultiplier(player, rpgPlayer);
        double kbForce = 1.5 * ToneModifier.getHighToneMultiplier(player);

        World world = targetLocation.getWorld();
        if (world == null) return;
        Location center = targetLocation.clone();

        float[] pitches = {0.5f, 0.8f, 1.0f};
        int[] ticks = {0, 2, 4};
        MelodyUtils.playMelodySequence(center, Sound.BLOCK_NOTE_BLOCK_GUITAR, 1.5f, pitches, ticks);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.2f);
        MelodyUtils.drawExpandingAura(center, radius, Color.MAROON, Particle.EXPLOSION);
        world.spawnParticle(Particle.SONIC_BOOM, center.clone().add(0, 1, 0), 1);

        for (Entity e : world.getNearbyEntities(center, radius, radius, radius)) {
            if (e instanceof LivingEntity enemy && enemy.isValid() && !enemy.isDead() && CombatManager.canTarget(player, enemy)) {
                Vector direction = enemy.getLocation().toVector().subtract(center.toVector());
                if (direction.lengthSquared() < 1.0E-6) direction = new Vector(0, 1, 0);
                else direction.normalize();

                direction.multiply(kbForce).setY(Math.min(0.8, kbForce * 0.5));
                enemy.setVelocity(StatusEffectManager.calculateResistedVelocity(enemy, direction));
            }
        }
        long dissonanceTicks = (long) ((3.0 * 20.0) * ToneModifier.getLowDurationMultiplier(player));
        MelodyUtils.processGlobalPerks(player, rpgPlayer, center, radius, dissonanceTicks);
    }
}