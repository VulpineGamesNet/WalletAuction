# WalletAuction — Minecraft 1.12.2 Forge port

Standalone Gradle build for Forge `1.12.2-14.23.5.2860` (Java 8). The modern
stonecutter build at the repository root is untouched.

## Build

Build Wallet's 1.12.2 port first; this build compiles against its `-dev` jar.

```bash
cd ../Wallet/legacy/1.12.2-forge && ./gradlew build
cd -   # back to WalletAuction/legacy/1.12.2-forge
./gradlew build
```

The Wallet checkout defaults to `../../../Wallet` relative to this folder. Point
`WALLET_PROJECT_DIR` at another checkout if needed:

```bash
WALLET_PROJECT_DIR=~/Projects/Wallet-forge-1.12.2 ./gradlew build
```

Output: `build/libs/walletauction-<ver>-forge+1.12.2.jar` (no shaded
dependencies; it requires the Wallet mod at runtime, `required-after:wallet`).

## What is the same as modern

- Tables `wallet_ah_schema` (version 3), `wallet_ah_listings`,
  `wallet_ah_claims`, `wallet_ah_audit` — identical SQL, state machine,
  recovery (`PENDING_DEPOSIT`/`DELIVERING` → `REVIEW` at start-up) and
  InnoDB check on MySQL.
- `config/walletauction.json` keys, defaults and validation.
- Commands: `/wallet ah`, `/wallet ah sell <price> [amount]`, and the op-only
  `/wallet ah admin sell <price> <amount> [partial] | cancel <id> | review |
  inspect <id> | resolve <id> activate|return|close | claim <id> ready|delivered |
  reload`. From the console, `/wallet ah` prints the first eight listings.
- The six-row chest: 28-slot grid, sort (37), info (40), previous/back (45),
  all/mine (47), balance or buy/cancel (49), next (53); listing view with the
  item at 13, seller 20, price 22, status 24, id 31.
- Automatic delivery of purchases and returns every `guiRefreshTicks`, expiry
  sweep every 1200 ticks.

## 1.12.2 specifics

- **Registered through Wallet's subcommand API** (`WalletApi.registerSubcommand("ah", …)`)
  because 1.12.2 has no Brigadier tree to merge into.
- **Item format** `nbt_1_12_2`: gzip-compressed `ItemStack.writeToNBT` (includes
  Forge capability data), read back with a 16 MiB NBT size limit. Other versions'
  formats are refused rather than mis-decoded.
- **The chest needs no client mod.** The server sends a vanilla
  `minecraft:container` window with 54 slots — the same packet a large chest
  sends. Every click is refused server-side and the whole window is resent, so
  the client's predicted pickup snaps back; a left-click on the top 54 slots is
  read as a button press. Shift-clicks, drags, number keys, drops and
  double-clicks do nothing.
- Icons use 1.12 items (stained glass pane meta 7/5, skull meta 3, etc.), with
  names and lore as legacy formatted strings.
