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
	@Unique private float autoattacco$yawPrimaFiltro;
	@Unique private float autoattacco$pitchPrimaFiltro;
	@Unique private boolean autoattacco$campionaFiltro;
	@Unique private boolean autoattacco$ripristinaFiltro;

	@Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
	private void autoattacco$rotazioneFluida(CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		autoattacco$registraFotogramma = false;
		MouseHandler mouse = (MouseHandler) (Object) this;
		BotNeurale.rotazioneFotogramma(mc, mouse.isMouseGrabbed() && mc.isWindowActive());

		LocalPlayer player = mc.player;
		// Non registrare la mira prodotta dal bot come se fosse movimento manuale. Le correzioni G restano registrabili.
		if (!Registratore.attivo() || (BotNeurale.attivo() && !BotNeurale.presoIo())
				|| player == null || !player.isAlive() || player.isSpectator()
				|| mc.gui.screen() != null) return;
		autoattacco$yawPrima = player.getYRot();
		autoattacco$pitchPrima = player.getXRot();
		autoattacco$smoothCamera = mc.options.smoothCamera;
		autoattacco$registraFotogramma = true;
	}

	@Inject(method = "turnPlayer", at = @At("HEAD"))
	private void autoattacco$usaFiltroSmoothCamera(double deltaTempo, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		autoattacco$ripristinaFiltro = false;
		LocalPlayer player = mc.player;
		autoattacco$campionaFiltro = mc.options.smoothCamera && player != null
				&& BotNeurale.campionatoreRotazioneAttivo();
		if (autoattacco$campionaFiltro) {
			autoattacco$yawPrimaFiltro = player.getYRot();
			autoattacco$pitchPrimaFiltro = player.getXRot();
		}
		autoattacco$ripristinaFiltro = BotNeurale.aggiungiDeltaSmoothCamera(
				(MouseHandlerAccessor) (Object) this, mc, deltaTempo);
	}

	@Inject(method = "turnPlayer", at = @At("RETURN"))
	private void autoattacco$campionaFiltroSmoothCamera(double deltaTempo, CallbackInfo ci) {
		if (autoattacco$ripristinaFiltro) {
			autoattacco$ripristinaFiltro = false;
			BotNeurale.ripristinaStatoSmoothCamera((MouseHandlerAccessor) (Object) this);
		}
		if (!autoattacco$campionaFiltro) return;
		autoattacco$campionaFiltro = false;
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) return;
		BotNeurale.campionaRotazioneFotogramma(Mth.wrapDegrees(player.getYRot() - autoattacco$yawPrimaFiltro),
				player.getXRot() - autoattacco$pitchPrimaFiltro);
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
