package com.autoattacco;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.util.Mth;

/**
 * Rete solo mira (mira.json, allenata da allena_mira.py): impara SOLO come muovi il mouse.
 *
 * A differenza della rete grande riceve il movimento come dato: la tua velocità e i tasti di questo tick, che in gioco
 * decidono le regole. Così la mira resta tua qualunque cosa facciano le regole (la rete grande, allenata con tasti e
 * mira insieme, lì oscillava).
 *
 * Ingressi: nomi "o:..." (osservazioni, vedi Osservazione.NOMI) e "a:..." (tasti di questo tick, Osservazione.NOMI_AZIONI).
 * Uscita: [fermo, pesi k, medie k x 2, logdev k x 2]: una miscela di gaussiane per il giro orizzontale e verticale
 * insieme (una componente sceglie tutti e due gli assi) e la probabilità che il mouse resti fermo.
 * La GRU è la stessa della rete grande (ReteNeurale.Gru).
 */
public final class ReteMira {
	/** Ingressi calcolati: dove sta il mirino sul corpo del bersaglio (stessa formula di mira_comune.derivati). */
	public static final List<String> DERIVATI = List.of("altezza_mirino", "lato_mirino", "dentro_hitbox", "moto_oriz", "moto_vert");
	private static final int PUNTI_PROFILO_FOTOGRAMMI = 17;
	private static final int I_BERSAGLIO = Arrays.asList(Osservazione.NOMI).indexOf("bersaglio_presente");
	private static final int I_PRIMA_O = Arrays.asList(Osservazione.NOMI).indexOf("prima1_gira_orizzontale");
	private static final int I_PRIMA_V = Arrays.asList(Osservazione.NOMI).indexOf("prima1_gira_verticale");
	/** Errore verso il bersaglio del tick prima (per il movimento del bersaglio, come in mira_comune.derivati). */
	private double eoPrima, evPrima;
	private boolean presentePrima;
	private final boolean[] daTasti, daDerivati;
	private final int[] indice;
	private final float[] media, dev;
	private final int k;
	private final float rotazioneMax, temperaturaPesi, temperaturaDev, spostamentoFermo;
	private final float[][] profiloGenerale = new float[2][];
	private final float[][] profiloNormale = new float[2][];
	private final float[][] profiloSmoothCamera = new float[2][];
	private final ReteNeurale.Gru gru;

	private ReteMira(JsonObject j) {
		if (!j.has("tipo") || !"rete_mira".equals(j.get("tipo").getAsString())) {
			throw new IllegalArgumentException("non è una rete della mira (allena_mira.py)");
		}
		JsonArray nomi = j.getAsJsonArray("ingressi");
		int n = nomi.size();
		daTasti = new boolean[n];
		daDerivati = new boolean[n];
		indice = new int[n];
		List<String> oss = Arrays.asList(Osservazione.NOMI);
		List<String> az = Arrays.asList(Osservazione.NOMI_AZIONI);
		for (int i = 0; i < n; i++) {
			String s = nomi.get(i).getAsString();
			daTasti[i] = s.startsWith("a:");
			daDerivati[i] = s.startsWith("d:");
			indice[i] = (daDerivati[i] ? DERIVATI : daTasti[i] ? az : oss).indexOf(s.substring(2));
			if (indice[i] < 0) {
				throw new IllegalArgumentException("ingresso sconosciuto " + s + ": allenata con un'altra versione della mod");
			}
		}
		media = vettore(j.getAsJsonArray("media"));
		dev = vettore(j.getAsJsonArray("dev"));
		if (media.length != n || dev.length != n) throw new IllegalArgumentException("media/dev della lunghezza sbagliata");
		k = j.get("k").getAsInt();
		rotazioneMax = j.get("rotazione_max").getAsFloat();
		if (rotazioneMax != Osservazione.ROTAZIONE_MAX) throw new IllegalArgumentException("rotazione max diversa: riallena");
		temperaturaPesi = j.has("temperatura_pesi") ? j.get("temperatura_pesi").getAsFloat() : 1f;
		temperaturaDev = j.has("temperatura_dev") ? j.get("temperatura_dev").getAsFloat() : 1f;
		spostamentoFermo = j.has("spostamento_fermo") ? j.get("spostamento_fermo").getAsFloat() : 0f;
		if (j.has("profilo_fotogrammi")) {
			JsonObject profilo = j.getAsJsonObject("profilo_fotogrammi");
			if (profilo.has("yaw") || profilo.has("pitch")) leggiProfiloFotogrammi(profilo, profiloGenerale);
			if (profilo.has("generale")) leggiProfiloFotogrammi(profilo.getAsJsonObject("generale"), profiloGenerale);
			if (profilo.has("normale")) leggiProfiloFotogrammi(profilo.getAsJsonObject("normale"), profiloNormale);
			if (profilo.has("smooth_camera")) {
				leggiProfiloFotogrammi(profilo.getAsJsonObject("smooth_camera"), profiloSmoothCamera);
			}
		}
		gru = new ReteNeurale.Gru(j.getAsJsonObject("gru"));
		// Prova: i primi tick di una partita con le uscite calcolate da PyTorch. Se non vengono uguali i pesi sono
		// stati letti male: meglio non usarla che mirare a caso.
		if (j.has("prova")) {
			JsonArray xs = j.getAsJsonObject("prova").getAsJsonArray("ingressi");
			JsonArray ys = j.getAsJsonObject("prova").getAsJsonArray("uscite");
			float peggiore = 0f;
			for (int t = 0; t < xs.size(); t++) {
				float[] x = vettore(xs.get(t).getAsJsonArray());
				for (int i = 0; i < n; i++) x[i] = (x[i] - media[i]) / dev[i];
				float[] y = gru.avanti(x);
				float[] atteso = vettore(ys.get(t).getAsJsonArray());
				if (y.length != 1 + 5 * k || atteso.length != y.length) {
					throw new IllegalArgumentException("uscite della lunghezza sbagliata");
				}
				for (int o = 0; o < y.length; o++) peggiore = Math.max(peggiore, Math.abs(y[o] - atteso[o]));
			}
			if (peggiore > 2e-3f) throw new IllegalArgumentException("prova non superata (differenza " + peggiore + ")");
		}
		gru.azzera();
	}

