package net.vulpinegames.walletauction.gui;

import java.io.IOException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.AuctionActions;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

public final class AuctionMenu extends AbstractContainerMenu {
	private enum View { BROWSE, MINE, LISTING }
	private static final int TOP_SLOTS = 54;
	private static final int MAX_ICON_PAYLOAD = 16_384;
	private final SimpleContainer display = new SimpleContainer(TOP_SLOTS);
	private final ServerPlayer owner;
	private final Map<Integer, Long> targets = new HashMap<>();
	private final Map<Long, ItemStack> listingIcons = new HashMap<>();
	private View view = View.BROWSE;
	private View returnView = View.BROWSE;
	private AuctionStore.Sort sort = AuctionStore.Sort.NEWEST;
	private int page = 1;
	private long selectedId;
	/** Price and item count last drawn on the open listing page; a purchase only goes through at this offer. */
	private int shownPrice;
	private int shownCount;
	private boolean hasNext;

	public static void open(ServerPlayer player) {
		if (!WalletAuction.ensureReady()) {
			tell(player, "Auction house is unavailable.");
			return;
		}
		player.openMenu(new SimpleMenuProvider(
			(id, inventory, ignored) -> new AuctionMenu(id, inventory, player),
			Component.literal("Wallet Auction House")));
	}

	private AuctionMenu(int id, Inventory inventory, ServerPlayer player) {
		super(MenuType.GENERIC_9x6, id);
		owner = player;
		for (int row = 0; row < 6; row++) {
			for (int col = 0; col < 9; col++) {
				int slot = col + row * 9;
				addSlot(new Slot(display, slot, 8 + col * 18, 18 + row * 18) {
					@Override public boolean mayPlace(ItemStack stack) { return false; }
					@Override public boolean mayPickup(Player player) { return false; }
				});
			}
		}
		for (int row = 0; row < 3; row++) {
			for (int col = 0; col < 9; col++) {
				addSlot(new Slot(inventory, col + row * 9 + 9, 8 + col * 18, 139 + row * 18));
			}
		}
		for (int col = 0; col < 9; col++) addSlot(new Slot(inventory, col, 8 + col * 18, 197));
		render();
	}

	@Override
	public boolean stillValid(Player player) {
		return player == owner && owner.isAlive();
	}

	@Override
	public ItemStack quickMoveStack(Player player, int slot) {
		return ItemStack.EMPTY;
	}

	@Override
	public boolean canDragTo(Slot slot) {
		return false;
	}

