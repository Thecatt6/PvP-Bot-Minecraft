package com.autoattacco;

import net.minecraft.util.Mth;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.fabricmc.loader.api.FabricLoader;

/**
 * I numeri delle regole ottimali, regolabili dal file .minecraft/autoattacco/regole_ottimali.properties.
 *
 * Il file si crea da solo con i valori di base e una spiegazione per ogni riga. Se lo cambi e salvi, il bot
 * lo ricarica da solo entro un secondo, anche mentre gioca. Gli stessi valori si cambiano dalla schermata del bot
 * (shift destro), che salva subito nel file.
 * Una riga cancellata torna al valore di base; un valore sbagliato viene ignorato (resta quello di base).
 */
public final class ConfigRegole {
	private ConfigRegole() {}

	// ===== Valori (quelli scritti qui sono i valori di base) =====

	// Somiglianza (modalità "Rete + ottimali"): 1 = gioca la rete come te, 0 = solo regole ottimali
	static float SOMIGLIANZA = 0.5f;

	// Rotazione fluida: la rotazione di ogni tick distribuita sui fotogrammi (vale in tutte le modalità)
	static boolean ROTAZIONE_FLUIDA = true;
	static boolean MIRA_STABILE = true;

	// Aggancio mira (solo modalità con le regole): 0 = solo la rete, 1 = solo correzione esatta
	static float AGGANCIO_MIRA = 0.55f;

	// Mira con l'aggancio: errore che si sposta piano (gradi, come il tuo) e giro massimo nel verso sbagliato
	static double DERIVA_ORIZ = 2.0, DERIVA_VERT = 2.5;
	static int DERIVA_TICK = 12;
	static double GIRO_SBAGLIATO_MAX = 2.5;

	// Inseguimento come te (aggancio), stimato dalle tue registrazioni: quanto dell'errore correggi in un tick,
	// quanto segui il movimento dell'avversario e con che ritardo, quanto sei impreciso
	static double GUADAGNO_MIRA = 0.5, GUADAGNO_MIRA_VERT = 0.22;
	static double SEGUI_MOVIMENTO = 0.80, SEGUI_MOVIMENTO_VERT = 0.10;
	static double COMPENSA_MOVIMENTO = 0.6;
	// Dove miri sul corpo (dalle tue registrazioni, parti_corpo / tara_regole): 0 = piedi, 1 = testa
	static double ALTEZZA_MIRA = 0.65, FASCIA_BASSA = 0.39, FASCIA_ALTA = 0.91;
	static double RUMORE_MIRA = 1.3, RUMORE_MIRA_VERT = 0.7, RUMORE_MIRA_X_GIRO = 0.35, RUMORE_MIRA_RHO = 0.5;
	static int[] REAZIONE_MIRA = {0, 0, 1};
	static int[] DOPO_COLPO = {1, 2};
	static float FORZA_DOPO_COLPO = 0.85f;

	// Rete solo mira (mira.json, allena_mira.py)
	static boolean USA_RETE_MIRA = true, RETE_MIRA_SEMPRE = false;
	static float AGGANCIO_RETE_MIRA = 0.5f;
	static double VARIABILITA_MIRA = 0.55;
	// Inclinazione massima della testa con la mira della rete (gradi; nelle tue registrazioni ±55-69)
	static double INCLINAZIONE_MAX = 60.0;

	// Continua con Esc: il bot gioca anche col menu di pausa o con questa schermata aperti
	static boolean GIOCA_CON_MENU = true;
	static boolean RETE_MIRA_MOB = false;
	static boolean MIRA_LIBERA = false;
	// Effetti grafici (li vedi solo tu)
	static boolean EFFETTO_PERCORSO = true, EFFETTO_RIQUADRO = true, EFFETTO_PUNTO_MIRA = true;
	static double DURATA_PERCORSO = 4.0;

	// Cosa usare
	static boolean STRAFE = true, SPRINT_RESET = true, JUMP_RESET = true, CANNA = true, CIBO = true,
			SALTI = true, HIT_SELECT = true;

	// Moderno (combattimento 1.9-1.21, spada + ascia + scudo): vale con "Combattimento: Moderno"
	static boolean CRITICI = true, SCUDO = true, ASCIA_SCUDO = true, HIT_SELECT_MODERNO = true;
	static double CARICA_MIN = 0.88, CARICA_MAX = 1.0;
	static float PROB_CRITICO = 0.6f;
	static double CRITICO_ENTRO = 3.6;
	static double SALTO_CRITICO_MIN = 0.40, SALTO_CRITICO_MAX = 0.55;
	static int[] ATTESA_CRITICO = {3, 4, 5, 6};
	static float PROB_HIT_SELECT = 0.7f;
	static int[] REAZIONE_HIT_SELECT = {0, 1, 1, 2};
	static double SCUDO_SOTTO = 0.55, SCUDO_DISTANZA = 3.6;
	static float PROB_SCUDO = 0.45f, PROB_SCUDO_CONTRO_ASCIA = 0.15f;
	static int[] DURATA_SCUDO = {6, 8, 10, 12, 14};
	static float PROB_ASCIA = 0.9f;
	static int[] REAZIONE_ASCIA = {1, 2, 2, 3, 4};
	static int[] RITORNO_SPADA = {1, 1, 2, 3};

	// Distanze (blocchi, dagli occhi alla hitbox)
	static double RAGGIO = 24.0, RAGGIO_MOB = 16.0, PORTATA = 3.0;
	static double IDEALE_MIN = 2.55, IDEALE_MAX = 2.95, VICINO_MIN = 2.0, VICINO_MAX = 2.4;
	static boolean DISTANZA_DUELLO = false;
	static boolean CLIC_SINCRONO = true;
	static double DISTANZA_STRAFE = 6.0, SALTI_MIN = 7.0, SALTI_MAX = 10.0;

	// Colpi
	static int[] HURT_CLIC = {0, 1, 1, 1, 2};
	static int[] RITARDO_CLIC = {0};
	static int[] DURATA_WTAP = {1};
	static int[] DURATA_STAP = {1};
	static int[] RITARDO_RESET = {0};
	// Abitudini (tara_regole.py le prende dalle tue registrazioni): clic in più mentre l'avversario è invulnerabile (1.8)
	static int[] CLIC_EXTRA = {0};
	static float PROB_TAP_SCAMBIATO = 0f, PROB_JUMP_RESET = 0.85f, PROB_JUMP_TARDI = 0.2f;

	// Strafe
	static int[] TRATTO = {4, 5, 6, 7, 8, 9, 10, 12, 14};
	static int[] PAUSA = {2, 3, 4};
	static float LATO_SINISTRA = 0.5f;
	static int TRATTO_MIN_COUNTER = 3;
	static float COUNTER_MIN = 3f, COUNTER_MAX = 10f;
	static float PROB_COUNTER = 0.75f, PROB_PAUSA = 0.12f, PROB_LATO_CASUALE = 0.25f;

	// Canna
	static double CANNA_MIN = 3.5, CANNA_MAX = 6.5, FINESTRA_CANNA = 0.6;
	static float ERRORE_CANNA_MIN = 5f, ERRORE_CANNA_MAX = 10f;
	static int[] ATTESA_CANNA = {6, 7, 8, 9, 10, 11};
	static int[] RICARICA_CANNA = {18, 22, 25, 28, 32, 36};
	static int[] RITARDO_LANCIO = {1, 1, 1, 2};
	static int[] RITORNO_CANNA = {0, 0, 1, 2};
	static float PROB_SALTA_CANNA = 0.15f;

