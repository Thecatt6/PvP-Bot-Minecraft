package com.autoattacco;

import java.util.Random;

import static com.autoattacco.ConfigRegole.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Modalità "Solo regole ottimali": il bot gioca il PvP 1.8.9 come lo giocano i migliori, con regole fisse.
 * La rete neurale sceglie SOLO la mira (il mouse); tasti, clic, slot, canna e cibo li decidono queste regole.
 *
 * Come funziona il PvP 1.8 (da cui vengono le regole):
 * - Dopo un colpo l'avversario è invulnerabile per 10 tick (0,5 s): i clic in quel tempo non fanno niente.
 *   Si vede dal suo hurtTime (10 appena colpito, poi scende a 0). Quindi si clicca quando torna colpibile
 *   e il mirino è su di lui ("hit select").
 * - Un colpo mentre scatti dà molto più contraccolpo, ma dopo il colpo lo scatto si azzera. Per riaverlo
 *   bisogna lasciare W e ripremerla (W-tap) o premere S un attimo (S-tap, se sei troppo vicino):
 *   così ogni colpo è un colpo in scatto e l'avversario non riesce a rispondere (combo).
 * - La portata è 3 blocchi dagli occhi alla hitbox: chi colpisce per primo al limite della portata vince lo
 *   scambio. Per questo durante l'invulnerabilità si tiene la distanza giusta e si rientra quando
 *   l'avversario torna colpibile.
 * - Strafe: muoversi di lato (A/D) mentre si combatte rende difficile la mira avversaria. Si va dalla parte
 *   lontana dal suo mirino e si cambia lato quando il suo mirino ti raggiunge (counter strafe).
 * - Jump reset: saltare nel tick in cui vieni colpito riduce il contraccolpo orizzontale.
 * - Canna: si lancia a media distanza (3,5-6,5 blocchi) mentre ti viene incontro, per colpire per primo; poi
 *   si torna subito alla spada (cambiare slot ritira l'amo).
 * - Mela d'oro / zuppa: con la vita bassa e l'avversario lontano.
 *
 * Casualità: quasi ogni numero (durata di strafe e W-tap, momento del clic, distanze, quando lanciare e
 * ritirare la canna, jump reset, quando mangiare) viene estratto a caso dentro un intervallo che funziona,
 * così lo schema non si legge. Le estrazioni si rifanno a ogni colpo, a ogni tratto o a ogni lancio.
 *
 * Umano (scheda "Umano"): tempi di reazione agli eventi, percezione imperfetta (distanza, invulnerabilità,
 * mirino avversario), fasi di gioco che durano qualche secondo (normale, aggressivo, prudente) ed errori ogni
 * tanto, che crescono con la stanchezza. Ogni gruppo si accende e si spegne a parte.
 *
 * Tutti i numeri (e quali regole usare) si cambiano in .minecraft/autoattacco/regole_ottimali.properties:
 * vedi ConfigRegole. Il file si ricarica da solo quando lo salvi.
 *
 * Combattimento moderno (1.9-1.21, "Combattimento: Moderno" nella schermata, scheda Moderno):
 * - Ogni arma ha una ricarica (spada 12,5 tick): un colpo prima del tempo fa meno danno, e sotto l'84,8% di
 *   carica non escono né critico né colpo in scatto. Si clicca con la carica fra CARICA_MIN e CARICA_MAX.
 * - Per ogni scambio sceglie a caso fra critico (salta con la carica a metà, così cade quando è carico, e
 *   colpisce cadendo senza scatto: danno x1,5) e colpo in scatto con W-tap (contraccolpo). Dopo un critico tiene
 *   W (meno contraccolpo); il critico lo cerca solo da vicino.
 * - Hit select moderno: appena l'avversario ti colpisce rispondi subito in scatto (prendi meno contraccolpo).
 * - Mentre ricarica tiene la distanza al limite della portata e rientra quando è carico.
 * - Scudo (mano secondaria): lo alza mentre ricarica se l'avversario è vicino e probabilmente carico, lo
 *   abbassa prima di colpire (con lo scudo alzato non si attacca). Funziona dopo 5 tick.
 * - Se l'avversario para: passa all'ascia, colpisce (lo scudo si disattiva per 5 secondi) e torna alla spada.
 *   Contro uno scudo alzato la spada non clicca.
 *
 * Il PvP contro giocatori resta solo in locale (Bersagli.valido), come per il resto del bot.
 */
public final class RegoleOttimali {
	private RegoleOttimali() {}

	// I numeri regolabili sono in ConfigRegole (file regole_ottimali.properties).

	// Stato
	private static final StatoBersaglioPvP statoBersaglio = new StatoBersaglioPvP();
	private static int tick;
	private static int ultimoClic = -100, tickDaColpo = 100;
	private static int hurtBersaglioPrima, hurtMioPrima;
	private static int reset = -1;         // tick dal colpo durante il W/S-tap (-1 = niente)
	private static boolean stap;
	private static int durataReset, ritardoReset;
	private static int hurtClic = 1, ritardoClic;
	private static double distanzaIdeale = 2.8, troppoVicino = 2.2, distanzaSalti = 8.0;
	private static int saltoTra = -1;     // jump reset in ritardo: fra quanti tick saltare
	private static int lato, tickLato;     // -1 sinistra, 1 destra, 0 niente
	private static int durataTratto;
	private static boolean inPausa, counterDeciso;
	private static float sogliaCounter = 6f;
	private static int prossimaCanna;
	private static double sogliaCanna = 5.0;
	private static float erroreCanna = 8f;
	private static int attesaCanna = 9, ritardoLancio = 1, ritornoCanna;
	private static int mangia = -1, slotCibo = -1;
	private static float vitaMela = 10f, vitaZuppa = 13f;
	private static double distanzaSicura = 7.0;
	// Umano
	private static int tickNuovoBersaglio = 999, reazioneBersaglio;
	private static boolean aperturaClassica;
	private static boolean primoColpoDato;
	private static int reazioneCounter;
	private static double rumoreDistanza;
	private static float rumoreMirino;
	private static int fase, tickFase, durataFase = 80; // 0 normale, 1 aggressivo, 2 prudente
	private static int colpiPresiDiFila, tickCombattimento;
	// Moderno
	private static double sogliaCarica = 0.95, sogliaSalto = 0.48;
	private static boolean critico, ultimoClicInScatto;
	private static int attesaCritico = 4, tickPronto;
	private static int scudoTick = -1, durataScudoOra;
	private static int reazioneAscia, ritornoSpada;
	// Abitudini
	private static int accovacciato;
	private static boolean tempismoClassico = true;
	private static boolean tenevaSpazio;
	private static Boolean provaPressioneClassica;
	private static Boolean provaDistanzaDuello;
	private static Boolean provaMiraApertura;
	private static Boolean provaClicSincrono;

	static void provaClassico(boolean candidato, long seme) {
		tempismoClassico = candidato;
		BotNeurale.semeProva(seme);
	}

	static void terminaProvaClassico() {
		tempismoClassico = true;
		provaPressioneClassica = null;
		provaDistanzaDuello = null;
		provaMiraApertura = null;
		provaClicSincrono = null;
		BotNeurale.semeProva(null);
	}

	static void provaPressioneClassica(Boolean attiva) {
		provaPressioneClassica = attiva;
	}

	static void provaDistanzaDuello(Boolean attiva) {
		provaDistanzaDuello = attiva;
	}

	static void provaMiraApertura(Boolean attiva) {
		provaMiraApertura = attiva;
	}

	static void provaClicSincrono(Boolean attivo) {
		provaClicSincrono = attivo;
	}

	static boolean miraApertura(Entity bersaglio) {
		boolean usaMira = provaMiraApertura != null ? provaMiraApertura : MIRA_APERTURA;
		return usaMira && aperturaClassica && !primoColpoDato && bersaglio != null
				&& bersaglio.getId() == statoBersaglio.id && tickNuovoBersaglio >= 2 && tickNuovoBersaglio < 18;
	}

	public static void azzera() {
		ConfigRegole.assicura();
		Random rnd = BotNeurale.casuale();
		tick = 0;
		ultimoClic = -100;
		tickDaColpo = 100;
		hurtBersaglioPrima = 0;
		hurtMioPrima = 0;
		statoBersaglio.azzera();
		tenevaSpazio = false;
		reset = -1;
		saltoTra = -1;
		lato = 0;
		tickLato = 0;
		durataTratto = 0;
		inPausa = false;
		counterDeciso = false;
		prossimaCanna = 0;
		mangia = -1;
		slotCibo = -1;
		tickNuovoBersaglio = 999;
		reazioneBersaglio = 0;
		aperturaClassica = false;
		primoColpoDato = false;
		reazioneCounter = 0;
		rumoreDistanza = 0;
		rumoreMirino = 0;
		fase = 0;
		tickFase = 0;
		durataFase = scegli(DURATA_FASE, rnd);
		colpiPresiDiFila = 0;
		tickCombattimento = 0;
		ultimoClicInScatto = false;
		scudoTick = -1;
		accovacciato = 0;
		nuovoColpo(rnd);
		nuovaCanna(rnd);
		nuoveSoglieCibo(rnd);
	}

	/** Nuove estrazioni per il prossimo scambio: momento del clic, distanze, W/S-tap. */
	private static void nuovoColpo(Random rnd) {
		hurtClic = scegli(HURT_CLIC, rnd);
		ritardoClic = scegli(RITARDO_CLIC, rnd);
		distanzaIdeale = tra(IDEALE_MIN, IDEALE_MAX, rnd);
		troppoVicino = tra(VICINO_MIN, VICINO_MAX, rnd);
		distanzaSalti = tra(SALTI_MIN, SALTI_MAX, rnd);
		ritardoReset = scegli(RITARDO_RESET, rnd);
		// Umano: tempo per accorgersi che è di nuovo colpibile, e a volte sbaglia di un tick quando finisce
		if (REAZIONI) ritardoClic += scegli(REAZIONE_CLIC, rnd);
		if (PERCEZIONE && rnd.nextFloat() < ERRORE_INVULNERABILITA) {
			hurtClic = Math.max(0, Math.min(3, hurtClic + (rnd.nextBoolean() ? 1 : -1)));
		}
		// moderno: con quanta carica colpire, quando saltare per il critico, critico o colpo in scatto
		sogliaCarica = tra(CARICA_MIN, CARICA_MAX, rnd);
		sogliaSalto = tra(SALTO_CRITICO_MIN, SALTO_CRITICO_MAX, rnd);
		attesaCritico = scegli(ATTESA_CRITICO, rnd);
		float probCritico = fase() == 1 ? Math.min(1f, PROB_CRITICO * 1.25f) : PROB_CRITICO;
		critico = CRITICI && rnd.nextFloat() < probCritico;
		tickPronto = 0;
		statoBersaglio.scudoDeciso = false;
	}

	/** Un errore "da umano" con probabilità prob, che cresce con la stanchezza (minuti di combattimento). */
	private static boolean sbaglia(float prob, Random rnd) {
		if (!ERRORI || prob <= 0) return false;
		double stanchezza = STANCHEZZA_MINUTI <= 0 ? 0 : Math.min(1.0, tickCombattimento / (STANCHEZZA_MINUTI * 1200.0));
		return rnd.nextDouble() < Math.min(1.0, prob * (1 + stanchezza * (STANCHEZZA_X - 1)));
	}

	/**
	 * Fasi di gioco: normale, aggressivo (più vicino, canna più spesso) o prudente (più lontano). Ognuna dura
	 * qualche secondo; con la vita bassa è più facile la prudente, dopo troppi colpi presi di fila l'aggressiva.
	 */
	private static void aggiornaFase(LocalPlayer p, Random rnd) {
		if (!FASI) {
			fase = 0;
			return;
		}
		if (fase != 1 && COLPI_PER_AGGRESSIVO > 0 && colpiPresiDiFila >= COLPI_PER_AGGRESSIVO) {
			fase = 1;
			tickFase = 0;
			durataFase = scegli(DURATA_FASE, rnd);
			colpiPresiDiFila = 0;
			return;
		}
		if (++tickFase < durataFase) return;
		tickFase = 0;
		durataFase = scegli(DURATA_FASE, rnd);
		float r = rnd.nextFloat();
		float prudente = p.getHealth() <= 8f ? Math.min(1f, PROB_PRUDENTE * 2f) : PROB_PRUDENTE;
		if (r < prudente) fase = 2;
		else if (r < prudente + PROB_AGGRESSIVO) fase = 1;
		else fase = 0;
	}

	/** La fase attuale da mostrare nella schermata, o null se le fasi sono spente. */
	public static String faseTesto() {
		if (!FASI) return null;
		return fase == 1 ? "AGGRESSIVO" : fase == 2 ? "PRUDENTE" : "NORMALE";
	}

	/** 0 normale, 1 aggressivo, 2 prudente. */
	public static int fase() {
		return FASI ? fase : 0;
	}

	/** Nuove estrazioni per il prossimo lancio della canna. */
	private static void nuovaCanna(Random rnd) {
		sogliaCanna = tra(CANNA_MIN, CANNA_MAX, rnd);
		erroreCanna = (float) tra(ERRORE_CANNA_MIN, ERRORE_CANNA_MAX, rnd);
		attesaCanna = scegli(ATTESA_CANNA, rnd);
		ritardoLancio = scegli(RITARDO_LANCIO, rnd);
		ritornoCanna = scegli(RITORNO_CANNA, rnd);
	}

	/** Nuove soglie di vita e distanza per mangiare. */
	private static void nuoveSoglieCibo(Random rnd) {
		vitaMela = (float) tra(MELA_MIN, MELA_MAX, rnd);
		vitaZuppa = (float) tra(ZUPPA_MIN, ZUPPA_MAX, rnd);
		distanzaSicura = tra(SICURA_MIN, SICURA_MAX, rnd);
	}

	/** true mentre c'è una sequenza da non interrompere (canna lanciata o cibo in corso). */
	public static boolean occupato() {
		return statoBersaglio.canna >= 0 || mangia >= 0 || statoBersaglio.ascia >= 0 || scudoTick >= 0;
	}

	/** La modalità mista ha cliccato (anche se l'ha deciso la rete): serve a riconoscere i colpi a segno. */
	public static void clicFatto() {
		ultimoClic = tick;
		LocalPlayer p = Minecraft.getInstance().player;
		ultimoClicInScatto = p != null && p.isSprinting();
	}

	/** Il bersaglio: quello che la rete sta mirando (entro 6 blocchi), altrimenti il giocatore o il mob più vicino. */
	public static LivingEntity bersaglio(Minecraft mc) {
		LocalPlayer p = mc.player;
		Entity mirato = Bersagli.bersaglioMirato(mc, true);
		if (mirato instanceof LivingEntity le) return le;
		Player giocatore = Bersagli.primoValido(Bersagli.giocatoriVicini(mc, RAGGIO),
				g -> Bersagli.giocatoreValido(mc, g) && p.hasLineOfSight(g));
		if (giocatore != null) return giocatore;
		return Bersagli.primoValido(Bersagli.mobVicini(mc, RAGGIO_MOB),
				m -> Bersagli.valido(mc, m) && p.hasLineOfSight(m));
	}

	/**
	 * Decide tutti i tasti, i clic e lo slot. {@code azione} arriva azzerata (la rete non sceglie niente
	 * tranne la mira, che BotNeurale aggiunge dopo).
	 * @return lo slot da tenere in mano
	 */
	public static int applica(Minecraft mc, LocalPlayer p, float[] azione) {
		Random rnd = BotNeurale.casuale();
		// Se hai cambiato regole_ottimali.properties, lo ricarica (controlla al massimo una volta al secondo)
		String ricaricato = ConfigRegole.controlla();
		if (ricaricato != null) p.sendOverlayMessage(Component.literal(ricaricato));
		tick++;
		tickDaColpo++;
		int slotAttuale = p.getInventory().getSelectedSlot();
		int slotArma = slotArma(p);
		boolean moderno = !Impostazioni.combattimento18();
		LivingEntity g = bersaglio(mc);
		Player avversario = g instanceof Player giocatore ? giocatore : null;
		boolean tempoClassico = !moderno && avversario != null && tempismoClassico
				&& CombattimentoClassico.mondoPrivato(mc);
		aperturaClassica = tempoClassico;
		boolean pressioneClassica = tempoClassico && (provaPressioneClassica == null || provaPressioneClassica)
				&& Oggetti.categoria(p.getMainHandItem()) == Oggetti.SPADA;
		boolean combo = PressioneCombo.attiva && pressioneClassica;
		boolean colpoConfermato = CombattimentoClassico.consumaColpo(avversario);

		// Vengo colpito? (per il jump reset)
		boolean colpitoOra = p.hurtTime > hurtMioPrima;
		hurtMioPrima = p.hurtTime;
		if (colpitoOra) colpiPresiDiFila++;

		if (g == null) {
			int slotCannaRitiro = statoBersaglio.canna >= 0 && p.fishing != null
					? trovaSlot(p, Oggetti.CANNA) : -1;
			statoBersaglio.nessunBersaglio();
			reset = -1;
			saltoTra = -1;
			lato = 0;
			inPausa = false;
			tenevaSpazio = false;
			primoColpoDato = false;
			scudoTick = -1;
			int s = mangia(p, azione, Double.MAX_VALUE, rnd);
			if (s >= 0) return s;
			if (slotCannaRitiro >= 0) {
				azione[Osservazione.CLIC_DESTRO] = 1;
				return slotCannaRitiro;
			}
			return slotArma >= 0 ? slotArma : slotAttuale;
		}

		// Il mio colpo è andato a segno? (l'hurtTime dell'avversario risale subito dopo un mio clic)
		boolean avevaCannaLanciata = statoBersaglio.canna >= 0 && p.fishing != null;
		boolean cambioBersaglio = statoBersaglio.seleziona(g.getId());
		int slotCannaRitiro = cambioBersaglio && avevaCannaLanciata ? trovaSlot(p, Oggetti.CANNA) : -1;
		if (cambioBersaglio) {
			hurtBersaglioPrima = g.hurtTime;
			tenevaSpazio = false;
			primoColpoDato = false;
			// nuovo bersaglio: un umano ci mette un po' ad accorgersene e a reagire
			tickNuovoBersaglio = 0;
			reazioneBersaglio = REAZIONI ? scegli(REAZIONE_BERSAGLIO, rnd) : 0;
		} else {
			tickNuovoBersaglio++;
		}
		boolean colpoStimato = g.hurtTime > hurtBersaglioPrima && tick - ultimoClic <= 3;
		if (tempoClassico ? colpoConfermato : colpoStimato) {
			primoColpoDato = true;
			tickDaColpo = 0;
			// errore: ogni tanto si dimentica il W-tap
			// (moderno: dopo un critico niente W-tap, si tiene W per prendere meno contraccolpo)
			boolean serveReset = !moderno || ultimoClicInScatto;
			reset = SPRINT_RESET && serveReset && !sbaglia(PROB_SALTA_WTAP, rnd) ? 0 : -1;
			colpiPresiDiFila = 0;
			nuovoColpo(rnd);
			// abitudine (1.8): qualche clic in più mentre è ancora invulnerabile, come fai tu
			statoBersaglio.clicExtra = Impostazioni.combattimento18() ? scegli(CLIC_EXTRA, rnd) : 0;
		}
		hurtBersaglioPrima = g.hurtTime;

		Vec3 occhi = p.getEyePosition();
		double dist = Math.sqrt(g.getBoundingBox().distanceToSqr(occhi));
		double[] err = Bersagli.errori(p, g.getBoundingBox().getCenter());
		float erroreOriz = (float) err[0];
		boolean possoScattare = p.getFoodData().getFoodLevel() > 6;

		// --- Umano: percezione, fase, stanchezza, reazione al bersaglio ---
		if (PERCEZIONE) {
			if (tick % 5 == 0) rumoreDistanza = rnd.nextGaussian() * ERRORE_DISTANZA;
			if (tick % 4 == 0) rumoreMirino = (float) (rnd.nextGaussian() * ERRORE_MIRINO_AVVERSARIO);
		} else {
			rumoreDistanza = 0;
			rumoreMirino = 0;
		}
		double distReale = dist;
		dist = Math.max(0, dist + rumoreDistanza); // da qui in poi: la distanza come la "vede" il bot
		if (distReale < 8) tickCombattimento++;
		aggiornaFase(p, rnd);
		int faseOra = fase();
		double spostaFase = faseOra == 1 ? -AGGRESSIVO_PIU_VICINO : faseOra == 2 ? PRUDENTE_PIU_LONTANO : 0;
		boolean reagito = tickNuovoBersaglio >= reazioneBersaglio;

		// --- Moderno: carica dell'attacco, colpi dell'avversario, scudo suo ---
		double carica = p.getAttackStrengthScale(0.5f);
		boolean suoSwing = g.isSwinging();
		if (suoSwing && !statoBersaglio.suoSwingPrima) {
			statoBersaglio.suoUltimoColpo = 0;
			statoBersaglio.scudoDeciso = false; // nuovo scambio: si può decidere di nuovo se parare
		} else {
			statoBersaglio.suoUltimoColpo++;
		}
		statoBersaglio.suoSwingPrima = suoSwing;
		boolean luiPara = moderno && g.isBlocking();
		if (!luiPara) statoBersaglio.asciaDecisa = false;
		if (moderno && HIT_SELECT_MODERNO && !cambioBersaglio && colpitoOra
				&& dist <= PORTATA + 0.3 && rnd.nextFloat() < PROB_HIT_SELECT) {
			statoBersaglio.hitSelectTra = REAZIONI ? scegli(REAZIONE_HIT_SELECT, rnd) : 0;
		}

		// --- Cibo: ha la precedenza se la vita è bassa e l'avversario è lontano ---
		int slotMangia = mangia(p, azione, dist, rnd);
		if (slotMangia >= 0) {
			tenevaSpazio = false;
			statoBersaglio.canna = -1;
			statoBersaglio.presaA = -1;
			scudoTick = -1;
			statoBersaglio.ascia = -1;
			statoBersaglio.asciaColpitoA = -1;
			// mentre mangi ti allontani all'indietro (si guarda ancora l'avversario)
			if (dist < distanzaSicura + 3) muoviVerso(azione, erroreOriz + 180f);
			return slotMangia;
		}

		// --- Movimento base: verso l'avversario, in scatto ---
		muoviVerso(azione, erroreOriz);
		azione[Osservazione.SCATTO] = possoScattare ? 1 : 0;

		boolean frontale = combo && PressioneCombo.frontale(p, avversario);

		// Salti: per scavalcare un blocco, e scatto+salto quando è lontano (si arriva prima)
		if (p.onGround() && p.horizontalCollision) azione[Osservazione.SALTO] = 1;
		if (SALTI && (!frontale || distReale > PORTATA + 7) && p.onGround() && dist > distanzaSalti && Math.abs(erroreOriz) < 30f) azione[Osservazione.SALTO] = 1;

		// Jump reset: salto quando mi colpisce, se sono a terra e gli vado incontro (di solito subito,
		// a volte un tick dopo, ogni tanto per niente)
		double variazione = combo ? PressioneCombo.variazione(p, avversario) : 0;
		boolean recupero = !combo || (distReale > PORTATA - 0.5 && variazione > 0 && tickDaColpo > 6);
		if (recupero && JUMP_RESET && colpitoOra && p.onGround() && dist < PORTATA + 1.5 && rnd.nextFloat() < PROB_JUMP_RESET) {
			saltoTra = REAZIONI ? scegli(REAZIONE_SALTO, rnd) : (rnd.nextFloat() < PROB_JUMP_TARDI ? 1 : 0);
		}
		if (!recupero) saltoTra = -1;
		if (saltoTra >= 0) {
			if (saltoTra == 0) azione[Osservazione.SALTO] = 1;
			saltoTra--;
		}

		// --- Strafe vicino all'avversario (casuale) ---
		// In un duello classico, recupera distanza e direzione prima di girare attorno al rivale.
		boolean inseguimento = tempoClassico
				&& (dist > PORTATA || Math.abs(erroreOriz) > 40f);
		double limiteStrafe = DISTANZA_STRAFE;
		if (combo) {
			// Taglia la traiettoria prima dello scambio, ma rincorri in linea retta dopo il rinculo.
			if (frontale) limiteStrafe = Math.min(DISTANZA_STRAFE + 2.5, PORTATA + 2.5);
			inseguimento = Math.abs(erroreOriz) > 30f
					|| (!frontale && dist > PORTATA)
					|| (variazione > 0.08 && distReale > PORTATA + 0.3);
		}
		if (STRAFE && dist < limiteStrafe && !inseguimento) {
			tickLato++;
			float suo = erroreSuo(g, p) + rumoreMirino;
			statoBersaglio.tickMirinoSuMe = Math.abs(suo) < sogliaCounter
					? statoBersaglio.tickMirinoSuMe + 1 : 0;
			int lontanoDalMirino = suo > 0 ? -1 : 1;
			int voluto = lato;
			boolean nuovoTratto = false;
			if (lato == 0 && !inPausa) {
				// appena arrivato vicino: parte dalla parte lontana dal suo mirino
				voluto = lontanoDalMirino;
				nuovoTratto = true;
			} else if (!inPausa && !counterDeciso && tickLato >= TRATTO_MIN_COUNTER && Math.abs(suo) < sogliaCounter
					&& dist < PORTATA + 0.5 && p.hurtTime == 0
					&& statoBersaglio.tickMirinoSuMe > reazioneCounter) {
				// counter strafe: il suo mirino mi ha raggiunto e può colpirmi -> di solito cambio lato
				counterDeciso = true;
				if (rnd.nextFloat() < PROB_COUNTER) {
					voluto = -lato;
					nuovoTratto = true;
				}
			} else if (tickLato >= durataTratto) {
				// fine del tratto: pausa, lato a caso, o lontano dal suo mirino
				float r = rnd.nextFloat();
				if (!inPausa && r < PROB_PAUSA) voluto = 0;
				else if (r < PROB_PAUSA + PROB_LATO_CASUALE) voluto = rnd.nextFloat() < LATO_SINISTRA ? -1 : 1;
				else voluto = lontanoDalMirino;
				nuovoTratto = true;
			}
			if (nuovoTratto) {
				lato = voluto;
				inPausa = voluto == 0;
				tickLato = 0;
				durataTratto = inPausa ? scegli(PAUSA, rnd) : scegli(TRATTO, rnd) + rnd.nextInt(-1, 2);
				sogliaCounter = COUNTER_MIN + rnd.nextFloat() * (COUNTER_MAX - COUNTER_MIN);
				counterDeciso = false;
				reazioneCounter = REAZIONI ? scegli(REAZIONE_COUNTER, rnd) : 0;
			}
			azione[Osservazione.SINISTRA] = lato < 0 ? 1 : 0;
			azione[Osservazione.DESTRA] = lato > 0 ? 1 : 0;
			// vicino lo strafe è sempre con W (W+A / W+D), così lo scatto resta
		} else {
			lato = 0;
			tickLato = 0;
			inPausa = false;
		}

		// --- Abitudine: accovacciarsi ogni tanto in combattimento (quanto spesso e per quanto, come te) ---
		if (pressioneClassica) {
			accovacciato = 0;
		} else if (accovacciato > 0) {
			azione[Osservazione.ACCOVACCIATO] = 1;
			accovacciato--;
		} else if (PROB_ACCOVACCIATO > 0 && dist < DISTANZA_STRAFE && rnd.nextDouble() < PROB_ACCOVACCIATO) {
			accovacciato = scegli(DURATA_ACCOVACCIATO, rnd);
		}

		// --- Distanza durante la sua invulnerabilità: non entrargli addosso, rientra quando torna colpibile ---
		boolean ricarica = moderno ? carica < sogliaCarica - 0.2 : g.hurtTime > 3;
		if (!pressioneClassica && dist < distanzaIdeale + spostaFase - 0.3 && ricarica) {
			azione[Osservazione.AVANTI] = 0;
			if (dist < troppoVicino + spostaFase * 0.5) azione[Osservazione.INDIETRO] = 1;
		}
		boolean usaDistanzaDuello = provaDistanzaDuello != null ? provaDistanzaDuello : DISTANZA_DUELLO;
		// Conserva spazio per seguire la mira se si arriva quasi a contatto.
		boolean spazioRavvicinato = distReale < Math.min(1.65, PORTATA * 0.6) || tenevaSpazio;
		if (!combo && tempoClassico && (pressioneClassica ? spazioRavvicinato : usaDistanzaDuello)
				&& statoBersaglio.canna < 0
				&& Oggetti.daMischia(p.getMainHandItem())) {
			DistanzaDuello.Movimento movimento = DistanzaDuello.scegli(pressioneClassica ? distReale : dist, PORTATA,
					troppoVicino + spostaFase * 0.5, erroreOriz, tenevaSpazio);
			tenevaSpazio = movimento != DistanzaDuello.Movimento.AVVICINA;
			if (tenevaSpazio) azione[Osservazione.AVANTI] = 0;
			if (movimento == DistanzaDuello.Movimento.ARRETRA) {
				azione[Osservazione.INDIETRO] = 1;
				azione[Osservazione.SCATTO] = 0;
			}
		} else {
			tenevaSpazio = false;
		}

		// --- Sprint reset dopo ogni colpo a segno: W-tap, o S-tap se troppo vicino (durate e inizio a caso) ---
		if (combo) {
			PressioneCombo.regola(azione, distReale, variazione, erroreOriz, reset == 0 && frontale, colpitoOra, g.hurtTime);
			reset = -1;
		} else if (pressioneClassica) {
			// Dopo il colpo confermato, rilascia W per un tick e riprendi subito la rincorsa.
			// Se il rinculo ha già portato fuori portata il rivale, continua a seguirlo.
			if (reset == 0 && distReale <= PORTATA && azione[Osservazione.AVANTI] == 1) {
				azione[Osservazione.AVANTI] = 0;
				azione[Osservazione.SCATTO] = 0;
			}
			reset = -1;
		}
		if (tempoClassico && dist > PORTATA) reset = -1;
		if (reset >= 0) {
			if (reset == 0) {
				stap = dist < troppoVicino + 0.3;
				if (rnd.nextFloat() < PROB_TAP_SCAMBIATO) stap = !stap;
				durataReset = stap ? scegli(DURATA_STAP, rnd) : scegli(DURATA_WTAP, rnd);
			}
			int inizioReset = tempoClassico ? 0 : ritardoReset + 1;
			if (reset >= inizioReset && reset < inizioReset + durataReset) {
				azione[Osservazione.AVANTI] = 0;
				azione[Osservazione.SCATTO] = 0;
				if (stap) azione[Osservazione.INDIETRO] = 1;
			}
			if (++reset >= inizioReset + durataReset) reset = -1;
		}
		if (azione[Osservazione.AVANTI] == 1) azione[Osservazione.INDIETRO] = 0;

		// --- Moderno: critici (salto con la carica a metà, colpo cadendo senza scatto) ---
		boolean critEff = moderno && critico && CRITICI && dist < CRITICO_ENTRO && !p.isInWater()
				&& statoBersaglio.hitSelectTra < 0;
		if (critEff && statoBersaglio.ascia < 0 && scudoTick < 0) {
			if (p.onGround() && reagito && dist < PORTATA + 0.6 && carica >= sogliaSalto && !luiPara) {
				azione[Osservazione.SALTO] = 1;
			}
			if (!p.onGround()) {
				azione[Osservazione.SCATTO] = 0;
				// il critico non esce in scatto: un tick senza W ferma lo scatto, poi si riprende W senza scattare
				if (p.isSprinting() && carica >= sogliaCarica - 0.25) azione[Osservazione.AVANTI] = 0;
			}
		}

		// --- Moderno: scudo nella mano secondaria mentre ricarichi ---
		ItemStack secondaria = p.getOffhandItem();
		boolean hoScudo = moderno && SCUDO && Oggetti.categoria(secondaria) == Oggetti.SCUDO
				&& !p.getCooldowns().isOnCooldown(secondaria);
		if (scudoTick >= 0) {
			scudoTick++;
			boolean abbassa = !hoScudo || scudoTick > durataScudoOra || dist > SCUDO_DISTANZA + 1.5
				|| (carica >= sogliaCarica - 0.1 && dist <= PORTATA + 0.5)
				|| statoBersaglio.hitSelectTra >= 0 || luiPara;
			if (abbassa) scudoTick = -1;
		} else if (hoScudo && reagito && !statoBersaglio.scudoDeciso && dist < SCUDO_DISTANZA
				&& carica < SCUDO_SOTTO && statoBersaglio.suoUltimoColpo >= 8 && p.hurtTime == 0
				&& statoBersaglio.ascia < 0) {
			statoBersaglio.scudoDeciso = true;
			float pr = Oggetti.categoria(g.getMainHandItem()) == Oggetti.ASCIA ? PROB_SCUDO_CONTRO_ASCIA : PROB_SCUDO;
			if (rnd.nextFloat() < pr) {
				scudoTick = 0;
				durataScudoOra = scegli(DURATA_SCUDO, rnd);
			}
		}
		if (scudoTick >= 0) {
			azione[Osservazione.TIENI_DESTRO] = 1; // con la spada in mano para lo scudo della mano secondaria
			azione[Osservazione.SCATTO] = 0;
		}

		// --- Moderno: ascia contro il suo scudo (lo disattiva per 5 secondi), poi di nuovo spada ---
		int slotAscia = trovaSlot(p, Oggetti.ASCIA);
		boolean miroLui = mc.hitResult instanceof EntityHitResult eh && eh.getEntity() == g;
		if (statoBersaglio.ascia < 0 && moderno && ASCIA_SCUDO && luiPara && !statoBersaglio.asciaDecisa
				&& slotAscia >= 0 && slotAscia != slotArma && dist < PORTATA + 1.0 && reagito
				&& statoBersaglio.canna < 0) {
			statoBersaglio.asciaDecisa = true;
			if (rnd.nextFloat() < PROB_ASCIA) {
				statoBersaglio.ascia = 0;
				reazioneAscia = REAZIONI ? scegli(REAZIONE_ASCIA, rnd) : 1;
				ritornoSpada = scegli(RITORNO_SPADA, rnd);
				statoBersaglio.asciaColpitoA = -1;
				scudoTick = -1;
			}
		}
		if (statoBersaglio.ascia >= 0) {
			int passo = statoBersaglio.ascia++;
			if (slotAscia < 0 || passo > reazioneAscia + 25) {
				statoBersaglio.ascia = -1;
			} else if (passo >= reazioneAscia) {
				if (statoBersaglio.asciaColpitoA < 0) {
					// prima cambia slot, dal tick dopo colpisce (anche senza ricarica: lo scudo si disattiva lo stesso)
					if (slotAttuale == slotAscia && miroLui && dist <= PORTATA) {
						azione[Osservazione.CLIC_SINISTRO] = 1;
						ultimoClic = tick;
						ultimoClicInScatto = p.isSprinting();
						statoBersaglio.asciaColpitoA = passo;
					} else if (!luiPara && passo > reazioneAscia + 2) {
						statoBersaglio.ascia = -1; // l'ha abbassato da solo
					}
					if (statoBersaglio.ascia >= 0) return slotAscia;
				} else if (passo - statoBersaglio.asciaColpitoA < ritornoSpada) {
					return slotAscia;
				} else {
					statoBersaglio.ascia = -1;
				}
			}
		}

		// --- Canna (distanza, mira, attese e ritorno alla spada estratti a caso per ogni lancio) ---
		int slotCanna = trovaSlot(p, Oggetti.CANNA);
		boolean inCombo = tickDaColpo < 12;
		if (CANNA && reagito && statoBersaglio.canna < 0 && slotCanna >= 0 && slotArma >= 0
				&& !inCombo && tick >= prossimaCanna
				&& Math.abs(dist - sogliaCanna) < FINESTRA_CANNA && Math.abs(erroreOriz) < erroreCanna
				&& g.hurtTime == 0 && p.fishing == null) {
			if (rnd.nextFloat() < PROB_SALTA_CANNA) {
				// lascia passare questa occasione: riprova fra poco, a un'altra distanza
				prossimaCanna = tick + 5 + rnd.nextInt(8);
				nuovaCanna(rnd);
			} else {
				statoBersaglio.canna = 0;
				statoBersaglio.presaA = -1;
				// errore: ogni tanto la lancia in ritardo
				if (sbaglia(PROB_CANNA_TARDI, rnd)) ritardoLancio += 2 + rnd.nextInt(3);
			}
		}
		if (statoBersaglio.canna >= 0) {
			int fase = statoBersaglio.canna++;
			boolean presa = fase > ritardoLancio
					&& (g.hurtTime > 0 || (p.fishing != null && p.fishing.getHookedIn() != null));
			if (presa && statoBersaglio.presaA < 0) statoBersaglio.presaA = fase;
			boolean fine = dist < 2.6 || fase > ritardoLancio + attesaCanna || slotCanna < 0
					|| (fase > ritardoLancio + 1 && p.fishing == null)
					|| (statoBersaglio.presaA >= 0 && fase - statoBersaglio.presaA >= ritornoCanna);
			if (fine) {
				statoBersaglio.canna = -1; // cambiare slot ritira l'amo
				nuovaCanna(rnd); // estrazioni nuove per il prossimo lancio (non a metà sequenza)
			} else {
				if (fase == ritardoLancio && p.fishing == null) {
					azione[Osservazione.CLIC_DESTRO] = 1; // prima cambia slot, poi lancia
					// in fase aggressiva la ricarica è più corta
					prossimaCanna = tick + (int) Math.round(scegli(RICARICA_CANNA, rnd) * (faseOra == 1 ? 0.7 : 1.0));
				}
				return slotCanna;
			}
		}
		if (slotCannaRitiro >= 0) {
			azione[Osservazione.CLIC_DESTRO] = 1;
			return slotCannaRitiro;
		}

		// --- Clic con l'arma: solo se il mirino è sull'avversario e può essere colpito ---
		int slot = slotArma >= 0 ? slotArma : slotAttuale;
		boolean colpibile;
		if (!moderno) {
			// Una caduta utile può ancora aggiungere danno durante la finestra del colpo precedente.
			boolean cadutaCritica = tempoClassico && !p.onGround() && p.fallDistance > 0
					&& p.getDeltaMovement().y < 0 && !p.isSprinting() && !p.isInWater() && !p.onClimbable();
			colpibile = !HIT_SELECT || g.hurtTime <= (tempoClassico ? 1 : hurtClic) || cadutaCritica;
		} else if ((luiPara && Oggetti.categoria(p.getMainHandItem()) != Oggetti.ASCIA) || scudoTick >= 0 || g.hurtTime > 1) {
			colpibile = false; // contro lo scudo serve l'ascia, non la spada; col mio scudo alzato non si attacca
		} else if (statoBersaglio.hitSelectTra >= 0) {
			// hit select: risponde subito al suo colpo, in scatto, appena può (dopo la reazione)
			if (statoBersaglio.hitSelectTra > 0) {
				statoBersaglio.hitSelectTra--;
				colpibile = false;
			} else {
				colpibile = carica >= 0.85;
				if (colpibile || carica < 0.5) statoBersaglio.hitSelectTra = -1; // fatto, o troppo scarico: lascia stare
			}
		} else if (critEff) {
			boolean pronto = carica >= sogliaCarica;
			tickPronto = pronto ? tickPronto + 1 : 0;
			boolean cadendo = !p.onGround() && p.fallDistance > 0 && p.getDeltaMovement().y < 0 && !p.isSprinting();
			colpibile = pronto && (cadendo || tickPronto > attesaCritico);
		} else {
			colpibile = carica >= sogliaCarica;
		}
		boolean usaClicSincrono = provaClicSincrono != null ? provaClicSincrono : CLIC_SINCRONO;
		boolean puoSincronizzare = tempoClassico && usaClicSincrono && Impostazioni.soloRegole()
				&& mc.gui.screen() == null && (miroLui || Math.abs(erroreOriz) < 35f);
		if (reagito && (miroLui || puoSincronizzare) && colpibile && dist <= PORTATA && slotAttuale == slot) {
			// ogni tanto aspetta un tick in più prima di cliccare (più il tempo di reazione, se acceso)
			if (tempoClassico || (statoBersaglio.tickColpibile++ >= ritardoClic
					&& !sbaglia(PROB_CLIC_MANCATO, rnd))) {
				if (puoSincronizzare) {
					ClicDuello.prenota(p, avversario, slot);
				} else {
					azione[Osservazione.CLIC_SINISTRO] = 1;
					ultimoClic = tick;
					ultimoClicInScatto = p.isSprinting() && azione[Osservazione.SCATTO] == 1;
				}
			}
		} else {
			statoBersaglio.tickColpibile = 0;
			// abitudine (1.8): clic in più mentre l'avversario è ancora invulnerabile (non fanno danno, non contano come colpi)
			if (statoBersaglio.clicExtra > 0 && !moderno && miroLui && g.hurtTime > hurtClic && slotAttuale == slot
					&& rnd.nextFloat() < 0.35f) {
				azione[Osservazione.CLIC_SINISTRO] = 1;
				statoBersaglio.clicExtra--;
			}
		}
		return slot;
	}

	/** Tasti WASD per andare nella direzione che sta a {@code gradi} rispetto a dove guardi (0 = avanti). */
	private static void muoviVerso(float[] azione, float gradi) {
		float a = Mth.wrapDegrees(gradi);
		float abs = Math.abs(a);
		azione[Osservazione.AVANTI] = abs < 67.5f ? 1 : 0;
		azione[Osservazione.INDIETRO] = abs > 112.5f ? 1 : 0;
		boolean lato = abs > 22.5f && abs < 157.5f;
		// errore positivo = è alla mia destra (lo yaw cresce girando a destra)
		azione[Osservazione.DESTRA] = lato && a > 0 ? 1 : 0;
		azione[Osservazione.SINISTRA] = lato && a < 0 ? 1 : 0;
	}

	/** Errore della mira dell'avversario verso di me (gradi, positivo = sono alla sua destra). */
	private static float erroreSuo(LivingEntity g, LocalPlayer p) {
		Vec3 suoi = g.getEyePosition();
		Vec3 io = p.getBoundingBox().getCenter();
		float yaw = (float) (Mth.atan2(io.z - suoi.z, io.x - suoi.x) * (180.0 / Math.PI)) - 90.0f;
		return Mth.wrapDegrees(yaw - g.getYHeadRot());
	}

	/**
	 * Mangia una mela d'oro (o altro cibo) o beve una zuppa quando serve e l'avversario è abbastanza lontano.
	 * @return lo slot del cibo mentre mangia, -1 se non mangia
	 */
	private static int mangia(LocalPlayer p, float[] azione, double dist, Random rnd) {
		if (mangia >= 0) {
			mangia++;
			ItemStack inMano = p.getInventory().getItem(slotCibo);
			int cat = Oggetti.categoria(inMano);
			if (cat == Oggetti.ZUPPA) {
				// zuppa (soup PvP): un tick per cambiare slot, un clic destro, fatto
				if (mangia == 2) azione[Osservazione.CLIC_DESTRO] = 1;
				if (mangia > 3) mangia = -1;
				return mangia < 0 ? -1 : slotCibo;
			}
			boolean staMangiando = p.isUsingItem() && Oggetti.categoria(p.getUseItem()) == Oggetti.CIBO;
			if (cat != Oggetti.CIBO || (!staMangiando && mangia > 3) || mangia > 45) {
				mangia = -1;
				return -1;
			}
			azione[Osservazione.TIENI_DESTRO] = 1;
			return slotCibo;
		}
		if (!CIBO) return -1;
		float vita = p.getHealth();
		int zuppa = trovaSlot(p, Oggetti.ZUPPA);
		if (zuppa >= 0 && vita <= vitaZuppa) {
			slotCibo = zuppa;
			mangia = 0;
			nuoveSoglieCibo(rnd);
			return slotCibo;
		}
		int cibo = slotMela(p);
		boolean fame = p.getFoodData().getFoodLevel() <= 6;
		boolean serve = (vita <= vitaMela && dist > distanzaSicura)
				|| (vita <= vitaMela + MELA_LONTANO_IN_PIU && dist > distanzaSicura * 2)
				|| (fame && dist > distanzaSicura);
		if (cibo >= 0 && serve && p.getAbsorptionAmount() <= 0) {
			slotCibo = cibo;
			mangia = 0;
			nuoveSoglieCibo(rnd);
			azione[Osservazione.TIENI_DESTRO] = 1;
			return slotCibo;
		}
		return -1;
	}

	/** Lo slot della mela d'oro, altrimenti di un altro cibo, o -1. */
	private static int slotMela(LocalPlayer p) {
		int altro = -1;
		for (int s = 0; s < Osservazione.N_SLOT; s++) {
			ItemStack st = p.getInventory().getItem(s);
			if (st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE)) return s;
			if (altro < 0 && Oggetti.categoria(st) == Oggetti.CIBO) altro = s;
		}
		return altro;
	}

	/** Spada, poi ascia, poi mano vuota (mai l'arco, che il bot tenderebbe). -1 se non c'è niente. */
	private static int slotArma(LocalPlayer p) {
		int s = trovaSlot(p, Oggetti.SPADA);
		if (s < 0) s = trovaSlot(p, Oggetti.ASCIA);
		if (s < 0) s = trovaSlot(p, Oggetti.VUOTO);
		return s;
	}

	private static int scegli(int[] valori, Random rnd) {
		return valori[rnd.nextInt(valori.length)];
	}

	private static double tra(double min, double max, Random rnd) {
		return min + rnd.nextDouble() * (max - min);
	}

	private static int trovaSlot(LocalPlayer p, int categoria) {
		int sel = p.getInventory().getSelectedSlot();
		if (Oggetti.categoria(p.getInventory().getItem(sel)) == categoria) return sel;
		for (int s = 0; s < Osservazione.N_SLOT; s++) {
			if (Oggetti.categoria(p.getInventory().getItem(s)) == categoria) return s;
		}
		return -1;
	}
}
