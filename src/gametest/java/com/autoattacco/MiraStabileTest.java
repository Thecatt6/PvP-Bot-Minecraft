package com.autoattacco;

/** Regressioni su incremento, arresto e inversione della mira. */
final class MiraStabileTest {
	private MiraStabileTest() {}

	static void verifica() {
		controlla(40f, 0f, 14f, 14f);
		controlla(40f, 14f, 14f, 28f);
		controlla(-40f, -14f, 14f, -28f);
		controlla(-40f, 22f, 14f, 0f);
		controlla(-40f, 9f, 14f, -5f);
		controlla(0f, 28f, 14f, 0f);
		controlla(3f, 28f, 14f, 3f);
		controlla(-0.02f, 0.02f, 6f, -0.02f);
		controlla(Float.NaN, 0f, 14f, 0f);
	}

	private static void controlla(float voluto, float precedente, float limite, float atteso) {
		float ottenuto = MiraStabile.limitaAccelerazione(voluto, precedente, limite);
		if (ottenuto != atteso) {
			throw new IllegalStateException("Mira stabile: atteso " + atteso + " gradi, ottenuto " + ottenuto);
		}
	}
}
