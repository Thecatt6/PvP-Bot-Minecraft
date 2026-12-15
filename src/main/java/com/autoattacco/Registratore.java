package com.autoattacco;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BowItem;

/**
 * Registra come giochi: a ogni tick scrive una riga CSV con le osservazioni del tick prima
 * e tutto quello che hai fatto dopo: tasti, ogni clic (anche a vuoto), tenute, cambio slot,
 * movimento del mouse, colpi andati a segno.
 *
 * Funziona su qualsiasi server (salva solo sul tuo PC). I file finiscono in .minecraft/autoattacco/dati/
 */
public final class Registratore {
	private Registratore() {
	}

	/** Colonne extra (x_): non entrano nella rete, servono per statistiche e profilo di mira. */
	private static final String[] EXTRA = {"clic_sinistro", "clic_destro", "colpo", "colpo_giocatore", "altezza_colpo",
			"rotazione_max", "rilascio_arco"};

	public static Path cartellaBase() {
		return FabricLoader.getInstance().getGameDir().resolve("autoattacco");
	}

	private static BufferedWriter file;
	private static BufferedWriter fileFotogrammi;
	private static Path percorso;
	private static long righe;
	private static long inizioRegistrazioneNs, fotogrammi;
	private static final Memoria memoria = new Memoria();
	private static float[] osservazionePrima;
	private static float yawPrima, pitchPrima;

	// Eventi raccolti durante il tick
	private static int clicSinistri, clicDestri, clicButta;

	// Rifornimento dall'inventario (soup PvP): quando lo apri, quante zuppe sposti e con che ritmo
	private static Path fileRifornimenti;
	private static boolean inInventario;
	private static int tickInventario, zuppeAllApertura, zuppePrima, ultimoSpostamento;
	private static final StringBuilder intervalli = new StringBuilder();
	private static boolean colpo, colpoGiocatore;
	private static float altezzaColpo = -1;
	// Arco: quanti tick lo stavi tendendo nel tick prima (per sapere quando e come lo rilasci)
	private static int tickArcoPrima;

	public static boolean attivo() {
		return file != null;
	}

	public static long righe() {
		return righe;
	}

	/** Clic premuti in questo tick (letti all'inizio del tick, prima che Minecraft li usi). */
	public static void aggiungiClic(int sinistri, int destri, int butta) {
		clicSinistri += sinistri;
		clicDestri += destri;
		clicButta += butta;
	}

	/** Hai colpito un'entità. {@code altezza}: 0 = piedi, 1 = testa, -1 = sconosciuta. */
	public static void segnaColpo(boolean suGiocatore, float altezza) {
		colpo = true;
		colpoGiocatore |= suGiocatore;
		if (altezza >= 0) altezzaColpo = altezza;
		memoria.colpoDato();
	}

	public static String avvia() throws IOException {
		Path cartella = cartellaBase().resolve("dati");
		Files.createDirectories(cartella);
		String nome = "sessione_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".csv";
		percorso = cartella.resolve(nome);
		fileRifornimenti = cartella.resolve(nome.replace(".csv", ".rifornimenti.txt"));
		inInventario = false;
		file = Files.newBufferedWriter(percorso, StandardCharsets.UTF_8);

		file.write(intestazione());
		inizioRegistrazioneNs = System.nanoTime();
		fotogrammi = 0;
		try {
			Path cartellaFotogrammi = cartella.resolve("fotogrammi");
			Files.createDirectories(cartellaFotogrammi);
			Path percorsoFotogrammi = cartellaFotogrammi.resolve(nome);
			fileFotogrammi = Files.newBufferedWriter(percorsoFotogrammi, StandardCharsets.UTF_8);
			fileFotogrammi.write("tick,frame,tempo_ns,yaw_delta,pitch_delta,smooth_camera\n");
		} catch (IOException e) {
			chiudiFotogrammi();
			AutoAttaccoClient.LOG.warn("Impossibile creare il CSV dei movimenti del mouse", e);
		}

		righe = 0;
		osservazionePrima = null;
		memoria.azzera();
		azzeraEventi();
		return nome;
	}

	public static void ferma() {
		if (file == null) return;
		try {
			file.close();
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Errore chiudendo {}", percorso, e);
		}
		file = null;
		chiudiFotogrammi();
	}

	/** Registra il movimento effettivo del mouse, separato dal CSV a 20 Hz usato per l'addestramento. */
	public static void registraFotogramma(float deltaYaw, float deltaPitch, boolean smoothCamera) {
		if (file == null || fileFotogrammi == null || osservazionePrima == null) return;
		try {
			long tempoNs = System.nanoTime() - inizioRegistrazioneNs;
			fileFotogrammi.write((righe + 1) + "," + fotogrammi++ + "," + tempoNs + ","
					+ numero(deltaYaw) + "," + numero(deltaPitch) + "," + (smoothCamera ? 1 : 0) + "\n");
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("Errore scrivendo il CSV dei movimenti del mouse", e);
			chiudiFotogrammi();
		}
	}

	private static void chiudiFotogrammi() {
		if (fileFotogrammi == null) return;
		try {
			fileFotogrammi.close();
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("Errore chiudendo il CSV dei movimenti del mouse", e);
		} finally {
			fileFotogrammi = null;
		}
	}

