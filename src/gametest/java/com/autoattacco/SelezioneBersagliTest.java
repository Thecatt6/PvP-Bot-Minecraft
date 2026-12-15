package com.autoattacco;

import java.util.List;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Controlla che un candidato non valido non nasconda il primo bersaglio valido successivo. */
public final class SelezioneBersagliTest {
	private SelezioneBersagliTest() {}

	public static void main(String[] args) {
		verifica();
		System.out.println("Selezione bersagli: candidati validi, raycast e superficie hitbox verificati.");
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
		Vec3 occhi = Vec3.ZERO;
		Vec3 sguardo = new Vec3(0, 0, 1);
		double sulRaggio = Bersagli.erroreHitbox(occhi, sguardo,
				new AABB(-0.5, -0.5, 2, 0.5, 0.5, 3), 0, 0, 6);
		double vicinoAlRaggio = Bersagli.erroreHitbox(occhi, sguardo,
				new AABB(0.2, -0.5, 2, 0.6, 0.5, 3), 0, 0, 6);
		double davantiConCentroDietro = Bersagli.erroreHitbox(occhi, sguardo,
				new AABB(0.2, -0.5, -0.8, 0.6, 0.5, 0.2), 0, 0, 6);
		double dietro = Bersagli.erroreHitbox(occhi, sguardo,
				new AABB(-0.5, -0.5, -3, 0.5, 0.5, -2), 0, 0, 6);
		if (sulRaggio != 0 || !Double.isFinite(vicinoAlRaggio) || vicinoAlRaggio <= 0
				|| !Double.isFinite(davantiConCentroDietro) || davantiConCentroDietro <= 0
				|| Double.isFinite(dietro)) {
			throw new IllegalStateException("La distanza angolare dalla superficie visibile della hitbox è errata.");
		}
	}

	private record Candidato(String nome, boolean valido) {}
}
