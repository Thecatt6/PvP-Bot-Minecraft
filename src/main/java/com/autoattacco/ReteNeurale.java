package com.autoattacco;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * La rete neurale del bot, caricata dal file modello.json prodotto da allena.py.
 * Può essere a strati densi (modelli vecchi) o con memoria (GRU): in quel caso si porta dietro
 * uno stato da un tick all'altro, quindi {@link #calcola} va chiamato una volta per tick, in ordine.
 * Fa solo il calcolo in avanti, niente allenamento.
 */
public final class ReteNeurale {
	private final float[] media;
	private final float[] dev;
	private final List<float[][]> pesi = new ArrayList<>();
	private final List<float[]> bias = new ArrayList<>();
	private final List<String> attivazioni = new ArrayList<>();
	/** La parte con memoria, o null se la rete è solo a strati densi. */
	private final Gru gru;
	/** Altre reti (allenamenti diversi) di cui fare la media delle decisioni; la "mano" resta della prima. */
	private final List<ReteNeurale> altre = new ArrayList<>();
	public final String[] nomiIngresso;
	public final String[] nomiUscita;
	/** Gradi per tick a cui corrisponde una rotazione 1.0 nel modello (30 nei modelli vecchi). */
	public final float rotazioneMax;
	/**
	 * Mira "come la tua mano": dove iniziano nelle uscite il "mouse fermo" e le miscele di gaussiane
	 * (una per asse) da cui estrarre la rotazione. -1 se il modello non le ha (modelli vecchi).
	 */
	public final int mdnInizio;
	public final int mdnK;
	/** Quanto variare i movimenti (calibrato da valuta.py) e quanto "decisa" è la scelta del tipo di movimento. */
	public final float temperaturaDev, temperaturaPesi;
	/** Correzione (calibrata da valuta.py) su quanto spesso il mouse resta fermo. */
	public final float spostamentoFermo;
	/**
	 * Quanto dell'errore di mira verso il bersaglio aggiungere a ogni tick alla rotazione della rete,
	 * per asse (calibrato da valuta.py --calibra-mira perché il bot sbagli quanto te). 0 = nessuna correzione.
	 */
	public final float correzioneMiraOriz, correzioneMiraVert;
	/** Come sopra ma verso l'avversario visibile oltre i 6 blocchi (canna, inseguimento). 0 = nessuna. */
	public final float correzioneMiraLontano;
	/**
	 * Per ogni tasto si/no: probabilità (calibrata da valuta.py) che al tick dopo resti com'era invece di
	 * essere riscelto. Così il bot tiene premuto W come te invece di premerlo a scatti. Tutti 0 nei modelli vecchi.
	 */
	public final float[] persistenzaTasti = new float[Osservazione.AZIONI_SI_NO];
	/** Probabilità (calibrata da valuta.py) che lo slot resti quello del tick prima. 0 nei modelli vecchi. */
	public final float persistenzaSlot;
	/** Spostamento del logit del clic sinistro (valuta.py --calibra-clic): il bot clicca quanto te. 0 = nessuno. */
	public final float spostamentoClic;
	/**
	 * Sopra questa vita (frazione 0-1 della vita massima) di solito non mangi (soglia di allena.py): il bot non
	 * prende e non mangia il cibo (mele d'oro). -1 se il modello non lo sa (modelli vecchi): nessun limite.
	 */
	public final float vitaMaxMangiare;
	/**
	 * Ingressi che la rete non ha mai visto in allenamento (tasti, clic e slot dei tick prima): prima di ogni
	 * calcolo valgono il valore medio. Se la rete li vedesse imparerebbe "rifaccio quello che ho appena fatto"
	 * e in partita si bloccherebbe (sempre indietro, strafe da un lato solo, niente clic). Vuoto nei modelli vecchi.
	 */
	private final int[] nascosti;
	/** I tuoi limiti di rotazione (gradi) su 1, 10, 20 e 100 tick, per asse; null se il modello non li ha. */
	public final java.util.Map<String, Float> limitiRotazione;
	/** Il tuo profilo di mira contro i mob (calcolato da allena.py), o null se manca. */
	public final ProfiloMira profilo;
	/** Il tuo profilo di mira contro i giocatori, o null se non hai registrato abbastanza PvP. */
	public final ProfiloMira profiloPvp;
	/** Come usi l'arco, o null se non hai registrato abbastanza tiri. */
	public final ProfiloArco profiloArco;
	/** Come miri con palle di neve/uova (senza carica), o null. */
	public final ProfiloArco profiloLancio;
	/** Come miri il blocco sotto l'avversario nello spleef, o null. */
	public final ProfiloArco profiloPala;
	/** Come ricarichi le zuppe dall'inventario (soup PvP), o null. */
	public final ProfiloRifornimento profiloRifornimento;

