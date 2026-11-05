package net.vulpinegames.walletauction.command;

import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.wallet.api.WalletSubcommand;
import net.vulpinegames.walletauction.AuctionActions;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.gui.AuctionMenu;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * {@code /wallet ah ...}, registered with Wallet's subcommand registry. Same
 * syntax and messages as the modern Brigadier tree:
 * <pre>
 * /wallet ah
 * /wallet ah sell &lt;price&gt; [amount]
 * /wallet ah admin sell &lt;price&gt; &lt;amount&gt; [partial]   (op 2)
 * /wallet ah admin cancel|inspect &lt;id&gt;
 * /wallet ah admin review | reload
 * /wallet ah admin resolve &lt;id&gt; activate|return|close
 * /wallet ah admin claim &lt;id&gt; ready|delivered
 * </pre>
 */
public final class AuctionCommands implements WalletSubcommand {
	private static final List<String> ADMIN_SUBS = Arrays.asList("sell", "cancel", "review", "inspect", "resolve", "claim", "reload");

	@Override
	public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
		if (args.length == 0) { open(server, sender); return; }
		String sub = args[0].toLowerCase(Locale.ROOT);
		if (sub.equals("sell")) {
			if (args.length < 2 || args.length > 3) { usage(sender); return; }
			int price = CommandBase.parseInt(args[1], 1);
			int amount = args.length == 3 ? CommandBase.parseInt(args[2], 1) : -1;
			sell(sender, price, amount);
			return;
		}
		if (sub.equals("admin") && isAdmin(sender)) {
			admin(server, sender, Arrays.copyOfRange(args, 1, args.length));
			return;
		}
		usage(sender);
	}

	@Override
	public List<String> tabComplete(MinecraftServer server, ICommandSender sender, String[] args) {
		boolean admin = isAdmin(sender);
		if (args.length == 1) {
			return CommandBase.getListOfStringsMatchingLastWord(args, admin ? Arrays.asList("sell", "admin") : Collections.singletonList("sell"));
		}
		if (!admin || !args[0].equalsIgnoreCase("admin")) return Collections.emptyList();
		if (args.length == 2) return CommandBase.getListOfStringsMatchingLastWord(args, ADMIN_SUBS);
		if (args.length == 4 && args[1].equalsIgnoreCase("resolve")) {
			return CommandBase.getListOfStringsMatchingLastWord(args, "activate", "return", "close");
		}
		if (args.length == 4 && args[1].equalsIgnoreCase("claim")) {
			return CommandBase.getListOfStringsMatchingLastWord(args, "ready", "delivered");
		}
		return Collections.emptyList();
	}

	private void admin(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
		if (args.length == 0) { usage(sender); return; }
		String sub = args[0].toLowerCase(Locale.ROOT);
		switch (sub) {
			case "sell":
				if (args.length < 3 || args.length > 4) { usage(sender); return; }
				adminSell(sender, CommandBase.parseInt(args[1], 1), CommandBase.parseInt(args[2], 0),
					args.length == 4 ? CommandBase.parseInt(args[3], 1) : 0);
				return;
			case "cancel":
				if (args.length != 2) { usage(sender); return; }
				cancelAdmin(sender, id(args[1]));
				return;
			case "review":
				review(sender);
				return;
			case "inspect":
				if (args.length != 2) { usage(sender); return; }
				inspect(sender, id(args[1]));
				return;
			case "resolve":
				if (args.length != 3 || !Arrays.asList("activate", "return", "close").contains(args[2].toLowerCase(Locale.ROOT))) {
					usage(sender);
					return;
				}
				resolveListing(sender, id(args[1]), args[2].toLowerCase(Locale.ROOT));
				return;
			case "claim":
				if (args.length != 3 || !Arrays.asList("ready", "delivered").contains(args[2].toLowerCase(Locale.ROOT))) {
					usage(sender);
					return;
				}
				resolveClaim(sender, id(args[1]), args[2].toLowerCase(Locale.ROOT));
				return;
			case "reload":
				reload(sender);
				return;
			default:
				usage(sender);
		}
	}

	private static long id(String raw) throws CommandException {
		return CommandBase.parseLong(raw, 1L, Long.MAX_VALUE);
	}

	private static boolean isAdmin(ICommandSender sender) {
		return sender.canUseCommand(2, "wallet");
	}

	private static EntityPlayerMP playerOrNull(ICommandSender sender) {
		Entity entity = sender.getCommandSenderEntity();
		return entity instanceof EntityPlayerMP ? (EntityPlayerMP) entity : null;
	}

	private static boolean ready(ICommandSender sender) {
		if (WalletAuction.ensureReady()) return true;
		fail(sender, "Auction house is unavailable. Check Wallet and the server log.");
		return false;
	}

	private static EntityPlayerMP player(ICommandSender sender) {
		EntityPlayerMP player = playerOrNull(sender);
		if (player == null) fail(sender, "Players only.");
		return player;
	}

	private static void say(ICommandSender sender, String message) {
		TextComponentString text = new TextComponentString(message);
		text.getStyle().setColor(TextFormatting.GOLD);
		sender.sendMessage(text);
	}

	private static void fail(ICommandSender sender, String message) {
		TextComponentString text = new TextComponentString(message);
		text.getStyle().setColor(TextFormatting.RED);
		sender.sendMessage(text);
	}

	private static void dbError(ICommandSender sender, SQLException error) {
		if (error instanceof AuctionStore.Rejected) fail(sender, error.getMessage());
		else {
			WalletAuction.LOGGER.error("[WalletAuction] Command failed", error);
			fail(sender, "Auction database error. No change was confirmed; contact an administrator if an item moved.");
		}
	}

	private static void usage(ICommandSender sender) {
		say(sender, "/wallet ah - open the auction house");
		say(sender, "/wallet ah sell <price> [amount] - list the held item");
		if (isAdmin(sender)) {
			say(sender, "/wallet ah admin sell <price> <amount> [partial] - server listing (amount 0 = unlimited)");
			say(sender, "/wallet ah admin cancel|inspect <id>, review, reload");
			say(sender, "/wallet ah admin resolve <id> activate|return|close");
			say(sender, "/wallet ah admin claim <id> ready|delivered");
		}
	}

	private static void open(MinecraftServer server, ICommandSender sender) {
		if (!ready(sender)) return;
		EntityPlayerMP player = playerOrNull(sender);
		if (player != null) {
			AuctionMenu.open(player);
			return;
		}
		try {
			List<AuctionStore.Listing> rows = WalletAuction.store().browse(1, 8);
			say(sender, "Auction listings:");
			if (rows.isEmpty()) say(sender, "No active listings.");
			for (AuctionStore.Listing row : rows) say(sender, "#" + row.id() + " " + row.itemId() + " x" + row.purchaseCount()
				+ " - $" + row.price() + " by " + WalletApi.playerName(server, row.seller())
				+ (row.isInfinite() ? " (unlimited)" : row.isAdminStock() ? " (" + row.count() + " left)" : ""));
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void sell(ICommandSender sender, int price, int amount) {
		EntityPlayerMP player = player(sender);
		if (player == null) return;
		try {
			long id = AuctionActions.sell(player, price, amount);
			say(sender, "Listed held item as auction #" + id + " for $" + price + ".");
		} catch (AuctionActions.ActionFailure error) { fail(sender, error.getMessage()); }
		catch (SQLException error) { dbError(sender, error); }
	}

	private static void adminSell(ICommandSender sender, int price, int amount, int partial) {
		EntityPlayerMP player = player(sender);
		if (player == null) return;
		try {
			int purchaseCount = partial > 0 ? partial : amount == 0 ? player.inventory.getCurrentItem().getCount() : amount;
			long id = AuctionActions.adminSell(player, price, amount, partial);
			say(sender, "Created server auction #" + id + ": $" + price + " for x" + purchaseCount
				+ (amount == 0 ? ", unlimited stock and no expiry." : ", " + amount + " total stock."));
		} catch (AuctionActions.ActionFailure error) { fail(sender, error.getMessage()); }
		catch (SQLException error) { dbError(sender, error); }
	}

	private static void cancelAdmin(ICommandSender sender, long id) {
		if (!ready(sender)) return;
		try {
			WalletAuction.store().cancelAdmin(id, sender.getName());
			say(sender, "Cancelled server auction #" + id + ".");
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void inspect(ICommandSender sender, long id) {
		if (!ready(sender)) return;
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(id);
			if (listing == null) { fail(sender, "Listing not found."); return; }
			say(sender, "#" + id + " " + listing.status() + " " + listing.itemId() + " $" + listing.price()
				+ " per x" + listing.purchaseCount());
			say(sender, "Seller " + listing.seller() + ", buyer " + listing.buyer() + ", stock "
				+ (listing.isInfinite() ? "unlimited" : String.valueOf(listing.count())) + ", sold " + listing.soldUnits()
				+ ", expires " + (listing.expiresAt() == Long.MAX_VALUE ? "never" : String.valueOf(listing.expiresAt()))
				+ (listing.parentId() == 0 ? "" : ", parent #" + listing.parentId()));
			say(sender, "Format " + listing.format() + ", payload " + listing.payload().length + " bytes.");
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void review(ICommandSender sender) {
		if (!ready(sender)) return;
		try {
			List<AuctionStore.Listing> listings = WalletAuction.store().reviewListings(20);
			List<AuctionStore.Claim> claims = WalletAuction.store().reviewClaims(20);
			say(sender, "Listings needing review: " + listings.size() + (listings.size() == 20 ? "+" : ""));
			for (AuctionStore.Listing listing : listings) say(sender, "Listing #" + listing.id() + " " + listing.itemId()
				+ " x" + listing.count() + " seller " + listing.seller());
			say(sender, "Deliveries needing review: " + claims.size() + (claims.size() == 20 ? "+" : ""));
			for (AuctionStore.Claim claim : claims) say(sender, "Delivery #" + claim.id() + " listing #" + claim.listingId()
				+ " owner " + claim.owner());
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void resolveListing(ICommandSender sender, long id, String action) {
		if (!ready(sender)) return;
		try {
			WalletAuction.store().resolveListing(id, action, sender.getName());
			say(sender, "Resolved listing #" + id + " as " + action + ".");
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void resolveClaim(ICommandSender sender, long id, String action) {
		if (!ready(sender)) return;
		try {
			WalletAuction.store().resolveClaim(id, action, sender.getName());
			say(sender, "Resolved delivery #" + id + " as " + action + ".");
		} catch (SQLException error) { dbError(sender, error); }
	}

	private static void reload(ICommandSender sender) {
		if (!WalletAuction.reloadConfig()) { fail(sender, "Auction config could not be loaded."); return; }
		say(sender, "Auction config reloaded.");
	}
}