	@Override
	public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
		return false;
	}

	@Override
	public void clicked(int slot, int button, ClickType type, Player player) {
		if (player != owner || slot < 0 || slot >= TOP_SLOTS || type != ClickType.PICKUP || button != 0) return;
		if (!getCarried().isEmpty()) {
			tell(owner, "Put down the item on your cursor before using the auction menu.");
			return;
		}
		if (view == View.LISTING) handleListing(slot);
		else handleGrid(slot);
	}

	@Override
	public void removed(Player player) {
		listingIcons.clear();
		super.removed(player);
	}

	public void refresh() {
		render();
	}

	private void handleGrid(int slot) {
		Long target = targets.get(slot);
		if (target != null) {
			selectedId = target;
			returnView = view;
			view = View.LISTING;
			render();
			return;
		}
		switch (slot) {
			case 37 -> {
				if (view == View.BROWSE) {
					sort = AuctionStore.Sort.values()[(sort.ordinal() + 1) % AuctionStore.Sort.values().length];
					page = 1;
					render();
				}
			}
			case 45 -> {
				if (page > 1) { page--; render(); }
			}
			case 47 -> {
				view = view == View.BROWSE ? View.MINE : View.BROWSE;
				page = 1;
				render();
			}
			case 53 -> {
				if (hasNext) { page++; render(); }
			}
			default -> {}
		}
	}

	private void handleListing(int slot) {
		if (slot == 45) { view = returnView; render(); return; }
		if (slot != 49 && slot != 51) return;
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
			if (listing == null || !usable(listing)) {
				tell(owner, "This listing is no longer available.");
				view = returnView;
				render();
				return;
			}
			boolean own = listing.seller().equals(owner.getStringUUID());
			if (slot == 51) {
				if (!own || !listing.isPlayerStock()) return;
				tell(owner, AuctionActions.restock(owner, selectedId, 0).message());
				render();
				return;
			}
			if (own) {
				AuctionActions.cancel(owner, selectedId);
				tell(owner, "Cancelled listing #" + selectedId + ".");
			} else {
				AuctionStore.Purchase bought = AuctionActions.buy(owner, selectedId, shownPrice, shownCount);
				tell(owner, "Bought x" + bought.count() + " from listing #" + selectedId
					+ " for $" + bought.listing().price() + ".");
				// Stock that is not exhausted stays open, so the buyer can click again for another bundle.
				if (listing.isStock() && (listing.isInfinite() || bought.remaining() > 0)) {
					render();
					return;
				}
			}
			listingIcons.remove(selectedId);
			view = returnView;
			render();
		} catch (AuctionActions.ActionFailure error) {
			tell(owner, error.getMessage());
			render();
		} catch (SQLException error) {
			databaseError(error);
			render();
		}
	}

	/** Whether the viewer can act on a listing: buy an active one, or manage their own empty stock listing. */
	private boolean usable(AuctionStore.Listing listing) {
		if (listing.expiresAt() <= System.currentTimeMillis()) return false;
		if (listing.status().equals("ACTIVE")) return true;
		return listing.isPlayerStock() && listing.isOpen() && listing.seller().equals(owner.getStringUUID());
	}

	private static String status(AuctionStore.Listing listing) {
		return listing.status().replace('_', ' ');
	}

	private void render() {
		targets.clear();
		hasNext = false;
		ItemStack filler = GuiItems.button(Items.GRAY_STAINED_GLASS_PANE, " ");
		for (int slot = 0; slot < TOP_SLOTS; slot++) display.setItem(slot, filler.copy());
		if (view != View.LISTING) {
			for (int index = 0; index < 28; index++) display.setItem(gridSlot(index), ItemStack.EMPTY);
		}
		try {
			switch (view) {
				case BROWSE -> renderBrowse();
				case MINE -> renderMine();
				case LISTING -> renderListing();
			}
		} catch (SQLException error) {
			databaseError(error);
			display.setItem(22, GuiItems.button(Items.BARRIER, "Auction data unavailable"));
		}
		broadcastChanges();
	}

	private void renderBrowse() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().browsePage(sort, page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("Auction listings");
	}

	private void renderMine() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().minePage(owner.getStringUUID(), page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("My listings");
	}

	private void renderListings(List<AuctionStore.Listing> listings) {
		int index = 0;
		for (AuctionStore.Listing listing : listings) {
			int slot = gridSlot(index++);
			ItemStack icon = listingIcon(listing);
			display.setItem(slot, icon);
			if (!icon.is(Items.BARRIER)) targets.put(slot, listing.id());
		}
		if (listings.isEmpty()) display.setItem(22, GuiItems.button(Items.CHEST, "No listings on this page"));
	}

	private int gridSlot(int index) {
		return (index / 7) * 9 + (index % 7) + 1;
	}

	private void renderGridControls(String label) {
		if (view == View.BROWSE) {
			display.setItem(37, GuiItems.button(Items.HOPPER, "Sort: " + sort.name().replace('_', ' '), "Click to change sort order."));
		}
		display.setItem(40, GuiItems.button(Items.PAPER, label + " · page " + page,
			"Hold an item and use /wallet ah sell <price> [amount] to list it.",
			"Use /wallet ah stock <price> [bundle] for a listing you can restock."));
		if (page > 1) display.setItem(45, GuiItems.button(Items.ARROW, "Previous page"));
		display.setItem(47, view == View.BROWSE
			? GuiItems.button(Items.ENDER_CHEST, "My listings")
			: GuiItems.button(Items.CHEST, "All listings"));
		display.setItem(49, GuiItems.button(Items.EMERALD, "Balance: $" + WalletApi.getBalance(owner.getStringUUID())));
		if (hasNext) display.setItem(53, GuiItems.button(Items.ARROW, "Next page"));
	}

	private void renderListing() throws SQLException {
		AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
		if (listing == null) {
			display.setItem(22, GuiItems.button(Items.BARRIER, "Listing not found"));
		} else {
			shownPrice = listing.price();
			shownCount = listing.purchaseCount();
			display.setItem(13, listingIcon(listing));
			display.setItem(20, GuiItems.button(Items.PLAYER_HEAD, "Seller",
				WalletApi.playerName(owner.getServer(), listing.seller())));
			display.setItem(22, GuiItems.button(Items.GOLD_INGOT, "Price: $" + listing.price() + " for x" + listing.purchaseCount(),
				"Your balance: $" + WalletApi.getBalance(owner.getStringUUID())));
			display.setItem(24, GuiItems.button(Items.CLOCK, "Status: " + status(listing),
				listing.isInfinite() ? "Unlimited stock" : "Stock remaining: x" + listing.count(),
				"Expires in " + remaining(listing.expiresAt())));
			display.setItem(31, GuiItems.button(Items.PAPER, "Listing #" + listing.id()));
			if (usable(listing)) {
				boolean own = listing.seller().equals(owner.getStringUUID());
				String action = !own ? "Buy x" + listing.purchaseCount() + " for $" + listing.price()
					: listing.isPlayerStock() && listing.count() > 0 ? "Cancel listing and return x" + listing.count()
					: "Cancel listing";
				display.setItem(49, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, action,
					"Click to complete this action."));
				if (own && listing.isPlayerStock()) {
					display.setItem(51, GuiItems.button(Items.HOPPER, "Restock from inventory",
						"Adds matching items you carry, in bundles of x" + listing.unitCount() + ".",
						"Restocking refreshes the expiry time."));
				}
			}
		}
		display.setItem(45, GuiItems.button(Items.ARROW, "Back"));
	}

	private ItemStack listingIcon(AuctionStore.Listing listing) {
		try {
			if (listing.payload().length > WalletAuction.config().maxItemBytes) throw new IOException("Listing payload too large");
			if (listing.payload().length > MAX_ICON_PAYLOAD) {
				ItemStack placeholder = GuiItems.button(Items.CHEST, "Large listing #" + listing.id(),
					"Price: $" + listing.price(), "Item: " + listing.itemId(), "Click to inspect");
				placeholder.setCount(Math.min(listing.purchaseCount(), 64));
				return placeholder;
			}
			ItemStack item = listingIcons.get(listing.id());
			if (item == null) {
				item = ItemCodec.decode(owner.getServer(), listing.format(), listing.payload());
				if (listingIcons.size() >= 56) listingIcons.clear();
				listingIcons.put(listing.id(), item);
			}
			ItemStack icon = item.copy();
			icon.setCount(listing.purchaseCount());
			if (!listing.isStock()) return GuiItems.withLore(icon,
				"Price: $" + listing.price(),
				"Seller: " + WalletApi.playerName(owner.getServer(), listing.seller()),
				"Expires in: " + remaining(listing.expiresAt()),
				"Status: " + status(listing),
				"Click to inspect");
			return GuiItems.withLore(icon,
				"Price: $" + listing.price() + " per x" + listing.purchaseCount(),
				listing.isInfinite() ? "Stock: Unlimited" : "Stock: x" + listing.count() + " remaining",
				"Seller: " + WalletApi.playerName(owner.getServer(), listing.seller()),
				"Expires in: " + remaining(listing.expiresAt()),
				"Status: " + status(listing),
				"Click to inspect");
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Cannot render listing #{}: {}", listing.id(), error.toString());
			return GuiItems.button(Items.BARRIER, "Listing #" + listing.id() + " unavailable");
		}
	}

	private String remaining(long expiresAt) {
		if (expiresAt == Long.MAX_VALUE) return "Never";
		long seconds = Math.max(0, (expiresAt - System.currentTimeMillis()) / 1000L);
		if (seconds >= 3600) return (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "m";
		if (seconds >= 60) return (seconds / 60) + "m " + (seconds % 60) + "s";
		return seconds + "s";
	}

	private void databaseError(SQLException error) {
		if (error instanceof AuctionStore.Rejected) tell(owner, error.getMessage());
		else {
			WalletAuction.LOGGER.error("[WalletAuction] Menu action failed", error);
			tell(owner, "Auction database error. No change was confirmed; contact an administrator if an item moved.");
		}
	}

	private static void tell(ServerPlayer player, String message) {
		player.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GOLD));
	}
}