	/**
	 * Rifornimento: dopo quanto inizi a spostare zuppe, ogni quanto le sposti, quanto aspetti
	 * prima di chiudere e quante ne sposti di solito. Tutto in tick, preso dalle tue registrazioni.
	 */
	public record ProfiloRifornimento(int[] ritardiIniziali, int[] intervalli, int[] attesaChiusura, int[] zuppe) {
		private static int a(int[] v) {
			return v[java.util.concurrent.ThreadLocalRandom.current().nextInt(v.length)];
		}

		public int ritardoIniziale() {
			return a(ritardiIniziali);
		}

		public int intervallo() {
			return a(intervalli);
		}

		public int chiusura() {
			return a(attesaChiusura);
		}

		public int quante() {
			return a(zuppe);
		}
	}

	/**
	 * Come tiri con l'arco: quanto correggi la mira verso il punto giusto, quanto sbagli di solito
	 * quando rilasci (spostamento in gradi rispetto al punto perfetto) e dopo quanti tick rilasci.
	 */
	public record ProfiloArco(float guadagnoOriz, float guadagnoVert, float velMaxOriz, float velMaxVert,
			float rumoreOriz, float rumoreVert, float scartoOriz, float scartoVert, int[] rilasci, boolean anticipa) {
		public int estraiRilascio() {
			return rilasci[java.util.concurrent.ThreadLocalRandom.current().nextInt(rilasci.length)];
		}
	}

	/** Come miri tu: quanto velocemente correggi, quanto al massimo giri, dove colpisci. */
	public record ProfiloMira(float guadagnoOriz, float guadagnoVert, float velMaxOriz, float velMaxVert,
			float rumoreOriz, float rumoreVert, float altezza, int[] reazioni) {
		/** Un tuo tempo di reazione (in tick), preso a caso fra quelli misurati nelle registrazioni. */
		public int estraiReazione() {
			return reazioni[java.util.concurrent.ThreadLocalRandom.current().nextInt(reazioni.length)];
		}
	}