	// Cibo (vita in punti: 20 = 10 cuori)
	static float MELA_MIN = 8f, MELA_MAX = 11f, ZUPPA_MIN = 11f, ZUPPA_MAX = 14f, MELA_LONTANO_IN_PIU = 4f;
	static double SICURA_MIN = 6.0, SICURA_MAX = 9.0;

	// Umano: reazioni (tick), percezione, fasi, errori. Valori generici, da tarare sulle tue registrazioni.
	static boolean REAZIONI = true, PERCEZIONE = true, FASI = true, ERRORI = false;
	static int[] REAZIONE_SALTO = {0, 1, 1, 2};
	static int[] REAZIONE_CLIC = {0};
	static int[] REAZIONE_COUNTER = {2, 3, 4, 5, 6};
	static int[] REAZIONE_BERSAGLIO = {0};
	static boolean MIRA_APERTURA = true;
	static double ERRORE_DISTANZA = 0.15, ERRORE_MIRINO_AVVERSARIO = 3.0;
	static float ERRORE_INVULNERABILITA = 0.15f;
	static int[] DURATA_FASE = {40, 60, 80, 100, 140, 200};
	static float PROB_AGGRESSIVO = 1f, PROB_PRUDENTE = 0f;
	static int COLPI_PER_AGGRESSIVO = 3;
	static double AGGRESSIVO_PIU_VICINO = 0.2, PRUDENTE_PIU_LONTANO = 0.35;
	static float PROB_SALTA_WTAP = 0f, PROB_CLIC_MANCATO = 0f, PROB_CANNA_TARDI = 0.2f;
	static double PROB_ACCOVACCIATO = 0.0;
	static int[] DURATA_ACCOVACCIATO = {3, 5, 8};
	static double STANCHEZZA_MINUTI = 5.0, STANCHEZZA_X = 1.5;

	// ===== Righe del file (e della schermata): chiave, nome, spiegazione, tipo, come leggere e scrivere =====

	/** Che tipo di valore è (per la schermata: interruttore, selettore con le frecce o casella di testo). */
	public enum Tipo { SI_NO, DECIMALE, PROB, INTERO, LISTA }

	/**
	 * Una riga regolabile.
	 * @param passo di quanto cambia a ogni clic sulle frecce della schermata
	 * @param categoria la scheda della schermata in cui compare
	 */
	public record Voce(String chiave, String nome, String spiegazione, Tipo tipo, double passo, String categoria,
			Supplier<String> leggi, Consumer<String> scrivi) {}

	/** Le schede, nell'ordine in cui compaiono nella schermata e nel file. */
	public static final List<String> CATEGORIE = List.of("Generale", "Mira", "Colpi", "Moderno", "Strafe", "Distanze", "Canna", "Cibo", "Umano");

	private static final List<Object> FILE = new ArrayList<>();
	static boolean AIUTI_MIRA = true;
	static float FLUIDITA_MIRA = 0.10f;
	private static String categoriaCorrente = "Generale";

	private static void titolo(String categoria, String testo) {
		categoriaCorrente = categoria;
		FILE.add("\n# ===== " + categoria + ": " + testo + " =====");
	}

	private static void voce(String chiave, String nome, String spiegazione, Tipo tipo, double passo,
			Supplier<String> leggi, Consumer<String> scrivi) {
		FILE.add(new Voce(chiave, nome, spiegazione, tipo, passo, categoriaCorrente, leggi, scrivi));
	}

	private static void si(String k, String nome, String spieg, Supplier<String> l, Consumer<String> s) {
		voce(k, nome, spieg, Tipo.SI_NO, 0, l, s);
	}

	private static void dec(String k, String nome, String spieg, double passo, Supplier<String> l, Consumer<String> s) {
		voce(k, nome, spieg, Tipo.DECIMALE, passo, l, s);
	}

	private static void pr(String k, String nome, String spieg, Supplier<String> l, Consumer<String> s) {
		voce(k, nome, spieg, Tipo.PROB, 0.05, l, s);
	}

	private static void li(String k, String nome, String spieg, Supplier<String> l, Consumer<String> s) {
		voce(k, nome, spieg, Tipo.LISTA, 0, l, s);
	}

