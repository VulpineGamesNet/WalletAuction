package net.vulpinegames.walletauction.gui;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketOpenWindow;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.AuctionActions;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

import java.io.IOException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side six-row chest menu. The client is told to open a vanilla
 * "minecraft:container" window with 54 slots (exactly what a large chest
 * sends), so no client mod is needed. Every click is refused server-side and
 * the full window is resent, so the client's optimistic pickup is undone;
 * left-clicks on the top 54 slots are interpreted as button presses. Layout
 * and behaviour match the modern AuctionMenu slot for slot.
 */
public final class AuctionMenu extends Container {
	private enum View { BROWSE, MINE, LISTING }
	private static final int TOP_SLOTS = 54;
	private static final int MAX_ICON_PAYLOAD = 16_384;
	private static final String TITLE = "Wallet Auction House";
	private final InventoryBasic display = new InventoryBasic(TITLE, true, TOP_SLOTS);
	private final EntityPlayerMP owner;
	private final Map<Integer, Long> targets = new HashMap<>();
	private final Map<Long, ItemStack> listingIcons = new HashMap<>();
	private View view = View.BROWSE;
	private View returnView = View.BROWSE;
	private AuctionStore.Sort sort = AuctionStore.Sort.NEWEST;
	private int page = 1;
	private long selectedId;
	private boolean hasNext;

	public static void open(EntityPlayerMP player) {
		if (!WalletAuction.ensureReady()) {
			AuctionActions.send(player, "Auction house is unavailable.");
			return;
		}
		// Mirrors EntityPlayerMP#displayGUIChest for a 54-slot inventory.
		if (player.openContainer != player.inventoryContainer) player.closeScreen();
		player.getNextWindowId();
		AuctionMenu menu = new AuctionMenu(player);
		player.connection.sendPacket(new SPacketOpenWindow(player.currentWindowId, "minecraft:container",
			new TextComponentString(TITLE), TOP_SLOTS));
		player.openContainer = menu;
		menu.windowId = player.currentWindowId;
		menu.addListener(player);
		MinecraftForge.EVENT_BUS.post(new PlayerContainerEvent.Open(player, menu));
	}

	private AuctionMenu(EntityPlayerMP player) {
		owner = player;
		for (int row = 0; row < 6; row++) {
			for (int col = 0; col < 9; col++) {
				int slot = col + row * 9;
				addSlotToContainer(new Slot(display, slot, 8 + col * 18, 18 + row * 18) {
					@Override public boolean isItemValid(ItemStack stack) { return false; }
					@Override public boolean canTakeStack(EntityPlayer player) { return false; }
				});
			}
		}
		for (int row = 0; row < 3; row++) {
			for (int col = 0; col < 9; col++) {
				addSlotToContainer(new Slot(player.inventory, col + row * 9 + 9, 8 + col * 18, 139 + row * 18));
			}
		}
		for (int col = 0; col < 9; col++) addSlotToContainer(new Slot(player.inventory, col, 8 + col * 18, 197));
		render();
	}

	@Override
	public boolean canInteractWith(EntityPlayer player) {
		return player == owner && owner.isEntityAlive();
	}

	@Override
	public ItemStack transferStackInSlot(EntityPlayer player, int slot) {
		return ItemStack.EMPTY;
	}

	@Override
	public boolean canDragIntoSlot(Slot slot) {
		return false;
	}

	@Override
	public boolean canMergeSlot(ItemStack stack, Slot slot) {
		return false;
	}

	@Override
	public ItemStack slotClick(int slot, int button, ClickType type, EntityPlayer player) {
		if (player == owner && slot >= 0 && slot < TOP_SLOTS && type == ClickType.PICKUP && button == 0) {
			if (!owner.inventory.getItemStack().isEmpty()) {
				AuctionActions.send(owner, "Put down the item on your cursor before using the auction menu.");
			} else if (view == View.LISTING) {
				handleListing(slot);
			} else {
				handleGrid(slot);
			}
		}
		// Nothing ever moves in this menu: undo whatever the client predicted.
		if (player instanceof EntityPlayerMP && player.openContainer == this) {
			((EntityPlayerMP) player).sendContainerToPlayer(this);
		}
		return ItemStack.EMPTY;
	}

