package vn.minecraft.rPGCore.managers;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import vn.minecraft.rPGCore.RPGCore;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class FloatingDamageManager {

    private static final int MAX_ACTIVE_DISPLAYS = 120;
    private static final Set<TextDisplay> ACTIVE_DISPLAYS = ConcurrentHashMap.newKeySet();

    public static void spawn(LivingEntity target, double damage, boolean isCrit,
                             boolean isMagic, boolean isPet, boolean isWeakSwing) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || target == null || !target.isValid()) return;
        if (!Double.isFinite(damage) || damage <= 0.0) return;
        if (ACTIVE_DISPLAYS.size() >= MAX_ACTIVE_DISPLAYS && !isCrit) return;

        World world = target.getWorld();
        if (world == null) return;

        ThreadLocalRandom rand = ThreadLocalRandom.current();
        double offsetX = (rand.nextDouble() - 0.5) * 0.90;
        double offsetZ = (rand.nextDouble() - 0.5) * 0.90;
        double offsetY = rand.nextDouble() * 0.35;
        Location spawnLoc = target.getLocation().add(offsetX, target.getHeight() + 0.15 + offsetY, offsetZ);

        String formatted = formatDamage(damage);
        String text;
        if (isCrit) {
            text = "§6§l" + formatted + "!";
        } else if (isPet) {
            text = "§a" + formatted;
        } else if (isWeakSwing) {
            text = "§7" + formatted;
        } else if (isMagic) {
            text = "§b" + formatted;
        } else {
            text = "§f" + formatted;
        }

        final float startScale = isCrit ? 1.35f : ((isPet || isWeakSwing) ? 0.85f : 1.0f);
        final float endScale = startScale * (isCrit ? 1.10f : 0.90f);
        final float riseY = isCrit ? 1.05f : 0.80f;

        TextDisplay display = world.spawn(spawnLoc, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setDefaultBackground(false);
            td.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            td.setSeeThrough(false);
            td.setViewRange(0.4f);
            td.setText(text);
            td.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(),
                    new Vector3f(startScale, startScale, startScale),
                    new AxisAngle4f()
            ));
        });

        ACTIVE_DISPLAYS.add(display);

        // Chờ 1 tick mới bật interpolation để client nội suy mượt từ vị trí gốc lên trên
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!display.isValid()) return;
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(14);
                display.setTransformation(new Transformation(
                        new Vector3f(0f, riseY, 0f),
                        new AxisAngle4f(),
                        new Vector3f(endScale, endScale, endScale),
                        new AxisAngle4f()
                ));
            }
        }.runTaskLater(core, 1L);

        new BukkitRunnable() {
            @Override
            public void run() {
                ACTIVE_DISPLAYS.remove(display);
                if (display.isValid()) {
                    display.remove();
                }
            }
        }.runTaskLater(core, 18L);
    }

    public static void cleanupAll() {
        for (TextDisplay td : new ArrayList<>(ACTIVE_DISPLAYS)) {
            if (td != null && td.isValid()) {
                td.remove();
            }
        }
        ACTIVE_DISPLAYS.clear();
    }

    public static String formatDamage(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) return "0";
        if (amount >= 1_000_000_000.0) {
            return trimZeros(String.format(Locale.US, "%.2f", amount / 1_000_000_000.0)) + "B";
        }
        if (amount >= 1_000_000.0) {
            return trimZeros(String.format(Locale.US, "%.2f", amount / 1_000_000.0)) + "M";
        }
        if (amount >= 1_000.0) {
            return trimZeros(String.format(Locale.US, "%.1f", amount / 1_000.0)) + "K";
        }
        return String.valueOf(Math.round(amount));
    }

    private static String trimZeros(String value) {
        int dot = value.indexOf('.');
        if (dot < 0) return value;
        int end = value.length();
        while (end > dot + 1 && value.charAt(end - 1) == '0') {
            end--;
        }
        if (end == dot + 1 && value.charAt(end - 1) == '.') {
            end--;
        }
        return value.substring(0, end);
    }
}