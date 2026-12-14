package com.autoattacco;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Registra le partite del BOT nello stesso formato delle tue registrazioni (o_, a_, x_), ma nella
 * cartella .minecraft/autoattacco/dati_bot/, che allena.py non legge: servono a vedere in quali
 * situazioni il bot si "perde", non a insegnargli niente.
 *
 * Ogni riga: le osservazioni con cui il bot ha deciso, le azioni che ha fatto davvero e i colpi andati
 * a segno per effetto di quelle azioni (per questo la riga viene scritta al tick dopo, come fa
 * {@link Registratore} con le tue).
 */
public final class RegistroBot {
	private RegistroBot() {
	}

	private static BufferedWriter file;
	private static float[] ossInAttesa, azioneInAttesa;
	private static float clicDestroInAttesa;
	private static boolean colpo, colpoGiocatore;

	public static void apri() {
		chiudi();
		try {
			Path cartella = Registratore.cartellaBase().resolve("dati_bot");
			Files.createDirectories(cartella);
			String nome = "bot_sessione_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
					+ ".csv";
			file = Files.newBufferedWriter(cartella.resolve(nome), StandardCharsets.UTF_8);
			file.write(Registratore.intestazione());
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Impossibile aprire la registrazione del bot", e);
			file = null;
		}
		ossInAttesa = null;
		colpo = colpoGiocatore = false;
	}

	public static void chiudi() {
		if (file == null) return;
		scriviInAttesa();
		try {
			file.close();
		} catch (IOException ignored) {
		}
		file = null;
	}

	/** Un colpo andato a segno (del bot) dall'ultimo tick. */
	public static void segnaColpo(boolean suGiocatore) {
		colpo = true;
		colpoGiocatore |= suGiocatore;
	}

	static void segnaClicInAttesa(int slot) {
		if (ossInAttesa == null) return;
		azioneInAttesa[Osservazione.CLIC_SINISTRO] = 1;
		azioneInAttesa[Osservazione.SLOT_CLIC_INIZIO + slot] = 1;
	}

	/**
	 * Chiamato a fine tick del bot. {@code clicDestroFatto}: 1 se il clic destro è passato davvero al gioco
	 * (con l'arco in mano lo gestisce il bot a parte e qui vale 0).
	 */
	public static void tick(float[] oss, float[] azione, boolean clicDestroFatto) {
		if (file == null) return;
		scriviInAttesa();
		ossInAttesa = oss.clone();
		azioneInAttesa = azione.clone();
		clicDestroInAttesa = clicDestroFatto ? 1 : 0;
	}

	/** Scrive la riga del tick prima, con i colpi arrivati nel frattempo. */
	private static void scriviInAttesa() {
		if (ossInAttesa == null) return;
		float[] extra = {azioneInAttesa[Osservazione.CLIC_SINISTRO], clicDestroInAttesa, colpo ? 1 : 0,
				colpoGiocatore ? 1 : 0, -1, Osservazione.ROTAZIONE_MAX, 0};
		try {
			file.write(Registratore.riga(ossInAttesa, azioneInAttesa, extra));
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Errore scrivendo la registrazione del bot", e);
			try {
				file.close();
			} catch (IOException ignored) {
			}
			file = null;
		}
		ossInAttesa = null;
		colpo = colpoGiocatore = false;
	}
}
