package net.vulpinegames.walletauction.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
//? if >1.20.1 {
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.ItemLore;
//?} else {
/*import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
*///?}

final class GuiItems {
	private GuiItems() {}

	static ItemStack button(Item item, String name, String... lines) {
		ItemStack stack = new ItemStack(item);
		//? if >1.20.1 {
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(ChatFormatting.GOLD));
		//?} else {
		/*stack.setHoverName(Component.literal(name).withStyle(ChatFormatting.GOLD));
		*///?}
		return withLore(stack, lines);
	}

	static ItemStack withLore(ItemStack original, String... lines) {
		ItemStack stack = original.copy();
		//? if >1.20.1 {
		List<Component> lore = new ArrayList<>(stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines());
		for (String line : lines) lore.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		//?} else {
		/*CompoundTag display = stack.getOrCreateTagElement("display");
		ListTag lore = display.getList("Lore", 8);
		for (String line : lines) {
			lore.add(StringTag.valueOf(Component.Serializer.toJson(Component.literal(line).withStyle(ChatFormatting.GRAY))));
		}
		display.put("Lore", lore);
		*///?}
		return stack;
	}
}