	@Override
	public void onContainerClosed(EntityPlayer player) {
		listingIcons.clear();
		super.onContainerClosed(player);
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
			case 37:
				if (view == View.BROWSE) {
					sort = AuctionStore.Sort.values()[(sort.ordinal() + 1) % AuctionStore.Sort.values().length];
					page = 1;
					render();
				}
				break;
			case 45:
				if (page > 1) { page--; render(); }
				break;
			case 47:
				view = view == View.BROWSE ? View.MINE : View.BROWSE;
				page = 1;
				render();
				break;
			case 53:
				if (hasNext) { page++; render(); }
				break;
			default:
				break;
		}
	}

	private void handleListing(int slot) {
		if (slot == 45) { view = returnView; render(); return; }
		if (slot != 49) return;
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
			if (listing == null || !listing.status().equals("ACTIVE") || listing.expiresAt() <= System.currentTimeMillis()) {
				AuctionActions.send(owner, "This listing is no longer available.");
				view = returnView;
				render();
				return;
			}
			if (listing.seller().equals(owner.getUniqueID().toString())) {
				AuctionActions.cancel(owner, selectedId);
				AuctionActions.send(owner, "Cancelled listing #" + selectedId + ".");
			} else {
				AuctionStore.Purchase bought = AuctionActions.buy(owner, selectedId);
				AuctionActions.send(owner, "Bought x" + bought.count() + " from listing #" + selectedId
					+ " for $" + bought.listing().price() + ".");
			}
			listingIcons.remove(selectedId);
			view = returnView;
			render();
		} catch (AuctionActions.ActionFailure error) {
			AuctionActions.send(owner, error.getMessage());
			render();
		} catch (SQLException error) {
			databaseError(error);
			render();
		}
	}

	private void render() {
		targets.clear();
		hasNext = false;
		ItemStack filler = GuiItems.button(GuiItems.grayPane(), " ");
		for (int slot = 0; slot < TOP_SLOTS; slot++) display.setInventorySlotContents(slot, filler.copy());
		if (view != View.LISTING) {
			for (int index = 0; index < 28; index++) display.setInventorySlotContents(gridSlot(index), ItemStack.EMPTY);
		}
		try {
			switch (view) {
				case BROWSE: renderBrowse(); break;
				case MINE: renderMine(); break;
				case LISTING: renderListing(); break;
				default: break;
			}
		} catch (SQLException error) {
			databaseError(error);
			display.setInventorySlotContents(22, GuiItems.button(GuiItems.barrier(), "Auction data unavailable"));
		}
		detectAndSendChanges();
	}

	private void renderBrowse() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().browsePage(sort, page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("Auction listings");
	}

	private void renderMine() throws SQLException {
		AuctionStore.Page<AuctionStore.Listing> result = WalletAuction.store().minePage(owner.getUniqueID().toString(), page, WalletAuction.config().guiPageSize);
		hasNext = result.hasNext();
		renderListings(result.rows());
		renderGridControls("My listings");
	}

	private void renderListings(List<AuctionStore.Listing> listings) {
		int index = 0;
		for (AuctionStore.Listing listing : listings) {
			int slot = gridSlot(index++);
			ItemStack icon = listingIcon(listing);
			display.setInventorySlotContents(slot, icon);
			if (!GuiItems.isBarrier(icon)) targets.put(slot, listing.id());
		}
		if (listings.isEmpty()) display.setInventorySlotContents(22, GuiItems.button(GuiItems.chest(), "No listings on this page"));
	}

	private int gridSlot(int index) {
		return (index / 7) * 9 + (index % 7) + 1;
	}

	private void renderGridControls(String label) {
		if (view == View.BROWSE) {
			display.setInventorySlotContents(37, GuiItems.button(GuiItems.hopper(), "Sort: " + sort.name().replace('_', ' '), "Click to change sort order."));
		}
		display.setInventorySlotContents(40, GuiItems.button(GuiItems.paper(), label + " · page " + page,
			"Hold an item and use /wallet ah sell <price> [amount] to list it."));
		if (page > 1) display.setInventorySlotContents(45, GuiItems.button(GuiItems.arrow(), "Previous page"));
		display.setInventorySlotContents(47, view == View.BROWSE
			? GuiItems.button(GuiItems.enderChest(), "My listings")
			: GuiItems.button(GuiItems.chest(), "All listings"));
		display.setInventorySlotContents(49, GuiItems.button(GuiItems.emerald(), "Balance: $" + WalletApi.getBalance(owner.getUniqueID().toString())));
		if (hasNext) display.setInventorySlotContents(53, GuiItems.button(GuiItems.arrow(), "Next page"));
	}

	private void renderListing() throws SQLException {
		AuctionStore.Listing listing = WalletAuction.store().listing(selectedId);
		if (listing == null) {
			display.setInventorySlotContents(22, GuiItems.button(GuiItems.barrier(), "Listing not found"));
		} else {
			display.setInventorySlotContents(13, listingIcon(listing));
			display.setInventorySlotContents(20, GuiItems.button(GuiItems.playerHead(), "Seller",
				WalletApi.playerName(owner.getServer(), listing.seller())));
			display.setInventorySlotContents(22, GuiItems.button(GuiItems.goldIngot(), "Price: $" + listing.price() + " for x" + listing.purchaseCount(),
				"Your balance: $" + WalletApi.getBalance(owner.getUniqueID().toString())));
			display.setInventorySlotContents(24, GuiItems.button(GuiItems.clock(), "Status: " + listing.status(),
				listing.isInfinite() ? "Unlimited stock" : "Stock remaining: x" + listing.count(),
				"Expires in " + remaining(listing.expiresAt())));
			display.setInventorySlotContents(31, GuiItems.button(GuiItems.paper(), "Listing #" + listing.id()));
			if (listing.status().equals("ACTIVE") && listing.expiresAt() > System.currentTimeMillis()) {
				String action = listing.seller().equals(owner.getUniqueID().toString()) ? "Cancel listing"
					: "Buy x" + listing.purchaseCount() + " for $" + listing.price();
				display.setInventorySlotContents(49, GuiItems.button(GuiItems.limePane(), action,
					"Click to complete this action."));
			}
		}
		display.setInventorySlotContents(45, GuiItems.button(GuiItems.arrow(), "Back"));
	}

	private ItemStack listingIcon(AuctionStore.Listing listing) {
		try {
			if (listing.payload().length > WalletAuction.config().maxItemBytes) throw new IOException("Listing payload too large");
			if (listing.payload().length > MAX_ICON_PAYLOAD) {
				ItemStack placeholder = GuiItems.button(GuiItems.chest(), "Large listing #" + listing.id(),
					"Price: $" + listing.price(), "Item: " + listing.itemId(), "Click to inspect");
				placeholder.setCount(Math.min(listing.purchaseCount(), 64));
				return placeholder;
			}
			ItemStack item = listingIcons.get(listing.id());
			if (item == null) {
				item = ItemCodec.decode(listing.format(), listing.payload());
				if (listingIcons.size() >= 56) listingIcons.clear();
				listingIcons.put(listing.id(), item);
			}
			ItemStack icon = item.copy();
			icon.setCount(listing.purchaseCount());
			if (!listing.isAdminStock()) return GuiItems.withLore(icon,
				"Price: $" + listing.price(),
				"Seller: " + WalletApi.playerName(owner.getServer(), listing.seller()),
				"Expires in: " + remaining(listing.expiresAt()),
				"Status: " + listing.status(),
				"Click to inspect");
			return GuiItems.withLore(icon,
				"Price: $" + listing.price() + " per x" + listing.purchaseCount(),
				listing.isInfinite() ? "Stock: Unlimited" : "Stock: x" + listing.count() + " remaining",
				"Seller: " + WalletApi.playerName(owner.getServer(), listing.seller()),
				"Expires in: " + remaining(listing.expiresAt()),
				"Status: " + listing.status(),
				"Click to inspect");
		} catch (IOException | RuntimeException error) {
			WalletAuction.LOGGER.warn("[WalletAuction] Cannot render listing #{}: {}", listing.id(), error.toString());
			return GuiItems.button(GuiItems.barrier(), "Listing #" + listing.id() + " unavailable");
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
		if (error instanceof AuctionStore.Rejected) AuctionActions.send(owner, error.getMessage());
		else {
			WalletAuction.LOGGER.error("[WalletAuction] Menu action failed", error);
			AuctionActions.send(owner, "Auction database error. No change was confirmed; contact an administrator if an item moved.");
		}
	}
}
