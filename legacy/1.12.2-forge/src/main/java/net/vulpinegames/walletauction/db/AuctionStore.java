package net.vulpinegames.walletauction.db;

import net.vulpinegames.wallet.api.WalletApi;
import net.vulpinegames.walletauction.WalletAuction;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/**
 * Java 8 port of the modern AuctionStore: identical tables (wallet_ah_*),
 * schema version 3, SQL and state machine, so the same database layout works
 * on every server. Only records/switch expressions were rewritten.
 */
public final class AuctionStore {
	public static final String SERVER_UUID = "00000000-0000-0000-0000-000000000000";

	public static final class Listing {
		private final long id;
		private final String seller;
		private final String itemId;
		private final int count;
		private final int price;
		private final String status;
		private final long expiresAt;
		private final String buyer;
		private final String format;
		private final byte[] payload;
		private final int unitCount;
		private final long parentId;
		private final long soldUnits;

		Listing(long id, String seller, String itemId, int count, int price, String status, long expiresAt,
		        String buyer, String format, byte[] payload, int unitCount, long parentId, long soldUnits) {
			this.id = id;
			this.seller = seller;
			this.itemId = itemId;
			this.count = count;
			this.price = price;
			this.status = status;
			this.expiresAt = expiresAt;
			this.buyer = buyer;
			this.format = format;
			this.payload = payload;
			this.unitCount = unitCount;
			this.parentId = parentId;
			this.soldUnits = soldUnits;
		}

		public long id() { return id; }
		public String seller() { return seller; }
		public String itemId() { return itemId; }
		public int count() { return count; }
		public int price() { return price; }
		public String status() { return status; }
		public long expiresAt() { return expiresAt; }
		public String buyer() { return buyer; }
		public String format() { return format; }
		public byte[] payload() { return payload; }
		public int unitCount() { return unitCount; }
		public long parentId() { return parentId; }
		public long soldUnits() { return soldUnits; }

		public boolean isAdminStock() { return SERVER_UUID.equals(seller) && parentId == 0; }
		public boolean isInfinite() { return isAdminStock() && expiresAt == Long.MAX_VALUE; }
		public int purchaseCount() { return unitCount > 0 ? unitCount : count; }
	}

	public static final class Purchase {
		private final Listing listing;
		private final long deliveryListingId;
		private final int count;

		Purchase(Listing listing, long deliveryListingId, int count) {
			this.listing = listing;
			this.deliveryListingId = deliveryListingId;
			this.count = count;
		}

		public Listing listing() { return listing; }
		public long deliveryListingId() { return deliveryListingId; }
		public int count() { return count; }
	}

	public static final class Claim {
		private final long id;
		private final long listingId;
		private final String owner;
		private final String reason;
		private final String status;
		private final String format;
		private final byte[] payload;

		Claim(long id, long listingId, String owner, String reason, String status, String format, byte[] payload) {
			this.id = id;
			this.listingId = listingId;
			this.owner = owner;
			this.reason = reason;
			this.status = status;
			this.format = format;
			this.payload = payload;
		}

		public long id() { return id; }
		public long listingId() { return listingId; }
		public String owner() { return owner; }
		public String reason() { return reason; }
		public String status() { return status; }
		public String format() { return format; }
		public byte[] payload() { return payload; }
	}

	public static final class Page<T> {
		private final List<T> rows;
		private final boolean hasNext;

		Page(List<T> rows, boolean hasNext) {
			this.rows = rows;
			this.hasNext = hasNext;
		}

		public List<T> rows() { return rows; }
		public boolean hasNext() { return hasNext; }
	}

	public enum Sort {
		NEWEST("created_at DESC, id DESC"),
		OLDEST("created_at ASC, id ASC"),
		LOWEST_PRICE("price ASC, id DESC"),
		HIGHEST_PRICE("price DESC, id DESC");

		private final String order;

		Sort(String order) { this.order = order; }
	}

	public static final class Rejected extends SQLException {
		public Rejected(String message) { super(message); }
	}

