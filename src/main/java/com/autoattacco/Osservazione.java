package com.autoattacco;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.ClipContext;
import java.util.SortedSet;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Trasforma "cosa vede il giocatore" in una lista di numeri (le osservazioni)
 * e "cosa fa il giocatore" in un'altra lista (le azioni).
 *
 * L'ordine e i nomi devono restare identici fra registrazione, allenamento e bot:
 * se li cambi, devi registrare di nuovo e riallenare.
 */
public final class Osservazione {
	private Osservazione() {
	}

	public static final int MOB_VISTI = 3;
	public static final int GIOCATORI_VISTI = 2;
	public static final double RAGGIO_MOB = 16.0;
	public static final double RAGGIO_GIOCATORI = 24.0;
	/**
	 * Massima rotazione per tick registrata/usata (gradi). Era 30: troppo poco per gli scatti veloci
	 * nel PvP, quindi ora è 60. allena.py converte da solo le registrazioni fatte con 30.
	 */
	public static final float ROTAZIONE_MAX = 60.0f;

	private static final int[] DIREZIONI = {0, 45, 90, 135, 180, 225, 270, 315};
	private static final int GRIGLIA_SU_MIN = -1, GRIGLIA_SU_MAX = 2;
	private static final int GRIGLIA_AVANTI_MIN = -1, GRIGLIA_AVANTI_MAX = 3;
	private static final int GRIGLIA_LATO = 2;
	/** Mezzo lato della mappa del pavimento: 4 -> 9x9 blocchi. */
	private static final int PAVIMENTO = 4;
	/** Mezzo lato della mappa del pavimento attorno all'avversario: 2 -> 5x5. */
	private static final int PAV_AVVERSARIO = 2;
	/** Fra quanti tick si prevede la posizione dell'avversario. */
	private static final int TICK_PREVISIONE = 8;

	// ===================== AZIONI =====================
	// [0..12] pulsanti si/no, [13..21] slot della hotbar, [22..30] slot usato quando clicchi
	// (per imparare l'attribute swapping: cambio arma proprio nel tick del colpo), [31..32] rotazioni
	public static final int AVANTI = 0, INDIETRO = 1, SINISTRA = 2, DESTRA = 3, SALTO = 4, SCATTO = 5,
			ACCOVACCIATO = 6, CLIC_SINISTRO = 7, TIENI_SINISTRO = 8, CLIC_DESTRO = 9, TIENI_DESTRO = 10,
			BUTTA = 11, APRI_INVENTARIO = 12;
	public static final int AZIONI_SI_NO = 13;
	public static final int SLOT_INIZIO = 13;
	public static final int N_SLOT = 9;
	public static final int SLOT_CLIC_INIZIO = 22;
	public static final int GIRA_ORIZ = 31;
	public static final int GIRA_VERT = 32;
	public static final int N_AZIONI = 33;
	public static final String[] NOMI_AZIONI;

	static {
		List<String> a = new ArrayList<>(List.of("avanti", "indietro", "sinistra", "destra", "salto", "scatto",
				"accovacciato", "clic_sinistro", "tieni_sinistro", "clic_destro", "tieni_destro", "butta",
				"apri_inventario"));
		for (int s = 0; s < N_SLOT; s++) a.add("slot" + s);
		for (int s = 0; s < N_SLOT; s++) a.add("slot_con_clic" + s);
		a.add("gira_orizzontale");
		a.add("gira_verticale");
		NOMI_AZIONI = a.toArray(new String[0]);
	}

	// ===================== OSSERVAZIONI =====================
	private static final String[] CAMPI_MOB = {"presente", "avanti", "destra", "su", "distanza", "errore_oriz",
			"errore_vert", "ostile", "vita", "visibile", "vel_avanti", "vel_destra", "da_quanto_visibile"};
	private static final String[] CAMPI_GIOCATORE = {"presente", "avanti", "destra", "su", "distanza",
			"errore_oriz", "errore_vert", "vel_avanti", "vel_destra", "vel_su", "vita", "colpito", "mi_guarda",
			"usa_oggetto", "scatta", "a_terra", "braccio", "visibile", "da_quanto_visibile"};
	public static final String[] NOMI;

