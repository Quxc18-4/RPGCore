package vn.minecraft.rPGCore.commands;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import vn.minecraft.rPGCore.managers.StatusEffectManager;

import java.util.UUID;

public class ApplyRootCommand implements CommandExecutor {

    private static final double MAX_SECONDS = 60.0;

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission("rpgcore.admin.applyroot")) {
            sender.sendMessage("§cBạn không có quyền dùng lệnh này.");
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage("§eDùng: /applyroot <player|uuid> <giây> [resist|forced]");
            return true;
        }

        LivingEntity target = resolveTarget(args[0]);
        if (target == null || !target.isValid() || target.isDead()) {
            return true; // Tránh spam console khi target của MythicMobs vừa chết/thoát
        }

        double seconds;
        try {
            seconds = Double.parseDouble(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage("§cSố giây không hợp lệ: " + args[1]);
            return true;
        }
        if (!Double.isFinite(seconds) || seconds <= 0.0) return true;

        int ticks = Math.max(1, (int) Math.round(Math.min(MAX_SECONDS, seconds) * 20.0));
        boolean forced = args.length >= 3 && args[2].equalsIgnoreCase("forced");

        if (forced) {
            StatusEffectManager.applyForcedRoot(target, ticks);
        } else {
            StatusEffectManager.applyResistableRoot(target, ticks);
        }
        return true;
    }

    private LivingEntity resolveTarget(String raw) {
        Player p = Bukkit.getPlayerExact(raw);
        if (p != null) return p;
        try {
            Entity e = Bukkit.getEntity(UUID.fromString(raw));
            return (e instanceof LivingEntity le) ? le : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}