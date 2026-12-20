package com.autoattacco;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import com.autoattacco.mixin.MouseHandlerAccessor;
import com.autoattacco.mixin.SmoothDoubleAccessor;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Il bot: a ogni tick calcola le osservazioni, le passa alla rete allenata sui tuoi dati
 * e "preme i tasti" che la rete sceglie. I clic passano dagli stessi tasti del gioco,
 * quindi Minecraft li tratta come clic veri (ricarica, colpi a vuoto, piazzare, mangiare...).
 */
public final class BotNeurale {
	private BotNeurale() {
	}

	@FunctionalInterface
	interface CampionatoreRotazioneFrame {
		void campiona(float yaw, float pitch);
	}

	// ===== Impostazioni =====

	/** true = sceglie a caso secondo le probabilità della rete (più umano). false = soglia 0.5. */
	private static final boolean CAMPIONA = true;

	/** true = il bot si ferma da solo se la vita scende sotto VITA_MINIMA. Ora è spento: combatte fino alla fine. */
	private static final boolean FERMATI_A_VITA_BASSA = false;

	/** Sotto questa vita (cuori x2) si ferma, se FERMATI_A_VITA_BASSA è true. */
	private static final float VITA_MINIMA = 6.0f;

	/** Non cammina in avanti verso lava o precipizi (salvo accovacciato, per i ponti). */
	private static final boolean PROTEZIONE_LAVA_E_BURRONI = true;

	/** Usa il tuo profilo di mira quando c'è un bersaglio vicino (più preciso della rete). */
	private static final boolean MIRA_DA_PROFILO = true;

	/**
	 * true = in combattimento (avversario permesso entro 6 blocchi) il mouse non resta mai fermo: il bot
	 * sceglie sempre un movimento. false (di base) = copia anche le tue pause in combattimento: tu tieni il
	 * mouse fermo il 9-13% dei tick anche con l'avversario vicino, e con true il bot sembrava nervoso.
	 * Se lo cambi, cambia anche MAI_FERMO in valuta.py e ricalibra con --calibra.
	 */
	private static final boolean MAI_FERMO_IN_COMBATTIMENTO = false;

	/**
	 * Clic sinistri a vuoto: senza nessun bersaglio entro 6 blocchi e con il mirino sul nulla (né entità né
	 * blocchi) passa solo questa frazione dei clic che vuole la rete. Tu il 95% dei clic li fai con l'avversario
	 * entro 6 blocchi; la rete invece da 6 a 12 blocchi cliccava 15-20 volte più di te. 1 = nessun filtro.
	 */
	private static final float CLIC_A_VUOTO = 0.05f;

	/**
	 * Registra le partite del bot (osservazioni e azioni, stesso formato delle tue) in
	 * .minecraft/autoattacco/dati_bot/: allena.py non le legge, servono a capire dove il bot si perde.
	 */
	private static final boolean REGISTRA_PARTITE_BOT = true;

	/** Butta solo le ciotole vuote (mai la spada o altro per sbaglio). */
	private static final boolean BUTTA_SOLO_CIOTOLE = true;

	// ========================

	private static ReteNeurale rete;
	/** Rete solo mira (mira.json), null se non c'è. */
	private static ReteMira reteMira;
	private static boolean attivo;
	private static Random casualeProva;
	private static final Memoria memoria = new Memoria();
	private static final int[] idxPrecipizio = new int[8], idxLava = new int[8];
	// ===== Correzioni: clic su G e giochi tu, il bot impara da quello che fai; altro clic su G e riprende lui =====
	/** true mentre correggi (dopo un clic su G): il bot non tocca tasti né mouse e registra quello che fai tu. */
	private static boolean presoIo;
	private static float[] ossPrimaTua;
	private static float yawPrimaTuo, pitchPrimaTuo;
	private static int clicSx, clicDx, clicButta;
	private static boolean colpoTuo, colpoTuoGiocatore;

	/** Dove sta "bersaglio_presente" nelle osservazioni; subito dopo ci sono errore_oriz ed errore_vert. */
	private static int idxBersaglio;
	// Tempo di reazione: per ogni nuovo bersaglio il bot aspetta quanto aspetteresti tu
	private static int idReazione = -1;
	private static int ritardoReazione;
	// Arco: dopo quanti tick di carica rilasciare questo tiro (-1 = non sta tirando)
	private static int rilascioArco = -1;
	private static int idReazioneArco = -1;
	private static int ritardoArco;
	// Palle di neve e spleef: tempo di reazione per bersaglio
	private static int idReazionePunt = -1;
	private static int ritardoPunt;
	// Impostazione "pausa quando la finestra perde il focus" com'era prima di accendere il bot
	private static Boolean pausaPrima = null;
	// Mangiare (mele d'oro, cibo): una volta iniziato finisce, come fai tu
	private static int mangiaTick = -1, slotMangia, confermaMangia;
	// Ultime rotazioni fatte (gradi), per non superare mai i tuoi limiti reali
	private static final float[] storiaOriz = new float[100], storiaVert = new float[100];
	private static int posStoria;
	private static final float[] giroPrecedenteMira = new float[2];
	private static Boolean provaMiraStabile;
	// Attivo solo quando un GameTest raccoglie i delta applicati a ogni fotogramma.
	private static CampionatoreRotazioneFrame campionatoreRotazioneFrame;
	// Tasti si/no scelti al tick prima (per tenerli premuti come te, non a scatti)
	private static final float[] statoTasti = new float[Osservazione.AZIONI_SI_NO];
	// Chi ha deciso la mira in questo tick (per il diario)
	private static String fonteMira = "";
	private static final FluiditaMira filtroMira = new FluiditaMira();

	static String statoMira() {
		if (!attivo || presoIo) return "Controllo manuale";
		String rete = fonteMira.startsWith("mira") ? "Dedicata" : fonteMira.startsWith("rete") ? "Principale" : "Altra mira";
		if (fonteMira.contains("+aggancio")) {
			float peso = fonteMira.startsWith("mira") ? ConfigRegole.aggancioReteMira() : ConfigRegole.aggancioMira();
			return rete + " · aggancio " + Math.round(100 * peso) + "%";
		}
		if (fonteMira.contains("+apertura")) return rete + " · apertura";
		if (fonteMira.contains("+correzione") || fonteMira.contains("+lontano")) return rete + " · correzione";
		if (fonteMira.startsWith("mira") && ConfigRegole.miraLibera()) return "Dedicata libera · 0%";
		return rete;
	}
	// Rifornimento zuppe in corso
	private static boolean rifornendo;
	private static int daSpostare, prossimoSpostamento, chiusuraTra;

	public static boolean attivo() {
		return attivo;
	}

	static void semeProva(Long seme) {
		casualeProva = seme == null ? null : new Random(seme);
	}

	static void provaMiraStabile(Boolean attiva) {
		provaMiraStabile = attiva;
	}

	static void campionatoreRotazioneFrame(CampionatoreRotazioneFrame campionatore) {
		campionatoreRotazioneFrame = campionatore;
	}

	static Random casuale() {
		return casualeProva == null ? ThreadLocalRandom.current() : casualeProva;
	}

	public static Path fileModello() {
		return Registratore.cartellaBase().resolve("modello.json");
	}

	/** Chiamato quando il bot (o tu) colpisce un'entità. */
	public static void colpoDato(boolean suGiocatore) {
		memoria.colpoDato();
		if (presoIo) {
			colpoTuo = true;
			colpoTuoGiocatore |= suGiocatore;
		} else if (attivo) {
			RegistroBot.segnaColpo(suGiocatore);
		}
	}

	/** true mentre stai correggendo il bot (modalità G attiva). */
	public static boolean presoIo() {
		return presoIo;
	}

	/** Clic fatti da te durante una correzione, contati a inizio tick come fa la registrazione normale. */
	public static void aggiungiClic(int sinistri, int destri, int butta) {
		clicSx += sinistri;
		clicDx += destri;
		clicButta += butta;
	}

	/** Prova ad accendere il bot. Restituisce il messaggio da mostrare. */
	public static String avvia(Minecraft mc) {
		Path f = fileModello();
		if (!Files.exists(f)) {
			return "§cManca il modello: allena la rete e metti modello.json in " + f.getParent();
		}
		try {
			rete = ReteNeurale.carica(f);
		} catch (IOException | RuntimeException e) {
			AutoAttaccoClient.LOG.error("Modello non valido", e);
			return "§cmodello.json non valido: " + e.getMessage();
		}
		if (!Arrays.equals(rete.nomiIngresso, Osservazione.NOMI) || rete.nomiUscita.length < Osservazione.N_AZIONI
				|| !Arrays.equals(Arrays.copyOf(rete.nomiUscita, Osservazione.N_AZIONI), Osservazione.NOMI_AZIONI)) {
			rete = null;
			return "§cIl modello è stato allenato con un'altra versione della mod: registra e riallena.";
		}
		if (rete.rotazioneMax != Osservazione.ROTAZIONE_MAX) {
			rete = null;
			return "§cModello vecchio (rotazione max diversa): rilancia allena.py, le registrazioni vanno bene.";
		}
		// Rete solo mira: facoltativa, se manca o non va la mira la fa la rete grande come prima
		reteMira = null;
		String msgMira = "";
		Path fileMira = Registratore.cartellaBase().resolve("mira.json");
		if (Files.exists(fileMira)) {
			try {
				reteMira = ReteMira.carica(fileMira);
				msgMira = " - mira: tua";
			} catch (IOException | RuntimeException e) {
				AutoAttaccoClient.LOG.error("mira.json non valido", e);
				msgMira = " - §cmira.json non valido: " + e.getMessage() + "§7";
			}
		}
		idxBersaglio = Arrays.asList(Osservazione.NOMI).indexOf("bersaglio_presente");
		for (int k = 0; k < 8; k++) {
			idxPrecipizio[k] = Arrays.asList(Osservazione.NOMI).indexOf("dir" + (k * 45) + "_precipizio");
			idxLava[k] = Arrays.asList(Osservazione.NOMI).indexOf("dir" + (k * 45) + "_lava");
		}
		memoria.azzera();
		RegolePvP.azzera();
		RegoleOttimali.azzera();
		idReazione = -1;
		idReazioneArco = -1;
		idReazionePunt = -1;
		rilascioArco = -1;
		rifornendo = false;
		mangiaTick = -1;
		confermaMangia = 0;
		java.util.Arrays.fill(statoTasti, 0f);
		java.util.Arrays.fill(storiaOriz, 0f);
		java.util.Arrays.fill(storiaVert, 0f);
		Arrays.fill(giroPrecedenteMira, 0f);
		azzeraRotazione();
		azzeraResiduoMira();
		ClicDuello.azzera();
		azzeraInseguimento();
		EffettiBot.azzera();
		attivo = true;
		CombattimentoClassico.aggiorna(mc);
		if (casualeProva == null) {
			DiarioBot.apri();
			if (REGISTRA_PARTITE_BOT) RegistroBot.apri();
		}
		presoIo = false;
		RegistroCorrezioni.azzeraTotali();
		// Il bot continua a giocare anche se clicchi su un'altra finestra: niente menu di pausa
		// quando Minecraft perde il focus (si ripristina quando spegni il bot)
		if (pausaPrima == null) pausaPrima = mc.options.pauseOnLostFocus;
		mc.options.pauseOnLostFocus = false;
		String pvp = Bersagli.pvpConsentito(mc) ? "PvP attivo (server locale)" : "solo mob (server non locale)";
		return "§aBot: ON §7- " + pvp + (rete.haMemoria() ? " - rete GRU" : "") + msgMira;
	}