	public boolean migrate() {
		try (Connection conn = WalletApi.connection(); Statement stmt = conn.createStatement()) {
			boolean mysql = WalletApi.isMysql();
			String id = mysql ? "BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "INTEGER PRIMARY KEY AUTOINCREMENT";
			String blob = mysql ? "LONGBLOB" : "BLOB";
			String engine = mysql ? " ENGINE=InnoDB" : "";
			stmt.executeUpdate("CREATE TABLE IF NOT EXISTS wallet_ah_schema (version INTEGER NOT NULL)" + engine);
			stmt.executeUpdate("CREATE TABLE IF NOT EXISTS wallet_ah_listings (id " + id
				+ ", seller_uuid VARCHAR(36) NOT NULL, item_id VARCHAR(255) NOT NULL, item_count INTEGER NOT NULL, price INTEGER NOT NULL"
				+ ", status VARCHAR(24) NOT NULL, item_format VARCHAR(32) NOT NULL, item_payload " + blob + " NOT NULL"
				+ ", search_name VARCHAR(255), buyer_uuid VARCHAR(36), created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL, completed_at BIGINT"
				+ ", unit_count INTEGER NOT NULL DEFAULT 0, parent_id BIGINT, sold_units BIGINT NOT NULL DEFAULT 0)" + engine);
			stmt.executeUpdate("CREATE TABLE IF NOT EXISTS wallet_ah_claims (id " + id
				+ ", listing_id BIGINT NOT NULL UNIQUE, owner_uuid VARCHAR(36) NOT NULL, reason VARCHAR(16) NOT NULL"
				+ ", status VARCHAR(16) NOT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL)" + engine);
			stmt.executeUpdate("CREATE TABLE IF NOT EXISTS wallet_ah_audit (id " + id
				+ ", listing_id BIGINT NOT NULL, action VARCHAR(32) NOT NULL, actor_uuid VARCHAR(36)"
				+ ", detail VARCHAR(255), created_at BIGINT NOT NULL)" + engine);
			if (mysql) verifyTransactionalTables(conn);
			int version = schemaVersion(conn);
			if (version < 0 || version > 3) {
				throw new SQLException("Unsupported WalletAuction schema: " + version);
			}
			if (!hasColumn(conn, "wallet_ah_listings", "search_name")) {
				stmt.executeUpdate("ALTER TABLE wallet_ah_listings ADD COLUMN search_name VARCHAR(255)");
			}
			if (!hasColumn(conn, "wallet_ah_listings", "unit_count")) {
				stmt.executeUpdate("ALTER TABLE wallet_ah_listings ADD COLUMN unit_count INTEGER NOT NULL DEFAULT 0");
			}
			if (!hasColumn(conn, "wallet_ah_listings", "parent_id")) {
				stmt.executeUpdate("ALTER TABLE wallet_ah_listings ADD COLUMN parent_id BIGINT");
			}
			if (!hasColumn(conn, "wallet_ah_listings", "sold_units")) {
				stmt.executeUpdate("ALTER TABLE wallet_ah_listings ADD COLUMN sold_units BIGINT NOT NULL DEFAULT 0");
			}
			if (version == 0) {
				try (PreparedStatement insert = conn.prepareStatement("INSERT INTO wallet_ah_schema (version) VALUES (3)")) {
					insert.executeUpdate();
				}
			} else if (version < 3) {
				stmt.executeUpdate("UPDATE wallet_ah_schema SET version = 3 WHERE version < 3");
			}
			createIndex(conn, stmt, "wallet_ah_active_time", "wallet_ah_listings", "status, expires_at, created_at, id");
			createIndex(conn, stmt, "wallet_ah_active_price", "wallet_ah_listings", "status, price, id");
			createIndex(conn, stmt, "wallet_ah_seller_time", "wallet_ah_listings", "seller_uuid, created_at, id");
			createIndex(conn, stmt, "wallet_ah_parent", "wallet_ah_listings", "parent_id, id");
			return true;
		} catch (SQLException e) {
			WalletAuction.LOGGER.error("[WalletAuction] Migration failed", e);
			return false;
		}
	}

