package com.autoattacco;

/** Controlli deterministici indipendenti dal modello e dal mondo di test. */
final class ProvaFluidita {
	private ProvaFluidita() {}

	static void verifica() {
		FluiditaMira filtro = new FluiditaMira();
		float[] giro = {3f, -4f};
		filtro.applica(giro, 2, 1, 1f);
		verifica(giro[0] == 3 && giro[1] == -4, "primo tick");
		giro = new float[2];
		filtro.applica(giro, 2, 2, 1f);
		verifica(giro[0] == 0 && giro[1] == 0, "arresto");
		giro = new float[]{4f, -4f};
		filtro.applica(giro, 2, 3, 1f);
		verifica(giro[0] > 0 && giro[0] < 4 && giro[1] > -4 && giro[1] < 0, "ripartenza");
		giro = new float[]{-1f, 2f};
		filtro.applica(giro, 2, 4, 1f);
		verifica(giro[0] < 0 && giro[1] > 0, "inversione");
		giro = new float[]{12f, -12f};
		filtro.applica(giro, 3, 5, 1f);
		verifica(giro[0] == 12 && giro[1] == -12, "cambio bersaglio");
		giro = new float[]{0.5f, -3f};
		filtro.applica(giro, 3, 7, 1f);
		verifica(giro[0] == 0.5f && giro[1] == -3, "tick saltato");
		giro = new float[]{1f, -2f};
		filtro.applica(giro, 3, 8, 0f);
		verifica(giro[0] == 1 && giro[1] == -2, "filtro spento");
	}

	private static void verifica(boolean ok, String prova) {
		if (!ok) throw new AssertionError("Fluidità mira · " + prova);
	}
}