	static {
		titolo("Generale", "somiglianza e cosa usare (true = sì, false = no)");
		pr("somiglianza", "Somiglianza a te",
				"Solo tasti e clic in Rete + ottimali. La mira si regola nella scheda Mira.",
				() -> f(SOMIGLIANZA), v -> SOMIGLIANZA = prob(v));
		si("gioca_con_menu", "Continua con Esc",
				"Il bot continua a giocare anche se premi Esc o apri questa schermata (in singleplayer il mondo non va in pausa)",
				() -> b(GIOCA_CON_MENU), v -> GIOCA_CON_MENU = bool(v));
		si("effetto_percorso", "Effetto: percorso", "Scia colorata del percorso fatto dal bot (solo grafica, la vedi solo tu)",
				() -> b(EFFETTO_PERCORSO), v -> EFFETTO_PERCORSO = bool(v));
		dec("durata_percorso", "Durata percorso", "Secondi prima che la scia sparisca", 0.5,
				() -> d(DURATA_PERCORSO), v -> DURATA_PERCORSO = dbl(v));
		si("effetto_riquadro", "Effetto: riquadro", "Riquadro intorno all'avversario che il bot attacca (rosso quando lo colpisci)",
				() -> b(EFFETTO_RIQUADRO), v -> EFFETTO_RIQUADRO = bool(v));
		si("effetto_punto_mira", "Effetto: punto mira", "Puntino bianco dove il bot sta mirando",
				() -> b(EFFETTO_PUNTO_MIRA), v -> EFFETTO_PUNTO_MIRA = bool(v));
		si("usa_strafe", "Strafe", "Strafe con A/D vicino all'avversario", () -> b(STRAFE), v -> STRAFE = bool(v));
		si("usa_sprint_reset", "W-tap / S-tap", "W-tap / S-tap dopo ogni colpo", () -> b(SPRINT_RESET), v -> SPRINT_RESET = bool(v));
		si("usa_jump_reset", "Jump reset", "Salto quando ti colpiscono", () -> b(JUMP_RESET), v -> JUMP_RESET = bool(v));
		si("usa_canna", "Canna da pesca", "Canna da pesca", () -> b(CANNA), v -> CANNA = bool(v));
		si("usa_cibo", "Cibo e zuppe", "Mele d'oro, cibo e zuppe", () -> b(CIBO), v -> CIBO = bool(v));
		si("usa_salti", "Scatto saltando", "Scatto saltando quando l'avversario è lontano", () -> b(SALTI), v -> SALTI = bool(v));
		si("usa_hit_select", "Hit select",
				"Clicca solo quando l'avversario può essere colpito (false = clicca sempre col mirino su di lui)",
				() -> b(HIT_SELECT), v -> HIT_SELECT = bool(v));

		titolo("Mira", "fluidità, reti e correzioni");
		si("aiuti_mira", "Aiuti alla mira", "Disattiva agganci, apertura e correzioni delle reti. Restano le previsioni apprese.",
				() -> b(AIUTI_MIRA), v -> AIUTI_MIRA = bool(v));
		pr("fluidita_mira", "Fluidità tra tick", "Attenua i cambi di velocità della mira PvP. Zero conserva il movimento originale.",
				() -> f(FLUIDITA_MIRA), v -> FLUIDITA_MIRA = prob(v));
		si("rotazione_fluida", "Rotazione fluida",
				"Distribuisce la rotazione di ogni tick sui fotogrammi: visuale continua come con un mouse (tutte le modalità)",
				() -> b(ROTAZIONE_FLUIDA), v -> ROTAZIONE_FLUIDA = bool(v));
		si("mira_stabile", "Mira stabile",
				"Riduce le partenze brusche e le inversioni della mira della rete",
				() -> b(MIRA_STABILE), v -> MIRA_STABILE = bool(v));
		si("usa_rete_mira", "Rete dedicata", "Se c'è mira.json (allena_mira.py), la mira la fa la rete che ha imparato solo il tuo mouse",
				() -> b(USA_RETE_MIRA), v -> USA_RETE_MIRA = bool(v));
		dec("variabilita_mira", "Variabilità mira", "Regola la variabilità della rete dedicata e il rumore dell’aggancio.",
				0.05, () -> d(VARIABILITA_MIRA), v -> VARIABILITA_MIRA = dbl(v));
		si("mira_libera", "Dedicata libera",
				"Disattiva l'aggancio continuo e i limiti di velocità appresi quando mira la rete dedicata",
				() -> b(MIRA_LIBERA), v -> MIRA_LIBERA = bool(v));
		pr("aggancio_rete_mira", "Aggancio dedicata", "Peso della correzione con la rete dedicata. Dedicata libera lo azzera.",
				() -> f(AGGANCIO_RETE_MIRA), v -> AGGANCIO_RETE_MIRA = prob(v));
		pr("aggancio_mira", "Aggancio principale",
				"Peso dell’aggancio della rete principale. A zero possono restare le correzioni del modello.",
				() -> f(AGGANCIO_MIRA), v -> AGGANCIO_MIRA = prob(v));
		si("mira_apertura", "Mira in apertura",
				"Nel duello classico privato aiuta la mira a raggiungere l'avversario prima del primo colpo",
				() -> b(MIRA_APERTURA), v -> MIRA_APERTURA = bool(v));
		si("rete_mira_sempre", "Rete mira sempre", "false = solo nelle modalità con le regole; true = anche in Solo rete",
				() -> b(RETE_MIRA_SEMPRE), v -> RETE_MIRA_SEMPRE = bool(v));
		si("rete_mira_mob", "Rete mira contro i mob",
				"La rete solo mira anche contro i mob (va bene con una rete allenata con le parti del corpo, mira.json nuovo)",
				() -> b(RETE_MIRA_MOB), v -> RETE_MIRA_MOB = bool(v));
		dec("inclinazione_max", "Inclinazione max", "Gradi massimi in alto/in basso con la mira della rete (evita che resti a guardare il cielo)",
				5, () -> d(INCLINAZIONE_MAX), v -> INCLINAZIONE_MAX = dbl(v));
		dec("deriva_oriz", "Errore mira oriz", "Con l'aggancio: errore della mira (gradi) che si sposta piano, come quando tu non sei preciso. 0 = sempre al centro",
				0.25, () -> d(DERIVA_ORIZ), v -> DERIVA_ORIZ = dbl(v));
		dec("deriva_vert", "Errore mira vert", "Come sopra, in verticale (gradi)", 0.25, () -> d(DERIVA_VERT), v -> DERIVA_VERT = dbl(v));
		voce("deriva_tick", "Errore mira: durata", "In quanti tick (circa) l'errore della mira cambia", Tipo.INTERO, 1,
				() -> Integer.toString(DERIVA_TICK), v -> DERIVA_TICK = Math.max(1, intero(v)));
		dec("giro_sbagliato_max", "Giro sbagliato max", "Con l'aggancio: gradi massimi per tick che la rete può girare lontano dall'avversario (evita gli scatti di testa)",
				0.25, () -> d(GIRO_SBAGLIATO_MAX), v -> GIRO_SBAGLIATO_MAX = dbl(v));
		dec("guadagno_mira", "Guadagno mira", "Quanto dell'errore orizzontale verso l'avversario correggi in un tick. Più alto = più preciso",
				0.01, () -> d(GUADAGNO_MIRA), v -> GUADAGNO_MIRA = Math.max(0, Math.min(1, dbl(v))));
		dec("guadagno_mira_vert", "Guadagno mira vert", "Come sopra, in verticale",
				0.01, () -> d(GUADAGNO_MIRA_VERT), v -> GUADAGNO_MIRA_VERT = Math.max(0, Math.min(1, dbl(v))));
		dec("segui_movimento", "Segui movimento", "Quanto del movimento laterale dell'avversario segui con il mouse (1 = tutto)",
				0.05, () -> d(SEGUI_MOVIMENTO), v -> SEGUI_MOVIMENTO = Math.max(0, Math.min(2, dbl(v))));
		dec("segui_movimento_vert", "Segui movimento vert", "Come sopra, in verticale",
				0.05, () -> d(SEGUI_MOVIMENTO_VERT), v -> SEGUI_MOVIMENTO_VERT = Math.max(0, Math.min(2, dbl(v))));
		dec("compensa_movimento", "Compensa tuo movimento",
				"Quanto la mira compensa subito il TUO movimento (strafe, salti): 1 = tutto, 0 = come l'avversario, in ritardo",
				0.05, () -> d(COMPENSA_MOVIMENTO), v -> COMPENSA_MOVIMENTO = Math.max(0, Math.min(1.5, dbl(v))));
		dec("altezza_mira", "Altezza mira", "Dove miri sul corpo: 0 = piedi, 1 = testa (tu: busto alto, 0.65)",
				0.05, () -> d(ALTEZZA_MIRA), v -> ALTEZZA_MIRA = Math.max(0, Math.min(1, dbl(v))));
		dec("fascia_bassa", "Fascia mira: sotto",
				"Se il mirino scende sotto questa altezza del corpo la mira verticale corregge (tu: 0.39)",
				0.05, () -> d(FASCIA_BASSA), v -> FASCIA_BASSA = Math.max(0, Math.min(1, dbl(v))));
		dec("fascia_alta", "Fascia mira: sopra",
				"Se il mirino sale sopra questa altezza del corpo la mira verticale corregge (tu: 0.91)",
				0.05, () -> d(FASCIA_ALTA), v -> FASCIA_ALTA = Math.max(0, Math.min(1, dbl(v))));
		li("reazione_mira", "Reazione mira", "Con che ritardo (tick) segui il movimento dell'avversario: i valori ripetuti pesano di più",
				() -> a(REAZIONE_MIRA), v -> REAZIONE_MIRA = lista(v));
		dec("rumore_mira", "Imprecisione mira", "Gradi di imprecisione per tick in orizzontale (0 = nessuna)",
				0.1, () -> d(RUMORE_MIRA), v -> RUMORE_MIRA = Math.max(0, dbl(v)));
		dec("rumore_mira_vert", "Imprecisione mira vert", "Come sopra, in verticale",
				0.1, () -> d(RUMORE_MIRA_VERT), v -> RUMORE_MIRA_VERT = Math.max(0, dbl(v)));
		dec("rumore_mira_x_giro", "Imprecisione x giro", "Quanto cresce l'imprecisione quando giri di più (per grado di giro)",
				0.05, () -> d(RUMORE_MIRA_X_GIRO), v -> RUMORE_MIRA_X_GIRO = Math.max(0, dbl(v)));
		dec("rumore_mira_rho", "Imprecisione: durata", "Quanto l'imprecisione dura da un tick all'altro (0 = cambia ogni tick, 0,9 = scivola piano)",
				0.05, () -> d(RUMORE_MIRA_RHO), v -> RUMORE_MIRA_RHO = Math.max(0, Math.min(0.98, dbl(v))));
		li("dopo_colpo", "Dopo il colpo: tick", "Per quanti tick dopo un tuo colpo la mira insegue meno",
				() -> a(DOPO_COLPO), v -> DOPO_COLPO = lista(v));
		pr("forza_dopo_colpo", "Dopo il colpo: forza", "Quanto insegue in quei tick (100% = come sempre)",
				() -> f(FORZA_DOPO_COLPO), v -> FORZA_DOPO_COLPO = prob(v));
		titolo("Colpi", "tempi in tick, 20 tick = 1 secondo; le liste sono estratte a caso");
		li("hurt_clic", "Clicca a hurtTime",
				"Clicca quando l'invulnerabilità dell'avversario (hurtTime, 10 -> 0) è scesa a uno di questi valori",
				() -> a(HURT_CLIC), v -> HURT_CLIC = lista(v));
		li("ritardo_clic", "Ritardo clic", "Tick di attesa in più prima di cliccare", () -> a(RITARDO_CLIC), v -> RITARDO_CLIC = lista(v));
		li("durata_wtap", "Durata W-tap", "Tick di W lasciata dopo un colpo (W-tap)", () -> a(DURATA_WTAP), v -> DURATA_WTAP = lista(v));
		li("durata_stap", "Durata S-tap", "Tick di S premuta quando dopo il colpo sei troppo vicino (S-tap)",
				() -> a(DURATA_STAP), v -> DURATA_STAP = lista(v));
		li("ritardo_reset", "Ritardo W/S-tap", "Tick fra il colpo e l'inizio del W/S-tap", () -> a(RITARDO_RESET), v -> RITARDO_RESET = lista(v));
		li("clic_extra", "Clic in più (1.8)", "Clic in più mentre l'avversario è ancora invulnerabile dopo un colpo (non fanno danno, come i tuoi)",
				() -> a(CLIC_EXTRA), v -> CLIC_EXTRA = lista(v));
		pr("prob_tap_scambiato", "W/S-tap scambiati", "Probabilità di fare S-tap al posto di W-tap e viceversa",
				() -> f(PROB_TAP_SCAMBIATO), v -> PROB_TAP_SCAMBIATO = prob(v));
		pr("prob_jump_reset", "Jump reset", "Probabilità di fare il jump reset quando ti colpiscono",
				() -> f(PROB_JUMP_RESET), v -> PROB_JUMP_RESET = prob(v));
		pr("prob_jump_tardi", "Jump reset tardi", "Probabilità che il jump reset arrivi un tick dopo",
				() -> f(PROB_JUMP_TARDI), v -> PROB_JUMP_TARDI = prob(v));

		titolo("Moderno", "combattimento 1.9-1.21 (spada, ascia, scudo): vale con Combattimento = Moderno");
		si("usa_critici", "Critici", "Colpi critici: salta e colpisce mentre cade, senza scatto (danno x1,5)",
				() -> b(CRITICI), v -> CRITICI = bool(v));
		si("usa_scudo", "Scudo", "Alza lo scudo (nella mano secondaria) mentre ricarica l'attacco e l'avversario è carico",
				() -> b(SCUDO), v -> SCUDO = bool(v));
		si("usa_ascia_scudo", "Ascia contro scudo", "Se l'avversario para con lo scudo, passa all'ascia, glielo disattiva e torna alla spada",
				() -> b(ASCIA_SCUDO), v -> ASCIA_SCUDO = bool(v));
		si("usa_hit_select_moderno", "Hit select moderno", "Appena l'avversario ti colpisce rispondi subito con un colpo in scatto (prendi meno contraccolpo)",
				() -> b(HIT_SELECT_MODERNO), v -> HIT_SELECT_MODERNO = bool(v));
		dec("carica_min", "Carica per colpire min", "Clicca con la ricarica dell'attacco fra min e max (0,848 = minimo per critico e scatto, 1 = piena)",
				0.01, () -> d(CARICA_MIN), v -> CARICA_MIN = dbl(v));
		dec("carica_max", "Carica per colpire max", "Clicca con la ricarica dell'attacco fra min e max: massimo",
				0.01, () -> d(CARICA_MAX), v -> CARICA_MAX = dbl(v));
		pr("prob_critico", "Critico invece di scatto", "Per ogni scambio: probabilità di cercare il critico invece del colpo in scatto con W-tap",
				() -> f(PROB_CRITICO), v -> PROB_CRITICO = prob(v));
		dec("critico_entro", "Critico entro", "Cerca il critico solo con l'avversario entro questa distanza (più lontano: colpo in scatto)",
				0.1, () -> d(CRITICO_ENTRO), v -> CRITICO_ENTRO = dbl(v));
		dec("salto_critico_min", "Salta con carica min", "Per il critico salta quando la ricarica è fra min e max (così cade quando è carico)",
				0.01, () -> d(SALTO_CRITICO_MIN), v -> SALTO_CRITICO_MIN = dbl(v));
		dec("salto_critico_max", "Salta con carica max", "Per il critico salta quando la ricarica è fra min e max: massimo",
				0.01, () -> d(SALTO_CRITICO_MAX), v -> SALTO_CRITICO_MAX = dbl(v));
		li("attesa_critico", "Attesa critico", "Tick che aspetta il critico con l'attacco carico, poi colpisce normale",
				() -> a(ATTESA_CRITICO), v -> ATTESA_CRITICO = lista(v));
		pr("prob_hit_select", "Hit select", "Probabilità di rispondere subito quando ti colpiscono", () -> f(PROB_HIT_SELECT), v -> PROB_HIT_SELECT = prob(v));
		li("reazione_hit_select", "Reazione hit select", "Tick fra il colpo preso e la risposta", () -> a(REAZIONE_HIT_SELECT), v -> REAZIONE_HIT_SELECT = lista(v));
		dec("scudo_sotto", "Scudo sotto carica", "Alza lo scudo solo se la tua ricarica è sotto questo valore", 0.05,
				() -> d(SCUDO_SOTTO), v -> SCUDO_SOTTO = dbl(v));
		dec("scudo_distanza", "Scudo entro", "Alza lo scudo solo con l'avversario entro questa distanza", 0.1,
				() -> d(SCUDO_DISTANZA), v -> SCUDO_DISTANZA = dbl(v));
		pr("prob_scudo", "Scudo", "Probabilità di alzare lo scudo quando si può", () -> f(PROB_SCUDO), v -> PROB_SCUDO = prob(v));
		pr("prob_scudo_contro_ascia", "Scudo contro ascia", "Probabilità di alzarlo lo stesso se l'avversario ha l'ascia in mano (te lo disattiva)",
				() -> f(PROB_SCUDO_CONTRO_ASCIA), v -> PROB_SCUDO_CONTRO_ASCIA = prob(v));
		li("durata_scudo", "Durata scudo", "Tick massimi con lo scudo alzato (lo abbassa prima se l'attacco è carico)",
				() -> a(DURATA_SCUDO), v -> DURATA_SCUDO = lista(v));
		pr("prob_ascia", "Ascia", "Probabilità di usare l'ascia quando l'avversario para", () -> f(PROB_ASCIA), v -> PROB_ASCIA = prob(v));
		li("reazione_ascia", "Reazione ascia", "Tick fra lo scudo alzato e il cambio all'ascia", () -> a(REAZIONE_ASCIA), v -> REAZIONE_ASCIA = lista(v));
		li("ritorno_spada", "Ritorno alla spada", "Tick fra il colpo d'ascia e il ritorno alla spada", () -> a(RITORNO_SPADA), v -> RITORNO_SPADA = lista(v));

		titolo("Strafe", "movimento laterale");
		li("tratto", "Durata tratti", "Durata (tick) di un tratto in un lato: ne estrae una a caso ogni volta",
				() -> a(TRATTO), v -> TRATTO = lista(v));
		li("pausa", "Durata pause", "Durata (tick) di una pausa senza A/D", () -> a(PAUSA), v -> PAUSA = lista(v));
		pr("lato_sinistra", "Lato preferito", "Quando sceglie un lato a caso: probabilità della sinistra (50% = nessuna preferenza)",
				() -> f(LATO_SINISTRA), v -> LATO_SINISTRA = prob(v));
		voce("tratto_min_counter", "Tick prima del counter", "Tick minimi in un lato prima del counter strafe", Tipo.INTERO, 1,
				() -> Integer.toString(TRATTO_MIN_COUNTER), v -> TRATTO_MIN_COUNTER = intero(v));
		dec("counter_min", "Counter: gradi min", "Counter strafe quando il suo mirino è entro questi gradi: minimo",
				0.5, () -> f(COUNTER_MIN), v -> COUNTER_MIN = flt(v));
		dec("counter_max", "Counter: gradi max", "Counter strafe quando il suo mirino è entro questi gradi: massimo",
				0.5, () -> f(COUNTER_MAX), v -> COUNTER_MAX = flt(v));
		pr("prob_counter", "Counter strafe", "Probabilità di fare davvero il counter strafe quando il suo mirino ti raggiunge",
				() -> f(PROB_COUNTER), v -> PROB_COUNTER = prob(v));
		pr("prob_pausa", "Pausa", "A fine tratto: probabilità di una pausa senza A/D", () -> f(PROB_PAUSA), v -> PROB_PAUSA = prob(v));
		pr("prob_lato_casuale", "Lato a caso", "A fine tratto: probabilità di un lato a caso invece che lontano dal suo mirino",
				() -> f(PROB_LATO_CASUALE), v -> PROB_LATO_CASUALE = prob(v));

		titolo("Distanze", "blocchi, dagli occhi alla hitbox");
		dec("raggio_giocatori", "Insegue giocatori", "Fino a quanti blocchi insegue un giocatore", 1, () -> d(RAGGIO), v -> RAGGIO = dbl(v));
		dec("raggio_mob", "Insegue mob", "Fino a quanti blocchi insegue un mob", 1, () -> d(RAGGIO_MOB), v -> RAGGIO_MOB = dbl(v));
		dec("portata", "Portata", "Portata del colpo (3 in survival)", 0.05, () -> d(PORTATA), v -> PORTATA = dbl(v));
		dec("distanza_ideale_min", "Distanza ideale min", "Distanza da tenere mentre è invulnerabile: minimo (estratta a caso dopo ogni colpo)",
				0.05, () -> d(IDEALE_MIN), v -> IDEALE_MIN = dbl(v));
		dec("distanza_ideale_max", "Distanza ideale max", "Distanza da tenere mentre è invulnerabile: massimo",
				0.05, () -> d(IDEALE_MAX), v -> IDEALE_MAX = dbl(v));
		dec("troppo_vicino_min", "Troppo vicino min", "Sotto questa distanza indietreggia: minimo (estratta a caso dopo ogni colpo)",
				0.05, () -> d(VICINO_MIN), v -> VICINO_MIN = dbl(v));
		dec("troppo_vicino_max", "Troppo vicino max", "Sotto questa distanza indietreggia: massimo",
				0.05, () -> d(VICINO_MAX), v -> VICINO_MAX = dbl(v));
		dec("distanza_strafe", "Distanza strafe", "Entro questa distanza fa strafe", 0.5, () -> d(DISTANZA_STRAFE), v -> DISTANZA_STRAFE = dbl(v));
		si("distanza_duello", "Spazio nel duello classico",
				"Nel mondo privato, lascia spazio per seguire l'avversario e arretra se gli finisce addosso",
				() -> b(DISTANZA_DUELLO), v -> DISTANZA_DUELLO = bool(v));
		si("clic_sincrono", "Clic sincronizzato",
				"In Regole ottimali, conferma il clic del duello privato sul bersaglio che Minecraft vede quando legge i tasti",
				() -> b(CLIC_SINCRONO), v -> CLIC_SINCRONO = bool(v));
		dec("salti_min", "Salti da (min)", "Oltre questa distanza corre saltando: minimo (estratta a caso dopo ogni colpo)",
				0.5, () -> d(SALTI_MIN), v -> SALTI_MIN = dbl(v));
		dec("salti_max", "Salti da (max)", "Oltre questa distanza corre saltando: massimo", 0.5, () -> d(SALTI_MAX), v -> SALTI_MAX = dbl(v));

		titolo("Canna", "canna da pesca");
		dec("canna_min", "Lancio da (min)", "Distanza di lancio: minimo (estratta a caso per ogni lancio)",
				0.1, () -> d(CANNA_MIN), v -> CANNA_MIN = dbl(v));
		dec("canna_max", "Lancio da (max)", "Distanza di lancio: massimo", 0.1, () -> d(CANNA_MAX), v -> CANNA_MAX = dbl(v));
		dec("finestra_canna", "Finestra lancio", "Lancia quando la distanza è entro ± questo valore da quella estratta",
				0.1, () -> d(FINESTRA_CANNA), v -> FINESTRA_CANNA = dbl(v));
		dec("errore_canna_min", "Mira per lancio min", "Errore di mira massimo (gradi) per lanciare: minimo",
				0.5, () -> f(ERRORE_CANNA_MIN), v -> ERRORE_CANNA_MIN = flt(v));
		dec("errore_canna_max", "Mira per lancio max", "Errore di mira massimo (gradi) per lanciare: massimo",
				0.5, () -> f(ERRORE_CANNA_MAX), v -> ERRORE_CANNA_MAX = flt(v));
		li("attesa_canna", "Amo fuori (tick)", "Tick massimi con l'amo fuori", () -> a(ATTESA_CANNA), v -> ATTESA_CANNA = lista(v));
		li("ricarica_canna", "Fra due lanci (tick)", "Tick fra due lanci", () -> a(RICARICA_CANNA), v -> RICARICA_CANNA = lista(v));
		li("ritardo_lancio", "Ritardo lancio", "Tick fra il cambio slot e il lancio (almeno 1)", () -> a(RITARDO_LANCIO), v -> RITARDO_LANCIO = lista(v));
		li("ritorno_canna", "Ritorno alla spada", "Tick con la canna in mano dopo che l'amo ha preso",
				() -> a(RITORNO_CANNA), v -> RITORNO_CANNA = lista(v));
		pr("prob_salta_canna", "Salta occasione", "Probabilità di lasciar passare un'occasione buona per la canna",
				() -> f(PROB_SALTA_CANNA), v -> PROB_SALTA_CANNA = prob(v));

		titolo("Cibo", "vita in punti, 20 = 10 cuori");
		dec("mela_min", "Mela sotto (min)", "Mangia la mela d'oro sotto questa vita: minimo (estratta a caso ogni volta)",
				0.5, () -> f(MELA_MIN), v -> MELA_MIN = flt(v));
		dec("mela_max", "Mela sotto (max)", "Mangia la mela d'oro sotto questa vita: massimo", 0.5, () -> f(MELA_MAX), v -> MELA_MAX = flt(v));
		dec("mela_lontano_in_piu", "Vita in più se lontano", "Con l'avversario molto lontano mangia anche con questa vita in più",
				0.5, () -> f(MELA_LONTANO_IN_PIU), v -> MELA_LONTANO_IN_PIU = flt(v));
		dec("zuppa_min", "Zuppa sotto (min)", "Beve la zuppa sotto questa vita: minimo", 0.5, () -> f(ZUPPA_MIN), v -> ZUPPA_MIN = flt(v));
		dec("zuppa_max", "Zuppa sotto (max)", "Beve la zuppa sotto questa vita: massimo", 0.5, () -> f(ZUPPA_MAX), v -> ZUPPA_MAX = flt(v));
		dec("distanza_sicura_min", "Distanza sicura min", "Mangia solo con l'avversario oltre questa distanza: minimo",
				0.5, () -> d(SICURA_MIN), v -> SICURA_MIN = dbl(v));
		dec("distanza_sicura_max", "Distanza sicura max", "Mangia solo con l'avversario oltre questa distanza: massimo",
				0.5, () -> d(SICURA_MAX), v -> SICURA_MAX = dbl(v));

		titolo("Umano", "reazioni, percezione, fasi ed errori (valori generici, da tarare sulle tue registrazioni)");
		si("usa_reazioni", "Tempi di reazione", "Reagisce agli eventi con un ritardo da umano invece che nello stesso tick",
				() -> b(REAZIONI), v -> REAZIONI = bool(v));
		li("reazione_salto", "Reazione: jump reset", "Tick fra il colpo ricevuto e il salto",
				() -> a(REAZIONE_SALTO), v -> REAZIONE_SALTO = lista(v));
		li("reazione_clic", "Reazione: torna colpibile", "Tick in più prima di cliccare quando l'avversario torna colpibile",
				() -> a(REAZIONE_CLIC), v -> REAZIONE_CLIC = lista(v));
		li("reazione_counter", "Reazione: counter strafe", "Tick col suo mirino su di te prima di cambiare lato",
				() -> a(REAZIONE_COUNTER), v -> REAZIONE_COUNTER = lista(v));
		li("reazione_bersaglio", "Reazione: nuovo avversario", "Tick prima di cliccare o lanciare la canna su un avversario appena visto",
				() -> a(REAZIONE_BERSAGLIO), v -> REAZIONE_BERSAGLIO = lista(v));
		si("mira_apertura", "Mira in apertura",
				"Nel duello classico privato aiuta la mira a raggiungere l'avversario prima del primo colpo",
				() -> b(MIRA_APERTURA), v -> MIRA_APERTURA = bool(v));
		si("usa_percezione", "Percezione imperfetta", "Distanza, invulnerabilità e mirino avversario stimati, non esatti",
				() -> b(PERCEZIONE), v -> PERCEZIONE = bool(v));
		dec("errore_distanza", "Errore distanza", "Errore tipico (blocchi) nella stima della distanza dall'avversario",
				0.05, () -> d(ERRORE_DISTANZA), v -> ERRORE_DISTANZA = dbl(v));
		pr("errore_invulnerabilita", "Errore invulnerabilità", "Probabilità di sbagliare di un tick la fine della sua invulnerabilità",
				() -> f(ERRORE_INVULNERABILITA), v -> ERRORE_INVULNERABILITA = prob(v));
		dec("errore_mirino_avversario", "Errore mirino avversario", "Errore tipico (gradi) nel capire dove ti sta mirando",
				0.5, () -> d(ERRORE_MIRINO_AVVERSARIO), v -> ERRORE_MIRINO_AVVERSARIO = dbl(v));
		si("usa_fasi", "Fasi di gioco", "Fasi che durano qualche secondo: normale, aggressivo (più vicino, più canna), prudente (più lontano)",
				() -> b(FASI), v -> FASI = bool(v));
		li("durata_fase", "Durata fasi (tick)", "Quanto dura una fase prima di sceglierne un'altra",
				() -> a(DURATA_FASE), v -> DURATA_FASE = lista(v));
		pr("prob_aggressivo", "Fase aggressiva", "Probabilità che la fase nuova sia aggressiva",
				() -> f(PROB_AGGRESSIVO), v -> PROB_AGGRESSIVO = prob(v));
		pr("prob_prudente", "Fase prudente", "Probabilità che la fase nuova sia prudente (doppia con la vita sotto 4 cuori)",
				() -> f(PROB_PRUDENTE), v -> PROB_PRUDENTE = prob(v));
		voce("colpi_per_aggressivo", "Colpi presi -> aggressivo", "Dopo questi colpi presi di fila diventa aggressivo (0 = mai)",
				Tipo.INTERO, 1, () -> Integer.toString(COLPI_PER_AGGRESSIVO), v -> COLPI_PER_AGGRESSIVO = intero(v));
		dec("aggressivo_piu_vicino", "Aggressivo: più vicino", "Blocchi in meno di distanza tenuta in fase aggressiva",
				0.05, () -> d(AGGRESSIVO_PIU_VICINO), v -> AGGRESSIVO_PIU_VICINO = dbl(v));
		dec("prudente_piu_lontano", "Prudente: più lontano", "Blocchi in più di distanza tenuta in fase prudente",
				0.05, () -> d(PRUDENTE_PIU_LONTANO), v -> PRUDENTE_PIU_LONTANO = dbl(v));
		si("usa_errori", "Errori", "Ogni tanto sbaglia: W-tap dimenticato, clic saltato, canna in ritardo",
				() -> b(ERRORI), v -> ERRORI = bool(v));
		dec("prob_accovacciato", "Accovacciato", "Abitudine: probabilità per tick di accovacciarsi in combattimento (0 = mai)",
				0.0005, () -> d(PROB_ACCOVACCIATO), v -> PROB_ACCOVACCIATO = Math.max(0, Math.min(1, dbl(v))));
		li("durata_accovacciato", "Durata accovacciato", "Quanti tick resta accovacciato", () -> a(DURATA_ACCOVACCIATO),
				v -> DURATA_ACCOVACCIATO = lista(v));
		pr("prob_salta_wtap", "W-tap dimenticato", "Probabilità di non fare il W-tap dopo un colpo",
				() -> f(PROB_SALTA_WTAP), v -> PROB_SALTA_WTAP = prob(v));
		pr("prob_clic_mancato", "Clic saltato", "Probabilità di non cliccare in un tick in cui potrebbe",
				() -> f(PROB_CLIC_MANCATO), v -> PROB_CLIC_MANCATO = prob(v));
		pr("prob_canna_tardi", "Canna in ritardo", "Probabilità di lanciare la canna 2-4 tick in ritardo",
				() -> f(PROB_CANNA_TARDI), v -> PROB_CANNA_TARDI = prob(v));
		dec("stanchezza_minuti", "Stanchezza dopo (min)", "Minuti di combattimento per arrivare alla stanchezza piena (0 = mai)",
				0.5, () -> d(STANCHEZZA_MINUTI), v -> STANCHEZZA_MINUTI = dbl(v));
		dec("stanchezza_errori_x", "Errori da stanco (x)", "Quante volte più errori fa con la stanchezza piena",
				0.1, () -> d(STANCHEZZA_X), v -> STANCHEZZA_X = dbl(v));
	}

