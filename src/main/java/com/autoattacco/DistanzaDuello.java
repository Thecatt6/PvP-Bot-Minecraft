package com.autoattacco;

/** Tiene spazio nel corpo a corpo lasciando margine per il passo successivo. */
final class DistanzaDuello {
	enum Movimento { AVVICINA, TIENI, ARRETRA }

	private DistanzaDuello() {}

	static Movimento scegli(double distanza, double portata, double troppoVicino, float erroreYaw, boolean tenevaSpazio) {
		if (Math.abs(erroreYaw) > 40f || portata <= 0) return Movimento.AVVICINA;
		double soglia = Math.min(troppoVicino - 0.30, portata * 0.60);
		if (soglia <= 0) return Movimento.AVVICINA;
		if (distanza < soglia * 0.70) return Movimento.ARRETRA;
		double ripresa = Math.min(portata, soglia + 0.30);
		if (distanza < (tenevaSpazio ? ripresa : soglia)) return Movimento.TIENI;
		return Movimento.AVVICINA;
	}
}
