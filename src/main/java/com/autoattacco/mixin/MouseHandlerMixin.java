package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.autoattacco.BotNeurale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;

/**
 * Rotazione fluida del bot: a ogni fotogramma, nel punto in cui il gioco gira la visuale con il mouse vero,
 * il bot fa la sua parte di rotazione (vedi BotNeurale.rotazioneFotogramma).
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
	@Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
	private void autoattacco$rotazioneFluida(CallbackInfo ci) {
		BotNeurale.rotazioneFotogramma(Minecraft.getInstance());
	}
}
