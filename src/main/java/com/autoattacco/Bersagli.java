package com.autoattacco;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Chi si può colpire e chi no.
 *
 * I giocatori sono bersagli SOLO in singleplayer, in LAN o su un server con indirizzo locale
 * (localhost, 127.x, 192.168.x, 10.x, 172.16-31.x): niente PvP del bot contro persone vere
 * su server pubblici. Sugli altri server il bot attacca solo i mob.
 */
public final class Bersagli {
	private Bersagli() {
	}

	/** Raggio entro cui scegliere il bersaglio che stai mirando. */
	public static final double RAGGIO_MIRA = 6.0;

	/** true se siamo in un mondo dove il PvP del bot è permesso (solo locale). */
	public static boolean pvpConsentito(Minecraft mc) {
		if (mc.hasSingleplayerServer()) return true; // singleplayer o LAN aperta da te
		ServerData server = mc.getCurrentServer();
		return server != null && indirizzoLocale(server.ip);
	}

	static boolean indirizzoLocale(String indirizzo) {
		if (indirizzo == null) return false;
		String host = indirizzo.trim().toLowerCase();
		if (host.startsWith("[")) { // [::1]:25565
			int fine = host.indexOf(']');
			host = fine > 0 ? host.substring(1, fine) : host;
		} else if (host.indexOf(':') == host.lastIndexOf(':') && host.contains(":")) {
			host = host.substring(0, host.indexOf(':')); // togli la porta
		}
		if (host.equals("localhost") || host.equals("::1")) return true;
		String[] p = host.split("\\.");
		if (p.length != 4) return false;
		int[] n = new int[4];
		try {
			for (int i = 0; i < 4; i++) {
				n[i] = Integer.parseInt(p[i]);
				if (n[i] < 0 || n[i] > 255) return false;
			}
		} catch (NumberFormatException e) {
			return false; // è un nome di dominio: non locale
		}
		return n[0] == 127 || n[0] == 10 || (n[0] == 192 && n[1] == 168) || (n[0] == 172 && n[1] >= 16 && n[1] <= 31);
	}

	/** Un mob che si può attaccare (niente animali tuoi, villager, mob con nome). */
	public static boolean mobValido(Mob mob) {
		return AutoAttaccoClient.isBersaglioValido(mob);
	}

	/** Un giocatore che il bot può attaccare: solo su server locali, mai te stesso e mai i compagni di squadra. */
	public static boolean giocatoreValido(Minecraft mc, Player altro) {
		return pvpConsentito(mc) && altro != mc.player && altro.isAlive() && !altro.isSpectator()
				&& !altro.isCreative() && !mc.player.isAlliedTo(altro);
	}

	/** Qualsiasi entità che il bot può colpire. */
	public static boolean valido(Minecraft mc, Entity e) {
		if (e instanceof Mob m) return mobValido(m);
		if (e instanceof Player pl) return giocatoreValido(mc, pl);
		return false;
	}

	/** Tutti i mob vicini, ordinati per distanza ed esclusi i tuoi animali. */
	public static List<Mob> mobVicini(Minecraft mc, double raggio) {
		LocalPlayer p = mc.player;
		List<Mob> mob = mc.level.getEntitiesOfClass(Mob.class, p.getBoundingBox().inflate(raggio),
				m -> m.isAlive() && !(m instanceof OwnableEntity own && own.getOwnerReference() != null));
		mob.sort(Comparator.comparingDouble(m -> m.distanceToSqr(p)));
		return mob;
	}

	/** I mob più vicini (al massimo n), esclusi i tuoi animali. */
	public static List<Mob> mobVicini(Minecraft mc, double raggio, int n) {
		List<Mob> mob = mobVicini(mc, raggio);
		return mob.size() > n ? mob.subList(0, n) : mob;
	}

	/** Tutti gli altri giocatori vicini, ordinati per distanza e registrati anche sui server pubblici. */
	public static List<Player> giocatoriVicini(Minecraft mc, double raggio) {
		LocalPlayer p = mc.player;
		List<Player> g = mc.level.getEntitiesOfClass(Player.class, p.getBoundingBox().inflate(raggio),
				o -> o != p && o.isAlive() && !o.isSpectator());
		g.sort(Comparator.comparingDouble(o -> o.distanceToSqr(p)));
		return g;
	}