	static {
		List<String> n = new ArrayList<>(List.of("vita", "fame", "a_terra", "in_acqua", "in_lava", "in_fiamme",
				"vel_avanti", "vel_destra", "vel_su", "ricarica_attacco", "colpito", "inclinazione",
				"scatta", "accovacciato", "mirino_su_entita", "mirino_su_giocatore"));
		for (int i = 0; i < MOB_VISTI; i++) for (String c : CAMPI_MOB) n.add("mob" + i + "_" + c);
		for (int i = 0; i < GIOCATORI_VISTI; i++) for (String c : CAMPI_GIOCATORE) n.add("giocatore" + i + "_" + c);
		for (String c : new String[] {"presente", "errore_oriz", "errore_vert", "distanza", "giocatore",
				"da_quanto_visibile"}) {
			n.add("bersaglio_" + c);
		}
		for (int d : DIREZIONI) {
			for (String c : new String[] {"piedi_bloccati", "testa_bloccata", "terreno", "precipizio", "lava"}) {
				n.add("dir" + d + "_" + c);
			}
		}
		for (String c : Oggetti.CATEGORIE) n.add("mano_" + c);
		for (String c : Oggetti.CATEGORIE) n.add("mano_sinistra_" + c);
		for (int s = 0; s < N_SLOT; s++) n.add("slot" + s + "_attuale");
		for (int s = 0; s < N_SLOT; s++) for (String c : Oggetti.CATEGORIE) n.add("slot" + s + "_" + c);
		for (String c : new String[] {"usando_oggetto", "tick_uso", "canna_lanciata", "canna_agganciato",
				"canna_agganciato_giocatore", "canna_distanza"}) {
			n.add(c);
		}
		for (String c : new String[] {"presente", "errore_oriz", "errore_vert", "distanza", "tempo_volo",
				"giocatore", "carica", "in_mano"}) {
			n.add("arco_" + c);
		}
		for (String c : new String[] {"presente", "errore_oriz", "errore_vert", "tempo_volo", "giocatore", "in_mano"}) {
			n.add("lancio_" + c);
		}
		for (String c : new String[] {"presente", "errore_oriz", "errore_vert", "distanza", "mirino_sul_blocco",
				"giocatore", "pala_in_mano"}) {
			n.add("spleef_" + c);
		}
		n.add("mirino_su_blocco");
		n.add("mirino_distanza");
		for (Direction d : Direction.values()) n.add("mirino_faccia_" + d.ordinal());
		n.add("mirino_avanti");
		n.add("mirino_destra");
		n.add("mirino_su");
		for (int su = GRIGLIA_SU_MIN; su <= GRIGLIA_SU_MAX; su++) {
			for (int av = GRIGLIA_AVANTI_MIN; av <= GRIGLIA_AVANTI_MAX; av++) {
				for (int la = -GRIGLIA_LATO; la <= GRIGLIA_LATO; la++) n.add("blocco_" + su + "_" + av + "_" + la);
			}
		}
		// Pericoli: l'avversario mira il blocco sotto di te? Si sta rompendo? Proiettili in arrivo?
		for (String c : new String[] {"minaccia_mira_mio_blocco", "minaccia_mira_vicino", "crepa_sotto_di_me",
				"crepa_vicino"}) {
			n.add(c);
		}
		for (String c : new String[] {"presente", "avanti", "destra", "su", "vel_avanti", "vel_destra", "vel_su",
				"tick_impatto", "distanza_minima", "freccia"}) {
			n.add("proiettile_" + c);
		}
		// Mappa del pavimento 9x9, girata verso dove guardi: 0 = terreno, altrimenti quanto cadresti
		// (0.1 = 1 blocco ... 1 = vuoto/oltre 10 blocchi), -1 = lava sotto
		for (int av = -PAVIMENTO; av <= PAVIMENTO; av++) {
			for (int la = -PAVIMENTO; la <= PAVIMENTO; la++) n.add("caduta_" + av + "_" + la);
		}
		// Spleef avanzato: dove sarà l'avversario, il suo pavimento, rottura, quanti giocatori, munizioni
		for (String c : new String[] {"previsto_errore_oriz", "previsto_errore_vert", "previsto_solido",
				"previsto_diverso"}) {
			n.add("spleef_" + c);
		}
		for (int av = -PAV_AVVERSARIO; av <= PAV_AVVERSARIO; av++) {
			for (int la = -PAV_AVVERSARIO; la <= PAV_AVVERSARIO; la++) n.add("pav_avversario_" + av + "_" + la);
		}
		for (String c : new String[] {"tick_per_rompere", "rottura_istantanea", "mia_rottura"}) n.add(c);
		for (String c : new String[] {"giocatori_entro_16", "giocatori_entro_32", "giocatori_avanti",
				"giocatori_destra", "giocatori_dietro", "giocatori_sinistra"}) {
			n.add(c);
		}
		n.add("mano_quantita");
		n.add("palle_di_neve_totali");
		for (String c : new String[] {"zuppe_hotbar", "zuppe_inventario", "ciotole_hotbar", "slot_vuoti_hotbar"}) n.add(c);
		n.add("tick_da_colpo_dato");
		n.add("tick_da_colpo_ricevuto");
		for (int t = 1; t <= Memoria.TICK_RICORDATI; t++) for (String a : NOMI_AZIONI) n.add("prima" + t + "_" + a);
		NOMI = n.toArray(new String[0]);
	}

