package net.vulpinegames.walletauction;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.command.AuctionCommands;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.gui.AuctionMenu;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;

/**
 * Forge 1.12.2 entrypoint. Same lifecycle as the modern WalletAuction: the
 * store migrates lazily on the first ready check of each Wallet database
 * generation, deliveries and menu refreshes run every guiRefreshTicks, and an
 * expiry sweep runs every 1200 ticks.
 */
@Mod(modid = WalletAuction.MOD_ID, name = "WalletAuction", version = WalletAuction.MOD_VERSION,
	dependencies = "required-after:wallet", acceptableRemoteVersions = "*",
	acceptedMinecraftVersions = "[1.12.2]")
public final class WalletAuction {
	public static final String MOD_ID = "walletauction";
	public static final String MOD_VERSION = "0.1.0-alpha.4";
	public static final Logger LOGGER = LogManager.getLogger(MOD_ID);
	private static final AuctionStore STORE = new AuctionStore();
	private static AuctionConfig config;
	private static Path configDir;
	private static MinecraftServer runningServer;
	private static long readyGeneration = -1;
	private static int ticks;

	@Mod.EventHandler
	public void preInit(FMLPreInitializationEvent event) {
		LOGGER.info("[WalletAuction] Initializing on Forge 1.12.2");
		WalletApi.registerSubcommand("ah", new AuctionCommands());
		MinecraftForge.EVENT_BUS.register(this);
	}

	@Mod.EventHandler
	public void serverStarted(FMLServerStartedEvent event) {
		runningServer = FMLCommonHandler.instance().getMinecraftServerInstance();
		configDir = Loader.instance().getConfigDir().toPath();
		config = AuctionConfig.load(configDir);
		readyGeneration = -1;
		ensureReady();
	}

	@Mod.EventHandler
	public void serverStopping(FMLServerStoppingEvent event) {
		AuctionActions.clearDeliveryWarnings();
		readyGeneration = -1;
		config = null;
		configDir = null;
		runningServer = null;
		ticks = 0;
	}

	@SubscribeEvent
	public void onServerTick(TickEvent.ServerTickEvent event) {
		if (event.phase == TickEvent.Phase.END) tick();
	}

	public static synchronized boolean ensureReady() {
		if (config == null || !WalletApi.isAvailable()) return false;
		long generation = WalletApi.databaseGeneration();
		if (readyGeneration == generation) return true;
		if (!STORE.migrate()) return false;
		if (!STORE.quarantineInterrupted()) return false;
		readyGeneration = generation;
		LOGGER.info("[WalletAuction] Ready on Wallet database generation {}", generation);
		return true;
	}

	private static void tick() {
		if (config == null) return;
		if (++ticks % config.guiRefreshTicks == 0 && runningServer != null && ensureReady()) {
			for (EntityPlayerMP player : new ArrayList<>(runningServer.getPlayerList().getPlayers())) {
				AuctionActions.deliverPending(player, 4);
				if (player.openContainer instanceof AuctionMenu) ((AuctionMenu) player.openContainer).refresh();
			}
		}
		if (ticks < 1200) return;
		ticks = 0;
		if (!ensureReady()) return;
		try {
			STORE.expireBatch(System.currentTimeMillis(), 20);
		} catch (Exception e) {
			LOGGER.error("[WalletAuction] Expiry sweep failed: {}", e.toString());
		}
	}

	public static boolean reloadConfig() {
		if (configDir == null) return false;
		AuctionConfig next = AuctionConfig.load(configDir);
		if (next == null) return false;
		config = next;
		return true;
	}

	public static AuctionStore store() {
		return STORE;
	}

	public static AuctionConfig config() {
		return config;
	}
}
