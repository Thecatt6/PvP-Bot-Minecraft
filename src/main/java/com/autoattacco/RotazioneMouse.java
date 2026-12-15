package com.autoattacco;

import net.minecraft.util.Mth;

/** Matematica condivisa con MouseHandler per i passi del mouse e il limite verticale. */
final class RotazioneMouse {
	private RotazioneMouse() {}

	static Preparazione prepara(double sensibilita, boolean smoothCamera, boolean mirinoPrimaPersona) {
		return new Preparazione(smoothCamera, fattore(sensibilita, !smoothCamera && mirinoPrimaPersona));
	}

	static double fattore(double sensibilita, boolean mirinoPrimaPersona) {
		double f = sensibilita * 0.6F + 0.2F;
		return f * f * f * (mirinoPrimaPersona ? 1.0 : 8.0);
	}

	static float angolo(int passi, double fattore) {
		return (float) (passi * fattore) * 0.15F;
	}

	/** Stato minimo del filtro SmoothDouble, letto dal MouseHandler vanilla. */
	record StatoSmooth(double targetValue, double remainingValue, double lastAmount) {}
	record PassoSmooth(StatoSmooth stato, double delta) {}
	record Delta(double yaw, double pitch) {}

	/** Delta bot non ancora applicati: evita che restino in coda quando il mouse perde la cattura. */
	static final class DeltaPendente {
		private double yaw, pitch;
		private boolean daApplicare;

		void aggiungi(double deltaYaw, double deltaPitch) {
			yaw += deltaYaw;
			pitch += deltaPitch;
			daApplicare = true;
		}

		boolean daApplicare() { return daApplicare; }
		boolean vuoto() { return yaw == 0 && pitch == 0; }
		double yaw() { return yaw; }
		double pitch() { return pitch; }

		Delta consuma() {
			Delta delta = new Delta(yaw, pitch);
			azzera();
			return delta;
		}

		void azzera() {
			yaw = pitch = 0;
			daApplicare = false;
		}
	}

	/** Replica un singolo passo di SmoothDouble per prevedere il movimento manuale prima di sommare il bot. */
	static PassoSmooth filtraSmooth(StatoSmooth stato, double ingresso, double tempo) {
		double targetValue = stato.targetValue() + ingresso;
		double delta = targetValue - stato.remainingValue();
		double candidato = Mth.lerp(0.5, stato.lastAmount(), delta);
		double segno = Math.signum(delta);
		if (segno * delta > segno * stato.lastAmount()) delta = candidato;
		return new PassoSmooth(new StatoSmooth(targetValue,
				stato.remainingValue() + delta * tempo, candidato), delta * tempo);
	}

	/** Incremento target che fa restituire a SmoothDouble il delta richiesto in questo fotogramma. */
	static double ingressoPerDeltaSmooth(StatoSmooth stato, double delta, double tempo) {
		if (!Double.isFinite(delta) || !Double.isFinite(tempo) || tempo <= 0) return Double.NaN;
		double richiesto = delta / tempo;
		double segno = Math.signum(richiesto);
		double residuo = segno * richiesto > segno * stato.lastAmount()
				? 2 * richiesto - stato.lastAmount() : richiesto;
		return stato.remainingValue() + residuo - stato.targetValue();
	}

	static Passi quantizza(float gradi, float passo, double residuo) {
		if (!Float.isFinite(gradi) || !Float.isFinite(passo) || passo <= 0f) return new Passi(0, 0);
		double richiesti = gradi / (double) passo + residuo;
		int interi = (int) Math.copySign(Math.round(Math.abs(richiesti)), richiesti);
		return new Passi(interi, richiesti - interi);
	}

	static int limitaPassiPitch(float pitch, int passi, float passo, double fattore) {
		if (passi == 0 || Math.abs(pitch + angolo(passi, fattore)) <= 90f) return passi;
		double spazio = passi > 0 ? 90.0 - pitch : 90.0 + pitch;
		int massimo = Math.max(0, (int) Math.floor(spazio / passo));
		return passi > 0 ? massimo : -massimo;
	}

	static float limitaPitchContinuo(float pitch, float giro) {
		return Mth.clamp(giro, -90f - pitch, 90f - pitch);
	}

	record Passi(int interi, double residuo) {}
	record Preparazione(boolean continua, double fattore) {}
}
