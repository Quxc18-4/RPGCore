package vn.minecraft.rPGCore.skills.summoner.dragon.core;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig;
import vn.minecraft.rPGCore.skills.summoner.dragon.config.DragonConfig.DragonState;
import vn.minecraft.rPGCore.skills.summoner.DragonSummonUltimateSkill;

import java.util.Map;
import java.util.UUID;

public class DragonEventListener implements Listener {

    private final JavaPlugin plugin;
    private final Map<UUID, DragonSession> sessions;

    public DragonEventListener(JavaPlugin plugin, Map<UUID, DragonSession> sessions) {
        this.plugin = plugin;
        this.sessions = sessions;
    }

    private boolean isOurDragon(Entity e) {
        return e.hasMetadata(DragonConfig.META_DRAGON_ULT)
                || (e instanceof ComplexEntityPart part && part.getParent().hasMetadata(DragonConfig.META_DRAGON_ULT));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (isOurDragon(e.getEntity())) { e.blockList().clear(); e.setCancelled(true); }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        if (isOurDragon(e.getEntity())) {
            e.getEntity().setFireTicks(0);
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent e) {
        if (isOurDragon(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVanillaDamage(EntityDamageByEntityEvent e) {
        if (isOurDragon(e.getDamager()) || isOurDragon(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
        DragonSession s = sessions.get(p.getUniqueId());
        if (s != null && !s.isEnded() && s.getState() == DragonState.MOUNTED) { e.setCancelled(true); return; }
        long exp = DragonCombatService.readLong(p, DragonConfig.META_FALL_IMMUNE);
        if (exp > System.currentTimeMillis()) e.setCancelled(true);
        else if (exp > 0L) p.removeMetadata(DragonConfig.META_FALL_IMMUNE, plugin);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractDragon(PlayerInteractAtEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !isOurDragon(e.getRightClicked())) return;
        Player p = e.getPlayer();
        DragonSession s = sessions.get(p.getUniqueId());
        if (s == null || s.isEnded() || s.indoorMode() || s.getState() == DragonState.ASCEND_BURST_WARNING || s.getState() == DragonState.SUMMON_ARRIVAL) return;

        Entity root = (e.getRightClicked() instanceof ComplexEntityPart part) ? part.getParent() : e.getRightClicked();
        if (!s.isMainDragon(root)) return;
        e.setCancelled(true);
        if (s.getState() == DragonState.LANDED_HOLD) s.mountOwner();
        else if (s.getState() != DragonState.MOUNTED) {
            p.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText("§6[Long Vương] §7Bấm §eShift + Chuột phải §7để gọi hạ xuống rồi cưỡi!"));
        }
    }

    @EventHandler
    public void onMountedInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL) return;
        DragonSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.isEnded() || s.getState() != DragonState.MOUNTED) return;
        e.setCancelled(true);
        boolean active = s.toggleMountCruise();
        e.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(
                active ? "§6[Long Vương] §aĐang bay theo hướng nhìn §8| §7Click dừng • §eShift §7xuống"
                        : "§6[Long Vương] §eĐang dừng lơ lửng §8| §7Click bay tiếp • §eShift §7xuống"));
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        DragonSession s = sessions.get(p.getUniqueId());
        if (s != null && s.isSeat(e.getDismounted())) s.onOwnerDismounted();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        DragonSummonUltimateSkill.syncCooldownMeta(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        DragonSummonUltimateSkill.syncCooldownMeta(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        DragonSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && !s.isEnded()) s.cleanup(true, true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        DragonSession s = sessions.get(e.getEntity().getUniqueId());
        if (s != null && !s.isEnded()) s.cleanup(true, true);
    }
}