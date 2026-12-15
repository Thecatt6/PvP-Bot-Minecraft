package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.autoattacco.BotNeurale;
import com.autoattacco.Registratore;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Rotazione fluida del bot: a ogni fotogramma, nel punto in cui il gioco gira la visuale con il mouse vero,
 * il bot fa la sua parte di rotazione (vedi BotNeurale.rotazioneFotogramma).
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
	@Unique private float autoattacco$yawPrima;
	@Unique private float autoattacco$pitchPrima;
	@Unique private boolean autoattacco$registraFotogramma;
	@Unique private boolean autoattacco$smoothCamera;

	@Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
	private void autoattacco$rotazioneFluida(CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		autoattacco$registraFotogramma = false;
		BotNeurale.rotazioneFotogramma(mc);

		LocalPlayer player = mc.player;
		if (!Registratore.attivo() || player == null || !player.isAlive() || player.isSpectator()
				|| mc.gui.screen() != null) return;
		autoattacco$yawPrima = player.getYRot();
		autoattacco$pitchPrima = player.getXRot();
		autoattacco$smoothCamera = mc.options.smoothCamera;
		autoattacco$registraFotogramma = true;
	}

	@Inject(method = "handleAccumulatedMovement", at = @At("RETURN"))
	private void autoattacco$registraRotazione(CallbackInfo ci) {
		if (!autoattacco$registraFotogramma) return;
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null || !player.isAlive() || player.isSpectator()) return;
		Registratore.registraFotogramma(Mth.wrapDegrees(player.getYRot() - autoattacco$yawPrima),
				player.getXRot() - autoattacco$pitchPrima, autoattacco$smoothCamera);
	}
}
