package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;

public class DragonFlightController {

    private float smoothYaw = 0f;
    private float smoothPitch = 0f;
    private float lastAppliedYaw = 0f;

    public float getLastYawDelta() { return wrapDegrees(smoothYaw - lastAppliedYaw); }

    public void initAngles(Vector dir) {
        Vector n = dir.clone().normalize();
        smoothYaw = (float) Math.toDegrees(Math.atan2(-n.getX(), n.getZ())) + 180f;
        smoothPitch = (float) clamp(-Math.toDegrees(Math.asin(clamp(-n.getY(), -1.0, 1.0))), -36.0, 38.0);
        lastAppliedYaw = smoothYaw;
    }

    public float[] stepSmoothAngles(Vector lookDir, float rotLerp) {
        Vector n = lookDir.lengthSquared() > 1e-6 ? lookDir.clone().normalize() : new Vector(0, 0, 1);
        float targetYaw = (float) Math.toDegrees(Math.atan2(-n.getX(), n.getZ())) + 180f;
        float targetPitch = (float) clamp(-Math.toDegrees(Math.asin(clamp(-n.getY(), -1.0, 1.0))), -36.0, 38.0);
        lastAppliedYaw = smoothYaw;
        smoothYaw += wrapDegrees(targetYaw - smoothYaw) * rotLerp;
        smoothPitch += (targetPitch - smoothPitch) * rotLerp;
        return new float[]{smoothYaw, smoothPitch};
    }

    public float[] stepWithExplicitPitch(Vector horizDir, float explicitPitch, float rotLerp) {
        Vector flat = horizDir.clone().setY(0);
        if (flat.lengthSquared() < 1e-5) flat = new Vector(0, 0, 1);
        flat.normalize();
        float targetYaw = (float) Math.toDegrees(Math.atan2(-flat.getX(), flat.getZ())) + 180f;
        lastAppliedYaw = smoothYaw;
        smoothYaw += wrapDegrees(targetYaw - smoothYaw) * rotLerp;
        smoothPitch += (explicitPitch - smoothPitch) * rotLerp;
        return new float[]{smoothYaw, smoothPitch};
    }

    public float[] rawDragonYawPitch(Vector dir) {
        if (dir.lengthSquared() < 1e-6) return new float[]{0f, 0f};
        Vector n = dir.clone().normalize();
        float yaw = (float) Math.toDegrees(Math.atan2(-n.getX(), n.getZ())) + 180f;
        float pitch = (float) clamp(-Math.toDegrees(Math.asin(clamp(-n.getY(), -1.0, 1.0))), -36.0, 38.0);
        return new float[]{yaw, pitch};
    }

    public Location computeOrbitPoint(World world, Location center, double angle) {
        double gY = findGroundY(world, center.getX(), center.getY() + 2.0, center.getZ());
        double hoverY = Math.min(world.getMaxHeight() - 8.0,
                Math.max(center.getY() + DragonConfig.CRUISE_HEIGHT, gY + DragonConfig.CRUISE_HEIGHT) + Math.sin(angle * 2.0) * 1.1);
        return new Location(world,
                center.getX() + Math.cos(angle) * DragonConfig.ORBIT_RADIUS,
                hoverY,
                center.getZ() + Math.sin(angle) * DragonConfig.ORBIT_RADIUS);
    }

    public static boolean hasOpenSky(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        int[][] offsets = {{0, 0}, {5, 0}, {-5, 0}, {0, 5}, {0, -5}};
        int blocked = 0;
        for (int[] off : offsets) {
            int bx = loc.getBlockX() + off[0], bz = loc.getBlockZ() + off[1];
            for (int dy = 2; dy <= DragonConfig.SKY_CHECK_HEIGHT; dy++) {
                Material type = world.getBlockAt(bx, loc.getBlockY() + dy, bz).getType();
                if (type.isSolid() && !Tag.LEAVES.isTagged(type)) { blocked++; break; }
            }
        }
        return blocked <= 1;
    }

    public double findGroundY(World world, double x, double startY, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        int top = Math.min(world.getMaxHeight() - 1, (int) Math.floor(startY) + 4);
        int bottom = Math.max(world.getMinHeight(), (int) Math.floor(startY) - 36);
        for (int y = top; y >= bottom; y--) {
            if (world.getBlockAt(bx, y, bz).getType().isSolid()) return y + 1.0;
        }
        return startY - 6.0;
    }

    public double findCeilingY(World world, double x, double groundY, double z, double maxSearch) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        int start = (int) Math.floor(groundY) + 2;
        int end = Math.min(world.getMaxHeight() - 1, (int) Math.floor(groundY + maxSearch));
        for (int y = start; y <= end; y++) {
            if (world.getBlockAt(bx, y, bz).getType().isSolid()) return y;
        }
        return groundY + maxSearch;
    }

    public Vector slerpDirection(Vector curr, Vector target, double maxAngleRad) {
        if (target.lengthSquared() < 1e-6) return curr.clone();
        Vector a = curr.lengthSquared() < 1e-6 ? target.clone().normalize() : curr.clone().normalize();
        Vector b = target.clone().normalize();
        double dot = clamp(a.dot(b), -1.0, 1.0);
        if (dot < -0.94) {
            Vector side = a.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
            b = a.clone().add(side.normalize().multiply(1.1)).add(new Vector(0, 0.3, 0)).normalize();
            dot = clamp(a.dot(b), -1.0, 1.0);
        }
        double angle = Math.acos(dot);
        if (angle <= maxAngleRad || angle < 1e-5) return b;
        Vector axis = a.clone().crossProduct(b);
        if (axis.lengthSquared() < 1e-6) return a;
        axis.normalize();
        return a.clone().multiply(Math.cos(maxAngleRad)).add(axis.crossProduct(a).multiply(Math.sin(maxAngleRad))).normalize();
    }

    public Location bezierPoint(Location p0, Location p1, Location p2, double t) {
        double u = 1.0 - t;
        return new Location(p0.getWorld(),
                u * u * p0.getX() + 2 * u * t * p1.getX() + t * t * p2.getX(),
                u * u * p0.getY() + 2 * u * t * p1.getY() + t * t * p2.getY(),
                u * u * p0.getZ() + 2 * u * t * p1.getZ() + t * t * p2.getZ());
    }

    public Vector bezierTangent(Location p0, Location p1, Location p2, double t) {
        double u = 1.0 - t;
        Vector v = new Vector(
                2 * u * (p1.getX() - p0.getX()) + 2 * t * (p2.getX() - p1.getX()),
                2 * u * (p1.getY() - p0.getY()) + 2 * t * (p2.getY() - p1.getY()),
                2 * u * (p1.getZ() - p0.getZ()) + 2 * t * (p2.getZ() - p1.getZ()));
        return v.lengthSquared() > 1e-6 ? v.normalize() : new Vector(0, 0, 1);
    }

    public Location lerpLocation(Location a, Location b, double t) {
        return new Location(a.getWorld(),
                a.getX() + (b.getX() - a.getX()) * t,
                a.getY() + (b.getY() - a.getY()) * t,
                a.getZ() + (b.getZ() - a.getZ()) * t);
    }

    public double easeInOutQuad(double t) {
        return t < 0.5 ? 2.0 * t * t : 1.0 - Math.pow(-2.0 * t + 2.0, 2.0) / 2.0;
    }

    public double clamp(double val, double min, double max) { return Math.max(min, Math.min(max, val)); }

    public float wrapDegrees(float deg) {
        float d = deg % 360f;
        if (d >= 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }
}