	public static void ferma(Minecraft mc) {
		azzeraRotazione();
		attivo = false;
		CombattimentoClassico.ferma();
		DiarioBot.chiudi();
		RegistroBot.chiudi();
		RegistroCorrezioni.fine();
		presoIo = false;
		if (pausaPrima != null) {
			mc.options.pauseOnLostFocus = pausaPrima;
			pausaPrima = null;
		}
		rilasciaTasti(mc.options);
	}

	/**
	 * true se il bot deve continuare a giocare anche con una schermata aperta: solo il menu di pausa (Esc) e la
	 * schermata del bot, e solo se "Continua con Esc" è attivo. Con un'altra finestra in primo piano il bot gioca
	 * già (all'avvio toglie la pausa quando Minecraft perde il focus).
	 */
	public static boolean giocaConMenu(Minecraft mc) {
		Screen s = mc.gui.screen();
		return attivo && !presoIo && mc.player != null && (s instanceof PauseScreen || s instanceof SchermataBot)
				&& ConfigRegole.giocaConMenu();
	}

	/**
	 * Blocco di sicurezza: chiamato da Minecraft prima di ogni attacco mentre il bot è acceso.
	 * Se il mirino è su qualcuno che il bot non deve colpire (giocatori fuori dai server locali, compagni di squadra,
	 * tuoi animali, villager...), annulla l'attacco.
	 */
	public static boolean deveAnnullareAttacco(Minecraft mc) {
		return attivo && mc.hitResult instanceof EntityHitResult eh && !Bersagli.valido(mc, eh.getEntity());
	}

	/** Chiamato dal gioco dopo l'aggiornamento del mirino e subito prima della lettura dei clic. */
	public static void clicDuelloPrimaDeiTasti(Minecraft mc) {
		if (!attivo || presoIo) {
			ClicDuello.annulla();
			return;
		}
		int slot = ClicDuello.provaClic(mc);
		if (slot >= 0) {
			RegoleOttimali.clicFatto();
			memoria.segnaClicUltimoTick(slot);
			RegistroBot.segnaClicInAttesa(slot);
			RegistroCorrezioni.segnaClicContesto(slot);
			DiarioBot.segnaClicInAttesa();
		}
	}

