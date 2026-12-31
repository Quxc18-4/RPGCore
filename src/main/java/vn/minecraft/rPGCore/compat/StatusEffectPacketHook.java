package vn.minecraft.rPGCore.compat;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import vn.minecraft.rPGCore.RPGCore;

import java.util.logging.Logger;

/**
 * Gửi packet ảo ENTITY_EFFECT / REMOVE_ENTITY_EFFECT riêng cho Player qua ProtocolLib
 * để hiển thị tim xanh (POISON), tim đen (WITHER) và icon góc phải mà không kích hoạt Vanilla logic.
 */
public final class StatusEffectPacketHook {

    private static final byte FLAG_AMBIENT = 0x01;
    private static final byte FLAG_SHOW_PARTICLES = 0x02;
    private static final byte FLAG_SHOW_ICON = 0x04;

    private static boolean enabled = false;
    private static boolean warnedLayoutError = false;
    private static ProtocolManager protocolManager;
    private static Logger logger;

    private StatusEffectPacketHook() {}

    public static void init(RPGCore core) {
        logger = (core != null) ? core.getLogger() : Bukkit.getLogger();
        if (!Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            enabled = false;
            protocolManager = null;
            return;
        }
        try {
            protocolManager = ProtocolLibrary.getProtocolManager();
            enabled = (protocolManager != null);
            warnedLayoutError = false;
        } catch (Throwable t) {
            enabled = false;
            protocolManager = null;
            logger.warning("[StatusEffectPacketHook] Khong the khoi tao ProtocolLib: " + t.getMessage());
        }
    }

    public static void shutdown() {
        enabled = false;
        protocolManager = null;
    }

    public static boolean isEnabled() {
        return enabled && protocolManager != null;
    }

    /**
     * @param durationTicks số tick hiển thị; truyền -1 cho hiệu ứng vô hạn.
     */
    public static void sendEffect(Player player, PotionEffectType type, int amplifier,
                                  int durationTicks, boolean showParticles, boolean showIcon) {
        if (!isEnabled() || player == null || !player.isOnline() || type == null) return;
        int safeAmp = Math.max(0, Math.min(amplifier, 255));
        int safeDur = (durationTicks == -1) ? -1 : Math.max(1, durationTicks);

        byte flags = 0;
        if (showParticles) flags |= FLAG_SHOW_PARTICLES;
        if (showIcon) flags |= FLAG_SHOW_ICON;

        try {
            PacketContainer packet = protocolManager.createPacket(PacketType.Play.Server.ENTITY_EFFECT);
            packet.getIntegers().write(0, player.getEntityId());
            packet.getEffectTypes().write(0, type);

            int intCount = packet.getIntegers().size();
            if (intCount >= 3) {
                // Paper/Minecraft 1.20.5 - 1.21.11: entityId (0), amplifier VarInt (1), duration VarInt (2), flags byte (0)
                packet.getIntegers().write(1, safeAmp);
                packet.getIntegers().write(2, safeDur);
                packet.getBytes().write(0, flags);
            } else {
                // Fallback cho bản ProtocolLib cũ (< 1.20.5): amplifier là byte (0), flags byte (1), duration int (1)
                packet.getBytes().write(0, (byte) safeAmp);
                packet.getIntegers().write(1, safeDur);
                packet.getBytes().write(1, flags);
            }

            protocolManager.sendServerPacket(player, packet);
        } catch (Throwable t) {
            logOnce(t);
        }
    }

    public static void removeEffect(Player player, PotionEffectType type) {
        if (!isEnabled() || player == null || !player.isOnline() || type == null) return;
        try {
            PacketContainer packet = protocolManager.createPacket(PacketType.Play.Server.REMOVE_ENTITY_EFFECT);
            packet.getIntegers().write(0, player.getEntityId());
            packet.getEffectTypes().write(0, type);
            protocolManager.sendServerPacket(player, packet);
        } catch (Throwable t) {
            logOnce(t);
        }
    }

    private static void logOnce(Throwable t) {
        if (warnedLayoutError) return;
        warnedLayoutError = true;
        if (logger != null) {
            logger.warning("[StatusEffectPacketHook] Loi gui packet (kiem tra phien ban ProtocolLib cho Paper 1.21.11): "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }
}