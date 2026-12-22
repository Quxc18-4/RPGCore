package vn.minecraft.rPGCore.skills.summoner.pets;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitRunnable;
import vn.minecraft.rPGCore.RPGCore;
import vn.minecraft.rPGCore.classes.impl.SummonerClass;
import vn.minecraft.rPGCore.managers.StatusEffectManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.skills.summoner.SummonLightSpiritSkill;

import java.util.List;
import java.util.function.BiPredicate;

public class GrandLightSpiritProfile implements IPetProfile {

    public static final String META_IMMUNITY_ACTIVE = "GrandLight_Immunity_Active";
    public static final String META_IMMUNITY_CD = "GrandLight_Immunity_CD";
    public static final String META_SHIELD_CD = "GrandLight_Shield_CD";
    public static final String META_ABSORPTION_SHIELD = "RPG_Absorption_Shield";
    public static final String META_HARD_SHIELD_ACTIVE = "Hard_Shield_Active";
    public static final String META_LIGHT_SHIELD_AMOUNT = "Light_Shield_Amount";
    public static final String META_LIGHT_SHIELD_TASK = "Light_Shield_Task";
    public static final String META_RESONANCE_STATS = "Resonance_Stats";

    public static final long IMMUNITY_COOLDOWN_MS = 30000L; // 30 giây
    public static final long SHIELD_COOLDOWN_MS = 60000L;   // 60 giây
    public static final int AURA_INTERVAL_TICKS = 200;      // 10 giây

    private static final double FOLLOW_RANGE_TELEPORT = 25.0;
    private static final double AURA_RADIUS = 5.0;          // Phạm vi AoE quanh chủ nhân
    private static final double PARTY_HEAL_RATIO = 0.50;    // Đồng đội Party nhận 50% hiệu quả hồi
    private static final double SHIELD_HP_RATIO = 0.20;     // Giáp ảo = 20% Max HP chủ
    private static final long SHIELD_DURATION_TICKS = 80L;  // Giữ cứng 4 giây
    private static final long TASK_PERIOD_TICKS = 10L;      // 0.5 giây/nhịp

    // Hook nối mềm RPGParty -> RPGCore (mặc định tắt để tránh phụ thuộc vòng)
    private static BiPredicate<Player, Player> partyChecker = (owner, ally) -> false;

    public static void setPartyChecker(BiPredicate<Player, Player> checker) {
        partyChecker = (checker != null) ? checker : (owner, ally) -> false;
    }

    @Override
    public String getId() { return "GrandLightSpirit"; }

    @Override
    public boolean isMagicDamage() { return true; }

    @Override
    public String getArchetype() { return "Support"; }

    @Override
    public String getElement() { return "Light"; }

    @Override
    public String getFusionTargetId() { return null; }

    @Override
    public String getFusionTargetName() { return null; }

    @Override
    public double getBaseFlatDamage(int level) { return 0.0; }

    @Override
    public double getWeaponScaling(int level) { return 0.0; }

    @Override
    public void onSpawn(Player owner, LivingEntity pet, int level, double... extraArgs) {
        if (owner == null || pet == null || !owner.isOnline()) return;
        RPGCore plugin = RPGCore.getInstance();

        AttributeInstance scaleAttr = pet.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(2.2);
        }

        double maxHp = 2500.0 + (level * 350.0);
        AttributeInstance maxHpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
        if (maxHpAttr != null) {
            maxHpAttr.setBaseValue(Math.max(1.0, maxHp));
            pet.setHealth(Math.max(1.0, maxHpAttr.getValue()));
        }

        pet.setCustomName("§6§lĐại Tinh Linh Ánh Sáng §c[LV." + level + "]");
        pet.setCustomNameVisible(true);
        pet.setCollidable(false);
        pet.setCanPickupItems(false);
        // Nhường quyền bay cho AI gotoowner 15 của MythicMobs

        pet.setMetadata("Summoner_Pet", new FixedMetadataValue(plugin, owner.getUniqueId().toString()));
        pet.setMetadata("Pet_Type", new FixedMetadataValue(plugin, getId()));
        pet.setMetadata("Summon_Level", new FixedMetadataValue(plugin, level));
        pet.setMetadata(SummonLightSpiritSkill.META_HEAL_TIMER, new FixedMetadataValue(plugin, AURA_INTERVAL_TICKS));