	public static void tick(Minecraft mc) {
		ClicDuello.annulla();
		LocalPlayer p = mc.player;
		Options opt = mc.options;
		CombattimentoClassico.aggiorna(mc);
		// G: correzione. Si chiude con un altro clic su G, o se muori (il bot riprende da solo dopo il respawn).
		// Se apri un menu mentre correggi, il pezzo di correzione si chiude e ne riparte uno nuovo quando lo chiudi.
		if (!p.isAlive()) AutoAttaccoClient.smettiDiCorreggere();
		boolean vuoiControllo = AutoAttaccoClient.prendoIoPremuto();
		if (!p.isAlive() || vuoiControllo || (mc.gui.screen() != null && !giocaConMenu(mc))) {
			azzeraRotazione();
		} else {
			completaRotazione(mc);
		}
		if (presoIo && (!vuoiControllo || !p.isAlive() || mc.gui.screen() != null)) {
			lasciaControllo(mc, p, !vuoiControllo && p.isAlive() && mc.gui.screen() == null);
		}

		if (!p.isAlive()) {
			rilasciaTasti(opt); // morto: aspetta il respawn senza premere niente, poi riprende
			rete.azzeraMemoria(); // dopo il respawn la GRU riparte da zero, come all'inizio di una partita
			if (reteMira != null) reteMira.azzera();
			RegolePvP.azzera();
			RegoleOttimali.azzera();
			return;
		}
		if (FERMATI_A_VITA_BASSA && p.getHealth() < VITA_MINIMA) {
			ferma(mc);
			p.sendOverlayMessage(Component.literal("§eBot fermato: vita bassa"));
			return;
		}
		if (rifornendo) {
			rilasciaTasti(opt);
			rifornisci(mc);
			return;
		}
		if (mc.gui.screen() != null && !giocaConMenu(mc)) {
			rilasciaTasti(opt);
			return;
		}

		if (vuoiControllo) {
			controlloTuo(mc, p);
			return;
		}

		memoria.tick(p);
		float[] oss = Osservazione.calcola(mc, memoria);
		float[] uscita = rete.calcola(oss);
		float[] azione = new float[Osservazione.N_AZIONI];

		// --- Pulsanti si/no ---
		Random rnd = casuale();
		// Ogni tasto, con la sua "persistenza", resta com'era al tick prima; altrimenti si riestrae
		// dalla probabilità della rete. Così i tasti tenuti (W, scatto...) non vanno a scatti.
		for (int k = 0; k < Osservazione.AZIONI_SI_NO; k++) {
			float z = uscita[k] + (k == Osservazione.CLIC_SINISTRO ? rete.spostamentoClic : 0f);
			float prob = (float) (1.0 / (1.0 + Math.exp(-z)));
			if (CAMPIONA && rnd.nextFloat() < rete.persistenzaTasti[k]) azione[k] = statoTasti[k];
			else azione[k] = (CAMPIONA ? rnd.nextFloat() < prob : prob > 0.5f) ? 1 : 0;
			statoTasti[k] = azione[k];
		}
		escludi(azione, uscita, Osservazione.AVANTI, Osservazione.INDIETRO);
		escludi(azione, uscita, Osservazione.SINISTRA, Osservazione.DESTRA);
		if (PROTEZIONE_LAVA_E_BURRONI) proteggiDaBuchi(oss, azione);

		// --- Clic sinistro: se il mirino è su qualcuno da non colpire, niente clic ---
		// (c'è anche il blocco di sicurezza prima di ogni attacco)
		if (azione[Osservazione.CLIC_SINISTRO] == 1
				&& mc.hitResult instanceof EntityHitResult eh && !Bersagli.valido(mc, eh.getEntity())) {
			azione[Osservazione.CLIC_SINISTRO] = 0;
		}
		// --- Clic a vuoto: niente bersaglio entro 6 blocchi e mirino sul nulla -> passa solo CLIC_A_VUOTO ---
		if (azione[Osservazione.CLIC_SINISTRO] == 1 && oss[idxBersaglio] < 0.5f
				&& (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS)
				&& rnd.nextFloat() >= CLIC_A_VUOTO) {
			azione[Osservazione.CLIC_SINISTRO] = 0;
		}

		// --- Slot della hotbar ---
		// Se clicca usa lo slot "da colpo": così copia l'attribute swapping (cambio arma nel tick del
		// colpo e ritorno subito dopo). Minecraft usa lo slot scelto qui per il colpo del tick dopo.
		boolean clicca = azione[Osservazione.CLIC_SINISTRO] == 1;
		int gruppo = clicca ? Osservazione.SLOT_CLIC_INIZIO : Osservazione.SLOT_INIZIO;
		int slot = 0;
		for (int s = 1; s < Osservazione.N_SLOT; s++) {
			if (uscita[gruppo + s] > uscita[gruppo + slot]) slot = s;
		}
		// Persistenza dello slot (calibrata da valuta.py): senza, quando due slot sono quasi alla pari il bot
		// cambia avanti e indietro a ogni tick. Non vale per lo slot "da colpo" (attribute swapping).
		if (!clicca && CAMPIONA && rnd.nextFloat() < rete.persistenzaSlot) slot = p.getInventory().getSelectedSlot();
		// Mele d'oro e cibo: con la vita alta non li prende nemmeno (tu a vita piena non mangi). Sceglie lo slot
		// migliore fra quelli senza cibo, così non resta con la mela in mano senza attaccare.
		if (mangiaTick < 0 && !puoMangiare(p) && Oggetti.categoria(p.getInventory().getItem(slot)) == Oggetti.CIBO) {
			int altro = -1;
			for (int s = 0; s < Osservazione.N_SLOT; s++) {
				if (Oggetti.categoria(p.getInventory().getItem(s)) == Oggetti.CIBO) continue;
				if (altro < 0 || uscita[gruppo + s] > uscita[gruppo + altro]) altro = s;
			}
			if (altro >= 0) slot = altro;
		}
		// --- Regole di tattica PvP 1.8 (canna, strafe, W-tap, clic) con i tuoi numeri: solo con un avversario
		// permesso entro 12 blocchi. La mira resta alla rete. Vedi RegolePvP.
		// Modalità "Regole ottimali": la rete non sceglie niente tranne la mira. Tasti, clic, slot, canna e
		// cibo vengono da RegoleOttimali (PvP 1.8.9 fatto bene: hit select, W/S-tap, strafe, jump reset).
		boolean soloRegole = Impostazioni.soloRegole();
		// Modalità "Rete + ottimali": ogni tasto è una media pesata fra la rete e le regole ottimali (slider
		// Somiglianza nella schermata). Canna, cibo e slot restano alle regole.
		boolean mista = Impostazioni.mista();
		boolean ottimali = soloRegole || mista;
		int slotRegole;
		if (soloRegole) {
			java.util.Arrays.fill(azione, 0, Osservazione.GIRA_ORIZ, 0f);
			slotRegole = RegoleOttimali.applica(mc, p, azione);
		} else if (mista) {
			slotRegole = miscela(mc, p, uscita, azione, rnd);
		} else {
			boolean slotCibo = Oggetti.categoria(p.getInventory().getItem(slot)) == Oggetti.CIBO && puoMangiare(p);
			slotRegole = RegolePvP.applica(mc, p, azione, Math.round(memoria.tickDaColpoDato() * 20f), slotCibo);
		}
		boolean regole = slotRegole != -2;
		if (slotRegole >= 0) slot = slotRegole;
		if (regole) {
			clicca = azione[Osservazione.CLIC_SINISTRO] == 1;
			if (PROTEZIONE_LAVA_E_BURRONI) proteggiDaBuchi(oss, azione);
		}
		azione[Osservazione.SLOT_INIZIO + slot] = 1;
		if (clicca) azione[Osservazione.SLOT_CLIC_INIZIO + slot] = 1;
		if (p.getInventory().getSelectedSlot() != slot) p.getInventory().setSelectedSlot(slot);

		// --- Mangiare: decide quando come te, poi non si interrompe a metà ---
		if (!ottimali) gestisciMangiare(p, uscita, azione);
		else mangiaTick = -1;

		// --- Rete solo mira: un passo a ogni tick (con i tasti già decisi), anche se poi la mira la fa altro ---
		float[] uscitaMira = null;
		if (reteMira != null) {
			// dove sta il mirino sul corpo del bersaglio, con la sua hitbox vera
			Entity mirato = Bersagli.bersaglioMirato(mc, false);
			float[] der = mirato == null ? null : ReteMira.derivati(oss, idxBersaglio,
					mirato.getBoundingBox().getYsize(), mirato.getBoundingBox().getXsize());
			// Contro un mob la rete della mira lo vede come un giocatore (ha imparato solo contro giocatori)
			Entity bm = ottimali ? RegoleOttimali.bersaglio(mc) : RegolePvP.avversario(mc);
			float[] ossMira = bm instanceof LivingEntity le && !(bm instanceof Player) && ConfigRegole.reteMiraMob()
					? Osservazione.comeAvversario(oss, le, p, memoria) : oss;
			uscitaMira = reteMira.passo(ossMira, azione, der);
		}

		// --- Arco: mira e rilascio dal tuo profilo d'arco ---
		float[] giro = null;
		boolean arcoGestito = false;
		int inMano = Oggetti.categoria(p.getMainHandItem());
		fonteMira = "rete";
		if (p.getMainHandItem().getItem() instanceof BowItem && rete.profiloArco != null && !ottimali) {
			// L'arco lo tende/rilascia sempre il bot (mai clic destri singoli); la mira passa al
			// profilo arco solo mentre è teso, prima mira la rete come te
			arcoGestito = true;
			giro = miraArco(mc, azione);
			if (giro != null) fonteMira = "arco";
		} else {
			rilascioArco = -1;
			if (inMano == Oggetti.LANCIO && rete.profiloLancio != null) giro = miraLancio(mc);
			else if (inMano == Oggetti.PALA && rete.profiloPala != null) giro = miraSpleef(mc);
			if (giro != null) fonteMira = inMano == Oggetti.LANCIO ? "lancio" : "pala";
		}

		// --- Mira ---
		// Con la "mano" imparata (modelli nuovi) la rete fa tutta la mira tranne arco/lanci/spleef,
		// perché nella prova su una partita mai vista è più simile a te del profilo fisso.
		// La rete solo mira ha imparato dal PvP: la usa solo contro un giocatore. Contro i mob (o senza nessuno)
		// guarda in giro come facevi tu fuori dai combattimenti, quindi lì mira la rete grande come prima.
		Entity bersaglioMira = ottimali ? RegoleOttimali.bersaglio(mc) : RegolePvP.avversario(mc);
		Entity bersaglioProfilo = null;
		// La rete della mira insegue solo da vicino, con il bersaglio già vicino al mirino (entro 6 blocchi e
		// 40 gradi): è lì che ha imparato da te. Da lontano o per riprendere un bersaglio perso mira la formula
		// (aggancio): in gioco la rete, partendo con l'avversario lontano o fuori dal mirino, girava a caso e
		// finiva a guardare il cielo.
		boolean vicinoAlMirino = idxBersaglio >= 0 && oss[idxBersaglio] > 0.5f
				&& Math.abs(oss[idxBersaglio + 1] * 180f) < 40f && Math.abs(oss[idxBersaglio + 2] * 90f) < 40f;
		if (giro == null && uscitaMira != null && ConfigRegole.usaReteMira(regole) && vicinoAlMirino
				&& (bersaglioMira instanceof Player || (bersaglioMira != null && ConfigRegole.reteMiraMob()))) {
			giro = reteMira.estrai(uscitaMira, rnd, ConfigRegole.variabilitaMira());
			fonteMira = "mira";
		}
		if (giro == null && rete.mdnInizio < 0 && MIRA_DA_PROFILO && Oggetti.daMischia(p.getMainHandItem())) {
			bersaglioProfilo = Bersagli.bersaglioMirato(mc, true);
			giro = miraDaProfilo(mc, bersaglioProfilo);
			if (giro != null) fonteMira = "profilo";
		}
		if (giro == null) {
			boolean maiFermo = MAI_FERMO_IN_COMBATTIMENTO && Bersagli.bersaglioMirato(mc, true) != null;
			giro = rete.estraiRotazione(uscita, rnd, maiFermo);
			if (maiFermo) fonteMira = "rete_mai_fermo";
		}
		if (giro == null) {
			giro = new float[] {
					Mth.clamp(uscita[Osservazione.GIRA_ORIZ], -1f, 1f) * Osservazione.ROTAZIONE_MAX,
					Mth.clamp(uscita[Osservazione.GIRA_VERT], -1f, 1f) * Osservazione.ROTAZIONE_MAX};
		}
		// Correzione verso il bersaglio (calibrata da valuta.py --calibra-mira, per asse): da sola la rete
		// resta indietro rispetto all'avversario, sempre dallo stesso lato. Con questa piccola spinta sbaglia
		// quanto sbagli tu, non meno. Solo quando mira la rete (non arco, lanci, spleef).
		if ((rete.correzioneMiraOriz > 0 || rete.correzioneMiraVert > 0) && fonteMira.startsWith("rete")
				&& oss[idxBersaglio] > 0.5f) {
			giro[0] += rete.correzioneMiraOriz * oss[idxBersaglio + 1] * 180f;
			giro[1] += rete.correzioneMiraVert * oss[idxBersaglio + 2] * 90f;
			fonteMira += "+correzione";
		} else if (rete.correzioneMiraLontano > 0 && fonteMira.startsWith("rete") && oss[idxBersaglio] < 0.5f) {
			// Avversario oltre i 6 blocchi (calibrata a parte da valuta.py --calibra-mira): senza, da lontano il bot
			// non teneva l'avversario nel mirino e quindi non usava la canna. Solo verso un bersaglio permesso.
			Entity lontano = avversarioLontano(mc);
			if (lontano != null) {
				double[] err = Bersagli.errori(p, lontano.getBoundingBox().getCenter());
				giro[0] += (float) (rete.correzioneMiraLontano * err[0]);
				giro[1] += (float) (rete.correzioneMiraLontano * err[1]);
				fonteMira += "+lontano";
			}
		}
		// Aggancio mira (solo con le regole): lì i tasti li decidono le regole e la rete, allenata con mira e
		// movimento insieme, da sola oscilla. Si mescola la sua rotazione con la correzione esatta verso
		// l'avversario e si evita di andare oltre il bersaglio o nel verso sbagliato.
		boolean daMira = fonteMira.equals("mira");
		// Mira libera: la rete dedicata salta l'aggancio e i limiti appresi di velocità.
		boolean libera = daMira && ConfigRegole.miraLibera();
		float aggancio = libera ? 0f : daMira ? ConfigRegole.aggancioReteMira() : ConfigRegole.aggancioMira();
		Mob mobAContatto = aggiornaMobAContatto(mc, bersaglioMira, bersaglioProfilo);
		if (mobAContatto == null && regole && aggancio > 0f && (fonteMira.startsWith("rete") || daMira)) {
			Entity agganciato = bersaglioMira;
			if (agganciato != null) {
				// Punto di mira come te: all'altezza del corpo dove colpisci di solito (dalle tue registrazioni)
				AABB box = agganciato.getBoundingBox();
				double[] am = ConfigRegole.altezzaMira();
				double altezza = am[0];
				Vec3 punto = new Vec3((box.minX + box.maxX) / 2, box.minY + altezza * box.getYsize(), (box.minZ + box.maxZ) / 2);
				// Inseguimento come te (modello stimato dalle tue registrazioni): una parte dell'errore, più il
				// movimento dell'avversario degli ultimi tick (lo segui con il tuo ritardo), più la tua imprecisione;
				// dopo un tuo colpo per qualche tick insegui meno
				double[] err = Bersagli.errori(p, punto);
				double[] m = ConfigRegole.modelloMira();
				float forza = rilascioDopoColpo(rnd);
				aggiornaMoto(agganciato, p, punto);
				// In verticale tu non miri a un punto preciso: tieni il mirino in una fascia del corpo (busto alto e
				// testa) e correggi solo quando ne esci. Dentro la fascia nessuna correzione, fuori si rientra
				boolean fuoriVert = false;
				if (am[2] - am[1] > 0.02) {
					Vec3 occhi = p.getEyePosition();
					double cx = (box.minX + box.maxX) / 2, cz = (box.minZ + box.maxZ) / 2, h = box.getYsize();
					double alto = Bersagli.direzione(occhi, new Vec3(cx, box.minY + h * am[2], cz))[1];
					double basso = Bersagli.direzione(occhi, new Vec3(cx, box.minY + h * am[1], cz))[1];
					float ora = p.getXRot();
					if (ora < alto) {
						err[1] = alto - ora + 1;
						fuoriVert = true;
					} else if (ora > basso) {
						err[1] = basso - ora - 1;
						fuoriVert = true;
					} else {
						err[1] = 0;
					}
				}
				for (int asse = 0; asse < 2; asse++) {
					// L'imprecisione è già nel modello (rumore stimato da te): la deriva in più qui non si aggiunge
					float e = (float) err[asse];
					giro[asse] = (1f - aggancio) * giro[asse] + aggancio * insegui(asse, e, m, forza, rnd, asse == 1 && fuoriVert);
				}
				fonteMira += "+aggancio";
				EffettiBot.bersaglio(agganciato, punto, p.tickCount);
			}
		}
		// Effetti grafici: riquadro sull'avversario anche quando la mira non passa dall'aggancio
		if (!fonteMira.contains("aggancio")) {
			EffettiBot.bersaglio(regole ? bersaglioMira : null, null, p.tickCount);
		}
		if (mobAContatto != null) {
			MiraRavvicinata.correggi(p.getEyePosition(), p.getViewVector(1f), p.entityInteractionRange(),
					mobAContatto.getBoundingBox(), p.getYRot(), p.getXRot(), giro);
			if (giro[0] == 0f) residuoMira[0] = 0;
			if (giro[1] == 0f) residuoMira[1] = 0;
		}
		// In apertura la correzione può essere più ampia di quella di contatto; non deve sovrascriverla.
		if (mobAContatto == null && ottimali && (fonteMira.startsWith("rete") || fonteMira.startsWith("mira"))
				&& RegoleOttimali.miraApertura(bersaglioMira) && Oggetti.daMischia(p.getMainHandItem())
				&& MiraApertura.correggi(p.getEyePosition(), bersaglioMira.getBoundingBox(),
						p.entityInteractionRange(), p.getYRot(), p.getXRot(), giro)) {
			fonteMira += "+apertura";
		}
		// Mira della rete (grande o solo mira): mai a guardare il cielo o il terreno
		// (vale anche con la mira libera: non è un limite di velocità, solo mai a guardare cielo o terreno dritti,
		// cosa che tu non fai mai: nelle tue partite la testa sta fra -55 e +69 gradi)
		if (fonteMira.startsWith("rete") || fonteMira.startsWith("mira")) giro[1] = limitaInclinazione(p, giro[1]);
		// Mai oltre i tuoi limiti reali in 1, 10, 20 e 100 tick: niente giri su sé stesso
		if (rete.limitiRotazione != null && !libera) {
			// Mentre insegue un bersaglio vero valgono solo i limiti brevi (1 e 10 tick): quelli lunghi (20 e 100 tick)
			// servono a non far girare su sé stessa la rete quando guarda in giro, ma girando intorno a un mob che
			// ti gira attorno li superavi e la mira si bloccava (giro 0) finché il bersaglio non era perso
			// La mira a contatto salta l'aggancio normale, ma sta comunque inseguendo il mob: i limiti lunghi
			// possono saturarsi mentre gli giri intorno e bloccare proprio la correzione finale.
			boolean insegue = MiraStabile.insegueBersaglio(fonteMira, mobAContatto != null);
			giro[0] = limita(giro[0], storiaOriz, "oriz", insegue);
			giro[1] = limita(giro[1], storiaVert, "vert", insegue);
		}
		if (mobAContatto != null) fonteMira += "+contatto";
		boolean miraDellaRete = mobAContatto == null && (fonteMira.startsWith("rete") || fonteMira.startsWith("mira"));
		boolean smoothCamera = mc.options.smoothCamera;
		boolean limitaAccelerazione = provaMiraStabile != null ? provaMiraStabile : ConfigRegole.miraStabile();
		if (miraDellaRete && limitaAccelerazione) {
			// Il GCD quantizza la mira: consenti una variazione un po' maggiore per recuperare più in fretta.
			giro[0] = MiraStabile.limitaAccelerazione(giro[0], giroPrecedenteMira[0],
					MiraStabile.limiteAumento(smoothCamera, false));
			giro[1] = MiraStabile.limitaAccelerazione(giro[1], giroPrecedenteMira[1],
					MiraStabile.limiteAumento(smoothCamera, true));
		}
		boolean mirinoPrimaPersona = !smoothCamera && mc.options.getCameraType().isFirstPerson() && p.isScoping();
		preparaRotazione(mc.options.sensitivity().get(), smoothCamera, mirinoPrimaPersona, p.getXRot(), giro);
		giroPrecedenteMira[0] = miraDellaRete ? giro[0] : 0f;
		giroPrecedenteMira[1] = miraDellaRete ? giro[1] : 0f;
		storiaOriz[posStoria] = giro[0];
		storiaVert[posStoria] = giro[1];
		posStoria = (posStoria + 1) % storiaOriz.length;
		if (!ConfigRegole.rotazioneFluida()) completaRotazione(mc);
		azione[Osservazione.GIRA_ORIZ] = Mth.clamp(giro[0] / Osservazione.ROTAZIONE_MAX, -1f, 1f);
		azione[Osservazione.GIRA_VERT] = Mth.clamp(giro[1] / Osservazione.ROTAZIONE_MAX, -1f, 1f);

		// --- Tasti tenuti premuti: movimento, scavare, usare (mangiare, scudo, arco, piazzare) ---
		imposta(opt.keyUp, azione[Osservazione.AVANTI] == 1);
		imposta(opt.keyDown, azione[Osservazione.INDIETRO] == 1);
		imposta(opt.keyLeft, azione[Osservazione.SINISTRA] == 1);
		imposta(opt.keyRight, azione[Osservazione.DESTRA] == 1);
		imposta(opt.keyJump, azione[Osservazione.SALTO] == 1);
		imposta(opt.keySprint, azione[Osservazione.SCATTO] == 1);
		imposta(opt.keyShift, azione[Osservazione.ACCOVACCIATO] == 1);
		imposta(opt.keyAttack, azione[Osservazione.TIENI_SINISTRO] == 1);
		imposta(opt.keyUse, azione[Osservazione.TIENI_DESTRO] == 1);

		// --- Buttare (ciotole vuote) ---
		if (azione[Osservazione.BUTTA] == 1) {
			if (!BUTTA_SOLO_CIOTOLE || Oggetti.categoria(p.getMainHandItem()) == Oggetti.CIOTOLA) {
				KeyMapping.click(KeyMappingHelper.getBoundKeyOf(opt.keyDrop));
			} else {
				azione[Osservazione.BUTTA] = 0;
			}
		}

		// --- Aprire l'inventario per ricaricare le zuppe ---
		if (azione[Osservazione.APRI_INVENTARIO] == 1 && !iniziaRifornimento(mc)) {
			azione[Osservazione.APRI_INVENTARIO] = 0;
		}

		// --- Clic singoli: passano dal gioco come un clic vero ---
		if (azione[Osservazione.CLIC_SINISTRO] == 1) KeyMapping.click(KeyMappingHelper.getBoundKeyOf(opt.keyAttack));
		if (azione[Osservazione.CLIC_DESTRO] == 1 && !arcoGestito) {
			KeyMapping.click(KeyMappingHelper.getBoundKeyOf(opt.keyUse));
		}

		DiarioBot.scrivi(p, oss, uscita, azione, confermaMangia, mangiaTick, mista ? fonteMira + "+misto" : soloRegole ? fonteMira + "+regole_ottimali" : regole ? fonteMira + "+regole" : fonteMira);
		RegistroBot.tick(oss, azione, azione[Osservazione.CLIC_DESTRO] == 1 && !arcoGestito);
		RegistroCorrezioni.contesto(oss, azione, new float[] {azione[Osservazione.CLIC_SINISTRO],
				azione[Osservazione.CLIC_DESTRO] == 1 && !arcoGestito ? 1 : 0, 0, 0, -1, Osservazione.ROTAZIONE_MAX, 0});
		memoria.aggiungi(azione);
	}

