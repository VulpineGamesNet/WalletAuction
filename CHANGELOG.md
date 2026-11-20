# Changelog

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
