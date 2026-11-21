# WalletAuction

WalletAuction is a separate marketplace addon for [Wallet](../Wallet). It adds `/wallet ah` without replacing Wallet's balance storage. Items are held as exact Minecraft item data in the Wallet database, while Wallet remains the owner of balances and transaction history.

## Supported builds

- Minecraft 1.20.1, Forge 47.4.0 (DC target)
- Minecraft 1.21.1, NeoForge 21.1.213 (ATM10 target)
- Wallet 0.1.0-alpha.2 or later for the same Minecraft and loader target

Install the matching Wallet and WalletAuction jars on the server. `/wallet ah` opens a six-row vanilla chest menu with item icons, listing details, sorting, paging, balance, buying, and cancellation. Clients do not need a WalletAuction jar or resource pack. Keep separate database backups for each Minecraft version; item formats are version tagged and cannot be moved between 1.20.1 and 1.21.1.

## Commands

| Command | Use |
| --- | --- |
| `/wallet ah` | Open the auction chest. The console gets text listings. |
| `/wallet ah sell <price> [amount]` | Immediately list the held stack, or the specified amount, at the given price. |
| `/wallet ah stock <price> [bundle]` | List the held stack as restockable stock. `price` is charged for each `bundle` of items (default 1); only whole bundles are taken from the stack. |
| `/wallet ah restock [amount]` | Add items to your stock listing of the held item. Without `amount` it takes every matching stack you carry, in whole bundles; with `amount` it takes exactly that many items from the held stack (a whole number of bundles). Refreshes the listing's expiry. Use `/wallet ah restock id <id> [amount]` when you have several stock listings of the same item. |
| `/wallet ah withdraw <amount>\|all` | Take items out of your stock listing of the held item without cancelling it. `amount` is a whole number of bundles. The items are returned one stack at a time; a listing emptied this way stays as out of stock. `/wallet ah withdraw id <id> <amount>\|all` names the listing. |
| `/wallet ah bundle <size> [price]` | Change how many items one purchase of your stock listing gives, and optionally the price for that bundle. The stock must be a whole number of the new bundles. `/wallet ah bundle id <id> <size> [price]` names the listing. |
| `/wallet ah price <price>` | Change the per-bundle price of your stock listing of the held item. Use `/wallet ah price id <id> <price>` for any of your open listings, including one-stack listings, whose item is in escrow and cannot be held. Stock, bundle size and expiry are unchanged. A buyer who clicks Buy at the old price buys nothing and sees the new one. |
| `/wallet ah admin price <id> <price>` | Change the price of a server listing. |
| `/wallet ah admin sell <price> <amount> [partial]` | Create a server listing from the held item without removing it. `amount` is total stock; `0` means unlimited stock and no expiry. `partial` is the number of items per purchase, and `price` is charged for that number. |
| `/wallet ah admin cancel <id>` | Stop an active server listing. |
| `/wallet ah admin review` | Show listings and claims requiring manual review. |
| `/wallet ah admin inspect <id>` | Inspect one listing. |
| `/wallet ah admin resolve <id> activate\|return\|close` | Resolve a listing interrupted during item deposit. |
| `/wallet ah admin claim <id> ready\|delivered` | Resolve a claim interrupted during inventory delivery. |
| `/wallet ah admin reload` | Reload `config/walletauction.json`. |

In the chest, click an item to inspect it, then use Buy or Cancel. The item icon shows the purchase quantity. Server listings also show their remaining stock or Unlimited. One Sort button cycles through available orders. Open menus refresh every 200 server ticks by default (`guiRefreshTicks`, allowed 100–1200). Oversized item payloads use a chest placeholder; the stored item remains intact.

For example, hold a Nether Star and run `/wallet ah admin sell 10000 0 1`: each click buys one star for $10,000, the listing remains in the auction indefinitely, and the payment goes to the server wallet. A finite listing such as `/wallet ah admin sell 100 12 3` sells three items for $100 per click until all 12 are sold. Finite stock must be a multiple of `partial`; each purchase must fit in one Minecraft stack. Without `partial`, a finite listing sells its entire stock in one purchase. An unlimited listing without `partial` sells the held stack size per purchase. Use `admin cancel` to end an unlimited listing.

A player stock listing works like a small shop. For example, hold 64 iron ingots and run `/wallet ah stock 5 16`: each click buys 16 ingots for $5, and the seller is paid per purchase. The seller adds more by holding the item and running `/wallet ah restock`, which takes every matching stack they carry (`/wallet ah restock 16` takes only 16 from the held stack), or with the Restock button on the listing; items must be identical to the listed one and are taken in whole bundles, up to `maxStockStacks` stacks (default 27). When the last bundle sells, the listing becomes `OUT_OF_STOCK`: buyers no longer see it, the seller is told at once and again at login, and it stays in My listings. The expiry is set to the full listing duration when the listing is created, restocked, or sold out, so an empty listing closes after 7 days by default unless restocked. Cancelling or expiring a stock listing returns the remaining items one stack at a time. An open stock listing counts toward the player's listing limit, also while empty. Its price can be changed with `/wallet ah price`, its bundle size with `/wallet ah bundle`, and part of its stock taken back with `/wallet ah withdraw`.

Admin commands require permission level 2. The default configuration allows 10 active listings per player, 7 day duration, prices up to $1,000,000,000, 1 MiB compressed item payloads, and 28 GUI listings per page. There are no listing fees or sale taxes. Set `blockedItems` to item registry IDs that must not be traded.

## Durability and recovery

