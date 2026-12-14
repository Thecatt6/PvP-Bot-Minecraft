package com.autoattacco;

/** Limita la partenza di un giro. Le frenate e le pause decise dalla rete restano immediate. */
final class MiraStabile {
	private MiraStabile() {}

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
