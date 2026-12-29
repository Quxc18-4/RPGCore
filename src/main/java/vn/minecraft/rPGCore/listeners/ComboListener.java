package vn.minecraft.rPGCore.listeners;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.player.PlayerManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.ISkill;
import vn.minecraft.rPGCore.skills.SkillManager;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class ComboListener implements Listener {

    private final JavaPlugin plugin;
    private final PlayerManager playerManager;
    private final SkillManager skillManager;
    private final EquipmentListener equipmentListener;

    private final Map<UUID, String> currentCombos = new HashMap<>();
    private final Map<UUID, BukkitRunnable> resetTasks = new HashMap<>();
    private final Map<UUID, Long> lastClickTime = new HashMap<>();

    public ComboListener(JavaPlugin plugin, PlayerManager playerManager, SkillManager skillManager) {
        this.plugin = plugin;
        this.playerManager = playerManager;
        this.skillManager = skillManager;
        this.equipmentListener = new EquipmentListener(playerManager);
    }

    // ==========================================
    // 1. BẮT SỰ KIỆN CLICK KHÔNG KHÍ / BLOCK
    // ==========================================
    @EventHandler
    public void onPlayerClick(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;
        Player player = event.getPlayer();
        Action action = event.getAction();
        if (action == Action.PHYSICAL) return;

        String click = (action.name().contains("LEFT")) ? "L" : "R";
        processComboInput(player, click);
    }

    // ==========================================
    // 2. BẮT SỰ KIỆN CLICK TRÚNG QUÁI VẬT
    // ==========================================
    @EventHandler
    public void onEntityHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player) {
            Player player = (Player) event.getDamager();

            if (player.hasMetadata("Ghost_L_Blocker")) {
                return;
            }

            if (player.hasMetadata("Skill_Damage_Lock")) {
                return;
            }

            if (player.hasMetadata("Is_Combo_Casting")) {
                processComboInput(player, "L");
            }
        }
    }

    // ==========================================
    // 3. BẮT SỰ KIỆN CLICK PHẢI TRÚNG QUÁI VẬT / ENTITY
    // ==========================================
    @EventHandler
    public void onEntityRightClick(PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) return;
        processComboInput(event.getPlayer(), "R");
    }

    // ==========================================
    // 4. DỌN DẸP BỘ NHỚ
    // ==========================================
    private void clearComboState(Player player, UUID uuid) {
        currentCombos.remove(uuid);
        BukkitRunnable task = resetTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        if (player != null && player.hasMetadata("Is_Combo_Casting")) {
            player.removeMetadata("Is_Combo_Casting", plugin);
        }
    }

    public void cleanupPlayer(UUID uuid) {
        currentCombos.remove(uuid);
        lastClickTime.remove(uuid);
        BukkitRunnable task = resetTasks.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        cleanupPlayer(player.getUniqueId());
        if (player.hasMetadata("Is_Combo_Casting")) player.removeMetadata("Is_Combo_Casting", plugin);
        if (player.hasMetadata("Skill_Just_Cast")) player.removeMetadata("Skill_Just_Cast", plugin);
    }

    // ==========================================
    // 5. LÕI XỬ LÝ CHUỖI COMBO (DÙNG CHUNG)
    // ==========================================
    private void processComboInput(Player player, String click) {
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        // Bộ lọc chống nhiễu: Bỏ qua nếu 2 tín hiệu cách nhau < 50ms
        if (now - lastClickTime.getOrDefault(uuid, 0L) < 50) {
            return;
        }
        lastClickTime.put(uuid, now);

        RPGPlayer rpgPlayer = playerManager.getRPGPlayer(uuid);
        if (rpgPlayer == null || rpgPlayer.getCurrentClass() == null) return;

        ItemStack mainItem = player.getInventory().getItemInMainHand();
        String classId = rpgPlayer.getCurrentClass().getId();
        boolean isCommoner = "commoner".equalsIgnoreCase(classId);

        // Commoner: cho mở combo với mọi vũ khí hợp lệ (phục vụ Active Mastery Phase 1).
        // 8 class chuyên biệt: bắt buộc cầm đúng vũ khí chuyên biệt mới mở combo kỹ năng class.
        boolean allowedCombo = isCommoner
                ? PlayerListener.isValidWeaponForClass(mainItem, classId)
                : PlayerListener.isSpecializedClassWeapon(mainItem, classId);

        if (!allowedCombo) {
            if (currentCombos.containsKey(uuid) || player.hasMetadata("Is_Combo_Casting")) {
                clearComboState(player, uuid);
            }
            return;
        }

        if (!equipmentListener.canPlayerUse(player, mainItem)) {
            if (currentCombos.containsKey(uuid) || player.hasMetadata("Is_Combo_Casting")) {
                clearComboState(player, uuid);
            }
            return;
        }

        if (player.hasMetadata("Is_Casting")) return;

        String current = currentCombos.getOrDefault(uuid, "");

        // Chữ cái đầu tiên luôn phải là R
        if (current.isEmpty() && click.equals("L")) return;

        String combo = current + click;
        if (combo.length() > 4) combo = click.equals("R") ? "R" : "";
        if (combo.isEmpty()) return;

        currentCombos.put(uuid, combo);
        player.sendActionBar("§e⚡ Đang niệm chú: §b§l" + combo + "...");

        // [KHÓA ĐÁNH THƯỜNG]: Gắn cờ ngay khi bắt đầu bấm
        player.setMetadata("Is_Combo_Casting", new FixedMetadataValue(plugin, true));

        BukkitRunnable oldTask = resetTasks.remove(uuid);
        if (oldTask != null) oldTask.cancel();

        BukkitRunnable resetTask = new BukkitRunnable() {
            @Override
            public void run() {
                currentCombos.remove(uuid);
                if (resetTasks.get(uuid) == this) {
                    resetTasks.remove(uuid);
                }
                if (player.isOnline()) {
                    player.sendActionBar(" ");
                }
                if (player.hasMetadata("Is_Combo_Casting")) player.removeMetadata("Is_Combo_Casting", plugin);
            }
        };
        resetTask.runTaskLater(plugin, 20L);
        resetTasks.put(uuid, resetTask);

        // KÍCH HOẠT CHIÊU
        if (combo.length() == 4) {
            String mappedSkillId = rpgPlayer.getSkillData().getSkillByCombo(combo);
            if (mappedSkillId != null) {
                ISkill skill = skillManager.getSkill(mappedSkillId);
                if (skill != null) {
                    if (skill.getRequiredClass() != null && "mastery".equalsIgnoreCase(skill.getRequiredClass())) {
                        // Độc quyền 100% Commoner theo v3.0 — Phase 1 sẽ nối PlayerMasteryData.effectiveLevel tại đây
                        if (!isCommoner) {
                            player.sendActionBar("§c§lKỹ năng Thành Thạo chỉ dành cho Dân Thường!");
                        } else {
                            player.sendActionBar("§e[!] Hệ thống Độ Thành Thạo chưa kích hoạt.");
                        }
                    } else {
                        int level = rpgPlayer.getSkillData().getSkillLevel(mappedSkillId);
                        if (skill.execute(player, rpgPlayer, level)) {
                            player.sendActionBar("§a§lKích hoạt thành công!");

                            player.setMetadata("Skill_Just_Cast", new FixedMetadataValue(plugin, true));
                            new BukkitRunnable() {
                                @Override
                                public void run() {
                                    if (player.hasMetadata("Skill_Just_Cast")) player.removeMetadata("Skill_Just_Cast", plugin);
                                }
                            }.runTaskLater(plugin, 10L);
                        }
                    }
                }
            } else {
                player.sendActionBar("§c§l✖ Sai tổ hợp phím!");
            }

            clearComboState(player, uuid);
        }
    }
}