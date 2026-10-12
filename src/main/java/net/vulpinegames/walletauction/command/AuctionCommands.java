package net.vulpinegames.walletauction.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.AuctionConfig;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.db.AuctionStore;
import net.vulpinegames.walletauction.item.ItemCodec;

public final class AuctionCommands {
	private record Preview(String token, int slot, int count, int price, byte[] payload, long until) {}
	private static final Map<UUID, Preview> PREVIEWS = new HashMap<>();

	private AuctionCommands() {}

	public static void clearPreviews() { PREVIEWS.clear(); }

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("wallet").then(tree()));
	}

	private static LiteralArgumentBuilder<CommandSourceStack> tree() {
		return Commands.literal("ah")
			.executes(ctx -> browse(ctx, 1))
			.then(Commands.literal("help").executes(AuctionCommands::help))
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

	private static int dbError(CommandContext<CommandSourceStack> ctx, SQLException e) {
		if (e instanceof AuctionStore.Rejected) fail(ctx, e.getMessage());
		else {
			WalletAuction.LOGGER.error("[WalletAuction] Command failed", e);
			fail(ctx, "Auction database error. No change was confirmed; contact an administrator if an item moved.");
		}
		return 0;
	}

	private static int help(CommandContext<CommandSourceStack> ctx) {
		say(ctx, "/wallet ah browse [page] - Browse listings");
		say(ctx, "/wallet ah sell <price> [count] - Preview held item listing");
		say(ctx, "/wallet ah confirm <token> - List the previewed item");
		say(ctx, "/wallet ah buy <id> - Buy a listing");
		say(ctx, "/wallet ah mine [page] - Your listings");
		say(ctx, "/wallet ah cancel <id> - Cancel your listing");
		say(ctx, "/wallet ah claims [page], claim <id> - Collect items");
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
				+ " - $" + row.price() + " by " + WalletApi.playerName(ctx.getSource().getServer(), row.seller())
				+ " | /wallet ah buy " + row.id());
			return 1;
		} catch (SQLException e) { return dbError(ctx, e); }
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
		} catch (SQLException e) { return dbError(ctx, e); }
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
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int preview(CommandContext<CommandSourceStack> ctx, int price, int requestedCount) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		AuctionConfig config = WalletAuction.config();
		if (price > config.maxPrice) { fail(ctx, "Price exceeds server limit of $" + config.maxPrice + "."); return 0; }
		ItemStack held = player.getInventory().getSelected();
		int count = requestedCount < 0 ? held.getCount() : requestedCount;
		if (held.isEmpty() || count < 1 || count > held.getCount()) { fail(ctx, "Hold the item stack you want to sell."); return 0; }
		if (config.blockedItems.contains(ItemCodec.itemId(held))) { fail(ctx, "This item cannot be listed."); return 0; }
		ItemStack offer = held.copy();
		offer.setCount(count);
		try {
			byte[] payload = ItemCodec.encode(ctx.getSource().getServer(), offer);
			if (payload.length > config.maxItemBytes) { fail(ctx, "Item data exceeds server limit."); return 0; }
			ItemStack roundTrip = ItemCodec.decode(ctx.getSource().getServer(), ItemCodec.FORMAT, payload);
			if (roundTrip.getCount() != count || !ItemCodec.sameItem(offer, roundTrip)) { fail(ctx, "Item data cannot be preserved safely."); return 0; }
			String token = UUID.randomUUID().toString().substring(0, 8);
			PREVIEWS.put(player.getUUID(), new Preview(token, player.getInventory().selected, count, price,
				payload, System.currentTimeMillis() + config.previewSeconds * 1000L));
			say(ctx, "Preview: " + ItemCodec.itemId(offer) + " x" + count + " for $" + price + ".");
			say(ctx, "Confirm within " + config.previewSeconds + " seconds: /wallet ah confirm " + token);
			return 1;
		} catch (IOException e) {
			WalletAuction.LOGGER.warn("[WalletAuction] Item serialization rejected: {}", e.toString());
			fail(ctx, "This item cannot be safely serialized.");
			return 0;
		}
	}

	private static int confirm(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		Preview preview = PREVIEWS.remove(player.getUUID());
		if (preview == null || !preview.token.equals(StringArgumentType.getString(ctx, "token")) || preview.until < System.currentTimeMillis()) {
			fail(ctx, "Preview expired or token invalid. Run /wallet ah sell again."); return 0;
		}
		if (player.getInventory().selected != preview.slot) { fail(ctx, "Selected slot changed. Preview again."); return 0; }
		ItemStack held = player.getInventory().getSelected();
		if (held.isEmpty() || held.getCount() < preview.count) { fail(ctx, "Held item changed. Preview again."); return 0; }
		ItemStack offer = held.copy();
		offer.setCount(preview.count);
		try {
			byte[] current = ItemCodec.encode(ctx.getSource().getServer(), offer);
			if (!Arrays.equals(current, preview.payload)) { fail(ctx, "Held item changed. Preview again."); return 0; }
			AuctionConfig config = WalletAuction.config();
			if (preview.price > config.maxPrice || current.length > config.maxItemBytes
				|| config.blockedItems.contains(ItemCodec.itemId(offer))) {
				fail(ctx, "Server listing rules changed. Preview again."); return 0;
			}
			long id = WalletAuction.store().createPending(player.getStringUUID(), ItemCodec.itemId(offer), preview.count,
				preview.price, ItemCodec.FORMAT, current,
				System.currentTimeMillis() + config.listingDurationSeconds * 1000L, config.maxActiveListings);
			try {
				if (player.getInventory().selected != preview.slot || held != player.getInventory().getSelected() || held.getCount() < preview.count) {
					WalletAuction.store().abandonPending(id, player.getStringUUID());
					fail(ctx, "Held item changed. Preview again."); return 0;
				}
				held.shrink(preview.count);
				player.getInventory().setChanged();
				player.containerMenu.broadcastChanges();
				WalletAuction.store().activate(id, player.getStringUUID());
				say(ctx, "Listed as #" + id + ". Browse with /wallet ah.");
				return 1;
			} catch (SQLException e) {
				WalletAuction.LOGGER.error("[WalletAuction] Listing #{} was interrupted after item removal; administrator review required", id, e);
				fail(ctx, "Listing #" + id + " needs administrator review. Do not retry the item.");
				return 0;
			}
		} catch (IOException e) { fail(ctx, "Held item cannot be serialized."); return 0; }
		catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int buy(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionStore.Listing listing = WalletAuction.store().buy(id, player.getStringUUID());
			say(ctx, "Bought listing #" + id + " for $" + listing.price() + ". Collect it with /wallet ah claims.");
			ServerPlayer seller = ctx.getSource().getServer().getPlayerList().getPlayer(UUID.fromString(listing.seller()));
			if (seller != null) seller.sendSystemMessage(Component.literal("Your auction #" + id + " sold for $" + listing.price() + ".").withStyle(ChatFormatting.GOLD));
			return 1;
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int cancel(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().cancel(id, player.getStringUUID());
			say(ctx, "Cancelled listing #" + id + ". Collect the item with /wallet ah claims.");
			return 1;
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int claim(CommandContext<CommandSourceStack> ctx) {
		if (!ready(ctx)) return 0;
		ServerPlayer player = player(ctx);
		if (player == null) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			AuctionStore.Claim claim = WalletAuction.store().claim(id);
			if (claim == null || !claim.owner().equals(player.getStringUUID()) || !claim.status().equals("READY")) {
				fail(ctx, "Claim is unavailable."); return 0;
			}
			if (claim.payload().length > WalletAuction.config().maxItemBytes) { fail(ctx, "Claim data exceeds server limit. Contact an administrator."); return 0; }
			ItemStack item = ItemCodec.decode(ctx.getSource().getServer(), claim.format(), claim.payload());
			int slot = -1;
			for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).isEmpty()) { slot = i; break; }
			if (slot < 0) { fail(ctx, "Free one inventory slot before claiming."); return 0; }
			WalletAuction.store().beginClaim(id, player.getStringUUID());
			player.getInventory().setItem(slot, item);
			player.getInventory().setChanged();
			player.containerMenu.broadcastChanges();
			try {
				WalletAuction.store().finishClaim(id, player.getStringUUID());
			} catch (SQLException e) {
				WalletAuction.LOGGER.error("[WalletAuction] Claim #{} delivered but database acknowledgement failed", id, e);
				fail(ctx, "Item delivered; claim #" + id + " needs administrator review. Keep the item.");
				return 0;
			}
			say(ctx, "Collected claim #" + id + ".");
			return 1;
		} catch (IOException e) {
			WalletAuction.LOGGER.error("[WalletAuction] Claim #{} could not decode", id, e);
			fail(ctx, "Item data cannot be decoded. Contact an administrator.");
			return 0;
		} catch (SQLException e) { return dbError(ctx, e); }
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
		} catch (SQLException e) { return dbError(ctx, e); }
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
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int resolveListing(CommandContext<CommandSourceStack> ctx, String action) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().resolveListing(id, action, ctx.getSource().getTextName());
			say(ctx, "Resolved listing #" + id + " as " + action + ".");
			return 1;
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int resolveClaim(CommandContext<CommandSourceStack> ctx, String action) {
		if (!ready(ctx)) return 0;
		long id = LongArgumentType.getLong(ctx, "id");
		try {
			WalletAuction.store().resolveClaim(id, action, ctx.getSource().getTextName());
			say(ctx, "Resolved claim #" + id + " as " + action + ".");
			return 1;
		} catch (SQLException e) { return dbError(ctx, e); }
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		if (!WalletAuction.reloadConfig()) { fail(ctx, "Auction config could not be loaded."); return 0; }
		say(ctx, "Auction config reloaded.");
		return 1;
	}
}
