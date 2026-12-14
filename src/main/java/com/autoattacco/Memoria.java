package com.autoattacco;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.player.LocalPlayer;

/**
 * La "memoria corta" del bot: le ultime azioni, da quanto tempo hai colpito o sei stato colpito,
 * e da quanti tick vedi ogni nemico. Serve per imparare ritmi (strafe, combo, W-tap)
 * e il tempo di reazione quando compare qualcuno.
 */
public final class Memoria {
	/** Quanti tick di azioni passate ricorda. */
	public static final int TICK_RICORDATI = 5;

	private final float[][] storia = new float[TICK_RICORDATI][Osservazione.N_AZIONI];
	private int tickDaColpoDato = 100;
	private int tickDaColpoRicevuto = 100;
	private int hurtPrima;

	// Visibilità: per ogni entità (id), il tick in cui è diventata visibile e l'ultimo in cui lo era
	private long tickCorrente;
	private final Map<Integer, Long> primaVolta = new HashMap<>();
	private final Map<Integer, Long> ultimaVolta = new HashMap<>();

	public void azzera() {
		for (float[] r : storia) Arrays.fill(r, 0f);
		tickDaColpoDato = 100;
		tickDaColpoRicevuto = 100;
		hurtPrima = 0;
		primaVolta.clear();
		ultimaVolta.clear();
	}

	/** Chiamato una volta per tick, prima di calcolare le osservazioni. */
	public void tick(LocalPlayer p) {
		tickCorrente++;
		if (tickDaColpoDato < 100) tickDaColpoDato++;
		if (tickDaColpoRicevuto < 100) tickDaColpoRicevuto++;
		if (p.hurtTime > hurtPrima) tickDaColpoRicevuto = 0;
		hurtPrima = p.hurtTime;
		// Dimentica chi non era visibile nel tick scorso: se ricompare, riparte da zero
		ultimaVolta.entrySet().removeIf(e -> {
			boolean vecchio = e.getValue() < tickCorrente - 1;
			if (vecchio) primaVolta.remove(e.getKey());
			return vecchio;
		});
	}

	/**
	 * Segna che l'entità è visibile in questo tick.
	 * @return da quanti tick è visibile di fila (0 = è appena comparsa), normalizzato su 1 secondo
	 */
	public float visibile(int id) {
		Long ultima = ultimaVolta.get(id);
		if (ultima == null || ultima < tickCorrente - 1) primaVolta.put(id, tickCorrente);
		ultimaVolta.put(id, tickCorrente);
		return Math.min(tickCorrente - primaVolta.get(id), 20) / 20f;
	}

	/** Da quanti tick (non normalizzati) l'entità è visibile, o -1 se non la stai vedendo. */
	public long tickDaVisibile(int id) {
		Long prima = primaVolta.get(id);
		Long ultima = ultimaVolta.get(id);
		return prima == null || ultima == null || ultima < tickCorrente ? -1 : tickCorrente - prima;
	}

	/** Chiamato quando colpisci un'entità. */
	public void colpoDato() {
		tickDaColpoDato = 0;
	}

	/** Aggiunge l'azione appena fatta in cima alla storia. */
	public void aggiungi(float[] azione) {
		for (int i = TICK_RICORDATI - 1; i > 0; i--) storia[i] = storia[i - 1];
		storia[0] = azione.clone();
	}

	void segnaClicUltimoTick(int slot) {
		storia[0][Osservazione.CLIC_SINISTRO] = 1;
		storia[0][Osservazione.SLOT_CLIC_INIZIO + slot] = 1;
	}

	/** Azione di {@code fa} tick fa (0 = la più recente). */
	public float[] azione(int fa) {
		return storia[fa];
	}

	public float tickDaColpoDato() {
		return Math.min(tickDaColpoDato, 20) / 20f;
	}

	public float tickDaColpoRicevuto() {
		return Math.min(tickDaColpoRicevuto, 20) / 20f;
	}
}
