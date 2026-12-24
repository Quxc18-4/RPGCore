package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.dragon.nms.PuppetEnderDragon;
import vn.minecraft.rPGCore.skills.summoner.dragon.vfx.DragonVfxRenderer;
import vn.minecraft.rPGCore.skills.summoner.pets.ElementalDragonProfile.DragonElement;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public interface DragonContext {
    JavaPlugin plugin();
    Player owner();
    RPGPlayer rpgOwner();
    int level();
    Random rng();
    World world();
    DragonElement elem();
    boolean indoorMode();
    boolean isEnded();

    double bombMult();
    double indoorSwarmMult();
    int miniCount();

    Location currentPos();
    Vector currentFwd();
    Location tailTipPos();

    Location skillStartPos();
    Location skillStagingPos();
    Location skillTargetCenter();
    Location skillDashEndPos();
    Vector skillDir();
    Map<UUID, Integer> skillHitCounter();

    List<PuppetEnderDragon> miniDragons();
    DragonFlightController flight();
    DragonVfxRenderer vfx();
    DragonCombatService combat();

    void moveMainSmooth(Location pos, Vector lookDir, float rotLerp);
    void moveMainWithPitch(Location pos, Vector horizDir, float pitch, float rotLerp);
    void updateTrails(Location center, Vector fwd, boolean intense);
    void finishSkill();
    void trackTask(BukkitTask task);
    void trackTempEntity(Entity entity);
}