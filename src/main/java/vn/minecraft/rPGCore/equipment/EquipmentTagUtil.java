package vn.minecraft.rPGCore.equipment;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import vn.minecraft.rPGCore.RPGCore;

import java.util.List;

public final class EquipmentTagUtil {

    public static NamespacedKey KEY_ITEM_KIND;
    public static NamespacedKey KEY_CLASS_REQ;
    public static NamespacedKey KEY_WEAPON_TYPE;
    public static NamespacedKey KEY_WEAPON_FAMILY;
    public static NamespacedKey KEY_DMG_TYPE;
    public static NamespacedKey KEY_REQ_LEVEL;
    public static NamespacedKey KEY_PDC_VERSION;
    public static NamespacedKey KEY_TRINKET_TYPE;
    public static NamespacedKey KEY_RPG_ITEM_ID;
    public static NamespacedKey KEY_NEUTRAL_ASPD;

    public static final int CURRENT_PDC_VERSION = 1;

    private EquipmentTagUtil() {}

    public static synchronized void init(Plugin plugin) {
        if (plugin == null) return;
        KEY_ITEM_KIND = new NamespacedKey(plugin, "item_kind");
        KEY_CLASS_REQ = new NamespacedKey(plugin, "class_req");
        KEY_WEAPON_TYPE = new NamespacedKey(plugin, "weapon_type");
        KEY_WEAPON_FAMILY = new NamespacedKey(plugin, "weapon_family");
        KEY_DMG_TYPE = new NamespacedKey(plugin, "dmg_type");
        KEY_REQ_LEVEL = new NamespacedKey(plugin, "req_level");
        KEY_PDC_VERSION = new NamespacedKey(plugin, "pdc_version");
        KEY_TRINKET_TYPE = new NamespacedKey(plugin, "trinket_type");
        KEY_RPG_ITEM_ID = new NamespacedKey(plugin, "rpg_item_id");
        KEY_NEUTRAL_ASPD = new NamespacedKey(plugin, "rpg_neutral_aspd");
    }

    private static boolean areKeysReady() {
        return KEY_ITEM_KIND != null
                && KEY_CLASS_REQ != null
                && KEY_WEAPON_TYPE != null
                && KEY_WEAPON_FAMILY != null
                && KEY_DMG_TYPE != null
                && KEY_REQ_LEVEL != null
                && KEY_PDC_VERSION != null
                && KEY_TRINKET_TYPE != null
                && KEY_RPG_ITEM_ID != null
                && KEY_NEUTRAL_ASPD != null;
    }

    private static boolean ensureInitialized() {
        if (areKeysReady()) return true;
        return initFromInstance();
    }

    private static synchronized boolean initFromInstance() {
        if (areKeysReady()) return true;
        Plugin plugin = RPGCore.getInstance();
        if (plugin == null) return false;
        init(plugin);
        return areKeysReady();
    }

    public enum WeaponType {
        // --- Vũ khí Tất cả (class_req = "all") ---
        SHORT_SWORD("short_sword", "sword", "all", "physical", "Short Sword", 1.00, 1.55, 1.00),
        KNIFE("knife", "dagger", "all", "physical", "Knife", 0.95, 2.20, 0.72),
        BATTLE_AXE("battle_axe", "axe", "all", "physical", "Battle Axe", 1.10, 0.95, 1.42),
        APPRENTICE_WAND("apprentice_wand", "staff", "all", "magic", "Apprentice Wand", 0.95, 1.50, 1.00),
        ROPE_WHIP("rope_whip", "whip", "all", "magic", "Rope Whip", 0.95, 1.55, 1.00),
        SHORTBOW("shortbow", "bow", "all", "physical", "Shortbow", 1.00, 1.60, 1.00),
        LIGHT_CROSSBOW("light_crossbow", "crossbow", "all", "physical", "Light Crossbow", 1.00, 1.20, 1.00),
        SICKLE("sickle", "scythe", "all", "physical", "Sickle", 1.00, 1.35, 1.10),
        ROUND_SHIELD("round_shield", "shield", "all", "defense", "Round Shield", 0.85, 1.15, 0.90),
        SPEAR("spear", "spear", "all", "physical", "Spear", 1.00, 1.30, 1.15),
        MACE("mace", "mace", "all", "physical", "Mace", 1.15, 0.75, 1.75),
        TRIDENT("trident", "trident", "all", "physical", "Trident", 0.95, 1.15, 1.35),
        FISHING_ROD("fishing_rod", "fishing_rod", "all", "physical", "Fishing Rod", 0.80, 1.80, 0.75),