	private void verifyTransactionalTables(Connection conn) throws SQLException {
		int found = 0;
		try (PreparedStatement stmt = conn.prepareStatement(
			"SELECT table_name, engine FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name IN ('wallet_balances','wallet_history','wallet_ah_listings','wallet_ah_claims','wallet_ah_audit')");
		     ResultSet rows = stmt.executeQuery()) {
			while (rows.next()) {
				found++;
				if (!"InnoDB".equalsIgnoreCase(rows.getString("engine"))) {
					throw new SQLException(rows.getString("table_name") + " must use InnoDB for atomic auction trades");
				}
			}
		}
		if (found != 5) throw new SQLException("Wallet or auction transaction tables are missing");
	}

	private int schemaVersion(Connection conn) throws SQLException {
		try (Statement stmt = conn.createStatement(); ResultSet rows = stmt.executeQuery("SELECT version FROM wallet_ah_schema")) {
			if (!rows.next()) return 0;
			int version = rows.getInt(1);
			if (rows.next()) throw new SQLException("Multiple WalletAuction schema rows");
			return version;
		}
	}

	private void createIndex(Connection conn, Statement stmt, String name, String table, String columns) throws SQLException {
		try (ResultSet indexes = conn.getMetaData().getIndexInfo(conn.getCatalog(), null, table, false, false)) {
			while (indexes.next()) if (name.equalsIgnoreCase(indexes.getString("INDEX_NAME"))) return;
		}
		stmt.executeUpdate("CREATE INDEX " + name + " ON " + table + " (" + columns + ")");
	}

	private boolean hasColumn(Connection conn, String table, String name) throws SQLException {
		try (ResultSet columns = conn.getMetaData().getColumns(conn.getCatalog(), null, table, name)) {
			return columns.next();
		}
	}

	public boolean quarantineInterrupted() {
		try {
			return WalletApi.withTransaction(conn -> {
				try (Statement stmt = conn.createStatement()) {
					stmt.executeUpdate("UPDATE wallet_ah_listings SET status = 'REVIEW' WHERE status = 'PENDING_DEPOSIT'");
					stmt.executeUpdate("UPDATE wallet_ah_claims SET status = 'REVIEW' WHERE status = 'DELIVERING'");
				}
				return true;
			});
		} catch (SQLException e) {
			WalletAuction.LOGGER.error("[WalletAuction] Recovery failed", e);
			return false;
		}
	}

	public long createPending(String seller, String itemId, int count, int price, String format,
	                          byte[] payload, long expiresAt, int maxListings) throws SQLException {
		return WalletApi.withTransaction(conn -> {
			try (PreparedStatement check = conn.prepareStatement("SELECT COUNT(*) FROM wallet_ah_listings WHERE seller_uuid = ? AND status IN ('ACTIVE','PENDING_DEPOSIT','REVIEW')")) {
				check.setString(1, seller);
				try (ResultSet rows = check.executeQuery()) {
					if (rows.next() && rows.getInt(1) >= maxListings) throw new Rejected("You have reached your listing limit.");
				}
			}
			try (PreparedStatement stmt = conn.prepareStatement(
				"INSERT INTO wallet_ah_listings (seller_uuid,item_id,item_count,price,status,item_format,item_payload,created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?)",
				Statement.RETURN_GENERATED_KEYS)) {
				stmt.setString(1, seller);
				stmt.setString(2, itemId);
				stmt.setInt(3, count);
				stmt.setInt(4, price);
				stmt.setString(5, "PENDING_DEPOSIT");
				stmt.setString(6, format);
				stmt.setBytes(7, payload);
				stmt.setLong(8, System.currentTimeMillis());
				stmt.setLong(9, expiresAt);
				stmt.executeUpdate();
				try (ResultSet keys = stmt.getGeneratedKeys()) {
					if (!keys.next()) throw new SQLException("Listing ID unavailable");
					long listingId = keys.getLong(1);
					audit(conn, listingId, "PENDING_DEPOSIT", seller, null);
					return listingId;
				}
			}
		});
	}

