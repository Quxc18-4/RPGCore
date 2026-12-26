package vn.minecraft.rPGCore.skills.summoner.dragon.nms;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;

/**
 * EnderDragon "búp bê" khóa cứng toàn bộ AI nội bộ server-side:
 * - Không chạy vanilla aiStep() -> triệt tiêu tự xoay, checkWalls phá block, knockBack hất văng Pig seat và bossbar End.
 * - Tọa độ vẫn sync mượt 20Hz tới client qua ServerEntity thông thường (không tốn chi phí Bukkit teleport).
 */
public class PuppetEnderDragon extends EnderDragon {

    // Thêm hằng số và field máu ảo trong PuppetEnderDragon:
    public static final double MIN_VANILLA_SCALE = 0.0625; // Sàn Attribute.SCALE vanilla (1/16)
    private double virtualMaxHp = 100_000.0;
    private double virtualHp = 100_000.0;

    public void initVirtualHealth(double maxHp) {
        this.virtualMaxHp = Math.max(1.0, maxHp);
        this.virtualHp = this.virtualMaxHp;
    }
    public double getVirtualMaxHp() { return virtualMaxHp; }
    public double getVirtualHp() { return virtualHp; }
    public void setVirtualHp(double hp) {
        this.virtualHp = Math.max(0.0, Math.min(virtualMaxHp, hp));
    }
    public double getVirtualHealthRatio() {
        return (virtualMaxHp > 0.0) ? (virtualHp / virtualMaxHp) : 0.0;
    }

    public PuppetEnderDragon(ServerLevel level) {
        super(EntityType.ENDER_DRAGON, level);
        this.noPhysics = true;
        this.setNoGravity(true);
        this.setSilent(true);
        this.setInvulnerable(true);
    }

    // Thay trong static PuppetEnderDragon spawn(...):
    public static PuppetEnderDragon spawn(JavaPlugin plugin, Location loc, String ownerUuidStr, double scale) {
        if (loc.getWorld() == null) return null;
        ServerLevel level = ((CraftWorld) loc.getWorld()).getHandle();
        PuppetEnderDragon puppet = new PuppetEnderDragon(level);
        puppet.applyPose(loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());

        org.bukkit.entity.EnderDragon bukkit = puppet.getBukkitDragon();
        bukkit.setPersistent(false);
        bukkit.setSilent(true);
        bukkit.setInvulnerable(true);
        bukkit.setCollidable(false);
        bukkit.setMetadata(DragonConfig.META_DRAGON_ULT, new FixedMetadataValue(plugin, ownerUuidStr));

        if (!level.addFreshEntity(puppet, CreatureSpawnEvent.SpawnReason.CUSTOM)) {
            return null;
        }

        // Set SCALE SAU KHI addFreshEntity để packet thuộc tính sync chắc chắn xuống client
        if (Math.abs(scale - 1.0) > 1e-4) {
            double clamped = Math.max(MIN_VANILLA_SCALE, Math.min(16.0, scale));
            AttributeInstance attr = bukkit.getAttribute(Attribute.SCALE);
            if (attr != null) {
                attr.setBaseValue(clamped);
                plugin.getLogger().info("[DragonScale] requested=" + scale
                        + " clamped=" + clamped + " actual=" + attr.getValue());
            } else {
                plugin.getLogger().warning("[DragonScale] Attribute.SCALE is null on EnderDragon!");
            }
        }
        return puppet;
    }

    public org.bukkit.entity.EnderDragon getBukkitDragon() {
        return (org.bukkit.entity.EnderDragon) this.getBukkitEntity();
    }

    public void applyPose(double x, double y, double z, float yaw, float pitch) {
        this.xo = this.getX();
        this.yo = this.getY();
        this.zo = this.getZ();
        this.yRotO = this.getYRot();
        this.xRotO = this.getXRot();

        this.setPos(x, y, z);
        this.setYRot(yaw);
        this.setXRot(pitch);
        this.setYHeadRot(yaw);
        this.setYBodyRot(yaw);
        this.setDeltaMovement(Vec3.ZERO);
        this.hurtTime = 0;

        // Giữ hitbox phụ gọn quanh thân để chuột phải cưỡi luôn dính và không đẩy entity khác
        EnderDragonPart[] parts = this.getSubEntities();
        if (parts != null) {
            for (EnderDragonPart part : parts) {
                part.xo = part.getX();
                part.yo = part.getY();
                part.zo = part.getZ();
                part.setPos(x, y, z);
            }
        }
    }

    @Override
    public void aiStep() {
        // Cố ý để trống để tắt hoàn toàn AI, va chạm tường, knockback và sát thương vanilla
        this.setDeltaMovement(Vec3.ZERO);
    }

    @Override public boolean isPushable() { return false; }
    @Override public void push(Entity entity) {}
    @Override public void push(double x, double y, double z) {}
    @Override public boolean isNoGravity() { return true; }
    @Override public boolean removeWhenFarAway(double distanceToClosestPlayer) { return false; }
    @Override public void checkDespawn() {}
}