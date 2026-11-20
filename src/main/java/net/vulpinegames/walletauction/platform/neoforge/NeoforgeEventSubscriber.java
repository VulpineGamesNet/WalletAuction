package net.vulpinegames.walletauction.platform.neoforge;

//? neoforge {

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.vulpinegames.walletauction.WalletAuction;
import net.vulpinegames.walletauction.command.AuctionCommands;

@EventBusSubscriber
public class NeoforgeEventSubscriber {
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
	public static void onServerTick(ServerTickEvent.Post event) {
		WalletAuction.onServerTick();
	}

	@SubscribeEvent
	public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
		if (event.getEntity() instanceof ServerPlayer player) WalletAuction.onPlayerLogin(player);
	}
}
//?}