	private ReteNeurale(JsonObject json) {
		nomiIngresso = stringhe(json.getAsJsonArray("ingressi"));
		nomiUscita = stringhe(json.getAsJsonArray("uscite"));
		rotazioneMax = json.has("rotazione_max") ? json.get("rotazione_max").getAsFloat() : 30f;
		if (json.has("mdn") && json.get("mdn").isJsonObject()) {
			mdnInizio = json.getAsJsonObject("mdn").get("inizio").getAsInt();
			mdnK = json.getAsJsonObject("mdn").get("k").getAsInt();
		} else {
			mdnInizio = -1;
			mdnK = 0;
		}
		temperaturaDev = json.has("temperatura_dev") ? json.get("temperatura_dev").getAsFloat() : 0.3f;
		temperaturaPesi = json.has("temperatura_pesi") ? json.get("temperatura_pesi").getAsFloat() : 0.6f;
		spostamentoFermo = json.has("spostamento_fermo") ? json.get("spostamento_fermo").getAsFloat() : 0f;
		correzioneMiraOriz = leggiCorrezione(json, "correzione_mira_oriz");
		correzioneMiraVert = leggiCorrezione(json, "correzione_mira_vert");
		correzioneMiraLontano = leggiCorrezione(json, "correzione_mira_lontano");
		float pSlot = 0f;
		if (json.has("persistenza_tasti") && json.get("persistenza_tasti").isJsonObject()) {
			for (var e : json.getAsJsonObject("persistenza_tasti").entrySet()) {
				if (e.getKey().equals("slot")) pSlot = Math.max(0f, Math.min(0.995f, e.getValue().getAsFloat()));
				for (int k = 0; k < Osservazione.AZIONI_SI_NO; k++) {
					if (Osservazione.NOMI_AZIONI[k].equals(e.getKey())) {
						persistenzaTasti[k] = Math.max(0f, Math.min(0.99f, e.getValue().getAsFloat()));
					}
				}
			}
		}
		persistenzaSlot = pSlot;
		spostamentoClic = json.has("spostamento_clic") ? json.get("spostamento_clic").getAsFloat() : 0f;
		vitaMaxMangiare = json.has("profilo_mangiare") && json.get("profilo_mangiare").isJsonObject()
				? json.getAsJsonObject("profilo_mangiare").get("vita_max").getAsFloat() : -1f;
		if (json.has("limiti_rotazione") && json.get("limiti_rotazione").isJsonObject()) {
			limitiRotazione = new java.util.HashMap<>();
			for (var e : json.getAsJsonObject("limiti_rotazione").entrySet()) {
				limitiRotazione.put(e.getKey(), e.getValue().getAsFloat());
			}
		} else {
			limitiRotazione = null;
		}
		media = vettore(json.getAsJsonArray("media"));
		dev = vettore(json.getAsJsonArray("dev"));
		nascosti = leggiNascosti(json, nomiIngresso);
		profilo = leggiProfilo(json, "profilo_mira");
		profiloPvp = leggiProfilo(json, "profilo_mira_pvp");
		profiloArco = leggiProfiloArco(json, "profilo_arco", true);
		profiloLancio = leggiProfiloArco(json, "profilo_lancio", false);
		profiloPala = leggiProfiloArco(json, "profilo_pala", false);
		profiloRifornimento = leggiRifornimento(json);
		gru = leggiPesi(json);
		if (json.has("altre_reti") && json.get("altre_reti").isJsonArray()) {
			for (var r : json.getAsJsonArray("altre_reti")) {
				altre.add(new ReteNeurale(media, dev, r.getAsJsonObject()));
			}
		}
	}

	/** Costruttore per le reti "altre": stessi ingressi normalizzati, solo i pesi diversi. */
	private ReteNeurale(float[] media, float[] dev, JsonObject pesiJson) {
		this.media = media;
		this.dev = dev;
		this.nomiIngresso = null;
		this.nomiUscita = null;
		this.profilo = null;
		this.profiloPvp = null;
		this.profiloArco = null;
		this.profiloLancio = null;
		this.profiloPala = null;
		this.profiloRifornimento = null;
		this.rotazioneMax = 0;
		this.mdnInizio = -1;
		this.mdnK = 0;
		this.temperaturaDev = 0;
		this.temperaturaPesi = 0;
		this.spostamentoFermo = 0;
		this.correzioneMiraOriz = 0;
		this.correzioneMiraVert = 0;
		this.correzioneMiraLontano = 0;
		this.limitiRotazione = null;
		this.persistenzaSlot = 0f;
		this.spostamentoClic = 0f;
		this.vitaMaxMangiare = -1f;
		this.nascosti = new int[0];
		this.gru = leggiPesi(pesiJson);
	}

	/** Legge "gru" (rete con memoria) se c'è, altrimenti gli strati densi. */
	private Gru leggiPesi(JsonObject json) {
		if (json.has("gru") && json.get("gru").isJsonObject()) return new Gru(json.getAsJsonObject("gru"));
		if (!json.has("strati") || !json.get("strati").isJsonArray()) {
			throw new IllegalArgumentException("nel modello non ci sono né \"strati\" né \"gru\"");
		}
		leggiStrati(json.getAsJsonArray("strati"));
		return null;
	}

	/** true se la rete ha memoria (GRU). */
	public boolean haMemoria() {
		return gru != null;
	}

	/**
	 * Svuota la memoria della GRU (anche delle reti "altre"), come all'inizio di una registrazione.
	 * Da chiamare quando il filo del gioco si interrompe: accensione del bot, morte, cambio mondo.
	 */
	public void azzeraMemoria() {
		if (gru != null) gru.azzera();
		for (ReteNeurale r : altre) r.azzeraMemoria();
	}