	public long createAdminListing(String actor, String itemId, int stock, int unitCount, int price,
	                               String format, byte[] payload, long expiresAt) throws SQLException {
		return WalletApi.withTransaction(conn -> {
			try (PreparedStatement stmt = conn.prepareStatement(
				"INSERT INTO wallet_ah_listings (seller_uuid,item_id,item_count,unit_count,price,status,item_format,item_payload,created_at,expires_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
				Statement.RETURN_GENERATED_KEYS)) {
				stmt.setString(1, SERVER_UUID);
				stmt.setString(2, itemId);
				stmt.setInt(3, stock);
				stmt.setInt(4, unitCount);
				stmt.setInt(5, price);
				stmt.setString(6, "ACTIVE");
				stmt.setString(7, format);
				stmt.setBytes(8, payload);
				stmt.setLong(9, System.currentTimeMillis());
				stmt.setLong(10, expiresAt);
				stmt.executeUpdate();
				try (ResultSet keys = stmt.getGeneratedKeys()) {
					if (!keys.next()) throw new SQLException("Listing ID unavailable");
					long listingId = keys.getLong(1);
					audit(conn, listingId, "ADMIN_SELL", actor,
						"stock=" + stock + " unit=" + unitCount + " infinite=" + (stock == 0));
					return listingId;
				}
			}
		});
	}

	public void activate(long id, String seller) throws SQLException {
		WalletApi.withTransaction(conn -> {
			if (changeStatus(conn, id, seller, "PENDING_DEPOSIT", "ACTIVE", false) != 1) throw new Rejected("Listing is no longer pending.");
			audit(conn, id, "ACTIVATE", seller, null);
			return null;
		});
	}

	public void abandonPending(long id, String seller) throws SQLException {
		WalletApi.withTransaction(conn -> {
			if (changeStatus(conn, id, seller, "PENDING_DEPOSIT", "CANCELLED", false) == 1) audit(conn, id, "ABANDON_EMPTY", seller, null);
			return null;
		});
	}

	public Purchase buy(long id, String buyer) throws SQLException {
		return WalletApi.withTransaction(conn -> {
			Listing listing = listing(conn, id);
			if (listing == null || !listing.status.equals("ACTIVE")) throw new Rejected("Listing is unavailable.");
			if (listing.seller.equals(buyer)) throw new Rejected("You cannot buy your own listing.");
			if (listing.expiresAt <= System.currentTimeMillis()) throw new Rejected("Listing has expired.");
			if (listing.isAdminStock()) return buyAdminStock(conn, listing, buyer);
			try (PreparedStatement stmt = conn.prepareStatement(
				"UPDATE wallet_ah_listings SET status = 'SOLD', buyer_uuid = ?, completed_at = ? WHERE id = ? AND status = 'ACTIVE' AND expires_at > ?")) {
				stmt.setString(1, buyer);
				stmt.setLong(2, System.currentTimeMillis());
				stmt.setLong(3, id);
				stmt.setLong(4, System.currentTimeMillis());
				if (stmt.executeUpdate() != 1) throw new Rejected("Listing is unavailable.");
			}
			if (!WalletApi.debit(conn, buyer, listing.price)) throw new Rejected("Insufficient balance.");
			WalletApi.credit(conn, listing.seller, listing.price);
			createClaim(conn, id, buyer, "PURCHASE");
			WalletApi.recordHistory(conn, buyer, "AH_BUY", -listing.price, listing.seller, "Auction #" + id);
			WalletApi.recordHistory(conn, listing.seller, "AH_SELL", listing.price, buyer, "Auction #" + id);
			audit(conn, id, "BUY", buyer, null);
			return new Purchase(listing, id, listing.count);
		});
	}

