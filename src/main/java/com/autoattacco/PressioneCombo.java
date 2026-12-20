package com.autoattacco;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;

/** Decisioni per il duello con spada in 1.8. La distanza è dagli occhi alla hitbox. */
final class PressioneCombo {
	private PressioneCombo() {}

	static boolean attiva = true; // Il test in arena può riprodurre le regole precedenti.

	static boolean frontale(LocalPlayer p, Player g) {
		double dx = g.getX() - p.getX(), dz = g.getZ() - p.getZ();
		double laterale = (dx * (g.getZ() - g.zo) - dz * (g.getX() - g.xo))
				/ Math.max(0.01, Math.hypot(dx, dz));
		return Math.abs(laterale) < 0.06;
	}

	static double variazione(LocalPlayer p, Player g) {
		double dx = g.getX() - p.getX();
		double dz = g.getZ() - p.getZ();
		double distanza = Math.hypot(dx, dz);
		double vx = (g.getX() - g.xo) - (p.getX() - p.xo);
		double vz = (g.getZ() - g.zo) - (p.getZ() - p.zo);
		if (distanza < 0.01) return 0;
		return Math.clamp((dx * vx + dz * vz) / distanza, -0.5, 0.5);
	}

	static void regola(float[] tasti, double distanza, double variazione, float yaw,
	                   boolean resetRichiesto, boolean colpito, int immunita) {
		if (Math.abs(yaw) > 40 || tasti[Osservazione.AVANTI] == 0) return;
		double prossima = distanza + variazione;
		// In recupero o quando il rivale esce dalla portata serve tutta la velocità.
		if (colpito || prossima >= ConfigRegole.PORTATA - 0.15 || variazione > 0.10) return;

		// Un solo tick di S se stiamo per attraversarlo. Il resto del tempo basta rilasciare W.
		boolean collisione = prossima < 0.85 && variazione < -0.10;
		boolean tap = resetRichiesto && prossima < 1.75;
		boolean troppoVicino = immunita > 4 && prossima < 1.5 && variazione < -0.05;
		if (collisione || tap || troppoVicino) {
			tasti[Osservazione.AVANTI] = 0;
			tasti[Osservazione.SCATTO] = 0;
			tasti[Osservazione.INDIETRO] = collisione ? 1 : 0;
		}
	}
}
