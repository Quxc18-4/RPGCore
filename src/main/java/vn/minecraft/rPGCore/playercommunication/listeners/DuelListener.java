package vn.minecraft.rPGCore.playercommunication.listeners;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.MetadataValue;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.playercommunication.managers.DuelManager;

import java.util.List;
import java.util.UUID;

public class DuelListener implements Listener {
    private final RPGCore plugin;

    public DuelListener(RPGCore plugin) {
        this.plugin = plugin;
    }

    private Player resolveAttackerPlayer(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        if (damager != null && damager.hasMetadata("Summoner_Pet")) {
            List<MetadataValue> meta = damager.getMetadata("Summoner_Pet");
            if (meta != null && !meta.isEmpty()) {
                try {
                    return Bukkit.getPlayer(UUID.fromString(meta.get(0).asString()));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return null;
    }

    // ==========================================
    // CAN THIỆP GIẢM SÁT THƯƠNG ĐẤU TRƯỜNG (AN TOÀN)
    // Dùng HIGH để các lớp khiên ảo (Absorption) chạy sau nó.
    // ==========================================
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDuelDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;

        Player attacker = resolveAttackerPlayer(event.getDamager());
        if (attacker == null || attacker.equals(victim)) return;

        DuelManager dm = plugin.getDuelManager();
        if (dm == null || !dm.isInDuel(victim) || !dm.isInDuel(attacker)) return;

        UUID expectedOpponent = dm.getOpponent(victim.getUniqueId());
        if (expectedOpponent == null || !expectedOpponent.equals(attacker.getUniqueId())) return;

        double duelMult = (plugin.getConfig() != null)
                ? plugin.getConfig().getDouble("pvp.duel-damage-multiplier", 0.35)
                : 0.35;
        if (!Double.isFinite(duelMult) || duelMult < 0.0) {
            duelMult = 0.35;
        }

        event.setDamage(event.getDamage() * duelMult);
    }

    // ==========================================
    // CAN THIỆP CÁI CHẾT (CHỐNG MẤT ĐỒ & EXP)
    // ==========================================
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDuelDeath(PlayerDeathEvent event) {
        Player loser = event.getEntity();
        DuelManager dm = plugin.getDuelManager();
        if (dm == null || !dm.isInDuel(loser)) return;

        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setDeathMessage(null);

        UUID winnerId = dm.getOpponent(loser.getUniqueId());

        // Chờ 2 tick để respawn sạch, kiểm tra lại isInDuel tránh race với timeout/quit
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!dm.isInDuel(loser)) return;

            if (loser.isOnline() && loser.isDead()) {
                loser.spigot().respawn();
            }
            Player winner = (winnerId != null) ? Bukkit.getPlayer(winnerId) : null;
            boolean winnerOffline = (winner == null || !winner.isOnline());
            dm.endDuel(loser, winner, winnerOffline);
        }, 2L);
    }

    // ==========================================
    // BẮT SỰ KIỆN THOÁT GAME GIỮA CHỪNG QUY HÀNG
    // ==========================================
    @EventHandler
    public void onDuelQuit(PlayerQuitEvent event) {
        Player quitter = event.getPlayer();
        DuelManager dm = plugin.getDuelManager();
        if (dm == null || !dm.isInDuel(quitter)) return;

        UUID winnerId = dm.getOpponent(quitter.getUniqueId());
        Player winner = (winnerId != null) ? Bukkit.getPlayer(winnerId) : null;
        dm.endDuel(quitter, winner, true);
    }
}