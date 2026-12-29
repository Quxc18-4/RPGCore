package vn.minecraft.rPGCore.playercommunication.managers;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.playercommunication.models.Arena;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;

public class DuelManager {
    private final RPGCore plugin;

    private final Map<UUID, UUID> duelRequests = new HashMap<>();
    private final Map<UUID, Location> oldLocations = new HashMap<>();
    private final Map<UUID, Arena> activeDuels = new HashMap<>();
    private final Map<UUID, UUID> duelOpponents = new HashMap<>();

    // [TASK MỚI]: Lưu bộ đếm giờ Timeout
    private final Map<UUID, BukkitTask> duelTimeouts = new HashMap<>();

    public DuelManager(RPGCore plugin) {
        this.plugin = plugin;
    }

    public void sendDuelRequest(Player sender, Player receiver) {
        if (activeDuels.containsKey(sender.getUniqueId()) || activeDuels.containsKey(receiver.getUniqueId())) {
            sender.sendMessage("§cMột trong hai người đang ở trong một trận đấu khác!");
            return;
        }

        duelRequests.put(receiver.getUniqueId(), sender.getUniqueId());
        sender.sendMessage("§aĐã gửi lời mời thách đấu tới §e" + receiver.getName());
        receiver.sendMessage("§c§l[Thách Đấu] §b" + sender.getName() + " §fmuốn giao lưu võ thuật với bạn!");
        receiver.sendMessage("§7Gõ §a/duel accept §7để đồng ý.");

        Bukkit.getScheduler().runTaskLater(plugin, () -> duelRequests.remove(receiver.getUniqueId(), sender.getUniqueId()), 20L * 30);
    }

    public void acceptDuel(Player receiver) {
        UUID senderId = duelRequests.remove(receiver.getUniqueId());
        if (senderId == null) {
            receiver.sendMessage("§cBạn không có lời mời thách đấu nào!");
            return;
        }

        Player sender = Bukkit.getPlayer(senderId);
        if (sender == null || !sender.isOnline()) {
            receiver.sendMessage("§cĐối thủ đã Offline!");
            return;
        }

        Arena freeArena = plugin.getArenaManager().getFreeArena();
        if (freeArena == null) {
            sender.sendMessage("§cHiện tại không có map nào rảnh. Vui lòng thử lại sau!");
            receiver.sendMessage("§cHiện tại không có map nào rảnh. Vui lòng thử lại sau!");
            return;
        }

        startDuel(sender, receiver, freeArena);
    }

    private void startDuel(Player p1, Player p2, Arena arena) {
        arena.setOccupied(true);

        oldLocations.put(p1.getUniqueId(), p1.getLocation());
        oldLocations.put(p2.getUniqueId(), p2.getLocation());
        duelOpponents.put(p1.getUniqueId(), p2.getUniqueId());
        duelOpponents.put(p2.getUniqueId(), p1.getUniqueId());
        activeDuels.put(p1.getUniqueId(), arena);
        activeDuels.put(p2.getUniqueId(), arena);

        p1.setMetadata("IN_DUEL", new FixedMetadataValue(plugin, true));
        p2.setMetadata("IN_DUEL", new FixedMetadataValue(plugin, true));

        preparePlayerForDuel(p1);
        preparePlayerForDuel(p2);

        p1.teleport(arena.getSpawn1());
        p2.teleport(arena.getSpawn2());

        p1.sendMessage("§e§lTRẬN ĐẤU BẮT ĐẦU! §fBạn đang đối đầu với §c" + p2.getName());
        p2.sendMessage("§e§lTRẬN ĐẤU BẮT ĐẦU! §fBạn đang đối đầu với §c" + p1.getName());

        // ==========================================
        // [TASK MỚI]: BỘ ĐẾM 5 PHÚT (TIMEOUT)
        // ==========================================
        BukkitTask timeoutTask = new BukkitRunnable() {
            @Override
            public void run() {
                endDuelDraw(p1, p2);
            }
        }.runTaskLater(plugin, 20L * 60 * 5); // 5 phút (6000 ticks)

        duelTimeouts.put(p1.getUniqueId(), timeoutTask);
    }

