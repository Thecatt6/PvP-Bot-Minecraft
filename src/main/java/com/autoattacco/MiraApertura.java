package com.autoattacco;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Durante l'apertura aiuta la rete a trovare la hitbox senza girare verso avversari fuori visuale. */
final class MiraApertura {
	private MiraApertura() {}

	static boolean correggi(Vec3 occhi, AABB box, double portata, float yaw, float pitch, float[] giro) {
		double profondita = portata + 0.85;
		if (box.distanceToSqr(occhi) > profondita * profondita || box.contains(occhi)) return false;
		if (attraversa(box, occhi, profondita, yaw + giro[0], pitch + giro[1])) return false;

		// Se il mirino è già sulla hitbox, mantieni quanta rotazione prevista è possibile.
		if (attraversa(box, occhi, profondita, yaw, pitch)) {
			float frazione = 0.5f;
			for (int i = 0; i < 3; i++, frazione *= 0.5f) {
				if (attraversa(box, occhi, profondita, yaw + giro[0] * frazione, pitch + giro[1] * frazione)) {
					giro[0] *= frazione;
					giro[1] *= frazione;
					return true;
				}
			}
			giro[0] = giro[1] = 0f;
			return true;
		}

		Vec3 centro = box.getCenter();
		Vec3 busto = new Vec3(centro.x, box.minY + box.getYsize() * 0.70, centro.z);
		double[] angoli = Bersagli.direzione(occhi, busto);
		float erroreYaw = (float) Mth.wrapDegrees(angoli[0] - yaw);
		float errorePitch = (float) (angoli[1] - pitch);
		if (Math.abs(erroreYaw) > 65f || Math.abs(errorePitch) > 50f) return false;
		giro[0] = versoBusto(giro[0], erroreYaw, 12f);
		giro[1] = versoBusto(giro[1], errorePitch, 6f);
		return true;
	}

	private static boolean attraversa(AABB box, Vec3 occhi, double distanza, float yaw, float pitch) {
		Vec3 fine = occhi.add(Vec3.directionFromRotation(Mth.clamp(pitch, -90f, 90f), yaw).scale(distanza));
		return box.clip(occhi, fine).isPresent();
	}

	private static float versoBusto(float previsto, float errore, float massimo) {
		float spinta = errore * 0.40f;
		float giro = Math.signum(previsto) == Math.signum(errore) ? previsto * 0.30f + spinta * 0.70f : spinta;
		float limite = Math.min(Math.abs(errore), massimo);
		return Mth.clamp(giro, -limite, limite);
	}
}