	/**
	 * Mescola la rotazione della rete con l'errore verso il bersaglio (k = forza dell'aggancio), poi:
	 * non oltre il bersaglio (al massimo 1,2 volte l'errore + 1 grado) e, se l'errore è grande, quasi
	 * niente nel verso sbagliato.
	 */
	private static float aggancia(float rete, float errore, float k, float maxSbagliato) {
		float g = (1f - k) * rete + k * errore;
		if (Math.signum(g) != Math.signum(errore)) {
			if (Math.abs(errore) > 6f) {
				// lontano dal bersaglio e la rete gira dall'altra parte (es. persa a guardare il cielo): recupero,
				// si va verso il bersaglio (almeno un quarto dell'errore per tick, poi i tuoi limiti di velocità)
				g = errore * Math.max(k, 0.25f);
			} else {
				// vicino al bersaglio: nel verso sbagliato al massimo qualche grado (tu, già sul bersaglio, giri di più
				// di 10° solo l'1% dei tick; la rete da sola lo faceva il 4-7% delle volte: gli "scatti di testa")
				g = Mth.clamp(g, -maxSbagliato, maxSbagliato);
			}
		}
		if (Math.signum(g) == Math.signum(errore)) {
			float limite = Math.abs(errore) * 1.2f + 1f;
			g = Mth.clamp(g, -limite, limite);
		}
		return g;
	}

	// ===== Inseguimento come te =====
	/** Movimento angolare dell'avversario (gradi/tick) negli ultimi tick: [asse][0 = adesso, 1 = un tick fa...]. */
	private static final float[][] motoAvversario = new float[2][8];
	private static final double[] angoloPrima = new double[2];
	private static final float[] rumoreMira = new float[2];
	private static final float[] giroPrima = new float[2];
	/** Quanto si sposta la direzione del bersaglio per il TUO movimento (strafe, salti) nell'ultimo tick. */
	private static final float[] motoProprio = new float[2];
	private static Vec3 puntoPrima;
	private static int idInseguito = -1, fineRilascio = -1, tickMoto = Integer.MIN_VALUE;

	/** All'accensione: niente memoria dell'inseguimento di prima (era la causa dello scatto iniziale). */
	private static void azzeraInseguimento() {
		idInseguito = -1;
		fineRilascio = -1;
		tickMoto = Integer.MIN_VALUE;
		for (float[] st : motoAvversario) Arrays.fill(st, 0f);
		Arrays.fill(rumoreMira, 0f);
		Arrays.fill(giroPrima, 0f);
		Arrays.fill(motoProprio, 0f);
		puntoPrima = null;
		Arrays.fill(derivaMira, 0.0);
	}

	/**
	 * Aggiorna il movimento angolare del bersaglio visto da te, diviso in due parti:
	 * - quello che fa lui (lo segui con il tuo ritardo, lista Reazione mira);
	 * - quello causato da te (strafe, salti, avvicinarti): lo sai già mentre ti muovi, quindi si compensa subito
	 *   (Compensa movimento). Prima era tutto trattato come movimento dell'avversario, in ritardo: da vicino, con
	 *   lo strafe, la mira restava indietro e non colpiva.
	 */
	private static void aggiornaMoto(Entity e, LocalPlayer p, Vec3 punto) {
		Vec3 occhi = p.getEyePosition();
		double[] ora = Bersagli.direzione(occhi, punto);
		// Nuovo inseguimento anche se è lo stesso avversario ma il tick scorso non lo stavi inseguendo (bot appena
		// acceso, bersaglio perso e ritrovato, arco o cibo): altrimenti tutto quello che si è mosso nel frattempo
		// sembrava un movimento di un tick e il bot "scattava" per seguirlo
		boolean nuovo = e.getId() != idInseguito || p.tickCount != tickMoto + 1 || puntoPrima == null;
		idInseguito = e.getId();
		tickMoto = p.tickCount;
		if (nuovo) Arrays.fill(giroPrima, 0f);
		double[] verso = nuovo ? ora : Bersagli.direzione(occhi, puntoPrima);
		for (int asse = 0; asse < 2; asse++) {
			float[] st = motoAvversario[asse];
			System.arraycopy(st, 0, st, 1, st.length - 1);
			if (nuovo) {
				Arrays.fill(st, 0f);
				motoProprio[asse] = 0f;
			} else {
				st[0] = Mth.clamp((float) Mth.wrapDegrees(ora[asse] - verso[asse]), -15f, 15f);
				motoProprio[asse] = Mth.clamp((float) Mth.wrapDegrees(verso[asse] - angoloPrima[asse]), -20f, 20f);
			}
			angoloPrima[asse] = ora[asse];
		}
		puntoPrima = punto;
	}

