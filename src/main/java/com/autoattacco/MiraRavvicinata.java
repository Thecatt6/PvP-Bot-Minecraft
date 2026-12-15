package com.autoattacco;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Correzioni a distanza di contatto, dove la direzione verso il centro è instabile. */
final class MiraRavvicinata {
	private static final float GUADAGNO = 0.35f;
	private static final float MASSIMO_GRADI_PER_TICK = 4f;
	private static final double ENTRATA = 0.08;
	private static final double USCITA = 0.16;
	private static final double DISTANZA_YAW_MINIMA = 0.08;

	private MiraRavvicinata() {}

	static boolean aContatto(AABB giocatore, AABB bersaglio, boolean giaAContatto) {
		return giocatore.inflate(giaAContatto ? USCITA : ENTRATA).intersects(bersaglio);
	}

	static void correggi(Vec3 occhi, Vec3 sguardo, double portata,
	                     AABB hitbox, float yaw, float pitch, float[] giro) {
		Vec3 fine = occhi.add(sguardo.scale(portata));
		if (hitbox.contains(occhi) || hitbox.clip(occhi, fine).isPresent()) {
			giro[0] = giro[1] = 0f;
			return;
		}

		// Proietta lo sguardo sulla profondità del mob e riporta il punto dentro la hitbox.
		// Il margine interno evita di mirare a uno spigolo che può uscire dal raggio al tick dopo.
		double profondita = hitbox.getCenter().subtract(occhi).dot(sguardo);
		Vec3 proiezione = occhi.add(sguardo.scale(Mth.clamp(profondita, 0.20, Math.max(0.20, portata))));
		Vec3 punto = new Vec3(dentro(proiezione.x, hitbox.minX, hitbox.maxX),
				dentro(proiezione.y, hitbox.minY, hitbox.maxY),
				dentro(proiezione.z, hitbox.minZ, hitbox.maxZ));
		double[] angoli = Bersagli.direzione(occhi, punto);
		double distanzaOrizzontale = Math.hypot(punto.x - occhi.x, punto.z - occhi.z);

		boolean circondaOcchi = occhi.x >= hitbox.minX && occhi.x <= hitbox.maxX
				&& occhi.z >= hitbox.minZ && occhi.z <= hitbox.maxZ;
		// Se gli occhi sono sopra l'impronta orizzontale del mob, o il punto utile è quasi sovrapposto
		// agli occhi, lo yaw verso la hitbox è mal definito: congelalo. La sola sovrapposizione dei
		// corpi non basta, altrimenti il bot non può riagganciare un mob che gli passa accanto fuori mira.
		giro[0] = circondaOcchi || distanzaOrizzontale < DISTANZA_YAW_MINIMA
				? 0f : correzione(Mth.wrapDegrees(angoli[0] - yaw));
		giro[1] = correzione(angoli[1] - pitch);
	}

	private static double dentro(double valore, double min, double max) {
		double margine = Math.min(0.04, (max - min) * 0.15);
		return Mth.clamp(valore, min + margine, max - margine);
	}

	private static float correzione(double errore) {
		return Mth.clamp((float) errore * GUADAGNO, -MASSIMO_GRADI_PER_TICK, MASSIMO_GRADI_PER_TICK);
	}
}
