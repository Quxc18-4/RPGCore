package vn.minecraft.rPGCore;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import vn.minecraft.rPGCore.api.events.IPartyProvider;
import vn.minecraft.rPGCore.auctionhouse.commands.AuctionCommand;
import vn.minecraft.rPGCore.auctionhouse.listeners.AuctionGUIListener;
import vn.minecraft.rPGCore.auctionhouse.managers.AuctionManager;
import vn.minecraft.rPGCore.auctionhouse.tasks.AuctionTaxTask;
import vn.minecraft.rPGCore.classes.ClassManager;
import vn.minecraft.rPGCore.classes.RPGClass;
import vn.minecraft.rPGCore.commands.*;
import vn.minecraft.rPGCore.cooking.CookingEngine;
import vn.minecraft.rPGCore.database.MongoManager;
import vn.minecraft.rPGCore.jobs.core.JobLeaderboard;
import vn.minecraft.rPGCore.jobs.core.JobManager;
import vn.minecraft.rPGCore.jobs.core.JobRegister;
import vn.minecraft.rPGCore.jobs.events.*;
import vn.minecraft.rPGCore.jobs.gui.JobSelectionGUI;
import vn.minecraft.rPGCore.listeners.*;
import vn.minecraft.rPGCore.managers.*;
import vn.minecraft.rPGCore.mounts.listeners.MountListener;
import vn.minecraft.rPGCore.mounts.managers.MountDataManager;
import vn.minecraft.rPGCore.mounts.managers.MountManager;
import vn.minecraft.rPGCore.mounts.ui.MountStableGUI;
import vn.minecraft.rPGCore.mounts.ui.MountStorageGUI;
import vn.minecraft.rPGCore.player.PlayerManager;
import vn.minecraft.rPGCore.player.RPGPlayer;
import vn.minecraft.rPGCore.player.tasks.RegenTask;
import vn.minecraft.rPGCore.playercommunication.listeners.DuelListener;
import vn.minecraft.rPGCore.playercommunication.listeners.InteractMenuListener;
import vn.minecraft.rPGCore.playercommunication.listeners.TradeGUIListener;
import vn.minecraft.rPGCore.playercommunication.managers.ArenaManager;
import vn.minecraft.rPGCore.playercommunication.managers.DuelManager;
import vn.minecraft.rPGCore.playercommunication.managers.FriendManager;
import vn.minecraft.rPGCore.playercommunication.managers.TradeManager;
import vn.minecraft.rPGCore.skills.SkillManager;
import vn.minecraft.rPGCore.skills.bard.BardCoreGUI;
import vn.minecraft.rPGCore.ui.*;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class RPGCore extends JavaPlugin {

    private static RPGCore instance;
    private PlayerManager playerManager;
    private ClassManager classManager;
    private BossBarManager bossBarManager;
    private VipManager vipManager;

    private BoredomManager boredomManager;
    private FoodBuffManager foodBuffManager;
    private SkillManager skillManager;
    private ItemManager itemManager;
    private FishingManager fishingManager;
    private BaitManager baitManager;
    private CurrencyManager currencyManager;
    private BackpackManager backpackManager;
    private ShopManager shopManager;

    private MountManager mountManager;
    private MountDataManager mountDataManager;

    private ToxicityManager toxicityManager;
    private AlchemistBuffManager alchemistBuffManager;
    private NPCManager npcManager;
    private GlobalEconomyManager globalEconomyManager;

    private RewardManager rewardManager;
    private AuctionManager auctionManager;
    private AuctionGUIListener auctionGUIListener;

    private TradeManager tradeManager;
    private FriendManager friendManager;
    private ArenaManager arenaManager;
    private DuelManager duelManager;
    private WebActionManager webActionManager;

    private IPartyProvider partyProvider;
    private boolean protocolLibHooked = false;

    @Override
    public void onEnable() {
        instance = this;
        initOrMigrateConfig();
        MongoManager.init(this);
        if (MongoManager.getInstance() == null || MongoManager.getInstance().getDatabase() == null) {
            getLogger().severe("Khong the ket noi MongoDB! Tat RPGCore de bao ve du lieu.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        if (getServer().getPluginManager().isPluginEnabled("ProtocolLib")) {
            try {
                this.protocolLibHooked = CombatPacketHook.register(this);
            } catch (Throwable t) {
                this.protocolLibHooked = false;
                getLogger().warning("Loi khi dang ky ProtocolLib CombatPacketHook: " + t.getMessage());
            }
        } else {
            getLogger().warning("Khong tim thay ProtocolLib — tam bo qua chan hat DAMAGE_INDICATOR & giam giat HURT_ANIMATION.");
        }

        this.webActionManager = new WebActionManager(this);
        this.webActionManager.start();
        AuthManager authManager = new AuthManager(this);
        this.vipManager = new VipManager(this, authManager);
        this.classManager = new ClassManager(this);
        this.classManager.loadClasses();
        StatusEffectManager.init();

        playerManager = new PlayerManager(this, classManager);
        bossBarManager = new BossBarManager();
        ClassGUI classGUI = new ClassGUI();
        AttrGUI attrGUI = new AttrGUI(playerManager);
        this.skillManager = new SkillManager(this);
        SkillUIManager skillUI = new SkillUIManager(playerManager, skillManager);
        BlacksmithGUI blacksmithGUI = new BlacksmithGUI();
        TrinketManager trinketManager = new TrinketManager();
        this.itemManager = new ItemManager(this);
        TrinketForgeGUI trinketForgeGUI = new TrinketForgeGUI(this.itemManager);

        FixedTrinketManager.getInstance().loadAll();
        FixedEquipmentManager.getInstance().loadAll();

        CookingEngine cookingEngine = new CookingEngine();
        CookingManager cookingManager = new CookingManager(this, this.itemManager, cookingEngine);

        this.boredomManager = new BoredomManager(this);
        this.foodBuffManager = new FoodBuffManager(this);

        this.toxicityManager = new ToxicityManager(this);
        this.alchemistBuffManager = new AlchemistBuffManager(this);
        BrewingManager brewingManager = new BrewingManager(this, this.itemManager);

        this.currencyManager = new CurrencyManager(this);
        this.globalEconomyManager = new GlobalEconomyManager(this);
        this.shopManager = new ShopManager(this, currencyManager);
        BankManager bankManager = new BankManager(currencyManager);
        this.npcManager = new vn.minecraft.rPGCore.managers.NPCManager(this);

        ArrowRecipeManager arrowRecipeManager = new ArrowRecipeManager(this);
        ArrowCraftingUI arrowCraftingUI = new ArrowCraftingUI(playerManager, arrowRecipeManager);
        AdminArrowCraftingUI adminArrowCraftingUI = new AdminArrowCraftingUI(arrowRecipeManager);
        ElementRotationGUI elementRotationGUI = new ElementRotationGUI();
        CropManager cropManager = new CropManager(this, this.itemManager);

        this.fishingManager = new FishingManager(this, this.itemManager);
        this.baitManager = new BaitManager(this, this.itemManager);

        this.mountManager = new MountManager(this);
        this.mountDataManager = new MountDataManager(this, this.mountManager);

        this.backpackManager = new BackpackManager(this);
        this.rewardManager = new RewardManager(this);
        this.auctionManager = new AuctionManager(this);
        this.auctionGUIListener = new AuctionGUIListener(this);
        this.tradeManager = new TradeManager(this);
        this.friendManager = new FriendManager(this);
        this.arenaManager = new ArenaManager(this);
        this.duelManager = new DuelManager(this);
        BuilderShopGUI builderShopGUI = new BuilderShopGUI();

        JobRegister.registerAllJobs();
        JobLeaderboard.updateLeaderboards();

        RepairGUI repairGUI = new RepairGUI();

        MountStableGUI mountStableGUI = new MountStableGUI(this);
        MountStorageGUI mountStorageGUI = new MountStorageGUI();

        getServer().getPluginManager().registerEvents(new AuthListener(authManager), this);
        getServer().getPluginManager().registerEvents(new VipListener(this.vipManager), this);
        getServer().getPluginManager().registerEvents(new SlotGUI(this), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(playerManager, bossBarManager), this);
        getServer().getPluginManager().registerEvents(new ClassGUIListener(playerManager, bossBarManager, classManager), this);
        getServer().getPluginManager().registerEvents(new ClassConfirmGUI(this), this);
        getServer().getPluginManager().registerEvents(new EquipmentListener(playerManager), this);
        getServer().getPluginManager().registerEvents(repairGUI, this);
        getServer().getPluginManager().registerEvents(attrGUI, this);
        getServer().getPluginManager().registerEvents(new ComboListener(this, playerManager, skillManager), this);
        getServer().getPluginManager().registerEvents(skillUI, this);
        getServer().getPluginManager().registerEvents(arrowCraftingUI, this);
        getServer().getPluginManager().registerEvents(adminArrowCraftingUI, this);
        getServer().getPluginManager().registerEvents(new DurabilityListener(playerManager), this);
        getServer().getPluginManager().registerEvents(blacksmithGUI, this);

        getServer().getPluginManager().registerEvents(new EquipmentMenuGUI(), this);
        getServer().getPluginManager().registerEvents(new EquipmentStrongboxGUI(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.ui.EquipmentCategoryGUI(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.ui.EquipmentRecipeCraftGUI(), this);

        getServer().getPluginManager().registerEvents(trinketManager, this);
        getServer().getPluginManager().registerEvents(trinketForgeGUI, this);
        getServer().getPluginManager().registerEvents(cookingManager, this);
        getServer().getPluginManager().registerEvents(new FoodListener(this, this.boredomManager, this.foodBuffManager), this);
        getServer().getPluginManager().registerEvents(new PotionListener(this, brewingManager), this);
        getServer().getPluginManager().registerEvents(new BankListener(this, bankManager, currencyManager, playerManager), this);
        getServer().getPluginManager().registerEvents(new ShopListener(shopManager, currencyManager), this);
        getServer().getPluginManager().registerEvents(elementRotationGUI, this);
        getServer().getPluginManager().registerEvents(new ConsumableListener(this, this.itemManager, this.boredomManager, cookingManager), this);
        getServer().getPluginManager().registerEvents(new JobManager.JobDataListener(), this);
        getServer().getPluginManager().registerEvents(new JobSelectionGUI(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.jobs.gui.QuestBoardGUI(), this);
        getServer().getPluginManager().registerEvents(new QuestListener(), this);
        getServer().getPluginManager().registerEvents(new CropProtectionListener(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.jobs.gui.JobShopGUI(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.jobs.gui.JobSkillTreeGUI(), this);
        getServer().getPluginManager().registerEvents(new vn.minecraft.rPGCore.jobs.gui.JobLeaderboardGUI(), this);
        getServer().getPluginManager().registerEvents(cropManager, this);
        getServer().getPluginManager().registerEvents(new FishingListener(this.fishingManager, this.itemManager), this);
        getServer().getPluginManager().registerEvents(new BaitCrafterGUI(this.itemManager, this.baitManager), this);
        getServer().getPluginManager().registerEvents(new MerchantListener(this), this);
        getServer().getPluginManager().registerEvents(new HerbHarvestListener(this.itemManager), this);
        getServer().getPluginManager().registerEvents(new AlchemistToolListener(this.itemManager), this);
        getServer().getPluginManager().registerEvents(new LostRecipeListener(), this);
        getServer().getPluginManager().registerEvents(this.mountDataManager, this);
        getServer().getPluginManager().registerEvents(mountStableGUI, this);
        getServer().getPluginManager().registerEvents(mountStorageGUI, this);
        getServer().getPluginManager().registerEvents(new MountListener(this.mountManager, mountStorageGUI), this);
        getServer().getPluginManager().registerEvents(new WaterFetchListener(this.itemManager), this);
        getServer().getPluginManager().registerEvents(new TrinketMenuGUI(), this);
        getServer().getPluginManager().registerEvents(new TrinketRandomCraftGUI(), this);
        getServer().getPluginManager().registerEvents(new TrinketRecipeCraftGUI(), this);
        getServer().getPluginManager().registerEvents(new BardCoreGUI(), this);
        getServer().getPluginManager().registerEvents(new RewardListener(this), this);
        getServer().getPluginManager().registerEvents(this.auctionGUIListener, this);
        getServer().getPluginManager().registerEvents(new InteractMenuListener(this), this);
        getServer().getPluginManager().registerEvents(new TradeGUIListener(this), this);
        getServer().getPluginManager().registerEvents(new DuelListener(this), this);
        getServer().getPluginManager().registerEvents(builderShopGUI, this);

        new RegenTask(playerManager, bossBarManager).runTaskTimer(this, 0L, 20L);

        new vn.minecraft.rPGCore.jobs.core.JobResetTask().runTaskTimerAsynchronously(this, 6000L, 6000L);

        getCommand("vip").setExecutor(new VipCommand(this, this.vipManager));
        getCommand("class").setExecutor(new ClassCommand(classManager, classGUI));
        getCommand("rpgadmin").setExecutor(new RPGAdminCommand(playerManager));
        getCommand("profile").setExecutor(new ProfileCommand(playerManager));
        getCommand("attr").setExecutor(new AttrCommand(attrGUI));
        getCommand("skill").setExecutor(new SkillCommand(skillUI));
        getCommand("binds").setExecutor(new BindsCommand(skillUI));
        getCommand("rpgclassadmin").setExecutor(new RPGClassAdminCommand(adminArrowCraftingUI));
        getCommand("arrow").setExecutor(new ArrowCommand(arrowRecipeManager));
        getCommand("ig").setExecutor(new ItemAdminCommand(this.itemManager));
        getCommand("job").setExecutor(new vn.minecraft.rPGCore.jobs.commands.JobCommand());

        AuthCommand authCmd = new AuthCommand(authManager);
        getCommand("login").setExecutor(authCmd);
        getCommand("register").setExecutor(authCmd);
        getCommand("forgotpw").setExecutor(authCmd);

        RewardCommand rewardCmd = new RewardCommand(this);
        getCommand("kit").setExecutor(rewardCmd);
        getCommand("kit").setTabCompleter(rewardCmd);
        getCommand("adminkit").setExecutor(rewardCmd);
        getCommand("adminkit").setTabCompleter(rewardCmd);
        getCommand("diemdanh").setExecutor(rewardCmd);
        getCommand("applyroot").setExecutor(new ApplyRootCommand());

        AuctionCommand ahCmd = new AuctionCommand(this);
        getCommand("ah").setExecutor(ahCmd);
        getCommand("ahc").setExecutor(ahCmd);

        if (this.getCommand("slot") != null) {
            this.getCommand("slot").setExecutor(new SlotCommand(this));
        } else {
            getLogger().warning("Khong the tim thay lenh /slot trong plugin.yml!");
        }
        if (this.getCommand("bal") != null) {
            this.getCommand("bal").setExecutor(new BalanceCommand(this, playerManager, currencyManager));
        } else {
            getLogger().warning("Khong the tim thay lenh /bal trong plugin.yml!");
        }

        if (this.getCommand("repairadmin") != null) {
            this.getCommand("repairadmin").setExecutor(new RepairAdminCommand());
        }
        if (this.getCommand("eq") != null) {
            this.getCommand("eq").setExecutor(new EquipmentCommand());
        } else {
            getLogger().warning("Khong the tim thay lenh /eq trong plugin.yml!");
        }
        if (this.getCommand("spawnnpc") != null) {
            this.getCommand("spawnnpc").setExecutor(new SpawnNPCCommand(this));
        }
        if (this.getCommand("dummy") != null) {
            this.getCommand("dummy").setExecutor(new DummyCommand());
        }
        if (this.getCommand("h") != null) {
            this.getCommand("h").setExecutor(new vn.minecraft.rPGCore.mounts.commands.MountCommand(this.mountManager, mountStableGUI));
        } else {
            getLogger().warning("Khong the tim thay lenh /h trong plugin.yml!");
        }
        if (this.getCommand("tforge") != null) {
            this.getCommand("tforge").setExecutor(trinketForgeGUI);
        }
        if (this.getCommand("trade") != null) {
            this.getCommand("trade").setExecutor(new vn.minecraft.rPGCore.playercommunication.commands.TradeCommand(this));
        } else {
            getLogger().warning("Khong the tim thay lenh /trade trong plugin.yml!");
        }
        if (this.getCommand("friend") != null) {
            this.getCommand("friend").setExecutor(new vn.minecraft.rPGCore.playercommunication.commands.FriendCommand(this));
        } else {
            getLogger().warning("Khong the tim thay lenh /friend trong plugin.yml!");
        }
        if (this.getCommand("arena") != null) {
            this.getCommand("arena").setExecutor(new vn.minecraft.rPGCore.playercommunication.commands.ArenaAdminCommand(this));
        } else {
            getLogger().warning("Khong the tim thay lenh /arena trong plugin.yml!");
        }

        if (this.getCommand("duel") != null) {
            this.getCommand("duel").setExecutor(new vn.minecraft.rPGCore.playercommunication.commands.DuelCommand(this));
        } else {
            getLogger().warning("Khong the tim thay lenh /duel trong plugin.yml!");
        }

        if (this.getCommand("shop") != null) {
            this.getCommand("shop").setExecutor(builderShopGUI);
        } else {
            getLogger().warning("Khong the tim thay lenh /shop trong plugin.yml!");
        }

        vn.minecraft.rPGCore.classes.impl.bard.BardGlobalManager.startEngine();

        getLogger().info("RPGCore đã được bật thành công!");

        // ==========================================
        // [ĐÃ FIX]: CƠ CHẾ AN TOÀN KHI DÙNG LỆNH /reload
        // Đuổi toàn bộ người chơi đang online ra sảnh để họ Join và Login lại từ đầu
        // ==========================================
        if (!Bukkit.getOnlinePlayers().isEmpty()) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.kickPlayer("§c§lHỆ THỐNG CẬP NHẬT\n\n§fServer vừa được tải lại (Reload).\n§fVui lòng kết nối lại để đảm bảo an toàn dữ liệu!");
            }
        }

        Bukkit.getScheduler().runTaskTimerAsynchronously(this,
                vn.minecraft.rPGCore.jobs.core.JobLeaderboard::updateLeaderboards,
                144000L, 144000L);

        // ==========================================
        // HỆ THỐNG AUTO-SAVE (MỖI 5 PHÚT)
        // ==========================================
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (this.mountDataManager != null) {
                this.mountDataManager.saveAll(true, false);
            }
            if (this.playerManager != null) {
                this.playerManager.saveAllPlayers(true);
            }
            vn.minecraft.rPGCore.jobs.core.JobManager.saveAll(true);

            getLogger().info("§a[Auto-Save] Đã lưu dữ liệu người chơi và thú cưỡi thành công!");
        }, 6000L, 6000L);
        new AuctionTaxTask(this).runTaskTimer(this, 20L * 60 * 30, 20L * 60 * 30);
    }

    @Override
    public void onDisable() {
        // Phải gọi TRƯỚC KHI lưu dữ liệu playerManager để Player trở về tọa độ gốc
        if (this.duelManager != null) {
            this.duelManager.forceEndAllDuels();
        }

        // Giải phóng toàn bộ skill đang hoạt động (khóa Mana, entity tạm, task...) trước khi lưu Player
        if (this.skillManager != null) {
            this.skillManager.cleanupAllSkills();
        }

        // Dọn dẹp trạng thái Class cho toàn bộ người chơi đang online TRƯỚC KHI saveAllPlayers(false)
        // (VD: Summoner hoàn trả Mana đã khóa của linh thú trước khi lưu vào MongoDB)
        if (playerManager != null) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                RPGPlayer rpgPlayer = playerManager.getRPGPlayer(player.getUniqueId());
                if (rpgPlayer != null && rpgPlayer.getCurrentClass() != null) {
                    rpgPlayer.getCurrentClass().onPlayerQuit(player, rpgPlayer);
                }
                StatusEffectManager.cleanupPlayer(player);
                CombatManager.cleanupPlayer(player.getUniqueId());
                if (this.bossBarManager != null) {
                    this.bossBarManager.removeBars(player);
                }
            }
        }

        // Gọi onDisable() cho TẤT CẢ các Class đã đăng ký (gồm cả class 0 người chơi online)
        if (this.classManager != null) {
            this.classManager.disableAllClasses();
        }

        if (playerManager != null) {
            playerManager.saveAllPlayers(false);
        }

        vn.minecraft.rPGCore.jobs.core.JobManager.saveAll(false);

        if (this.mountDataManager != null) {
            this.mountDataManager.saveAll(false, true);
        }
        if (this.mountManager != null) {
            this.mountManager.despawnAllActiveMounts();
        }
        if (this.webActionManager != null) {
            this.webActionManager.stop();
        }

        CombatManager.cleanupAll();
        StatusEffectManager.shutdown();
        if (this.protocolLibHooked) {
            CombatPacketHook.unregister();
            this.protocolLibHooked = false;
        }
        FloatingDamageManager.cleanupAll();
        getServer().getScheduler().cancelTasks(this);
        HandlerList.unregisterAll(this);

        getLogger().info("RPGCore da tat va luu du lieu an toan.");

        if (MongoManager.getInstance() != null) {
            MongoManager.getInstance().close();
        }
        instance = null;
    }

    public static RPGCore getInstance() { return instance; }
    public PlayerManager getPlayerManager() { return this.playerManager; }
    public ClassManager getClassManager() { return this.classManager; }
    public FoodBuffManager getFoodBuffManager() { return this.foodBuffManager; }
    public BoredomManager getBoredomManager() { return this.boredomManager; }
    public SkillManager getSkillManager() { return this.skillManager; }
    public BossBarManager getBossBarManager() { return this.bossBarManager; }
    public ItemManager getItemManager() { return this.itemManager; }
    public FishingManager getFishingManager() { return fishingManager; }
    public BaitManager getBaitManager() { return baitManager; }
    public MountManager getMountManager() { return this.mountManager; }
    public MountDataManager getMountDataManager() { return this.mountDataManager; }
    public CurrencyManager getCurrencyManager() { return this.currencyManager; }
    public BackpackManager getBackpackManager() { return backpackManager; }
    public ToxicityManager getToxicityManager() { return this.toxicityManager; }
    public AlchemistBuffManager getAlchemistBuffManager() { return this.alchemistBuffManager; }
    public NPCManager getNpcManager() { return this.npcManager; }
    public GlobalEconomyManager getGlobalEconomyManager() {
        return this.globalEconomyManager;
    }
    public RewardManager getRewardManager() { return rewardManager; }
    public ShopManager getShopManager() { return this.shopManager; }
    public AuctionManager getAuctionManager() { return auctionManager; }
    public AuctionGUIListener getAuctionGUIListener() {
        return this.auctionGUIListener;
    }
    public TradeManager getTradeManager() {
        return this.tradeManager;
    }
    public FriendManager getFriendManager() {
        return this.friendManager;
    }
    public ArenaManager getArenaManager() {
        return this.arenaManager;
    }
    public DuelManager getDuelManager() {
        return this.duelManager;
    }
    public VipManager getVipManager() {
        return this.vipManager;
    }

    public void setPartyProvider(vn.minecraft.rPGCore.api.events.IPartyProvider provider) {
        this.partyProvider = provider;
        getLogger().info("§a[API] Da ket noi thanh cong voi IPartyProvider!");
    }

    public vn.minecraft.rPGCore.api.events.IPartyProvider getPartyProvider() {
        return this.partyProvider;
    }
    public boolean isProtocolLibHooked() {
        return this.protocolLibHooked;
    }
    private void initOrMigrateConfig() {
        File configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()) {
            saveDefaultConfig();
            reloadConfig();
            return;
        }

        reloadConfig();
        int currentVersion = getConfig().getInt("config-version", 1);
        try (InputStream in = getResource("config.yml")) {
            if (in == null) return;
            YamlConfiguration defaultConfig = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8)
            );
            int defaultVersion = defaultConfig.getInt("config-version", 1);
            if (currentVersion < defaultVersion) {
                File backupFile = new File(getDataFolder(), "config.yml.bak-v" + currentVersion);
                Files.copy(configFile.toPath(), backupFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

                getConfig().setDefaults(defaultConfig);
                getConfig().options().copyDefaults(true);
                getConfig().set("config-version", defaultVersion);
                saveConfig();

                getLogger().info("[Config] Da nang cap config.yml tu v" + currentVersion + " len v"
                        + defaultVersion + " (backup: " + backupFile.getName() + ").");
            }
        } catch (Exception e) {
            getLogger().warning("[Config] Loi khi kiem tra/cap nhat config.yml: " + e.getMessage());
        }
    }
}