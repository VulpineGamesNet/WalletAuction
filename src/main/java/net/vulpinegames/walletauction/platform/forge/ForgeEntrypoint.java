package net.vulpinegames.walletauction.platform.forge;

//? forge {

/*import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkConstants;
import net.vulpinegames.walletauction.WalletAuction;

@Mod(WalletAuction.MOD_ID)
public class ForgeEntrypoint {
	public ForgeEntrypoint() {
		ModLoadingContext.get().registerExtensionPoint(IExtensionPoint.DisplayTest.class,
			() -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (version, fromServer) -> true));
		WalletAuction.onInitialize();
	}
}
*///?}