	/** Gli altri giocatori più vicini (al massimo n). Registrati sempre, anche sui server pubblici. */
	public static List<Player> giocatoriVicini(Minecraft mc, double raggio, int n) {
		List<Player> g = giocatoriVicini(mc, raggio);
		return g.size() > n ? g.subList(0, n) : g;
	}

	/** Primo candidato già ordinato che supera i controlli di bersaglio. */
	static <T> T primoValido(Iterable<T> candidati, Predicate<? super T> valido) {
		for (T candidato : candidati) {
			if (valido.test(candidato)) return candidato;
		}
		return null;
	}

	/**
	 * Il bersaglio colpito dal raycast, oppure quello con la hitbox più vicina al centro del mirino
	 * entro {@link #RAGGIO_MIRA} (non necessariamente il più vicino a te o l'ultimo colpito).
	 *
	 * @param soloValidi true per il bot (solo bersagli permessi), false per la registrazione
	 */
	public static Entity bersaglioMirato(Minecraft mc, boolean soloValidi) {
		return piuVicinoAlMirino(mc, soloValidi, RAGGIO_MIRA);
	}

	/** Raggio per i bersagli dell'arco. */
	public static final double RAGGIO_ARCO = 64.0;

	/** Il bersaglio per l'arco: come sopra, ma fino a {@link #RAGGIO_ARCO} blocchi. */
	public static Entity bersaglioArco(Minecraft mc, boolean soloValidi) {
		return piuVicinoAlMirino(mc, soloValidi, RAGGIO_ARCO);
	}

	private static Entity piuVicinoAlMirino(Minecraft mc, boolean soloValidi, double raggio) {
		LocalPlayer p = mc.player;
		Vec3 occhi = p.getEyePosition();
		if (mc.hitResult instanceof EntityHitResult hit) {
			Entity colpitoDalMirino = hit.getEntity();
			if (risultatoMiratoValido(candidatoValido(mc, colpitoDalMirino, soloValidi),
					colpitoDalMirino.getBoundingBox().distanceToSqr(occhi), raggio)) {
				return colpitoDalMirino;
			}
		}
		Entity migliore = null;
		double erroreMinimo = Double.MAX_VALUE;
		Vec3 sguardo = p.getViewVector(1f);
		List<Entity> candidati = mc.level.getEntities(p, p.getBoundingBox().inflate(raggio),
			e -> candidatoValido(mc, e, soloValidi));
		for (Entity e : candidati) {
			if (e.getBoundingBox().distanceToSqr(occhi) > raggio * raggio) continue;
			if (!p.hasLineOfSight(e)) continue;
			double tot = erroreHitbox(occhi, sguardo, e.getBoundingBox(), p.getYRot(), p.getXRot(), raggio);
			if (tot < erroreMinimo) {
				erroreMinimo = tot;
				migliore = e;
			}
		}
		return migliore;
	}

	private static boolean candidatoValido(Minecraft mc, Entity e, boolean soloValidi) {
		if (!(e instanceof Mob || e instanceof Player) || !e.isAlive() || e.isSpectator()) return false;
		if (soloValidi) return valido(mc, e);
		return !(e instanceof OwnableEntity own && own.getOwnerReference() != null);
	}

	static boolean risultatoMiratoValido(boolean candidatoValido, double distanzaSqr, double raggio) {
		return candidatoValido && Double.isFinite(distanzaSqr) && distanzaSqr >= 0
				&& Double.isFinite(raggio) && raggio >= 0 && distanzaSqr <= raggio * raggio;
	}

