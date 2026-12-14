package com.autoattacco;

import static com.autoattacco.DistanzaDuello.Movimento.ARRETRA;
import static com.autoattacco.DistanzaDuello.Movimento.AVVICINA;
import static com.autoattacco.DistanzaDuello.Movimento.TIENI;

final class DistanzaDuelloTest {
	private DistanzaDuelloTest() {}

	static void verifica() {
		controlla(1.0, 0, false, ARRETRA);
		controlla(1.7, 0, false, TIENI);
		controlla(1.9, 0, true, TIENI);
		controlla(1.9, 0, false, AVVICINA);
		controlla(2.2, 0, true, AVVICINA);
		controlla(1.0, 80, true, AVVICINA);
		controlla(4.0, 0, true, AVVICINA);
	}

	private static void controlla(double distanza, float yaw, boolean teneva, DistanzaDuello.Movimento atteso) {
		DistanzaDuello.Movimento ottenuto = DistanzaDuello.scegli(distanza, 3.0, 2.2, yaw, teneva);
		if (ottenuto != atteso) throw new IllegalStateException("Distanza duello a " + distanza + ": " + ottenuto);
	}
}