	/** Dopo un tuo colpo, per qualche tick (lista Dopo il colpo) insegui meno: nelle tue partite l'errore lì cresce. */
	private static float rilascioDopoColpo(Random rnd) {
		int tc = Math.round(memoria.tickDaColpoDato() * 20f);
		if (tc == 0) fineRilascio = ConfigRegole.durataDopoColpo(rnd);
		return tc < fineRilascio ? ConfigRegole.forzaDopoColpo() : 1f;
	}

	/**
	 * Il giro di un tick come lo faresti tu, su un asse: guadagno x errore + segui x movimento dell'avversario
	 * negli ultimi tick (pesati con la lista Reazione mira) + imprecisione (rumore che dura qualche tick e cresce
	 * con il giro). Numeri stimati dalle tue registrazioni (tara_regole). Se l'avversario è lontano dal mirino
	 * (oltre 20°) uno scatto per riprenderlo, come fai tu.
	 * @param m {guadagno oriz, guadagno vert, segui oriz, segui vert, rumore oriz, rumore vert, rumore x giro, rho,
	 *          pesi dei ritardi 0..7}
	 */
	private static float insegui(int asse, float errore, double[] m, float forza, Random rnd, boolean fuoriHitbox) {
		if (Math.abs(errore) > 20f) {
			// Avversario lontano dal mirino: lo riprendi con un movimento che accelera piano (al massimo 4 gradi in
			// più per tick) fino a circa un quinto dell'errore per tick (massimo 15), non con uno scatto
			float voluto = Mth.clamp(errore * 0.2f, -15f, 15f);
			float g = giroPrima[asse] + Mth.clamp(voluto - giroPrima[asse], -4f, 4f);
			giroPrima[asse] = g;
			return g;
		}
		// fuori dalla hitbox in verticale si rientra come in orizzontale (il guadagno verticale piccolo vale dentro)
		double guadagno = fuoriHitbox ? Math.max(m[asse], m[0] * 0.7) : m[asse];
		double previsto = guadagno * errore * forza + ConfigRegole.compensaMovimento() * motoProprio[asse];
		double segui = 0;
		for (int l = 0; l < 8; l++) segui += m[8 + l] * motoAvversario[asse][l];
		previsto += m[2 + asse] * segui * forza;
		double rho = m[7];
		rumoreMira[asse] = (float) (rho * rumoreMira[asse] + Math.sqrt(1 - rho * rho) * rnd.nextGaussian());
		double dev = (m[4 + asse] + m[6] * Math.abs(previsto)) * ConfigRegole.variabilitaMira();
		float g = (float) (previsto + dev * rumoreMira[asse]);
		giroPrima[asse] = g;
		return g;
	}

	/**
	 * Inclinazione della testa: nelle tue registrazioni non vai mai oltre circa ±60° (cielo e terreno dritti non li
	 * guardi mai). La mira della rete non può portarla oltre il limite, e se ci è già torna indietro piano.
	 */
	private static float limitaInclinazione(LocalPlayer p, float giroVert) {
		float limite = ConfigRegole.inclinazioneMax();
		float ora = p.getXRot();
		if (ora < -limite) return Math.max(giroVert, Math.min(4f, -limite - ora));
		if (ora > limite) return Math.min(giroVert, -Math.min(4f, ora - limite));
		float dopo = ora + giroVert;
		if (dopo < -limite) return -limite - ora;
		if (dopo > limite) return limite - ora;
		return giroVert;
	}

	/** Errore della mira con l'aggancio {oriz, vert} in gradi: si sposta piano (processo di Ornstein-Uhlenbeck). */
	private static final double[] derivaMira = new double[2];

	private static void aggiornaDeriva(double[] em, Random rnd) {
		double tau = em[2];
		for (int a = 0; a < 2; a++) {
			double sigma = em[a];
			derivaMira[a] += -derivaMira[a] / tau + sigma * Math.sqrt(2.0 / tau) * rnd.nextGaussian();
			if (sigma == 0) derivaMira[a] = 0;
		}
	}

	private static int idMobAContatto = -1;

	private static Mob aggiornaMobAContatto(Minecraft mc, Entity bersaglioRegole, Entity bersaglioProfilo) {
		LocalPlayer p = mc.player;
		Entity bersaglio = bersaglioRegole;
		if (Oggetti.daMischia(p.getMainHandItem())) {
			if (bersaglio == null && mc.hitResult instanceof EntityHitResult hit && Bersagli.valido(mc, hit.getEntity())) {
				bersaglio = hit.getEntity();
			}
			if ((bersaglio == null || bersaglio instanceof Mob) && idMobAContatto != -1) {
				Entity precedente = mc.level.getEntity(idMobAContatto);
				if (precedente instanceof Mob mob && mob.isAlive() && Bersagli.valido(mc, mob)
						&& MiraRavvicinata.aContatto(p.getBoundingBox(), mob.getBoundingBox(), true)
						&& p.hasLineOfSight(mob)) {
					return mob;
				}
			}
			if (bersaglio == null) {
				bersaglio = bersaglioProfilo != null ? bersaglioProfilo : Bersagli.bersaglioMirato(mc, true);
			}
			if (bersaglio instanceof Mob mob && mob.isAlive()
					&& MiraRavvicinata.aContatto(p.getBoundingBox(), mob.getBoundingBox(), mob.getId() == idMobAContatto)) {
				idMobAContatto = mob.getId();
				return mob;
			}
		}
		idMobAContatto = -1;
		return null;
	}

	// ===== Rotazione fluida =====
	/** Conteggi interi di movimento {yaw, pitch}, previsti e già applicati nel tick. */
	private static final int[] passiDaFare = new int[2], passiFatti = new int[2];
	/** Delta continui pianificati per Smooth Camera, che filtra i movimenti nel MouseHandler vanilla. */
	private static final double[] gradiContinuiDaFare = new double[2], gradiContinuiFatti = new double[2];
	private static final RotazioneMouse.DeltaPendente deltaSmoothCameraPendente = new RotazioneMouse.DeltaPendente();
	/** Stato SmoothDouble che risulterebbe dal solo input umano del fotogramma. */
	private static RotazioneMouse.StatoSmooth statoSmoothFisicoX, statoSmoothFisicoY;
	private static final double[] residuoMira = new double[2];
	private static double scalaMouse;
	private static final float[] frazioneRotazione = new float[2];
	private static boolean rotazioneContinua, rotazioneContinuaNelMouse;
	private static boolean modalitaMouseInizializzata, smoothCameraPrima;

	private static void preparaRotazione(double sensibilita, boolean smoothCamera, boolean mirinoPrimaPersona,
	                                     float pitch, float[] giro) {
		// MouseHandler usa s^3*8 normalmente, s^3 col mirino in prima persona, e delta continui con smoothCamera.
		RotazioneMouse.Preparazione preparazione = RotazioneMouse.prepara(sensibilita, smoothCamera, mirinoPrimaPersona);
		double scala = preparazione.fattore();
		if (scala != scalaMouse || !modalitaMouseInizializzata || preparazione.continua() != smoothCameraPrima) azzeraResiduoMira();
		scalaMouse = scala;
		smoothCameraPrima = preparazione.continua();
		modalitaMouseInizializzata = true;
		rotazioneContinua = preparazione.continua();
		if (rotazioneContinua) {
			passiDaFare[0] = passiDaFare[1] = 0;
			passiFatti[0] = passiFatti[1] = 0;
			for (int asse = 0; asse < 2; asse++) {
				if (!Float.isFinite(giro[asse])) giro[asse] = 0f;
				if (asse == 1) giro[asse] = RotazioneMouse.limitaPitchContinuo(pitch, giro[asse]);
				gradiContinuiDaFare[asse] = giro[asse];
				gradiContinuiFatti[asse] = 0;
			}
			return;
		}
		gradiContinuiDaFare[0] = gradiContinuiDaFare[1] = 0;
		gradiContinuiFatti[0] = gradiContinuiFatti[1] = 0;
		float passo = RotazioneMouse.angolo(1, scalaMouse);
		for (int asse = 0; asse < 2; asse++) {
			if (!Float.isFinite(giro[asse]) || !Float.isFinite(passo) || passo <= 0f) {
				giro[asse] = 0f;
				residuoMira[asse] = 0;
				passiDaFare[asse] = 0;
				continue;
			}
			if (giro[asse] == 0f) {
				passiDaFare[asse] = 0;
				continue;
			}

			// Conserva la frazione di passo, così le correzioni fini non si perdono.
			RotazioneMouse.Passi quantizzati = RotazioneMouse.quantizza(giro[asse], passo, residuoMira[asse]);
			int interi = quantizzati.interi();
			int applicabili = asse == 1
					? RotazioneMouse.limitaPassiPitch(pitch, interi, passo, scalaMouse) : interi;
			residuoMira[asse] = interi == applicabili ? quantizzati.residuo() : 0;
			passiDaFare[asse] = applicabili;
			giro[asse] = RotazioneMouse.angolo(applicabili, scalaMouse);
		}
	}

	/** Chiamata prima di MouseHandler: programma i delta a passi interi o li accoda al filtro vanilla. */
	public static void rotazioneFotogramma(Minecraft mc, boolean mouseAfferrato) {
		LocalPlayer p = mc.player;
		boolean vuota = rotazioneContinua
				? gradiContinuiDaFare[0] == 0 && gradiContinuiDaFare[1] == 0
				: passiDaFare[0] == 0 && passiDaFare[1] == 0;
		if (!attivo || presoIo || p == null || !p.isAlive()) return;
		if (mc.gui.screen() != null && !giocaConMenu(mc)) return;
		boolean usaFiltroMouse = rotazioneContinua && mouseAfferrato;
		if (usaFiltroMouse) rotazioneContinuaNelMouse = true;
		CampionatoreRotazioneFrame campionatore = campionatoreRotazioneFrame;
		float yawPrima = campionatore == null ? 0f : p.getYRot();
		float pitchPrima = campionatore == null ? 0f : p.getXRot();
		if (!usaFiltroMouse) applicaDeltaSmoothCameraDiretto(p);
		if (!vuota) {
			float t = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
			// La modalità di rotazione è fissata in preparaRotazione per tutto il tick; non cambiarne
			// il profilo temporale a metà se l'opzione Smooth Camera viene modificata durante il movimento.
			boolean smoothCamera = rotazioneContinua;
			float frazioneYaw = frazioneRotazione[0] = Mth.clamp(
					reteMira == null ? t : reteMira.frazioneFotogrammi(0, t, smoothCamera),
					frazioneRotazione[0], 1f);
			float frazionePitch = frazioneRotazione[1] = Mth.clamp(
					reteMira == null ? t : reteMira.frazioneFotogrammi(1, t, smoothCamera),
					frazioneRotazione[1], 1f);
			if (rotazioneContinua && usaFiltroMouse) {
				deltaSmoothCameraPendente.aggiungi(gradiContinuiDaFare[0] * frazioneYaw - gradiContinuiFatti[0],
						gradiContinuiDaFare[1] * frazionePitch - gradiContinuiFatti[1]);
				gradiContinuiFatti[0] = gradiContinuiDaFare[0] * frazioneYaw;
				gradiContinuiFatti[1] = gradiContinuiDaFare[1] * frazionePitch;
			} else if (rotazioneContinua) applicaContinua(p, frazioneYaw, frazionePitch);
			else applicaParziale(p, Math.round(passiDaFare[0] * frazioneYaw),
					Math.round(passiDaFare[1] * frazionePitch));
		}
		if (campionatore != null && !usaFiltroMouse) {
			campionatore.campiona(Mth.wrapDegrees(p.getYRot() - yawPrima), p.getXRot() - pitchPrima);
		}
	}

