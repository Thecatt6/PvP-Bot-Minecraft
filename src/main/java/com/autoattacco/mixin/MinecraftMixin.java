package com.autoattacco.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.autoattacco.BotNeurale;

import net.minecraft.client.Minecraft;

/**
 * Bot con il menu di pausa aperto: Minecraft gestisce clic e tasti (attacco, usa, butta...) solo senza schermate
 * aperte. Se il bot deve continuare a giocare (BotNeurale.giocaConMenu), li gestisce lo stesso, come senza menu.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow
	public int missTime;

	@Shadow
	private void handleKeybinds() {
	}

	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void autoattacco$clicDuello(CallbackInfo ci) {
		BotNeurale.clicDuelloPrimaDeiTasti((Minecraft) (Object) this);
	}

	@Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;tick()V", shift = At.Shift.AFTER))
	private void autoattacco$tastiConMenu(CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		if (!BotNeurale.giocaConMenu(mc)) return;
		// con una schermata aperta il gioco tiene missTime a 10000 (niente attacchi): come senza menu, si azzera
		missTime = 0;
		handleKeybinds();
	}
}
