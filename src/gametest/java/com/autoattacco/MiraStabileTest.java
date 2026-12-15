package com.autoattacco;

/** Regressioni su incremento, arresto e inversione della mira. */
public final class MiraStabileTest {
	private MiraStabileTest() {}

	public static void main(String[] args) {
		verifica();
		System.out.println("Mira stabile: sorgenti d'inseguimento e accelerazione verificate.");
	}

	static void verifica() {
		verificaInseguimenti();
		limite(14f, MiraStabile.limiteAumento(true, false));
		limite(6f, MiraStabile.limiteAumento(true, true));
		limite(18f, MiraStabile.limiteAumento(false, false));
		limite(8f, MiraStabile.limiteAumento(false, true));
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

	private static void limite(float atteso, float ottenuto) {
		if (atteso != ottenuto) {
			throw new IllegalStateException("Mira stabile: atteso limite " + atteso + ", ottenuto " + ottenuto);
		}
	}

	private static void verificaInseguimenti() {
		for (String fonte : new String[] {"mira", "mira+aggancio", "profilo", "arco", "lancio", "pala",
				"rete+correzione", "rete+lontano", "rete+apertura"}) {
			if (!MiraStabile.insegueBersaglio(fonte, false)) {
				throw new IllegalStateException("La fonte " + fonte + " deve usare i limiti brevi d'inseguimento.");
			}
		}
		for (String fonte : new String[] {"rete", "rete_mai_fermo"}) {
			if (MiraStabile.insegueBersaglio(fonte, false)) {
				throw new IllegalStateException("La fonte " + fonte + " non deve essere classificata come inseguimento.");
			}
		}
		if (!MiraStabile.insegueBersaglio("rete", true)
				|| MiraStabile.insegueBersaglio(null, false)) {
			throw new IllegalStateException("Il contatto o una fonte nulla sono classificati male.");
		}
	}

	private static void controlla(float voluto, float precedente, float limite, float atteso) {
		float ottenuto = MiraStabile.limitaAccelerazione(voluto, precedente, limite);
		if (ottenuto != atteso) {
			throw new IllegalStateException("Mira stabile: atteso " + atteso + " gradi, ottenuto " + ottenuto);
		}
	}
}