	/** Somiglianza fra 0 (solo regole) e 1 (solo rete), per la modalità "Rete + ottimali". */
	public static float somiglianza() {
		assicura();
		return SOMIGLIANZA;
	}

	/** Forza dell'aggancio della mira verso l'avversario nelle modalità con le regole (0-1). */
	public static float aggancioMira() {
		assicura();
		return AGGANCIO_MIRA;
	}

	/** Errore della mira con l'aggancio: {deviazione oriz, deviazione vert, durata in tick, giro sbagliato max}. */
	public static double[] erroreMira() {
		assicura();
		return new double[] {Math.max(0, DERIVA_ORIZ), Math.max(0, DERIVA_VERT), Math.max(1, DERIVA_TICK), Math.max(0, GIRO_SBAGLIATO_MAX)};
	}

	/** true se la mira deve farla la rete solo mira (se caricata). {@code conRegole}: modalità con le regole. */
	public static boolean usaReteMira(boolean conRegole) {
		assicura();
		return USA_RETE_MIRA && (RETE_MIRA_SEMPRE || conRegole);
	}

	/**
	 * Modello di inseguimento: {guadagno oriz, guadagno vert, segui oriz, segui vert, rumore oriz, rumore vert,
	 * rumore x giro, rho, pesi dei ritardi 0..7 (dalla lista Reazione mira, somma 1)}.
	 */
	public static double[] modelloMira() {
		assicura();
		double[] m = new double[16];
		m[0] = GUADAGNO_MIRA;
		m[1] = GUADAGNO_MIRA_VERT;
		m[2] = SEGUI_MOVIMENTO;
		m[3] = SEGUI_MOVIMENTO_VERT;
		m[4] = RUMORE_MIRA;
		m[5] = RUMORE_MIRA_VERT;
		m[6] = RUMORE_MIRA_X_GIRO;
		m[7] = RUMORE_MIRA_RHO;
		int n = 0;
		for (int r : REAZIONE_MIRA) {
			if (r >= 0 && r < 8) {
				m[8 + r] += 1;
				n++;
			}
		}
		if (n == 0) m[8] = 1;
		else for (int l = 0; l < 8; l++) m[8 + l] /= n;
		return m;
	}