	static double erroreHitbox(Vec3 occhi, Vec3 sguardo, AABB hitbox, float yaw, float pitch, double raggio) {
		if (hitbox.contains(occhi)) return 0;
		Vec3 fine = occhi.add(sguardo.scale(raggio));
		if (hitbox.clip(occhi, fine).isPresent()) return 0;

		Vec3 centro = hitbox.getCenter();
		double profonditaCentro = centro.subtract(occhi).dot(sguardo);
		double semilarghezza = hitbox.getXsize() * 0.5;
		double semialtezza = hitbox.getYsize() * 0.5;
		double semiprofondita = hitbox.getZsize() * 0.5;
		double profonditaMassima = profonditaCentro
				+ Math.abs(sguardo.x) * semilarghezza
				+ Math.abs(sguardo.y) * semialtezza
				+ Math.abs(sguardo.z) * semiprofondita;
		if (!Double.isFinite(profonditaMassima) || profonditaMassima <= 0) return Double.POSITIVE_INFINITY;

		// Se il centro è davanti, la sua proiezione dà già il punto più vicino al mirino. A contatto
		// il centro può essere dietro anche se il bordo frontale è visibile: in quel caso valuta la
		// proiezione del punto più avanzato e i vertici, invece di perdere il mob per il solo centro.
		double erroreMinimo = Double.POSITIVE_INFINITY;
		erroreMinimo = Math.min(erroreMinimo, erroreVersoPunto(occhi, sguardo, puntoProiettato(
				occhi, sguardo, Mth.clamp(profonditaCentro, 0, raggio), hitbox), yaw, pitch, raggio));
		if (profonditaCentro > 0 && Double.isFinite(erroreMinimo)) return erroreMinimo;
		erroreMinimo = Math.min(erroreMinimo, erroreVersoPunto(occhi, sguardo, puntoProiettato(
				occhi, sguardo, Math.min(profonditaMassima, raggio), hitbox), yaw, pitch, raggio));
		for (int vertice = 0; vertice < 8; vertice++) {
			double x = (vertice & 1) == 0 ? hitbox.minX : hitbox.maxX;
			double y = (vertice & 2) == 0 ? hitbox.minY : hitbox.maxY;
			double z = (vertice & 4) == 0 ? hitbox.minZ : hitbox.maxZ;
			erroreMinimo = Math.min(erroreMinimo,
				erroreVersoPunto(occhi, sguardo, new Vec3(x, y, z), yaw, pitch, raggio));
		}
		return erroreMinimo;
	}

	private static Vec3 puntoProiettato(Vec3 occhi, Vec3 sguardo, double profondita, AABB hitbox) {
		Vec3 proiezione = occhi.add(sguardo.scale(profondita));
		return new Vec3(Mth.clamp(proiezione.x, hitbox.minX, hitbox.maxX),
				Mth.clamp(proiezione.y, hitbox.minY, hitbox.maxY),
				Mth.clamp(proiezione.z, hitbox.minZ, hitbox.maxZ));
	}

	private static double erroreVersoPunto(Vec3 occhi, Vec3 sguardo, Vec3 punto, float yaw, float pitch, double raggio) {
		Vec3 distanza = punto.subtract(occhi);
		double distanzaSqr = distanza.lengthSqr();
		if (distanza.dot(sguardo) <= 0 || distanzaSqr > raggio * raggio) return Double.POSITIVE_INFINITY;
		double[] angoli = direzione(occhi, punto);
		double erroreYaw = Mth.wrapDegrees((float) angoli[0] - yaw);
		double errorePitch = angoli[1] - pitch;
		return erroreYaw * erroreYaw + errorePitch * errorePitch;
	}

	/** Errore di mira in gradi {orizzontale, verticale} verso un punto. */
	/** Direzione assoluta {yaw, pitch} in gradi da un punto di vista a un punto. */
	public static double[] direzione(Vec3 occhi, Vec3 punto) {
		double dx = punto.x - occhi.x, dy = punto.y - occhi.y, dz = punto.z - occhi.z;
		double oriz = Math.sqrt(dx * dx + dz * dz);
		return new double[] {Mth.atan2(dz, dx) * (180.0 / Math.PI) - 90.0, -(Mth.atan2(dy, oriz) * (180.0 / Math.PI))};
	}

	public static double[] errori(LocalPlayer p, Vec3 punto) {
		Vec3 occhi = p.getEyePosition();
		double dx = punto.x - occhi.x, dy = punto.y - occhi.y, dz = punto.z - occhi.z;
		double oriz = Math.sqrt(dx * dx + dz * dz);
		float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
		float pitch = (float) (-(Mth.atan2(dy, oriz) * (180.0 / Math.PI)));
		return new double[] {Mth.wrapDegrees(yaw - p.getYRot()), pitch - p.getXRot()};
	}
}
