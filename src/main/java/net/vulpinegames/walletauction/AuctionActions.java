package net.vulpinegames.walletauction;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

public final class AuctionActions {
	public record PreviewResult(String token, String itemId, int count, int price, long until) {}
	private record Preview(String token, int slot, int count, int price, byte[] payload, long until) {}
	public static final class ActionFailure extends Exception {
		public ActionFailure(String message) { super(message); }
	}

	private static final Map<UUID, Preview> PREVIEWS = new HashMap<>();

	private AuctionActions() {}

	public static void clearPreviews() {
		PREVIEWS.clear();
	}

	public static void discardPreview(UUID playerId, String token) {
		Preview preview = PREVIEWS.get(playerId);
		if (preview != null && preview.token.equals(token)) PREVIEWS.remove(playerId);
	}

	private static AuctionConfig config() throws ActionFailure {
		if (!WalletAuction.ensureReady()) throw new ActionFailure("Auction house is unavailable. Check Wallet and the server log.");
		return WalletAuction.config();
	}

	public static PreviewResult preview(ServerPlayer player, int price, int requestedCount) throws ActionFailure {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		ItemStack held = player.getInventory().getSelected();
		int count = requestedCount < 0 ? held.getCount() : requestedCount;
		if (held.isEmpty() || count < 1 || count > held.getCount()) throw new ActionFailure("Hold the item stack you want to sell.");
		if (config.blockedItems.contains(ItemCodec.itemId(held))) throw new ActionFailure("This item cannot be listed.");
		ItemStack offer = held.copy();
		offer.setCount(count);
		try {
			byte[] payload = ItemCodec.encode(player.getServer(), offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(player.getServer(), ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != count || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
			String token = UUID.randomUUID().toString().substring(0, 8);
			long until = System.currentTimeMillis() + config.previewSeconds * 1000L;
			PREVIEWS.put(player.getUUID(), new Preview(token, player.getInventory().selected, count, price, payload, until));
			return new PreviewResult(token, ItemCodec.itemId(offer), count, price, until);
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
	}

	public static long confirm(ServerPlayer player, String token) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		Preview preview = PREVIEWS.remove(player.getUUID());
		if (preview == null || !preview.token.equals(token) || preview.until < System.currentTimeMillis()) {
			throw new ActionFailure("Preview expired or token invalid. Preview the item again.");
		}
		if (player.getInventory().selected != preview.slot) throw new ActionFailure("Selected slot changed. Preview again.");
		ItemStack held = player.getInventory().getSelected();
		if (held.isEmpty() || held.getCount() < preview.count) throw new ActionFailure("Held item changed. Preview again.");
		ItemStack offer = held.copy();
		offer.setCount(preview.count);
		try {
			byte[] current = ItemCodec.encode(player.getServer(), offer);
			if (!Arrays.equals(current, preview.payload)) throw new ActionFailure("Held item changed. Preview again.");
			if (preview.price > config.maxPrice || current.length > config.maxItemBytes
				|| config.blockedItems.contains(ItemCodec.itemId(offer))) {
				throw new ActionFailure("Server listing rules changed. Preview again.");
			}
			long id = WalletAuction.store().createPending(player.getStringUUID(), ItemCodec.itemId(offer),
				offer.getHoverName().getString(), preview.count, preview.price, ItemCodec.FORMAT, current,
				System.currentTimeMillis() + config.listingDurationSeconds * 1000L, config.maxActiveListings);
			try {
				if (player.getInventory().selected != preview.slot || held != player.getInventory().getSelected()
					|| held.getCount() < preview.count) {
					WalletAuction.store().abandonPending(id, player.getStringUUID());
					throw new ActionFailure("Held item changed. Preview again.");
				}
				held.shrink(preview.count);
				player.getInventory().setChanged();
				player.containerMenu.broadcastChanges();
				WalletAuction.store().activate(id, player.getStringUUID());
				return id;
			} catch (SQLException error) {
				WalletAuction.LOGGER.error("[WalletAuction] Listing #{} was interrupted after item removal; administrator review required", id, error);
				throw new ActionFailure("Listing #" + id + " needs administrator review. Do not retry the item.");
			}
		} catch (IOException error) {
			throw new ActionFailure("Held item cannot be serialized.");
		}
	}

	public static AuctionStore.Listing buy(ServerPlayer player, long id) throws ActionFailure, SQLException {
		config();
		AuctionStore.Listing listing = WalletAuction.store().buy(id, player.getStringUUID());
		ServerPlayer seller = player.getServer().getPlayerList().getPlayer(UUID.fromString(listing.seller()));
		if (seller != null) {
			seller.sendSystemMessage(Component.literal("Your auction #" + id + " sold for $" + listing.price() + ".")
				.withStyle(ChatFormatting.GOLD));
		}
		return listing;
	}

	public static void cancel(ServerPlayer player, long id) throws ActionFailure, SQLException {
		config();
		WalletAuction.store().cancel(id, player.getStringUUID());
	}

	public static void claim(ServerPlayer player, long id) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		AuctionStore.Claim claim = WalletAuction.store().claim(id);
		if (claim == null || !claim.owner().equals(player.getStringUUID()) || !claim.status().equals("READY")) {
			throw new ActionFailure("Claim is unavailable.");
		}
		if (claim.payload().length > config.maxItemBytes) throw new ActionFailure("Claim data exceeds server limit. Contact an administrator.");
		ItemStack item;
		try {
			item = ItemCodec.decode(player.getServer(), claim.format(), claim.payload());
		} catch (IOException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Claim #{} could not decode", id, error);
			throw new ActionFailure("Item data cannot be decoded. Contact an administrator.");
		}
		int slot = -1;
		for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).isEmpty()) { slot = i; break; }
		if (slot < 0) throw new ActionFailure("Free one inventory slot before claiming.");
		WalletAuction.store().beginClaim(id, player.getStringUUID());
		player.getInventory().setItem(slot, item);
		player.getInventory().setChanged();
		player.containerMenu.broadcastChanges();
		try {
			WalletAuction.store().finishClaim(id, player.getStringUUID());
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Claim #{} delivered but database acknowledgement failed", id, error);
			throw new ActionFailure("Item delivered; claim #" + id + " needs administrator review. Keep the item.");
		}
	}
}