	public static boolean miraLibera() {
		assicura();
		return MIRA_LIBERA;
	}

	public static boolean reteMiraMob() {
		assicura();
		return RETE_MIRA_MOB;
	}

	public static double compensaMovimento() {
		assicura();
		return COMPENSA_MOVIMENTO;
	}

	/** {altezza mira, fascia bassa, fascia alta} come frazioni dell'altezza della hitbox. */
	public static double[] altezzaMira() {
		assicura();
		double lo = Math.min(FASCIA_BASSA, FASCIA_ALTA), hi = Math.max(FASCIA_BASSA, FASCIA_ALTA);
		return new double[] {ALTEZZA_MIRA, lo, hi};
	}

	/** Tick dopo un colpo in cui la mira insegue meno (estratto dalla lista). */
	public static int durataDopoColpo(java.util.Random rnd) {
		assicura();
		return DOPO_COLPO.length == 0 ? 0 : DOPO_COLPO[rnd.nextInt(DOPO_COLPO.length)];
	}

	/** Forza dell'inseguimento nei tick dopo un colpo (0-1). */
	public static float forzaDopoColpo() {
		assicura();
		return FORZA_DOPO_COLPO;
	}

	/** Forza dell'aggancio quando mira la rete solo mira (0-1). */
	public static float aggancioReteMira() {
		assicura();
		return AGGANCIO_RETE_MIRA;
	}

