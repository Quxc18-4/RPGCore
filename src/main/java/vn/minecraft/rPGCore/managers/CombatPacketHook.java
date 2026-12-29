package vn.minecraft.rPGCore.managers;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedParticle;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import vn.minecraft.rPGCore.RPGCore;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class CombatPacketHook {

    private static PacketAdapter listener;
    private static final Map<UUID, Long> LAST_HURT_ANIM_AT = new ConcurrentHashMap<>();

    public static boolean register(RPGCore plugin) {
        if (plugin == null) return false;
        unregister();

        final long hurtAnimCooldownMs = Math.max(0L, plugin.getConfig().getLong("combat.hurt-anim-cooldown-ms", 500L));
        ProtocolManager protocolManager = ProtocolLibrary.getProtocolManager();

        listener = new PacketAdapter(
                plugin,
                ListenerPriority.NORMAL,
                PacketType.Play.Server.WORLD_PARTICLES,
                PacketType.Play.Server.HURT_ANIMATION
        ) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.isCancelled()) return;

                if (event.getPacketType() == PacketType.Play.Server.WORLD_PARTICLES) {
                    WrappedParticle<?> particle = event.getPacket().getNewParticles().readSafely(0);
                    if (particle != null && particle.getParticle() == Particle.DAMAGE_INDICATOR) {
                        event.setCancelled(true);
                    }
                    return;
                }

                if (hurtAnimCooldownMs > 0L && event.getPacketType() == PacketType.Play.Server.HURT_ANIMATION) {
                    Player receiver = event.getPlayer();
                    if (receiver == null) return;

                    Integer entityId = event.getPacket().getIntegers().readSafely(0);
                    if (entityId == null || entityId != receiver.getEntityId()) return;

                    UUID receiverId = receiver.getUniqueId();
                    long now = System.currentTimeMillis();
                    if (LAST_HURT_ANIM_AT.size() > 256) {
                        LAST_HURT_ANIM_AT.entrySet().removeIf(e -> e.getValue() == null || (now - e.getValue()) > 10_000L);
                    }

                    AtomicBoolean allowed = new AtomicBoolean(false);
                    LAST_HURT_ANIM_AT.compute(receiverId, (k, prev) -> {
                        if (prev == null || (now - prev) >= hurtAnimCooldownMs) {
                            allowed.set(true);
                            return now;
                        }
                        return prev;
                    });

                    if (!allowed.get()) {
                        event.setCancelled(true);
                    }
                }
            }
        };

        protocolManager.addPacketListener(listener);
        plugin.getLogger().info("[RPGCore] Da bat loc packet DAMAGE_INDICATOR & chong giat man hinh HURT_ANIMATION (ProtocolLib).");
        return true;
    }

    public static void unregister() {
        if (listener != null) {
            try {
                ProtocolLibrary.getProtocolManager().removePacketListener(listener);
            } catch (Throwable ignored) {}
            listener = null;
        }
        LAST_HURT_ANIM_AT.clear();
    }

    public static void cleanupPlayer(UUID uuid) {
        if (uuid != null) {
            LAST_HURT_ANIM_AT.remove(uuid);
        }
    }
}