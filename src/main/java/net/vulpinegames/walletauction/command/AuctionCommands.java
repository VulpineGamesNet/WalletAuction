package net.vulpinegames.walletauction.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.sql.SQLException;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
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
			.executes(ctx -> open(ctx, ""))
			.then(Commands.literal("help").executes(AuctionCommands::help))
			.then(Commands.literal("gui").executes(ctx -> open(ctx, "")))
			.then(Commands.literal("search").then(Commands.argument("query", StringArgumentType.greedyString())
				.executes(ctx -> open(ctx, StringArgumentType.getString(ctx, "query")))))
			.then(Commands.literal("browse").executes(ctx -> browse(ctx, 1))
				.then(Commands.argument("page", IntegerArgumentType.integer(1, 100000)).executes(ctx -> browse(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
			.then(Commands.literal("mine").executes(ctx -> mine(ctx, 1))
				.then(Commands.argument("page", IntegerArgumentType.integer(1, 100000)).executes(ctx -> mine(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
			.then(Commands.literal("claims").executes(ctx -> claims(ctx, 1))
				.then(Commands.argument("page", IntegerArgumentType.integer(1, 100000)).executes(ctx -> claims(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
			.then(Commands.literal("sell").then(Commands.argument("price", IntegerArgumentType.integer(1))
				.executes(ctx -> preview(ctx, IntegerArgumentType.getInteger(ctx, "price"), -1))
				.then(Commands.argument("count", IntegerArgumentType.integer(1)).executes(ctx -> preview(ctx,
					IntegerArgumentType.getInteger(ctx, "price"), IntegerArgumentType.getInteger(ctx, "count"))))))
			.then(Commands.literal("confirm").then(Commands.argument("token", StringArgumentType.word()).executes(AuctionCommands::confirm)))
			.then(Commands.literal("buy").then(Commands.argument("id", LongArgumentType.longArg(1)).executes(AuctionCommands::buy)))
			.then(Commands.literal("cancel").then(Commands.argument("id", LongArgumentType.longArg(1)).executes(AuctionCommands::cancel)))
			.then(Commands.literal("claim").then(Commands.argument("id", LongArgumentType.longArg(1)).executes(AuctionCommands::claim)))
			.then(Commands.literal("admin").requires(src -> src.hasPermission(2))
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

	private static int open(CommandContext<CommandSourceStack> ctx, String search) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = ctx.getSource().getPlayer();
		if (player == null) return browse(ctx, 1);
		AuctionMenu.open(player, search);
		return 1;
	}

	private static int help(CommandContext<CommandSourceStack> ctx) {
		say(ctx, "/wallet ah - Open the auction chest");
		say(ctx, "/wallet ah search <item> - Search in the auction chest");
		say(ctx, "/wallet ah browse [page] - Text listings");
		say(ctx, "/wallet ah sell <price> [count], confirm <token> - Text listing fallback");
		say(ctx, "/wallet ah buy <id>, mine [page], cancel <id> - Text trade fallback");
		say(ctx, "/wallet ah claims [page], claim <id> - Text collection fallback");
		if (ctx.getSource().hasPermission(2)) say(ctx, "/wallet ah admin review|inspect|resolve|claim|reload");
		return 1;
	}

	private static int browse(CommandContext<CommandSourceStack> ctx, int page) {
		if (!ready(ctx)) return 0;
		try {
			List<AuctionStore.Listing> rows = WalletAuction.store().browse(page, WalletAuction.config().pageSize);
			say(ctx, "Auction listings, page " + page + ":");
			if (rows.isEmpty()) say(ctx, "No listings on this page.");
			for (AuctionStore.Listing row : rows) say(ctx, "#" + row.id() + " " + row.itemId() + " x" + row.count()
				+ " - $" + row.price() + " by " + net.vulpinegames.wallet.api.WalletApi.playerName(ctx.getSource().getServer(), row.seller())
				+ " | /wallet ah buy " + row.id());
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int mine(CommandContext<CommandSourceStack> ctx, int page) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			List<AuctionStore.Listing> rows = WalletAuction.store().mine(player.getStringUUID(), page, WalletAuction.config().pageSize);
			say(ctx, "Your listings, page " + page + ":");
			if (rows.isEmpty()) say(ctx, "No listings on this page.");
			for (AuctionStore.Listing row : rows) say(ctx, "#" + row.id() + " " + row.itemId() + " x" + row.count()
				+ " - $" + row.price() + " " + row.status() + (row.status().equals("ACTIVE") ? " | /wallet ah cancel " + row.id() : ""));
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int claims(CommandContext<CommandSourceStack> ctx, int page) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			List<AuctionStore.Claim> rows = WalletAuction.store().claims(player.getStringUUID(), page, WalletAuction.config().pageSize);
			say(ctx, "Your item claims, page " + page + ":");
			if (rows.isEmpty()) say(ctx, "No claims on this page.");
			for (AuctionStore.Claim row : rows) say(ctx, "Claim #" + row.id() + " from listing #" + row.listingId()
				+ " (" + row.reason() + ", " + row.status() + ")"
				+ (row.status().equals("READY") ? " | /wallet ah claim " + row.id() : " | contact an administrator"));
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int preview(CommandContext<CommandSourceStack> ctx, int price, int count) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			AuctionActions.PreviewResult result = AuctionActions.preview(player, price, count);
			say(ctx, "Preview: " + result.itemId() + " x" + result.count() + " for $" + result.price() + ".");
			say(ctx, "Confirm within " + WalletAuction.config().previewSeconds + " seconds: /wallet ah confirm " + result.token());
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
	}

	private static int confirm(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		try {
			long id = AuctionActions.confirm(player, StringArgumentType.getString(ctx, "token"));
			say(ctx, "Listed as #" + id + ". Browse with /wallet ah.");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int buy(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionStore.Listing listing = AuctionActions.buy(player, id);
			say(ctx, "Bought listing #" + id + " for $" + listing.price() + ". Collect it with /wallet ah claims.");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int cancel(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionActions.cancel(player, id);
			say(ctx, "Cancelled listing #" + id + ". Collect the item with /wallet ah claims.");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int claim(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionActions.claim(player, id);
			say(ctx, "Collected claim #" + id + ".");
			return 1;
		} catch (AuctionActions.ActionFailure error) { fail(ctx, error.getMessage()); return 0; }
		catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int inspect(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionStore.Listing listing = WalletAuction.store().listing(id);
			if (listing == null) { fail(ctx, "Listing not found."); return 0; }
			say(ctx, "#" + id + " " + listing.status() + " " + listing.itemId() + " x" + listing.count() + " $" + listing.price());
			say(ctx, "Seller " + listing.seller() + ", buyer " + listing.buyer() + ", expires " + listing.expiresAt());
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
			say(ctx, "Claims needing review: " + claims.size() + (claims.size() == 20 ? "+" : ""));
			for (AuctionStore.Claim claim : claims) say(ctx, "Claim #" + claim.id() + " listing #" + claim.listingId()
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
			say(ctx, "Resolved claim #" + id + " as " + action + ".");
			return 1;
		} catch (SQLException error) { return dbError(ctx, error); }
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		if (!WalletAuction.reloadConfig()) { fail(ctx, "Auction config could not be loaded."); return 0; }
		say(ctx, "Auction config reloaded.");
		return 1;
	}
}