	/** Inclinazione massima della testa (gradi) con la mira della rete. */
	public static float inclinazioneMax() {
		assicura();
		return (float) Math.max(10.0, Math.min(90.0, INCLINAZIONE_MAX));
	}

	/** Variabilità del movimento della rete solo mira (1 = come nelle registrazioni). */
	public static float variabilitaMira() {
		assicura();
		return (float) Math.max(0.0, VARIABILITA_MIRA);
	}

	public static boolean effettoPercorso() {
		assicura();
		return EFFETTO_PERCORSO;
	}

	/** Durata della scia in tick. */
	public static int durataPercorso() {
		assicura();
		return (int) Math.round(Mth.clamp(DURATA_PERCORSO, 0.5, 30.0) * 20);
	}

	public static boolean effettoRiquadro() {
		assicura();
		return EFFETTO_RIQUADRO;
	}

	public static boolean effettoPuntoMira() {
		assicura();
		return EFFETTO_PUNTO_MIRA;
	}

	/** true se il bot deve continuare a giocare con il menu di pausa o la schermata del bot aperti. */
	public static boolean giocaConMenu() {
		assicura();
		return GIOCA_CON_MENU;
	}

	/** true se la rotazione del bot va distribuita sui fotogrammi. */
	public static boolean rotazioneFluida() {
		assicura();
		return ROTAZIONE_FLUIDA;
	}

