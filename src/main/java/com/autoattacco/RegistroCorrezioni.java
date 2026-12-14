package com.autoattacco;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;

/**
 * Le correzioni fatte con G (un clic prendi il controllo, un altro lo ridai) mentre gioca il bot, in .minecraft/autoattacco/correzioni/.
 *
 * Un file per correzione, stesso formato delle registrazioni normali più la colonna x_correzione:
 * prima gli ultimi {@link #CONTESTO} tick in cui giocava il bot (x_correzione = 0: servono alla rete con
 * memoria per sapere come ci si è arrivati, ma non sono esempi da copiare), poi i tick in cui hai giocato
 * tu (x_correzione = 1). allena.py li legge da solo se la cartella correzioni/ sta accanto a dati/.
 */
public final class RegistroCorrezioni {
	private RegistroCorrezioni() {
	}

	/** Quanti tick di gioco del bot tenere prima di ogni correzione (60 = 3 secondi). */
	public static final int CONTESTO = 60;

	private static final ArrayDeque<String> contesto = new ArrayDeque<>();
	private static BufferedWriter file;
	private static Path percorso;
	private static int tickCorretti;
	/** Totali da quando hai acceso il bot, per il messaggio a schermo. */
	private static int correzioniFatte, tickTotali;

	/** Azzera i totali (all'accensione del bot). */
	public static void azzeraTotali() {
		correzioniFatte = tickTotali = 0;
		contesto.clear();
	}

	/** Un tick in cui ha giocato il bot: lo tiene da parte come contesto per la prossima correzione. */
	public static void contesto(float[] oss, float[] azione, float[] extra) {
		if (file != null) return;
		contesto.addLast(riga(oss, azione, extra, false));
		while (contesto.size() > CONTESTO) contesto.removeFirst();
	}

	/** Prendi il controllo: apre il file e ci scrive il contesto. */
	public static void inizia() {
		fine();
		try {
			Path cartella = Registratore.cartellaBase().resolve("correzioni");
			Files.createDirectories(cartella);
			String nome = "correzione_"
					+ LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS")) + ".csv";
			percorso = cartella.resolve(nome);
			file = Files.newBufferedWriter(percorso, StandardCharsets.UTF_8);
			String intestazione = Registratore.intestazione();
			file.write(intestazione.substring(0, intestazione.length() - 1) + ",x_correzione\n");
			for (String r : contesto) file.write(r);
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Impossibile aprire il file della correzione", e);
			chiudiFile();
		}
		contesto.clear();
		tickCorretti = 0;
	}

	/** Un tick in cui hai giocato tu. */
	public static void correzione(float[] oss, float[] azione, float[] extra) {
		if (file == null) return;
		try {
			file.write(riga(oss, azione, extra, true));
			tickCorretti++;
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Errore scrivendo la correzione", e);
			chiudiFile();
		}
	}

	/** Ridai il controllo al bot: chiude il file (e lo cancella se non hai fatto niente). */
	public static void fine() {
		if (file == null) return;
		chiudiFile();
		if (tickCorretti == 0) {
			try {
				Files.deleteIfExists(percorso);
			} catch (IOException ignored) {
			}
		} else {
			correzioniFatte++;
			tickTotali += tickCorretti;
		}
	}

	public static int tickUltima() {
		return tickCorretti;
	}

	public static int correzioniFatte() {
		return correzioniFatte;
	}

	public static int tickTotali() {
		return tickTotali;
	}

	private static void chiudiFile() {
		if (file == null) return;
		try {
			file.close();
		} catch (IOException ignored) {
		}
		file = null;
	}

	private static String riga(float[] oss, float[] azione, float[] extra, boolean tua) {
		String r = Registratore.riga(oss, azione, extra);
		return r.substring(0, r.length() - 1) + (tua ? ",1\n" : ",0\n");
	}
}