Player listing creation first saves a `PENDING_DEPOSIT` record, then removes the held item and activates the listing. Admin listings use the held item as a template and draw stock from the server. Buying uses one SQL transaction for the listing stock, buyer debit, seller or server credit, pending delivery, and both Wallet history entries. Each admin purchase creates a separate sold delivery listing, so multiple purchases can share the same visible listing while preserving the existing one-delivery-per-listing recovery rule. Player stock listings use the same per-purchase delivery listings, with the seller's real items in escrow. Restocking credits the stock in one SQL statement and removes the items from the inventory in the same tick, so a rejected update takes nothing. Player cancellation and expiration create a return delivery record in the same SQL transaction as their status change; for a stock listing that is one return delivery listing per stack, and the close is rejected if the stock changed in between. Server listings do not return virtual stock. For a stock listing in `REVIEW`, `return` is refused because one delivery holds a single bundle: `activate` it, then cancel it. Items are delivered automatically to an empty inventory slot; offline players and full inventories are retried when the player is online. An internal delivery moves from `READY` to `DELIVERING` before inventory insertion, then to `DELIVERED` afterward.

A server crash can interrupt the boundary between SQL and player inventory. On restart, unfinished deposits and deliveries move to `REVIEW`. The addon never automatically duplicates or discards an item at that boundary. Use `/wallet ah admin review`, inspect the listing and player inventory or backups, then resolve only after deciding whether the item was removed or delivered. For a pending deposit, `activate` means the item was removed and should be sold; `return` creates a seller claim only when no copy remains in inventory; `close` means the item stayed with the seller. For a delivery, `ready` permits a new claim attempt only when the item was not delivered; `delivered` closes the claim when the item was delivered. Audit rows are kept in `wallet_ah_audit`.

The addon creates `wallet_ah_schema`, `wallet_ah_listings`, `wallet_ah_claims`, and `wallet_ah_audit` in Wallet's existing SQL database. The `wallet_ah_claims` table remains as an internal delivery and crash-recovery queue; players do not use a Claims screen or command. Schema version 3 upgrades earlier deployments in place. Back up the whole Wallet database before deployment or version changes. Keep the addon and Wallet jars at matching targets. If using DC, migrate the current KubeJS `kubeshop` economy to Wallet before enabling the addon; this addon does not convert old balances or shop data.

## Build

Build Wallet first, then run this project's Gradle build. By default, the build scripts find Wallet in sibling `../Wallet`. Set `WALLET_PROJECT_DIR` to the Wallet project path when it lives elsewhere, such as `~/Projects/Wallet`. The scripts compile against the matching Wallet jar in `versions/<target>/build/libs`. The addon jar does not bundle Wallet.

The version is `mod.version` in `stonecutter.properties.toml`; `mod.channel_tag` stays empty for a normal release. Build jars that go on a server with `MOD_IS_RELEASE=true ./gradlew build`, which names them `walletauction-<version>-<loader>+<minecraft>.jar`. Without that variable the build appends `-SNAPSHOT`.

## DeceasedCraft deployment

The Forge 1.20.1 chest GUI build is live on DC since 2026-10-13 with Wallet alpha.2. WalletPlots was removed from DC that day. WalletAuction uses Wallet's `s6_wallet` database. Alpha.4 added server listings (SHA-256 `937962b67353b2314c78ad8c7adfead677fdb125bd5b4bf07f98b6c506ca1343`); the schema upgraded from 2 to 3. The live database and alpha.3 jar were backed up under `/var/tmp/dc-wallet-auction-admin-20261013/` on the DC host. Staging fake players exercised repeated infinite purchases, finite partial stock, server-wallet payments, unique delivery records, cancellation, failed-payment rollback, full-inventory behavior, expiration without virtual returns, and the existing player sale path. Live RCON confirmed the admin command is registered and the existing listing survived the upgrade. A real client still needs a visual check of the chest layout and tooltips.

Alpha.7 makes `/wallet ah restock` take everything carried by default, adds the optional item amount and moves the listing number behind `id`. It is live on DC since 2026-11-21 13:26 UTC with SHA-256 `92dc165d37bbc61866df37cbafca94b528906365350f3a0014e8327fb926d9c8`; the dump and the alpha.6 jar are in the same host folder as for alpha.6. Staging fake players passed 87 scenario checks and 7 timed-expiry checks on SQLite. DC's `walletauction.json` sets `maxStockStacks` to 270.

Alpha.6 made the restock listing number optional and went live on DC on 2026-11-21 12:55 UTC with SHA-256 `1c28ee95a289b1b224b5fa52e5aad7bcfb6e7393c0f3a30f9e696f07d83d24d9`. The pre-deploy dump and the alpha.5 jar are under `/var/tmp/dc-wallet-auction-restock-20261121/` on the DC host. Staging fake players passed 79 scenario checks and 7 timed-expiry checks on SQLite, including restock by held item, the refusals for an empty hand, no listing, a different item variant and several listings, and the id form.

Alpha.5 added player stock listings and went live on DC on 2026-11-21 12:35 UTC with Wallet alpha.3 and SHA-256 `da3efc744a467dee42ef6972023fedaf982796325deff36ce313fed9cd9c2e55`; the schema stays at version 3. The pre-deploy database dump and the alpha.4 jar are under `/var/tmp/dc-wallet-auction-stock-20261120/` on the DC host. On an isolated copy of DC, fake players passed 58 scenario checks and 7 timed-expiry checks on both SQLite and a MySQL copy of the live database: stock and restock commands, the stock cap, purchases, the full-inventory guard, sell-out and restock, cancellation with per-stack returns, expiry, and the unchanged lot and server-listing paths. Fake players cannot open menus, so the Restock and Cancel buttons, the seller messages, and the login reminder still need a real client.
