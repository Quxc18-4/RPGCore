package vn.minecraft.rPGCore.player.tasks;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.ResourceType;
import vn.minecraft.rPGCore.listeners.FoodListener;
import vn.minecraft.rPGCore.managers.CombatManager;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.managers.ToxicityManager;
import vn.minecraft.rPGCore.player.PlayerManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.pets.SummonPetManager;
import vn.minecraft.rPGCore.ui.BossBarManager;

import java.util.Map;
import java.util.UUID;

public class RegenTask extends BukkitRunnable {

    private final PlayerManager playerManager;
    private final BossBarManager bossBarManager;

    // Đặt helper trong class RegenTask (xóa 2 field core & toxManager ở dòng 30–31)
    private ToxicityManager getToxicityManager() {
        RPGCore core = RPGCore.getInstance();
        return (core != null) ? core.getToxicityManager() : null;
    }

    public RegenTask(PlayerManager playerManager, BossBarManager bossBarManager) {
        this.playerManager = playerManager;
        this.bossBarManager = bossBarManager;
    }

    @Override
    public void run() {
        ToxicityManager toxManager = getToxicityManager();
        for (UUID uuid : playerManager.getAllPlayerUUIDs()) {
            RPGPlayer rpgPlayer = playerManager.getRPGPlayer(uuid);
            if (rpgPlayer == null) continue;

            Player player = rpgPlayer.getBukkitPlayer();
            if (player == null || !player.isOnline() || player.isDead()) continue;

            rpgPlayer.updateMaxStats();
            rpgPlayer.updateMoveSpeed();

            // [ĐỘC TÍNH]: Xử lý xả độc & hình phạt 4 nấc mỗi giây (gộp chung chu kỳ 20L với RegenTask)
            if (toxManager != null) {
                toxManager.tickSecond(player);
                // Nếu độc >= 100 rút chết người chơi thì dừng ngay tick hồi phục của người đó
                if (!player.isOnline() || player.isDead()) {
                    continue; // đổi thành return; nếu đoạn này nằm trong hàm xử lý 1 player
                }
            }

            boolean hasFullnessBuff = FoodListener.fullnessTimers.containsKey(uuid) &&
                    FoodListener.fullnessTimers.get(uuid) > System.currentTimeMillis();

            int foodLevel = player.getFoodLevel();
            int playerLevel = player.getLevel();
            boolean inCombat = rpgPlayer.isInCombat();

            double maxHp = rpgPlayer.getTotalMaxHealth();
            double maxRes = rpgPlayer.getTotalMaxResource();
            double currentRes = rpgPlayer.getCurrentResource();

            // Kiểm tra Vết thương sâu 1 lần duy nhất cho cả Lifesteal_Pool và hpRegen
            boolean healingBlocked = StatusEffectManager.isHealingBlocked(player);

            // ==========================================
            // [MỚI]: HỆ THỐNG XẢ HỒ MÁU (LIFESTEAL POOL DRAINER)
            // ==========================================
            if (!healingBlocked && player.hasMetadata("Lifesteal_Pool")
                    && !player.getMetadata("Lifesteal_Pool").isEmpty()) {
                double pool = player.getMetadata("Lifesteal_Pool").get(0).asDouble();

                if (pool > 0) {
                    // [REAPER - NỘI TẠI 2]: Tăng tốc độ rút từ Pool lên 50% (Từ 20% -> 30% Max HP)
                    double drainMultiplier = player.hasMetadata("REAPER_FAST_POOL") ? 0.30 : 0.20;
                    double drainAmount = Math.min(pool, maxHp * drainMultiplier);

                    pool -= drainAmount;
                    player.setMetadata("Lifesteal_Pool", new FixedMetadataValue(RPGCore.getInstance(), pool));

                    double currentHp = player.getHealth();
                    double excessHealing = 0.0;

                    if (currentHp < maxHp) {
                        double healAmount = Math.min(maxHp - currentHp, drainAmount);
                        player.setHealth(Math.min(maxHp, currentHp + healAmount));
                        excessHealing = drainAmount - healAmount;

                        if (player.getHealth() >= maxHp) {
                            player.setMetadata("Lifesteal_Full_Timer", new FixedMetadataValue(RPGCore.getInstance(), true));
                        } else {
                            player.removeMetadata("Lifesteal_Full_Timer", RPGCore.getInstance());
                        }
                        player.getWorld().spawnParticle(Particle.HEART, player.getLocation().add(0, 2, 0), 1, 0.3, 0.3, 0.3, 0);
                    } else {
                        excessHealing = drainAmount;
                        if (player.hasMetadata("Lifesteal_Full_Timer")) {
                            player.removeMetadata("Lifesteal_Pool", RPGCore.getInstance());
                            player.removeMetadata("Lifesteal_Full_Timer", RPGCore.getInstance());
                        } else {
                            player.setMetadata("Lifesteal_Full_Timer", new FixedMetadataValue(RPGCore.getInstance(), true));
                        }
                    }

                    // ==========================================
                    // SHIELD LOGIC: SET VAMPIRIC & REAPER
                    // ==========================================
                    if (excessHealing > 0) {
                        double currentShield = (player.hasMetadata("RPG_Absorption_Shield")
                                && !player.getMetadata("RPG_Absorption_Shield").isEmpty())
                                ? player.getMetadata("RPG_Absorption_Shield").get(0).asDouble() : 0.0;
                        double shieldToAdd = 0.0;
                        double maxShieldAllowed = 0.0;

                        // [ƯU TIÊN 1]: Set 4 Vampiric -> 100% Chuyển hóa, Trần 30% Máu Tối Đa
                        if (rpgPlayer.hasSetBonus("vampiric", 4)) {
                            shieldToAdd = excessHealing * 1.0;
                            maxShieldAllowed = maxHp * 0.30;
                        }
                        // [ƯU TIÊN 2]: Nội tại Reaper -> 50% Chuyển hóa, Trần 15% Máu Tối Đa
                        else if (player.hasMetadata("REAPER_OVERHEAL_SHIELD")) {
                            shieldToAdd = excessHealing * 0.50;
                            maxShieldAllowed = maxHp * 0.15;
                        }

                        if (shieldToAdd > 0 && maxShieldAllowed > 0 && currentShield < maxShieldAllowed) {
                            double newShield = Math.min(maxShieldAllowed, currentShield + shieldToAdd);
                            player.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(RPGCore.getInstance(), newShield));
                        }
                    }
                } else {
                    player.removeMetadata("Lifesteal_Pool", RPGCore.getInstance());
                    player.removeMetadata("Lifesteal_Full_Timer", RPGCore.getInstance());
                }
            }

            // ==========================================
            // 1. CƠ CHẾ TỤT THANH ĐÓI (ĐÃ NERF MẠNH)
            // ==========================================
            if (!hasFullnessBuff) {
                if (foodLevel > 10) {
                    player.setExhaustion(player.getExhaustion() + 0.01f);
                }

                boolean isHealingNeeded = (player.getHealth() < maxHp) || (currentRes < maxRes);
                if (isHealingNeeded && foodLevel > 0) {
                    player.setExhaustion(player.getExhaustion() + 0.05f);
                }
            }

            if (foodLevel == 0) {
                player.damage(maxHp * 0.03);
                if (!player.isOnline() || player.isDead()) continue;
            }

            // ==========================================
            // 3. CÔNG THỨC HỒI MÁU & MANA CƠ BẢN
            // ==========================================
            double hpRegen = 0.0;
            double resourceRegen = 0.0;
            double baseHpRegen = 20.0 + (5.0 * playerLevel);

            if (foodLevel >= 18) {
                hpRegen = baseHpRegen + (maxHp * (inCombat ? 0.002 : 0.02));
                resourceRegen = maxRes * 0.12;
            } else if (foodLevel >= 12) {
                hpRegen = baseHpRegen;
                resourceRegen = maxRes * 0.1;
            } else if (foodLevel >= 4) {
                hpRegen = baseHpRegen * 0.5;
                resourceRegen = maxRes * 0.05;
            }

            // ==========================================
            // 4. KÍCH HOẠT CHỈ SỐ HỒI PHỤC TỪ TRANG BỊ & NỘI TẠI
            // ==========================================
            Map<String, Double> stats = rpgPlayer.getTotalStatsMap();
            double bonusHpRegenPct = stats.getOrDefault("Tỉ lệ hồi phục", 0.0);
            double bonusManaRegenPct = stats.getOrDefault("Hồi Năng lượng", 0.0);

            // [REAPER - NỘI TẠI 4]: Cộng thêm % Hồi phục dựa trên Máu đã mất
            if (rpgPlayer.getCurrentClass() != null) {
                bonusHpRegenPct += rpgPlayer.getCurrentClass().getDynamicHpRegenRate(player, rpgPlayer);
            }

            hpRegen *= (1.0 + (bonusHpRegenPct / 100.0));
            resourceRegen *= (1.0 + (bonusManaRegenPct / 100.0));

            // [TRINKET]: CỘNG THẲNG NĂNG LƯỢNG TĨNH
            double staticManaRegen = stats.getOrDefault("Hồi Năng lượng cố định", 0.0);
            resourceRegen += staticManaRegen;

            // ==========================================
            // [SET 4] GIANT: THEO DÕI VỊ TRÍ & HỒI MÁU
            // ==========================================
            Location currentLoc = player.getLocation();
            if (rpgPlayer.hasSetBonus("giant", 4)) {
                String locKey = currentLoc.getWorld().getName() + "_" + currentLoc.getBlockX() + "_" + currentLoc.getBlockY() + "_" + currentLoc.getBlockZ();
                String lastLocStr = (player.hasMetadata("Giant_Last_Loc") && !player.getMetadata("Giant_Last_Loc").isEmpty())
                        ? player.getMetadata("Giant_Last_Loc").get(0).asString() : "";

                if (locKey.equals(lastLocStr)) {
                    int standTicks = (player.hasMetadata("Giant_Stand_Ticks") && !player.getMetadata("Giant_Stand_Ticks").isEmpty())
                            ? player.getMetadata("Giant_Stand_Ticks").get(0).asInt() : 0;
                    standTicks += 20; // Task chạy mỗi 20 ticks (1s)
                    player.setMetadata("Giant_Stand_Ticks", new FixedMetadataValue(RPGCore.getInstance(), standTicks));

                    if (standTicks >= 60) { // Đã đứng yên 3s
                        double giantBonusRegen = maxHp * 0.02;
                        hpRegen += giantBonusRegen;
                        player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, player.getLocation().add(0, 2, 0), 2, 0.3, 0.1, 0.3, 0);
                    }
                } else {
                    player.setMetadata("Giant_Last_Loc", new FixedMetadataValue(RPGCore.getInstance(), locKey));
                    player.setMetadata("Giant_Stand_Ticks", new FixedMetadataValue(RPGCore.getInstance(), 0));
                }
            } else if (player.hasMetadata("Giant_Last_Loc")) {
                player.removeMetadata("Giant_Last_Loc", RPGCore.getInstance());
                player.removeMetadata("Giant_Stand_Ticks", RPGCore.getInstance());
            }

