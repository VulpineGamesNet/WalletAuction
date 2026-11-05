package net.vulpinegames.walletauction.item;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;

/**
 * Items are stored as gzip-compressed 1.12.2 item NBT (ItemStack.writeToNBT,
 * including Forge capability data). The format tag differs from the modern
 * builds ("nbt_1_20_1", "components_1_21_1"), so a listing created on one
 * version is never decoded as another; decode refuses unknown formats.
 */
public final class ItemCodec {
	public static final String FORMAT = "nbt_1_12_2";
	private static final long MAX_NBT_BYTES = 16_777_216L;

	private ItemCodec() {}

	public static String itemId(ItemStack stack) {
		ResourceLocation key = stack.getItem().getRegistryName();
		return key == null ? "minecraft:air" : key.toString();
	}

	public static byte[] encode(ItemStack stack) throws IOException {
		if (stack.isEmpty()) throw new IOException("Empty item stack");
		NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		CompressedStreamTools.writeCompressed(tag, output);
		return output.toByteArray();
	}

	public static ItemStack decode(String format, byte[] bytes) throws IOException {
		if (!FORMAT.equals(format)) throw new IOException("Unsupported item format: " + format);
		NBTTagCompound tag;
		try (DataInputStream input = new DataInputStream(new BufferedInputStream(
			new GZIPInputStream(new ByteArrayInputStream(bytes))))) {
			tag = CompressedStreamTools.read(input, new NBTSizeTracker(MAX_NBT_BYTES));
		}
		ItemStack stack = new ItemStack(tag);
		if (stack.isEmpty()) throw new IOException("Item could not be decoded");
		return stack;
	}

	public static boolean sameItem(ItemStack left, ItemStack right) {
		return ItemStack.areItemsEqual(left, right) && ItemStack.areItemStackTagsEqual(left, right);
	}
}
