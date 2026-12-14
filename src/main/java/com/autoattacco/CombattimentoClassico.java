package com.autoattacco;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

/** Ricarica istantanea e conferma dei colpi per il mondo privato in modalità 1.8. */
final class CombattimentoClassico {
	private static final Identifier ID = Identifier.fromNamespaceAndPath("autoattacco", "ricarica_classica");
	private static final AttributeModifier VELOCITA = new AttributeModifier(ID, 1024, AttributeModifier.Operation.ADD_VALUE);
	private record Sessione(IntegratedServer server, UUID giocatore) {}
	private record Colpo(Sessione sessione, UUID bersaglio) {}

	private static volatile Sessione richiesta;
	private static final AtomicReference<Colpo> colpo = new AtomicReference<>();
	// Letto e modificato solo dal thread del server.
	private static IntegratedServer serverModificato;

	private CombattimentoClassico() {}

	static void registra() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (!(server instanceof IntegratedServer integrato)) return;
			Sessione sessione = richiesta;
			boolean attivo = sessione != null && sessione.server() == integrato && !integrato.isPublished();
			if (!attivo && serverModificato != integrato) return;
			for (ServerPlayer giocatore : integrato.getPlayerList().getPlayers()) {
				AttributeInstance velocita = giocatore.getAttribute(Attributes.ATTACK_SPEED);
				if (velocita == null) continue;
				if (attivo) {
					if (velocita.getModifier(ID) == null) velocita.addTransientModifier(VELOCITA);
				} else {
					velocita.removeModifier(ID);
				}
			}
			serverModificato = attivo ? integrato : null;
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			if (serverModificato == server) serverModificato = null;
			Sessione sessione = richiesta;
			if (sessione != null && sessione.server() == server) ferma();
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register((bersaglio, fonte, dannoBase, danno, bloccato) -> {
			Sessione sessione = richiesta;
			if (sessione != null && danno > 0 && !bloccato && fonte.is(DamageTypes.PLAYER_ATTACK)
					&& bersaglio instanceof ServerPlayer
					&& bersaglio.level() instanceof ServerLevel livello && livello.getServer() == sessione.server()
					&& fonte.getEntity() instanceof ServerPlayer autore && fonte.getDirectEntity() == autore
					&& autore.getUUID().equals(sessione.giocatore())) {
				colpo.set(new Colpo(sessione, bersaglio.getUUID()));
			}
		});
	}

	/** Solo il tuo mondo in singleplayer, non aperto in LAN: è l'unico posto in cui questa classe cambia le regole. */
	static boolean mondoPrivato(Minecraft mc) {
		IntegratedServer server = mc.getSingleplayerServer();
		return server != null && !server.isPublished();
	}

	static void aggiorna(Minecraft mc) {
		if (!Impostazioni.combattimento18() || mc.player == null || !mondoPrivato(mc)) {
			ferma();
			return;
		}
		IntegratedServer server = mc.getSingleplayerServer();
		UUID giocatore = mc.player.getUUID();
		Sessione prima = richiesta;
		if (prima == null || prima.server() != server || !prima.giocatore().equals(giocatore)) {
			colpo.set(null);
			richiesta = new Sessione(server, giocatore);
		}
	}

	static void ferma() {
		richiesta = null;
		colpo.set(null);
	}

	static boolean consumaColpo(Player bersaglio) {
		Colpo evento = colpo.getAndSet(null);
		return bersaglio != null && evento != null && evento.sessione() == richiesta
				&& evento.bersaglio().equals(bersaglio.getUUID());
	}
}
