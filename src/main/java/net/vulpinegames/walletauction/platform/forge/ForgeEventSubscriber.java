package net.vulpinegames.walletauction.platform.forge;

//? forge {

/*import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.command.AuctionCommands;

@Mod.EventBusSubscriber
public class ForgeEventSubscriber {
	@SubscribeEvent
	public static void onRegisterCommands(RegisterCommandsEvent event) {
		AuctionCommands.register(event.getDispatcher());
	}

	@SubscribeEvent
	public static void onServerStarted(ServerStartedEvent event) {
		WalletAuction.onServerStarted(event.getServer(), FMLPaths.CONFIGDIR.get());
	}

	@SubscribeEvent
	public static void onServerStopping(ServerStoppingEvent event) {
		WalletAuction.onServerStopping(event.getServer());
	}

	@SubscribeEvent
	public static void onServerTick(TickEvent.ServerTickEvent event) {
		if (event.phase == TickEvent.Phase.END) WalletAuction.onServerTick();
	}
}
*///?}
