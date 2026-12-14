package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.autoattacco.BotNeurale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;

/** In singleplayer il menu di pausa ferma il mondo: se il bot deve continuare a giocare, niente pausa. */
@Mixin(Gui.class)
public abstract class GuiMixin {
	@Inject(method = "isPausing", at = @At("HEAD"), cancellable = true)
	private void autoattacco$nientePausa(CallbackInfoReturnable<Boolean> cir) {
		if (BotNeurale.giocaConMenu(Minecraft.getInstance())) cir.setReturnValue(false);
	}
}
