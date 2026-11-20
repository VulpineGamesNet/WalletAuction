package net.vulpinegames.walletauction;

import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.gui.AuctionMenu;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WalletAuction {
	public static final String MOD_ID = /*$ mod_id*/ "walletauction";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static final AuctionStore STORE = new AuctionStore();
	private static AuctionConfig config;
	private static Path configDir;
	private static MinecraftServer runningServer;
	private static long readyGeneration = -1;
	private static int ticks;

	private WalletAuction() {}

	public static void onInitialize() {
		LOGGER.info("[WalletAuction] Initializing");
	}

	public static void onServerStarted(MinecraftServer server, Path dir) {
		runningServer = server;
		configDir = dir;
		config = AuctionConfig.load(dir);
		readyGeneration = -1;
		ensureReady();
	}

	public static void onServerStopping(MinecraftServer server) {
		AuctionActions.clearDeliveryWarnings();
		readyGeneration = -1;
		config = null;
		configDir = null;
		runningServer = null;
		ticks = 0;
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

	public static void onServerTick() {
		if (config == null) return;
		if (++ticks % config.guiRefreshTicks == 0 && runningServer != null && ensureReady()) {
			for (ServerPlayer player : runningServer.getPlayerList().getPlayers()) {
				AuctionActions.deliverPending(player, 4);
				if (player.containerMenu instanceof AuctionMenu menu) menu.refresh();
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
		try {
			if (runningServer != null) AuctionActions.expireStock(runningServer, System.currentTimeMillis(), 20);
		} catch (Exception e) {
			LOGGER.error("[WalletAuction] Stock expiry sweep failed: {}", e.toString());
		}
	}

	public static void onPlayerLogin(ServerPlayer player) {
		if (config != null) AuctionActions.remindOutOfStock(player);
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