	public static final int N_OSSERVAZIONI = NOMI.length;

	/** Calcola le osservazioni dal punto di vista del giocatore. */
	/**
	 * Scrive i campi di un avversario (giocatoreN_*) a partire da o[i]; restituisce l'indice dopo l'ultimo campo.
	 * Usato anche per far vedere un mob alla rete della mira come se fosse un giocatore (vedi comeAvversario).
	 */
	private static int scriviAvversario(float[] o, int i, LivingEntity g, LocalPlayer p, Memoria memoria) {
		double yawRad = Math.toRadians(p.getYRot());
		double avX = -Math.sin(yawRad), avZ = Math.cos(yawRad);
		double deX = -Math.cos(yawRad), deZ = -Math.sin(yawRad);
		Vec3 occhi = p.getEyePosition();

		Vec3 c = g.getBoundingBox().getCenter();
		double dx = c.x - occhi.x, dy = c.y - occhi.y, dz = c.z - occhi.z;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double[] err = Bersagli.errori(p, c);
		double mvx = g.getX() - g.xo, mvy = g.getY() - g.yo, mvz = g.getZ() - g.zo;
		// Quanto ti sta guardando: 1 = dritto verso di te, 0 = di lato o di spalle
		Vec3 suoSguardo = g.getViewVector(1.0f);
		Vec3 versoDiMe = occhi.subtract(g.getEyePosition()).normalize();
		o[i++] = 1;
		o[i++] = (float) ((dx * avX + dz * avZ) / RAGGIO_GIOCATORI);
		o[i++] = (float) ((dx * deX + dz * deZ) / RAGGIO_GIOCATORI);
		o[i++] = (float) (dy / 8.0);
		o[i++] = (float) (dist / RAGGIO_GIOCATORI);
		o[i++] = (float) (err[0] / 180.0);
		o[i++] = (float) (err[1] / 90.0);
		o[i++] = (float) ((mvx * avX + mvz * avZ) * 3.0);
		o[i++] = (float) ((mvx * deX + mvz * deZ) * 3.0);
		o[i++] = (float) (mvy * 2.0);
		o[i++] = g.getHealth() / Math.max(1f, g.getMaxHealth());
		o[i++] = g.hurtTime > 0 ? 1 : 0;
		o[i++] = (float) Math.max(0.0, suoSguardo.dot(versoDiMe));
		o[i++] = g.isUsingItem() ? 1 : 0;
		o[i++] = g.isSprinting() ? 1 : 0;
		o[i++] = g.onGround() ? 1 : 0;
		o[i++] = g.isSwinging() ? 1 : 0;
		boolean vede = p.hasLineOfSight(g);
		o[i++] = vede ? 1 : 0;
		o[i++] = vede ? memoria.visibile(g.getId()) : 0;
		return i;
	}

	/**
	 * Copia delle osservazioni in cui il bersaglio (un mob) prende il posto del giocatore più vicino. La rete della
	 * mira ha imparato solo contro giocatori: senza giocatori vicini per lei "non si combatte" e guarda in giro
	 * (contro i mob girava a caso e guardava per terra). Così vede un avversario come quelli delle tue partite.
	 */
	public static float[] comeAvversario(float[] oss, LivingEntity mob, LocalPlayer p, Memoria memoria) {
		float[] o = oss.clone();
		int g0 = Arrays.asList(NOMI).indexOf("giocatore0_presente");
		int g1 = Arrays.asList(NOMI).indexOf("giocatore1_presente");
		if (g0 < 0) return o;
		// il giocatore che c'era passa al secondo posto
		if (g1 > g0) System.arraycopy(oss, g0, o, g1, CAMPI_GIOCATORE.length);
		scriviAvversario(o, g0, mob, p, memoria);
		int bg = Arrays.asList(NOMI).indexOf("bersaglio_giocatore");
		if (bg >= 0 && o[Arrays.asList(NOMI).indexOf("bersaglio_presente")] > 0.5f) o[bg] = 1;
		int me = Arrays.asList(NOMI).indexOf("mirino_su_entita"), mg = Arrays.asList(NOMI).indexOf("mirino_su_giocatore");
		if (me >= 0 && mg >= 0 && o[me] > 0.5f) o[mg] = 1;
		return o;
	}

