package com.autoattacco;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Scelte del menu (shift destro), salvate in .minecraft/autoattacco/impostazioni.properties.
 */
public final class Impostazioni {
	private Impostazioni() {}

	/** Come gioca il bot. */
	public enum Modalita {
		RETE_E_REGOLE("Rete + regole"),
		SOLO_RETE("Solo rete"),
		/** Regole ottimali del PvP 1.8.9 per tasti, clic, slot, canna e cibo: la rete sceglie solo la mira. */
		SOLO_REGOLE("Regole ottimali (rete = mira)"),
		/** Ogni tasto è una media fra la rete e le regole ottimali, con lo slider Somiglianza. */
		MISTA("Rete + ottimali");

		public final String nome;

		Modalita(String nome) {
			this.nome = nome;
		}
	}

	private static Modalita modalita = Modalita.RETE_E_REGOLE;
	private static boolean combattimento18 = true;
	private static boolean caricate = false;

	public static Modalita modalita() {
		carica();
		return modalita;
	}

	/** true se le regole di tattica (RegolePvP) sono accese. */
	public static boolean regoleAttive() {
		return modalita() == Modalita.RETE_E_REGOLE;
	}

	/** true se il bot gioca solo con le regole ottimali (RegoleOttimali) e la rete fa solo la mira. */
	public static boolean soloRegole() {
		return modalita() == Modalita.SOLO_REGOLE;
	}

	/** true se ogni tasto è una media fra rete e regole ottimali (slider Somiglianza). */
	public static boolean mista() {
		return modalita() == Modalita.MISTA;
	}

	/** true = combattimento 1.8 (clic a raffica), false = moderno (clic solo con la ricarica quasi piena). */
	public static boolean combattimento18() {
		carica();
		return combattimento18;
	}

	public static void cambiaModalita() {
		Modalita[] tutte = Modalita.values();
		modalita = tutte[(modalita().ordinal() + 1) % tutte.length];
		salva();
	}

	/** Modalità successiva (verso = 1) o precedente (verso = -1), per la schermata. */
	public static void cambiaModalita(int verso) {
		Modalita[] tutte = Modalita.values();
		modalita = tutte[Math.floorMod(modalita().ordinal() + verso, tutte.length)];
		salva();
	}

	public static void cambiaCombattimento() {
		combattimento18 = !combattimento18();
		salva();
	}

	private static Path file() {
		return FabricLoader.getInstance().getGameDir().resolve("autoattacco").resolve("impostazioni.properties");
	}

	private static void carica() {
		if (caricate) return;
		caricate = true;
		Path f = file();
		if (!Files.exists(f)) return;
		Properties p = new Properties();
		try (Reader r = Files.newBufferedReader(f)) {
			p.load(r);
			modalita = Modalita.valueOf(p.getProperty("modalita", modalita.name()));
			combattimento18 = Boolean.parseBoolean(p.getProperty("combattimento18", "true"));
		} catch (IOException | IllegalArgumentException e) {
			AutoAttaccoClient.LOG.warn("Impostazioni non lette, uso quelle di base: {}", e.toString());
		}
	}

	private static void salva() {
		Properties p = new Properties();
		p.setProperty("modalita", modalita.name());
		p.setProperty("combattimento18", Boolean.toString(combattimento18));
		try {
			Files.createDirectories(file().getParent());
			try (Writer w = Files.newBufferedWriter(file())) {
				p.store(w, "Scelte del menu del bot (shift destro)");
			}
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("Impostazioni non salvate: {}", e.toString());
		}
	}
}
