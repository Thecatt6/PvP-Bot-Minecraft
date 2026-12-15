package com.autoattacco;

import net.minecraft.util.SmoothDouble;

/** Controlla la quantizzazione e i due percorsi speciali di MouseHandler 26.3. */
public final class RotazioneMouseTest {
	private RotazioneMouseTest() {}

	public static void main(String[] args) {
		verifica();
		System.out.println("GCD mira: sensibilità, mirino, residui, Smooth Camera e pitch verificati.");
	}

	static void verifica() {
		for (double sensibilita : new double[] {0.0, 0.25, 0.5, 0.75, 1.0}) {
			RotazioneMouse.Preparazione normale = RotazioneMouse.prepara(sensibilita, false, false);
			RotazioneMouse.Preparazione mirino = RotazioneMouse.prepara(sensibilita, false, true);
			RotazioneMouse.Preparazione morbida = RotazioneMouse.prepara(sensibilita, true, true);
			richiedi(!normale.continua() && !mirino.continua() && morbida.continua(),
					"Percorso di rotazione errato per smoothCamera o mirino.");
			richiedi(vicino(mirino.fattore() * 8.0, normale.fattore()),
					"Il GCD in prima persona con mirino non usa s^3.");
			richiedi(vicino(morbida.fattore(), normale.fattore()),
					"smoothCamera non ha la precedenza sul fattore del mirino.");

			float passo = RotazioneMouse.angolo(1, normale.fattore());
			double residuo = 0;
			double richiestoTotale = 0, applicatoTotale = 0;
			for (float frazione : new float[] {0.2f, 0.2f, 0.2f, 0.2f, -0.3f, 1.1f}) {
				float richiesto = passo * frazione;
				RotazioneMouse.Passi quantizzati = RotazioneMouse.quantizza(richiesto, passo, residuo);
				residuo = quantizzati.residuo();
				richiestoTotale += richiesto;
				applicatoTotale += RotazioneMouse.angolo(quantizzati.interi(), normale.fattore());
				richiedi(Math.abs(residuo) <= 0.50001,
						"Il residuo del GCD supera mezzo passo a sensibilita " + sensibilita + ".");
			}
			richiedi(Math.abs(richiestoTotale - applicatoTotale - residuo * passo) < 0.00001,
					"La quantizzazione perde o aggiunge rotazione a sensibilita " + sensibilita + ".");
		}

		verificaFiltroSmoothCamera();
		verificaConsumoDeltaPendente();

		float passo = RotazioneMouse.angolo(1, RotazioneMouse.prepara(0.5, false, false).fattore());
		richiedi(RotazioneMouse.limitaPassiPitch(89.9f, 1, passo,
				RotazioneMouse.prepara(0.5, false, false).fattore()) == 0,
				"Il pitch quantizzato supera il limite superiore.");
		richiedi(RotazioneMouse.limitaPassiPitch(89.9f, -1, passo,
				RotazioneMouse.prepara(0.5, false, false).fattore()) == -1,
				"Il pitch quantizzato non rientra dal limite superiore.");
		richiedi(vicino(RotazioneMouse.limitaPitchContinuo(89.9f, 5f), 0.1),
				"Il pitch continuo supera il limite superiore.");
	}

	private static void verificaFiltroSmoothCamera() {
		double fattore = RotazioneMouse.prepara(0.5, true, false).fattore();
		double tempo = fattore / 60.0;
		double[] mano = {0.4, -0.2, 0, 0.7, -0.5, 0};
		double[] bot = {1.5, 0.8, -0.4, -2.0, 0.3, 0};
		for (int frame = 0; frame < bot.length; frame++) {
			// Ricostruisce il filtro con il solo input manuale precedente: è lo stato che il client
			// deve mantenere dopo aver mostrato anche il delta del bot nel fotogramma precedente.
			SmoothDouble filtro = new SmoothDouble();
			RotazioneMouse.StatoSmooth stato = new RotazioneMouse.StatoSmooth(0, 0, 0);
			for (int precedente = 0; precedente < frame; precedente++) {
				RotazioneMouse.PassoSmooth passoManuale = RotazioneMouse.filtraSmooth(stato,
						mano[precedente] * fattore, tempo);
				double movimentoManuale = filtro.getNewDeltaValue(mano[precedente] * fattore, tempo);
				richiedi(vicino(movimentoManuale, passoManuale.delta()),
					"Lo stato manuale di Smooth Camera diverge al fotogramma " + precedente + ".");
				stato = passoManuale.stato();
			}
			boolean inverti = frame % 2 == 1;
			double segno = inverti ? -1 : 1;
			RotazioneMouse.PassoSmooth previsioneMano = RotazioneMouse.filtraSmooth(stato,
					mano[frame] * fattore, tempo);
			double richiestoFiltro = previsioneMano.delta() + bot[frame] / (0.15F * segno);
			double ingresso = RotazioneMouse.ingressoPerDeltaSmooth(stato, richiestoFiltro, tempo);
			double inputMouse = ingresso / fattore;
			double reale = filtro.getNewDeltaValue(inputMouse * fattore, tempo);
			RotazioneMouse.PassoSmooth passo = RotazioneMouse.filtraSmooth(stato, inputMouse * fattore, tempo);
			double movimentoCamera = reale * 0.15F * segno;
			double atteso = previsioneMano.delta() * 0.15F * segno + bot[frame];
			richiedi(vicino(reale, richiestoFiltro) && vicino(reale, passo.delta())
					&& vicino(movimentoCamera, atteso),
				"Smooth Camera non conserva mira e input manuale al fotogramma " + frame + ".");
			// In produzione, al RETURN di turnPlayer si ripristina questo stato manuale, non quello
			// sintetico (passo.stato()), altrimenti il residuo del bot si ripete e accelera la visuale.
			stato = previsioneMano.stato();
		}
	}

	private static void verificaConsumoDeltaPendente() {
		RotazioneMouse.DeltaPendente pendente = new RotazioneMouse.DeltaPendente();
		pendente.aggiungi(1.25, -0.5);
		pendente.aggiungi(0.75, 0.5);
		richiedi(pendente.daApplicare() && vicino(pendente.yaw(), 2.0) && vicino(pendente.pitch(), 0),
			"I delta in attesa non si sono sommati correttamente al cambio di percorso.");

		RotazioneMouse.Delta applicato = pendente.consuma();
		RotazioneMouse.Delta doppio = pendente.consuma();
		richiedi(vicino(applicato.yaw(), 2.0) && vicino(applicato.pitch(), 0)
				&& !pendente.daApplicare() && pendente.vuoto()
				&& vicino(doppio.yaw(), 0) && vicino(doppio.pitch(), 0),
			"Un delta già applicato resta pendente e viene duplicato al fotogramma successivo.");
	}

	private static boolean vicino(double a, double b) {
		return Math.abs(a - b) < 0.00001;
	}

	private static void richiedi(boolean condizione, String messaggio) {
		if (!condizione) throw new IllegalStateException("Rotazione mouse: " + messaggio);
	}
}