	/**
	 * Dove sta il mirino sul corpo del bersaglio: {altezza (0 piedi, 1 testa), lato (in larghezze, + = destra),
	 * 1 se dentro la hitbox}. Dalle osservazioni del bersaglio nel mirino (presente, errore oriz/180, errore
	 * vert/90, distanza/6) e dalla sua hitbox vera: così con un mob più alto o più basso la rete vede comunque
	 * "sto mirando al busto" o "alla testa".
	 */
	public static float[] derivati(float[] oss, int idxBersaglio, double altezza, double larghezza) {
		float[] d = new float[5];
		if (idxBersaglio < 0 || oss[idxBersaglio] < 0.5f || altezza <= 0 || larghezza <= 0) return d;
		double eo = Math.max(-89, Math.min(89, oss[idxBersaglio + 1] * 180.0));
		double ev = Math.max(-89, Math.min(89, oss[idxBersaglio + 2] * 90.0));
		double dist = oss[idxBersaglio + 3] * Bersagli.RAGGIO_MIRA + larghezza / 2;
		double y = Math.max(-1, Math.min(2, 0.5 + dist * Math.tan(Math.toRadians(ev)) / altezza));
		double x = Math.max(-3, Math.min(3, -dist * Math.tan(Math.toRadians(eo)) / larghezza));
		d[0] = (float) y;
		d[1] = (float) x;
		d[2] = Math.abs(x) <= 0.5 && y >= 0 && y <= 1 ? 1f : 0f;
		return d;
	}

