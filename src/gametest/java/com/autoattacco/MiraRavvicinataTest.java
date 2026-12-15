package com.autoattacco;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Regressioni geometriche eseguibili anche senza modello o client. */
public final class MiraRavvicinataTest {
	private static final Vec3 OCCHI = new Vec3(0, 1.62, 0);
	private static final double PORTATA = 3.0;
	private static final AABB GIOCATORE = new AABB(-0.3, 0, -0.3, 0.3, 1.8, 0.3);

	private MiraRavvicinataTest() {}

	public static void main(String[] args) {
		verifica();
		System.out.println("Mira ravvicinata: raggio, recupero, attraversamento e distacco verificati.");
	}

	static void verifica() {
		AABB davanti = new AABB(-0.2, 0, 0.3, 0.2, 1.85, 0.9);
		float[] giro = correggi(davanti, 0, 0);
		richiedi(giro[0] == 0f && giro[1] == 0f, "La visuale oscilla mentre il raggio è già sul mob.");

		AABB basso = new AABB(-0.2, 0, 0.15, 0.2, 0.7, 0.65);
		float pitch = 0f;
		for (int tick = 0; tick < 25; tick++) {
			giro = correggi(basso, 0, pitch);
			richiedi(Math.abs(giro[0]) < 0.01f && giro[1] >= 0f && giro[1] <= 4f,
					"Correzione instabile sul mob basso al tick " + tick + ": " + giro[0] + ", " + giro[1]);
			pitch += giro[1];
		}
		richiedi(basso.clip(OCCHI, OCCHI.add(Vec3.directionFromRotation(pitch, 0).scale(PORTATA))).isPresent(),
				"Il bot non riprende il mob basso dopo aver perso il mirino.");

		AABB laterale = davanti.move(0.55, 0, 0);
		float yaw = 0f;
		for (int tick = 0; tick < 25; tick++) {
			giro = correggi(laterale, yaw, 0);
			richiedi(giro[0] <= 0f && giro[0] >= -4f, "Correzione orizzontale brusca o nella direzione sbagliata.");
			yaw += giro[0];
		}
		richiedi(laterale.clip(OCCHI, OCCHI.add(Vec3.directionFromRotation(0, yaw).scale(PORTATA))).isPresent(),
				"Il bot non riprende il mob spostato di lato.");

		for (double centro : new double[] {-0.21, -0.02, 0.02, 0.21}) {
			AABB attraversa = new AABB(centro - 0.3, 0, -0.3, centro + 0.3, 0.9, 0.3);
			giro = correggi(attraversa, 75f, 0f);
			richiedi(giro[0] == 0f && giro[1] > 0f && giro[1] <= 4f,
					"La visuale gira quando il centro del mob passa sotto il giocatore.");
		}

			// Una sovrapposizione laterale non deve congelare la mira: il bot deve riagganciare il mob.
			for (double centro : new double[] {-0.55, 0.55}) {
				AABB attraversa = new AABB(centro - 0.3, 0, 0.2, centro + 0.3, 1.8, 0.8);
				richiedi(GIOCATORE.intersects(attraversa), "Il caso di prova non sovrappone le hitbox.");
				yaw = 0f;
				for (int tick = 0; tick < 20; tick++) {
					giro = correggi(attraversa, yaw, 0f);
					richiedi(centro < 0 ? giro[0] > 0f && giro[0] <= 4f : giro[0] < 0f && giro[0] >= -4f,
							"Lo yaw non riaggancia un mob mentre le hitbox si sovrappongono.");
					yaw += giro[0];
					if (attraversa.clip(OCCHI, OCCHI.add(Vec3.directionFromRotation(0, yaw).scale(PORTATA))).isPresent()) break;
				}
				richiedi(attraversa.clip(OCCHI, OCCHI.add(Vec3.directionFromRotation(0, yaw).scale(PORTATA))).isPresent(),
						"Il bot non riprende il mob durante la sovrapposizione delle hitbox.");
			}

			// Quando gli occhi sono dentro l'impronta orizzontale, lo yaw non ha una direzione stabile.
			AABB sottoOcchi = new AABB(-0.2, 0, -0.3, 0.2, 0.8, 0.3);
			giro = correggi(sottoOcchi, 90f, 0f);
			richiedi(giro[0] == 0f && giro[1] > 0f,
					"Lo yaw non resta stabile con gli occhi sopra l'impronta del mob.");

			// Appena fuori da un angolo della hitbox, il punto utile è così vicino agli occhi che lo yaw
			// cambia bruscamente al minimo spostamento del mob. Blocca solo lo yaw instabile.
			AABB angoloVicino = new AABB(0.005, 0, 0.005, 0.605, 1.8, 0.605);
			giro = correggi(angoloVicino, 135f, 0f);
			richiedi(giro[0] == 0f,
					"Lo yaw oscilla quando il punto di mira è quasi sovrapposto agli occhi durante una collisione.");

		AABB contatto = davanti.move(0, 0, 0.04);
		AABB margine = davanti.move(0, 0, 0.11);
		AABB distante = davanti.move(0, 0, 0.20);
		richiedi(MiraRavvicinata.aContatto(GIOCATORE, contatto, false), "Il contatto non viene rilevato.");
		richiedi(!MiraRavvicinata.aContatto(GIOCATORE, margine, false)
				&& MiraRavvicinata.aContatto(GIOCATORE, margine, true), "La mira cambia modalità al minimo distacco.");
		richiedi(!MiraRavvicinata.aContatto(GIOCATORE, distante, true), "La mira ravvicinata resta attiva dopo il distacco.");
	}

	private static float[] correggi(AABB hitbox, float yaw, float pitch) {
		float[] giro = {45f, -45f};
		MiraRavvicinata.correggi(OCCHI, Vec3.directionFromRotation(pitch, yaw), PORTATA,
				hitbox, yaw, pitch, giro);
		return giro;
	}

	private static void richiedi(boolean condizione, String messaggio) {
		if (!condizione) throw new IllegalStateException(messaggio);
	}
}
