package vn.minecraft.rPGCore.classes;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import vn.minecraft.rPGCore.classes.impl.*;
import vn.minecraft.rPGCore.classes.impl.bard.BardClass;
import vn.minecraft.rPGCore.classes.impl.mage.MageClass;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ClassManager {

    private final Map<String, RPGClass> classMap = new HashMap<>();
    private final JavaPlugin plugin;

    public ClassManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void loadClasses() {
        if (!classMap.isEmpty()) {
            disableAllClasses();
        }
        classMap.clear();

        File file = new File(plugin.getDataFolder(), "classes.yml");

        if (!file.exists()) {
            plugin.saveResource("classes.yml", false);
        }

        FileConfiguration config = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = config.getConfigurationSection("classes");

        if (section == null) return;

        for (String key : section.getKeys(false)) {
            String normalizedKey = key.toLowerCase(Locale.ROOT);
            String displayName = section.getString(key + ".display-name", key);

            String iconName = section.getString(key + ".icon", "STONE");
            Material icon;
            try {
                icon = Material.valueOf(iconName.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException | NullPointerException e) {
                plugin.getLogger().warning("Icon khong hop le '" + iconName + "' cho class '" + key + "', dung mac dinh STONE.");
                icon = Material.STONE;
            }

            List<String> desc = section.getStringList(key + ".description");
            double maxHp = section.getDouble(key + ".max-health", 100.0);
            double maxRes = section.getDouble(key + ".max-resource", 100.0);

            String resTypeName = section.getString(key + ".resource-type", "STAMINA");
            ResourceType resType;
            try {
                resType = ResourceType.valueOf(resTypeName.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException | NullPointerException e) {
                plugin.getLogger().warning("ResourceType khong hop le '" + resTypeName + "' cho class '" + key + "', dung mac dinh STAMINA.");
                resType = ResourceType.STAMINA;
            }

            double regen = section.getDouble(key + ".regen-rate", 1.0);
            boolean enchanted = section.getBoolean(key + ".enchanted", false);

            RPGClass rpgClass;

            // ==========================================
            // FACTORY LOGIC: KHỞI TẠO ĐÚNG HỆ PHÁI
            // ==========================================
            switch (normalizedKey) {
                case "archer":
                    rpgClass = new ArcherClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "assassin":
                    rpgClass = new AssassinClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "summoner":
                    rpgClass = new SummonerClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "warrior":
                    rpgClass = new WarriorClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "mage":
                    rpgClass = new MageClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "bard":
                    rpgClass = new BardClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                case "reaper": // [THÊM MỚI]
                    rpgClass = new ReaperClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
                default:
                    // Các phái chưa code riêng sẽ xài khung mặc định
                    rpgClass = new DefaultClass(key, displayName, icon, desc, maxHp, maxRes, resType, regen, enchanted);
                    break;
            }

            classMap.put(normalizedKey, rpgClass);
        }
        plugin.getLogger().info("Đã tải thành công " + classMap.size() + " class bằng Factory!");
    }

    /** Gọi onDisable() cho toàn bộ các Class đã đăng ký (phủ cả class không có người chơi online). */
    public void disableAllClasses() {
        Set<RPGClass> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (RPGClass rpgClass : classMap.values()) {
            if (rpgClass == null || !visited.add(rpgClass)) continue;
            try {
                rpgClass.onDisable();
            } catch (Throwable t) {
                plugin.getLogger().warning("Loi khi goi onDisable() cho class '" + rpgClass.getId() + "': " + t.getMessage());
                t.printStackTrace();
            }
        }
    }

    public Map<String, RPGClass> getClasses() {
        return classMap;
    }

    public RPGClass getClassById(String id) {
        if (id == null) return null;
        return classMap.get(id.toLowerCase(Locale.ROOT));
    }
}