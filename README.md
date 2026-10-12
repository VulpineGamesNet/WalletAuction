# WalletAuction

WalletAuction is a separate player marketplace addon for [Wallet](../Wallet). It adds `/wallet ah` without replacing Wallet's balance storage. Items are held as exact Minecraft item data in the Wallet database, while Wallet remains the owner of balances and transaction history.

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
| `/wallet ah admin review` | Show listings and claims requiring manual review. |
| `/wallet ah admin inspect <id>` | Inspect one listing. |
| `/wallet ah admin resolve <id> activate\|return\|close` | Resolve a listing interrupted during item deposit. |
| `/wallet ah admin claim <id> ready\|delivered` | Resolve a claim interrupted during inventory delivery. |
| `/wallet ah admin reload` | Reload `config/walletauction.json`. |

In the chest, click an item to inspect it, then use Buy or Cancel. The item icon shows the stack amount. One Sort button cycles through available orders. Open menus refresh every 200 server ticks by default (`guiRefreshTicks`, allowed 100–1200). Oversized item payloads use a chest placeholder; the stored item remains intact.

Admin commands require permission level 2. The default configuration allows 10 active listings per player, 7 day duration, prices up to $1,000,000,000, 1 MiB compressed item payloads, and 28 GUI listings per page. There are no listing fees or sale taxes. Set `blockedItems` to item registry IDs that must not be traded.

## Durability and recovery

Listing creation first saves a `PENDING_DEPOSIT` record, then removes the held item and activates the listing. Buying uses one SQL transaction for the listing status, buyer debit, seller credit, pending delivery, and both Wallet history entries. Cancellation and expiration create a return delivery record in the same SQL transaction as their status change. Items are delivered automatically to an empty inventory slot; offline players and full inventories are retried when the player is online. An internal delivery moves from `READY` to `DELIVERING` before inventory insertion, then to `DELIVERED` afterward.

A server crash can interrupt the boundary between SQL and player inventory. On restart, unfinished deposits and deliveries move to `REVIEW`. The addon never automatically duplicates or discards an item at that boundary. Use `/wallet ah admin review`, inspect the listing and player inventory or backups, then resolve only after deciding whether the item was removed or delivered. For a pending deposit, `activate` means the item was removed and should be sold; `return` creates a seller claim only when no copy remains in inventory; `close` means the item stayed with the seller. For a delivery, `ready` permits a new claim attempt only when the item was not delivered; `delivered` closes the claim when the item was delivered. Audit rows are kept in `wallet_ah_audit`.

The addon creates `wallet_ah_schema`, `wallet_ah_listings`, `wallet_ah_claims`, and `wallet_ah_audit` in Wallet's existing SQL database. The `wallet_ah_claims` table remains as an internal delivery and crash-recovery queue; players do not use a Claims screen or command. Schema version 2 remains compatible with earlier deployments. Back up the whole Wallet database before deployment or version changes. Keep the addon and Wallet jars at matching targets. If using DC, migrate the current KubeJS `kubeshop` economy to Wallet before enabling the addon; this addon does not convert old balances or shop data.

## Build

Build Wallet first, then run this project's Gradle build. By default, the build scripts find Wallet in sibling `../Wallet`. Set `WALLET_PROJECT_DIR` to the Wallet project path when it lives elsewhere, such as `~/Projects/Wallet`. The scripts compile against the matching Wallet jar in `versions/<target>/build/libs`. The addon jar does not bundle Wallet.

## DeceasedCraft deployment

The simplified Forge 1.20.1 chest GUI build is live on DC since 2026-10-13 with Wallet alpha.2 and WalletPlots alpha.1. The deployed WalletAuction alpha.3 jar has SHA-256 `411223c099c85b91974fe9d93745f18cdfb90d31164dcba321595620350b6a2b` and uses Wallet's `s6_wallet` database. The pre-alpha.3 SQL backup and previous jar are in `/var/tmp/dc-wallet-auction-simplify-20261013/` on the DC host. Staging fake players exercised the one-step sell command, simplified chest controls, stack counts, purchases with immediate delivery, cancellation and return, full-inventory behavior, balances, and pending-delivery retry. A real client still needs a visual check of the chest layout and tooltips.
