package com.autoattacco;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.MoverType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Inseguimento a bersaglio passivo oppure confronto con un rivale che carica. */
final class ProvaInseguimento {
	private static final boolean COMBO = Boolean.getBoolean("autoattacco.arena.combo");
	private static final int RITARDO_RIVALE = Integer.getInteger("autoattacco.arena.ritardoRivale", 0);
	private static final int DURATA = 140;
	private static final double CENTRO = 8.5;
	private static final int Y = 120;
	private enum Percorso { LATERALE, INVERSIONI, AVVICINAMENTO }

	// Tre finestre della traccia di U. Il giocatore resta fermo e il rivale ripete il moto relativo sul piano.
	private Vec3[] traccia;

	private static Vec3[] caricaTraccia(Path file) {
		try {
			var righe = Files.readAllLines(file);
			if (righe.size() < DURATA + 1) throw new IllegalArgumentException("Servono almeno " + DURATA + " tick");
			var nomi = java.util.Arrays.asList(righe.getFirst().split(","));
			int ix = nomi.indexOf("io_x"), iz = nomi.indexOf("io_z");
			int rx = nomi.indexOf("rivale_x"), rz = nomi.indexOf("rivale_z");
			if (Math.min(Math.min(ix, iz), Math.min(rx, rz)) < 0) throw new IllegalArgumentException("CSV duello non valido");
			Vec3[] punti = new Vec3[righe.size() - 1];
			for (int i = 0; i < punti.length; i++) {
				String[] v = righe.get(i + 1).split(",");
				double x = Double.parseDouble(v[rx]) - Double.parseDouble(v[ix]);
				double z = Double.parseDouble(v[rz]) - Double.parseDouble(v[iz]);
				if (!Double.isFinite(x) || !Double.isFinite(z)) throw new IllegalArgumentException("Posizione non valida");
				punti[i] = new Vec3(x, 0, z);
			}
			return punti;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private final ArrayList<String> righe = new ArrayList<>();
	private volatile Turno turno;

	void esegui(ClientGameTestContext contesto) {
		ProvaFluidita.verifica();
		String file = System.getProperty("autoattacco.arena.traccia", "");
		if (!COMBO && !file.isBlank()) traccia = caricaTraccia(Path.of(file));
		Path origine = Path.of(System.getProperty("autoattacco.arena.modelli"));
		contesto.runOnClient(mc -> {
			try {
				if (traccia != null) {
					mc.options.renderDistance().set(4);
					mc.options.simulationDistance().set(5);
				}
				Path dir = BotNeurale.fileModello().getParent();
				Files.createDirectories(dir);
				for (String nome : new String[]{"modello.json", "mira.json"}) {
					Files.copy(origine.resolve(nome), dir.resolve(nome), StandardCopyOption.REPLACE_EXISTING);
				}
				Files.writeString(dir.resolve("impostazioni.properties"), "modalita=" + (traccia == null ? "SOLO_REGOLE" : "MISTA") + "\ncombattimento18=true\n");
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		righe.add("percorso,profilo,tick_server,in_hitbox,errore_yaw,errore_pitch,distanza"
				+ (COMBO ? ",dati,presi,combo_max,seguiti,indietro,avanti" : ""));
		if (COMBO) ServerLivingEntityEvents.AFTER_DAMAGE.register((vittima, fonte, base, danno, bloccato) -> {
			Turno t = turno;
			if (t == null || t.tick < 0 || t.tick >= DURATA || bloccato || danno <= 0) return;
			if (vittima == t.rivale && fonte.getDirectEntity() == t.bot) {
				if (t.tick - t.ultimoDato < 10) return;
				t.ultimoDato = t.tick;
				t.dati++;
				if (t.serie > 0) t.seguiti++;
				t.massimo = Math.max(t.massimo, ++t.serie);
			} else if (vittima == t.bot && fonte.getDirectEntity() == t.rivale) {
				if (t.tick - t.ultimoPreso < 10) return;
				t.ultimoPreso = t.tick;
				t.presi++;
				t.serie = 0;
			}
		});
		AttackEntityCallback.EVENT.register((p, livello, mano, entita, hit) ->
				COMBO || turno == null ? InteractionResult.PASS : InteractionResult.FAIL);
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			Turno t = turno;
			if (t != null) t.muovi();
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			Turno t = turno;
			if (t != null) t.misura(mc);
		});
		try (var mondo = contesto.worldBuilder().adjustSettings(s -> s.setSeed("60112026")).create()) {
			mondo.getConnection().waitForChunksRender();
			var server = mondo.getServer();
			UUID id = contesto.computeOnClient(mc -> mc.player.getUUID());
			server.runOnServer(s -> ArenaDuelli.preparaArena(s, id));
			for (Percorso percorso : Percorso.values()) {
				for (int i = 0; i < 2; i++) {
					String profilo = (i + percorso.ordinal()) % 2 == 0 ? "prima" : "attuale";
					server.runOnServer(s -> turno = new Turno(s, id, percorso, profilo));
					Turno t = turno;
					try {
						contesto.waitFor(mc -> mc.level.getPlayerByUUID(t.id) != null && mc.player.onGround()
								&& mc.gui.screen() == null, 160);
						contesto.waitTicks(22);
						if (COMBO) {
							premiDuello(contesto);
							contesto.waitTicks(4);
						}
						contesto.runOnClient(mc -> t.avvia(mc, origine));
						contesto.waitFor(mc -> t.tick > DURATA, DURATA * 3);
						if (COMBO && i == 0) {
							premiDuello(contesto);
							contesto.waitTicks(2);
						}
						System.out.println("MISURE impulsi=" + t.impulsi + " campioni=" + t.campioni + " salute=" + t.bot.getHealth() + "/" + t.rivale.getHealth());
						if (t.campioni < DURATA * 0.9 || (COMBO ? !t.bot.isAlive() || !t.rivale.isAlive() : t.bot.getHealth() != 20 || t.rivale.getHealth() != 20)) {
							throw new IllegalStateException("Campioni insufficienti o danni durante la prova");
						}
						if (COMBO) System.out.printf("COMBO %s %s dati=%d presi=%d serie=%d seguiti=%d%n",
								percorso, profilo, t.dati, t.presi, t.massimo, t.seguiti);
						System.out.println("TRACK " + t.nomePercorso() + " " + profilo + " " + t.centrati + "/" + t.campioni);
					} finally {
						contesto.runOnClient(mc -> {
							BotNeurale.ferma(mc);
							BotNeurale.semeProva(null);
							PressioneCombo.attiva = true;
						});
						server.runOnServer(s -> {
							turno = null;
							s.getPlayerList().remove(t.rivale);
							t.canale.finishAndReleaseAll();
						});
					}
				}
			}
		}
		try {
			Files.write(Path.of(COMBO ? "combo.csv" : "inseguimento.csv"), righe);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void premiDuello(ClientGameTestContext contesto) {
		contesto.runOnClient(mc -> KeyMapping.click(KeyMappingHelper.getBoundKeyOf(AutoAttaccoClient.tastoDuello)));
	}

	private final class Turno {
		final UUID id = UUID.randomUUID();
		final ServerPlayer bot, rivale;
		final EmbeddedChannel canale;
		final Percorso percorso;
		final String profilo;
		volatile int tick = -1;
		volatile int ultimoTick;
		int campioni, centrati;
		int serie, ultimoDato = -10, ultimoPreso = -10;
		Vec3 impulso = Vec3.ZERO;
		final java.util.ArrayDeque<Vec3> storiaMira = new java.util.ArrayDeque<>();
		int impulsi;
		volatile int dati, presi, massimo, seguiti;

		Turno(MinecraftServer server, UUID giocatore, Percorso percorso, String profilo) {
			this.percorso = percorso;
			this.profilo = profilo;
			bot = server.getPlayerList().getPlayer(giocatore);
			bot.setGameMode(GameType.SURVIVAL);
			if (!COMBO) {
				bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
				bot.getAttribute(Attributes.JUMP_STRENGTH).setBaseValue(0);
			}
			bot.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
			bot.getInventory().setSelectedSlot(0);
			bot.teleportTo(bot.level(), CENTRO, Y, CENTRO, java.util.Set.of(), 0f, 0f, false);
			bot.setDeltaMovement(Vec3.ZERO);
			var nome = new GameProfile(id, "Bersaglio");
			var dati = CommonListenerCookie.createInitial(nome, false);
			rivale = new ServerPlayer(server, bot.level(), nome, dati.clientInformation());
			var connessione = new Connection(PacketFlow.SERVERBOUND) {
				@Override
				public void send(Packet<?> pacchetto, ChannelFutureListener ascoltatore, boolean flush) {
					if (COMBO && pacchetto instanceof ClientboundSetEntityMotionPacket moto
							&& moto.id() == rivale.getId()) {
						impulso = moto.movement();
						impulsi++;
					}
					super.send(pacchetto, ascoltatore, flush);
				}
			};
			canale = new EmbeddedChannel(connessione);
			server.getPlayerList().placeNewPlayer(connessione, rivale, dati);
			rivale.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			rivale.setGameMode(GameType.SURVIVAL);
			rivale.teleportTo(CENTRO, Y, CENTRO + (COMBO ? 10 : traccia == null ? profondita(0) : posizioneTraccia(0).length()));
			if (COMBO) {
				for (ServerPlayer p : java.util.List.of(bot, rivale)) {
					p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(60);
					p.setHealth(60);
					p.getFoodData().setFoodLevel(20);
					p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
					p.getInventory().setSelectedSlot(0);
					p.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 400, 3));
				}
				rivale.getAttribute(Attributes.ENTITY_INTERACTION_RANGE).setBaseValue(3.12);
			}
		}

		void avvia(Minecraft mc, Path origine) {
			try {
				Files.copy(origine.resolve(COMBO ? "attuale.properties" : traccia == null ? profilo + ".properties" : "prima.properties"), BotNeurale.fileModello().resolveSibling("regole_ottimali.properties"),
						StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
			ConfigRegole.carica();
			if (traccia != null && profilo.equals("attuale")) {
				ConfigRegole.ripristina("Mira");
				ConfigRegole.carica();
				for (var v : ConfigRegole.voci("Mira")) {
					if (!ConfigRegole.valore(v).equals(ConfigRegole.base(v))) throw new IllegalStateException(v.chiave());
				}
			}
			if (COMBO) {
				PressioneCombo.attiva = profilo.equals("attuale");
				if (PressioneCombo.attiva) ConfigRegole.SPRINT_RESET = true;
			}
			BotNeurale.semeProva(7300L + percorso.ordinal());
			String stato = BotNeurale.avvia(mc);
			if (!BotNeurale.attivo() || !stato.contains("mira: tua") || !(traccia == null ? Impostazioni.soloRegole() : Impostazioni.mista())) {
				throw new IllegalStateException(stato);
			}
			tick = 0;
		}

		Vec3 posizioneTraccia(int indice) {
			int inizio = percorso.ordinal() * (traccia.length - DURATA) / 2;
			Vec3 primo = traccia[inizio];
			return traccia[inizio + indice].yRot((float) -Math.atan2(primo.x, primo.z));
		}

		double profondita(int tempo) {
			return percorso == Percorso.AVVICINAMENTO ? 3.5 + 1.6 * Math.cos(tempo * Math.PI / 35) : 2.6;
		}

		void muovi() {
			rivale.doTick();
			if (tick < 0 || tick > DURATA) return;
			// Durante il replay attendi la lettura del client prima di avanzare nel CSV.
			if (traccia != null && tick > ultimoTick) return;
			int tempo = tick + 1;
			if (COMBO) {
				if (tempo <= DURATA) carica(tempo);
				tick = tempo;
				return;
			}
			if (traccia != null) {
				Vec3 v = posizioneTraccia(Math.min(tempo, DURATA) - 1);
				rivale.setPos(CENTRO + v.x, Y, CENTRO + v.z);
				tick = tempo;
				return;
			}
			double x = switch (percorso) {
				case LATERALE -> 1.7 * Math.sin(tempo * Math.PI / 24);
				case INVERSIONI -> (Math.abs((tempo + 5) % 20 - 10) - 5) * 0.28;
				case AVVICINAMENTO -> 1.2 * Math.sin(tempo * Math.PI / 18);
			};
			rivale.setPos(CENTRO + x, Y, CENTRO + profondita(tempo));
			tick = tempo;
		}

		void carica(int tempo) {
			Vec3 verso = bot.position().subtract(rivale.position()).multiply(1, 0, 1);
			Vec3 direzione = verso.normalize();
			double laterale = switch (percorso) {
				case AVVICINAMENTO -> 0;
				case INVERSIONI -> (tempo / 10 % 2 == 0 ? 0.13 : -0.13);
				case LATERALE -> 0.11;
			};
			double passo = verso.length() > 2.25 ? 0.24 : 0;
			Vec3 movimento = direzione.scale(passo).add(-direzione.z * laterale, 0, direzione.x * laterale);
			// Il rivale simulato non ha un client che applichi il rinculo.
			boolean inAria = rivale.getY() > Y + 0.01 || impulso.y > 0;
			rivale.move(MoverType.SELF, movimento.scale(inAria ? 0.35 : 1).add(impulso));
			double attrito = rivale.getY() > Y + 0.01 ? 0.91 : 0.55;
			impulso = new Vec3(impulso.x * attrito, (impulso.y - 0.08) * 0.98, impulso.z * attrito);
			if (rivale.getY() <= Y && impulso.y < 0) impulso = impulso.multiply(1, 0, 1);
			Vec3 occhi = rivale.getEyePosition();
			Vec3 mira = bot.getBoundingBox().getCenter().subtract(occhi).normalize();
			storiaMira.addLast(mira);
			if (storiaMira.size() > RITARDO_RIVALE + 1) storiaMira.removeFirst();
			Vec3 fine = occhi.add(storiaMira.getFirst().scale(3.12));
			rivale.lookAt(EntityAnchorArgument.Anchor.EYES, fine);
			boolean mirato = RITARDO_RIVALE == 0 || bot.getBoundingBox().clip(occhi, fine).isPresent();
			if (tempo % 2 == 0 && mirato && rivale.isWithinEntityInteractionRange(bot, 0) && rivale.hasLineOfSight(bot)) {
				rivale.attack(bot);
			}
		}

		String nomePercorso() {
			if (traccia == null) return percorso.name();
			return switch (percorso) {
				case LATERALE -> "INIZIO";
				case INVERSIONI -> "CENTRO";
				case AVVICINAMENTO -> "FINE";
			};
		}

		void misura(Minecraft mc) {
			int tempo = tick;
			if (tempo <= 0 || tempo > DURATA || (!COMBO && tempo <= ultimoTick)) return;
			var bersaglio = mc.level.getPlayerByUUID(id);
			if (bersaglio == null) return;
			ultimoTick = tempo;
			Vec3 occhi = mc.player.getEyePosition();
			Vec3 fine = occhi.add(mc.player.getViewVector(1f).scale(6));
			var box = bersaglio.getBoundingBox();
			boolean centro = box.clip(occhi, fine).isPresent();
			double[] errore = Bersagli.errori(mc.player, box.getCenter());
			campioni++;
			if (centro) centrati++;
			righe.add(String.format(Locale.ROOT, "%s,%s,%d,%d,%.3f,%.3f,%.3f", nomePercorso(), profilo, tempo,
					centro ? 1 : 0, errore[0], errore[1], mc.player.distanceTo(bersaglio))
					+ (COMBO ? "," + dati + "," + presi + "," + massimo + "," + seguiti
					+ "," + (mc.options.keyDown.isDown() ? 1 : 0) + "," + (mc.options.keyUp.isDown() ? 1 : 0) : ""));
		}
	}
}
