package com.autoattacco;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Spleef: trova l'avversario e il blocco su cui sta in piedi, e il punto di quel blocco
 * da puntare per romperlo (il bordo del lato superiore rivolto verso di te).
 */
public final class Spleef {
	private Spleef() {
	}

	/** Entro quanti blocchi cercare l'avversario a cui rompere il pavimento. */
	public static final double RAGGIO = 8.0;

	/** Avversario + blocco sotto i suoi piedi + punto da mirare. */
	public record Obiettivo(Entity avversario, BlockPos blocco, Vec3 punto) {
	}

	/** Come {@code ob}, ma col blocco dove l'avversario sarà fra {@code tick} tick (se è solido). */
	public static Obiettivo previsto(Minecraft mc, Obiettivo ob, int tick) {
		Entity e = ob.avversario();
		BlockPos b = BlockPos.containing(e.getX() + (e.getX() - e.xo) * tick, e.getY() - 0.2, e.getZ() + (e.getZ() - e.zo) * tick);
		if (b.equals(ob.blocco()) || mc.level.getBlockState(b).getCollisionShape(mc.level, b).isEmpty()) return ob;
		Vec3 occhi = mc.player.getEyePosition();
		Vec3 centro = new Vec3(b.getX() + 0.5, b.getY() + 1.0, b.getZ() + 0.5);
		Vec3 versoDiMe = new Vec3(occhi.x - centro.x, 0, occhi.z - centro.z);
		Vec3 punto = versoDiMe.lengthSqr() > 1e-6 ? centro.add(versoDiMe.normalize().scale(0.4)) : centro;
		return new Obiettivo(e, b, punto);
	}

	/**
	 * L'avversario più vicino che sta in piedi su un blocco solido, con il blocco e il punto da mirare.
	 * @param soloValidi true per il bot (solo bersagli permessi), false per la registrazione
	 */
	public static Obiettivo trova(Minecraft mc, boolean soloValidi) {
		LocalPlayer p = mc.player;
		Vec3 occhi = p.getEyePosition();
		Obiettivo migliore = null;
		double distMin = RAGGIO * RAGGIO;
		for (Entity e : mc.level.getEntities(p, p.getBoundingBox().inflate(RAGGIO),
				x -> (x instanceof Player || x instanceof Mob) && x.isAlive() && !x.isSpectator() && x.onGround())) {
			if (soloValidi && !Bersagli.valido(mc, e)) continue;
			double d = e.distanceToSqr(p);
			if (d > distMin || !p.hasLineOfSight(e)) continue;
			BlockPos sotto = BlockPos.containing(e.getX(), e.getY() - 0.2, e.getZ());
			if (mc.level.getBlockState(sotto).getCollisionShape(mc.level, sotto).isEmpty()) continue;
			// Bordo del lato superiore del blocco, dalla parte rivolta verso di te
			Vec3 centro = new Vec3(sotto.getX() + 0.5, sotto.getY() + 1.0, sotto.getZ() + 0.5);
			Vec3 versoDiMe = new Vec3(occhi.x - centro.x, 0, occhi.z - centro.z);
			Vec3 punto = versoDiMe.lengthSqr() > 1e-6 ? centro.add(versoDiMe.normalize().scale(0.4)) : centro;
			distMin = d;
			migliore = new Obiettivo(e, sotto, punto);
		}
		return migliore;
	}
}