        // --- Vũ khí Chuyên biệt (khóa class) ---
        BROADSWORD("broadsword", "sword", "warrior", "physical", "Broadsword", 1.00, 1.45, 1.12),
        GREATSWORD("greatsword", "sword", "warrior", "physical", "Greatsword", 1.12, 1.05, 1.40),
        STILETTO("stiletto", "dagger", "assassin", "physical", "Stiletto", 1.00, 2.40, 0.72),
        FLUTE("flute", "flute", "bard", "magic", "Flute", 1.00, 1.75, 0.85),
        ARCANE_STAFF("arcane_staff", "staff", "mage", "magic", "Arcane Staff", 1.00, 1.35, 1.10),
        SPIRIT_WHIP("spirit_whip", "whip", "summoner", "magic", "Spirit Whip", 1.00, 1.60, 0.95),
        LONGBOW("longbow", "bow", "archer", "physical", "Longbow", 1.00, 1.45, 1.00),
        WAR_CROSSBOW("war_crossbow", "crossbow", "archer", "physical", "War Crossbow", 1.00, 1.05, 1.00),
        SOUL_SCYTHE("soul_scythe", "scythe", "reaper", "physical", "Soul Scythe", 1.00, 1.20, 1.38),
        TOWER_SHIELD("tower_shield", "shield", "tanker", "defense", "Tower Shield", 1.20, 1.00, 0.95),
        GREATSHIELD("greatshield", "shield", "tanker", "defense", "Greatshield", 1.50, 0.85, 1.00);

        public final String id;
        public final String family;
        public final String classReq;
        public final String dmgType;
        public final String displayName;
        /** Hệ số nhân baseAtk (physical/magic) hoặc baseDef (defense - khiên). Giữ nguyên để không lệch dame kỹ năng. */
        public final double baseDmgMulti;
        /** Tốc độ đánh gốc (số đòn/giây). */
        public final double baseAttackSpeed;
        /** Hệ số cân bằng riêng cho đòn đánh thường cận chiến (không ảnh hưởng kỹ năng). */
        public final double meleeAtkMulti;

        WeaponType(String id, String family, String classReq, String dmgType, String displayName,
                   double baseDmgMulti, double baseAttackSpeed, double meleeAtkMulti) {
            this.id = id;
            this.family = family;
            this.classReq = classReq;
            this.dmgType = dmgType;
            this.displayName = displayName;
            this.baseDmgMulti = baseDmgMulti;
            this.baseAttackSpeed = baseAttackSpeed;
            this.meleeAtkMulti = meleeAtkMulti;
        }

        public boolean isUniversal() {
            return "all".equals(classReq);
        }

        public static WeaponType byId(String id) {
            if (id == null) return null;
            for (WeaponType wt : values()) {
                if (wt.id.equalsIgnoreCase(id)) return wt;
            }
            return null;
        }
    }

    public record ResolvedWeapon(String classReq, String weaponType, String weaponFamily,
                                 String dmgType, boolean isLegacy) {}

