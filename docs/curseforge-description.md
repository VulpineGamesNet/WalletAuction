# Wallet Auction

**A player auction house for the Wallet Economy mod.** Server-side only: players join with an
unmodded client. Requires Wallet Economy 0.1.0 or later on the same Minecraft version and loader.

## Features

- **`/wallet ah`** opens a chest menu with item icons, listing details, sorting, paging and the
  player's balance. Click an item to inspect it, then buy or cancel.
- **One-off listings**: hold an item and run `/wallet ah sell <price> [amount]`.
- **Stock listings** work like a small shop: `/wallet ah stock <price> [bundle]` sells the held
  stack in bundles, and `/wallet ah restock` adds more later. Change the price or bundle size, or
  take items back, without cancelling the listing.
- **Server listings** for admins, with limited or unlimited stock. Payments go to the server
  wallet.
- **Safe with items**: listed items are kept as exact item data in Wallet's database, and
  deliveries are retried until the player is online with free space. After a crash, unfinished
  trades wait for an admin to review them instead of being duplicated or lost.
- **Configurable**: listing limit, duration, maximum price and blocked items in
  `config/walletauction.json`. No listing fees or sale taxes.

## Commands

| Command | What it does |
|---|---|
| `/wallet ah` | Open the auction house |
| `/wallet ah sell <price> [amount]` | List the held item |
| `/wallet ah stock <price> [bundle]` | List the held stack as restockable stock |
| `/wallet ah restock [amount]` | Add items to your stock listing |
| `/wallet ah withdraw <amount>\|all` | Take items back from your stock listing |
| `/wallet ah bundle <size> [price]` | Change how many items one purchase gives |
| `/wallet ah price <price>` | Change the price of your listing |
| `/wallet ah admin ...` | Server listings, review and recovery (operators only) |

## Links

- Source and issues: https://github.com/VulpineGamesNet/WalletAuction
- License: MIT
