package net.vulpinegames.walletauction;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.vulpinegames.wallet.chat.Msg;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Java 8 / 1.12.2 port of the modern AuctionActions; same checks and ordering. */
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

	private static String uuid(EntityPlayerMP player) {
		return player.getUniqueID().toString();
	}

	public static long sell(EntityPlayerMP player, int price, int requestedCount) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		ItemStack held = player.inventory.getCurrentItem();
		int count = requestedCount < 0 ? held.getCount() : requestedCount;
		if (held.isEmpty() || count < 1 || count > held.getCount()) throw new ActionFailure("Hold the item stack you want to sell.");
		if (config.blockedItems.contains(ItemCodec.itemId(held))) throw new ActionFailure("This item cannot be listed.");
		int selectedSlot = player.inventory.currentItem;
		ItemStack offer = held.copy();
		offer.setCount(count);
		byte[] payload;
		try {
			payload = ItemCodec.encode(offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != count || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
		long id = WalletAuction.store().createPending(uuid(player), ItemCodec.itemId(offer),
			count, price, ItemCodec.FORMAT, payload,
			System.currentTimeMillis() + config.listingDurationSeconds * 1000L, config.maxActiveListings);
		try {
			ItemStack currentHeld = player.inventory.getCurrentItem();
			ItemStack currentOffer = currentHeld.copy();
			currentOffer.setCount(count);
			if (player.inventory.currentItem != selectedSlot || held != currentHeld || held.getCount() < count
				|| !Arrays.equals(payload, ItemCodec.encode(currentOffer))) {
				WalletAuction.store().abandonPending(id, uuid(player));
				throw new ActionFailure("Held item changed. The listing was cancelled.");
			}
		} catch (IOException error) {
			WalletAuction.store().abandonPending(id, uuid(player));
			throw new ActionFailure("Held item changed. The listing was cancelled.");
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Listing #{} could not cancel its pending deposit", id, error);
			throw new ActionFailure("Listing #" + id + " needs administrator review. Do not retry the item.");
		}
		held.shrink(count);
		player.inventory.markDirty();
		player.openContainer.detectAndSendChanges();
		try {
			WalletAuction.store().activate(id, uuid(player));
			return id;
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Listing #{} was interrupted after item removal", id, error);
			throw new ActionFailure("Listing #" + id + " needs administrator review. Do not retry the item.");
		}
	}

	public static long adminSell(EntityPlayerMP player, int price, int amount, int partial) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		if (amount < 0 || partial < 0) throw new ActionFailure("Amount and purchase quantity cannot be negative.");
		ItemStack held = player.inventory.getCurrentItem();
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
			payload = ItemCodec.encode(offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != unitCount || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Admin item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
		long expiresAt = amount == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + config.listingDurationSeconds * 1000L;
		return WalletAuction.store().createAdminListing(uuid(player), ItemCodec.itemId(offer),
			amount, unitCount, price, ItemCodec.FORMAT, payload, expiresAt);
	}

	public static AuctionStore.Purchase buy(EntityPlayerMP player, long id) throws ActionFailure, SQLException {
		config();
		if (freeSlot(player) < 0) throw new ActionFailure("Free one inventory slot before buying.");
		AuctionStore.Purchase purchase = WalletAuction.store().buy(id, uuid(player));
		deliverForListing(player, purchase.deliveryListingId());
		if (!purchase.listing().isAdminStock()) {
			EntityPlayerMP seller = player.getServer() == null ? null
				: player.getServer().getPlayerList().getPlayerByUUID(UUID.fromString(purchase.listing().seller()));
			if (seller != null) send(seller, "Your auction #" + id + " sold for $" + purchase.listing().price() + ".");
		}
		return purchase;
	}

	public static void cancel(EntityPlayerMP player, long id) throws ActionFailure, SQLException {
		config();
		WalletAuction.store().cancel(id, uuid(player));
		deliverForListing(player, id);
	}

	public static void deliverPending(EntityPlayerMP player, int limit) {
		// A player on the death screen still sits in the player list, but 1.12.2
		// respawns into a fresh inventory (no keepInventory), so anything put in
		// now would be lost after the claim is already marked DELIVERED.
		if (!player.isEntityAlive()) return;
		if (!WalletAuction.ensureReady()) return;
		try {
			List<AuctionStore.Claim> pending = WalletAuction.store().readyClaims(uuid(player), limit);
			if (pending.isEmpty()) {
				WARNED_PENDING.remove(player.getUniqueID());
				return;
			}
			for (AuctionStore.Claim claim : pending) {
				if (!deliverClaim(player, claim)) {
					warnOnce(player, "Auction item waiting: free an inventory slot for automatic delivery.");
					return;
				}
				send(player, "Auction item from listing #" + claim.listingId() + " delivered.");
			}
			WARNED_PENDING.remove(player.getUniqueID());
		} catch (SQLException | ActionFailure error) {
			WalletAuction.LOGGER.error("[WalletAuction] Automatic delivery failed for {}", uuid(player), error);
			warnOnce(player, error.getMessage() + " Contact an administrator if needed.");
		}
	}

	private static void deliverForListing(EntityPlayerMP player, long listingId) {
		try {
			AuctionStore.Claim claim = WalletAuction.store().claimForListing(listingId);
			if (claim == null || !claim.owner().equals(uuid(player))) {
				throw new SQLException("Delivery record missing for listing #" + listingId);
			}
			if (deliverClaim(player, claim)) send(player, "Auction item delivered to your inventory.");
			else send(player, "Auction item saved for automatic delivery when an inventory slot is free.");
		} catch (SQLException | ActionFailure error) {
			WalletAuction.LOGGER.error("[WalletAuction] Delivery failed for listing #{}", listingId, error);
			send(player, error.getMessage() + " Contact an administrator if needed.");
		}
	}

	private static boolean deliverClaim(EntityPlayerMP player, AuctionStore.Claim claim) throws ActionFailure, SQLException {
		if (!claim.status().equals("READY") || !player.isEntityAlive()) return false;
		if (claim.payload().length > WalletAuction.config().maxItemBytes) {
			throw new ActionFailure("Stored auction item exceeds server limit.");
		}
		ItemStack item;
		try {
			item = ItemCodec.decode(claim.format(), claim.payload());
		} catch (IOException | RuntimeException error) {
			throw new ActionFailure("Stored auction item cannot be decoded.");
		}
		int slot = freeSlot(player);
		if (slot < 0) return false;
		WalletAuction.store().beginClaim(claim.id(), uuid(player));
		player.inventory.setInventorySlotContents(slot, item);
		player.inventory.markDirty();
		player.openContainer.detectAndSendChanges();
		try {
			WalletAuction.store().finishClaim(claim.id(), uuid(player));
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Delivery #{} inserted but database acknowledgement failed", claim.id(), error);
			throw new ActionFailure("Item delivered; delivery #" + claim.id() + " needs administrator review. Keep the item.");
		}
		return true;
	}

	private static int freeSlot(EntityPlayerMP player) {
		for (int slot = 0; slot < 36; slot++) {
			if (player.inventory.getStackInSlot(slot).isEmpty()) return slot;
		}
		return -1;
	}

	private static void warnOnce(EntityPlayerMP player, String message) {
		if (WARNED_PENDING.add(player.getUniqueID())) send(player, message);
	}

	public static void send(EntityPlayerMP player, String message) {
		player.sendMessage(Msg.gold(message));
	}
}
