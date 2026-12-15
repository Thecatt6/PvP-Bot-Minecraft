package com.autoattacco;

/** Verifica che reazioni e sequenze non passino da un avversario al successivo. */
public final class StatoBersaglioPvPTest {
	private StatoBersaglioPvPTest() {}

	static void verifica() {
		StatoBersaglioPvP stato = new StatoBersaglioPvP();
		richiedi(stato.seleziona(17), "La prima selezione non è stata rilevata.");
		impostaStatoAttivo(stato);
		richiedi(!stato.seleziona(17) && stato.hitSelectTra == 3 && stato.canna == 5,
				"Lo stato attivo è stato perso senza cambiare bersaglio.");

		richiedi(stato.seleziona(29), "Il passaggio al nuovo bersaglio non è stato rilevato.");
		verificaVuoto(stato, 29);

		impostaStatoAttivo(stato);
		stato.nessunBersaglio();
		verificaVuoto(stato, -1);
	}

	private static void impostaStatoAttivo(StatoBersaglioPvP stato) {
		stato.hitSelectTra = 3;
		stato.tickColpibile = 2;
		stato.tickMirinoSuMe = 4;
		stato.canna = 5;
		stato.presaA = 1;
		stato.ascia = 6;
		stato.asciaColpitoA = 2;
		stato.suoUltimoColpo = 7;
		stato.clicExtra = 1;
		stato.scudoDeciso = true;
		stato.asciaDecisa = true;
		stato.suoSwingPrima = true;
	}

	private static void verificaVuoto(StatoBersaglioPvP stato, int idAtteso) {
		richiedi(stato.id == idAtteso && stato.hitSelectTra == -1 && stato.tickColpibile == 0
				&& stato.tickMirinoSuMe == 0 && stato.canna == -1 && stato.presaA == -1
				&& stato.ascia == -1 && stato.asciaColpitoA == -1 && stato.suoUltimoColpo == 100
				&& stato.clicExtra == 0 && !stato.scudoDeciso && !stato.asciaDecisa && !stato.suoSwingPrima,
				"È rimasto stato del bersaglio precedente.");
	}

	private static void richiedi(boolean condizione, String messaggio) {
		if (!condizione) throw new IllegalStateException("Stato bersaglio PvP: " + messaggio);
	}
}
