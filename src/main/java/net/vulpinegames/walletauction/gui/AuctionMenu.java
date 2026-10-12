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
	private enum View { BROWSE, MINE, CLAIMS, LISTING, CLAIM, SELL_PRICE, SELL_CONFIRM }
	private static final int TOP_SLOTS = 54;
	private static final int MAX_SEARCH = 64;
	private static final int MAX_ICON_PAYLOAD = 16_384;
	private final SimpleContainer display = new SimpleContainer(TOP_SLOTS);
	private final ServerPlayer owner;
	private final Map<Integer, Long> targets = new HashMap<>();
	private final Map<Long, ItemStack> listingIcons = new HashMap<>();
	private final Map<Long, ItemStack> claimIcons = new HashMap<>();
	private View view = View.BROWSE;
	private View returnView = View.BROWSE;
	private AuctionStore.Sort sort = AuctionStore.Sort.NEWEST;
	private String search;
	private String priceDigits = "";
	private String previewToken;
	private int page = 1;
	private int sellCount;
	private long selectedId;
	private boolean hasNext;

	public static void open(ServerPlayer player, String search) {
		if (!WalletAuction.ensureReady()) {
			tell(player, "Auction house is unavailable.");
			return;
		}
		String term = search.strip();
		if (term.length() > MAX_SEARCH) term = term.substring(0, MAX_SEARCH);
		String finalTerm = term;
		player.openMenu(new SimpleMenuProvider(
			(id, inventory, ignored) -> new AuctionMenu(id, inventory, player, finalTerm),
			Component.literal("Wallet Auction House")));
	}

	private AuctionMenu(int id, Inventory inventory, ServerPlayer player, String search) {
		super(MenuType.GENERIC_9x6, id);
		owner = player;
		this.search = search;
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
		handle(slot);
	}

	@Override
	public void removed(Player player) {
		if (previewToken != null) AuctionActions.discardPreview(owner.getUUID(), previewToken);
		listingIcons.clear();
		claimIcons.clear();
		super.removed(player);
	}

	public void refresh() {
		render();
	}

	private void handle(int slot) {
		switch (view) {
			case BROWSE, MINE, CLAIMS -> handleGrid(slot);
			case LISTING -> handleListing(slot);
			case CLAIM -> handleClaim(slot);
			case SELL_PRICE -> handleSellPrice(slot);
			case SELL_CONFIRM -> handleSellConfirm(slot);
		}
	}

	private void handleGrid(int slot) {
		Long target = targets.get(slot);
		if (target != null) {
			selectedId = target;
			returnView = view;
			view = view == View.CLAIMS ? View.CLAIM : View.LISTING;
			render();
			return;
		}
		switch (slot) {
			case 36 -> render();
			case 37, 51 -> {
				sort = AuctionStore.Sort.values()[(sort.ordinal() + 1) % AuctionStore.Sort.values().length];
				view = View.BROWSE;
				page = 1;
				render();
			}
			case 38, 52 -> {
				tell(owner, "Search items with /wallet ah search <item name or ID>.");
				tell(owner, "Run /wallet ah to clear the search.");
			}
			case 44 -> tell(owner, "Click an item to inspect it. Sell uses the selected hotbar stack.");
			case 45 -> {
				if (page > 1) { page--; render(); }
			}
			case 46 -> show(View.BROWSE);
			case 47 -> show(View.MINE);
			case 48 -> startSell();
			case 49 -> tell(owner, "Wallet balance: $" + WalletApi.getBalance(owner.getStringUUID()));
			case 50 -> show(View.CLAIMS);
			case 53 -> {
				if (hasNext) { page++; render(); }
			}
			default -> {}
		}
	}

	private void handleListing(int slot) {
		if (slot == 45) { view = returnView; render(); return; }
		if (slot != 49) return;
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
			if (listing == null || !listing.status().equals("ACTIVE") || listing.expiresAt() <= System.currentTimeMillis()) {
				tell(owner, "This listing is no longer available.");
				view = returnView;
				render();
				return;
			}
			if (listing.seller().equals(owner.getStringUUID())) {
				AuctionActions.cancel(owner, selectedId);
				listingIcons.remove(selectedId);
				tell(owner, "Cancelled listing #" + selectedId + ". Collect it from Claims.");
				view = View.CLAIMS;
			} else {
				AuctionStore.Listing bought = AuctionActions.buy(owner, selectedId);
				listingIcons.remove(selectedId);
				tell(owner, "Bought listing #" + selectedId + " for $" + bought.price() + ". Collect it from Claims.");
				view = View.CLAIMS;
			}
			page = 1;
			render();
		} catch (AuctionActions.ActionFailure error) {
			tell(owner, error.getMessage());
			render();
		} catch (SQLException error) {
			databaseError(error);
			render();
		}
	}

	private void handleClaim(int slot) {
		if (slot == 45) { view = View.CLAIMS; render(); return; }
		if (slot != 49) return;
		try {
			AuctionActions.claim(owner, selectedId);
			claimIcons.remove(selectedId);
			tell(owner, "Collected claim #" + selectedId + ".");
			view = View.CLAIMS;
			render();
		} catch (AuctionActions.ActionFailure error) {
			tell(owner, error.getMessage());
			render();
		} catch (SQLException error) {
			databaseError(error);
			render();
		}
	}

	private void handleSellPrice(int slot) {
		if (slot >= 27 && slot <= 35) { addDigit(slot - 26); return; }
		switch (slot) {
			case 18 -> { if (sellCount > 1) { sellCount--; render(); } }
			case 26 -> {
				ItemStack held = owner.getInventory().getSelected();
				if (!held.isEmpty() && sellCount < held.getCount()) { sellCount++; render(); }
			}
			case 37 -> {
				if (!priceDigits.isEmpty()) priceDigits = priceDigits.substring(0, priceDigits.length() - 1);
				render();
			}
			case 40 -> addDigit(0);
			case 43 -> { priceDigits = ""; render(); }
			case 45, 53 -> show(View.BROWSE);
			case 49 -> {
				try {
					int price = priceDigits.isEmpty() ? 0 : Integer.parseInt(priceDigits);
					AuctionActions.PreviewResult preview = AuctionActions.preview(owner, price, sellCount);
					previewToken = preview.token();
					view = View.SELL_CONFIRM;
					render();
				} catch (NumberFormatException error) {
					tell(owner, "Price is too large.");
				} catch (AuctionActions.ActionFailure error) {
					tell(owner, error.getMessage());
					render();
				}
			}
			default -> {}
		}
	}

	private void handleSellConfirm(int slot) {
		if (slot == 45) {
			AuctionActions.discardPreview(owner.getUUID(), previewToken);
			previewToken = null;
			view = View.SELL_PRICE;
			render();
			return;
		}
		if (slot == 53) {
			AuctionActions.discardPreview(owner.getUUID(), previewToken);
			previewToken = null;
			show(View.BROWSE);
			return;
		}
		if (slot != 49 || previewToken == null) return;
		String token = previewToken;
		previewToken = null;
		try {
			long id = AuctionActions.confirm(owner, token);
			tell(owner, "Listed as #" + id + ".");
			view = View.MINE;
			page = 1;
			render();
		} catch (AuctionActions.ActionFailure error) {
			tell(owner, error.getMessage());
			show(View.BROWSE);
		} catch (SQLException error) {
			databaseError(error);
			show(View.BROWSE);
		}
	}

	private void addDigit(int digit) {
		if (priceDigits.length() >= 10) return;
		String next = priceDigits + digit;
		try {
			if (Long.parseLong(next) > WalletAuction.config().maxPrice) {
				tell(owner, "Maximum price: $" + WalletAuction.config().maxPrice + ".");
				return;
			}
			priceDigits = next;
			render();
		} catch (NumberFormatException error) {
			tell(owner, "Price is too large.");
		}
	}

	private void show(View next) {
		view = next;
		page = 1;
		render();
	}

	private void startSell() {
		ItemStack held = owner.getInventory().getSelected();
		if (held.isEmpty()) {
			tell(owner, "Hold the item you want to sell, then open the auction again.");
			return;
		}
		sellCount = held.getCount();
		priceDigits = "";
		view = View.SELL_PRICE;
		render();
	}

	private void render() {
		targets.clear();
		hasNext = false;
		ItemStack filler = GuiItems.button(Items.GRAY_STAINED_GLASS_PANE, " ");
		for (int slot = 0; slot < TOP_SLOTS; slot++) display.setItem(slot, filler.copy());
		if (view == View.BROWSE || view == View.MINE || view == View.CLAIMS) {
			for (int index = 0; index < 28; index++) display.setItem(gridSlot(index), ItemStack.EMPTY);
		}
		try {
			switch (view) {
				case BROWSE -> renderBrowse();
				case MINE -> renderMine();
				case CLAIMS -> renderClaims();
				case LISTING -> renderListing();
				case CLAIM -> renderClaim();
				case SELL_PRICE -> renderSellPrice();
				case SELL_CONFIRM -> renderSellConfirm();
			}
		} catch (SQLException error) {
			databaseError(error);
			display.setItem(22, GuiItems.button(Items.BARRIER, "Auction data unavailable", "Try Refresh in a moment."));
		}
		broadcastChanges();
	}

	private void renderBrowse() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().browsePage(search, sort, page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("Browse" + (search.isEmpty() ? "" : " · " + search));
	}

	private void renderMine() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().minePage(owner.getStringUUID(), page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("My listings");
	}

	private void renderClaims() throws SQLException {
		AuctionStore.Page<AuctionStore.Claim> result = WalletAuction.store().claimsPage(owner.getStringUUID(), page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		int index = 0;
		for (AuctionStore.Claim claim : result.rows()) {
			int slot = gridSlot(index++);
			ItemStack icon = claimIcon(claim);
			display.setItem(slot, icon);
			if (claim.status().equals("READY") && !icon.is(Items.BARRIER)) targets.put(slot, claim.id());
		}
		if (result.rows().isEmpty()) display.setItem(22, GuiItems.button(Items.CHEST, "No claims", "Bought or returned items appear here."));
		renderGridControls("Claims");
	}

	private void renderListings(List<AuctionStore.Listing> listings) {
		int index = 0;
		for (AuctionStore.Listing listing : listings) {
			int slot = gridSlot(index++);
			ItemStack icon = listingIcon(listing);
			display.setItem(slot, icon);
			if (!icon.is(Items.BARRIER)) targets.put(slot, listing.id());
		}
		if (listings.isEmpty()) display.setItem(22, GuiItems.button(Items.CHEST, "No listings", "Try another search or page."));
	}

	private int gridSlot(int index) {
		return (index / 7) * 9 + (index % 7) + 1;
	}

	private void renderGridControls(String label) {
		display.setItem(36, GuiItems.button(Items.CLOCK, "Refresh", "Reload this page."));
		display.setItem(37, GuiItems.button(Items.HOPPER, "Sort: " + sort.name().replace('_', ' '), "Click to change sort order."));
		display.setItem(38, GuiItems.button(Items.COMPASS, "Search", "Use /wallet ah search <item>."));
		display.setItem(40, GuiItems.button(Items.PAPER, label + " · page " + page, "Showing up to " + WalletAuction.config().guiPageSize + " items."));
		display.setItem(44, GuiItems.button(Items.BOOK, "Help", "Click a listing to inspect it."));
		display.setItem(45, GuiItems.button(Items.ARROW, "Previous page", page > 1 ? "Click to go back." : "First page."));
		display.setItem(46, GuiItems.button(Items.CHEST, "Browse"));
		display.setItem(47, GuiItems.button(Items.ENDER_CHEST, "My listings"));
		display.setItem(48, GuiItems.button(Items.GOLD_INGOT, "Sell held item", "Select a hotbar item first."));
		display.setItem(49, GuiItems.button(Items.EMERALD, "Balance: $" + WalletApi.getBalance(owner.getStringUUID())));
		display.setItem(50, GuiItems.button(Items.BARREL, "Claims"));
		display.setItem(51, GuiItems.button(Items.HOPPER, "Sort: " + sort.name().replace('_', ' ')));
		display.setItem(52, GuiItems.button(Items.COMPASS, "Search", "Use /wallet ah search <item>."));
		display.setItem(53, GuiItems.button(Items.ARROW, "Next page", hasNext ? "Click to continue." : "Last page."));
	}

	private void renderListing() throws SQLException {
		AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
		if (listing == null) {
			display.setItem(22, GuiItems.button(Items.BARRIER, "Listing not found"));
		} else {
			display.setItem(13, listingIcon(listing));
			display.setItem(20, GuiItems.button(Items.PLAYER_HEAD, "Seller",
				WalletApi.playerName(owner.getServer(), listing.seller())));
			display.setItem(22, GuiItems.button(Items.GOLD_INGOT, "Price: $" + listing.price(),
				"Your balance: $" + WalletApi.getBalance(owner.getStringUUID())));
			display.setItem(24, GuiItems.button(Items.CLOCK, "Status: " + listing.status(),
				"Expires in " + remaining(listing.expiresAt())));
			display.setItem(31, GuiItems.button(Items.PAPER, "Listing #" + listing.id(), "Count: " + listing.count()));
			if (listing.status().equals("ACTIVE") && listing.expiresAt() > System.currentTimeMillis()) {
				String action = listing.seller().equals(owner.getStringUUID()) ? "Cancel listing" : "Buy for $" + listing.price();
				display.setItem(49, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, action,
					"Click to confirm this action."));
			}
		}
		display.setItem(45, GuiItems.button(Items.ARROW, "Back"));
	}

	private void renderClaim() throws SQLException {
		AuctionStore.Claim claim = WalletAuction.store().claim(selectedId);
		if (claim == null || !claim.owner().equals(owner.getStringUUID())) {
			display.setItem(22, GuiItems.button(Items.BARRIER, "Claim not found"));
		} else {
			display.setItem(13, claimIcon(claim));
			display.setItem(22, GuiItems.button(Items.PAPER, "Claim #" + claim.id(),
				"From listing #" + claim.listingId(), "Status: " + claim.status()));
			if (claim.status().equals("READY")) {
				display.setItem(49, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, "Collect item",
					"Requires one empty inventory slot."));
			}
		}
		display.setItem(45, GuiItems.button(Items.ARROW, "Back to claims"));
	}

	private void renderSellPrice() {
		ItemStack held = owner.getInventory().getSelected();
		if (held.isEmpty()) {
			display.setItem(13, GuiItems.button(Items.BARRIER, "No held item"));
		} else {
			display.setItem(13, GuiItems.withLore(held, "Selected item", "Available: " + held.getCount()));
		}
		display.setItem(18, GuiItems.button(Items.RED_STAINED_GLASS_PANE, "Count -1"));
		display.setItem(22, GuiItems.button(Items.PAPER, "Count: " + sellCount));
		display.setItem(26, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, "Count +1"));
		display.setItem(31, GuiItems.button(Items.GOLD_INGOT, "Price: $" + (priceDigits.isEmpty() ? "0" : priceDigits),
			"Enter a price with the buttons below."));
		for (int digit = 1; digit <= 9; digit++) {
			display.setItem(26 + digit, GuiItems.button(Items.PAPER, Integer.toString(digit)));
		}
		display.setItem(37, GuiItems.button(Items.ARROW, "Backspace"));
		display.setItem(40, GuiItems.button(Items.PAPER, "0"));
		display.setItem(43, GuiItems.button(Items.BARRIER, "Clear price"));
		display.setItem(45, GuiItems.button(Items.ARROW, "Back"));
		display.setItem(49, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, "Preview listing"));
		display.setItem(53, GuiItems.button(Items.RED_STAINED_GLASS_PANE, "Cancel"));
	}

	private void renderSellConfirm() {
		ItemStack held = owner.getInventory().getSelected();
		if (!held.isEmpty()) display.setItem(13, GuiItems.withLore(held, "Item will be removed only after confirmation."));
		display.setItem(22, GuiItems.button(Items.GOLD_INGOT, "Price: $" + priceDigits));
		display.setItem(31, GuiItems.button(Items.PAPER, "Count: " + sellCount));
		display.setItem(45, GuiItems.button(Items.ARROW, "Change price"));
		display.setItem(49, GuiItems.button(Items.LIME_STAINED_GLASS_PANE, "Confirm listing",
			"Keep the same held item selected."));
		display.setItem(53, GuiItems.button(Items.RED_STAINED_GLASS_PANE, "Cancel"));
	}

	private ItemStack listingIcon(AuctionStore.Listing listing) {
		try {
			if (listing.payload().length > WalletAuction.config().maxItemBytes) throw new IOException("Listing payload too large");
			if (listing.payload().length > MAX_ICON_PAYLOAD) {
				return GuiItems.button(Items.CHEST, "Large listing #" + listing.id(),
					"Price: $" + listing.price(), "Item: " + listing.itemId(), "Click to inspect");
			}
			ItemStack item = listingIcons.get(listing.id());
			if (item == null) {
				item = ItemCodec.decode(owner.getServer(), listing.format(), listing.payload());
				if (listingIcons.size() >= 56) listingIcons.clear();
				listingIcons.put(listing.id(), item);
			}
			String[] lore = {
				"Price: $" + listing.price(),
				"Seller: " + WalletApi.playerName(owner.getServer(), listing.seller()),
				"Count: " + listing.count(),
				"Expires in: " + remaining(listing.expiresAt()),
				"Status: " + listing.status(),
				"Click to inspect"
			};
			return GuiItems.withLore(item, lore);
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Cannot render listing #{}: {}", listing.id(), error.toString());
			return GuiItems.button(Items.BARRIER, "Listing #" + listing.id() + " unavailable");
		}
	}

	private ItemStack claimIcon(AuctionStore.Claim claim) {
		try {
			if (claim.payload().length > WalletAuction.config().maxItemBytes) throw new IOException("Claim payload too large");
			if (claim.payload().length > MAX_ICON_PAYLOAD) {
				return GuiItems.button(Items.CHEST, "Large claim #" + claim.id(),
					"Open to inspect or collect the stored item.");
			}
			ItemStack item = claimIcons.get(claim.id());
			if (item == null) {
				item = ItemCodec.decode(owner.getServer(), claim.format(), claim.payload());
				if (claimIcons.size() >= 56) claimIcons.clear();
				claimIcons.put(claim.id(), item);
			}
			return GuiItems.withLore(item, "Claim #" + claim.id(), "Reason: " + claim.reason(),
				"Status: " + claim.status(), "Click to inspect");
		} catch (IOException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Cannot render claim #{}: {}", claim.id(), error.toString());
			return GuiItems.button(Items.BARRIER, "Claim #" + claim.id() + " needs administrator review");
		}
	}

	private String remaining(long expiresAt) {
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