    // Xử lý khi Hết Giờ (Hòa)
    private void endDuelDraw(Player p1, Player p2) {
        Arena arena = activeDuels.remove(p1.getUniqueId());
        if (arena != null) arena.setOccupied(false);
        activeDuels.remove(p2.getUniqueId());
        duelOpponents.remove(p1.getUniqueId());
        duelOpponents.remove(p2.getUniqueId());

        if (p1 != null && p1.isOnline()) {
            p1.sendMessage("§e§lHÒA NHAU! §fTrận đấu vượt quá 5 phút nên bị hủy bỏ.");
            restorePlayerAfterDuel(p1);
        }
        if (p2 != null && p2.isOnline()) {
            p2.sendMessage("§e§lHÒA NHAU! §fTrận đấu vượt quá 5 phút nên bị hủy bỏ.");
            restorePlayerAfterDuel(p2);
        }
    }

    public void endDuel(Player loser, Player winner, boolean disconnected) {
        UUID loserId = (loser != null) ? loser.getUniqueId() : null;
        UUID winnerId = (winner != null) ? winner.getUniqueId()
                : (loserId != null ? duelOpponents.get(loserId) : null);

        Arena arena = (loserId != null) ? activeDuels.remove(loserId) : null;
        if (arena == null && winnerId != null) {
            arena = activeDuels.remove(winnerId);
        }
        if (arena != null) arena.setOccupied(false);

        if (loserId != null) {
            activeDuels.remove(loserId);
            duelOpponents.remove(loserId);
        }
        if (winnerId != null) {
            activeDuels.remove(winnerId);
            duelOpponents.remove(winnerId);
        }

        if (winner != null && winner.isOnline()) {
            if (!disconnected) {
                winner.sendMessage("§a§lCHIẾN THẮNG! §fBạn đã hạ gục " + (loser != null ? loser.getName() : "đối thủ") + ".");
            } else {
                winner.sendMessage("§a§lCHIẾN THẮNG! §fĐối thủ đã bỏ chạy (Thoát game).");
            }
            restorePlayerAfterDuel(winner);
        } else if (winnerId != null) {
            BukkitTask wt = duelTimeouts.remove(winnerId);
            if (wt != null) wt.cancel();
            oldLocations.remove(winnerId);
        }

        if (loser != null) {
            if (!disconnected && loser.isOnline()) {
                loser.sendMessage("§c§lBẠN ĐÃ THUA! §f" + (winner != null ? winner.getName() : "Đối thủ") + " đã đánh bại bạn.");
            }
            restorePlayerAfterDuel(loser);
        }
    }

    public void preparePlayerForDuel(Player p) {
        if (p == null || !p.isOnline()) return;
        StatusEffectManager.cleanseNegativeEffects(p);
        p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
        p.setFoodLevel(20);
        p.setFireTicks(0);

        vn.minecraft.rPGCore.player.RPGPlayer rpgP = plugin.getPlayerManager().getRPGPlayer(p.getUniqueId());
        if (rpgP != null) {
            rpgP.setCurrentResource(rpgP.getTotalMaxResource());
        }
    }

    public void restorePlayerAfterDuel(Player p) {
        if (p == null) return;
        UUID id = p.getUniqueId();

        // Luôn hủy timeout & dọn vị trí cũ kể cả khi người chơi đã offline
        BukkitTask t = duelTimeouts.remove(id);
        if (t != null) t.cancel();
        Location oldLoc = oldLocations.remove(id);

        if (!p.isOnline()) return;

        p.removeMetadata("IN_DUEL", plugin);
        preparePlayerForDuel(p);
        if (oldLoc != null) p.teleport(oldLoc);
    }

    // ==========================================
    // [TASK MỚI]: BỘ GIẢI CỨU KHI SERVER TẮT ĐỘT NGỘT
    // ==========================================
    public void forceEndAllDuels() {
        for (UUID playerId : new HashSet<>(activeDuels.keySet())) {
            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline()) {
                p.sendMessage("§c§l[!] §cMáy chủ đang tắt/khởi động lại. Trận đấu buộc phải kết thúc!");
                restorePlayerAfterDuel(p); // Ép dịch chuyển về chỗ cũ
            }
        }

        // Dọn dẹp sạch sẽ RAM
        activeDuels.clear();
        duelOpponents.clear();
        oldLocations.clear();
        duelTimeouts.values().forEach(BukkitTask::cancel);
        duelTimeouts.clear();
    }

    public UUID getOpponent(UUID playerId) { return duelOpponents.get(playerId); }
    public boolean isInDuel(Player p) { return activeDuels.containsKey(p.getUniqueId()); }
}