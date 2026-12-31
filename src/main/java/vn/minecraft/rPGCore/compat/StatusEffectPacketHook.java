package vn.minecraft.rPGCore.compat;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import vn.minecraft.rPGCore.RPGCore;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Gửi packet ảo ClientboundUpdateMobEffectPacket / ClientboundRemoveMobEffectPacket riêng cho Player
 * qua NMS reflection (Paper Mojang-mapped, không suffix version) để hiển thị tim xanh (POISON),
 * tim đen (WITHER) và icon góc phải mà không kích hoạt Vanilla logic hay đụng WrappedRegistry của ProtocolLib.
 */
public final class StatusEffectPacketHook {

    private static boolean enabled = false;
    private static boolean warnedLayoutError = false;
    private static Logger logger;

    private static Method bukkitToMinecraftHolderMethod;
    private static Constructor<?> mobEffectInstanceCtor;
    private static Constructor<?> updatePacketCtor;
    private static boolean updatePacketHasBlend = true;
    private static Constructor<?> removePacketCtor;
    private static Method craftPlayerGetHandleMethod;
    private static Field connectionField;
    private static Method sendPacketMethod;

    private StatusEffectPacketHook() {}

    public static void init(RPGCore core) {
        logger = (core != null) ? core.getLogger() : Bukkit.getLogger();
        warnedLayoutError = false;
        String stage = "Holder";
        try {
            Class<?> holderClass = Class.forName("net.minecraft.core.Holder");

            stage = "Packet";
            Class<?> packetClass = Class.forName("net.minecraft.network.protocol.Packet");

            stage = "MobEffectInstance";
            Class<?> mobEffectInstanceClass = Class.forName("net.minecraft.world.effect.MobEffectInstance");

            stage = "ClientboundUpdateMobEffectPacket";
            Class<?> updatePacketClass = Class.forName("net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket");

            stage = "ClientboundRemoveMobEffectPacket";
            Class<?> removePacketClass = Class.forName("net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket");

            stage = "CraftPotionEffectType.bukkitToMinecraftHolder";
            Class<?> craftPotionEffectTypeClass = Class.forName("org.bukkit.craftbukkit.potion.CraftPotionEffectType");
            bukkitToMinecraftHolderMethod = craftPotionEffectTypeClass.getMethod("bukkitToMinecraftHolder", PotionEffectType.class);

            stage = "MobEffectInstance.<init>";
            mobEffectInstanceCtor = mobEffectInstanceClass.getConstructor(
                    holderClass, int.class, int.class, boolean.class, boolean.class, boolean.class
            );

            stage = "ClientboundUpdateMobEffectPacket.<init>";
            try {
                // Minecraft 1.20.5 - 1.21.11: (entityId, MobEffectInstance, blend)
                updatePacketCtor = updatePacketClass.getConstructor(int.class, mobEffectInstanceClass, boolean.class);
                updatePacketHasBlend = true;
            } catch (NoSuchMethodException ignored) {
                updatePacketCtor = updatePacketClass.getConstructor(int.class, mobEffectInstanceClass);
                updatePacketHasBlend = false;
            }

            stage = "ClientboundRemoveMobEffectPacket.<init>";
            removePacketCtor = removePacketClass.getConstructor(int.class, holderClass);

            stage = "CraftPlayer.getHandle";
            Class<?> craftPlayerClass = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer");
            craftPlayerGetHandleMethod = craftPlayerClass.getMethod("getHandle");

            stage = "ServerPlayer.connection";
            Class<?> serverPlayerClass = Class.forName("net.minecraft.server.level.ServerPlayer");
            connectionField = serverPlayerClass.getField("connection");

            stage = "connection.send";
            sendPacketMethod = connectionField.getType().getMethod("send", packetClass);

            enabled = true;
            logger.info("[StatusEffectPacketHook] Da khoi tao gui packet ENTITY_EFFECT qua NMS reflection.");
        } catch (Throwable t) {
            enabled = false;
            clearRefs();
            logOnce("init:" + stage, t);
        }
    }

    public static void shutdown() {
        enabled = false;
        clearRefs();
    }

    public static boolean isEnabled() {
        return enabled && sendPacketMethod != null;
    }

    /**
     * @param durationTicks số tick hiển thị; truyền -1 cho hiệu ứng vô hạn.
     */
    public static void sendEffect(Player player, PotionEffectType type, int amplifier,
                                  int durationTicks, boolean showParticles, boolean showIcon) {
        if (!isEnabled() || player == null || !player.isOnline() || type == null) return;
        int safeAmp = Math.max(0, Math.min(amplifier, 255));
        int safeDur = (durationTicks == -1) ? -1 : Math.max(1, durationTicks);

        String stage = "toHolder";
        try {
            Object holder = bukkitToMinecraftHolderMethod.invoke(null, type);
            if (holder == null) return;

            stage = "newMobEffectInstance";
            Object effectInstance = mobEffectInstanceCtor.newInstance(
                    holder, safeDur, safeAmp, false, showParticles, showIcon
            );

            stage = "newUpdatePacket";
            Object packet = updatePacketHasBlend
                    ? updatePacketCtor.newInstance(player.getEntityId(), effectInstance, false)
                    : updatePacketCtor.newInstance(player.getEntityId(), effectInstance);

            stage = "sendPacket";
            sendPacket(player, packet);
        } catch (Throwable t) {
            logOnce("sendEffect:" + stage, t);
        }
    }

    public static void removeEffect(Player player, PotionEffectType type) {
        if (!isEnabled() || player == null || !player.isOnline() || type == null) return;

        String stage = "toHolder";
        try {
            Object holder = bukkitToMinecraftHolderMethod.invoke(null, type);
            if (holder == null) return;

            stage = "newRemovePacket";
            Object packet = removePacketCtor.newInstance(player.getEntityId(), holder);

            stage = "sendPacket";
            sendPacket(player, packet);
        } catch (Throwable t) {
            logOnce("removeEffect:" + stage, t);
        }
    }

    private static void sendPacket(Player player, Object packet) throws Exception {
        Object serverPlayer = craftPlayerGetHandleMethod.invoke(player);
        if (serverPlayer == null) return;
        Object connection = connectionField.get(serverPlayer);
        if (connection == null) return;
        sendPacketMethod.invoke(connection, packet);
    }

    private static void clearRefs() {
        bukkitToMinecraftHolderMethod = null;
        mobEffectInstanceCtor = null;
        updatePacketCtor = null;
        updatePacketHasBlend = true;
        removePacketCtor = null;
        craftPlayerGetHandleMethod = null;
        connectionField = null;
        sendPacketMethod = null;
    }

    private static void logOnce(String stage, Throwable t) {
        if (warnedLayoutError) return;
        warnedLayoutError = true;
        if (logger != null) {
            Throwable root = t;
            int depth = 0;
            while (root.getCause() != null && root.getCause() != root && depth++ < 8) {
                root = root.getCause();
            }
            logger.log(
                    Level.WARNING,
                    "[StatusEffectPacketHook] Loi gui packet tai [" + stage + "] -> "
                            + t.getClass().getSimpleName()
                            + " | root=" + root.getClass().getName() + ": " + root.getMessage(),
                    t
            );
        }
    }
}