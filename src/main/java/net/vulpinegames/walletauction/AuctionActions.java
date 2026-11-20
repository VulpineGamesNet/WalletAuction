package net.vulpinegames.walletauction;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

public final class AuctionActions {
	public static final class ActionFailure extends Exception {
		public ActionFailure(String message) { super(message); }
	}

	private static final Set<UUID> WARNED_PENDING = new HashSet<>();

	private AuctionActions() {}

	public static void clearDeliveryWarnings() {
		WARNED_PENDING.clear();
	}

	private static AuctionConfig config() throws ActionFailure {
		if (!WalletAuction.ensureReady()) throw new ActionFailure("Auction house is unavailable. Check Wallet and the server log.");
		return WalletAuction.config();
	}

	public static long sell(ServerPlayer player, int price, int requestedCount) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		ItemStack held = player.getInventory().getSelected();
		int count = requestedCount < 0 ? held.getCount() : requestedCount;
		if (held.isEmpty() || count < 1 || count > held.getCount()) throw new ActionFailure("Hold the item stack you want to sell.");
		if (config.blockedItems.contains(ItemCodec.itemId(held))) throw new ActionFailure("This item cannot be listed.");
		int selectedSlot = player.getInventory().selected;
		ItemStack offer = held.copy();
		offer.setCount(count);
		byte[] payload;
		try {
			payload = ItemCodec.encode(player.getServer(), offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(player.getServer(), ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != count || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
		long id = WalletAuction.store().createPending(player.getStringUUID(), ItemCodec.itemId(offer),
			count, price, ItemCodec.FORMAT, payload,
			System.currentTimeMillis() + config.listingDurationSeconds * 1000L, config.maxActiveListings);
		try {
			ItemStack currentHeld = player.getInventory().getSelected();
			ItemStack currentOffer = currentHeld.copy();
			currentOffer.setCount(count);
			if (player.getInventory().selected != selectedSlot || held != currentHeld || held.getCount() < count
				|| !Arrays.equals(payload, ItemCodec.encode(player.getServer(), currentOffer))) {
				WalletAuction.store().abandonPending(id, player.getStringUUID());
				throw new ActionFailure("Held item changed. The listing was cancelled.");
			}
		} catch (IOException error) {
			WalletAuction.store().abandonPending(id, player.getStringUUID());
			throw new ActionFailure("Held item changed. The listing was cancelled.");
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Listing #{} could not cancel its pending deposit", id, error);
			throw new ActionFailure("Listing #" + id + " needs administrator review. Do not retry the item.");
		}
		held.shrink(count);
		player.getInventory().setChanged();
		player.containerMenu.broadcastChanges();
		try {
			WalletAuction.store().activate(id, player.getStringUUID());
			return id;
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Listing #{} was interrupted after item removal", id, error);
			throw new ActionFailure("Listing #" + id + " needs administrator review. Do not retry the item.");
		}
	}

	public static long adminSell(ServerPlayer player, int price, int amount, int partial) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		if (amount < 0 || partial < 0) throw new ActionFailure("Amount and purchase quantity cannot be negative.");
		ItemStack held = player.getInventory().getSelected();
		if (held.isEmpty()) throw new ActionFailure("Hold the item to list.");
		if (config.blockedItems.contains(ItemCodec.itemId(held))) throw new ActionFailure("This item cannot be listed.");
		int unitCount = partial > 0 ? partial : amount == 0 ? held.getCount() : amount;
		if (unitCount < 1 || unitCount > held.getMaxStackSize()) {
			throw new ActionFailure("Each purchase must fit in one item stack.");
		}
		if (amount > 0 && amount % unitCount != 0) {
			throw new ActionFailure("Amount must be a multiple of the purchase quantity.");
		}
		ItemStack offer = held.copy();
		offer.setCount(unitCount);
		byte[] payload;
		try {
			payload = ItemCodec.encode(player.getServer(), offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(player.getServer(), ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != unitCount || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Admin item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
		long expiresAt = amount == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + config.listingDurationSeconds * 1000L;
		return WalletAuction.store().createAdminListing(player.getStringUUID(), ItemCodec.itemId(offer),
			amount, unitCount, price, ItemCodec.FORMAT, payload, expiresAt);
	}

	public static AuctionStore.Purchase buy(ServerPlayer player, long id) throws ActionFailure, SQLException {
		config();
		if (freeSlot(player) < 0) throw new ActionFailure("Free one inventory slot before buying.");
		AuctionStore.Purchase purchase = WalletAuction.store().buy(id, player.getStringUUID());
		deliverForListing(player, purchase.deliveryListingId());
		if (!purchase.listing().isAdminStock()) {
			ServerPlayer seller = player.getServer().getPlayerList().getPlayer(UUID.fromString(purchase.listing().seller()));
			if (seller != null) send(seller, "Your auction #" + id + " sold for $" + purchase.listing().price() + ".");
		}
		return purchase;
	}

	public static void cancel(ServerPlayer player, long id) throws ActionFailure, SQLException {
		config();
		WalletAuction.store().cancel(id, player.getStringUUID());
		deliverForListing(player, id);
	}

	public static void deliverPending(ServerPlayer player, int limit) {
		if (!WalletAuction.ensureReady()) return;
		try {
			List<AuctionStore.Claim> pending = WalletAuction.store().readyClaims(player.getStringUUID(), limit);
			if (pending.isEmpty()) {
				WARNED_PENDING.remove(player.getUUID());
				return;
			}
			for (AuctionStore.Claim claim : pending) {
				if (!deliverClaim(player, claim)) {
					warnOnce(player, "Auction item waiting: free an inventory slot for automatic delivery.");
					return;
				}
				send(player, "Auction item from listing #" + claim.listingId() + " delivered.");
			}
			WARNED_PENDING.remove(player.getUUID());
		} catch (SQLException | ActionFailure error) {
			WalletAuction.LOGGER.error("[WalletAuction] Automatic delivery failed for {}", player.getStringUUID(), error);
			warnOnce(player, error.getMessage() + " Contact an administrator if needed.");
		}
	}

	private static void deliverForListing(ServerPlayer player, long listingId) {
		try {
			AuctionStore.Claim claim = WalletAuction.store().claimForListing(listingId);
			if (claim == null || !claim.owner().equals(player.getStringUUID())) {
				throw new SQLException("Delivery record missing for listing #" + listingId);
			}
			if (deliverClaim(player, claim)) send(player, "Auction item delivered to your inventory.");
			else send(player, "Auction item saved for automatic delivery when an inventory slot is free.");
		} catch (SQLException | ActionFailure error) {
			WalletAuction.LOGGER.error("[WalletAuction] Delivery failed for listing #{}", listingId, error);
			send(player, error.getMessage() + " Contact an administrator if needed.");
		}
	}

	private static boolean deliverClaim(ServerPlayer player, AuctionStore.Claim claim) throws ActionFailure, SQLException {
		if (!claim.status().equals("READY")) return false;
		if (claim.payload().length > WalletAuction.config().maxItemBytes) {
			throw new ActionFailure("Stored auction item exceeds server limit.");
		}
		ItemStack item;
		try {
			item = ItemCodec.decode(player.getServer(), claim.format(), claim.payload());
		} catch (IOException | RuntimeException error) {
			throw new ActionFailure("Stored auction item cannot be decoded.");
		}
		int slot = freeSlot(player);
		if (slot < 0) return false;
		WalletAuction.store().beginClaim(claim.id(), player.getStringUUID());
		player.getInventory().setItem(slot, item);
		player.getInventory().setChanged();
		player.containerMenu.broadcastChanges();
		try {
			WalletAuction.store().finishClaim(claim.id(), player.getStringUUID());
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Delivery #{} inserted but database acknowledgement failed", claim.id(), error);
			throw new ActionFailure("Item delivered; delivery #" + claim.id() + " needs administrator review. Keep the item.");
		}
		return true;
	}

	private static int freeSlot(ServerPlayer player) {
		for (int slot = 0; slot < 36; slot++) {
			if (player.getInventory().getItem(slot).isEmpty()) return slot;
		}
		return -1;
	}

	private static void warnOnce(ServerPlayer player, String message) {
		if (WARNED_PENDING.add(player.getUUID())) send(player, message);
	}

	private static void send(ServerPlayer player, String message) {
		player.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GOLD));
	}
}
