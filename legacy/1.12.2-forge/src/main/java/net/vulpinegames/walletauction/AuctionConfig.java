package net.vulpinegames.walletauction;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Same keys, defaults and validation as the modern walletauction.json. */
public final class AuctionConfig {
	public int maxActiveListings = 10;
	public int listingDurationSeconds = 7 * 24 * 60 * 60;
	public int maxPrice = 1_000_000_000;
	public int maxItemBytes = 1_048_576;
	public int guiPageSize = 28;
	public int guiRefreshTicks = 200;
	public List<String> blockedItems = new ArrayList<>();

	public static AuctionConfig load(Path configDir) {
		Path file = configDir.resolve("walletauction.json");
		try {
			Files.createDirectories(configDir);
			Gson gson = new GsonBuilder().setPrettyPrinting().create();
			if (!Files.exists(file)) {
				Files.write(file, gson.toJson(new AuctionConfig()).getBytes(StandardCharsets.UTF_8));
			}
			String json = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
			AuctionConfig config = gson.fromJson(json, AuctionConfig.class);
			if (config == null || config.maxActiveListings < 1 || config.listingDurationSeconds < 60
				|| config.maxPrice < 1 || config.maxItemBytes < 1024 || config.guiPageSize < 1 || config.guiPageSize > 28
				|| config.guiRefreshTicks < 100 || config.guiRefreshTicks > 1200
				|| config.blockedItems == null) {
				throw new IllegalArgumentException("Invalid auction limits");
			}
			return config;
		} catch (IOException | RuntimeException e) {
			WalletAuction.LOGGER.error("[WalletAuction] Cannot load {}: {}", file, e.toString());
			return null;
		}
	}
}
