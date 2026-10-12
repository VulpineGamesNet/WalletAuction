package net.vulpinegames.walletauction;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class AuctionConfig {
	public int maxActiveListings = 10;
	public int listingDurationSeconds = 7 * 24 * 60 * 60;
	public int maxPrice = 1_000_000_000;
	public int maxItemBytes = 1_048_576;
	public int pageSize = 8;
	public int guiPageSize = 28;
	public int guiRefreshTicks = 200;
	public int previewSeconds = 60;
	public List<String> blockedItems = List.of();

	public static AuctionConfig load(Path configDir) {
		Path file = configDir.resolve("walletauction.json");
		try {
			Files.createDirectories(configDir);
			if (!Files.exists(file)) Files.writeString(file, new Gson().toJson(new AuctionConfig()));
			AuctionConfig config = new Gson().fromJson(Files.readString(file), AuctionConfig.class);
			if (config == null || config.maxActiveListings < 1 || config.listingDurationSeconds < 60
				|| config.maxPrice < 1 || config.maxItemBytes < 1024 || config.pageSize < 1
				|| config.pageSize > 20 || config.guiPageSize < 1 || config.guiPageSize > 28
				|| config.guiRefreshTicks < 100 || config.guiRefreshTicks > 1200
				|| config.previewSeconds < 5 || config.blockedItems == null) {
				throw new IllegalArgumentException("Invalid auction limits");
			}
			return config;
		} catch (IOException | RuntimeException e) {
			WalletAuction.LOGGER.error("[WalletAuction] Cannot load {}: {}", file, e.toString());
			return null;
		}
	}
}
