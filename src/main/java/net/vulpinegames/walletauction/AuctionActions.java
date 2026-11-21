package net.vulpinegames.walletauction;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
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
		AuctionConfig config = priced(price);
		ItemStack held = player.getInventory().getSelected();
		int count = requestedCount < 0 ? held.getCount() : requestedCount;
		if (held.isEmpty() || count < 1 || count > held.getCount()) throw new ActionFailure("Hold the item stack you want to sell.");
		return deposit(player, config, held, price, count, count, 0);
	}

	/** Lists the held stack as restockable stock, sold {@code bundle} items at a time for {@code price}. */
	public static long sellStock(ServerPlayer player, int price, int bundle) throws ActionFailure, SQLException {
		AuctionConfig config = priced(price);
		ItemStack held = player.getInventory().getSelected();
		if (held.isEmpty()) throw new ActionFailure("Hold the item stack you want to stock.");
		if (bundle < 1 || bundle > held.getMaxStackSize()) {
			throw new ActionFailure("Bundle size must be between 1 and " + held.getMaxStackSize() + " for this item.");
		}
		int count = held.getCount() / bundle * bundle;
		if (count < 1) throw new ActionFailure("Hold at least " + bundle + " of the item.");
		return deposit(player, config, held, price, count, bundle, bundle);
	}

	private static AuctionConfig priced(int price) throws ActionFailure {
		AuctionConfig config = config();
		if (price < 1 || price > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		return config;
	}

	/**
	 * Moves {@code count} items of the held stack into a new listing. The stored item is encoded at
	 * {@code payloadCount}: the whole lot, or one bundle of a stock listing ({@code unitCount > 0}).
	 */
	private static long deposit(ServerPlayer player, AuctionConfig config, ItemStack held, int price, int count,
	                            int payloadCount, int unitCount) throws ActionFailure, SQLException {
		if (config.blockedItems.contains(ItemCodec.itemId(held))) throw new ActionFailure("This item cannot be listed.");
		int selectedSlot = player.getInventory().selected;
		ItemStack offer = held.copy();
		offer.setCount(payloadCount);
		byte[] payload;
		try {
			payload = ItemCodec.encode(player.getServer(), offer);
			if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
			ItemStack roundTrip = ItemCodec.decode(player.getServer(), ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != payloadCount || !ItemCodec.sameItem(offer, roundTrip)) {
				throw new ActionFailure("Item data cannot be preserved safely.");
			}
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Item serialization rejected: {}", error.toString());
			throw new ActionFailure("This item cannot be safely serialized.");
		}
		long id = WalletAuction.store().createPending(player.getStringUUID(), ItemCodec.itemId(offer),
			count, unitCount, price, ItemCodec.FORMAT, payload, expiry(config), config.maxActiveListings);
		try {
			ItemStack currentHeld = player.getInventory().getSelected();
			ItemStack currentOffer = currentHeld.copy();
			currentOffer.setCount(payloadCount);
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

	/**
	 * Buys at the offer the buyer was shown: {@code expectedCount} items for {@code expectedPrice}. If the seller
	 * changed the price or the bundle size since then, nothing is bought.
	 */
	public static AuctionStore.Purchase buy(ServerPlayer player, long id, int expectedPrice, int expectedCount)
		throws ActionFailure, SQLException {
		AuctionConfig config = config();
		if (freeSlot(player) < 0) throw new ActionFailure("Free one inventory slot before buying.");
		AuctionStore.Purchase purchase = WalletAuction.store().buy(id, player.getStringUUID(), expectedPrice,
			expectedCount, expiry(config));
		deliverForListing(player, purchase.deliveryListingId());
		AuctionStore.Listing listing = purchase.listing();
		if (!listing.isAdminStock()) {
			ServerPlayer seller = player.getServer().getPlayerList().getPlayer(UUID.fromString(listing.seller()));
			if (seller != null && listing.isStock()) {
				send(seller, "Sold x" + purchase.count() + " from stock listing #" + id + " for $" + listing.price()
					+ " (x" + purchase.remaining() + " left).");
				if (purchase.soldOut()) send(seller, outOfStockNotice(listing, config.listingDurationSeconds * 1000L));
			} else if (seller != null) send(seller, "Your auction #" + id + " sold for $" + listing.price() + ".");
		}
		return purchase;
	}

	public static void cancel(ServerPlayer player, long id) throws ActionFailure, SQLException {
		config();
		AuctionStore.Listing listing = WalletAuction.store().listing(id);
		if (listing != null && listing.isPlayerStock()) {
			if (!listing.seller().equals(player.getStringUUID()) || !listing.isOpen()) throw new ActionFailure("Active listing not found.");
			closeStock(player.getServer(), listing, "CANCELLED", "CANCEL", player.getStringUUID());
			deliverPending(player, 4);
			return;
		}
		WalletAuction.store().cancel(id, player.getStringUUID());
		deliverForListing(player, id);
	}

	/** What a restock did: the listing, how many items went in, and its stock afterwards. */
	public record Restocked(long id, String itemId, int added, int stock) {
		public String message() {
			return "Added x" + added + " " + itemId + " to stock listing #" + id + " (now x" + stock
				+ " in stock). Its expiry was refreshed.";
		}
	}

	/**
	 * Restocks the player's own stock listing of the item they hold, so no listing number is needed. Fails
	 * with an explanation when they hold nothing, have no listing for it, or have several to choose from.
	 * {@code amount} is as in {@link #restock(ServerPlayer, long, int)}.
	 */
	public static Restocked restock(ServerPlayer player, int amount) throws ActionFailure, SQLException {
		config();
		AuctionStore.Listing listing = heldStockListing(player, "Hold the item you want to restock.",
			"/wallet ah restock id <id>" + (amount > 0 ? " " + amount : ""));
		return restock(player, listing.id(), amount);
	}

	/** What a price change did. {@code unit} is the bundle size of a stock listing, 0 for a lot sold whole. */
	public record Repriced(long id, String itemId, int oldPrice, int price, int unit) {
		public String message() {
			return (unit > 0 ? "Stock listing #" : "Listing #") + id + " (" + itemId + ") now costs $" + price
				+ (unit > 0 ? " per x" + unit : "") + " (was $" + oldPrice + ").";
		}
	}

	/** Changes the per-bundle price of the player's own stock listing of the item they hold. */
	public static Repriced reprice(ServerPlayer player, int price) throws ActionFailure, SQLException {
		priced(price);
		AuctionStore.Listing listing = heldStockListing(player,
			"Hold the item whose stock listing you want to reprice, or use /wallet ah price id <id> <price>.",
			"/wallet ah price id <id> " + price);
		return reprice(player, listing.id(), price);
	}

	/** Changes the price of one of the player's own open listings: a lot, or a stock listing's bundle price. */
	public static Repriced reprice(ServerPlayer player, long id, int price) throws ActionFailure, SQLException {
		priced(price);
		String owner = player.getStringUUID();
		AuctionStore.Listing before = WalletAuction.store().reprice(id, owner, price, owner);
		return new Repriced(id, before.itemId(), before.price(), price, before.unitCount());
	}

	/** What a withdrawal did: how many items came out of the listing and what it still holds. */
	public record Withdrawn(long id, String itemId, int taken, int stock, String closesIn) {
		public String message() {
			return "Took x" + taken + " " + itemId + " out of stock listing #" + id + " (x" + stock + " left). "
				+ "They arrive in your inventory as slots are free."
				+ (stock == 0 ? " The listing is now out of stock and closes in " + closesIn + " unless restocked." : "");
		}
	}

	/** Takes items out of the player's own stock listing of the held item. {@code amount} 0 or less means all. */
	public static Withdrawn withdraw(ServerPlayer player, int amount) throws ActionFailure, SQLException {
		config();
		AuctionStore.Listing listing = heldStockListing(player,
			"Hold the item whose stock you want to take out, or use /wallet ah withdraw id <id> <amount>.",
			"/wallet ah withdraw id <id> " + (amount > 0 ? String.valueOf(amount) : "all"));
		return withdraw(player, listing.id(), amount);
	}

	/**
	 * Takes {@code amount} items (a whole number of bundles; 0 or less means all) out of a player's stock listing
	 * without closing it. They come back like any return: one delivery per stack.
	 */
	public static Withdrawn withdraw(ServerPlayer player, long id, int amount) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		AuctionStore.Listing listing = ownStock(player, id);
		if (listing.count() < 1) throw new ActionFailure("Stock listing #" + id + " is empty.");
		int taken = amount > 0 ? amount : listing.count();
		if (taken > listing.count()) throw new ActionFailure("Stock listing #" + id + " holds only x" + listing.count() + ".");
		if (taken % listing.unitCount() != 0) {
			throw new ActionFailure("Stock listing #" + id + " sells bundles of x" + listing.unitCount()
				+ ", so the amount must be a multiple of " + listing.unitCount() + ".");
		}
		List<AuctionStore.Part> parts = stacks(player.getServer(), decode(player.getServer(), listing), taken);
		WalletAuction.store().withdraw(id, listing.seller(), listing.count(), taken, parts, expiry(config));
		deliverPending(player, 4);
		return new Withdrawn(id, listing.itemId(), taken, listing.count() - taken, span(config.listingDurationSeconds * 1000L));
	}

	/** What a bundle change did. */
	public record Rebundled(long id, String itemId, int oldUnit, int unit, int oldPrice, int price) {
		public String message() {
			return "Stock listing #" + id + " (" + itemId + ") now sells x" + unit + " for $" + price
				+ " (was x" + oldUnit + " for $" + oldPrice + ").";
		}
	}

	/** Changes the bundle size of the player's own stock listing of the held item. {@code price} below 1 keeps the price. */
	public static Rebundled rebundle(ServerPlayer player, int size, int price) throws ActionFailure, SQLException {
		config();
		AuctionStore.Listing listing = heldStockListing(player,
			"Hold the item whose stock listing you want to change, or use /wallet ah bundle id <id> <size> [price].",
			"/wallet ah bundle id <id> " + size + (price > 0 ? " " + price : ""));
		return rebundle(player, listing.id(), size, price);
	}

	/**
	 * Changes how many items one purchase of a stock listing gives, and optionally its price for that bundle.
	 * The stock must already be a whole number of the new bundles.
	 */
	public static Rebundled rebundle(ServerPlayer player, long id, int size, int price) throws ActionFailure, SQLException {
		AuctionConfig config = config();
		AuctionStore.Listing listing = ownStock(player, id);
		int newPrice = price > 0 ? price : listing.price();
		if (newPrice > config.maxPrice) throw new ActionFailure("Price must be between $1 and $" + config.maxPrice + ".");
		ItemStack unit = decode(player.getServer(), listing);
		if (size < 1 || size > unit.getMaxStackSize()) {
			throw new ActionFailure("Bundle size must be between 1 and " + unit.getMaxStackSize() + " for this item.");
		}
		if (listing.count() % size != 0) {
			throw new ActionFailure("Stock listing #" + id + " holds x" + listing.count() + ", which is not a whole number of x"
				+ size + " bundles. Restock or withdraw first.");
		}
		unit.setCount(size);
		byte[] payload;
		try {
			payload = ItemCodec.encode(player.getServer(), unit);
		} catch (IOException error) {
			throw new ActionFailure("Stored auction item cannot be encoded.");
		}
		if (payload.length > config.maxItemBytes) throw new ActionFailure("Item data exceeds server limit.");
		WalletAuction.store().rebundle(id, listing.seller(), listing.unitCount(), listing.count(), size, newPrice, payload);
		return new Rebundled(id, listing.itemId(), listing.unitCount(), size, listing.price(), newPrice);
	}

	/** The player's own open stock listing {@code id}, or a refusal. */
	private static AuctionStore.Listing ownStock(ServerPlayer player, long id) throws ActionFailure, SQLException {
		AuctionStore.Listing listing = WalletAuction.store().listing(id);
		if (listing == null || !listing.isPlayerStock() || !listing.seller().equals(player.getStringUUID()) || !listing.isOpen()) {
			throw new ActionFailure("You have no open stock listing #" + id + ".");
		}
		return listing;
	}

	/**
	 * The player's own open stock listing that holds the item in their hand. {@code emptyHand} is the refusal
	 * for an empty hand; {@code pick} is the command to suggest when several listings hold that item.
	 */
	private static AuctionStore.Listing heldStockListing(ServerPlayer player, String emptyHand, String pick)
		throws ActionFailure, SQLException {
		ItemStack held = player.getInventory().getSelected();
		if (held.isEmpty()) throw new ActionFailure(emptyHand);
		String heldId = ItemCodec.itemId(held);
		List<AuctionStore.Listing> matches = new ArrayList<>();
		long variant = 0;
		for (AuctionStore.Listing listing : WalletAuction.store().openStock(player.getStringUUID(), 50)) {
			if (!listing.itemId().equals(heldId)) continue;
			ItemStack template;
			try {
				template = decode(player.getServer(), listing);
			} catch (ActionFailure unreadable) {
				continue;
			}
			if (ItemCodec.sameItem(held, template)) matches.add(listing);
			else variant = listing.id();
		}
		if (matches.isEmpty()) {
			throw new ActionFailure(variant != 0
				? "The held " + heldId + " is not identical to the one in your stock listing #" + variant
					+ " (different enchantments, damage or other data)."
				: "You have no stock listing for " + heldId + ". Create one with /wallet ah stock <price> [bundle].");
		}
		if (matches.size() > 1) {
			StringBuilder choices = new StringBuilder();
			for (AuctionStore.Listing listing : matches) {
				choices.append(choices.length() == 0 ? "" : ", ").append('#').append(listing.id())
					.append(" ($").append(listing.price()).append(" per x").append(listing.unitCount()).append(')');
			}
			throw new ActionFailure("You have " + matches.size() + " stock listings for " + heldId + ": " + choices
				+ ". Pick one with " + pick + ".");
		}
		return matches.get(0);
	}

	/**
	 * Adds items matching a player's stock listing to it. With {@code amount} 0 or less it takes every matching
	 * stack in the main inventory, in whole bundles, up to the stock cap. A positive {@code amount} takes exactly
	 * that many items from the held stack and must be a whole number of bundles.
	 */
	public static Restocked restock(ServerPlayer player, long id, int amount) throws ActionFailure, SQLException {
		boolean all = amount <= 0;
		AuctionConfig config = config();
		AuctionStore.Listing listing = WalletAuction.store().listing(id);
		String owner = player.getStringUUID();
		if (listing == null || !listing.isPlayerStock() || !listing.seller().equals(owner) || !listing.isOpen()) {
			throw new ActionFailure("You have no open stock listing #" + id + ".");
		}
		if (config.blockedItems.contains(listing.itemId())) throw new ActionFailure("This item cannot be listed.");
		ItemStack template = decode(player.getServer(), listing);
		int bundle = listing.unitCount();
		int maxStock = (int) Math.min(Integer.MAX_VALUE, (long) config.maxStockStacks * template.getMaxStackSize());
		List<ItemStack> sources = new ArrayList<>();
		int available = 0;
		for (int slot = 0; slot < 36; slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			if (!all && slot != player.getInventory().selected) continue;
			if (stack.isEmpty() || !ItemCodec.sameItem(stack, template)) continue;
			sources.add(stack);
			available += stack.getCount();
		}
		if (available == 0) {
			throw new ActionFailure(all ? "You carry no items matching stock listing #" + id + "."
				: "Hold the same item as stock listing #" + id + ".");
		}
		int room = maxStock - listing.count();
		String full = "Stock listing #" + id + " is full (x" + maxStock + ").";
		int count;
		if (all) {
			count = Math.min(available, room) / bundle * bundle;
			if (count < 1) {
				throw new ActionFailure(room < bundle ? full
					: "You need at least x" + bundle + " to add a bundle to stock listing #" + id + ".");
			}
		} else {
			if (amount > available) throw new ActionFailure("You hold only x" + available + " of that item.");
			if (amount % bundle != 0) {
				throw new ActionFailure("Stock listing #" + id + " sells bundles of x" + bundle
					+ ", so the amount must be a multiple of " + bundle + ".");
			}
			if (amount > room) {
				throw new ActionFailure(room < bundle ? full : "Stock listing #" + id + " has room for only x" + room + ".");
			}
			count = amount;
		}
		// The stock is credited before the stacks shrink, in the same tick: a rejected update takes nothing.
		WalletAuction.store().restock(id, owner, count, maxStock, expiry(config));
		int left = count;
		for (ItemStack stack : sources) {
			int taken = Math.min(left, stack.getCount());
			stack.shrink(taken);
			left -= taken;
			if (left == 0) break;
		}
		player.getInventory().setChanged();
		player.containerMenu.broadcastChanges();
		return new Restocked(id, listing.itemId(), count, listing.count() + count);
	}

	/** Closes player stock listings whose expiry passed and queues whatever stock they still hold for return. */
	public static void expireStock(MinecraftServer server, long now, int limit) throws SQLException {
		for (AuctionStore.Listing listing : WalletAuction.store().expiringStock(now, limit)) {
			try {
				closeStock(server, listing, "EXPIRED", "EXPIRE", null);
				ServerPlayer seller = server.getPlayerList().getPlayer(UUID.fromString(listing.seller()));
				if (seller != null) {
					send(seller, "Stock listing #" + listing.id() + " (" + listing.itemId() + ") expired."
						+ (listing.count() > 0 ? " Its x" + listing.count() + " are being returned." : ""));
					deliverPending(seller, 4);
				}
			} catch (AuctionStore.Rejected changed) {
				// Sold, restocked or cancelled since it was read; the next sweep sees the new state.
			} catch (ActionFailure error) {
				WalletAuction.LOGGER.error("[WalletAuction] Stock listing #{} cannot be expired: {}", listing.id(), error.getMessage());
				WalletAuction.store().quarantineStock(listing.id(), error.getMessage());
			}
		}
	}

	/** Tells a seller, typically at login, which of their stock listings are empty and when they close. */
	public static void remindOutOfStock(ServerPlayer player) {
		if (!WalletAuction.ensureReady()) return;
		try {
			long now = System.currentTimeMillis();
			for (AuctionStore.Listing listing : WalletAuction.store().outOfStock(player.getStringUUID(), 10)) {
				send(player, outOfStockNotice(listing, listing.expiresAt() - now));
			}
		} catch (SQLException error) {
			WalletAuction.LOGGER.error("[WalletAuction] Out-of-stock reminder failed for {}", player.getStringUUID(), error);
		}
	}

	private static String outOfStockNotice(AuctionStore.Listing listing, long millisLeft) {
		return "Stock listing #" + listing.id() + " (" + listing.itemId() + ") is out of stock. Restock it within "
			+ span(millisLeft) + " or it closes: hold the item and run /wallet ah restock";
	}

	private static String span(long millis) {
		long minutes = Math.max(1, millis / 60_000L);
		if (minutes >= 2880) return (minutes / 1440) + " days";
		if (minutes >= 120) return (minutes / 60) + " hours";
		return minutes + (minutes == 1 ? " minute" : " minutes");
	}

	private static long expiry(AuctionConfig config) {
		return System.currentTimeMillis() + config.listingDurationSeconds * 1000L;
	}

	/** Splits a stock listing's remaining items into stacks and closes it with one return per stack. */
	private static void closeStock(MinecraftServer server, AuctionStore.Listing listing, String status, String action,
	                               String actor) throws ActionFailure, SQLException {
		List<AuctionStore.Part> parts = listing.count() > 0
			? stacks(server, decode(server, listing), listing.count()) : new ArrayList<>();
		WalletAuction.store().closeStock(listing.id(), listing.seller(), listing.count(), parts, status, action, actor);
	}

	/** Splits {@code count} items of {@code template} into full stacks plus a remainder, each encoded on its own. */
	private static List<AuctionStore.Part> stacks(MinecraftServer server, ItemStack template, int count) throws ActionFailure {
		List<AuctionStore.Part> parts = new ArrayList<>();
		int stackSize = template.getMaxStackSize();
		byte[] fullStack = null;
		try {
			for (int left = count; left > 0; left -= Math.min(left, stackSize)) {
				int size = Math.min(left, stackSize);
				byte[] payload = size == stackSize ? fullStack : null;
				if (payload == null) {
					ItemStack part = template.copy();
					part.setCount(size);
					payload = ItemCodec.encode(server, part);
					if (size == stackSize) fullStack = payload;
				}
				parts.add(new AuctionStore.Part(size, payload));
			}
		} catch (IOException error) {
			throw new ActionFailure("Stored auction item cannot be encoded.");
		}
		return parts;
	}

	private static ItemStack decode(MinecraftServer server, AuctionStore.Listing listing) throws ActionFailure {
		if (listing.payload().length > WalletAuction.config().maxItemBytes) {
			throw new ActionFailure("Stored auction item exceeds server limit.");
		}
		try {
			return ItemCodec.decode(server, listing.format(), listing.payload());
		} catch (IOException | RuntimeException error) {
			throw new ActionFailure("Stored auction item cannot be decoded.");
		}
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
