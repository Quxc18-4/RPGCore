package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill;

import java.util.List;

public class LightSpiritProfile implements IPetProfile {

    private static final double FOLLOW_RANGE_TELEPORT = 20.0;
    private static final double HEAL_SEARCH_RADIUS = 12.0;
    public static final int HEAL_INTERVAL_TICKS = 300; // 15 giây
    private static final long TASK_PERIOD_TICKS = 10L; // 0.5 giây/nhịp (tối ưu TPS)

    @Override
    public String getId() { return "LightSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getArchetype() { return "Support"; }

    @Override
    public String getElement() { return "Light"; }

    // Đã tắt dung hợp qua SummonFusionSkill (tự tiến hóa khi tái triệu hồi vượt cấp 5)
    @Override
    public String getFusionTargetId() { return null; }

    @Override
    public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) { return 0.0; }

    @Override
    public double getWeaponScaling(int level) { return 0.0; }

    @Override
    public String getNameColor() {
        return "§e";
    }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        RPGCore plugin = RPGCore.getInstance();

        int allayLevel = getAllayLevel(pet);
        double baseHp = 450.0 + (level * 70.0) + ((allayLevel - 1) * 150.0);
        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            pet.getAttribute(Attribute.MAX_HEALTH).setBaseValue(baseHp);
            pet.setHealth(baseHp);
        }

        pet.setCollidable(false);
        pet.setCanPickupItems(false);
        // Nhường quyền bay cho AI gotoowner 15 của MythicMobs

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));
        if (!pet.hasMetadata(SummonLightSpiritSkill.META_ALLAY_LEVEL)) {
            pet.setMetadata(SummonLightSpiritSkill.META_ALLAY_LEVEL, new FixedMetadataValue(plugin, 1));
        }
        if (!pet.hasMetadata("Summon_Level")) {
            pet.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
        }
        if (!pet.hasMetadata(SummonLightSpiritSkill.META_REMAINING_TICKS)) {
            int maxTicks = (int) Math.round(SummonLightSpiritSkill.getMaxDurationSeconds(level) * 20.0);
            pet.setMetadata(SummonLightSpiritSkill.META_REMAINING_TICKS, new FixedMetadataValue(plugin, maxTicks));
        }
        if (!pet.hasMetadata(SummonLightSpiritSkill.META_HEAL_TIMER)) {
            pet.setMetadata(SummonLightSpiritSkill.META_HEAL_TIMER, new FixedMetadataValue(plugin, HEAL_INTERVAL_TICKS));
        }

        int initSec = (int) Math.round(getIntMeta(pet, SummonLightSpiritSkill.META_REMAINING_TICKS, 500) / 20.0);
        updateDisplayName(pet, allayLevel, initSec);

        new BukkitRunnable() {
            int cycle = 0;

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()
                        || pet.hasMetadata("Light_Evolved")
                        || pet.hasMetadata("Light_Sacrificed")
                        || pet.hasMetadata("Light_Expired")) {
                    clearActiveMetaIfMatch(owner, pet, plugin);
                    this.cancel();
                    return;
                }

                cycle++;

                // 1. Đọc lại thời gian tồn tại (vì tái triệu hồi sẽ reset metadata này)
                int remaining = getIntMeta(pet, SummonLightSpiritSkill.META_REMAINING_TICKS, 0) - (int) TASK_PERIOD_TICKS;
                pet.setMetadata(SummonLightSpiritSkill.META_REMAINING_TICKS, new FixedMetadataValue(plugin, remaining));

                if (remaining <= 0) {
                    pet.setMetadata("Light_Expired", new FixedMetadataValue(plugin, true));
                    clearActiveMetaIfMatch(owner, pet, plugin);

                    pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.4, 0), 20, 0.4, 0.4, 0.4, 0.05);
                    pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 0.6f, 0.8f);
                    owner.sendMessage("§7[Tinh Linh Ánh Sáng] Đã hết thời gian duy trì và tan biến.");

                    pet.remove();

                    // Hoàn trả Mana ngay lập tức thay vì chờ task dọn rác 8 giây
                    RPGPlayer rpgOwner = plugin.getPlayerManager().getRPGPlayer(owner.getUniqueId());
                    if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass) {
                        ((SummonerClass) rpgOwner.getCurrentClass()).unregisterPet(pet.getUniqueId(), rpgOwner);
                    }

                    this.cancel();
                    return;
                }

                int currentAllayLv = getAllayLevel(pet);
                int currentSkillLv = getIntMeta(pet, "Summon_Level", level);

                // Cập nhật tên hiển thị kèm đếm ngược mỗi 1s
                if (cycle % 2 == 0) {
                    updateDisplayName(pet, currentAllayLv, Math.max(0, (int) Math.ceil(remaining / 20.0)));
                }

                if (owner.isDead()) return;

                // 2. Teleport cứu hộ khi rớt xa hoặc khác thế giới
                if (!pet.getWorld().equals(owner.getWorld()) || pet.getLocation().distance(owner.getLocation()) > FOLLOW_RANGE_TELEPORT) {
                    pet.teleport(owner.getLocation().add(0, 1.5, 0));
                }

                pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.35, 0), 1, 0.15, 0.15, 0.15, 0.01);

                // 3. Hồi máu đơn mục tiêu định kỳ mỗi 15 giây
                int healTimer = getIntMeta(pet, SummonLightSpiritSkill.META_HEAL_TIMER, HEAL_INTERVAL_TICKS) - (int) TASK_PERIOD_TICKS;
                if (healTimer <= 0) {
                    boolean healed = triggerSingleHeal(owner, pet, currentSkillLv, currentAllayLv);
                    pet.setMetadata(SummonLightSpiritSkill.META_HEAL_TIMER,
                            new FixedMetadataValue(plugin, healed ? HEAL_INTERVAL_TICKS : 20));
                } else {
                    pet.setMetadata(SummonLightSpiritSkill.META_HEAL_TIMER, new FixedMetadataValue(plugin, healTimer));
                }
            }
        }.runTaskTimer(plugin, 0L, TASK_PERIOD_TICKS);
    }

    @Override
    public double onAttack(Player owner, LivingEntity pet, LivingEntity target, double baseDamage) {
        return 0.0;
    }

    @Override
    public boolean onOwnerFatalDamage(Player owner, RPGPlayer rpgOwner, LivingEntity pet, EntityDamageEvent event) {
        if (pet.hasMetadata("Light_Evolved") || pet.hasMetadata("Light_Sacrificed") || pet.hasMetadata("Light_Expired")) {
            return false;
        }

        int tier = getAllayLevel(pet);
        double chance = SummonLightSpiritSkill.getDeathDefyChance(tier);

        if (Math.random() < chance) {
            double maxHp = getMaxHealthSafe(owner);
            applyTotemSave(owner, maxHp * 0.20, maxHp);

            Location from = pet.getLocation().add(0, 0.4, 0);
            Location to = owner.getLocation().add(0, 1.0, 0);
            if (from.getWorld() != null && from.getWorld().equals(to.getWorld())) {
                drawHealBeam(from, to, new Particle.DustOptions(Color.fromRGB(255, 240, 120), 1.5f));
            }

            RPGCore plugin = RPGCore.getInstance();
            pet.setMetadata("Light_Sacrificed", new FixedMetadataValue(plugin, true));
            clearActiveMetaIfMatch(owner, pet, plugin);
            pet.remove();

            if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass) {
                ((SummonerClass) rpgOwner.getCurrentClass()).unregisterPet(pet.getUniqueId(), rpgOwner);
            }

            owner.sendMessage("§6§l[Tinh Linh Hộ Mệnh] §eTinh Linh Ánh Sáng (Cấp " + tier + ") §fđã hy sinh đỡ cho bạn 1 mạng chí tử!");
            return true;
        }

        return false;
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        RPGCore plugin = RPGCore.getInstance();
        if (owner != null) {
            clearActiveMetaIfMatch(owner, pet, plugin);
        }

        // Bỏ qua hiệu ứng chết thường nếu tiến hóa / hết giờ / đã hi sinh đỡ đòn
        if (pet.hasMetadata("Light_Evolved") || pet.hasMetadata("Light_Sacrificed") || pet.hasMetadata("Light_Expired")) {
            return;
        }

        pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.4, 0), 25, 0.4, 0.4, 0.4, 0.08);
        pet.getWorld().playSound(pet.getLocation(), Sound.ENTITY_ALLAY_DEATH, 0.9f, 1.2f);

        if (owner == null || !owner.isOnline() || owner.isDead()) return;
        if (!owner.getWorld().equals(pet.getWorld()) || owner.getLocation().distance(pet.getLocation()) > 25.0) return;

        if (pet.getAttribute(Attribute.MAX_HEALTH) != null) {
            double petMaxHp = pet.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (applySafeHeal(owner, petMaxHp * 0.10)) {
                owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 1.5, 0), 3, 0.3, 0.3, 0.3, 0);
            }
        }
    }

    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        int tier = getAllayLevel(pet);
        int chancePct = (int) Math.round(SummonLightSpiritSkill.getDeathDefyChance(tier) * 100.0);
        player.playSound(pet.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 0.8f, 1.4f);
        player.sendMessage("§eTinh Linh Ánh Sáng §7— Tỉ lệ thế mạng hiện tại: §e" + chancePct + "%§7.");
    }

    // ==========================================
    // HELPER METHODS (DÙNG CHUNG CHO CÁC PROFILE ÁNH SÁNG)
    // ==========================================
    public static double getMaxHealthSafe(Player player) {
        return player.getAttribute(Attribute.MAX_HEALTH) != null
                ? player.getAttribute(Attribute.MAX_HEALTH).getValue()
                : 20.0;
    }

    public static void applyTotemSave(Player player, double targetHp, double maxHp) {
        player.setHealth(Math.min(maxHp, Math.max(1.0, targetHp)));
        player.setFireTicks(0);
        player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1.0, 0), 45, 0.6, 0.8, 0.6, 0.2);
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 0.9f, 1.1f);
    }

    public static boolean triggerSingleHeal(Player owner, LivingEntity pet, int skillLevel, int allayLevel) {
        LivingEntity target = findHealTarget(owner, pet);
        if (target == null || target.getAttribute(Attribute.MAX_HEALTH) == null) return false;

        double targetMaxHp = target.getAttribute(Attribute.MAX_HEALTH).getValue();
        double healPct = SummonLightSpiritSkill.getHealPercentPerTier(skillLevel) * allayLevel;
        double healAmount = targetMaxHp * healPct;

        if (applySafeHeal(target, healAmount)) {
            Location from = pet.getLocation().add(0, 0.35, 0);
            Location to = target.getLocation().add(0, target.getHeight() * 0.6, 0);

            drawHealBeam(from, to, new Particle.DustOptions(Color.fromRGB(255, 240, 140), 1.2f));
            target.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, to, 6, 0.3, 0.3, 0.3, 0.05);
            pet.getWorld().playSound(from, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.5f);
            return true;
        }
        return false;
    }

    public static void updateDisplayName(LivingEntity pet, int allayTier, int remainingSec) {
        int skillLevel = 1;
        if (pet.hasMetadata("Summon_Level") && !pet.getMetadata("Summon_Level").isEmpty()) {
            skillLevel = pet.getMetadata("Summon_Level").get(0).asInt();
        }
        String stars = SummonLightSpiritSkill.getTierStars(allayTier);
        SummonPetManager.updateDisplayName(pet, "Tinh Linh Ánh Sáng", skillLevel, stars, Math.max(0, remainingSec));
    }

    public static int getAllayLevel(Entity pet) {
        return Math.max(1, getIntMeta(pet, SummonLightSpiritSkill.META_ALLAY_LEVEL, 1));
    }

    public static int getIntMeta(Entity entity, String key, int fallback) {
        if (!entity.hasMetadata(key)) return fallback;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asInt() : fallback;
    }

    public static void clearActiveMetaIfMatch(Player owner, Entity pet, RPGCore plugin) {
        if (owner == null || pet == null || !owner.hasMetadata(SummonLightSpiritSkill.META_ACTIVE_ALLAY)) return;
        List<MetadataValue> meta = owner.getMetadata(SummonLightSpiritSkill.META_ACTIVE_ALLAY);
        if (meta != null && !meta.isEmpty() && meta.get(0).asString().equals(pet.getUniqueId().toString())) {
            owner.removeMetadata(SummonLightSpiritSkill.META_ACTIVE_ALLAY, plugin);
        }
    }

    static boolean isMyPet(Entity e, Player owner) {
        if (!(e instanceof LivingEntity) || !e.hasMetadata("Summoner_Pet")) return false;
        List<MetadataValue> meta = e.getMetadata("Summoner_Pet");
        if (meta == null || meta.isEmpty()) return false;
        return meta.get(0).asString().equals(owner.getUniqueId().toString());
    }

    static boolean applySafeHeal(LivingEntity target, double amount) {
        if (amount <= 0 || target == null || target.isDead() || !target.isValid()) return false;
        if (target instanceof Player && StatusEffectManager.isHealingBlocked((Player) target)) return false;
        if (target.getAttribute(Attribute.MAX_HEALTH) == null) return false;

        double maxHp = target.getAttribute(Attribute.MAX_HEALTH).getValue();
        double curHp = target.getHealth();
        if (curHp >= maxHp) return false;

        target.setHealth(Math.min(maxHp, curHp + amount));
        return true;
    }

    private static LivingEntity findHealTarget(Player owner, LivingEntity self) {
        if (!StatusEffectManager.isHealingBlocked(owner)
                && owner.getAttribute(Attribute.MAX_HEALTH) != null
                && owner.getHealth() < owner.getAttribute(Attribute.MAX_HEALTH).getValue()) {
            return owner;
        }

        LivingEntity lowestPet = null;
        double lowestRatio = 1.0;

        for (Entity e : owner.getNearbyEntities(HEAL_SEARCH_RADIUS, 8.0, HEAL_SEARCH_RADIUS)) {
            if (!isMyPet(e, owner) || e.equals(self) || e.isDead() || !e.isValid()) continue;
            LivingEntity ally = (LivingEntity) e;
            if (ally.getAttribute(Attribute.MAX_HEALTH) == null) continue;
            double maxHp = ally.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (maxHp <= 0) continue;
            double ratio = ally.getHealth() / maxHp;
            if (ratio < lowestRatio) {
                lowestRatio = ratio;
                lowestPet = ally;
            }
        }

        if (lowestPet != null) return lowestPet;

        if (self.getAttribute(Attribute.MAX_HEALTH) != null
                && self.getHealth() < self.getAttribute(Attribute.MAX_HEALTH).getValue()) {
            return self;
        }
        return null;
    }

    public static void drawHealBeam(Location start, Location end, Particle.DustOptions dust) {
        if (!start.getWorld().equals(end.getWorld())) return;
        Vector dir = end.toVector().subtract(start.toVector());
        double dist = dir.length();
        if (dist < 0.1) return;
        dir.normalize();
        for (double d = 0; d < dist; d += 0.4) {
            Location p = start.clone().add(dir.clone().multiply(d));
            start.getWorld().spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, dust);
        }
    }
}