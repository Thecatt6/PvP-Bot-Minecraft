package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.KeyMapping;

/**
 * Permette di leggere quante volte un tasto è stato premuto dall'ultimo tick
 * (prima che Minecraft "consumi" i clic). Serve a registrare i clic veri, CPS compresi.
 */
@Mixin(KeyMapping.class)
public interface KeyMappingAccessor {
	@Accessor("clickCount")
	int autoattacco$getClickCount();
}
