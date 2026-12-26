package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;

public class DragonMountController {

    // Thêm hằng số đầu class DragonMountController:
    private static final double MOUNT_BAR_MAX_HP = 20.0; // 20.0 = 10 tim nguyên

    private final JavaPlugin plugin;
    private final Player owner;
    private Pig seat;
    private Vector mountDir = new Vector(0, 0, 1);
    private double mountSpeed = 0.0;
    private boolean cruiseActive = false;
    private boolean pendingAttach = false;
    private Location lastSeatLoc;

    public DragonMountController(JavaPlugin plugin, Player owner) {
        this.plugin = plugin;
        this.owner = owner;
    }

    public Pig getSeat() { return seat; }
    public boolean isCruiseActive() { return cruiseActive; }
    public boolean isPendingAttach() { return pendingAttach; }

    public boolean toggleCruise() {
        cruiseActive = !cruiseActive;
        if (!cruiseActive) mountSpeed = 0.0;
        return cruiseActive;
    }

    public void spawnSeat(Location dragonLoc) {
        World w = dragonLoc.getWorld();
        if (w == null) return;
        seat = w.spawn(dragonLoc.clone().add(0, DragonConfig.MOUNT_SEAT_OFFSET_Y, 0), Pig.class, p -> {
            p.setAdult();
            p.setAgeLock(true);
            p.setInvisible(true);
            p.setSilent(true);
            p.setInvulnerable(true);
            p.setCollidable(false);
            p.setAware(false);
            p.setGravity(false);
            p.setPersistent(false);
            setAttr(p, Attribute.GRAVITY, 0.0);
            setAttr(p, Attribute.KNOCKBACK_RESISTANCE, 1.0);
            setAttr(p, Attribute.MOVEMENT_SPEED, 0.0);
            setAttr(p, Attribute.MAX_HEALTH, MOUNT_BAR_MAX_HP);
            p.setHealth(MOUNT_BAR_MAX_HP);
            p.setMetadata(DragonConfig.META_DRAGON_ULT, new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        });
    }

    private void setAttr(Pig p, Attribute attr, double val) {
        AttributeInstance inst = p.getAttribute(attr);
        if (inst != null) inst.setBaseValue(val);
    }

    public void beginMount(DragonContext ctx, Location dragonPos) {
        if (seat == null || !seat.isValid() || pendingAttach) return;
        Location seatLoc = dragonPos.clone().add(0, DragonConfig.MOUNT_SEAT_OFFSET_Y, 0);
        seat.setVelocity(new Vector());
        seat.setGravity(false);
        seat.teleport(seatLoc);

        pendingAttach = true;
        mountSpeed = 0.0;
        cruiseActive = false;
        mountDir = owner.getLocation().getDirection().normalize();
        lastSeatLoc = seatLoc.clone();

        // Trì hoãn addPassenger 1 tick để client nhận packet vị trí ghế trước khi lên lưng
        ctx.trackTask(new BukkitRunnable() {
            @Override public void run() {
                pendingAttach = false;
                if (ctx.isEnded() || !owner.isOnline() || seat == null || !seat.isValid()) return;
                seat.setVelocity(new Vector());
                seat.setGravity(true);
                seat.addPassenger(owner);
                lastSeatLoc = seat.getLocation().clone();
                owner.getWorld().playSound(owner.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1.0f, 1.0f);
                owner.sendMessage("§6§l[Long Vương] §fĐã lên lưng! §eClick §fđể bật/tắt bay theo hướng nhìn, §eShift §fđể xuống.");
            }
        }.runTaskLater(plugin, 1L));
    }

    /** Trả về true nếu bị ép dismount (rơi/va trần) */
    public boolean tickMounted(DragonContext ctx) {
        if (pendingAttach || seat == null || !seat.isValid()) return false;
        if (!seat.getPassengers().contains(owner)) return true;

        World w = ctx.world();
        Location seatLoc = seat.getLocation();
        if (lastSeatLoc != null && seatLoc.getWorld().equals(lastSeatLoc.getWorld()) && seatLoc.distance(lastSeatLoc) > 3.2) {
            seat.setVelocity(new Vector());
            mountSpeed = 0.0;
        }
        lastSeatLoc = seatLoc.clone();

        mountDir = ctx.flight().slerpDirection(mountDir, owner.getLocation().getDirection(), Math.toRadians(12.0));
        double targetSpeed = cruiseActive ? DragonConfig.MOUNT_MAX_SPEED : 0.0;
        mountSpeed += (targetSpeed - mountSpeed) * (cruiseActive ? 0.12 : 0.25);

        Vector horiz = mountDir.clone().setY(0);
        if (horiz.lengthSquared() < 1e-4) horiz = new Vector(0, 0, 1);
        horiz.normalize().multiply(mountSpeed);

        double gY = ctx.flight().findGroundY(w, seatLoc.getX() + horiz.getX(), seatLoc.getY() + 1.0, seatLoc.getZ() + horiz.getZ());
        double vy = cruiseActive ? (mountDir.getY() * 0.48) : 0.0;
        if (seatLoc.getY() < gY + 3.2 && vy < 0.18) vy = 0.22;
        if (seatLoc.getY() > gY + DragonConfig.MOUNT_MAX_HEIGHT && vy > 0) vy = -0.15;

        if (w.getBlockAt(seatLoc.clone().add(horiz.getX() * 2.0, 0.8, horiz.getZ() * 2.0)).getType().isSolid()) {
            horiz.multiply(0.0);
            mountSpeed = 0.0;
        }
        Location low = seatLoc.clone().add(horiz.getX() * 1.4, 2.0, horiz.getZ() * 1.4);
        Location high = seatLoc.clone().add(horiz.getX() * 1.4, 3.6, horiz.getZ() * 1.4);
        if (w.getBlockAt(low).getType().isSolid() && w.getBlockAt(high).getType().isSolid()) {
            ejectOwnerSafely(80, 5_000L);
            owner.sendMessage("§c§l[!] §fVa phải trần — đã tự động rời khỏi lưng Long Vương!");
            return true;
        }

        seat.setVelocity(new Vector(horiz.getX(), vy, horiz.getZ()));
        seat.setRotation(owner.getLocation().getYaw(), owner.getLocation().getPitch());

        Location dragonLoc = seatLoc.clone().add(0, -DragonConfig.MOUNT_SEAT_OFFSET_Y, 0);
        ctx.moveMainSmooth(dragonLoc, mountDir, 0.30f);
        ctx.updateTrails(dragonLoc, mountDir, cruiseActive);
        return false;
    }

    public void syncUnridden(Location dragonLoc) {
        if (seat == null || !seat.isValid() || !seat.getPassengers().isEmpty() || pendingAttach) return;
        seat.setVelocity(new Vector());
        Location loc = dragonLoc.clone().add(0, DragonConfig.MOUNT_SEAT_OFFSET_Y, 0);
        loc.setYaw(owner.getLocation().getYaw());
        loc.setPitch(owner.getLocation().getPitch());
        seat.teleport(loc);
    }

    public void ejectOwnerSafely(int slowFallTicks, long immuneMs) {
        pendingAttach = false;
        if (seat != null && seat.isValid()) {
            seat.setVelocity(new Vector());
            seat.setGravity(false);
            if (!seat.getPassengers().isEmpty()) {
                grantFallProtection(slowFallTicks, immuneMs);
                seat.eject();
            }
        }
    }

    public void grantFallProtection(int slowFallTicks, long immuneMs) {
        if (!owner.isOnline() || owner.isDead()) return;
        owner.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, slowFallTicks, 0, false, false, true));
        owner.setMetadata(DragonConfig.META_FALL_IMMUNE, new FixedMetadataValue(plugin, System.currentTimeMillis() + immuneMs));
    }

    public void removeSeat() {
        ejectOwnerSafely(80, 5_000L);
        if (seat != null && seat.isValid()) seat.remove();
        seat = null;
    }
    // Thêm method mới trong DragonMountController:
    /**
     * Đồng bộ thanh máu khi cưỡi: 10 tim = 100% máu rồng (1 tim = 10%, 0.5 tim = 5%).
     * Dùng tỷ lệ phần trăm nên không bị trần maxHealth của spigot.yml ép xuống.
     */
    public void syncMountHealthBar(double currentDragonHp, double maxDragonHp) {
        if (seat == null || !seat.isValid() || seat.isDead() || maxDragonHp <= 0.0) return;
        AttributeInstance hpAttr = seat.getAttribute(Attribute.MAX_HEALTH);
        if (hpAttr != null && Math.abs(hpAttr.getBaseValue() - MOUNT_BAR_MAX_HP) > 0.01) {
            hpAttr.setBaseValue(MOUNT_BAR_MAX_HP);
        }
        double ratio = Math.max(0.0, Math.min(1.0, currentDragonHp / maxDragonHp));
        // Giữ tối thiểu 0.5 để ghế Pig không chết đột ngột khi rồng còn sống
        double displayHp = (currentDragonHp > 0.0) ? Math.max(0.5, ratio * MOUNT_BAR_MAX_HP) : 0.5;
        if (Math.abs(seat.getHealth() - displayHp) > 0.05) {
            seat.setHealth(Math.min(MOUNT_BAR_MAX_HP, displayHp));
        }
    }
}