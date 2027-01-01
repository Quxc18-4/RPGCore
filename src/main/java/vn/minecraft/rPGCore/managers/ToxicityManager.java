package vn.minecraft.rPGCore.managers;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bson.Document;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.jobs.types.AlchemistJob;
import vn.minecraft.rPGCore.player.RPGPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public class ToxicityManager {

    public static final double MAX_TOXICITY = 150.0;
    public static final double TIER_MILD = 40.0;       // 40.0 - 69.9: 75%
    public static final double TIER_CRITICAL = 70.0;   // 70.0 - 99.9: 50%
    public static final double TIER_LETHAL = 100.0;    // 100.0 - 150.0: 0%
    public static final double TIER_EXPLODE = 125.0;   // >= 125.0: DoT 4%/s & nổ độc khi nốc thêm

    private static final double BASE_DECAY_PER_SECOND = 1.0 / 15.0; // 1 điểm / 15s = 4.0 điểm / phút
    private static final double THERMAL_FLASK_FACTOR = 0.80;        // -20% độc từ bình sứ
    private static final double MIN_TOX_FACTOR = 0.35;              // Trần cứng giảm độc tối đa 65%
    private static final double MIN_PENALTY_FACTOR = 0.50;          // Trần cứng giảm phạt quá tải tối đa 50%
    private static final int MAX_MANA_SICKNESS = 5;
    private static final int MANA_DECAY_INTERVAL_SECONDS = 60;

    @SuppressWarnings("unused")
    private final JavaPlugin plugin;

    // Cache RAM (bắt buộc đồng bộ qua loadPlayer / savePlayer vào MongoDB nhân vật ở Đợt 2)
    private final Map<UUID, Double> toxicityPoints = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> manaSickness = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> manaDecaySeconds = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> darknessCooldownSeconds = new ConcurrentHashMap<>();

    // Hook kiểm tra trạng thái In-Combat (nối ở Đợt 2 trong RegenTask / RPGCore.onEnable)
    private Predicate<Player> inCombatChecker = player -> false;

    public ToxicityManager(JavaPlugin plugin) {
        this.plugin = plugin;
        // Đã gỡ BukkitRunnable 1200L riêng — gọi tickSecond(player) từ chu kỳ 20L của RegenTask ở Đợt 2
    }

    public void setInCombatChecker(Predicate<Player> inCombatChecker) {
        this.inCombatChecker = inCombatChecker != null ? inCombatChecker : (player -> false);
    }

    // ==========================================
    // BỘ API QUẢN LÝ ĐIỂM ĐỘC TÍNH (4 NẤC 0 - 150)
    // ==========================================
    public double getToxicity(UUID uuid) {
        if (uuid == null) return 0.0;
        return toxicityPoints.getOrDefault(uuid, 0.0);
    }

    public void setToxicity(UUID uuid, double value) {
        if (uuid == null) return;
        double clamped = Math.max(0.0, Math.min(MAX_TOXICITY, value));
        if (clamped <= 0.0) {
            toxicityPoints.remove(uuid);
        } else {
            toxicityPoints.put(uuid, clamped);
        }
    }

    public void reduceToxicity(UUID uuid, double amount) {
        if (uuid == null || amount <= 0.0) return;
        setToxicity(uuid, getToxicity(uuid) - amount);
    }

    public void clearToxicity(UUID uuid) {
        if (uuid == null) return;
        toxicityPoints.remove(uuid);
        darknessCooldownSeconds.remove(uuid);
    }

    /**
     * Lập sẵn cho GĐ 5 Commoner (A084 / A089) & RECIPE_CLEANSE — CHƯA gọi từ Commoner tới khi mở lại GĐ 5.
     * Tiêu thụ tối đa maxAmount điểm độc hiện có và trả về đúng lượng đã xả.
     */
    public double consumeToxicity(UUID uuid, double maxAmount) {
        if (uuid == null || maxAmount <= 0.0) return 0.0;
        double current = getToxicity(uuid);
        if (current <= 0.0) return 0.0;
        double consumed = Math.min(current, maxAmount);
        setToxicity(uuid, current - consumed);
        return consumed;
    }

    /**
     * Overload giữ tương thích ngược cho PotionListener_5 (trước khi Đợt 2 truyền cờ bình sứ).
     */
    public void addToxicity(UUID uuid, double amount) {
        addToxicity(uuid, amount, false);
    }

    /**
     * Cộng điểm độc khi uống thuốc, áp dụng giảm độc độc quyền của ALCHEMIST (trần 65% tính cả bình sứ)
     * và kích hoạt phản ứng sốc tức thì nếu người chơi cố nốc thêm ở nấc 40 / 70 / 125+.
     */
    public void addToxicity(UUID uuid, double amount, boolean fromThermalFlask) {
        if (uuid == null || amount <= 0.0) return;

        Player player = Bukkit.getPlayer(uuid);
        double current = getToxicity(uuid);
        double finalAmount = amount;
        double penaltyFactor = 1.0;

        if (player != null) {
            double passiveResistPct = AlchemistJob.getToxResistance(player); // max 25% (Lv 50)
            boolean hasUlt2 = AlchemistJob.hasUltimate(player, "ALCH_ULT_2"); // -35% theo phép nhân
            double jobFactor = (1.0 - (passiveResistPct / 100.0)) * (hasUlt2 ? 0.65 : 1.0);

            if (fromThermalFlask) {
                // BrewingEngine đã nhân 0.8 sẵn -> tính lại từ gốc để ép trần cứng tổng 65% (tránh cộng quá tay)
                double preFlaskAmount = amount / THERMAL_FLASK_FACTOR;
                double combinedFactor = Math.max(MIN_TOX_FACTOR, THERMAL_FLASK_FACTOR * jobFactor);
                finalAmount = preFlaskAmount * combinedFactor;
            } else {
                finalAmount = amount * Math.max(MIN_TOX_FACTOR, jobFactor);
            }

            // Chỉ giảm ST và thời lượng debuff phụ (trần 50%), KHÔNG giảm cắt hiệu lực thuốc
            penaltyFactor = getPenaltyFactor(player);
            applyDrinkOverdoseShock(player, current, penaltyFactor);
        }

        double newPoints = Math.min(MAX_TOXICITY, current + finalAmount);
        setToxicity(uuid, newPoints);

        if (player != null && current < TIER_MILD && newPoints >= TIER_MILD) {
            sendActionBar(player, "§e[Độc Tính] §fCơ thể bắt đầu quá tải nhẹ (" + String.format("%.1f", newPoints) + "/150)");
            spawnGreenSmoke(player);
        }
    }

    private void applyDrinkOverdoseShock(Player player, double currentBeforeDrink, double penaltyFactor) {
        if (currentBeforeDrink >= TIER_EXPLODE) {
            // Nổ Độc Nội Tại: 30% Max HP chuẩn (CÓ THỂ TỬ VONG, KHÔNG miễn bởi ALCH_ULT_2)
            double maxHp = resolveMaxHealth(player);
            double dmg = maxHp * 0.30 * penaltyFactor;
            StatusEffectManager.applyTrueDamage(player, dmg);
            player.sendMessage("§4§l[Nổ Độc Nội Tại] §cCơ thể sụp đổ vì cố nạp thuốc khi quá tải!");
        } else if (currentBeforeDrink >= TIER_CRITICAL) {
            // Sốc mạch: 8% Max HP (kẹp giữ 1 HP) + Anti-Heal 5s
            double maxHp = resolveMaxHealth(player);
            double rawDmg = maxHp * 0.08 * penaltyFactor;
            double safeDmg = Math.min(rawDmg, Math.max(0.0, player.getHealth() - 1.0));
            if (safeDmg > 0.0) {
                StatusEffectManager.applyTrueDamage(player, safeDmg);
            }
            int antiHealTicks = Math.max(10, (int) Math.round(100.0 * penaltyFactor));
            StatusEffectManager.applyAntiHeal(player, antiHealTicks);
            player.sendMessage("§c§l[Sốc Mạch] §fLượng độc vượt ngưỡng nguy kịch gây tổn thương nội tạng!");
        } else if (currentBeforeDrink >= TIER_MILD) {
            // Quá tải nhẹ: uống thêm dính NAUSEA 4s (trigger phụ hợp lệ cho Commoner sau này)
            int nauseaTicks = Math.max(10, (int) Math.round(80.0 * penaltyFactor));
            player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, nauseaTicks, 0, false, false, true));
            sendActionBar(player, "§e[Quá Tải Nhẹ] §fBạn cảm thấy choáng váng vì uống dồn thuốc!");
        }
    }

    /**
     * Hệ số hiệu lực thuốc uống theo 4 nấc (ALCH_ULT_2 KHÔNG miễn/giảm cắt hiệu lực này).
     */
    public double getEffectivePotionMultiplier(UUID uuid) {
        double tox = getToxicity(uuid);
        if (tox >= TIER_LETHAL) return 0.0;
        if (tox >= TIER_CRITICAL) return 0.50;
        if (tox >= TIER_MILD) return 0.75;
        return 1.0;
    }

    /**
     * Hệ số hồi phục tự nhiên cho RegenTask (1.0 / 0.9 / 0.5 / 0.0).
     */
    public double getRegenMultiplier(UUID uuid) {
        double tox = getToxicity(uuid);
        if (tox >= TIER_LETHAL) return 0.0;
        if (tox >= TIER_CRITICAL) return 0.50;
        if (tox >= TIER_MILD) return 0.90;
        return 1.0;
    }

    /**
     * Giữ tương thích ngược cho PotionListener_5 trước Đợt 2 (tương ứng ngưỡng 50% hiệu lực trở lên).
     */
    @Deprecated
    public boolean isOverdosed(UUID uuid) {
        return getToxicity(uuid) >= TIER_CRITICAL;
    }

    // ==========================================
    // CHU KỲ 1 GIÂY (MÓC VÀO RegenTask 20L Ở ĐỢT 2)
    // ==========================================
    public void tickSecond(Player player) {
        if (player == null || !player.isOnline()) return;
        tickSecond(player, inCombatChecker.test(player));
    }

    public void tickSecond(Player player, boolean inCombat) {
        if (player == null || !player.isOnline() || player.isDead()) return;

        UUID uuid = player.getUniqueId();

        // 1. Tự tan điểm độc: 1 điểm / 15s (nửa tốc độ khi đang In-Combat)
        double current = getToxicity(uuid);
        if (current > 0.0) {
            double decayBonusPct = AlchemistJob.getToxDecayBonus(player); // max +50% + 50% Ult 2 = +100%
            double decayPerSec = BASE_DECAY_PER_SECOND * (1.0 + (decayBonusPct / 100.0)) * (inCombat ? 0.5 : 1.0);
            current = Math.max(0.0, current - decayPerSec);
            setToxicity(uuid, current);
        }

        // 2. Tự tan stack lờn Mana mỗi 60 giây
        int stacks = getManaSicknessStacks(uuid);
        if (stacks > 0) {
            int counter = manaDecaySeconds.getOrDefault(uuid, 0) + 1;
            if (counter >= MANA_DECAY_INTERVAL_SECONDS) {
                manaDecaySeconds.remove(uuid);
                setManaSicknessStacks(uuid, stacks - 1);
            } else {
                manaDecaySeconds.put(uuid, counter);
            }
        } else {
            manaDecaySeconds.remove(uuid);
        }

        // 3. Tái áp dụng triệu chứng quá tải (chặn uống sữa xóa vĩnh viễn điểm độc)
        if (current < TIER_MILD) {
            darknessCooldownSeconds.remove(uuid);
            return;
        }

        double penaltyFactor = getPenaltyFactor(player);

        if (current >= TIER_LETHAL) {
            // Lưu ý khi test live: WITHER dưới nhóm RPG_OVERRIDE cũng có DoT riêng; tinh chỉnh dotPct nếu tổng ST quá gắt
            double maxHp = resolveMaxHealth(player);
            double dotPct = current >= TIER_EXPLODE ? 0.04 : 0.02;
            StatusEffectManager.applyTrueDamage(player, maxHp * dotPct * penaltyFactor);

            int witherAmp = current >= TIER_EXPLODE ? 1 : 0;
            player.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 50, witherAmp, false, false, true));
            player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 50, 1, false, false, true));

            int darkCd = darknessCooldownSeconds.getOrDefault(uuid, 0);
            if (darkCd <= 0) {
                int darkTicks = Math.max(15, (int) Math.round(40.0 * penaltyFactor));
                player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, darkTicks, 0, false, false, true));
                darknessCooldownSeconds.put(uuid, 4);
            } else {
                darknessCooldownSeconds.put(uuid, darkCd - 1);
            }

            sendActionBar(player, "§4§l[SỐC THUỐC] §cĐộc tính: " + String.format("%.1f", current) + "/150");
            spawnGreenSmoke(player);
        } else if (current >= TIER_CRITICAL) {
            darknessCooldownSeconds.remove(uuid);
            player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 50, 0, false, false, true));
            player.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 50, 0, false, false, true));
            sendActionBar(player, "§c[Độc Nguy Kịch] §fĐộc tính: " + String.format("%.1f", current) + "/150");
            spawnGreenSmoke(player);
        } else {
            darknessCooldownSeconds.remove(uuid);
            sendActionBar(player, "§e[Quá Tải Nhẹ] §fĐộc tính: " + String.format("%.1f", current) + "/150");
            spawnGreenSmoke(player);
        }
    }

    // ==========================================
    // LỜN MANA (MANA SICKNESS)
    // ==========================================
    public void addManaSickness(UUID uuid) {
        if (uuid == null) return;
        setManaSicknessStacks(uuid, getManaSicknessStacks(uuid) + 1);
    }

    public int getManaSicknessStacks(UUID uuid) {
        if (uuid == null) return 0;
        return manaSickness.getOrDefault(uuid, 0);
    }

    public void setManaSicknessStacks(UUID uuid, int stacks) {
        if (uuid == null) return;
        int clamped = Math.max(0, Math.min(MAX_MANA_SICKNESS, stacks));
        if (clamped <= 0) {
            manaSickness.remove(uuid);
            manaDecaySeconds.remove(uuid);
        } else {
            manaSickness.put(uuid, clamped);
        }
    }

    public void clearManaSickness(UUID uuid) {
        if (uuid == null) return;
        manaSickness.remove(uuid);
        manaDecaySeconds.remove(uuid);
    }

    public double getManaSicknessDebuff(UUID uuid) {
        return getManaSicknessStacks(uuid) * 0.10; // Mỗi stack giảm 10% ST phép
    }

    // ==========================================
    // ĐỒNG BỘ MONGODB NHÂN VẬT (CHỐNG RELOG EXPLOIT)
    // ==========================================
    public void loadPlayer(UUID uuid, Document doc) {
        if (uuid == null) return;
        if (doc == null) {
            toxicityPoints.remove(uuid);
            manaSickness.remove(uuid);
            manaDecaySeconds.remove(uuid);
            darknessCooldownSeconds.remove(uuid);
            return;
        }
        Number rawTox = doc.get("toxicityPoints", Number.class);
        setToxicity(uuid, rawTox != null ? rawTox.doubleValue() : 0.0);

        Number rawMana = doc.get("manaSickness", Number.class);
        setManaSicknessStacks(uuid, rawMana != null ? rawMana.intValue() : 0);

        manaDecaySeconds.remove(uuid);
        darknessCooldownSeconds.remove(uuid);
    }

    public void savePlayer(UUID uuid, Document doc) {
        if (uuid == null || doc == null) return;
        doc.put("toxicityPoints", getToxicity(uuid));
        doc.put("manaSickness", getManaSicknessStacks(uuid));
    }

    /**
     * Chỉ gọi SAU KHI đã savePlayer(uuid, doc) xuống MongoDB! Không gọi trước khi save kẻo mất độc khi relog.
     */
    public void cleanupPlayer(UUID uuid) {
        if (uuid == null) return;
        toxicityPoints.remove(uuid);
        manaSickness.remove(uuid);
        manaDecaySeconds.remove(uuid);
        darknessCooldownSeconds.remove(uuid);
    }

    // ==========================================
    // HELPERS
    // ==========================================
    private double getPenaltyFactor(Player player) {
        double reductionPct = AlchemistJob.getOverloadPenaltyReduction(player); // max 45% (trần 50%)
        return Math.max(MIN_PENALTY_FACTOR, 1.0 - (reductionPct / 100.0));
    }

    private double resolveMaxHealth(Player player) {
        RPGPlayer rpgPlayer = RPGCore.getInstance().getPlayerManager().getRPGPlayer(player.getUniqueId());
        if (rpgPlayer != null) {
            return Math.max(1.0, rpgPlayer.getTotalMaxHealth());
        }
        AttributeInstance attr = player.getAttribute(Attribute.MAX_HEALTH);
        return attr != null ? Math.max(1.0, attr.getValue()) : 20.0;
    }

    private void sendActionBar(Player player, String legacyText) {
        player.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(legacyText));
    }

    private void spawnGreenSmoke(Player player) {
        Particle.DustOptions green = new Particle.DustOptions(Color.fromRGB(60, 200, 60), 1.0f);
        player.getWorld().spawnParticle(Particle.DUST, player.getLocation().add(0, 1.1, 0), 4, 0.3, 0.3, 0.3, 0, green);
    }
}