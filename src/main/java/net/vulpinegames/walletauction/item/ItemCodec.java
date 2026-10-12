package net.vulpinegames.walletauction.item;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

//? if >1.20.1 {
import net.minecraft.nbt.NbtAccounter;
//?}

public final class ItemCodec {
	//? if >1.20.1 {
	public static final String FORMAT = "components_1_21_1";
	//?} else {
	/*public static final String FORMAT = "nbt_1_20_1";
	*///?}

	private ItemCodec() {}

	public static String itemId(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	public static byte[] encode(MinecraftServer server, ItemStack stack) throws IOException {
		if (stack.isEmpty()) throw new IOException("Empty item stack");
		//? if >1.20.1 {
		CompoundTag tag = (CompoundTag) stack.save(server.registryAccess());
		//?} else {
		/*CompoundTag tag = stack.save(new CompoundTag());
		*///?}
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		NbtIo.writeCompressed(tag, output);
		return output.toByteArray();
	}

	public static ItemStack decode(MinecraftServer server, String format, byte[] bytes) throws IOException {
		if (!FORMAT.equals(format)) throw new IOException("Unsupported item format: " + format);
		//? if >1.20.1 {
		CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(16_777_216));
		ItemStack stack = ItemStack.parseOptional(server.registryAccess(), tag);
		//?} else {
		/*CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(bytes));
		ItemStack stack = ItemStack.of(tag);
		*///?}
		if (stack.isEmpty()) throw new IOException("Item could not be decoded");
		return stack;
	}

	public static boolean sameItem(ItemStack left, ItemStack right) {
		//? if >1.20.1 {
		return ItemStack.isSameItemSameComponents(left, right);
		//?} else {
		/*return ItemStack.isSameItemSameTags(left, right);
		*///?}
	}
}