            // [ĐỘC TÍNH]: Giảm hồi phục tự nhiên theo nấc ToxicityManager
            double toxRegenMult = (toxManager != null) ? toxManager.getRegenMultiplier(uuid) : 1.0;
            hpRegen *= toxRegenMult;

            // ==========================================
            // [TRINKET]: HỘ THỂ TUẦN HOÀN (MỖI 15 GIÂY)
            // ==========================================
            double periodicShieldPct = stats.getOrDefault("Hộ Thể Tuần Hoàn", 0.0);
            if (periodicShieldPct > 0 && !player.isDead()) {
                int shieldTimer = (player.hasMetadata("Trinket_Shield_Timer") && !player.getMetadata("Trinket_Shield_Timer").isEmpty())
                        ? player.getMetadata("Trinket_Shield_Timer").getFirst().asInt() : 15;
                shieldTimer--;

                if (shieldTimer <= 0) {
                    shieldTimer = 15; // Reset đồng hồ
                    double shieldAmount = maxHp * (periodicShieldPct / 100.0);

                    double currentShield = (player.hasMetadata("RPG_Absorption_Shield")
                            && !player.getMetadata("RPG_Absorption_Shield").isEmpty())
                            ? player.getMetadata("RPG_Absorption_Shield").getFirst().asDouble() : 0.0;

                    if (currentShield < shieldAmount) {
                        player.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(RPGCore.getInstance(), Math.max(currentShield, shieldAmount)));
                        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 0.5f, 1.5f);
                    }
                }
                player.setMetadata("Trinket_Shield_Timer", new FixedMetadataValue(RPGCore.getInstance(), shieldTimer));
            } else if (player.hasMetadata("Trinket_Shield_Timer")) {
                player.removeMetadata("Trinket_Shield_Timer", RPGCore.getInstance());
            }

            // ==========================================
            // 5. HÌNH PHẠT GIAO TRANH
            // ==========================================
            if (inCombat) {
                resourceRegen *= 0.5;
            }

            // ==========================================
            // 6. CƠ CHẾ ĐỘC QUYỀN CỦA NỘ KHÍ (RAGE)
            // ==========================================
            if (rpgPlayer.getCurrentClass() != null && rpgPlayer.getCurrentClass().getResourceType() == ResourceType.RAGE) {
                resourceRegen = 0.0;

                if (inCombat && currentRes < maxRes) {
                    resourceRegen = 1.0;
                }
            }

            // ==========================================
            // 7. CẬP NHẬT MÁU, NĂNG LƯỢNG & UI
            // ==========================================
            if (resourceRegen > 0 && currentRes < maxRes) {
                rpgPlayer.setCurrentResource(currentRes + resourceRegen);
            }

            if (!healingBlocked && hpRegen > 0 && player.getHealth() < maxHp) {
                rpgPlayer.heal(hpRegen);
            }

            // ==========================================
            // MÁY QUÉT GIÁP ẢO CHUẨN V2 (GLOBAL CAP 100%) + ĐỒNG BỘ Light_Shield_Amount
            // ==========================================
            if (!player.isDead() && player.hasMetadata("RPG_Absorption_Shield")
                    && !player.getMetadata("RPG_Absorption_Shield").isEmpty()) {
                double currentShield = player.getMetadata("RPG_Absorption_Shield").get(0).asDouble();

                // 1. NGƯỜI GÁC CỔNG: ÉP TRẦN TOÀN SERVER (100% MAX HP)
                double absoluteMaxShield = maxHp * 1.0;
                if (currentShield > absoluteMaxShield) {
                    double cappedLoss = currentShield - absoluteMaxShield;
                    currentShield = absoluteMaxShield;
                    player.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(RPGCore.getInstance(), currentShield));
                    CombatManager.syncLightShieldAfterReduction(player, cappedLoss, currentShield);
                }

                // 2. CƠ CHẾ TAN BIẾN (CHỈ ÁP DỤNG CHO GIÁP MỀM)
                if (!inCombat && currentShield > 0 && !player.hasMetadata("Hard_Shield_Active")) {
                    double decayAmount = maxHp * 0.05;
                    double nextShield = Math.max(0.0, currentShield - decayAmount);
                    double actualDecay = currentShield - nextShield;
                    currentShield = nextShield;
                    player.setMetadata("RPG_Absorption_Shield", new FixedMetadataValue(RPGCore.getInstance(), currentShield));
                    CombatManager.syncLightShieldAfterReduction(player, actualDecay, currentShield);
                }

                // 3. RENDER TIM VÀNG CHUẨN (100% MAX HP = 10 TIM VÀNG)
                if (currentShield > 0) {
                    if (!player.hasPotionEffect(PotionEffectType.ABSORPTION)) {
                        player.addPotionEffect(new PotionEffect(
                                PotionEffectType.ABSORPTION,
                                Integer.MAX_VALUE, 4, false, false, false));
                    }

                    double uiAbsorptionAmount = (currentShield / maxHp) * 20.0;
                    player.setAbsorptionAmount(Math.max(1.0, Math.min(20.0, uiAbsorptionAmount)));
                } else {
                    player.removeMetadata("RPG_Absorption_Shield", RPGCore.getInstance());
                    CombatManager.syncLightShieldAfterReduction(player, 0.0, 0.0);
                    player.setAbsorptionAmount(0.0);
                    player.removePotionEffect(PotionEffectType.ABSORPTION);
                }
            } else if (player.hasMetadata("Light_Shield_Amount")) {
                player.removeMetadata("Light_Shield_Amount", RPGCore.getInstance());
            }

            bossBarManager.updateBars(player, rpgPlayer);
        }

        // Rút chung Pet_Lifesteal_Pool cho toàn bộ thú đang giữ pool (1 lần/giây)
        SummonPetManager.drainAllPetLifeStealPools();
    }
}