	private Purchase buyAdminStock(Connection conn, Listing listing, String buyer) throws SQLException {
		int count = listing.purchaseCount();
		if (count < 1 || (!listing.isInfinite() && count > listing.count)) throw new Rejected("Listing stock is unavailable.");
		int remaining = listing.isInfinite() ? 0 : listing.count - count;
		boolean soldOut = !listing.isInfinite() && remaining == 0;
		try (PreparedStatement stmt = conn.prepareStatement(
			"UPDATE wallet_ah_listings SET item_count = ?, status = ?, sold_units = sold_units + ?, buyer_uuid = ?, completed_at = ? "
				+ "WHERE id = ? AND seller_uuid = ? AND parent_id IS NULL AND status = 'ACTIVE' AND expires_at > ? AND item_count = ?")) {
			stmt.setInt(1, remaining);
			stmt.setString(2, soldOut ? "SOLD" : "ACTIVE");
			stmt.setInt(3, count);
			if (soldOut) stmt.setString(4, buyer);
			else stmt.setNull(4, Types.VARCHAR);
			if (soldOut) stmt.setLong(5, System.currentTimeMillis());
			else stmt.setNull(5, Types.BIGINT);
			stmt.setLong(6, listing.id);
			stmt.setString(7, SERVER_UUID);
			stmt.setLong(8, System.currentTimeMillis());
			stmt.setInt(9, listing.count);
			if (stmt.executeUpdate() != 1) throw new Rejected("Listing changed. Try again.");
		}
		if (!WalletApi.debit(conn, buyer, listing.price)) throw new Rejected("Insufficient balance.");
		WalletApi.credit(conn, SERVER_UUID, listing.price);
		long deliveryListingId;
		try (PreparedStatement stmt = conn.prepareStatement(
			"INSERT INTO wallet_ah_listings (seller_uuid,item_id,item_count,price,status,item_format,item_payload,buyer_uuid,created_at,expires_at,completed_at,parent_id) "
				+ "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
			long now = System.currentTimeMillis();
			stmt.setString(1, SERVER_UUID);
			stmt.setString(2, listing.itemId);
			stmt.setInt(3, count);
			stmt.setInt(4, listing.price);
			stmt.setString(5, "SOLD");
			stmt.setString(6, listing.format);
			stmt.setBytes(7, listing.payload);
			stmt.setString(8, buyer);
			stmt.setLong(9, now);
			stmt.setLong(10, listing.expiresAt);
			stmt.setLong(11, now);
			stmt.setLong(12, listing.id);
			stmt.executeUpdate();
			try (ResultSet keys = stmt.getGeneratedKeys()) {
				if (!keys.next()) throw new SQLException("Delivery listing ID unavailable");
				deliveryListingId = keys.getLong(1);
			}
		}
		createClaim(conn, deliveryListingId, buyer, "PURCHASE");
		WalletApi.recordHistory(conn, buyer, "AH_BUY", -listing.price, SERVER_UUID, "Auction #" + listing.id + " x" + count);
		WalletApi.recordHistory(conn, SERVER_UUID, "AH_SELL", listing.price, buyer, "Auction #" + listing.id + " x" + count);
		audit(conn, listing.id, "BUY_UNIT", buyer, "x" + count + " delivery=" + deliveryListingId);
		return new Purchase(listing, deliveryListingId, count);
	}

	public void cancel(long id, String seller) throws SQLException {
		WalletApi.withTransaction(conn -> {
			if (changeStatus(conn, id, seller, "ACTIVE", "CANCELLED", true) != 1) throw new Rejected("Active listing not found.");
			createClaim(conn, id, seller, "RETURN");
			audit(conn, id, "CANCEL", seller, null);
			return null;
		});
	}

	public void cancelAdmin(long id, String actor) throws SQLException {
		WalletApi.withTransaction(conn -> {
			try (PreparedStatement stmt = conn.prepareStatement(
				"UPDATE wallet_ah_listings SET status = 'CANCELLED', completed_at = ? WHERE id = ? AND seller_uuid = ? AND parent_id IS NULL AND status = 'ACTIVE'")) {
				stmt.setLong(1, System.currentTimeMillis());
				stmt.setLong(2, id);
				stmt.setString(3, SERVER_UUID);
				if (stmt.executeUpdate() != 1) throw new Rejected("Active server listing not found.");
			}
			audit(conn, id, "ADMIN_CANCEL", actor, null);
			return null;
		});
	}

	public int expireBatch(long now, int limit) throws SQLException {
		List<Long> ids = WalletApi.transaction(conn -> {
			List<Long> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement("SELECT id FROM wallet_ah_listings WHERE status = 'ACTIVE' AND expires_at <= ? ORDER BY expires_at LIMIT ?")) {
				stmt.setLong(1, now);
				stmt.setInt(2, limit);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(rows.getLong(1));
				}
			}
			return found;
		});
		int changed = 0;
		for (long id : ids) {
			Boolean expired = WalletApi.withTransaction(conn -> {
				Listing listing = listing(conn, id);
				if (listing == null || !listing.status.equals("ACTIVE")) return false;
				try (PreparedStatement stmt = conn.prepareStatement("UPDATE wallet_ah_listings SET status = 'EXPIRED', completed_at = ? WHERE id = ? AND status = 'ACTIVE' AND expires_at <= ?")) {
					stmt.setLong(1, System.currentTimeMillis());
					stmt.setLong(2, id);
					stmt.setLong(3, now);
					if (stmt.executeUpdate() != 1) return false;
				}
				if (!listing.isAdminStock()) createClaim(conn, id, listing.seller, "RETURN");
				audit(conn, id, "EXPIRE", null, null);
				return true;
			});
			if (Boolean.TRUE.equals(expired)) changed++;
		}
		return changed;
	}

	public List<Listing> browse(int page, int size) throws SQLException {
		return list("SELECT * FROM wallet_ah_listings WHERE status = 'ACTIVE' AND expires_at > ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", null, page, size);
	}

	public Page<Listing> browsePage(Sort sort, int page, int size) throws SQLException {
		String sql = "SELECT * FROM wallet_ah_listings WHERE status = 'ACTIVE' AND expires_at > ?"
			+ " ORDER BY " + sort.order + " LIMIT ? OFFSET ?";
		return WalletApi.transaction(conn -> {
			List<Listing> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement(sql)) {
				stmt.setLong(1, System.currentTimeMillis());
				stmt.setInt(2, size + 1);
				stmt.setInt(3, (page - 1) * size);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readListing(rows));
				}
			}
			return page(found, size);
		});
	}

	public Page<Listing> minePage(String seller, int page, int size) throws SQLException {
		return WalletApi.transaction(conn -> {
			List<Listing> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement(
				"SELECT * FROM wallet_ah_listings WHERE seller_uuid = ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?")) {
				stmt.setString(1, seller);
				stmt.setInt(2, size + 1);
				stmt.setInt(3, (page - 1) * size);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readListing(rows));
				}
			}
			return page(found, size);
		});
	}

	public List<Listing> reviewListings(int limit) throws SQLException {
		return WalletApi.transaction(conn -> {
			List<Listing> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement("SELECT * FROM wallet_ah_listings WHERE status = 'REVIEW' ORDER BY id LIMIT ?")) {
				stmt.setInt(1, limit);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readListing(rows));
				}
			}
			return found;
		});
	}

	public List<Claim> reviewClaims(int limit) throws SQLException {
		return WalletApi.transaction(conn -> {
			List<Claim> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement(
				"SELECT c.id,c.listing_id,c.owner_uuid,c.reason,c.status,l.item_format,l.item_payload FROM wallet_ah_claims c JOIN wallet_ah_listings l ON l.id = c.listing_id WHERE c.status = 'REVIEW' ORDER BY c.id LIMIT ?")) {
				stmt.setInt(1, limit);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readClaim(rows));
				}
			}
			return found;
		});
	}

	private List<Listing> list(String sql, String seller, int page, int size) throws SQLException {
		return WalletApi.transaction(conn -> {
			List<Listing> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement(sql)) {
				if (seller == null) stmt.setLong(1, System.currentTimeMillis());
				else stmt.setString(1, seller);
				stmt.setInt(2, size);
				stmt.setInt(3, (page - 1) * size);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readListing(rows));
				}
			}
			return found;
		});
	}

	public Listing listing(long id) throws SQLException {
		return WalletApi.transaction(conn -> listing(conn, id));
	}

	private Listing listing(Connection conn, long id) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("SELECT * FROM wallet_ah_listings WHERE id = ?")) {
			stmt.setLong(1, id);
			try (ResultSet rows = stmt.executeQuery()) {
				return rows.next() ? readListing(rows) : null;
			}
		}
	}

	private Listing readListing(ResultSet rows) throws SQLException {
		return new Listing(rows.getLong("id"), rows.getString("seller_uuid"), rows.getString("item_id"),
			rows.getInt("item_count"), rows.getInt("price"), rows.getString("status"),
			rows.getLong("expires_at"), rows.getString("buyer_uuid"), rows.getString("item_format"), rows.getBytes("item_payload"),
			rows.getInt("unit_count"), rows.getLong("parent_id"), rows.getLong("sold_units"));
	}

	public List<Claim> readyClaims(String owner, int limit) throws SQLException {
		return WalletApi.transaction(conn -> {
			List<Claim> found = new ArrayList<>();
			try (PreparedStatement stmt = conn.prepareStatement(
				"SELECT c.id,c.listing_id,c.owner_uuid,c.reason,c.status,l.item_format,l.item_payload FROM wallet_ah_claims c JOIN wallet_ah_listings l ON l.id = c.listing_id WHERE c.owner_uuid = ? AND c.status = 'READY' ORDER BY c.id LIMIT ?")) {
				stmt.setString(1, owner);
				stmt.setInt(2, limit);
				try (ResultSet rows = stmt.executeQuery()) {
					while (rows.next()) found.add(readClaim(rows));
				}
			}
			return found;
		});
	}

	public Claim claimForListing(long listingId) throws SQLException {
		return WalletApi.transaction(conn -> {
			try (PreparedStatement stmt = conn.prepareStatement(
				"SELECT c.id,c.listing_id,c.owner_uuid,c.reason,c.status,l.item_format,l.item_payload FROM wallet_ah_claims c JOIN wallet_ah_listings l ON l.id = c.listing_id WHERE c.listing_id = ?")) {
				stmt.setLong(1, listingId);
				try (ResultSet rows = stmt.executeQuery()) {
					return rows.next() ? readClaim(rows) : null;
				}
			}
		});
	}

	private <T> Page<T> page(List<T> rows, int size) {
		boolean hasNext = rows.size() > size;
		if (hasNext) rows.remove(rows.size() - 1);
		return new Page<>(rows, hasNext);
	}

	private Claim readClaim(ResultSet rows) throws SQLException {
		return new Claim(rows.getLong("id"), rows.getLong("listing_id"), rows.getString("owner_uuid"),
			rows.getString("reason"), rows.getString("status"), rows.getString("item_format"), rows.getBytes("item_payload"));
	}

	public void beginClaim(long id, String owner) throws SQLException {
		WalletApi.withTransaction(conn -> {
			if (changeClaim(conn, id, owner, "READY", "DELIVERING") != 1) throw new Rejected("Claim is unavailable.");
			audit(conn, claimListingId(conn, id), "DELIVERING", owner, "claim=" + id);
			return null;
		});
	}

	public void finishClaim(long id, String owner) throws SQLException {
		WalletApi.withTransaction(conn -> {
			if (changeClaim(conn, id, owner, "DELIVERING", "DELIVERED") != 1) throw new Rejected("Claim needs administrator review.");
			audit(conn, claimListingId(conn, id), "DELIVERED", owner, "claim=" + id);
			return null;
		});
	}

	public void resolveListing(long id, String action, String actor) throws SQLException {
		WalletApi.withTransaction(conn -> {
			Listing item = listing(conn, id);
			if (item == null || !item.status.equals("REVIEW")) throw new Rejected("Listing is not pending review.");
			switch (action) {
				case "activate":
					if (changeStatus(conn, id, item.seller, "REVIEW", "ACTIVE", false) != 1) throw new Rejected("Listing changed.");
					break;
				case "return":
					if (changeStatus(conn, id, item.seller, "REVIEW", "CANCELLED", false) != 1) throw new Rejected("Listing changed.");
					createClaim(conn, id, item.seller, "RETURN");
					break;
				case "close":
					if (changeStatus(conn, id, item.seller, "REVIEW", "CANCELLED", false) != 1) throw new Rejected("Listing changed.");
					break;
				default:
					throw new Rejected("Unknown action.");
			}
			audit(conn, id, "ADMIN_" + action.toUpperCase(), actor, "manual review");
			return null;
		});
	}

	public void resolveClaim(long id, String action, String actor) throws SQLException {
		WalletApi.withTransaction(conn -> {
			Claim item = claimOn(conn, id);
			if (item == null || !item.status.equals("REVIEW")) throw new Rejected("Claim is not pending review.");
			String status;
			switch (action) {
				case "ready":
					status = "READY";
					break;
				case "delivered":
					status = "DELIVERED";
					break;
				default:
					throw new Rejected("Unknown action.");
			}
			if (changeClaim(conn, id, item.owner, "REVIEW", status) != 1) throw new Rejected("Claim changed.");
			audit(conn, item.listingId, "ADMIN_CLAIM_" + action.toUpperCase(), actor, "claim=" + id);
			return null;
		});
	}

	private Claim claimOn(Connection conn, long id) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("SELECT c.id,c.listing_id,c.owner_uuid,c.reason,c.status,l.item_format,l.item_payload FROM wallet_ah_claims c JOIN wallet_ah_listings l ON l.id = c.listing_id WHERE c.id = ?")) {
			stmt.setLong(1, id);
			try (ResultSet rows = stmt.executeQuery()) { return rows.next() ? readClaim(rows) : null; }
		}
	}

	private long claimListingId(Connection conn, long id) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("SELECT listing_id FROM wallet_ah_claims WHERE id = ?")) {
			stmt.setLong(1, id);
			try (ResultSet rows = stmt.executeQuery()) {
				if (!rows.next()) throw new SQLException("Claim disappeared");
				return rows.getLong(1);
			}
		}
	}

	private int changeClaim(Connection conn, long id, String owner, String before, String after) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("UPDATE wallet_ah_claims SET status = ?, updated_at = ? WHERE id = ? AND owner_uuid = ? AND status = ?")) {
			stmt.setString(1, after);
			stmt.setLong(2, System.currentTimeMillis());
			stmt.setLong(3, id);
			stmt.setString(4, owner);
			stmt.setString(5, before);
			return stmt.executeUpdate();
		}
	}

	private int changeStatus(Connection conn, long id, String seller, String before, String after, boolean complete) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("UPDATE wallet_ah_listings SET status = ?, completed_at = ? WHERE id = ? AND seller_uuid = ? AND status = ?")) {
			stmt.setString(1, after);
			if (complete) stmt.setLong(2, System.currentTimeMillis());
			else stmt.setNull(2, Types.BIGINT);
			stmt.setLong(3, id);
			stmt.setString(4, seller);
			stmt.setString(5, before);
			return stmt.executeUpdate();
		}
	}

	private void createClaim(Connection conn, long listingId, String owner, String reason) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("INSERT INTO wallet_ah_claims (listing_id,owner_uuid,reason,status,created_at,updated_at) VALUES (?,?,?,?,?,?)")) {
			long now = System.currentTimeMillis();
			stmt.setLong(1, listingId);
			stmt.setString(2, owner);
			stmt.setString(3, reason);
			stmt.setString(4, "READY");
			stmt.setLong(5, now);
			stmt.setLong(6, now);
			stmt.executeUpdate();
		}
	}

	private void audit(Connection conn, long listingId, String action, String actor, String detail) throws SQLException {
		try (PreparedStatement stmt = conn.prepareStatement("INSERT INTO wallet_ah_audit (listing_id,action,actor_uuid,detail,created_at) VALUES (?,?,?,?,?)")) {
			stmt.setLong(1, listingId);
			stmt.setString(2, action);
			stmt.setString(3, actor);
			stmt.setString(4, detail);
			stmt.setLong(5, System.currentTimeMillis());
			stmt.executeUpdate();
		}
	}
}
