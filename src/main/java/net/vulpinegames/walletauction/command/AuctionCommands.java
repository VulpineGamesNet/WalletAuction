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
			for (AuctionStore.Listing row : rows) say(ctx, "#" + row.id() + " " + row.itemId() + " x" + row.count()
				+ " - $" + row.price() + " by " + WalletApi.playerName(ctx.getSource().getServer(), row.seller()));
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
