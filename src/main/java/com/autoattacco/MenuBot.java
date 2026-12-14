package com.autoattacco;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Menu del bot (shift destro): accendere/spegnere il bot, scegliere la modalità e il tipo di combattimento.
 */
public class MenuBot extends Screen {
	public MenuBot() {
		super(Component.literal("Bot Minecraft"));
	}

	@Override
	protected void init() {
		int x = this.width / 2 - 110;
		int y = this.height / 2 - 60;
		addRenderableWidget(new StringWidget(x, y, 220, 20, this.title, this.font));
		addRenderableWidget(Button.builder(testoBot(), b -> {
			AutoAttaccoClient.alternaBot(Minecraft.getInstance());
			b.setMessage(testoBot());
		}).bounds(x, y + 25, 220, 20).build());
		addRenderableWidget(Button.builder(testoModalita(), b -> {
			Impostazioni.cambiaModalita();
			b.setMessage(testoModalita());
		}).bounds(x, y + 50, 220, 20).build());
		addRenderableWidget(Button.builder(testoCombattimento(), b -> {
			Impostazioni.cambiaCombattimento();
			b.setMessage(testoCombattimento());
		}).bounds(x, y + 75, 220, 20).build());
		// Numeri delle regole ottimali: file regole_ottimali.properties (si ricarica anche da solo quando lo salvi)
		addRenderableWidget(Button.builder(Component.literal("Apri regole"), b -> {
			ConfigRegole.apri();
		}).bounds(x, y + 100, 108, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Ricarica regole"), b -> {
			String msg = ConfigRegole.carica();
			if (Minecraft.getInstance().player != null) {
				Minecraft.getInstance().player.sendOverlayMessage(Component.literal(msg));
			}
		}).bounds(x + 112, y + 100, 108, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Fatto"), b -> onClose())
				.bounds(x, y + 130, 220, 20).build());
	}

	private static Component testoBot() {
		return Component.literal("Bot: " + (BotNeurale.attivo() ? "§aACCESO" : "§cSPENTO"));
	}

	private static Component testoModalita() {
		return Component.literal("Modalità: " + Impostazioni.modalita().nome);
	}

	private static Component testoCombattimento() {
		return Component.literal("Combattimento: " + (Impostazioni.combattimento18()
				? "1.8 (clic a raffica)" : "moderno (aspetta la ricarica)"));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
