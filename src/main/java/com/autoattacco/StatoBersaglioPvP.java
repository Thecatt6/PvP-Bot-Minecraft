package com.autoattacco;

/** Stato di combattimento che appartiene al bersaglio attuale, non al giocatore. */
final class StatoBersaglioPvP {
	int id = -1;
	int hitSelectTra = -1;
	int tickColpibile, tickMirinoSuMe;
	int canna = -1, presaA = -1;
	int ascia = -1, asciaColpitoA = -1;
	int suoUltimoColpo = 100;
	int clicExtra;
	boolean scudoDeciso, asciaDecisa, suoSwingPrima;

	boolean seleziona(int nuovoId) {
		if (id == nuovoId) return false;
		id = nuovoId;
		azzeraPerBersaglio();
		return true;
	}

	void nessunBersaglio() {
		id = -1;
		azzeraPerBersaglio();
	}

	void azzera() {
		nessunBersaglio();
	}

	private void azzeraPerBersaglio() {
		hitSelectTra = -1;
		tickColpibile = 0;
		tickMirinoSuMe = 0;
		canna = -1;
		presaA = -1;
		ascia = -1;
		asciaColpitoA = -1;
		suoUltimoColpo = 100;
		clicExtra = 0;
		scudoDeciso = false;
		asciaDecisa = false;
		suoSwingPrima = false;
	}
}