	public static void tick(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (BotNeurale.attivo() && !BotNeurale.presoIo()) {
			// I movimenti automatici vanno in dati_bot, non nelle registrazioni usate per imitare la mano.
			osservazionePrima = null;
			memoria.azzera();
			azzeraEventi();
			tickArcoPrima = 0;
			inInventario = false;
			intervalli.setLength(0);
			return;
		}

		// Inventario aperto: segna l'apertura come azione, poi conta le zuppe che porti nella hotbar
		boolean inventarioAperto = mc.gui.screen() instanceof InventoryScreen;
		if (inventarioAperto && !inInventario) {
			if (osservazionePrima != null) {
				float[] azione = Osservazione.azioneDelGiocatore(mc, Mth.wrapDegrees(p.getYRot() - yawPrima),
						p.getXRot() - pitchPrima, clicSinistri, clicDestri, clicButta, true);
				scriviRiga(osservazionePrima, azione, new float[] {clicSinistri, clicDestri, colpo ? 1 : 0,
						colpoGiocatore ? 1 : 0, altezzaColpo, Osservazione.ROTAZIONE_MAX, 0});
			}
			inInventario = true;
			tickInventario = 0;
			ultimoSpostamento = 0;
			zuppeAllApertura = zuppePrima = zuppeInHotbar(p);
			intervalli.setLength(0);
		} else if (inventarioAperto) {
			tickInventario++;
			int ora = zuppeInHotbar(p);
			for (int k = zuppePrima; k < ora; k++) { // una voce per ogni zuppa spostata
				if (intervalli.length() > 0) intervalli.append(';');
				intervalli.append(tickInventario - ultimoSpostamento);
				ultimoSpostamento = tickInventario;
			}
			zuppePrima = ora;
		} else if (inInventario) {
			inInventario = false;
			salvaRifornimento(zuppePrima - zuppeAllApertura);
		}

		// Menu aperti, morte o spettatore: non registra e interrompe la sequenza.
		if (mc.gui.screen() != null || !p.isAlive() || p.isSpectator()) {
			osservazionePrima = null;
			memoria.azzera();
			azzeraEventi();
			tickArcoPrima = 0;
			return;
		}

		float yaw = p.getYRot(), pitch = p.getXRot();

		if (osservazionePrima != null) {
			boolean tendeOra = p.isUsingItem() && p.getUseItem().getItem() instanceof BowItem;
			float rilascio = (tickArcoPrima > 0 && !tendeOra) ? tickArcoPrima + 1 : 0;
			float[] azione = Osservazione.azioneDelGiocatore(mc,
					Mth.wrapDegrees(yaw - yawPrima), pitch - pitchPrima, clicSinistri, clicDestri, clicButta, false);
			scriviRiga(osservazionePrima, azione,
					new float[] {clicSinistri, clicDestri, colpo ? 1 : 0, colpoGiocatore ? 1 : 0, altezzaColpo,
							Osservazione.ROTAZIONE_MAX, rilascio});
			memoria.aggiungi(azione);
		}

		azzeraEventi();
		tickArcoPrima = (p.isUsingItem() && p.getUseItem().getItem() instanceof BowItem) ? p.getTicksUsingItem() : 0;
		memoria.tick(p);
		yawPrima = yaw;
		pitchPrima = pitch;
		osservazionePrima = Osservazione.calcola(mc, memoria);
	}

	private static int zuppeInHotbar(LocalPlayer p) {
		int n = 0;
		for (int k = 0; k < 9; k++) if (Oggetti.eZuppa(p.getInventory().getItem(k))) n++;
		return n;
	}

	/** Una riga per ogni volta che apri l'inventario: durata,zuppe spostate,intervalli (separati da ;). */
	private static void salvaRifornimento(int spostate) {
		if (fileRifornimenti == null) return;
		String riga = tickInventario + "," + Math.max(0, spostate) + "," + intervalli + "\n";
		try {
			Files.writeString(fileRifornimenti, riga, StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Errore scrivendo i rifornimenti", e);
		}
	}

	private static void azzeraEventi() {
		clicSinistri = 0;
		clicDestri = 0;
		clicButta = 0;
		colpo = false;
		colpoGiocatore = false;
		altezzaColpo = -1;
	}

	/** Prima riga dei CSV (usata anche da {@link RegistroBot}, così i file hanno lo stesso formato). */
	static String intestazione() {
		StringBuilder intestazione = new StringBuilder();
		for (String n : Osservazione.NOMI) intestazione.append("o_").append(n).append(',');
		for (String n : Osservazione.NOMI_AZIONI) intestazione.append("a_").append(n).append(',');
		for (int k = 0; k < EXTRA.length; k++) {
			intestazione.append("x_").append(EXTRA[k]).append(k + 1 < EXTRA.length ? ',' : '\n');
		}
		return intestazione.toString();
	}

	/** Una riga dei CSV: osservazioni, azioni, colonne extra. */
	static String riga(float[] oss, float[] az, float[] extra) {
		StringBuilder sb = new StringBuilder(oss.length * 3);
		for (float v : oss) sb.append(numero(v)).append(',');
		for (float v : az) sb.append(numero(v)).append(',');
		for (int k = 0; k < extra.length; k++) sb.append(numero(extra[k])).append(k + 1 < extra.length ? ',' : '\n');
		return sb.toString();
	}

	private static void scriviRiga(float[] oss, float[] az, float[] extra) {
		try {
			file.write(riga(oss, az, extra));
			righe++;
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Errore scrivendo il dataset", e);
			ferma();
		}
	}

	private static String numero(float v) {
		if (v == 0f) return "0";
		if (v == 1f) return "1";
		if (v == Math.rint(v) && Math.abs(v) < 1000) return Integer.toString((int) v);
		return String.format(Locale.ROOT, "%.4f", v);
	}
}