	/**
	 * Rete con memoria, stesse formule di torch.nn.GRU (porte in ordine r, z, n):
	 * a = relu(W_ing x); h = GRU(a, h); uscita = W_fin relu(W_misto [a, h]).
	 */
	static final class Gru { // usata anche da ReteMira
		private final int h;
		private final float[][] wIng, wIh, wHh, wMisto, wFin;
		private final float[] bIng, bIh, bHh, bMisto, bFin;
		private float[] stato;

		Gru(JsonObject j) {
			h = j.get("nascosti").getAsInt();
			JsonObject ing = j.getAsJsonObject("ingresso"), misto = j.getAsJsonObject("misto"),
					fin = j.getAsJsonObject("finale");
			wIng = matrice(ing.getAsJsonArray("pesi"));
			bIng = vettore(ing.getAsJsonArray("bias"));
			wIh = matrice(j.getAsJsonArray("pesi_ingresso"));
			wHh = matrice(j.getAsJsonArray("pesi_stato"));
			bIh = vettore(j.getAsJsonArray("bias_ingresso"));
			bHh = vettore(j.getAsJsonArray("bias_stato"));
			wMisto = matrice(misto.getAsJsonArray("pesi"));
			bMisto = vettore(misto.getAsJsonArray("bias"));
			wFin = matrice(fin.getAsJsonArray("pesi"));
			bFin = vettore(fin.getAsJsonArray("bias"));
			if (wIh.length != 3 * h || wHh.length != 3 * h || wHh[0].length != h || wMisto[0].length != 2 * h) {
				throw new IllegalArgumentException("dimensioni della GRU sbagliate nel modello");
			}
			azzera();
		}

		void azzera() {
			stato = new float[h];
		}

		/** x già normalizzato. Aggiorna la memoria e restituisce le uscite. */
		float[] avanti(float[] x) {
			float[] a = denso(wIng, bIng, x, true);
			float[] gi = denso(wIh, bIh, a, false);
			float[] gh = denso(wHh, bHh, stato, false);
			float[] nuovo = new float[h];
			for (int j = 0; j < h; j++) {
				float r = sigmoide(gi[j] + gh[j]);
				float z = sigmoide(gi[h + j] + gh[h + j]);
				float n = (float) Math.tanh(gi[2 * h + j] + r * gh[2 * h + j]);
				nuovo[j] = (1f - z) * n + z * stato[j];
			}
			stato = nuovo;
			float[] am = new float[2 * h];
			System.arraycopy(a, 0, am, 0, h);
			System.arraycopy(nuovo, 0, am, h, h);
			return denso(wFin, bFin, denso(wMisto, bMisto, am, true), false);
		}

		private static float sigmoide(float v) {
			return (float) (1.0 / (1.0 + Math.exp(-v)));
		}

		private static float[] denso(float[][] w, float[] b, float[] x, boolean relu) {
			float[] y = new float[w.length];
			for (int o = 0; o < w.length; o++) {
				float somma = b[o];
				float[] riga = w[o];
				for (int i = 0; i < riga.length; i++) somma += riga[i] * x[i];
				y[o] = relu ? Math.max(0f, somma) : somma;
			}
			return y;
		}

		private static float[][] matrice(JsonArray righe) {
			float[][] w = new float[righe.size()][];
			for (int r = 0; r < w.length; r++) w[r] = vettore(righe.get(r).getAsJsonArray());
			return w;
		}
	}

	private void leggiStrati(JsonArray strati) {
		for (var el : strati) {
			JsonObject s = el.getAsJsonObject();
			JsonArray righe = s.getAsJsonArray("pesi");
			float[][] w = new float[righe.size()][];
			for (int r = 0; r < w.length; r++) w[r] = vettore(righe.get(r).getAsJsonArray());
			pesi.add(w);
			bias.add(vettore(s.getAsJsonArray("bias")));
			attivazioni.add(s.get("attivazione").getAsString());
		}
	}