	public static boolean miraStabile() {
		assicura();
		return MIRA_STABILE;
	}

	/** Le righe di una scheda, per la schermata. */
	public static List<Voce> voci(String categoria) {
		List<Voce> r = new ArrayList<>();
		for (Object o : FILE) {
			if (o instanceof Voce v && v.categoria().equals(categoria)) r.add(v);
		}
		return r;
	}

	/** Il valore attuale, come testo. */
	public static String valore(Voce v) {
		assicura();
		return v.leggi().get();
	}

	/** Il valore di base, come testo. */
	public static String base(Voce v) {
		return BASE.get(v.chiave());
	}

	/** Cambia un valore dalla schermata e salva il file. @return false se il valore non va bene (resta com'era) */
	public static boolean imposta(Voce v, String valore) {
		assicura();
		String prima = v.leggi().get();
		try {
			v.scrivi().accept(valore.trim());
		} catch (RuntimeException e) {
			v.scrivi().accept(prima);
			return false;
		}
		sistema();
		scrivi();
		return true;
	}

	/** Rimette i valori di base di una scheda e salva il file. */
	public static void ripristina(String categoria) {
		assicura();
		for (Voce v : voci(categoria)) v.scrivi().accept(BASE.get(v.chiave()));
		sistema();
		scrivi();
	}

	/** Valori di base (presi prima di leggere il file), per le righe cancellate. */
	private static final Map<String, String> BASE = new HashMap<>();

	static {
		for (Object o : FILE) {
			if (o instanceof Voce v) BASE.put(v.chiave(), v.leggi().get());
		}
	}

	private static FileTime letto = null;
	private static boolean caricato = false;
	private static long prossimoControllo = 0;

	public static Path file() {
		return FabricLoader.getInstance().getGameDir().resolve("autoattacco").resolve("regole_ottimali.properties");
	}

	/** Apre il file con il programma predefinito (Blocco note su Windows). */
	public static void apri() {
		assicura();
		if (!Files.exists(file())) scrivi();
		String percorso = file().toAbsolutePath().toString();
		String os = System.getProperty("os.name", "").toLowerCase();
		String[] comando = os.contains("win") ? new String[] {"notepad.exe", percorso}
				: os.contains("mac") ? new String[] {"open", percorso} : new String[] {"xdg-open", percorso};
		try {
			new ProcessBuilder(comando).start();
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("Non riesco ad aprire {}: {}", percorso, e.toString());
		}
	}

	/** Prima lettura (crea il file se non c'è). */
	static void assicura() {
		if (!caricato) carica();
	}

