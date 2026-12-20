package com.autoattacco;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Una sola coppia per file, campionata a fine tick sul client. */
final class RegistroDuello {
	private static RegistroDuello corrente;
	private final LocalPlayer io;
	private final LivingEntity rivale;
	private final Vec3 origine;
	private final BufferedWriter file;
	private final String nome;
	private final long inizio = System.nanoTime();
	private int tick;
	private static final String[] CAMPI = {"x","y","z","yaw","pitch","terra","sprint","accovacciato",
			"uso_item","swing","hurt_time","vita","mira_hitbox","distanza_hitbox"};

	private RegistroDuello(LocalPlayer io, LivingEntity rivale) throws IOException {
		this.io = io;
		this.rivale = rivale;
		origine = io.position();
		Path dir = Files.createDirectories(Registratore.cartellaBase().resolve("duelli"));
		Path path = Files.createTempFile(dir, "duello-" + System.currentTimeMillis() + "-", ".csv");
		nome = path.getFileName().toString();
		file = Files.newBufferedWriter(path);
	}

	private void intestazione() throws IOException {
		file.write("tick,ms,controllo,modo18,distanza,w,a,s,d,salto,sprint_tasto,shift");
		for (String prefisso : new String[]{"io_", "rivale_"}) {
			for (String campo : CAMPI) file.write("," + prefisso + campo);
		}
		file.newLine();
	}

	private static LivingEntity scegli(Minecraft mc) {
		Player p = mc.player;
		Vec3 da = p.getEyePosition();
		Vec3 fino = da.add(p.getViewVector(1f).scale(32));
		LivingEntity puntato = null;
		Player unico = null;
		int giocatori = 0;
		double minimo = Double.POSITIVE_INFINITY;
		for (LivingEntity g : mc.level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(32),
				g -> g != p && g.isAlive() && !g.isSpectator() && g.isPickable() && !g.isInvisibleTo(p)
						&& p.distanceToSqr(g) <= 1024 && p.hasLineOfSight(g))) {
			if (g instanceof Player altro) {
				giocatori++;
				unico = altro;
			}
			var intersezione = g.getBoundingBox().clip(da, fino);
			if (intersezione.isPresent() && da.distanceToSqr(intersezione.get()) < minimo) {
				minimo = da.distanceToSqr(intersezione.get());
				puntato = g;
			}
		}
		return puntato != null ? puntato : giocatori == 1 ? unico : null;
	}

	static void alterna(Minecraft mc) {
		if (corrente != null) {
			ferma();
			return;
		}
		if (!mc.player.isAlive() || mc.player.isSpectator()) return;
		LivingEntity g = scegli(mc);
		if (g == null) {
			mc.player.sendOverlayMessage(Component.literal("§ePunta il rivale entro 32 blocchi e riprova"));
			return;
		}
		try {
			corrente = new RegistroDuello(mc.player, g);
			corrente.intestazione();
		} catch (IOException e) {
			errore(mc.player, e);
		}
	}

	static void tick(Minecraft mc) {
		RegistroDuello r = corrente;
		if (r == null) return;
		if (mc.player != r.io || mc.level != r.rivale.level() || r.rivale.isRemoved()
				|| r.io.isSpectator() || r.rivale.isSpectator()) {
			ferma();
			return;
		}
		if (mc.isPaused()) return;
		try {
			r.scrivi(mc);
			if (!r.io.isAlive() || !r.rivale.isAlive()) ferma();
		} catch (IOException e) {
			errore(r.io, e);
		}
	}

	private void scrivi(Minecraft mc) throws IOException {
		var o = mc.options;
		String controllo = BotNeurale.attivo() && !BotNeurale.presoIo() ? "bot" : "manuale";
		StringBuilder s = new StringBuilder(320);
		s.append(tick).append(',').append((System.nanoTime() - inizio) / 1_000_000)
				.append(',').append(controllo).append(',').append(Impostazioni.combattimento18() ? 1 : 0)
				.append(',').append(io.distanceTo(rivale));
		for (var tasto : new net.minecraft.client.KeyMapping[]{o.keyUp, o.keyLeft, o.keyDown, o.keyRight,
				o.keyJump, o.keySprint, o.keyShift}) s.append(tasto.isDown() ? ",1" : ",0");
		stato(s, io, rivale);
		stato(s, rivale, io);
		file.write(s.toString());
		file.newLine();
		if (tick++ % 20 == 0) {
			file.flush();
			io.sendOverlayMessage(Component.literal("§c● REC §f" + rivale.getName().getString() + " · " + tick / 20 + " s"));
		}
	}

	private void stato(StringBuilder s, LivingEntity g, LivingEntity altro) {
		Vec3 pos = g.position().subtract(origine);
		Vec3 occhi = g.getEyePosition();
		var box = altro.getBoundingBox();
		boolean mira = box.contains(occhi) || box.clip(occhi, occhi.add(g.getViewVector(1f).scale(64))).isPresent();
		s.append(',').append(pos.x).append(',').append(pos.y).append(',').append(pos.z)
				.append(',').append(g.getYRot()).append(',').append(g.getXRot())
				.append(g.onGround() ? ",1" : ",0").append(g.isSprinting() ? ",1" : ",0")
				.append(g.isShiftKeyDown() ? ",1" : ",0").append(g.isUsingItem() ? ",1" : ",0")
				.append(g.isSwinging() ? ",1" : ",0").append(',').append(g.hurtTime).append(',').append(g.getHealth())
				.append(mira ? ",1" : ",0").append(',').append(Math.sqrt(box.distanceToSqr(occhi)));
	}

	static void ferma() {
		RegistroDuello r = corrente;
		if (r == null) return;
		corrente = null;
		try {
			r.file.close();
			r.io.sendOverlayMessage(Component.literal("§aDuello salvato · " + r.tick + " tick · autoattacco/duelli"));
			AutoAttaccoClient.LOG.info("Duello salvato in autoattacco/duelli/{}", r.nome);
		} catch (IOException e) {
			errore(r.io, e);
		}
	}

	private static void errore(LocalPlayer p, IOException e) {
		if (corrente != null) {
			try { corrente.file.close(); } catch (IOException chiusura) { e.addSuppressed(chiusura); }
			corrente = null;
		}
		AutoAttaccoClient.LOG.error("Errore registrazione duello", e);
		p.sendOverlayMessage(Component.literal("§cErrore di scrittura del duello"));
	}
}
