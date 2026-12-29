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
    private static final int HARD_CAP_DISPLAYS = 240;
    private static final Set<TextDisplay> ACTIVE_DISPLAYS = ConcurrentHashMap.newKeySet();

    public static void spawn(LivingEntity target, double damage, boolean isCrit,
                             boolean isMagic, boolean isPet, boolean isWeakSwing) {
        RPGCore core = RPGCore.getInstance();
        if (core == null || target == null || !target.isValid()) return;
        if (!Double.isFinite(damage) || damage <= 0.0) return;

        int activeCount = ACTIVE_DISPLAYS.size();
        if (activeCount >= HARD_CAP_DISPLAYS || (activeCount >= MAX_ACTIVE_DISPLAYS && !isCrit)) return;

        World world = target.getWorld();
        if (world == null) return;

        ThreadLocalRandom rand = ThreadLocalRandom.current();
        double spread = Math.max(0.45, target.getWidth() * 0.55 + 0.15);
        double offsetX = (rand.nextDouble() * 2.0 - 1.0) * spread;
        double offsetZ = (rand.nextDouble() * 2.0 - 1.0) * spread;
        double offsetY = rand.nextDouble() * 0.30;
        double baseY = Math.min(target.getHeight() + 0.35, 3.2) + offsetY;
        Location spawnLoc = target.getLocation().add(offsetX, baseY, offsetZ);

        String formatted = formatDamage(damage);
        String text = buildDisplayText(formatted, isCrit, isMagic, isPet, isWeakSwing);

        final float startScale = isCrit ? 1.45f : ((isPet || isWeakSwing) ? 0.85f : 1.05f);
        final float endScale = isCrit ? 0.85f : ((isPet || isWeakSwing) ? 0.55f : 0.65f);
        final float driftX = (float) (offsetX * 0.25);
        final float driftZ = (float) (offsetZ * 0.25);
        final float riseY = isCrit ? 1.15f : 0.85f;

        TextDisplay display = world.spawn(spawnLoc, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.setBillboard(Display.Billboard.CENTER);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setLineWidth(200);
            td.setShadowed(true);
            td.setDefaultBackground(false);
            td.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            td.setBrightness(new Display.Brightness(15, 15));
            td.setSeeThrough(false);
            td.setViewRange(0.6f);
            td.setText(text);
            td.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new AxisAngle4f(),
                    new Vector3f(startScale, startScale, startScale),
                    new AxisAngle4f()
            ));
        });

        ACTIVE_DISPLAYS.add(display);

        // Chờ 1 tick mới bật interpolation để client nội suy mượt từ vị trí gốc
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!display.isValid()) {
                    ACTIVE_DISPLAYS.remove(display);
                    return;
                }
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(14);
                display.setTransformation(new Transformation(
                        new Vector3f(driftX, riseY, driftZ),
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

    private static String buildDisplayText(String formatted, boolean isCrit,
                                           boolean isMagic, boolean isPet, boolean isWeakSwing) {
        if (isCrit) {
            if (isPet) return "§a§l" + formatted + "§6§l!";
            if (isMagic) return "§b§l" + formatted + "§6§l!";
            return "§6§l" + formatted + "!";
        }
        if (isPet) return "§a" + formatted;
        if (isWeakSwing) return "§7" + formatted;
        if (isMagic) return "§b" + formatted;
        return "§f" + formatted;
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
        if (amount >= 999_995_000.0) {
            return trimZeros(String.format(Locale.US, "%.2f", amount / 1_000_000_000.0)) + "B";
        }
        if (amount >= 999_950.0) {
            return trimZeros(String.format(Locale.US, "%.2f", amount / 1_000_000.0)) + "M";
        }
        if (amount >= 999.5) {
            return trimZeros(String.format(Locale.US, "%.1f", amount / 1_000.0)) + "K";
        }
        return String.valueOf(Math.max(1L, Math.round(amount)));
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