	/**
	 * Ricarica il file se è cambiato (al massimo una volta al secondo).
	 * @return un messaggio da mostrare se è stato ricaricato, altrimenti null
	 */
	static String controlla() {
		assicura();
		long ora = System.currentTimeMillis();
		if (ora < prossimoControllo) return null;
		prossimoControllo = ora + 1000;
		try {
			FileTime t = Files.exists(file()) ? Files.getLastModifiedTime(file()) : null;
			if (t == null || !t.equals(letto)) return carica();
		} catch (IOException e) {
			// riprova al prossimo controllo
		}
		return null;
	}

	/** Legge il file (lo crea con i valori di base se non c'è). @return messaggio per il giocatore */
	public static String carica() {
		caricato = true;
		for (Object o : FILE) {
			if (o instanceof Voce v) v.scrivi().accept(BASE.get(v.chiave()));
		}
		Path f = file();
		if (!Files.exists(f)) {
			scrivi();
			return "§aRegole ottimali: creato regole_ottimali.properties";
		}
		Properties p = new Properties();
		try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
			p.load(r);
			letto = Files.getLastModifiedTime(f);
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("regole_ottimali.properties non letto: {}", e.toString());
			return "§cRegole ottimali: file non letto, uso i valori di base";
		}
		List<String> sbagliate = new ArrayList<>();
		boolean mancano = false;
		for (Object o : FILE) {
			if (!(o instanceof Voce v)) continue;
			String valore = p.getProperty(v.chiave());
			if (valore == null) {
				mancano = true;
				continue;
			}
			try {
				v.scrivi().accept(valore.trim());
			} catch (RuntimeException e) {
				sbagliate.add(v.chiave());
				v.scrivi().accept(BASE.get(v.chiave()));
			}
		}
		sistema();
		if (mancano) scrivi(); // aggiunge le righe nuove, tenendo i tuoi valori
		if (!sbagliate.isEmpty()) {
			AutoAttaccoClient.LOG.warn("regole_ottimali.properties: valori sbagliati in {}", sbagliate);
			return "§eRegole ottimali ricaricate §7- valori sbagliati (uso quelli di base): " + String.join(", ", sbagliate);
		}
		return "§aRegole ottimali ricaricate";
	}

	/** Mette in ordine min/max scambiati. */
	private static void sistema() {
		if (IDEALE_MIN > IDEALE_MAX) { double t = IDEALE_MIN; IDEALE_MIN = IDEALE_MAX; IDEALE_MAX = t; }
		if (VICINO_MIN > VICINO_MAX) { double t = VICINO_MIN; VICINO_MIN = VICINO_MAX; VICINO_MAX = t; }
		if (SALTI_MIN > SALTI_MAX) { double t = SALTI_MIN; SALTI_MIN = SALTI_MAX; SALTI_MAX = t; }
		if (CANNA_MIN > CANNA_MAX) { double t = CANNA_MIN; CANNA_MIN = CANNA_MAX; CANNA_MAX = t; }
		if (SICURA_MIN > SICURA_MAX) { double t = SICURA_MIN; SICURA_MIN = SICURA_MAX; SICURA_MAX = t; }
		if (COUNTER_MIN > COUNTER_MAX) { float t = COUNTER_MIN; COUNTER_MIN = COUNTER_MAX; COUNTER_MAX = t; }
		if (ERRORE_CANNA_MIN > ERRORE_CANNA_MAX) { float t = ERRORE_CANNA_MIN; ERRORE_CANNA_MIN = ERRORE_CANNA_MAX; ERRORE_CANNA_MAX = t; }
		if (MELA_MIN > MELA_MAX) { float t = MELA_MIN; MELA_MIN = MELA_MAX; MELA_MAX = t; }
		if (ZUPPA_MIN > ZUPPA_MAX) { float t = ZUPPA_MIN; ZUPPA_MIN = ZUPPA_MAX; ZUPPA_MAX = t; }
		if (CARICA_MIN > CARICA_MAX) { double t = CARICA_MIN; CARICA_MIN = CARICA_MAX; CARICA_MAX = t; }
		if (SALTO_CRITICO_MIN > SALTO_CRITICO_MAX) { double t = SALTO_CRITICO_MIN; SALTO_CRITICO_MIN = SALTO_CRITICO_MAX; SALTO_CRITICO_MAX = t; }
		CARICA_MIN = Math.max(0.2, Math.min(1.0, CARICA_MIN));
		CARICA_MAX = Math.max(0.2, Math.min(1.0, CARICA_MAX));
		for (int k = 0; k < RITARDO_LANCIO.length; k++) RITARDO_LANCIO[k] = Math.max(1, RITARDO_LANCIO[k]);
	}

	/** Scrive il file con i valori attuali e una spiegazione per ogni riga. */
	private static void scrivi() {
		StringBuilder sb = new StringBuilder();
		sb.append("# Regole ottimali del bot (modalità \"Regole ottimali (rete = mira)\", menu con shift destro)\n");
		sb.append("# Cambia i numeri e salva: il bot li ricarica da solo entro un secondo, anche mentre gioca.\n");
		sb.append("# Una riga cancellata torna al valore di base; cancella tutto il file per rimettere tutto com'era.\n");
		sb.append("# Le liste (es. 1,2,2,3) vengono estratte a caso: un numero ripetuto esce più spesso.\n");
		sb.append("# Tempi in tick (20 tick = 1 secondo), distanze in blocchi, probabilità da 0 a 1.\n");
		for (Object o : FILE) {
			if (o instanceof String s) {
				sb.append(s).append('\n');
			} else if (o instanceof Voce v) {
				sb.append("# ").append(v.nome()).append(": ").append(v.spiegazione()).append(" (base: ").append(BASE.get(v.chiave())).append(")\n");
				sb.append(v.chiave()).append('=').append(v.leggi().get()).append('\n');
			}
		}
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), sb.toString(), StandardCharsets.UTF_8);
			letto = Files.getLastModifiedTime(file());
		} catch (IOException e) {
			AutoAttaccoClient.LOG.warn("regole_ottimali.properties non scritto: {}", e.toString());
		}
	}

	// ===== Conversioni =====

	private static String b(boolean v) { return Boolean.toString(v); }
	private static String d(double v) { return Double.toString(v); }
	private static String f(float v) { return Float.toString(v); }

	private static String a(int[] v) {
		StringBuilder sb = new StringBuilder();
		for (int k = 0; k < v.length; k++) sb.append(k > 0 ? "," : "").append(v[k]);
		return sb.toString();
	}

	private static boolean bool(String v) {
		if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("si") || v.equalsIgnoreCase("sì")) return true;
		if (v.equalsIgnoreCase("false") || v.equalsIgnoreCase("no")) return false;
		throw new IllegalArgumentException(v);
	}

	private static double dbl(String v) {
		double x = Double.parseDouble(v.replace(',', '.'));
		if (x < 0 || Double.isNaN(x) || Double.isInfinite(x)) throw new IllegalArgumentException(v);
		return x;
	}

	private static float flt(String v) {
		return (float) dbl(v);
	}

	private static float prob(String v) {
		float x = flt(v);
		if (x > 1) throw new IllegalArgumentException(v);
		return x;
	}

	private static int intero(String v) {
		int x = Integer.parseInt(v.trim());
		if (x < 0) throw new IllegalArgumentException(v);
		return x;
	}

	private static int[] lista(String v) {
		int[] r = Arrays.stream(v.split("[,;\\s]+")).filter(s -> !s.isEmpty()).mapToInt(ConfigRegole::intero).toArray();
		if (r.length == 0) throw new IllegalArgumentException(v);
		return r;
	}
}