	/** Fa il resto della rotazione del tick scorso (se la rotazione fluida non l'ha già finita). */
	private static void completaRotazione(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (p != null) {
			if (rotazioneContinua && rotazioneContinuaNelMouse) {
				deltaSmoothCameraPendente.aggiungi(gradiContinuiDaFare[0] - gradiContinuiFatti[0],
						gradiContinuiDaFare[1] - gradiContinuiFatti[1]);
			} else if (rotazioneContinua) applicaContinua(p, 1f, 1f);
			else applicaParziale(p, passiDaFare[0], passiDaFare[1]);
		}
		azzeraRotazione(false);
	}

	private static void azzeraRotazione() {
		azzeraRotazione(true);
	}

	private static void azzeraRotazione(boolean svuotaDeltaSmoothCamera) {
		passiDaFare[0] = passiDaFare[1] = 0;
		passiFatti[0] = passiFatti[1] = 0;
		gradiContinuiDaFare[0] = gradiContinuiDaFare[1] = 0;
		gradiContinuiFatti[0] = gradiContinuiFatti[1] = 0;
		rotazioneContinua = false;
		rotazioneContinuaNelMouse = false;
		if (svuotaDeltaSmoothCamera) deltaSmoothCameraPendente.azzera();
		frazioneRotazione[0] = frazioneRotazione[1] = 0f;
	}

	private static void applicaDeltaSmoothCameraDiretto(LocalPlayer p) {
		if (!deltaSmoothCameraPendente.daApplicare()) return;
		RotazioneMouse.Delta delta = deltaSmoothCameraPendente.consuma();
		if (p != null && p.isAlive()) p.turn(delta.yaw() / 0.15D, delta.pitch() / 0.15D);
	}

	/** Aggiunge al delta reale il movimento del bot, così MouseHandler lo passa dal proprio SmoothDouble. */
	public static boolean aggiungiDeltaSmoothCamera(MouseHandlerAccessor mouse, Minecraft mc, double deltaTempo) {
		statoSmoothFisicoX = statoSmoothFisicoY = null;
		if (!attivo || presoIo || !deltaSmoothCameraPendente.daApplicare()) {
			deltaSmoothCameraPendente.azzera();
			return false;
		}
		if (!mc.options.smoothCamera) {
			applicaDeltaSmoothCameraDiretto(mc.player);
			return false;
		}
		if (deltaSmoothCameraPendente.vuoto()
				|| !Double.isFinite(scalaMouse) || scalaMouse <= 0) {
			deltaSmoothCameraPendente.azzera();
			return false;
		}
		double tempo = deltaTempo * scalaMouse;
		if (!Double.isFinite(tempo) || tempo <= 0) return false; // SmoothDouble non applica rotazione con dt nullo

		RotazioneMouse.StatoSmooth statoX = statoSmooth(mouse.autoattacco$getSmoothTurnX());
		RotazioneMouse.StatoSmooth statoY = statoSmooth(mouse.autoattacco$getSmoothTurnY());
		RotazioneMouse.PassoSmooth passoFisicoX = RotazioneMouse.filtraSmooth(statoX,
				mouse.autoattacco$getAccumulatedDX() * scalaMouse, tempo);
		RotazioneMouse.PassoSmooth passoFisicoY = RotazioneMouse.filtraSmooth(statoY,
				mouse.autoattacco$getAccumulatedDY() * scalaMouse, tempo);
		double deltaFisicoX = passoFisicoX.delta();
		double deltaFisicoY = passoFisicoY.delta();
		boolean invertiX = mc.options.invertMouseX().get();
		boolean invertiY = mc.options.invertMouseY().get();
		double segnoX = invertiX ? -1 : 1;
		double segnoY = invertiY ? -1 : 1;
		double deltaBotY = deltaSmoothCameraPendente.pitch();
		LocalPlayer p = mc.player;
		if (p != null && p.isAlive()) {
			double pitchFisico = deltaFisicoY * 0.15F * segnoY;
			deltaBotY = Mth.clamp(pitchFisico + deltaBotY, -90.0 - p.getXRot(), 90.0 - p.getXRot())
					- pitchFisico;
		}
		double deltaUscitaX = deltaFisicoX + deltaSmoothCameraPendente.yaw() / (0.15F * segnoX);
		double deltaUscitaY = deltaFisicoY + deltaBotY / (0.15F * segnoY);
		double ingressoX = RotazioneMouse.ingressoPerDeltaSmooth(statoX, deltaUscitaX, tempo);
		double ingressoY = RotazioneMouse.ingressoPerDeltaSmooth(statoY, deltaUscitaY, tempo);
		if (!Double.isFinite(ingressoX) || !Double.isFinite(ingressoY)) return false;
		mouse.autoattacco$setAccumulatedDX(ingressoX / scalaMouse);
		mouse.autoattacco$setAccumulatedDY(ingressoY / scalaMouse);
		// La camera usa l'uscita combinata, ma l'input sintetico del bot non deve lasciare inerzia nel filtro:
		// altrimenti SmoothDouble la riemette nei fotogrammi successivi e la mira accelera senza controllo.
		statoSmoothFisicoX = passoFisicoX.stato();
		statoSmoothFisicoY = passoFisicoY.stato();
		deltaSmoothCameraPendente.azzera();
		return true;
	}

	/** Ripristina l'inerzia che il filtro vanilla avrebbe avuto elaborando solo il movimento manuale. */
	public static void ripristinaStatoSmoothCamera(MouseHandlerAccessor mouse) {
		if (statoSmoothFisicoX == null || statoSmoothFisicoY == null) return;
		impostaStatoSmooth(mouse.autoattacco$getSmoothTurnX(), statoSmoothFisicoX);
		impostaStatoSmooth(mouse.autoattacco$getSmoothTurnY(), statoSmoothFisicoY);
		statoSmoothFisicoX = statoSmoothFisicoY = null;
	}

	private static RotazioneMouse.StatoSmooth statoSmooth(net.minecraft.util.SmoothDouble filtro) {
		SmoothDoubleAccessor accessor = (SmoothDoubleAccessor) (Object) filtro;
		return new RotazioneMouse.StatoSmooth(accessor.autoattacco$getTargetValue(),
				accessor.autoattacco$getRemainingValue(), accessor.autoattacco$getLastAmount());
	}

	private static void impostaStatoSmooth(net.minecraft.util.SmoothDouble filtro, RotazioneMouse.StatoSmooth stato) {
		SmoothDoubleAccessor accessor = (SmoothDoubleAccessor) (Object) filtro;
		accessor.autoattacco$setTargetValue(stato.targetValue());
		accessor.autoattacco$setRemainingValue(stato.remainingValue());
		accessor.autoattacco$setLastAmount(stato.lastAmount());
	}

	public static boolean campionatoreRotazioneAttivo() {
		return campionatoreRotazioneFrame != null;
	}

	public static void campionaRotazioneFotogramma(float yaw, float pitch) {
		if (campionatoreRotazioneFrame != null) campionatoreRotazioneFrame.campiona(yaw, pitch);
	}

	private static void azzeraResiduoMira() {
		residuoMira[0] = residuoMira[1] = 0;
	}

	private static void applicaParziale(LocalPlayer p, int yaw, int pitch) {
		int dYaw = yaw - passiFatti[0], dPitch = pitch - passiFatti[1];
		int applicabili = dPitch;
		if (dPitch != 0) {
			float attuale = p.getXRot();
			applicabili = RotazioneMouse.limitaPassiPitch(attuale, dPitch,
					RotazioneMouse.angolo(1, scalaMouse), scalaMouse);
			if (applicabili != dPitch) residuoMira[1] = 0;
		}
		// Usa la stessa API di LocalPlayer.turn che chiama MouseHandler: aggiorna anche la rotazione precedente
		// usata per l'interpolazione della visuale, mantenendo identico il passo GCD quantizzato.
		if (dYaw != 0 || applicabili != 0) p.turn(dYaw * scalaMouse, applicabili * scalaMouse);
		passiFatti[0] = yaw;
		passiFatti[1] = pitch;
	}

	private static void applicaContinua(LocalPlayer p, float frazioneYaw, float frazionePitch) {
		double yaw = gradiContinuiDaFare[0] * frazioneYaw;
		double dYaw = yaw - gradiContinuiFatti[0];
		double pitch = gradiContinuiDaFare[1] * frazionePitch;
		double dPitch = pitch - gradiContinuiFatti[1];
		if (dYaw != 0 || dPitch != 0) {
			float yawPrima = p.getYRot(), pitchPrima = p.getXRot();
			p.turn(dYaw / 0.15D, dPitch / 0.15D);
			gradiContinuiFatti[0] += p.getYRot() - yawPrima;
			gradiContinuiFatti[1] += p.getXRot() - pitchPrima;
		}
	}

	/** Tasti che in modalità "Rete + ottimali" si mescolano fra rete e regole. */
	private static final int[] MISCELATI = {Osservazione.AVANTI, Osservazione.INDIETRO, Osservazione.SINISTRA,
			Osservazione.DESTRA, Osservazione.SALTO, Osservazione.SCATTO, Osservazione.CLIC_SINISTRO};

	/** Quanto sono "decise" le regole, come logit: 6 = 99,75% (sì) o 0,25% (no). */
	private static final float FORZA_REGOLE = 6f;

