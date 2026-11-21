# Changelog

Versions are plain `major.minor.patch` from 0.2.0 on: a new minor for a feature, a new patch for a fix. The `-alpha.N` builds below were the pre-release line.

## 0.3.0

- Add `/wallet ah withdraw <amount>` and `/wallet ah withdraw all`: take items out of the stock listing of the held item without cancelling it. The amount must be a whole number of bundles. A listing emptied this way stays as out of stock.
- Add `/wallet ah bundle <size> [price]`: change how many items one purchase gives, optionally with a new price for that bundle. The stock must be a whole number of the new bundles.
- Both have an `id <id>` form for when the player has several stock listings of one item.
- A purchase is now also refused if the bundle size changed since the buyer saw the listing, not only the price.

## 0.2.0

- Add `/wallet ah price <price>`: changes the per-bundle price of the player's stock listing of the held item. `/wallet ah price id <id> <price>` works for any of the player's open listings, one-stack listings included.
- Add `/wallet ah admin price <id> <price>` for server listings.
- A purchase now only goes through at the price the buyer was shown; if the seller changed it in between, nothing is bought and the menu shows the new price.

## 0.1.0-alpha.7

- `/wallet ah restock` now takes every matching stack the player carries by default.
- `/wallet ah restock <amount>` takes exactly that many items from the held stack; the amount must be a whole number of bundles.
- The listing number moved behind a keyword: `/wallet ah restock id <id> [amount]`. A bare number after `restock` is now an item amount, not a listing number.

## 0.1.0-alpha.6

- `/wallet ah restock` no longer needs a listing number: it restocks the player's own stock listing of the held item. `/wallet ah restock all` does the same with every matching stack. `/wallet ah restock <id> [all]` still works and is asked for when the player has several stock listings of the same item.
- Restock messages name the item, the listing and the new stock, and explain why nothing was restocked: nothing held, no listing for the item, a different variant of the item, or several listings to choose from.

## 0.1.0-alpha.5

- Add player stock listings: `/wallet ah stock <price> [bundle]` lists the held stack as stock sold one bundle per purchase.
- Add `/wallet ah restock <id> [all]` and a "Restock from inventory" chest button. Restocking refreshes the listing's expiry.
- A stock listing that sells out becomes `OUT_OF_STOCK`: hidden from browsing, kept in "My listings", and closed when its expiry passes without a restock. The seller is told when it sells out and again at login.
- Cancelling or expiring a stock listing returns its remaining stock one stack at a time.
- "My listings" shows open listings before closed ones.
- Add `maxStockStacks` (default 27) to `walletauction.json`. The database schema is unchanged (version 3).

## 0.1.0-alpha.1

- Add fixed price player listings with item escrow, Wallet transactions, claims, expiry, and administrator recovery commands.
- Support Forge 1.20.1 and NeoForge 1.21.1 as a separate Wallet addon.
