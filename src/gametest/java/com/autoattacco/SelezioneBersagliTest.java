package com.autoattacco;

import java.util.List;

/** Controlla che un candidato non valido non nasconda il primo bersaglio valido successivo. */
public final class SelezioneBersagliTest {
	private SelezioneBersagliTest() {}

	public static void main(String[] args) {
		verifica();
		System.out.println("Selezione bersagli: candidati non validi saltati e raycast limitato al raggio.");
	}

	static void verifica() {
		List<Candidato> vicini = List.of(
				new Candidato("alleato", false),
				new Candidato("creativo", false),
				new Candidato("avversario", true),
				new Candidato("altro-avversario", true));
		Candidato scelto = Bersagli.primoValido(vicini, Candidato::valido);
		if (scelto == null || !scelto.nome().equals("avversario")) {
			throw new IllegalStateException("Un candidato non valido ha bloccato la selezione del bersaglio.");
		}
		if (Bersagli.primoValido(vicini.subList(0, 2), Candidato::valido) != null
				|| Bersagli.primoValido(List.<Candidato>of(), Candidato::valido) != null) {
			throw new IllegalStateException("La selezione ha restituito un candidato non valido o inesistente.");
		}
		if (!Bersagli.risultatoMiratoValido(true, 35.9, 6)
				|| Bersagli.risultatoMiratoValido(false, 1, 6)
				|| Bersagli.risultatoMiratoValido(true, 36.1, 6)
				|| Bersagli.risultatoMiratoValido(true, Double.NaN, 6)) {
			throw new IllegalStateException("Il risultato del raycast supera validità o raggio.");
		}
	}

	private record Candidato(String nome, boolean valido) {}
}
