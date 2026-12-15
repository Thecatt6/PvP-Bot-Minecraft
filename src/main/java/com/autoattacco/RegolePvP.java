package com.autoattacco;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Regole di tattica per il PvP in stile 1.8 (senza ricarica dell'attacco): canna, strafe, W-tap e clic.
 * La mira resta alla rete neurale (il tuo stile di mouse); qui si decidono solo tasti, clic e slot.
 *
 * I numeri vengono dalle tue registrazioni (allenamento/misura_stile.py e misura_ritmi.py, 132 minuti):
 * - canna: lanci tra 5,3 e 8,6 blocchi (mediana 6,8), ritiri dopo 8-12 tick, rilanci dopo 11-25 tick;
 * - strafe (entro 6 blocchi): metà del tempo, tratti di 4-13 tick, sinistra 28% / destra 23%, quasi sempre con W;
 * - W-tap: dopo il 12% dei colpi lasci W 3 tick dopo, per circa 5 tick;
 * - clic: a raffica ogni 3-4 tick, con l'avversario entro 3-5 blocchi; scatto tenuto il 93% del tempo.
 *
 * Valgono solo verso un avversario permesso (Bersagli.giocatoreValido: PvP solo in locale) visibile entro
 * {@link #RAGGIO} blocchi. Altrove decide tutto la rete, come prima.
 */
public final class RegolePvP {
	private RegolePvP() {}

	// Accese o spente e tipo di combattimento si scelgono dal menu (shift destro), vedi Impostazioni:
	// "Rete + regole" / "Solo rete"; combattimento 1.8 (clic a raffica) o moderno (clic con la ricarica piena).
	/** Oltre questa distanza decide la rete. */
	public static final double RAGGIO = 12.0;

	// --- Canna ---
	private static final double CANNA_MIN = 5.3, CANNA_MAX = 8.6;   // tuo 25% e 75% della distanza di lancio
	private static final int[] RITIRO = {8, 9, 10, 10, 11, 12};      // tick dal lancio al ritiro
	private static final int[] RILANCIO = {11, 13, 15, 15, 18, 25};  // tick minimi fra due lanci
	private static final float ERRORE_MAX_CANNA = 12f;               // gradi: lancia solo se lo stai guardando

	// --- Clic ---
	private static final int[] INTERVALLO_CLIC = {2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 6}; // tuoi intervalli tra clic
	private static final double PORTATA_MIN = 3.4, PORTATA_MAX = 4.8;              // tua distanza mediana e 90%
	private static final float ERRORE_MAX_CLIC = 25f;

	// --- Strafe ---
	private static final int[] TRATTO_STRAFE = {4, 5, 6, 8, 8, 9, 11, 13, 16};
	private static final float QUOTA_SINISTRA = 0.55f;  // 28% contro 23%
	private static final float PAUSA_STRAFE = 0.45f;    // probabilità di una pausa senza strafe tra due tratti
	private static final float STRAFE_CON_W = 0.86f;

	// --- W-tap ---
	private static final float PROB_WTAP = 0.12f;
	private static final int WTAP_RITARDO = 3, WTAP_DURATA = 5;

	private static final float PROB_SCATTO = 0.93f;

	// Stato
	private static int canna = -1;          // tick dal lancio (-1 = nessuna sequenza)
	private static int ritiroA, prossimoLancio;
	private static int tickDaLancio = 999;
	private static int prossimoClic;
	private static int latoStrafe, tickStrafe;
	private static boolean conW = true;
	private static int wtap = -1;
	private static double sogliaPortata = 4.0, sogliaCanna = 6.8;
	private static int ultimoColpoVisto = -1;

	/** Azzera tutto (bot spento, morte). */
	public static void azzera() {
		canna = -1;
		tickDaLancio = 999;
		prossimoClic = 0;
		latoStrafe = 0;
		tickStrafe = 0;
		wtap = -1;
		ultimoColpoVisto = -1;
	}

	/** L'avversario a cui si applicano le regole, o null. */
	public static Player avversario(Minecraft mc) {
		if (!Impostazioni.regoleAttive() || mc.player == null) return null;
		Entity mirato = Bersagli.bersaglioMirato(mc, true);
		if (mirato instanceof Player giocatore) return giocatore;
		return Bersagli.primoValido(Bersagli.giocatoriVicini(mc, RAGGIO),
				g -> Bersagli.giocatoreValido(mc, g) && mc.player.hasLineOfSight(g));
	}

	/**
	 * Sovrascrive tasti, clic e slot in {@code azione} se c'è un avversario permesso vicino.
	 * @param tickDaColpoDato tick dall'ultimo colpo del bot (0-1 = appena colpito, fino a 20), per il W-tap
	 * @param slotCibo true se lo slot scelto è cibo e il bot può mangiare: allora non tocca lo slot
	 * @return lo slot da usare, -1 se non cambia, -2 se le regole non sono attive
	 */
	public static int applica(Minecraft mc, LocalPlayer p, float[] azione, int tickDaColpoDato, boolean slotCibo) {
		Player g = avversario(mc);
		if (g == null) {
			canna = -1;
			wtap = -1;
			return -2;
		}
		ThreadLocalRandom rnd = ThreadLocalRandom.current();
		double dist = p.distanceTo(g);
		double[] err = Bersagli.errori(p, g.getBoundingBox().getCenter());
		float errore = (float) Math.abs(err[0]);
		tickDaLancio++;

		// --- Movimento: avanti e scatto, strafe solo entro 6 blocchi ---
		azione[Osservazione.AVANTI] = 1;
		azione[Osservazione.INDIETRO] = 0;
		azione[Osservazione.SCATTO] = rnd.nextFloat() < PROB_SCATTO ? 1 : 0;
		if (dist < Bersagli.RAGGIO_MIRA) {
			if (--tickStrafe <= 0) {
				if (latoStrafe != 0 && rnd.nextFloat() < PAUSA_STRAFE) {
					latoStrafe = 0;
				} else {
					latoStrafe = latoStrafe != 0 ? -latoStrafe : (rnd.nextFloat() < QUOTA_SINISTRA ? -1 : 1);
				}
				tickStrafe = scegli(TRATTO_STRAFE, rnd);
				conW = rnd.nextFloat() < STRAFE_CON_W;
			}
			azione[Osservazione.SINISTRA] = latoStrafe < 0 ? 1 : 0;
			azione[Osservazione.DESTRA] = latoStrafe > 0 ? 1 : 0;
			if (latoStrafe != 0 && !conW) azione[Osservazione.AVANTI] = 0;
		} else {
			latoStrafe = 0;
			azione[Osservazione.SINISTRA] = 0;
			azione[Osservazione.DESTRA] = 0;
		}

		// --- W-tap dopo un colpo ---
		if (tickDaColpoDato <= 1 && (ultimoColpoVisto > 1 || ultimoColpoVisto < 0) && wtap < 0
				&& rnd.nextFloat() < PROB_WTAP) wtap = 1;
		ultimoColpoVisto = tickDaColpoDato;
		if (wtap >= 0) {
			if (wtap >= WTAP_RITARDO && wtap < WTAP_RITARDO + WTAP_DURATA) azione[Osservazione.AVANTI] = 0;
			if (++wtap >= WTAP_RITARDO + WTAP_DURATA) wtap = -1;
		}

		azione[Osservazione.CLIC_SINISTRO] = 0;
		azione[Osservazione.CLIC_DESTRO] = 0;
		azione[Osservazione.TIENI_SINISTRO] = 0;
		azione[Osservazione.TIENI_DESTRO] = 0;
		int slotSpada = trovaSlot(p, Oggetti.SPADA);
		if (slotSpada < 0) slotSpada = trovaSlot(p, Oggetti.ASCIA);
		int slotCanna = trovaSlot(p, Oggetti.CANNA);
		int slot = -1;

		// --- Canna: lancia, ritira, torna alla spada ---
		if (canna < 0 && slotCanna >= 0 && tickDaLancio >= prossimoLancio && errore < ERRORE_MAX_CANNA
				&& dist >= CANNA_MIN - 1 && dist <= CANNA_MAX + 1 && Math.abs(dist - sogliaCanna) < 1.7) {
			canna = 0;
			ritiroA = scegli(RITIRO, rnd);
			sogliaCanna = CANNA_MIN + rnd.nextDouble() * (CANNA_MAX - CANNA_MIN);
		}
		if (canna >= 0) {
			slot = slotCanna;
			if (canna == 1 && p.fishing == null) {             // un tick per cambiare slot, poi lancia
				azione[Osservazione.CLIC_DESTRO] = 1;
				tickDaLancio = 0;
				prossimoLancio = scegli(RILANCIO, rnd);
			} else if (canna == 1 + ritiroA && p.fishing != null) {
				azione[Osservazione.CLIC_DESTRO] = 1;          // ritira
			}
			if (++canna > 2 + ritiroA || slotCanna < 0) canna = -1;
		} else if (!slotCibo && slotSpada >= 0) {
			slot = slotSpada;
		}

		// --- Clic con la spada: a raffica come te, solo vicino e guardandolo ---
		boolean conSpada = canna < 0 && slotSpada >= 0 && p.getInventory().getSelectedSlot() == slotSpada;
		if (conSpada && dist <= sogliaPortata && errore < ERRORE_MAX_CLIC && --prossimoClic <= 0) {
			boolean pronto = Impostazioni.combattimento18() || p.getAttackStrengthScale(0.5f) >= 0.9f;
			if (pronto) {
				azione[Osservazione.CLIC_SINISTRO] = 1;
				prossimoClic = scegli(INTERVALLO_CLIC, rnd);
				sogliaPortata = PORTATA_MIN + rnd.nextDouble() * (PORTATA_MAX - PORTATA_MIN);
			}
		}
		return slot;
	}

	private static int trovaSlot(LocalPlayer p, int categoria) {
		int sel = p.getInventory().getSelectedSlot();
		if (Oggetti.categoria(p.getInventory().getItem(sel)) == categoria) return sel;
		for (int s = 0; s < Osservazione.N_SLOT; s++) {
			if (Oggetti.categoria(p.getInventory().getItem(s)) == categoria) return s;
		}
		return -1;
	}

	private static int scegli(int[] valori, ThreadLocalRandom rnd) {
		return valori[rnd.nextInt(valori.length)];
	}
}
