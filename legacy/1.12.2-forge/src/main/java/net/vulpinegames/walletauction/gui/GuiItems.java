package net.vulpinegames.walletauction.gui;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/**
 * Menu icons. 1.12.2 stores display names and lore as legacy section-sign
 * strings; a colour code resets the default italic styling.
 */
final class GuiItems {
	private GuiItems() {}

	static ItemStack grayPane() { return new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 7); }
	static ItemStack limePane() { return new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 5); }
	static ItemStack playerHead() { return new ItemStack(Items.SKULL, 1, 3); }
	static ItemStack hopper() { return new ItemStack(Blocks.HOPPER); }
	static ItemStack chest() { return new ItemStack(Blocks.CHEST); }
	static ItemStack enderChest() { return new ItemStack(Blocks.ENDER_CHEST); }
	static ItemStack barrier() { return new ItemStack(Blocks.BARRIER); }
	static ItemStack arrow() { return new ItemStack(Items.ARROW); }
	static ItemStack paper() { return new ItemStack(Items.PAPER); }
	static ItemStack emerald() { return new ItemStack(Items.EMERALD); }
	static ItemStack goldIngot() { return new ItemStack(Items.GOLD_INGOT); }
	static ItemStack clock() { return new ItemStack(Items.CLOCK); }

	static boolean isBarrier(ItemStack stack) {
		return !stack.isEmpty() && stack.getItem() == barrier().getItem();
	}

	static ItemStack button(ItemStack base, String name, String... lines) {
		ItemStack stack = base.copy();
		stack.setStackDisplayName("§r§6" + name);
		return withLore(stack, lines);
	}

	static ItemStack withLore(ItemStack original, String... lines) {
		ItemStack stack = original.copy();
		if (lines.length == 0) return stack;
		NBTTagCompound display = stack.getOrCreateSubCompound("display");
		NBTTagList lore = display.getTagList("Lore", 8);
		for (String line : lines) lore.appendTag(new NBTTagString("§r§7" + line));
		display.setTag("Lore", lore);
		return stack;
	}
}
