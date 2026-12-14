package com.autoattacco;

import java.util.ArrayDeque;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Effetti solo grafici (li vedi solo tu, non cambiano niente nel gioco):
 * - la scia del percorso fatto dal bot, che sfuma dopo qualche secondo;
 * - un riquadro intorno all'avversario che il bot sta attaccando (lampeggia rosso quando lo colpisci) e un
 *   puntino dove sta mirando.
 * Si disegnano con i "gizmo" di Minecraft (le stesse linee del debug), raccolti a ogni fotogramma.
 */
public final class EffettiBot {
	private EffettiBot() {}

	/** Punto della scia: posizione e tick in cui è stato registrato. */
	private record Punto(Vec3 pos, long tick) {}

	private static final ArrayDeque<Punto> scia = new ArrayDeque<>();
	private static long tickOra;
	/** Bersaglio e punto di mira (relativo ai piedi del bersaglio), aggiornati da BotNeurale a ogni tick. */
	private static int idBersaglio = -1;
	private static Vec3 puntoMiraRelativo;
	private static int ultimoTickBersaglio = -1000;

	public static void registra() {
		LevelRenderEvents.BEFORE_GIZMOS.register(ctx -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null || mc.level == null) return;
			if (scia.isEmpty() && idBersaglio < 0) return;
			try (Gizmos.TemporaryCollection c = mc.levelRenderer.collectPerFrameRenderThreadGizmos()) {
				disegna(mc);
			} catch (RuntimeException e) {
				// un effetto grafico non deve mai far crashare il gioco
				AutoAttaccoClient.LOG.warn("Effetti bot: {}", e.toString());
			}
		});
	}

	/** Chiamata a fine tick: aggiunge il punto alla scia (solo col bot acceso) e toglie quelli vecchi. */
	public static void tick(Minecraft mc) {
		tickOra++;
		LocalPlayer p = mc.player;
		if (p == null) {
			scia.clear();
			idBersaglio = -1;
			return;
		}
		if (BotNeurale.attivo() && ConfigRegole.effettoPercorso()) {
			Vec3 piedi = p.position().add(0, 0.05, 0);
			Punto ultimo = scia.peekLast();
			if (ultimo == null || ultimo.pos().distanceToSqr(piedi) > 0.0025) {
				// salto grande (teletrasporto, respawn): la scia ricomincia
				if (ultimo != null && ultimo.pos().distanceToSqr(piedi) > 16) scia.clear();
				scia.addLast(new Punto(piedi, tickOra));
			}
		}
		int durata = ConfigRegole.durataPercorso();
		while (!scia.isEmpty() && tickOra - scia.peekFirst().tick() > durata) scia.removeFirst();
		while (scia.size() > 400) scia.removeFirst();
		if (!BotNeurale.attivo() || p.tickCount - ultimoTickBersaglio > 2) idBersaglio = -1;
	}

	/** Da BotNeurale: chi sta attaccando e dove mira (punto assoluto nel mondo, o null). */
	public static void bersaglio(Entity e, Vec3 punto, int tickGiocatore) {
		if (e == null) {
			idBersaglio = -1;
			return;
		}
		idBersaglio = e.getId();
		puntoMiraRelativo = punto == null ? null : punto.subtract(e.position());
		ultimoTickBersaglio = tickGiocatore;
	}

	public static void azzera() {
		scia.clear();
		idBersaglio = -1;
	}

	private static void disegna(Minecraft mc) {
		float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		disegnaScia(mc, pt);
		disegnaBersaglio(mc, pt);
	}

	private static void disegnaScia(Minecraft mc, float pt) {
		if (scia.size() < 2 || !ConfigRegole.effettoPercorso()) return;
		float durata = Math.max(1, ConfigRegole.durataPercorso());
		float ora = tickOra + pt;
		Punto prima = null;
		for (Punto q : scia) {
			if (prima != null) linea(prima.pos(), q.pos(), (ora - q.tick()) / durata);
			prima = q;
		}
		// ultimo pezzo fino a dove sei adesso (interpolato: la scia ti segue senza scatti)
		if (BotNeurale.attivo() && prima != null) {
			Vec3 adesso = mc.player.getPosition(pt).add(0, 0.05, 0);
			if (adesso.distanceToSqr(prima.pos()) < 16) linea(prima.pos(), adesso, 0f);
		}
	}

	/** Un pezzo di scia: azzurro quando è appena fatto, poi viola e trasparente man mano che invecchia. */
	private static void linea(Vec3 a, Vec3 b, float eta) {
		eta = Mth.clamp(eta, 0f, 1f);
		int alfa = (int) (230 * (1f - eta));
		if (alfa < 8) return;
		int r = (int) Mth.lerp(eta, 40, 170);
		int g = (int) Mth.lerp(eta, 220, 60);
		int bl = 255;
		Gizmos.line(a, b, ARGB.color(alfa, r, g, bl), 3f);
	}

	private static void disegnaBersaglio(Minecraft mc, float pt) {
		if (idBersaglio < 0 || !ConfigRegole.effettoRiquadro()) return;
		Entity e = mc.level.getEntity(idBersaglio);
		if (e == null || e.isRemoved()) return;
		// riquadro alla posizione interpolata (si muove fluido con l'avversario)
		Vec3 spost = e.getPosition(pt).subtract(e.position());
		AABB box = e.getBoundingBox().move(spost).inflate(0.08);
		boolean colpito = e instanceof LivingEntity le && le.hurtTime > 0;
		// arancione, rosso per un attimo quando lo colpisci; pulsa piano
		float pulsa = 0.5f + 0.5f * Mth.sin((tickOra + pt) * 0.35f);
		int bordo = colpito ? ARGB.color(255, 255, 40, 40) : ARGB.color(255, 255, (int) (140 + 40 * pulsa), 0);
		int riempi = colpito ? ARGB.color(70, 255, 40, 40) : ARGB.color((int) (25 + 20 * pulsa), 255, 150, 0);
		Gizmos.cuboid(box, GizmoStyle.strokeAndFill(bordo, 2.5f, riempi));
		if (puntoMiraRelativo != null && ConfigRegole.effettoPuntoMira()) {
			Gizmos.point(e.getPosition(pt).add(puntoMiraRelativo), ARGB.color(255, 255, 255, 255), 6f);
		}
	}
}
