package com.autoattacco;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

/** Un'intenzione di attacco valida al prossimo controllo dei tasti del gioco. */
final class ClicDuello {
	private record Intento(LocalPlayer giocatore, Player bersaglio, int slot, int tick) {}
	record Misure(int intenti, int clicEmessi, int mirinoPerso) {}

	private static Intento inAttesa;
	private static int intenti, clicEmessi, mirinoPerso;

	private ClicDuello() {}

	static void prenota(LocalPlayer giocatore, Player bersaglio, int slot) {
		inAttesa = new Intento(giocatore, bersaglio, slot, giocatore.tickCount);
		intenti++;
	}

	static int provaClic(Minecraft mc) {
		Intento intento = inAttesa;
		inAttesa = null;
		LocalPlayer p = mc.player;
		if (intento == null || p != intento.giocatore() || p.tickCount != intento.tick()
				|| !p.isAlive() || p.isSpectator() || p.isUsingItem() || p.isHandsBusy()
				|| p.getInventory().getSelectedSlot() != intento.slot()
				|| mc.gui.screen() != null || !CombattimentoClassico.mondoPrivato(mc)
				|| !Impostazioni.soloRegole() || !Impostazioni.combattimento18()
				|| AutoAttaccoClient.cambioControlloInAttesa()
				|| AutoAttaccoClient.clicPremuto(mc.options.keyAttack)) return -1;
		// Vanilla legge i tasti numerici prima di keyAttack e potrebbe cambiare l'arma.
		for (KeyMapping tastoSlot : mc.options.keyHotbarSlots) {
			if (AutoAttaccoClient.clicPremuto(tastoSlot)) return -1;
		}
		if (!(mc.hitResult instanceof EntityHitResult hit) || hit.getEntity() != intento.bersaglio()
				|| !Bersagli.giocatoreValido(mc, intento.bersaglio())) {
			mirinoPerso++;
			return -1;
		}
		if (mc.missTime > 0) return -1;
		KeyMapping.click(KeyMappingHelper.getBoundKeyOf(mc.options.keyAttack));
		clicEmessi++;
		return intento.slot();
	}

	static void annulla() {
		inAttesa = null;
	}

	static void azzera() {
		annulla();
		intenti = clicEmessi = mirinoPerso = 0;
	}

	static Misure misure() {
		return new Misure(intenti, clicEmessi, mirinoPerso);
	}
}