        // Hiệu ứng tiến hóa
        World spawnWorld = pet.getWorld();
        if (spawnWorld != null) {
            spawnWorld.spawnParticle(Particle.TOTEM_OF_UNDYING, pet.getLocation().add(0, 1.0, 0), 60, 1.0, 1.0, 1.0, 0.2);
            spawnWorld.spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 1.0, 0), 40, 0.8, 0.8, 0.8, 0.08);
            spawnWorld.playSound(pet.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        }

        // Cấp ngay 1 lần Miễn Nhiễm nếu không vướng cooldown cũ trên người chơi
        tryGrantImmunity(owner, plugin);
        // Tỏa ngay 1 nhịp Vòng Sáng Thánh chào sân
        triggerAoEHeal(owner, pet, level);

        final double teleportDistSq = FOLLOW_RANGE_TELEPORT * FOLLOW_RANGE_TELEPORT;

        // Vĩnh viễn không giới hạn thời gian
        new BukkitRunnable() {
            int cycle = 0;

            @Override
            public void run() {
                if (!pet.isValid() || pet.isDead() || !owner.isOnline()
                        || pet.hasMetadata("GrandLight_Sacrificed")) {
                    LightSpiritProfile.clearActiveMetaIfMatch(owner, pet, plugin);
                    owner.removeMetadata(META_IMMUNITY_ACTIVE, plugin);
                    if (!owner.isOnline()) {
                        clearEmergencyShield(owner, plugin);
                    }
                    this.cancel();
                    return;
                }

                cycle++;

                if (owner.isDead()) {
                    if (hasLightShieldMeta(owner)) {
                        clearEmergencyShield(owner, plugin);
                    }
                    return;
                }

                World petWorld = pet.getWorld();
                World ownerWorld = owner.getWorld();
                if (petWorld == null || ownerWorld == null) return;

                // 1. Teleport cứu hộ khi xa hơn 25 block hoặc khác world
                if (!petWorld.equals(ownerWorld) || pet.getLocation().distanceSquared(owner.getLocation()) > teleportDistSq) {
                    pet.teleport(owner.getLocation().add(0, 1.5, 0));
                }

                if (cycle % 2 == 0) {
                    pet.getWorld().spawnParticle(Particle.END_ROD, pet.getLocation().add(0, 0.8, 0), 2, 0.4, 0.4, 0.4, 0.01);
                }

                // 2. Nạp lại Buff Miễn Nhiễm mỗi 30 giây
                tryGrantImmunity(owner, plugin);

                // 3. Khi chủ nhân dưới 40% máu -> tạo giáp ảo = 20% Max HP (CD 60s)
                AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
                if (ownerHpAttr != null) {
                    double ownerMaxHp = ownerHpAttr.getValue();
                    if (ownerMaxHp > 0.0 && owner.getHealth() < ownerMaxHp * 0.40) {
                        long readyAt = getLongMeta(owner, META_SHIELD_CD);
                        long now = System.currentTimeMillis();
                        if (now >= readyAt) {
                            owner.setMetadata(META_SHIELD_CD, new FixedMetadataValue(plugin, now + SHIELD_COOLDOWN_MS));
                            triggerEmergencyShield(owner, ownerMaxHp);
                        }
                    }
                }

                // 4. Vòng Sáng Thánh AoE R=5 quanh chủ nhân mỗi 10 giây
                int currentSkillLv = LightSpiritProfile.getIntMeta(pet, "Summon_Level", level);
                int healTimer = LightSpiritProfile.getIntMeta(pet, SummonLightSpiritSkill.META_HEAL_TIMER, AURA_INTERVAL_TICKS) - (int) TASK_PERIOD_TICKS;
                if (healTimer <= 0) {
                    pet.setMetadata(SummonLightSpiritSkill.META_HEAL_TIMER, new FixedMetadataValue(plugin, AURA_INTERVAL_TICKS));
                    triggerAoEHeal(owner, pet, currentSkillLv);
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
        if (owner == null || pet == null || !pet.isValid() || pet.isDead()
                || pet.hasMetadata("GrandLight_Sacrificed")) {
            return false;
        }

        RPGCore plugin = RPGCore.getInstance();
        double maxHp = LightSpiritProfile.getMaxHealthSafe(owner);

        // Tầng 1: Miễn nhiễm tử vong mỗi 30 giây (Đại Tinh Linh vẫn tồn tại)
        if (owner.hasMetadata(META_IMMUNITY_ACTIVE)) {
            LightSpiritProfile.applyTotemSave(owner, maxHp * 0.30, maxHp);

            owner.removeMetadata(META_IMMUNITY_ACTIVE, plugin);
            owner.setMetadata(
                    META_IMMUNITY_CD,
                    new FixedMetadataValue(plugin, System.currentTimeMillis() + IMMUNITY_COOLDOWN_MS)
            );

            owner.sendMessage("§6§l[Thánh Quang Miễn Nhiễm] §fNgăn chặn tử vong và hồi §a30% Máu tối đa§f! §7(Hồi lại sau 30s)");
            return true;
        }

        // Tầng 2: Lao vào đỡ đòn chí tử và tan biến (hoàn trả Mana ngay)
        Location from = pet.getLocation().add(0, 0.8, 0);
        Location to = owner.getLocation().add(0, 1.0, 0);
        if (from.getWorld() != null && to.getWorld() != null && from.getWorld().equals(to.getWorld())) {
            LightSpiritProfile.drawHealBeam(from, to, new Particle.DustOptions(Color.fromRGB(255, 215, 70), 2.0f));
            pet.teleport(to);
        }

        LightSpiritProfile.applyTotemSave(owner, maxHp * 0.30, maxHp);
        if (to.getWorld() != null) {
            to.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, to, 90, 1.2, 1.0, 1.2, 0.28);
        }

        pet.setMetadata("GrandLight_Sacrificed", new FixedMetadataValue(plugin, true));
        LightSpiritProfile.clearActiveMetaIfMatch(owner, pet, plugin);
        pet.remove();

        if (rpgOwner != null && rpgOwner.getCurrentClass() instanceof SummonerClass summonerClass) {
            summonerClass.unregisterPet(pet.getUniqueId(), rpgOwner);
        }

        owner.sendMessage("§c§l[Thánh Quang Hi Sinh] §6§lĐại Tinh Linh Ánh Sáng §fđã lao vào đỡ đòn chí tử và tan biến!");
        return true;
    }

    @Override
    public void onOwnerDeath(Player owner, RPGPlayer rpgOwner, LivingEntity pet) {
        if (owner == null) return;
        RPGCore plugin = RPGCore.getInstance();
        owner.removeMetadata(META_IMMUNITY_ACTIVE, plugin);
        owner.removeMetadata(LightSpiritProfile.META_TOTEM_INVULN_UNTIL, plugin);
        clearEmergencyShield(owner, plugin);
    }

    @Override
    public void onDeath(Player owner, LivingEntity pet) {
        if (pet == null) return;
        RPGCore plugin = RPGCore.getInstance();
        if (owner != null) {
            LightSpiritProfile.clearActiveMetaIfMatch(owner, pet, plugin);
            owner.removeMetadata(META_IMMUNITY_ACTIVE, plugin);
        }

        // Nếu đã tan biến do lao vào đỡ đòn thì onOwnerFatalDamage đã xử lý toàn bộ VFX
        if (pet.hasMetadata("GrandLight_Sacrificed")) {
            return;
        }

        World petWorld = pet.getWorld();
        if (petWorld == null) return;

        Location loc = pet.getLocation().add(0, 0.8, 0);
        petWorld.spawnParticle(Particle.TOTEM_OF_UNDYING, loc, 80, 1.5, 1.0, 1.5, 0.25);
        petWorld.playSound(loc, Sound.ITEM_TOTEM_USE, 0.8f, 1.3f);

        if (owner == null || !owner.isOnline() || owner.getWorld() == null || !owner.getWorld().equals(petWorld)) return;

        if (!owner.isDead() && owner.isValid() && owner.getLocation().distanceSquared(pet.getLocation()) <= 64.0) {
            AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
            if (ownerHpAttr != null) {
                LightSpiritProfile.applySafeHeal(owner, ownerHpAttr.getValue() * 0.15);
                owner.getWorld().spawnParticle(Particle.HEART, owner.getLocation().add(0, 1.8, 0), 5, 0.4, 0.4, 0.4, 0);
            }
        }

        for (Entity e : pet.getNearbyEntities(8.0, 5.0, 8.0)) {
            if (LightSpiritProfile.isMyPet(e, owner) && e.isValid() && !e.isDead() && !e.equals(pet)) {
                LivingEntity ally = (LivingEntity) e;
                AttributeInstance allyHpAttr = ally.getAttribute(Attribute.MAX_HEALTH);
                if (allyHpAttr != null) {
                    LightSpiritProfile.applySafeHeal(ally, allyHpAttr.getValue() * 0.15);
                    ally.getWorld().spawnParticle(Particle.HEART, ally.getLocation().add(0, 1.0, 0), 3, 0.3, 0.3, 0.3, 0);
                }
            }
        }
    }

    @Override
    public void onInteract(Player player, LivingEntity pet, ItemStack item) {
        if (player == null || pet == null) return;
        boolean ready = player.hasMetadata(META_IMMUNITY_ACTIVE);
        long cdLeft = Math.max(0L, getLongMeta(player, META_IMMUNITY_CD) - System.currentTimeMillis());
        String status;
        if (ready) {
            status = "§aSẵn sàng";
        } else if (cdLeft <= 0L) {
            status = "§eĐang kích hoạt lại...";
        } else {
            status = "§7Hồi sau " + String.format("%.1f", cdLeft / 1000.0) + "s";
        }
        player.playSound(pet.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITH_ITEM, 0.9f, 1.0f);
        player.sendMessage("§6§lĐại Tinh Linh Ánh Sáng §7— Miễn nhiễm: " + status);
    }

    // ==========================================
    // HỒI MÁU ĐA MỤC TIÊU (R = 5 QUANH CHỦ NHÂN)
    // ==========================================
    public static void triggerAoEHeal(Player owner, LivingEntity pet, int skillLevel) {
        if (owner == null || !owner.isOnline() || owner.isDead()) return;
        World world = owner.getWorld();
        if (world == null) return;

        // Giữ nguyên giá trị hồi phục của Allay Cấp 5 (Lv1: 7.5% -> Lv10: 12.5% Max HP)
        double healPct = SummonLightSpiritSkill.getHealPercentPerTier(skillLevel) * SummonLightSpiritSkill.MAX_LIGHT_SPIRIT_TIER;
        double auraRadiusSq = AURA_RADIUS * AURA_RADIUS;

        Location center = owner.getLocation().clone().add(0, 0.2, 0);
        drawHolyRing(center, AURA_RADIUS);
        world.playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.1f);

        boolean healedAny = false;

        // Hồi chủ nhân
        AttributeInstance ownerHpAttr = owner.getAttribute(Attribute.MAX_HEALTH);
        if (ownerHpAttr != null) {
            double healAmount = ownerHpAttr.getValue() * healPct;
            if (LightSpiritProfile.applySafeHeal(owner, healAmount)) {
                world.spawnParticle(Particle.HAPPY_VILLAGER, owner.getLocation().add(0, 1.2, 0), 6, 0.4, 0.4, 0.4, 0.05);
                healedAny = true;
            }
        }

        // Hồi các thú đồng minh & đồng đội Party (qua hook partyChecker) trong bán kính cầu R=5
        for (Entity e : owner.getNearbyEntities(AURA_RADIUS, AURA_RADIUS, AURA_RADIUS)) {
            if (!e.isValid() || e.isDead()) continue;
            if (e.getWorld() == null || !e.getWorld().equals(world)) continue;
            if (e.getLocation().distanceSquared(owner.getLocation()) > auraRadiusSq) continue;

            if (LightSpiritProfile.isMyPet(e, owner)) {
                LivingEntity ally = (LivingEntity) e;
                AttributeInstance allyHpAttr = ally.getAttribute(Attribute.MAX_HEALTH);
                if (allyHpAttr == null) continue;
                double healAmount = allyHpAttr.getValue() * healPct;
                if (LightSpiritProfile.applySafeHeal(ally, healAmount)) {
                    world.spawnParticle(Particle.HAPPY_VILLAGER, ally.getLocation().add(0, 0.8, 0), 4, 0.3, 0.3, 0.3, 0.05);
                    healedAny = true;
                }
            } else if (e instanceof Player allyPlayer && !allyPlayer.equals(owner)
                    && allyPlayer.isOnline() && partyChecker.test(owner, allyPlayer)) {
                AttributeInstance allyHpAttr = allyPlayer.getAttribute(Attribute.MAX_HEALTH);
                if (allyHpAttr == null) continue;
                double healAmount = allyHpAttr.getValue() * healPct * PARTY_HEAL_RATIO;
                if (LightSpiritProfile.applySafeHeal(allyPlayer, healAmount)) {
                    world.spawnParticle(Particle.HAPPY_VILLAGER, allyPlayer.getLocation().add(0, 1.2, 0), 4, 0.3, 0.3, 0.3, 0.05);
                    healedAny = true;
                }
            }
        }

        // Nếu cả chủ, bầy thú và đồng đội đều đầy máu -> tự hồi nhẹ bản thân Đại Tinh Linh
        if (!healedAny && pet != null && pet.isValid() && !pet.isDead()) {
            AttributeInstance petHpAttr = pet.getAttribute(Attribute.MAX_HEALTH);
            if (petHpAttr != null) {
                LightSpiritProfile.applySafeHeal(pet, petHpAttr.getValue() * healPct);
            }
        }
    }

    // ==========================================
    // NẠP BUFF MIỄN NHIỄM 30 GIÂY
    // ==========================================
    private void tryGrantImmunity(Player owner, RPGCore plugin) {
        if (owner.hasMetadata(META_IMMUNITY_ACTIVE)) return;

        long readyAt = getLongMeta(owner, META_IMMUNITY_CD);
        if (System.currentTimeMillis() >= readyAt) {
            owner.setMetadata(META_IMMUNITY_ACTIVE, new FixedMetadataValue(plugin, true));
            if (owner.getWorld() != null) {
                owner.getWorld().spawnParticle(Particle.END_ROD, owner.getLocation().add(0, 1.2, 0), 18, 0.5, 0.6, 0.5, 0.04);
            }
            owner.playSound(owner.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.5f, 1.7f);
            owner.sendMessage("§6§l[Thánh Quang Miễn Nhiễm] §fĐã sẵn sàng ngăn chặn 1 lần tử vong và hồi §a30% Máu tối đa§f!");
        }
    }

    // ==========================================
    // GIÁP ẢO KHẨN CẤP (20% MAX HP, CD 60S)
    // ==========================================
    private void triggerEmergencyShield(Player owner, double ownerMaxHp) {
        RPGCore plugin = RPGCore.getInstance();

        // Thanh tẩy toàn bộ debuff (Vanilla + custom metadata như Anti-Heal, Choáng, Chậm...) và đóng băng
        StatusEffectManager.cleanseNegativeEffects(owner);
        FrostbiteManager.clearFrozenState(owner);

        double shieldValue = ownerMaxHp * SHIELD_HP_RATIO;

        // Dọn khiên ánh sáng cũ (nếu còn) trước khi tính lượng cộng thêm
        clearEmergencyShield(owner, plugin);

        double currentShield = Math.max(0.0, getDoubleMeta(owner, META_ABSORPTION_SHIELD));
        // Khớp trần 100% Max HP hiện tại trong RegenTask.java để actualAdded luôn chính xác khi hết 4s
        double globalCap = ownerMaxHp * 1.0;
        double newTotal = Math.min(globalCap, currentShield + shieldValue);
        double actualAdded = Math.max(0.0, newTotal - currentShield);

        if (owner.getWorld() != null) {
            owner.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, owner.getLocation().add(0, 1.0, 0), 30, 0.5, 0.8, 0.5, 0.15);
            owner.getWorld().playSound(owner.getLocation(), Sound.ITEM_TOTEM_USE, 0.5f, 1.6f);
        }

        if (actualAdded <= 0.0) {
            owner.sendMessage("§6§l[Phước Lành Hộ Thể] §fĐã thanh tẩy hiệu ứng xấu!");
            return;
        }

        owner.setMetadata(META_ABSORPTION_SHIELD, new FixedMetadataValue(plugin, newTotal));
        owner.setMetadata(META_HARD_SHIELD_ACTIVE, new FixedMetadataValue(plugin, true));
        owner.setMetadata(META_LIGHT_SHIELD_AMOUNT, new FixedMetadataValue(plugin, actualAdded));

        BukkitRunnable expireTask = new BukkitRunnable() {
            @Override
            public void run() {
                clearEmergencyShieldIfTaskMatches(owner, plugin, this);
            }
        };
        expireTask.runTaskLater(plugin, SHIELD_DURATION_TICKS);
        owner.setMetadata(META_LIGHT_SHIELD_TASK, new FixedMetadataValue(plugin, expireTask));

        owner.sendMessage("§6§l[Phước Lành Hộ Thể] §fNhận §e+" + (int) actualAdded
                + " Giáp Ảo (Duy trì 4s) §fvà thanh tẩy hiệu ứng xấu! §7(Hồi chiêu: 60s)");
    }

    private static boolean hasLightShieldMeta(Player owner) {
        return owner != null && (owner.hasMetadata(META_LIGHT_SHIELD_AMOUNT) || owner.hasMetadata(META_LIGHT_SHIELD_TASK));
    }

    private static void clearEmergencyShieldIfTaskMatches(Player owner, RPGCore plugin, BukkitRunnable expectedTask) {
        if (owner == null || expectedTask == null || !owner.hasMetadata(META_LIGHT_SHIELD_TASK)) return;
        List<MetadataValue> taskMeta = owner.getMetadata(META_LIGHT_SHIELD_TASK);
        if (taskMeta == null || taskMeta.isEmpty() || taskMeta.get(0).value() != expectedTask) {
            return;
        }
        clearEmergencyShield(owner, plugin);
    }

    public static void clearEmergencyShield(Player owner, RPGCore plugin) {
        if (owner == null) return;

        if (owner.hasMetadata(META_LIGHT_SHIELD_TASK)) {
            List<MetadataValue> taskMeta = owner.getMetadata(META_LIGHT_SHIELD_TASK);
            if (taskMeta != null && !taskMeta.isEmpty() && taskMeta.get(0).value() instanceof BukkitRunnable task) {
                try {
                    if (!task.isCancelled()) {
                        task.cancel();
                    }
                } catch (IllegalStateException ignored) {}
            }
            owner.removeMetadata(META_LIGHT_SHIELD_TASK, plugin);
        }

        boolean hadAmountMeta = owner.hasMetadata(META_LIGHT_SHIELD_AMOUNT);
        double oldAmount = getDoubleMeta(owner, META_LIGHT_SHIELD_AMOUNT);
        if (hadAmountMeta) {
            owner.removeMetadata(META_LIGHT_SHIELD_AMOUNT, plugin);
        }

        boolean hadAbsorptionMeta = owner.hasMetadata(META_ABSORPTION_SHIELD);
        double cur = getDoubleMeta(owner, META_ABSORPTION_SHIELD);

        if (oldAmount > 0.0) {
            double remaining = Math.max(0.0, cur - oldAmount);
            if (remaining <= 0.0) {
                if (hadAbsorptionMeta) {
                    owner.removeMetadata(META_ABSORPTION_SHIELD, plugin);
                }
                if (!owner.hasMetadata(META_RESONANCE_STATS)) {
                    owner.removeMetadata(META_HARD_SHIELD_ACTIVE, plugin);
                }
            } else {
                owner.setMetadata(META_ABSORPTION_SHIELD, new FixedMetadataValue(plugin, remaining));
            }
        } else if (hadAmountMeta && hadAbsorptionMeta && cur <= 0.0) {
            owner.removeMetadata(META_ABSORPTION_SHIELD, plugin);
            if (!owner.hasMetadata(META_RESONANCE_STATS)) {
                owner.removeMetadata(META_HARD_SHIELD_ACTIVE, plugin);
            }
        }
    }

    private static void drawHolyRing(Location center, double radius) {
        if (center == null || center.getWorld() == null) return;
        World world = center.getWorld();
        Particle.DustOptions goldDust = new Particle.DustOptions(Color.fromRGB(255, 225, 105), 1.3f);
        for (int i = 0; i < 360; i += 20) {
            double rad = Math.toRadians(i);
            Location p = center.clone().add(Math.cos(rad) * radius, 0.15, Math.sin(rad) * radius);
            world.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, goldDust);
        }
    }

    private static double getDoubleMeta(Entity entity, String key) {
        if (entity == null || !entity.hasMetadata(key)) return 0.0;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asDouble() : 0.0;
    }

    private static long getLongMeta(Entity entity, String key) {
        if (entity == null || !entity.hasMetadata(key)) return 0L;
        List<MetadataValue> meta = entity.getMetadata(key);
        return (meta != null && !meta.isEmpty()) ? meta.get(0).asLong() : 0L;
    }
}