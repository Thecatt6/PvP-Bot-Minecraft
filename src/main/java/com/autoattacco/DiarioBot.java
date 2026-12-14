package com.autoattacco;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import net.minecraft.client.player.LocalPlayer;

/**
 * Diario del bot: mentre il bot gioca, scrive a ogni tick cosa vede e cosa decide
 * (vita, avversario, slot, voglia di mangiare, inclinazione dello sguardo, chi decide la mira
 * (rete, arco, lancio...), tasti premuti...). Serve a capire
 * perché in partita fa o non fa una cosa. I file vanno in .minecraft/autoattacco/diario_bot/
 */
public final class DiarioBot {
	private DiarioBot() {
	}

	private static BufferedWriter file;
	private static long tick;
	private record Riga(StringBuilder testo, int posizioneClic) {}
	private static Riga inAttesa;

	public static void apri() {
		chiudi();
		try {
			Path cartella = Registratore.cartellaBase().resolve("diario_bot");
			Files.createDirectories(cartella);
			String nome = "bot_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".csv";
			file = Files.newBufferedWriter(cartella.resolve(nome), StandardCharsets.UTF_8);
			file.write("tick,vita,fame,avversario,distanza,vita_avversario,tick_da_colpo,in_mano,slot,slot_cibo,"
					+ "p_tieni_destro,p_clic_destro,p_clic_sinistro,conferma_mangia,mangia_tick,usa_oggetto,tick_uso,"
					+ "tieni_destro,clic_sinistro,inclinazione,fonte_mira,arco_teso,"
					+ "avanti,indietro,sinistra,destra,salto,scatto,accovacciato,tieni_sinistro,"
					+ "errore_oriz,errore_vert,gira_oriz,gira_vert,clic_destro,canna_lanciata\n");
			tick = 0;
		} catch (IOException e) {
			AutoAttaccoClient.LOG.error("Impossibile aprire il diario del bot", e);
			file = null;
		}
	}

	public static void chiudi() {
		if (file == null) return;
		try (BufferedWriter uscita = file) {
			scriviInAttesa(uscita);
		} catch (IOException ignored) {
		}
		file = null;
	}

	static void segnaClicInAttesa() {
		if (inAttesa != null) inAttesa.testo().setCharAt(inAttesa.posizioneClic(), '1');
	}

	private static void scriviInAttesa(BufferedWriter uscita) throws IOException {
		Riga riga = inAttesa;
		inAttesa = null;
		if (riga != null) uscita.write(riga.testo().toString());
	}

	/** Una riga per tick. */
	public static void scrivi(LocalPlayer p, float[] oss, float[] uscita, float[] azione, int confermaMangia,
			int mangiaTick, String fonteMira) {
		if (file == null) return;
		try {
			scriviInAttesa(file);
		} catch (IOException e) {
			chiudi();
			return;
		}
		tick++;
		int idx = java.util.Arrays.asList(Osservazione.NOMI).indexOf("giocatore0_presente");
		boolean avv = oss[idx] > 0.5f;
		float dist = oss[idx + 4] * (float) Osservazione.RAGGIO_GIOCATORI;
		float vitaAvv = oss[idx + 10] * 20f;
		int slot = p.getInventory().getSelectedSlot();
		int slotCibo = -1;
		for (int s = 0; s < 9; s++) {
			if (Oggetti.categoria(p.getInventory().getItem(s)) == Oggetti.CIBO) {
				slotCibo = s;
				break;
			}
		}
		StringBuilder sb = new StringBuilder();
		sb.append(tick).append(',')
				.append(f(p.getHealth())).append(',')
				.append(p.getFoodData().getFoodLevel()).append(',')
				.append(avv ? 1 : 0).append(',')
				.append(avv ? f(dist) : "").append(',')
				.append(avv ? f(vitaAvv) : "").append(',')
				.append(f(oss[java.util.Arrays.asList(Osservazione.NOMI).indexOf("tick_da_colpo_ricevuto")] * 20)).append(',')
				.append(Oggetti.CATEGORIE[Oggetti.categoria(p.getMainHandItem())]).append(',')
				.append(slot).append(',')
				.append(slotCibo).append(',')
				.append(f(sig(uscita[Osservazione.TIENI_DESTRO]))).append(',')
				.append(f(sig(uscita[Osservazione.CLIC_DESTRO]))).append(',')
				.append(f(sig(uscita[Osservazione.CLIC_SINISTRO]))).append(',')
				.append(confermaMangia).append(',')
				.append(mangiaTick).append(',')
				.append(p.isUsingItem() ? 1 : 0).append(',')
				.append(p.isUsingItem() ? p.getTicksUsingItem() : 0).append(',')
				.append((int) azione[Osservazione.TIENI_DESTRO]).append(',');
		int posizioneClic = sb.length();
		sb.append((int) azione[Osservazione.CLIC_SINISTRO]).append(',')
				.append(f(p.getXRot())).append(',')
				.append(fonteMira).append(',')
				.append(p.isUsingItem() && p.getUseItem().getItem() instanceof net.minecraft.world.item.BowItem ? 1 : 0);
		for (int k : new int[] {Osservazione.AVANTI, Osservazione.INDIETRO, Osservazione.SINISTRA, Osservazione.DESTRA,
				Osservazione.SALTO, Osservazione.SCATTO, Osservazione.ACCOVACCIATO, Osservazione.TIENI_SINISTRO}) {
			sb.append(',').append((int) azione[k]);
		}
		// Mira: errore verso il bersaglio più vicino al mirino (gradi, vuoto se non c'è) e rotazione fatta
		int ib = java.util.Arrays.asList(Osservazione.NOMI).indexOf("bersaglio_presente");
		boolean b = ib >= 0 && oss[ib] > 0.5f;
		sb.append(',').append(b ? f(oss[ib + 1] * 180f) : "")
				.append(',').append(b ? f(oss[ib + 2] * 90f) : "")
				.append(',').append(f(azione[Osservazione.GIRA_ORIZ] * Osservazione.ROTAZIONE_MAX))
				.append(',').append(f(azione[Osservazione.GIRA_VERT] * Osservazione.ROTAZIONE_MAX));
		// Canna: il clic destro fatto davvero in questo tick (lancio o ritiro) e se l'amo è in acqua/aria
		int ic = java.util.Arrays.asList(Osservazione.NOMI).indexOf("canna_lanciata");
		sb.append(',').append((int) azione[Osservazione.CLIC_DESTRO])
				.append(',').append(ic >= 0 && oss[ic] > 0.5f ? 1 : 0);
		sb.append('\n');
		inAttesa = new Riga(sb, posizioneClic);
	}

	private static float sig(float x) {
		return (float) (1.0 / (1.0 + Math.exp(-x)));
	}

	private static String f(float v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}
}