    public static boolean isHarvestTool(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        if (!ensureInitialized()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        String rpgId = meta.getPersistentDataContainer().get(KEY_RPG_ITEM_ID, PersistentDataType.STRING);
        return "tool_harvest_hoe".equals(rpgId);
    }

    public static void applyWeaponTags(ItemMeta meta, WeaponType type, int reqLevel) {
        if (meta == null || type == null) return;
        if (!ensureInitialized()) {
            Bukkit.getLogger().severe("[RPGCore] EquipmentTagUtil chưa được init! Không thể ghi PDC tags cho vũ khí.");
            return;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(KEY_ITEM_KIND, PersistentDataType.STRING, "weapon");
        pdc.set(KEY_CLASS_REQ, PersistentDataType.STRING, type.classReq);
        pdc.set(KEY_WEAPON_TYPE, PersistentDataType.STRING, type.id);
        pdc.set(KEY_WEAPON_FAMILY, PersistentDataType.STRING, type.family);
        pdc.set(KEY_DMG_TYPE, PersistentDataType.STRING, type.dmgType);
        pdc.set(KEY_REQ_LEVEL, PersistentDataType.INTEGER, Math.max(0, reqLevel));
        pdc.set(KEY_PDC_VERSION, PersistentDataType.INTEGER, CURRENT_PDC_VERSION);
    }

    public static void applyNonWeaponTags(ItemMeta meta, String itemKind, String classReq, int reqLevel) {
        if (meta == null) return;
        if (!ensureInitialized()) {
            Bukkit.getLogger().severe("[RPGCore] EquipmentTagUtil chưa được init! Không thể ghi PDC tags cho trang bị.");
            return;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(KEY_ITEM_KIND, PersistentDataType.STRING, itemKind != null ? itemKind : ""); // "armor" | "trinket"
        pdc.set(KEY_CLASS_REQ, PersistentDataType.STRING, classReq != null ? classReq : "all");
        pdc.set(KEY_REQ_LEVEL, PersistentDataType.INTEGER, Math.max(0, reqLevel));
        pdc.set(KEY_PDC_VERSION, PersistentDataType.INTEGER, CURRENT_PDC_VERSION);
    }

    public static ResolvedWeapon resolveWeapon(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return null;
        if (isHarvestTool(item)) return null;

        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;

        if (ensureInitialized()) {
            PersistentDataContainer pdc = meta.getPersistentDataContainer();

            String kind = pdc.get(KEY_ITEM_KIND, PersistentDataType.STRING);
            if (kind != null && !"weapon".equalsIgnoreCase(kind)) return null;
            if (pdc.has(KEY_TRINKET_TYPE, PersistentDataType.STRING)) return null;

            if (pdc.has(KEY_CLASS_REQ, PersistentDataType.STRING)
                    && pdc.has(KEY_WEAPON_TYPE, PersistentDataType.STRING)) {
                return new ResolvedWeapon(
                        pdc.get(KEY_CLASS_REQ, PersistentDataType.STRING),
                        pdc.get(KEY_WEAPON_TYPE, PersistentDataType.STRING),
                        pdc.getOrDefault(KEY_WEAPON_FAMILY, PersistentDataType.STRING, "unknown"),
                        pdc.getOrDefault(KEY_DMG_TYPE, PersistentDataType.STRING, "physical"),
                        false
                );
            }
        }
        return inferLegacyWeapon(item.getType(), meta.getLore());
    }

    public static boolean isWeapon(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        if (isHarvestTool(item)) return false;
        ItemMeta meta = item.hasItemMeta() ? item.getItemMeta() : null;
        if (meta != null && ensureInitialized()) {
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            String kind = pdc.get(KEY_ITEM_KIND, PersistentDataType.STRING);
            if (kind != null) return "weapon".equalsIgnoreCase(kind);
            if (pdc.has(KEY_TRINKET_TYPE, PersistentDataType.STRING)) return false;
        }
        return inferLegacyWeapon(item.getType(), meta != null ? meta.getLore() : null) != null;
    }

    public static double getBaseAttackSpeed(ResolvedWeapon w, double defaultUnarmedSpeed) {
        if (w == null) return defaultUnarmedSpeed;
        WeaponType wt = WeaponType.byId(w.weaponType());
        return wt != null ? wt.baseAttackSpeed : defaultUnarmedSpeed;
    }

    public static double getMeleeAtkMulti(ResolvedWeapon w) {
        if (w == null) return 1.00;
        WeaponType wt = WeaponType.byId(w.weaponType());
        return wt != null ? wt.meleeAtkMulti : 1.00;
    }

    public static int getReqLevel(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return 0;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return 0;

        if (ensureInitialized()) {
            Integer pdcLvl = meta.getPersistentDataContainer().get(KEY_REQ_LEVEL, PersistentDataType.INTEGER);
            if (pdcLvl != null) return pdcLvl;
        }

        List<String> lore = meta.getLore();
        if (lore == null || lore.isEmpty()) return 0;
        for (String line : lore) {
            if (line == null) continue;
            String stripped = ChatColor.stripColor(line);
            if (stripped == null) continue;
            String clean = stripped.trim();
            if (clean.startsWith("▶ Yêu cầu cấp độ:")) {
                try {
                    return Integer.parseInt(clean.replace("▶ Yêu cầu cấp độ:", "").trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return 0;
    }

    public static String getClassReq(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return "all";
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return "all";

        if (ensureInitialized()) {
            String pdcClass = meta.getPersistentDataContainer().get(KEY_CLASS_REQ, PersistentDataType.STRING);
            if (pdcClass != null) return pdcClass;
        }
        return parseClassFromLore(meta.getLore());
    }

    /** Kiểm tra quyền trang bị / hưởng chỉ số / đỡ khiên */
    public static boolean canEquipForStats(String pClassId, String pClassDisplayName, ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return true;
        String reqClass = getClassReq(item);
        if ("all".equalsIgnoreCase(reqClass)) return true;

        // Dân Thường được cầm mọi vũ khí (kể cả khiên class Tanker), phạt 30% ST gốc xử lý ở luồng sát thương
        if ("commoner".equalsIgnoreCase(pClassId) && isWeapon(item)) return true;

        return reqClass.equalsIgnoreCase(pClassId)
                || (pClassDisplayName != null && reqClass.equalsIgnoreCase(pClassDisplayName));
    }

    /** Kiểm tra quyền thi triển kỹ năng của 8 class chuyên biệt */
    public static boolean canCastClassSkill(String playerClassId, ItemStack mainHand, String... allowedFamilies) {
        if ("commoner".equalsIgnoreCase(playerClassId)) return false;
        ResolvedWeapon w = resolveWeapon(mainHand);
        if (w == null) return false;
        if (!playerClassId.equalsIgnoreCase(w.classReq())) return false;
        if (allowedFamilies == null || allowedFamilies.length == 0) return true;
        for (String fam : allowedFamilies) {
            if (fam.equalsIgnoreCase(w.weaponFamily())) return true;
        }
        return false;
    }

    public static double getBaseWeaponEfficiency(String playerClassId, ResolvedWeapon w) {
        if ("commoner".equalsIgnoreCase(playerClassId)) return 0.70;
        return 1.00;
    }

    private static ResolvedWeapon inferLegacyWeapon(Material mat, List<String> lore) {
        String loreClass = parseClassFromLore(lore);
        String name = mat.name();
        if (name.endsWith("_SWORD")) {
            return new ResolvedWeapon(loreClass, "warrior".equals(loreClass) ? "broadsword" : "short_sword", "sword", "physical", true);
        }
        if (mat == Material.SHEARS) {
            return new ResolvedWeapon(loreClass, "assassin".equals(loreClass) ? "stiletto" : "knife", "dagger", "physical", true);
        }
        if (name.endsWith("_AXE")) {
            boolean isBard = "bard".equals(loreClass);
            return new ResolvedWeapon(loreClass, isBard ? "flute" : "battle_axe", isBard ? "flute" : "axe", isBard ? "magic" : "physical", true);
        }
        if (mat == Material.STICK || mat == Material.BLAZE_ROD || mat == Material.BREEZE_ROD) {
            return new ResolvedWeapon(loreClass, "mage".equals(loreClass) ? "arcane_staff" : "apprentice_wand", "staff", "magic", true);
        }
        if (mat == Material.LEAD) {
            return new ResolvedWeapon(loreClass, "summoner".equals(loreClass) ? "spirit_whip" : "rope_whip", "whip", "magic", true);
        }
        if (mat == Material.BOW) {
            return new ResolvedWeapon(loreClass, "archer".equals(loreClass) ? "longbow" : "shortbow", "bow", "physical", true);
        }
        if (mat == Material.CROSSBOW) {
            return new ResolvedWeapon(loreClass, "archer".equals(loreClass) ? "war_crossbow" : "light_crossbow", "crossbow", "physical", true);
        }
        if (name.endsWith("_HOE")) {
            return new ResolvedWeapon(loreClass, "reaper".equals(loreClass) ? "soul_scythe" : "sickle", "scythe", "physical", true);
        }
        if (mat == Material.SHIELD) {
            return new ResolvedWeapon(loreClass, "tanker".equals(loreClass) ? "tower_shield" : "round_shield", "shield", "defense", true);
        }
        if (mat == Material.MACE) {
            return new ResolvedWeapon("all", "mace", "mace", "physical", true);
        }
        if (mat == Material.TRIDENT) {
            return new ResolvedWeapon("all", "trident", "trident", "physical", true);
        }
        if (mat == Material.FISHING_ROD) {
            return new ResolvedWeapon("all", "fishing_rod", "fishing_rod", "physical", true);
        }
        if (name.endsWith("_SPEAR") || name.equals("SPEAR")) {
            return new ResolvedWeapon("all", "spear", "spear", "physical", true);
        }
        return null;
    }

    private static String parseClassFromLore(List<String> lore) {
        if (lore == null) return "all";
        for (String line : lore) {
            if (line == null) continue;
            String stripped = ChatColor.stripColor(line);
            if (stripped == null) continue;
            String clean = stripped.trim();
            if (clean.startsWith("▶ Thuộc class:")) {
                String val = clean.replace("▶ Thuộc class:", "").trim().toLowerCase();
                if (val.equals("tất cả") || val.equals("all")) return "all";
                if (val.contains("warrior") || val.contains("chiến binh")) return "warrior";
                if (val.contains("assassin") || val.contains("sát thủ")) return "assassin";
                if (val.contains("mage") || val.contains("pháp sư")) return "mage";
                if (val.contains("bard")) return "bard";
                if (val.contains("archer") || val.contains("cung thủ")) return "archer";
                if (val.contains("reaper") || val.contains("thần chết")) return "reaper";
                if (val.contains("summoner") || val.contains("triệu hồi")) return "summoner";
                if (val.contains("tanker") || val.contains("đỡ đòn")) return "tanker";
                return "all";
            }
        }
        return "all";
    }
}