	public static float[] calcola(Minecraft mc, Memoria memoria) {
		LocalPlayer p = mc.player;
		ClientLevel level = mc.level;
		float[] o = new float[N_OSSERVAZIONI];
		int i = 0;

		float yaw = p.getYRot();
		double yawRad = Math.toRadians(yaw);
		double avX = -Math.sin(yawRad), avZ = Math.cos(yawRad);
		double deX = -Math.cos(yawRad), deZ = -Math.sin(yawRad);
		Vec3 occhi = p.getEyePosition();

		// --- Tu ---
		Vec3 vel = p.getDeltaMovement();
		o[i++] = p.getHealth() / Math.max(1f, p.getMaxHealth());
		o[i++] = p.getFoodData().getFoodLevel() / 20f;
		o[i++] = p.onGround() ? 1 : 0;
		o[i++] = p.isInWater() ? 1 : 0;
		o[i++] = p.isInLava() ? 1 : 0;
		o[i++] = p.isOnFire() ? 1 : 0;
		o[i++] = (float) ((vel.x * avX + vel.z * avZ) * 3.0);
		o[i++] = (float) ((vel.x * deX + vel.z * deZ) * 3.0);
		o[i++] = (float) (vel.y * 2.0);
		o[i++] = p.getAttackStrengthScale(0.0f);
		o[i++] = p.hurtTime > 0 ? 1 : 0;
		o[i++] = p.getXRot() / 90f;
		o[i++] = p.isSprinting() ? 1 : 0;
		o[i++] = p.isShiftKeyDown() ? 1 : 0;
		o[i++] = mc.hitResult instanceof EntityHitResult ? 1 : 0;
		o[i++] = mc.hitResult instanceof EntityHitResult eh && eh.getEntity() instanceof Player ? 1 : 0;

		// --- Mob vicini ---
		int inizio = i;
		for (Mob m : Bersagli.mobVicini(mc, RAGGIO_MOB, MOB_VISTI)) {
			Vec3 c = m.getBoundingBox().getCenter();
			double dx = c.x - occhi.x, dy = c.y - occhi.y, dz = c.z - occhi.z;
			double[] err = Bersagli.errori(p, c);
			double mvx = m.getX() - m.xo, mvz = m.getZ() - m.zo;
			o[i++] = 1;
			o[i++] = (float) ((dx * avX + dz * avZ) / RAGGIO_MOB);
			o[i++] = (float) ((dx * deX + dz * deZ) / RAGGIO_MOB);
			o[i++] = (float) (dy / 8.0);
			o[i++] = (float) (Math.sqrt(dx * dx + dy * dy + dz * dz) / RAGGIO_MOB);
			o[i++] = (float) (err[0] / 180.0);
			o[i++] = (float) (err[1] / 90.0);
			o[i++] = m.getType().getCategory() == MobCategory.MONSTER ? 1 : 0;
			o[i++] = m.getHealth() / Math.max(1f, m.getMaxHealth());
			boolean vede = p.hasLineOfSight(m);
			o[i++] = vede ? 1 : 0;
			o[i++] = (float) ((mvx * avX + mvz * avZ) * 3.0);
			o[i++] = (float) ((mvx * deX + mvz * deZ) * 3.0);
			o[i++] = vede ? memoria.visibile(m.getId()) : 0;
		}
		i = inizio + MOB_VISTI * CAMPI_MOB.length;

		// --- Altri giocatori vicini (avversari) ---
		inizio = i;
		for (Player g : Bersagli.giocatoriVicini(mc, RAGGIO_GIOCATORI, GIOCATORI_VISTI)) {
			i = scriviAvversario(o, i, g, p, memoria);
		}
		i = inizio + GIOCATORI_VISTI * CAMPI_GIOCATORE.length;

		// --- Bersaglio che stai mirando (il più vicino al mirino) ---
		Entity mirato = Bersagli.bersaglioMirato(mc, false);
		if (mirato != null) {
			double[] err = Bersagli.errori(p, mirato.getBoundingBox().getCenter());
			o[i++] = 1;
			o[i++] = (float) (err[0] / 180.0);
			o[i++] = (float) (err[1] / 90.0);
			o[i++] = (float) (Math.sqrt(mirato.getBoundingBox().distanceToSqr(occhi)) / Bersagli.RAGGIO_MIRA);
			o[i++] = mirato instanceof Player ? 1 : 0;
			o[i++] = memoria.visibile(mirato.getId());
		} else {
			i += 6;
		}

		// --- Terreno attorno (1 blocco in 8 direzioni) ---
		for (int d : DIREZIONI) {
			double r = Math.toRadians(yaw + d);
			double x = p.getX() - Math.sin(r);
			double z = p.getZ() + Math.cos(r);
			double y = p.getY() + 0.01;
			o[i++] = solido(level, BlockPos.containing(x, y, z)) ? 1 : 0;
			o[i++] = solido(level, BlockPos.containing(x, y + 1, z)) ? 1 : 0;
			boolean terreno = solido(level, BlockPos.containing(x, y - 1, z));
			o[i++] = terreno ? 1 : 0;
			o[i++] = (!terreno && !solido(level, BlockPos.containing(x, y - 2, z))
					&& !solido(level, BlockPos.containing(x, y - 3, z))) ? 1 : 0;
			o[i++] = (lava(level, BlockPos.containing(x, y, z)) || lava(level, BlockPos.containing(x, y - 1, z))) ? 1 : 0;
		}

		// --- Mani e hotbar: che tipo di oggetto c'è dove ---
		Inventory inv = p.getInventory();
		int nCat = Oggetti.CATEGORIE.length;
		o[i + Oggetti.categoria(p.getMainHandItem())] = 1;
		i += nCat;
		o[i + Oggetti.categoria(p.getOffhandItem())] = 1;
		i += nCat;
		int scelto = inv.getSelectedSlot();
		for (int s = 0; s < N_SLOT; s++) o[i++] = s == scelto ? 1 : 0;
		for (int s = 0; s < N_SLOT; s++) {
			o[i + Oggetti.categoria(inv.getItem(s))] = 1;
			i += nCat;
		}

		// --- Stato degli oggetti: uso in corso (arco teso, mangiare, scudo), canna lanciata ---
		o[i++] = p.isUsingItem() ? 1 : 0;
		o[i++] = p.isUsingItem() ? Math.min(p.getTicksUsingItem(), 40) / 40f : 0;
		FishingHook amo = p.fishing;
		if (amo != null && amo.isAlive()) {
			Entity agganciato = amo.getHookedIn();
			o[i++] = 1;
			o[i++] = agganciato != null ? 1 : 0;
			o[i++] = agganciato instanceof Player ? 1 : 0;
			o[i++] = (float) Math.min(1.0, amo.distanceTo(p) / 32.0);
		} else {
			i += 4;
		}

		// --- Arco: dove dovresti mirare per colpire (gravità, potenza di carica, anticipo) ---
		boolean arcoInMano = p.getMainHandItem().getItem() instanceof BowItem;
		boolean tende = arcoInMano && p.isUsingItem() && p.getUseItem().getItem() instanceof BowItem;
		Entity bersaglioArco = arcoInMano ? Bersagli.bersaglioArco(mc, false) : null;
		Balistica.Mira mira = bersaglioArco == null ? null
				: Balistica.calcola(occhi, bersaglioArco, tende ? Balistica.velocitaArco(p.getTicksUsingItem()) : 3.0);
		if (mira != null) {
			o[i++] = 1;
			o[i++] = Mth.wrapDegrees(mira.yaw() - yaw) / 180f;
			o[i++] = (mira.pitch() - p.getXRot()) / 90f;
			o[i++] = (float) (Math.sqrt(bersaglioArco.distanceToSqr(p)) / Bersagli.RAGGIO_ARCO);
			o[i++] = (float) Math.min(1.0, mira.tickVolo() / 40.0);
			o[i++] = bersaglioArco instanceof Player ? 1 : 0;
		} else {
			i += 6;
		}
		o[i++] = tende ? BowItem.getPowerForTime(p.getTicksUsingItem()) : 0;
		o[i++] = arcoInMano ? 1 : 0;

		// --- Palle di neve / uova: dove mirare per colpire (gravità più bassa, velocità 1.5) ---
		boolean lancioInMano = Oggetti.categoria(p.getMainHandItem()) == Oggetti.LANCIO;
		Entity bersaglioLancio = lancioInMano ? Bersagli.bersaglioArco(mc, false) : null;
		Balistica.Mira miraLancio = bersaglioLancio == null ? null
				: Balistica.calcola(occhi, bersaglioLancio, Balistica.VELOCITA_LANCIO, Balistica.GRAVITA_LANCIO);
		if (miraLancio != null) {
			o[i++] = 1;
			o[i++] = Mth.wrapDegrees(miraLancio.yaw() - yaw) / 180f;
			o[i++] = (miraLancio.pitch() - p.getXRot()) / 90f;
			o[i++] = (float) Math.min(1.0, miraLancio.tickVolo() / 40.0);
			o[i++] = bersaglioLancio instanceof Player ? 1 : 0;
		} else {
			i += 5;
		}
		o[i++] = lancioInMano ? 1 : 0;

		// --- Spleef: il blocco sotto i piedi dell'avversario ---
		Spleef.Obiettivo sp = Spleef.trova(mc, false);
		if (sp != null) {
			double[] err = Bersagli.errori(p, sp.punto());
			o[i++] = 1;
			o[i++] = (float) (err[0] / 180.0);
			o[i++] = (float) (err[1] / 90.0);
			o[i++] = (float) (Math.sqrt(sp.avversario().distanceToSqr(p)) / Spleef.RAGGIO);
			o[i++] = mc.hitResult instanceof BlockHitResult b2 && b2.getType() == HitResult.Type.BLOCK
					&& b2.getBlockPos().equals(sp.blocco()) ? 1 : 0;
			o[i++] = sp.avversario() instanceof Player ? 1 : 0;
		} else {
			i += 6;
		}
		o[i++] = Oggetti.categoria(p.getMainHandItem()) == Oggetti.PALA ? 1 : 0;

		// --- Mirino su un blocco ---
		BlockPos piedi = p.blockPosition();
		if (mc.hitResult instanceof BlockHitResult bh && bh.getType() == HitResult.Type.BLOCK) {
			BlockPos bp = bh.getBlockPos();
			o[i++] = 1;
			o[i++] = (float) (bh.getLocation().distanceTo(occhi) / 5.0);
			for (Direction d : Direction.values()) o[i++] = d == bh.getDirection() ? 1 : 0;
			double rx = bp.getX() + 0.5 - p.getX(), rz = bp.getZ() + 0.5 - p.getZ();
			o[i++] = (float) ((rx * avX + rz * avZ) / 5.0);
			o[i++] = (float) ((rx * deX + rz * deZ) / 5.0);
			o[i++] = (bp.getY() - piedi.getY()) / 5f;
		} else {
			i += 2 + Direction.values().length + 3;
		}

		// --- Griglia di blocchi attorno, girata verso dove guardi (a scatti di 90°) ---
		int quarto = Math.floorMod(Math.round(yaw / 90f), 4);
		double qr = Math.toRadians(quarto * 90);
		int fX = (int) Math.round(-Math.sin(qr)), fZ = (int) Math.round(Math.cos(qr));
		int rX = (int) Math.round(-Math.cos(qr)), rZ = (int) Math.round(-Math.sin(qr));
		BlockPos.MutableBlockPos cursore = new BlockPos.MutableBlockPos();
		for (int su = GRIGLIA_SU_MIN; su <= GRIGLIA_SU_MAX; su++) {
			for (int av = GRIGLIA_AVANTI_MIN; av <= GRIGLIA_AVANTI_MAX; av++) {
				for (int la = -GRIGLIA_LATO; la <= GRIGLIA_LATO; la++) {
					cursore.set(piedi.getX() + av * fX + la * rX, piedi.getY() + su, piedi.getZ() + av * fZ + la * rZ);
					o[i++] = solido(level, cursore) ? 1 : 0;
				}
			}
		}

		// --- Pericoli sotto i piedi ---
		BlockPos mioBlocco = BlockPos.containing(p.getX(), p.getY() - 0.2, p.getZ());
		boolean miraMio = false, miraVicino = false;
		for (Player g : Bersagli.giocatoriVicini(mc, 10.0, 4)) {
			Vec3 suoiOcchi = g.getEyePosition();
			BlockHitResult visto = level.clip(new ClipContext(suoiOcchi, suoiOcchi.add(g.getViewVector(1.0f).scale(6.0)),
					ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, g));
			if (visto.getType() != HitResult.Type.BLOCK) continue;
			BlockPos bp = visto.getBlockPos();
			if (bp.equals(mioBlocco)) miraMio = true;
			else if (bp.getY() == mioBlocco.getY() && Math.abs(bp.getX() - mioBlocco.getX()) <= 1
					&& Math.abs(bp.getZ() - mioBlocco.getZ()) <= 1) miraVicino = true;
		}
		o[i++] = miraMio ? 1 : 0;
		o[i++] = miraVicino ? 1 : 0;
		var crepe = level.destructionProgress();
		float crepaMia = 0, crepaVicina = 0;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				SortedSet<BlockDestructionProgress> set = crepe.get(mioBlocco.offset(dx, 0, dz).asLong());
				if (set == null || set.isEmpty()) continue;
				float v = (set.last().getProgress() + 1) / 10f;
				if (dx == 0 && dz == 0) crepaMia = v;
				else crepaVicina = Math.max(crepaVicina, v);
			}
		}
		o[i++] = crepaMia;
		o[i++] = crepaVicina;

		// --- Proiettile in arrivo (il primo che ti colpirebbe) ---
		Vec3 centroMio = p.getBoundingBox().getCenter();
		Projectile inArrivo = null;
		double tMin = 40, dMin = 0;
		Vec3 rel = null, velP = null;
		for (Projectile pr : level.getEntitiesOfClass(Projectile.class, p.getBoundingBox().inflate(24.0),
				x -> x.isAlive() && x.getOwner() != p)) {
			Vec3 r = pr.position().subtract(centroMio);
			Vec3 v = pr.getDeltaMovement();
			double v2 = v.lengthSqr();
			if (v2 < 0.0025) continue; // ferma (es. freccia piantata)
			double t = -r.dot(v) / v2;
			if (t <= 0 || t >= tMin) continue;
			double d = r.add(v.scale(t)).length();
			if (d > 2.0) continue; // ti passa lontano
			tMin = t;
			dMin = d;
			inArrivo = pr;
			rel = r;
			velP = v;
		}
		if (inArrivo != null) {
			o[i++] = 1;
			o[i++] = (float) ((rel.x * avX + rel.z * avZ) / 16.0);
			o[i++] = (float) ((rel.x * deX + rel.z * deZ) / 16.0);
			o[i++] = (float) (rel.y / 8.0);
			o[i++] = (float) (velP.x * avX + velP.z * avZ);
			o[i++] = (float) (velP.x * deX + velP.z * deZ);
			o[i++] = (float) velP.y;
			o[i++] = (float) (tMin / 40.0);
			o[i++] = (float) (dMin / 2.0);
			o[i++] = inArrivo instanceof AbstractArrow ? 1 : 0;
		} else {
			i += 10;
		}

		// --- Mappa del pavimento 9x9: terreno o quanto si cade ---
		for (int av = -PAVIMENTO; av <= PAVIMENTO; av++) {
			for (int la = -PAVIMENTO; la <= PAVIMENTO; la++) {
				o[i++] = caduta(level, piedi.getX() + av * fX + la * rX, piedi.getY() - 1, piedi.getZ() + av * fZ + la * rZ);
			}
		}

		// --- Spleef: dove sarà l'avversario fra qualche tick ---
		if (sp != null) {
			Entity avv = sp.avversario();
			double px = avv.getX() + (avv.getX() - avv.xo) * TICK_PREVISIONE;
			double pz = avv.getZ() + (avv.getZ() - avv.zo) * TICK_PREVISIONE;
			BlockPos previsto = BlockPos.containing(px, avv.getY() - 0.2, pz);
			Vec3 c = new Vec3(previsto.getX() + 0.5, previsto.getY() + 1.0, previsto.getZ() + 0.5);
			Vec3 versoDiMe = new Vec3(occhi.x - c.x, 0, occhi.z - c.z);
			Vec3 punto = versoDiMe.lengthSqr() > 1e-6 ? c.add(versoDiMe.normalize().scale(0.4)) : c;
			double[] err = Bersagli.errori(p, punto);
			o[i++] = (float) (err[0] / 180.0);
			o[i++] = (float) (err[1] / 90.0);
			o[i++] = solido(level, previsto) ? 1 : 0;
			o[i++] = previsto.equals(sp.blocco()) ? 0 : 1;
			// Pavimento attorno all'avversario (da che parti può scappare), orientato come la tua mappa
			BlockPos suoi = sp.blocco();
			for (int av = -PAV_AVVERSARIO; av <= PAV_AVVERSARIO; av++) {
				for (int la = -PAV_AVVERSARIO; la <= PAV_AVVERSARIO; la++) {
					cursore.set(suoi.getX() + av * fX + la * rX, suoi.getY(), suoi.getZ() + av * fZ + la * rZ);
					o[i++] = solido(level, cursore) ? 1 : 0;
				}
			}
		} else {
			i += 4 + (2 * PAV_AVVERSARIO + 1) * (2 * PAV_AVVERSARIO + 1);
		}

		// --- Quanto ci vuole a rompere il blocco mirato, e a che punto è la tua rottura ---
		if (mc.hitResult instanceof BlockHitResult b3 && b3.getType() == HitResult.Type.BLOCK) {
			float perTick = level.getBlockState(b3.getBlockPos()).getDestroyProgress(p, level, b3.getBlockPos());
			o[i++] = perTick <= 0 ? 1 : (float) Math.min(40.0, Math.ceil(1.0 / perTick)) / 40f;
			o[i++] = perTick >= 1 ? 1 : 0;
		} else {
			i += 2;
		}
		int stadio = mc.gameMode.isDestroying() ? mc.gameMode.getDestroyStage() : -1;
		o[i++] = stadio < 0 ? 0 : (stadio + 1) / 10f;

		// --- Quanti giocatori ci sono e da che parte ---
		int entro16 = 0, entro32 = 0;
		int[] settori = new int[4]; // avanti, destra, dietro, sinistra
		for (Player g : Bersagli.giocatoriVicini(mc, 32.0, 64)) {
			double dx = g.getX() - p.getX(), dz = g.getZ() - p.getZ();
			double d = Math.sqrt(dx * dx + dz * dz);
			if (d <= 32) entro32++;
			if (d <= 16) entro16++;
			if (d <= 24) {
				double ang = Math.toDegrees(Math.atan2(dx * deX + dz * deZ, dx * avX + dz * avZ)); // 0 = avanti, 90 = destra
				settori[Math.floorMod(Math.round((float) ang / 90f), 4)]++;
			}
		}
		o[i++] = Math.min(entro16, 8) / 8f;
		o[i++] = Math.min(entro32, 8) / 8f;
		for (int k = 0; k < 4; k++) o[i++] = Math.min(settori[k], 4) / 4f;

		// --- Munizioni ---
		var inMano = p.getMainHandItem();
		o[i++] = inMano.isEmpty() ? 0 : inMano.getCount() / (float) Math.max(1, inMano.getMaxStackSize());
		int palle = 0;
		for (int k = 0; k < inv.getContainerSize(); k++) {
			if (inv.getItem(k).getItem() instanceof SnowballItem) palle += inv.getItem(k).getCount();
		}
		o[i++] = Math.min(palle, 64) / 64f;

		// --- Soup PvP: zuppe e ciotole ---
		int zuppeHotbar = 0, zuppeInv = 0, ciotole = 0, vuoti = 0;
		for (int k = 0; k < 36; k++) {
			var st = inv.getItem(k);
			boolean zuppa = Oggetti.eZuppa(st);
			if (k < 9) {
				if (zuppa) zuppeHotbar++;
				if (Oggetti.categoria(st) == Oggetti.CIOTOLA) ciotole++;
				if (st.isEmpty()) vuoti++;
			} else if (zuppa) {
				zuppeInv++;
			}
		}
		o[i++] = zuppeHotbar / 9f;
		o[i++] = Math.min(zuppeInv, 27) / 27f;
		o[i++] = ciotole / 9f;
		o[i++] = vuoti / 9f;

		// --- Memoria ---
		o[i++] = memoria.tickDaColpoDato();
		o[i++] = memoria.tickDaColpoRicevuto();
		for (int t = 0; t < Memoria.TICK_RICORDATI; t++) {
			float[] a = memoria.azione(t);
			for (int k = 0; k < N_AZIONI; k++) o[i++] = a[k];
		}

		if (i != N_OSSERVAZIONI) throw new IllegalStateException("Osservazioni: " + i + " invece di " + N_OSSERVAZIONI);
		return o;
	}

	/** Legge cosa sta facendo il giocatore adesso (per la registrazione). */
	public static float[] azioneDelGiocatore(Minecraft mc, float deltaYaw, float deltaPitch,
			int clicSinistri, int clicDestri, int butta, boolean apreInventario) {
		var opt = mc.options;
		float[] a = new float[N_AZIONI];
		a[AVANTI] = opt.keyUp.isDown() ? 1 : 0;
		a[INDIETRO] = opt.keyDown.isDown() ? 1 : 0;
		a[SINISTRA] = opt.keyLeft.isDown() ? 1 : 0;
		a[DESTRA] = opt.keyRight.isDown() ? 1 : 0;
		a[SALTO] = opt.keyJump.isDown() ? 1 : 0;
		a[SCATTO] = (opt.keySprint.isDown() || mc.player.isSprinting()) ? 1 : 0;
		a[ACCOVACCIATO] = opt.keyShift.isDown() ? 1 : 0;
		a[CLIC_SINISTRO] = clicSinistri > 0 ? 1 : 0;
		a[TIENI_SINISTRO] = opt.keyAttack.isDown() ? 1 : 0;
		a[CLIC_DESTRO] = clicDestri > 0 ? 1 : 0;
		a[TIENI_DESTRO] = opt.keyUse.isDown() ? 1 : 0;
		a[BUTTA] = butta > 0 ? 1 : 0;
		a[APRI_INVENTARIO] = apreInventario ? 1 : 0;
		int slot = mc.player.getInventory().getSelectedSlot();
		a[SLOT_INIZIO + slot] = 1;
		if (clicSinistri > 0) a[SLOT_CLIC_INIZIO + slot] = 1;
		a[GIRA_ORIZ] = Mth.clamp(deltaYaw / ROTAZIONE_MAX, -1f, 1f);
		a[GIRA_VERT] = Mth.clamp(deltaPitch / ROTAZIONE_MAX, -1f, 1f);
		return a;
	}

	/** 0 se c'è terreno; altrimenti quanto si cade (0.1 per blocco, 1 = oltre 10 / vuoto); -1 se sotto c'è lava. */
	private static float caduta(ClientLevel level, int x, int y, int z) {
		BlockPos.MutableBlockPos c = new BlockPos.MutableBlockPos(x, y, z);
		if (solido(level, c)) return 0;
		for (int d = 1; d <= 10; d++) {
			c.setY(y - d + 1);
			if (lava(level, c)) return -1;
			if (!level.getBlockState(c).getFluidState().isEmpty()) return d / 10f; // acqua: atterraggio sicuro
			c.setY(y - d);
			if (solido(level, c)) return d / 10f;
		}
		return 1;
	}

	private static boolean solido(ClientLevel level, BlockPos pos) {
		return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
	}

	private static boolean lava(ClientLevel level, BlockPos pos) {
		return level.getBlockState(pos).getFluidState().is(FluidTags.LAVA);
	}
}
