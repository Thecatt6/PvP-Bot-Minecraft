package com.autoattacco;

/** Filtra la velocità angolare senza leggere posizione o direzione del bersaglio. */
final class FluiditaMira {
	private final float[] precedente = new float[2];
	private int id = -1, ultimoTick;

	void azzera() {
		id = -1;
	}

	void applica(float[] giro, int bersaglio, int tick, float intensita) {
		if (intensita <= 0 || bersaglio < 0) {
			azzera();
			return;
		}
		if (bersaglio == id && tick == ultimoTick + 1) {
			for (int i = 0; i < 2; i++) {
				float ora = giro[i], prima = precedente[i];
				// Meno inerzia nelle svolte ampie e nelle inversioni. Una pausa resta una pausa.
				if (ora == 0) continue;
				float peso = 0.75f * intensita / (1 + Math.abs(ora - prima) / 12f);
				if (ora * prima < 0) peso *= 0.5f;
				float delta = peso * (prima - ora);
				float limite = Math.min(3f, Math.abs(ora) * 0.75f);
				giro[i] = ora + Math.clamp(delta, -limite, limite);
			}
		}
		id = bersaglio;
		ultimoTick = tick;
		precedente[0] = giro[0];
		precedente[1] = giro[1];
	}
}