	/**
	 * Modalità "Rete + ottimali": per ogni tasto mescola la rete (il tuo stile) e le regole ottimali.
	 * logit finale = s * logit della rete + (1 - s) * (regola sì ? +FORZA : -FORZA), con s = Somiglianza.
	 * È una "media geometrica" delle due probabilità (come piKL): a s = 1 gioca la rete, a s = 0 le regole,
	 * in mezzo tieni il tuo stile ma le regole correggono gli errori grossi. Canna, cibo e slot: solo regole.
	 * @return lo slot da tenere in mano
	 */
	private static int miscela(Minecraft mc, LocalPlayer p, float[] uscita, float[] azione, Random rnd) {
		float[] regole = new float[Osservazione.N_AZIONI];
		int slot = RegoleOttimali.applica(mc, p, regole);
		System.arraycopy(regole, 0, azione, 0, Osservazione.GIRA_ORIZ);
		if (RegoleOttimali.occupato()) return slot; // canna o cibo in corso: decidono solo le regole
		float s = ConfigRegole.somiglianza();
		for (int k : MISCELATI) {
			float zRete = uscita[k] + (k == Osservazione.CLIC_SINISTRO ? rete.spostamentoClic : 0f);
			float zRegole = regole[k] == 1 ? FORZA_REGOLE : -FORZA_REGOLE;
			float z = s * zRete + (1f - s) * zRegole;
			float prob = (float) (1.0 / (1.0 + Math.exp(-z)));
			// la persistenza dei tuoi tasti pesa quanto pesa la rete
			if (CAMPIONA && rnd.nextFloat() < rete.persistenzaTasti[k] * s) azione[k] = statoTasti[k];
			else azione[k] = (CAMPIONA ? rnd.nextFloat() < prob : prob > 0.5f) ? 1 : 0;
			statoTasti[k] = azione[k];
		}
		// tasti opposti insieme: tiene quello che vogliono le regole
		if (azione[Osservazione.AVANTI] == 1 && azione[Osservazione.INDIETRO] == 1) {
			azione[regole[Osservazione.INDIETRO] == 1 ? Osservazione.AVANTI : Osservazione.INDIETRO] = 0;
		}
		if (azione[Osservazione.SINISTRA] == 1 && azione[Osservazione.DESTRA] == 1) {
			azione[regole[Osservazione.DESTRA] == 1 ? Osservazione.SINISTRA : Osservazione.DESTRA] = 0;
		}
		// mai clic su chi non si deve colpire
		if (azione[Osservazione.CLIC_SINISTRO] == 1 && mc.hitResult instanceof EntityHitResult eh
				&& !Bersagli.valido(mc, eh.getEntity())) {
			azione[Osservazione.CLIC_SINISTRO] = 0;
		}
		if (azione[Osservazione.CLIC_SINISTRO] == 1) RegoleOttimali.clicFatto();
		return slot;
	}

	/**
	 * Il giocatore valido più vicino e visibile oltre il raggio normale (6 blocchi), altrimenti null.
	 */
	private static Entity avversarioLontano(Minecraft mc) {
		Player g = Bersagli.primoValido(Bersagli.giocatoriVicini(mc, Osservazione.RAGGIO_GIOCATORI),
				candidato -> Bersagli.giocatoreValido(mc, candidato) && mc.player.hasLineOfSight(candidato));
		if (g == null) return null;
		double dist = Math.sqrt(g.getBoundingBox().distanceToSqr(mc.player.getEyePosition()));
		return dist >= Bersagli.RAGGIO_MIRA ? g : null;
	}

	/** Taglia la rotazione perché, sommata alle ultime, non superi i tuoi limiti su 1, 10, 20 e 100 tick. */
	private static float limita(float v, float[] storia, String asse, boolean insegue) {
		java.util.Map<String, Float> lim = rete.limitiRotazione;
		Float l1 = lim.get(asse + "_1");
		if (l1 != null) v = Mth.clamp(v, -l1, l1);
		for (int w : insegue ? new int[] {10} : new int[] {10, 20, 100}) {
			Float l = lim.get(asse + "_" + w);
			if (l == null) continue;
			float somma = 0;
			for (int k = 1; k < w; k++) somma += storia[Math.floorMod(posStoria - k, storia.length)];
			v = Mth.clamp(v, Math.min(0f, -l - somma), Math.max(0f, l - somma));
		}
		return v;
	}

	/** Se due tasti opposti sono entrambi premuti, tiene il più probabile. */
	private static void escludi(float[] azione, float[] uscita, int a, int b) {
		if (azione[a] == 1 && azione[b] == 1) azione[uscita[a] >= uscita[b] ? b : a] = 0;
	}

	/**
	 * Se c'è un bersaglio permesso vicino al mirino, gira con il tuo profilo di mira (mob o PvP):
	 * correggi una parte dell'errore a ogni tick, mai più veloce di quanto fai tu, con un po'
	 * del tuo tremolio, puntando all'altezza dove di solito colpisci.
	 */
	private static float[] miraDaProfilo(Minecraft mc, Entity bersaglio) {
		if (bersaglio == null) return null;
		ReteNeurale.ProfiloMira pm = bersaglio instanceof Player && rete.profiloPvp != null ? rete.profiloPvp : rete.profilo;
		if (pm == null) return null;

		// Tempo di reazione: finché non è passato, niente mira dal profilo (decide la rete, come prima)
		if (bersaglio.getId() != idReazione) {
			idReazione = bersaglio.getId();
			ritardoReazione = pm.estraiReazione();
		}
		memoria.visibile(bersaglio.getId()); // (lo segna come visto, se non lo era già)
		if (memoria.tickDaVisibile(bersaglio.getId()) < ritardoReazione) return null;

		LocalPlayer p = mc.player;
		AABB box = bersaglio.getBoundingBox();
		Vec3 punto = new Vec3((box.minX + box.maxX) / 2,
				box.minY + pm.altezza() * box.getYsize(), (box.minZ + box.maxZ) / 2);
		double[] err = Bersagli.errori(p, punto);
		Random rnd = casuale();
		float gOriz = (float) (err[0] * pm.guadagnoOriz() + rnd.nextGaussian() * pm.rumoreOriz());
		float gVert = (float) (err[1] * pm.guadagnoVert() + rnd.nextGaussian() * pm.rumoreVert());
		return new float[] {
				Mth.clamp(gOriz, -pm.velMaxOriz(), pm.velMaxOriz()),
				Mth.clamp(gVert, -pm.velMaxVert(), pm.velMaxVert())};
	}

	/**
	 * Arco: punta dove dovresti mirare (gravità, carica, anticipo) spostato del tuo scarto tipico,
	 * correggendo come fai tu. Tiene teso finché non arriva alla carica a cui rilasci di solito.
	 * Inizia a tendere quando la rete lo decide (come faresti tu), rilascia secondo il tuo profilo.
	 * Modifica {@code azione[TIENI_DESTRO]}. Restituisce la rotazione, o null se non c'è bersaglio.
	 */
	private static float[] miraArco(Minecraft mc, float[] azione) {
		ReteNeurale.ProfiloArco pa = rete.profiloArco;
		LocalPlayer p = mc.player;
		Entity bersaglio = Bersagli.bersaglioArco(mc, true);
		if (bersaglio == null) {
			rilascioArco = -1;
			return null;
		}
		// Tempo di reazione anche con l'arco
		ReteNeurale.ProfiloMira pm = bersaglio instanceof Player && rete.profiloPvp != null ? rete.profiloPvp : rete.profilo;
		if (bersaglio.getId() != idReazioneArco) {
			idReazioneArco = bersaglio.getId();
			ritardoArco = pm != null ? pm.estraiReazione() : 5;
		}
		memoria.visibile(bersaglio.getId());
		if (memoria.tickDaVisibile(bersaglio.getId()) < ritardoArco) return null;

		boolean tende = p.isUsingItem() && p.getUseItem().getItem() instanceof BowItem;
		if (!tende) {
			// Arco in mano ma non teso: mira la rete (come te). Il profilo arco è stato misurato solo
			// con l'arco teso: usarlo prima lasciava il bot a guardare in basso per secondi.
			rilascioArco = -1;
			return null;
		}
		// Inizia a tendere solo se la rete lo sceglie (azione[TIENI_DESTRO]); rilascia col tuo profilo
		if (rilascioArco < 0) rilascioArco = pa.estraiRilascio();
		boolean rilascia = p.getTicksUsingItem() + 1 >= rilascioArco;
		azione[Osservazione.TIENI_DESTRO] = rilascia ? 0 : 1;
		if (rilascia) {
			rilascioArco = -1;
			statoTasti[Osservazione.TIENI_DESTRO] = 0; // rilasciato davvero: non "resta premuto" per persistenza
		}

		int caricaPrevista = rilascioArco > 0 ? rilascioArco : 20;
		Balistica.Mira m = Balistica.calcola(p.getEyePosition(), bersaglio, Balistica.velocitaArco(caricaPrevista));
		if (m == null) return null;
		float erroreOriz = Mth.wrapDegrees(m.yaw() - pa.scartoOriz() - p.getYRot());
		float erroreVert = (m.pitch() - pa.scartoVert()) - p.getXRot();
		Random rnd = casuale();
		float gOriz = (float) (erroreOriz * pa.guadagnoOriz() + rnd.nextGaussian() * pa.rumoreOriz());
		float gVert = (float) (erroreVert * pa.guadagnoVert() + rnd.nextGaussian() * pa.rumoreVert());
		return new float[] {
				Mth.clamp(gOriz, -pa.velMaxOriz(), pa.velMaxOriz()),
				Mth.clamp(gVert, -pa.velMaxVert(), pa.velMaxVert())};
	}

	/** Palle di neve / uova: punta dove arriverà il lancio (gravità e anticipo), col tuo profilo. */
	private static float[] miraLancio(Minecraft mc) {
		Entity bersaglio = Bersagli.bersaglioArco(mc, true);
		if (bersaglio == null || !reazionePassata(bersaglio)) return null;
		Balistica.Mira m = Balistica.calcola(mc.player.getEyePosition(), bersaglio,
				Balistica.VELOCITA_LANCIO, Balistica.GRAVITA_LANCIO);
		return m == null ? null : punta(mc.player, m.yaw(), m.pitch(), rete.profiloLancio);
	}

	/** Spleef: punta il bordo del blocco sotto i piedi dell'avversario, col tuo profilo da pala. */
	private static float[] miraSpleef(Minecraft mc) {
		Spleef.Obiettivo sp = Spleef.trova(mc, true);
		if (sp == null || !reazionePassata(sp.avversario())) return null;
		if (rete.profiloPala.anticipa()) sp = Spleef.previsto(mc, sp, 8); // come fai tu: dove sta andando
		LocalPlayer p = mc.player;
		double[] err = Bersagli.errori(p, sp.punto());
		return punta(p, (float) (p.getYRot() + err[0]), (float) (p.getXRot() + err[1]), rete.profiloPala);
	}

	/** Il tuo tempo di reazione è passato da quando questo bersaglio è visibile? */
	private static boolean reazionePassata(Entity bersaglio) {
		if (bersaglio.getId() != idReazionePunt) {
			idReazionePunt = bersaglio.getId();
			ReteNeurale.ProfiloMira pm = bersaglio instanceof Player && rete.profiloPvp != null ? rete.profiloPvp : rete.profilo;
			ritardoPunt = pm != null ? pm.estraiReazione() : 5;
		}
		memoria.visibile(bersaglio.getId());
		return memoria.tickDaVisibile(bersaglio.getId()) >= ritardoPunt;
	}

