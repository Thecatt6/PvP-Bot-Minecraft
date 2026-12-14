package com.autoattacco;

import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.EggItem;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.item.ThrowablePotionItem;

/**
 * Riconosce che tipo di oggetto è (spada, canna, arco...). Così il bot impara
 * "prendo la canna" e non "prendo lo slot 2": funziona anche se sposti gli oggetti.
 */
public final class Oggetti {
	private Oggetti() {
	}

	public static final String[] CATEGORIE = {"vuoto", "spada", "ascia", "pala", "canna", "arco", "lancio",
			"perla", "pozione", "zuppa", "ciotola", "cibo", "scudo", "blocco", "altro"};

	public static final int VUOTO = 0, SPADA = 1, ASCIA = 2, PALA = 3, CANNA = 4, ARCO = 5, LANCIO = 6,
			PERLA = 7, POZIONE = 8, ZUPPA = 9, CIOTOLA = 10, CIBO = 11, SCUDO = 12, BLOCCO = 13, ALTRO = 14;

	public static int categoria(ItemStack stack) {
		if (stack.isEmpty()) return VUOTO;
		Item item = stack.getItem();
		if (stack.is(ItemTags.SWORDS)) return SPADA;
		if (stack.is(ItemTags.AXES)) return ASCIA;
		if (stack.is(ItemTags.SHOVELS)) return PALA;
		if (item instanceof FishingRodItem) return CANNA;
		if (item instanceof BowItem || item instanceof CrossbowItem) return ARCO;
		if (item instanceof SnowballItem || item instanceof EggItem) return LANCIO; // palle di neve, uova
		if (item instanceof EnderpearlItem) return PERLA;
		if (item instanceof PotionItem || item instanceof ThrowablePotionItem) return POZIONE;
		if (eZuppa(stack)) return ZUPPA;
		if (item == Items.BOWL) return CIOTOLA;
		if (stack.has(DataComponents.FOOD)) return CIBO;
		if (item instanceof ShieldItem) return SCUDO;
		if (item instanceof BlockItem) return BLOCCO;
		return ALTRO;
	}

	/** Zuppa di funghi, di conigli, di barbabietole o sospetta (soup PvP). */
	public static boolean eZuppa(ItemStack stack) {
		Item item = stack.getItem();
		return item == Items.MUSHROOM_STEW || item == Items.RABBIT_STEW || item == Items.BEETROOT_SOUP
				|| item == Items.SUSPICIOUS_STEW;
	}

	/** Spada, ascia o mano vuota: armi da corpo a corpo, dove si usa il profilo di mira. */
	public static boolean daMischia(ItemStack stack) {
		int c = categoria(stack);
		return c == SPADA || c == ASCIA || c == VUOTO;
	}
}
