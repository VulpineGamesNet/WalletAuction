package net.vulpinegames.walletauction.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.sql.SQLException;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.AuctionActions;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.gui.AuctionMenu;

public final class AuctionCommands {
	private AuctionCommands() {}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("wallet").then(tree()));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> tree() {
		return Commands.literal("ah")
			.executes(AuctionCommands::open)
			.then(Commands.literal("sell").then(Commands.argument("price", IntegerArgumentType.integer(1))
				.executes(ctx -> sell(ctx, IntegerArgumentType.getInteger(ctx, "price"), -1))
				.then(Commands.argument("amount", IntegerArgumentType.integer(1)).executes(ctx -> sell(ctx,
					IntegerArgumentType.getInteger(ctx, "price"), IntegerArgumentType.getInteger(ctx, "amount"))))))
			.then(Commands.literal("stock").then(Commands.argument("price", IntegerArgumentType.integer(1))
				.executes(ctx -> stock(ctx, IntegerArgumentType.getInteger(ctx, "price"), 1))
				.then(Commands.argument("bundle", IntegerArgumentType.integer(1)).executes(ctx -> stock(ctx,
					IntegerArgumentType.getInteger(ctx, "price"), IntegerArgumentType.getInteger(ctx, "bundle"))))))
			.then(Commands.literal("restock")
				.executes(ctx -> restock(ctx, 0, 0))
				.then(Commands.literal("all").executes(ctx -> restock(ctx, 0, 0)))
				.then(Commands.argument("amount", IntegerArgumentType.integer(1))
					.executes(ctx -> restock(ctx, 0, IntegerArgumentType.getInteger(ctx, "amount"))))
				.then(Commands.literal("id").then(Commands.argument("id", LongArgumentType.longArg(1))
					.executes(ctx -> restock(ctx, LongArgumentType.getLong(ctx, "id"), 0))
					.then(Commands.argument("amount", IntegerArgumentType.integer(1)).executes(ctx -> restock(ctx,
						LongArgumentType.getLong(ctx, "id"), IntegerArgumentType.getInteger(ctx, "amount")))))))
			.then(Commands.literal("price")
				.then(Commands.argument("price", IntegerArgumentType.integer(1))
					.executes(ctx -> price(ctx, 0, IntegerArgumentType.getInteger(ctx, "price"))))
				.then(Commands.literal("id").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.argument("price", IntegerArgumentType.integer(1)).executes(ctx -> price(ctx,
						LongArgumentType.getLong(ctx, "id"), IntegerArgumentType.getInteger(ctx, "price")))))))
			.then(Commands.literal("withdraw")
				.then(Commands.literal("all").executes(ctx -> withdraw(ctx, 0, 0)))
				.then(Commands.argument("amount", IntegerArgumentType.integer(1))
					.executes(ctx -> withdraw(ctx, 0, IntegerArgumentType.getInteger(ctx, "amount"))))
				.then(Commands.literal("id").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.literal("all").executes(ctx -> withdraw(ctx, LongArgumentType.getLong(ctx, "id"), 0)))
					.then(Commands.argument("amount", IntegerArgumentType.integer(1)).executes(ctx -> withdraw(ctx,
						LongArgumentType.getLong(ctx, "id"), IntegerArgumentType.getInteger(ctx, "amount")))))))
			.then(Commands.literal("bundle")
				.then(Commands.argument("size", IntegerArgumentType.integer(1))
					.executes(ctx -> bundle(ctx, 0, IntegerArgumentType.getInteger(ctx, "size"), 0))
					.then(Commands.argument("price", IntegerArgumentType.integer(1)).executes(ctx -> bundle(ctx, 0,
						IntegerArgumentType.getInteger(ctx, "size"), IntegerArgumentType.getInteger(ctx, "price")))))
				.then(Commands.literal("id").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.argument("size", IntegerArgumentType.integer(1))
						.executes(ctx -> bundle(ctx, LongArgumentType.getLong(ctx, "id"),
							IntegerArgumentType.getInteger(ctx, "size"), 0))
						.then(Commands.argument("price", IntegerArgumentType.integer(1)).executes(ctx -> bundle(ctx,
							LongArgumentType.getLong(ctx, "id"), IntegerArgumentType.getInteger(ctx, "size"),
							IntegerArgumentType.getInteger(ctx, "price"))))))))
			.then(Commands.literal("admin").requires(src -> src.hasPermission(2))
				.then(Commands.literal("price").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.argument("price", IntegerArgumentType.integer(1)).executes(AuctionCommands::priceAdmin))))
				.then(Commands.literal("sell").then(Commands.argument("price", IntegerArgumentType.integer(1))
					.then(Commands.argument("amount", IntegerArgumentType.integer(0))
						.executes(ctx -> adminSell(ctx, IntegerArgumentType.getInteger(ctx, "price"),
							IntegerArgumentType.getInteger(ctx, "amount"), 0))
						.then(Commands.argument("partial", IntegerArgumentType.integer(1)).executes(ctx -> adminSell(ctx,
							IntegerArgumentType.getInteger(ctx, "price"), IntegerArgumentType.getInteger(ctx, "amount"),
							IntegerArgumentType.getInteger(ctx, "partial")))))))
				.then(Commands.literal("cancel").then(Commands.argument("id", LongArgumentType.longArg(1)).executes(AuctionCommands::cancelAdmin)))
				.then(Commands.literal("review").executes(AuctionCommands::review))
				.then(Commands.literal("inspect").then(Commands.argument("id", LongArgumentType.longArg(1)).executes(AuctionCommands::inspect)))
				.then(Commands.literal("resolve").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.literal("activate").executes(ctx -> resolveListing(ctx, "activate")))
					.then(Commands.literal("return").executes(ctx -> resolveListing(ctx, "return")))
					.then(Commands.literal("close").executes(ctx -> resolveListing(ctx, "close")))))
				.then(Commands.literal("claim").then(Commands.argument("id", LongArgumentType.longArg(1))
					.then(Commands.literal("ready").executes(ctx -> resolveClaim(ctx, "ready")))
					.then(Commands.literal("delivered").executes(ctx -> resolveClaim(ctx, "delivered")))))
				.then(Commands.literal("reload").executes(AuctionCommands::reload)));
	}

	private static boolean ready(CommandContext<CommandSourceStack> ctx) {
		if (WalletAuction.ensureReady()) return true;
		fail(ctx, "Auction house is unavailable. Check Wallet and the server log.");
		return false;
	}

	private static ServerPlayer player(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = ctx.getSource().getPlayer();
		if (player == null) fail(ctx, "Players only.");
		return player;
	}

	private static void say(CommandContext<CommandSourceStack> ctx, String message) {
		ctx.getSource().sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GOLD));
	}

	private static void fail(CommandContext<CommandSourceStack> ctx, String message) {
		ctx.getSource().sendFailure(Component.literal(message).withStyle(ChatFormatting.RED));
	}

	private static int dbError(CommandContext<CommandSourceStack> ctx, SQLException error) {
		if (error instanceof AuctionStore.Rejected) fail(ctx, error.getMessage());
		else {
			WalletAuction.LOGGER.error("[WalletAuction] Command failed", error);
			fail(ctx, "Auction database error. No change was confirmed; contact an administrator if an item moved.");
		}
		return 0;
	}

	private static int open(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = ctx.getSource().getPlayer();
		if (player != null) {
			AuctionMenu.open(player);
			return 1;
		}
		try {
			List<AuctionStore.Listing> rows = WalletAuction.store().browse(1, 8);
			say(ctx, "Auction listings:");
			if (rows.isEmpty()) say(ctx, "No active listings.");
			for (AuctionStore.Listing row : rows) say(ctx, "#" + row.id() + " " + row.itemId() + " x" + row.purchaseCount()
				+ " - $" + row.price() + " by " + WalletApi.playerName(ctx.getSource().getServer(), row.seller())
				+ (row.isInfinite() ? " (unlimited)" : row.isStock() ? " (" + row.count() + " left)" : ""));
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int sell(CommandContext<CommandSourceStack> ctx, int price, int amount) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			long id = AuctionActions.sell(player, price, amount);
			say(ctx, "Listed held item as auction #" + id + " for $" + price + ".");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int stock(CommandContext<CommandSourceStack> ctx, int price, int bundle) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			long id = AuctionActions.sellStock(player, price, bundle);
			say(ctx, "Created stock listing #" + id + ": $" + price + " per x" + bundle
				+ ". To add stock, hold more of the item and run /wallet ah restock.");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	/**
	 * {@code id} 0 means: restock the player's own listing of the item they hold. {@code amount} 0 means:
	 * every matching item they carry; otherwise that many items from the held stack.
	 */
	private static int restock(CommandContext<CommandSourceStack> ctx, long id, int amount) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			AuctionActions.Restocked done = id == 0 ? AuctionActions.restock(player, amount)
				: AuctionActions.restock(player, id, amount);
			say(ctx, done.message());
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	/** {@code id} 0 means: the player's own stock listing of the item they hold. */
	private static int price(CommandContext<CommandSourceStack> ctx, long id, int price) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			AuctionActions.Repriced done = id == 0 ? AuctionActions.reprice(player, price)
				: AuctionActions.reprice(player, id, price);
			say(ctx, done.message());
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	/** {@code id} 0: the stock listing of the held item. {@code amount} 0: everything in stock. */
	private static int withdraw(CommandContext<CommandSourceStack> ctx, long id, int amount) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			AuctionActions.Withdrawn done = id == 0 ? AuctionActions.withdraw(player, amount)
				: AuctionActions.withdraw(player, id, amount);
			say(ctx, done.message());
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	/** {@code id} 0: the stock listing of the held item. {@code price} 0: keep the price. */
	private static int bundle(CommandContext<CommandSourceStack> ctx, long id, int size, int price) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			AuctionActions.Rebundled done = id == 0 ? AuctionActions.rebundle(player, size, price)
				: AuctionActions.rebundle(player, id, size, price);
			say(ctx, done.message());
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int priceAdmin(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		int price = IntegerArgumentType.getInteger(ctx, "price");
		if (price > WalletAuction.config().maxPrice) {
			fail(ctx, "Price must be between $1 and $" + WalletAuction.config().maxPrice + ".");
			return 0;
		}
		try {
			AuctionStore.Listing before = WalletAuction.store().reprice(id, AuctionStore.SERVER_UUID, price,
				ctx.getSource().getTextName());
			say(ctx, "Server auction #" + id + " now costs $" + price + " per x" + before.purchaseCount()
				+ " (was $" + before.price() + ").");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int adminSell(CommandContext<CommandSourceStack> ctx, int price, int amount, int partial) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			int purchaseCount = partial > 0 ? partial : amount == 0 ? player.getInventory().getSelected().getCount() : amount;
			long id = AuctionActions.adminSell(player, price, amount, partial);
			say(ctx, "Created server auction #" + id + ": $" + price + " for x" + purchaseCount
				+ (amount == 0 ? ", unlimited stock and no expiry." : ", " + amount + " total stock."));
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int cancelAdmin(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().cancelAdmin(id, ctx.getSource().getTextName());
			say(ctx, "Cancelled server auction #" + id + ".");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int inspect(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(id);
			if (listing == null) { fail(ctx, "Listing not found."); return 0; }
			say(ctx, "#" + id + " " + listing.status() + " " + listing.itemId() + " $" + listing.price()
				+ " per x" + listing.purchaseCount());
			say(ctx, "Seller " + listing.seller() + ", buyer " + listing.buyer() + ", stock "
				+ (listing.isInfinite() ? "unlimited" : listing.count()) + ", sold " + listing.soldUnits()
				+ ", expires " + (listing.expiresAt() == Long.MAX_VALUE ? "never" : listing.expiresAt())
				+ (listing.parentId() == 0 ? "" : ", parent #" + listing.parentId()));
			say(ctx, "Format " + listing.format() + ", payload " + listing.payload().length + " bytes.");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int review(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		try {
			List<AuctionStore.Listing> listings = WalletAuction.store().reviewListings(20);
			List<AuctionStore.Claim> claims = WalletAuction.store().reviewClaims(20);
			say(ctx, "Listings needing review: " + listings.size() + (listings.size() == 20 ? "+" : ""));
			for (AuctionStore.Listing listing : listings) say(ctx, "Listing #" + listing.id() + " " + listing.itemId()
				+ " x" + listing.count() + " seller " + listing.seller());
			say(ctx, "Deliveries needing review: " + claims.size() + (claims.size() == 20 ? "+" : ""));
			for (AuctionStore.Claim claim : claims) say(ctx, "Delivery #" + claim.id() + " listing #" + claim.listingId()
				+ " owner " + claim.owner());
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int resolveListing(CommandContext<CommandSourceStack> ctx, String action) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().resolveListing(id, action, ctx.getSource().getTextName());
			say(ctx, "Resolved listing #" + id + " as " + action + ".");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int resolveClaim(CommandContext<CommandSourceStack> ctx, String action) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().resolveClaim(id, action, ctx.getSource().getTextName());
			say(ctx, "Resolved delivery #" + id + " as " + action + ".");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		if (!WalletAuction.reloadConfig()) { fail(ctx, "Auction config could not be loaded."); return 0; }
		say(ctx, "Auction config reloaded.");
		return 1;
	}
}