	/** Gira verso (yaw, pitch) spostati del tuo scarto, con la tua correzione, velocità e tremolio. */
	private static float[] punta(LocalPlayer p, float yaw, float pitch, ReteNeurale.ProfiloArco pr) {
		float erroreOriz = Mth.wrapDegrees(yaw - pr.scartoOriz() - p.getYRot());
		float erroreVert = (pitch - pr.scartoVert()) - p.getXRot();
		Random rnd = casuale();
		float gOriz = (float) (erroreOriz * pr.guadagnoOriz() + rnd.nextGaussian() * pr.rumoreOriz());
		float gVert = (float) (erroreVert * pr.guadagnoVert() + rnd.nextGaussian() * pr.rumoreVert());
		return new float[] {
				Mth.clamp(gOriz, -pr.velMaxOriz(), pr.velMaxOriz()),
				Mth.clamp(gVert, -pr.velMaxVert(), pr.velMaxVert())};
	}

	/**
	 * Non cammina verso lava o burroni in NESSUNA direzione (serve anche nello spleef, dove cadere
	 * nel buco vuol dire perdere). Si può passare solo accovacciati (ponti) o saltando (scavalcare un buco).
	 */
	private static void proteggiDaBuchi(float[] oss, float[] azione) {
		if (azione[Osservazione.ACCOVACCIATO] == 1 || azione[Osservazione.SALTO] == 1) return;
		int av = (int) (azione[Osservazione.AVANTI] - azione[Osservazione.INDIETRO]);
		int de = (int) (azione[Osservazione.DESTRA] - azione[Osservazione.SINISTRA]);
		if (av == 0 && de == 0) return;
		// Direzione di movimento in gradi rispetto a dove guardi (0 = avanti, 90 = destra...)
		int gradi = (int) Math.round(Math.toDegrees(Math.atan2(de, av)));
		int k = Math.floorMod(Math.round(gradi / 45f), 8);
		if (oss[idxPrecipizio[k]] == 1 || oss[idxLava[k]] == 1) {
			azione[Osservazione.AVANTI] = 0;
			azione[Osservazione.INDIETRO] = 0;
			azione[Osservazione.SINISTRA] = 0;
			azione[Osservazione.DESTRA] = 0;
			azione[Osservazione.SCATTO] = 0;
		}
	}

	/**
	 * Mangiare (mele d'oro e cibo). Prima, scegliendo a caso tick per tick, il bot iniziava spesso a
	 * mangiare ma quasi mai finiva (cambiava slot o mollava il tasto a metà). Ora inizia quando la rete
	 * vuole tenere premuto il destro con il cibo in mano per 2 tick di fila (nelle prove: con la tua
	 * stessa vita e distanza dall'avversario), e da lì tiene slot e tasto finché non ha finito.
	 */
	private static void gestisciMangiare(LocalPlayer p, float[] uscita, float[] azione) {
		if (mangiaTick >= 0) {
			mangiaTick++;
			boolean mangia = p.isUsingItem() && Oggetti.categoria(p.getUseItem()) == Oggetti.CIBO;
			if ((!mangia && mangiaTick > 3) || mangiaTick > 60) { // finito, oppure non si può mangiare
				mangiaTick = -1;
				azione[Osservazione.TIENI_DESTRO] = 0;
				return;
			}
			for (int s = 0; s < Osservazione.N_SLOT; s++) {
				azione[Osservazione.SLOT_INIZIO + s] = s == slotMangia ? 1 : 0;
				azione[Osservazione.SLOT_CLIC_INIZIO + s] = 0;
			}
			if (p.getInventory().getSelectedSlot() != slotMangia) p.getInventory().setSelectedSlot(slotMangia);
			azione[Osservazione.TIENI_DESTRO] = 1;
			azione[Osservazione.CLIC_SINISTRO] = 0;
			azione[Osservazione.CLIC_DESTRO] = 0;
			azione[Osservazione.BUTTA] = 0;
			azione[Osservazione.APRI_INVENTARIO] = 0;
			return;
		}
		int slot = p.getInventory().getSelectedSlot();
		double vuoleTenere = 1.0 / (1.0 + Math.exp(-uscita[Osservazione.TIENI_DESTRO]));
		boolean vuole = Oggetti.categoria(p.getInventory().getItem(slot)) == Oggetti.CIBO && vuoleTenere > 0.5
				&& puoMangiare(p);
		confermaMangia = vuole ? confermaMangia + 1 : 0;
		if (confermaMangia >= 2) {
			mangiaTick = 0;
			slotMangia = slot;
			confermaMangia = 0;
			azione[Osservazione.TIENI_DESTRO] = 1;
			azione[Osservazione.CLIC_SINISTRO] = 0;
		}
	}

	/**
	 * true se con questa vita mangeresti anche tu (sotto la soglia misurata da allena.py sulle tue mangiate finite),
	 * oppure se hai così fame che non puoi più scattare. Senza profilo nel modello: sempre.
	 */
	private static boolean puoMangiare(LocalPlayer p) {
		if (rete.vitaMaxMangiare < 0) return true;
		return p.getHealth() / Math.max(1f, p.getMaxHealth()) <= rete.vitaMaxMangiare + 1e-3f
				|| p.getFoodData().getFoodLevel() <= 6;
	}

	/** Apre l'inventario se ha senso (zuppe da spostare e posto libero in hotbar). */
	private static boolean iniziaRifornimento(Minecraft mc) {
		ReteNeurale.ProfiloRifornimento pr = rete.profiloRifornimento;
		if (pr == null) return false;
		LocalPlayer p = mc.player;
		int inInventario = 0, liberi = 0;
		for (int k = 0; k < 36; k++) {
			var st = p.getInventory().getItem(k);
			if (k < 9 && st.isEmpty()) liberi++;
			if (k >= 9 && Oggetti.eZuppa(st)) inInventario++;
		}
		if (inInventario == 0 || liberi == 0) return false;
		daSpostare = Math.min(pr.quante(), Math.min(inInventario, liberi));
		prossimoSpostamento = pr.ritardoIniziale();
		chiusuraTra = -1;
		rifornendo = true;
		mc.gui.setScreen(new InventoryScreen(p));
		return true;
	}

	/**
	 * Un tick di rifornimento: sposta le zuppe nella hotbar con shift-clic, al tuo ritmo,
	 * poi aspetta come fai tu e chiude l'inventario.
	 */
	private static void rifornisci(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (!(mc.gui.screen() instanceof InventoryScreen)) { // chiuso da te o dal server: smette
			rifornendo = false;
			return;
		}
		ReteNeurale.ProfiloRifornimento pr = rete.profiloRifornimento;
		if (daSpostare > 0) {
			if (--prossimoSpostamento > 0) return;
			int slot = -1;
			for (int i = 9; i <= 35; i++) { // nel menu dell'inventario: 9-35 = inventario, 36-44 = hotbar
				if (Oggetti.eZuppa(p.inventoryMenu.getSlot(i).getItem())) {
					slot = i;
					break;
				}
			}
			if (slot < 0) {
				daSpostare = 0;
			} else {
				mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, slot, 0, ContainerInput.QUICK_MOVE, p);
				daSpostare--;
				prossimoSpostamento = pr.intervallo();
			}
			return;
		}
		if (chiusuraTra < 0) chiusuraTra = pr.chiusura();
		if (--chiusuraTra <= 0) {
			p.closeContainer();
			rifornendo = false;
		}
	}

	/**
	 * Un tick in modalità correzione (G): il bot non preme niente e non gira la visuale, giochi tu.
	 * Ogni tick viene registrato come una riga normale (cosa vedevi, cosa hai fatto), con lo stesso
	 * calcolo della registrazione con J. La rete continua a "guardare" la partita, così quando ripremi G
	 * riprende sapendo cos'è successo.
	 */
	private static void controlloTuo(Minecraft mc, LocalPlayer p) {
		if (!presoIo) {
			presoIo = true;
			rilasciaTasti(mc.options); // il primo tick era ancora del bot: è già nel contesto
			RegistroCorrezioni.inizia();
			ossPrimaTua = null;
			p.sendOverlayMessage(Component.literal("§eControllo tuo §7- correggi, poi premi di nuovo G"));
		} else {
			scriviCorrezione(mc, p);
		}
		clicSx = clicDx = clicButta = 0;
		colpoTuo = colpoTuoGiocatore = false;
		memoria.tick(p);
		ossPrimaTua = Osservazione.calcola(mc, memoria);
		rete.calcola(ossPrimaTua);
		yawPrimaTuo = p.getYRot();
		pitchPrimaTuo = p.getXRot();
	}

	/** La riga del tick appena passato: cosa vedevi all'inizio e cosa hai fatto (come Registratore). */
	private static void scriviCorrezione(Minecraft mc, LocalPlayer p) {
		if (ossPrimaTua == null) return;
		float[] azione = Osservazione.azioneDelGiocatore(mc, Mth.wrapDegrees(p.getYRot() - yawPrimaTuo),
				p.getXRot() - pitchPrimaTuo, clicSx, clicDx, clicButta, false);
		RegistroCorrezioni.correzione(ossPrimaTua, azione, new float[] {clicSx, clicDx, colpoTuo ? 1 : 0,
				colpoTuoGiocatore ? 1 : 0, -1, Osservazione.ROTAZIONE_MAX, 0});
		memoria.aggiungi(azione);
	}

	/** Lasci G: chiude la correzione e ridà il controllo al bot (che riparte già da questo tick). */
	private static void lasciaControllo(Minecraft mc, LocalPlayer p, boolean ultimaRiga) {
		if (ultimaRiga) scriviCorrezione(mc, p);
		RegistroCorrezioni.fine();
		presoIo = false;
		ossPrimaTua = null;
		clicSx = clicDx = clicButta = 0;
		p.sendOverlayMessage(Component.literal(String.format("§aBot riprende §7- correzioni: %d (%.0f s in tutto)",
				RegistroCorrezioni.correzioniFatte(), RegistroCorrezioni.tickTotali() / 20f)));
	}

	private static void rilasciaTasti(Options opt) {
		azzeraResiduoMira();
		ClicDuello.annulla();
		Arrays.fill(giroPrecedenteMira, 0f);
		idMobAContatto = -1;
		for (KeyMapping k : new KeyMapping[] {opt.keyUp, opt.keyDown, opt.keyLeft, opt.keyRight,
				opt.keyJump, opt.keySprint, opt.keyShift, opt.keyAttack, opt.keyUse}) {
			imposta(k, false);
		}
	}

	/**
	 * Mette un tasto nello stato voluto. Funziona anche con "scatto/accovacciati a interruttore"
	 * attivi nelle opzioni, dove setDown(true) inverte lo stato invece di premerlo.
	 */
	private static void imposta(KeyMapping k, boolean premuto) {
		if (k.isDown() == premuto) return;
		k.setDown(premuto);
		if (k.isDown() != premuto) k.setDown(true);
	}
}
