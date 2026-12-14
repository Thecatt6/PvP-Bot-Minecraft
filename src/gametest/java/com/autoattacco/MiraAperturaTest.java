package com.autoattacco;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class MiraAperturaTest {
	private MiraAperturaTest() {}

	static void verifica() {
		Vec3 occhi = new Vec3(0, 1.62, 0);
		AABB davanti = new AABB(-0.3, 0, 2.4, 0.3, 1.8, 3.0);
		float[] giroInBox = {2f, 0f};
		if (MiraApertura.correggi(occhi, davanti, 3.0, 0, 0, giroInBox) || giroInBox[0] != 2f) {
			throw new IllegalStateException("Mira in apertura: corretto un movimento già allineato.");
		}
		float[] giroFuori = {30f, 0f};
		if (!MiraApertura.correggi(occhi, davanti, 3.0, 0, 0, giroFuori) || !(giroFuori[0] >= 0f && giroFuori[0] < 8f)) {
			throw new IllegalStateException("Mira in apertura: il movimento oltrepassa la hitbox.");
		}
		float[] recupero = {3f, 0f};
		AABB diLato = davanti.move(1.0, 0, 0);
		if (!MiraApertura.correggi(occhi, diLato, 3.0, 0, 0, recupero) || recupero[0] >= 0f || recupero[0] < -12f) {
			throw new IllegalStateException("Mira in apertura: recupero brusco o nel verso opposto.");
		}
		if (MiraApertura.correggi(occhi, davanti.move(0, 0, -6.0), 3.0, 0, 0, giroInBox)) {
			throw new IllegalStateException("Mira in apertura: riconosciuto un avversario dietro al giocatore.");
		}
	}
}