	public static ReteNeurale carica(Path file) throws IOException {
		try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			return new ReteNeurale(JsonParser.parseReader(r).getAsJsonObject());
		}
	}

	/**
	 * Estrae una rotazione (gradi per tick) come farebbe la tua mano: prima decide se il mouse resta
	 * fermo, poi per ogni asse sceglie un "tipo di movimento" (piccolo, normale, scatto) e un valore.
	 * Restituisce null se il modello non ha questa parte.
	 */
	public float[] estraiRotazione(float[] uscita, java.util.Random rnd) {
		return estraiRotazione(uscita, rnd, false);
	}

	/** Come sopra; con {@code maiFermo} il mouse non resta mai fermo (sceglie sempre un movimento). */
	public float[] estraiRotazione(float[] uscita, java.util.Random rnd, boolean maiFermo) {
		if (mdnInizio < 0) return null;
		double pFermo = 1.0 / (1.0 + Math.exp(-(uscita[mdnInizio] + spostamentoFermo)));
		if (!maiFermo && rnd.nextDouble() < pFermo) return new float[] {0f, 0f};
		float[] r = new float[2];
		for (int asse = 0; asse < 2; asse++) {
			int base = mdnInizio + 1 + asse * 3 * mdnK;
			double max = Double.NEGATIVE_INFINITY;
			for (int k = 0; k < mdnK; k++) max = Math.max(max, uscita[base + k] / temperaturaPesi);
			double[] p = new double[mdnK];
			double somma = 0;
			for (int k = 0; k < mdnK; k++) {
				p[k] = Math.exp(uscita[base + k] / temperaturaPesi - max);
				somma += p[k];
			}
			double u = rnd.nextDouble() * somma;
			int scelto = mdnK - 1;
			for (int k = 0; k < mdnK; k++) {
				u -= p[k];
				if (u <= 0) {
					scelto = k;
					break;
				}
			}
			double media = uscita[base + mdnK + scelto];
			double dev = Math.exp(Math.max(-7, Math.min(1, uscita[base + 2 * mdnK + scelto]))) * temperaturaDev;
			r[asse] = (float) (Math.max(-1, Math.min(1, media + dev * rnd.nextGaussian())) * rotazioneMax);
		}
		return r;
	}

	/**
	 * Restituisce le uscite grezze della rete (logit per i pulsanti, valori per le rotazioni).
	 * Con la GRU aggiorna anche la memoria: una chiamata per tick.
	 */
	public float[] calcola(float[] ingresso) {
		if (nascosti.length > 0) {
			ingresso = ingresso.clone(); // le osservazioni vere restano per diario e registrazioni
			for (int i : nascosti) ingresso[i] = media[i];
		}
		float[] y = calcolaSingola(ingresso);
		if (!altre.isEmpty()) {
			int n = mdnInizio >= 0 ? mdnInizio : y.length;
			for (ReteNeurale r : altre) {
				float[] z = r.calcolaSingola(ingresso);
				for (int i = 0; i < n; i++) y[i] += z[i];
			}
			for (int i = 0; i < n; i++) y[i] /= (altre.size() + 1);
		}
		return y;
	}

	private float[] calcolaSingola(float[] ingresso) {
		float[] x = new float[ingresso.length];
		for (int i = 0; i < x.length; i++) x[i] = (ingresso[i] - media[i]) / dev[i];
		if (gru != null) return gru.avanti(x);

		for (int s = 0; s < pesi.size(); s++) {
			float[][] w = pesi.get(s); // [uscite][ingressi], come in PyTorch
			float[] b = bias.get(s);
			float[] y = new float[w.length];
			for (int o = 0; o < w.length; o++) {
				float somma = b[o];
				float[] riga = w[o];
				for (int i = 0; i < riga.length; i++) somma += riga[i] * x[i];
				y[o] = switch (attivazioni.get(s)) {
					case "relu" -> Math.max(0f, somma);
					case "tanh" -> (float) Math.tanh(somma);
					default -> somma;
				};
			}
			x = y;
		}
		return x;
	}

	private static ProfiloMira leggiProfilo(JsonObject json, String chiave) {
		if (!json.has(chiave) || !json.get(chiave).isJsonObject()) return null;
		JsonObject m = json.getAsJsonObject(chiave);
		return new ProfiloMira(m.get("guadagno_oriz").getAsFloat(), m.get("guadagno_vert").getAsFloat(),
				m.get("vel_max_oriz").getAsFloat(), m.get("vel_max_vert").getAsFloat(),
				m.get("rumore_oriz").getAsFloat(), m.get("rumore_vert").getAsFloat(),
				m.get("altezza").getAsFloat(), reazioni(m));
	}

	private static ProfiloArco leggiProfiloArco(JsonObject json, String chiave, boolean servonoRilasci) {
		if (!json.has(chiave) || !json.get(chiave).isJsonObject()) return null;
		JsonObject m = json.getAsJsonObject(chiave);
		JsonArray a = m.has("rilasci") ? m.getAsJsonArray("rilasci") : new JsonArray();
		int[] r = new int[a.size()];
		for (int i = 0; i < r.length; i++) r[i] = Math.max(3, a.get(i).getAsInt());
		if (r.length == 0) {
			if (servonoRilasci) return null;
			r = new int[] {0};
		}
		return new ProfiloArco(m.get("guadagno_oriz").getAsFloat(), m.get("guadagno_vert").getAsFloat(),
				m.get("vel_max_oriz").getAsFloat(), m.get("vel_max_vert").getAsFloat(),
				m.get("rumore_oriz").getAsFloat(), m.get("rumore_vert").getAsFloat(),
				m.get("scarto_oriz").getAsFloat(), m.get("scarto_vert").getAsFloat(), r,
				m.has("anticipa") && m.get("anticipa").getAsBoolean());
	}

	private static ProfiloRifornimento leggiRifornimento(JsonObject json) {
		if (!json.has("profilo_rifornimento") || !json.get("profilo_rifornimento").isJsonObject()) return null;
		JsonObject m = json.getAsJsonObject("profilo_rifornimento");
		int[][] v = new int[4][];
		String[] chiavi = {"ritardi_iniziali", "intervalli", "attesa_chiusura", "zuppe"};
		for (int k = 0; k < 4; k++) {
			JsonArray a = m.getAsJsonArray(chiavi[k]);
			if (a == null || a.isEmpty()) return null;
			v[k] = new int[a.size()];
			for (int i = 0; i < a.size(); i++) v[k][i] = Math.max(k == 3 ? 1 : 1, a.get(i).getAsInt());
		}
		return new ProfiloRifornimento(v[0], v[1], v[2], v[3]);
	}

	/** I tuoi tempi di reazione misurati; se mancano, 4-6 tick (200-300 ms), tipico di una persona. */
	private static int[] reazioni(JsonObject m) {
		if (!m.has("reazioni") || !m.get("reazioni").isJsonArray() || m.getAsJsonArray("reazioni").isEmpty()) {
			return new int[] {4, 5, 5, 6};
		}
		JsonArray a = m.getAsJsonArray("reazioni");
		int[] r = new int[a.size()];
		for (int i = 0; i < r.length; i++) r[i] = Math.max(0, a.get(i).getAsInt());
		return r;
	}

	/** Posizioni degli "ingressi_nascosti" del modello (nomi sconosciuti ignorati). */
	private static int[] leggiNascosti(JsonObject json, String[] nomi) {
		if (!json.has("ingressi_nascosti") || !json.get("ingressi_nascosti").isJsonArray()) return new int[0];
		java.util.Map<String, Integer> pos = new java.util.HashMap<>();
		for (int i = 0; i < nomi.length; i++) pos.put(nomi[i], i);
		List<Integer> trovati = new ArrayList<>();
		for (var e : json.getAsJsonArray("ingressi_nascosti")) {
			Integer i = pos.get(e.getAsString());
			if (i != null) trovati.add(i);
		}
		return trovati.stream().mapToInt(Integer::intValue).toArray();
	}

	private static float leggiCorrezione(JsonObject json, String chiave) {
		return json.has(chiave) ? Math.max(0f, Math.min(0.6f, json.get(chiave).getAsFloat())) : 0f;
	}

	private static float[] vettore(JsonArray a) {
		float[] v = new float[a.size()];
		for (int i = 0; i < v.length; i++) v[i] = a.get(i).getAsFloat();
		return v;
	}

	private static String[] stringhe(JsonArray a) {
		String[] v = new String[a.size()];
		for (int i = 0; i < v.length; i++) v[i] = a.get(i).getAsString();
		return v;
	}
}
