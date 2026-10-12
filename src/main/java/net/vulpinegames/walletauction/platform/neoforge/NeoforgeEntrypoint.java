package net.vulpinegames.walletauction.platform.neoforge;

//? neoforge {

import net.neoforged.fml.common.Mod;
import net.vulpinegames.walletauction.WalletAuction;

@Mod(WalletAuction.MOD_ID)
public class NeoforgeEntrypoint {
	public NeoforgeEntrypoint() {
		WalletAuction.onInitialize();
	}
}
//?}
