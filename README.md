# WalletAuction

WalletAuction is a separate player marketplace addon for [Wallet](../Wallet). It adds `/wallet ah` without replacing Wallet's balance storage. Items are held as exact Minecraft item data in the Wallet database, while Wallet remains the owner of balances and transaction history.

## Supported builds

- Minecraft 1.20.1, Forge 47.4.0 (DC target)
- Minecraft 1.21.1, NeoForge 21.1.213 (ATM10 target)
- Wallet 0.1.0-alpha.2 or later for the same Minecraft and loader target

Install the matching Wallet and WalletAuction jars on the server. `/wallet ah` opens a six-row vanilla chest menu with item icons, listing details, sort, paging, balance, selling, and claims. Clients do not need a WalletAuction jar or resource pack. Keep separate database backups for each Minecraft version; item formats are version tagged and cannot be moved between 1.20.1 and 1.21.1.

## Commands

| Command | Use |
| --- | --- |
| `/wallet ah` or `/wallet ah gui` | Open the auction chest. The console gets text listings. |
| `/wallet ah search <item>` | Open the chest filtered by item name or registry ID. |
| `/wallet ah browse [page]` | Browse active listings in chat. |
| `/wallet ah sell <price> [count]` | Preview listing the held item stack or a count from it. |
| `/wallet ah confirm <token>` | Commit the preview within the configured time. |
| `/wallet ah buy <id>` | Buy a listing. Money changes and item claim are committed together. |
| `/wallet ah mine [page]` | View your listings. |
| `/wallet ah cancel <id>` | Cancel your active listing and create a return claim. |
| `/wallet ah claims [page]` | View item claims. |
| `/wallet ah claim <id>` | Deliver a claim into one empty main inventory slot. |
| `/wallet ah admin review` | Show listings and claims requiring manual review. |
| `/wallet ah admin inspect <id>` | Inspect one listing. |
| `/wallet ah admin resolve <id> activate\|return\|close` | Resolve a listing interrupted during item deposit. |
| `/wallet ah admin claim <id> ready\|delivered` | Resolve a claim interrupted during inventory delivery. |
| `/wallet ah admin reload` | Reload `config/walletauction.json`. |

In the chest, click an item to inspect it, then use Buy or Cancel. Sell uses the selected hotbar stack and an on-screen price keypad. Close the menu before changing the selected hotbar slot. Search uses the command above and reopens the chest with matching listings. Open menus refresh every 200 server ticks by default (`guiRefreshTicks`, allowed 100–1200). Oversized item payloads use a chest placeholder in the menu; the stored item and claim remain intact.

Admin commands require permission level 2. The default configuration allows 10 active listings per player, 7 day duration, prices up to $1,000,000,000, 1 MiB compressed item payloads, 28 GUI listings per page, and 60 second previews. There are no listing fees or sale taxes. Set `blockedItems` to item registry IDs that must not be traded.

## Durability and recovery

Listing creation first saves a `PENDING_DEPOSIT` record, then removes the held item and activates the listing. Buying uses one SQL transaction for the listing status, buyer debit, seller credit, item claim, and both Wallet history entries. Cancellation and expiration create a return claim in the same SQL transaction as their status change. A claim moves from `READY` to `DELIVERING` before inventory insertion, then to `DELIVERED` afterward.

A server crash can interrupt the boundary between SQL and player inventory. On restart, unfinished deposits and deliveries move to `REVIEW`. The addon never automatically duplicates or discards an item at that boundary. Use `/wallet ah admin review`, inspect the listing and player inventory or backups, then resolve only after deciding whether the item was removed or delivered. For a pending deposit, `activate` means the item was removed and should be sold; `return` creates a seller claim only when no copy remains in inventory; `close` means the item stayed with the seller. For a delivery, `ready` permits a new claim attempt only when the item was not delivered; `delivered` closes the claim when the item was delivered. Audit rows are kept in `wallet_ah_audit`.

The addon creates `wallet_ah_schema`, `wallet_ah_listings`, `wallet_ah_claims`, and `wallet_ah_audit` in Wallet's existing SQL database. Schema version 2 adds a searchable display name and indexes; existing names are filled in bounded batches during server ticks. Back up the whole Wallet database before deployment or version changes. Keep the addon and Wallet jars at matching targets. If using DC, migrate the current KubeJS `kubeshop` economy to Wallet before enabling the addon; this addon does not convert old balances or shop data.

## Build

Build Wallet first, then run this project's Gradle build. By default, the build scripts find Wallet in sibling `../Wallet`. Set `WALLET_PROJECT_DIR` to the Wallet project path when it lives elsewhere, such as `~/Projects/Wallet`. The scripts compile against the matching Wallet jar in `versions/<target>/build/libs`. The addon jar does not bundle Wallet.

## DeceasedCraft deployment

The Forge 1.20.1 chest GUI build is live on DC since 2026-10-13 with Wallet alpha.2 and WalletPlots alpha.1. The deployed WalletAuction alpha.2 jar has SHA-256 `f34ffc7268074aa6e08a6f33f81cb9a44dd189efa1d1cde29fb578b44c458529` and uses Wallet's `s6_wallet` database. The pre-GUI SQL backup and previous jar are in `/var/tmp/dc-wallet-auction-gui-20261013/` on the DC host. Staging fake players exercised GUI browse, item icons, search, purchase, claims, cancellation, blocked clicks, full inventory recovery, preview close, balances, and schema migration. A real client still needs a visual check of the chest layout and tooltips.
