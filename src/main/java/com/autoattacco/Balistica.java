package com.autoattacco;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Calcola dove bisogna mirare con l'arco per colpire un bersaglio: tiene conto della
 * gravità della freccia (0.05 per tick), dell'attrito dell'aria (0.99 per tick), della
 * potenza di carica e del movimento del bersaglio durante il volo (anticipo).
 */
public final class Balistica {
	private Balistica() {
	}

	/** Gravità di frecce (0.05) e di palle di neve/uova (0.03), in blocchi/tick². */
	public static final double GRAVITA_FRECCIA = 0.05;
	public static final double GRAVITA_LANCIO = 0.03;
	/** Velocità di una palla di neve o un uovo lanciati (blocchi/tick). */
	public static final double VELOCITA_LANCIO = 1.5;
	private static final double ATTRITO = 0.99;
	private static final int TICK_MAX = 100;

	/** Risultato: dove mirare (gradi) e quanti tick vola la freccia. */
	public record Mira(float yaw, float pitch, double tickVolo) {
	}

	/**
	 * @param da        punto di partenza della freccia (occhi del tiratore)
	 * @param bersaglio entità da colpire (si mira al centro)
	 * @param velocita  velocità iniziale della freccia in blocchi/tick (3.0 = arco carico al massimo)
	 * @return dove mirare, o null se il bersaglio è fuori portata a quella potenza
	 */
	public static Mira calcola(Vec3 da, Entity bersaglio, double velocita) {
		return calcola(da, bersaglio, velocita, GRAVITA_FRECCIA);
	}

	/** Come sopra, con una gravità diversa (es. {@link #GRAVITA_LANCIO} per le palle di neve). */
	public static Mira calcola(Vec3 da, Entity bersaglio, double velocita, double gravita) {
		Vec3 movimento = new Vec3(bersaglio.getX() - bersaglio.xo, 0, bersaglio.getZ() - bersaglio.zo);
		return calcola(da, bersaglio.getBoundingBox().getCenter(), movimento, velocita, gravita);
	}

	/** Versione generale: punto da colpire e suo movimento per tick. */
	public static Mira calcola(Vec3 da, Vec3 centro, Vec3 movimento, double velocita, double gravita) {
		if (velocita < 0.1) return null;
		Vec3 punto = centro;
		double angolo = 0, tick = 0;

		// Qualche iterazione: mira -> tempo di volo -> dove sarà il bersaglio -> mira di nuovo
		for (int iter = 0; iter < 3; iter++) {
			double dx = punto.x - da.x, dy = punto.y - da.y, dz = punto.z - da.z;
			double oriz = Math.sqrt(dx * dx + dz * dz);
			double basso = Math.toRadians(-80), alto = Math.toRadians(45); // tiro "teso", non a campanile
			double[] maxRis = simula(alto, velocita, oriz, gravita);
			if (maxRis == null || maxRis[0] < dy) return null; // non ci arriva nemmeno a 45°
			for (int k = 0; k < 30; k++) {
				double mezzo = (basso + alto) / 2;
				double[] r = simula(mezzo, velocita, oriz, gravita);
				if (r == null || r[0] < dy) basso = mezzo;
				else alto = mezzo;
			}
			angolo = alto;
			double[] r = simula(angolo, velocita, oriz, gravita);
			tick = r != null ? r[1] : 0;
			punto = centro.add(movimento.scale(tick));
		}

		double dx = punto.x - da.x, dz = punto.z - da.z;
		float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
		float pitch = (float) -Math.toDegrees(angolo);
		return new Mira(yaw, pitch, tick);
	}

	/** Simula il volo: restituisce {altezza raggiunta alla distanza orizzontale, tick}, o null se non ci arriva. */
	private static double[] simula(double angolo, double v, double distanza, double gravita) {
		double vx = v * Math.cos(angolo), vy = v * Math.sin(angolo);
		double x = 0, y = 0;
		for (int t = 1; t <= TICK_MAX; t++) {
			double nx = x + vx, ny = y + vy;
			if (nx >= distanza) {
				double f = vx > 1e-9 ? (distanza - x) / vx : 0;
				return new double[] {y + vy * f, t - 1 + f};
			}
			x = nx;
			y = ny;
			vx *= ATTRITO;
			vy = vy * ATTRITO - gravita;
			if (vx < 1e-3) return null;
		}
		return null;
	}

	/** Velocità della freccia per un arco tenuto teso per {@code tick} (come in vanilla). */
	public static double velocitaArco(int tick) {
		return net.minecraft.world.item.BowItem.getPowerForTime(tick) * 3.0;
	}
}