	public static ReteMira carica(Path file) throws IOException {
		try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			return new ReteMira(JsonParser.parseReader(r).getAsJsonObject());
		}
	}

	/** Frazione della rotazione già avvenuta al tempo {@code t}; senza dati umani usa la curva lineare. */
	public float frazioneFotogrammi(int asse, float t, boolean smoothCamera) {
		float[] profilo = (smoothCamera ? profiloSmoothCamera : profiloNormale)[asse];
		if (profilo == null) profilo = profiloGenerale[asse];
		if (profilo == null) return t;
		double posizione = Mth.clamp(t, 0f, 1f) * (profilo.length - 1);
		int prima = (int) posizione;
		if (prima >= profilo.length - 1) return profilo[profilo.length - 1];
		return Mth.lerp((float) (posizione - prima), profilo[prima], profilo[prima + 1]);
	}

	private static void leggiProfiloFotogrammi(JsonObject json, float[][] destinazione) {
		String[] assi = {"yaw", "pitch"};
		for (int asse = 0; asse < assi.length; asse++) {
			String nome = assi[asse];
			if (!json.has(nome)) continue;
			float[] valori = vettore(json.getAsJsonArray(nome));
			if (valori.length != PUNTI_PROFILO_FOTOGRAMMI || Math.abs(valori[0]) > 0.001f
					|| Math.abs(valori[valori.length - 1] - 1f) > 0.001f) {
				throw new IllegalArgumentException("profilo fotogrammi " + nome + " non valido");
			}
			float prima = 0f;
			for (float valore : valori) {
				if (!Float.isFinite(valore) || valore < prima || valore < 0f || valore > 1f) {
					throw new IllegalArgumentException("profilo fotogrammi " + nome + " non monotono");
				}
				prima = valore;
			}
			destinazione[asse] = valori;
		}
	}

	/** Svuota la memoria (accensione, morte). */
	public void azzera() {
		gru.azzera();
		presentePrima = false;
	}

	/**
	 * Un tick: osservazioni e tasti già decisi in questo tick (dalle regole o dalla rete grande). Aggiorna la memoria:
	 * va chiamata a ogni tick, anche quando la mira la decide qualcos'altro (arco, lanci), per non perdere il filo.
	 */
	public float[] passo(float[] oss, float[] azione, float[] derivati) {
		// Movimento del bersaglio nel tick prima (al netto del tuo giro), in decine di gradi
		boolean pres = derivati != null && I_BERSAGLIO >= 0 && oss[I_BERSAGLIO] > 0.5f;
		if (pres) {
			double eo = Math.max(-89, Math.min(89, oss[I_BERSAGLIO + 1] * 180.0));
			double ev = Math.max(-89, Math.min(89, oss[I_BERSAGLIO + 2] * 90.0));
			if (presentePrima && derivati.length >= 5 && I_PRIMA_O >= 0 && I_PRIMA_V >= 0) {
				derivati[3] = (float) Math.max(-2, Math.min(2, (eo - eoPrima + oss[I_PRIMA_O] * 60.0) / 10.0));
				derivati[4] = (float) Math.max(-2, Math.min(2, (ev - evPrima + oss[I_PRIMA_V] * 60.0) / 10.0));
			}
			eoPrima = eo;
			evPrima = ev;
		}
		presentePrima = pres;
		float[] x = new float[indice.length];
		for (int i = 0; i < x.length; i++) {
			float v = daDerivati[i] ? (derivati != null ? derivati[indice[i]] : 0f) : daTasti[i] ? azione[indice[i]] : oss[indice[i]];
			x[i] = (v - media[i]) / dev[i];
		}
		return gru.avanti(x);
	}

	/**
	 * Estrae un giro {orizzontale, verticale} in gradi come la tua mano: prima se il mouse resta fermo, poi un tipo
	 * di movimento (una componente, uguale per i due assi) e il valore. {@code scalaDev} = variabilità (1 = come te).
	 */
	public float[] estrai(float[] u, Random rnd, float scalaDev) {
		double pFermo = 1.0 / (1.0 + Math.exp(-(u[0] + spostamentoFermo)));
		if (rnd.nextDouble() < pFermo) return new float[] {0f, 0f};
		double max = Double.NEGATIVE_INFINITY;
		for (int c = 0; c < k; c++) max = Math.max(max, u[1 + c] / temperaturaPesi);
		double[] p = new double[k];
		double somma = 0;
		for (int c = 0; c < k; c++) {
			p[c] = Math.exp(u[1 + c] / temperaturaPesi - max);
			somma += p[c];
		}
		double r = rnd.nextDouble() * somma;
		int scelta = k - 1;
		for (int c = 0; c < k; c++) {
			r -= p[c];
			if (r <= 0) {
				scelta = c;
				break;
			}
		}
		float[] giro = new float[2];
		for (int asse = 0; asse < 2; asse++) {
			double m = u[1 + k + 2 * scelta + asse];
			double d = Math.exp(Math.max(-5, Math.min(1, u[1 + 3 * k + 2 * scelta + asse]))) * temperaturaDev * scalaDev;
			giro[asse] = (float) (Math.max(-1, Math.min(1, m + d * rnd.nextGaussian())) * rotazioneMax);
		}
		return giro;
	}

	private static float[] vettore(JsonArray a) {
		float[] v = new float[a.size()];
		for (int i = 0; i < v.length; i++) v[i] = a.get(i).getAsFloat();
		return v;
	}
}
