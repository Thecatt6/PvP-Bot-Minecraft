package com.autoattacco;

/** Limiti di mira: partenze più stabili e finestre corte mentre la rotazione segue un bersaglio. */
final class MiraStabile {
	private MiraStabile() {}

	static float limiteAumento(boolean smoothCamera, boolean verticale) {
		if (smoothCamera) return verticale ? 6f : 14f;
		return verticale ? 8f : 18f;
	}

	/** I limiti a 20 e 100 tick valgono solo mentre il bot orienta liberamente la visuale. */
	static boolean insegueBersaglio(String fonte, boolean aContatto) {
		return aContatto || (fonte != null && (fonte.contains("aggancio") || fonte.startsWith("mira")
				|| fonte.startsWith("profilo") || fonte.startsWith("arco")
				|| fonte.startsWith("lancio") || fonte.startsWith("pala")
				|| fonte.contains("correzione") || fonte.contains("lontano") || fonte.contains("apertura")));
	}

	static float limitaAccelerazione(float voluto, float precedente, float massimoAumento) {
		if (!Float.isFinite(voluto)) return 0f;
		if (voluto == 0f) return 0f;
		float velocitaPrecedente = Math.abs(precedente);
		float massimo = Math.signum(voluto) == Math.signum(precedente)
				? velocitaPrecedente + massimoAumento
				: Math.max(0f, massimoAumento - velocitaPrecedente);
		return Math.copySign(Math.min(Math.abs(voluto), massimo), voluto);
	}
}
