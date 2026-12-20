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
import java.util.Properties;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.EntityHitResult;

/** Duelli con ricarica classica nel mondo locale del test Fabric. */
public final class ArenaDuelli implements FabricClientGameTest {
	private static final int TICK_LIMITE = 280;
	private static final int ALTEZZA = 120;
	private static final double CENTRO = 8.5;
	private static final double VITA_INIZIALE = 20;
	private static final String MODELLO_CANDIDATO = "modello-candidato.json";

	private volatile Round round;
	private volatile MobProva provaMob;

	@Override
	public void runTest(ClientGameTestContext contesto) {
		if (Boolean.getBoolean("autoattacco.arena.inseguimento") || Boolean.getBoolean("autoattacco.arena.combo")) {
			new ProvaInseguimento().esegui(contesto);
			return;
		}
		RotazioneMouseTest.verifica();
		SelezioneBersagliTest.verifica();
		MiraRavvicinataTest.verifica();
		MiraStabileTest.verifica();
		StatoBersaglioPvPTest.verifica();
		DistanzaDuelloTest.verifica();
		MiraAperturaTest.verifica();
		String nomeConfronto = System.getProperty("autoattacco.arena.confronto", "");
		boolean confrontoMira = Boolean.getBoolean("autoattacco.arena.confrontoMira");
		boolean confrontoDistanza = Boolean.getBoolean("autoattacco.arena.confrontoDistanza");
		if ((confrontoMira && confrontoDistanza) || (!nomeConfronto.isBlank() && (confrontoMira || confrontoDistanza))) {
			throw new IllegalArgumentException("Specifica un singolo confronto per prova.");
		}
		Confronto confronto = nomeConfronto.isBlank()
				? confrontoMira ? Confronto.MIRA : confrontoDistanza ? Confronto.DISTANZA : Confronto.TEMPISMO
				: Confronto.valueOf(nomeConfronto.toUpperCase(Locale.ROOT));
		int coppie = Integer.getInteger("autoattacco.arena.coppie", 6);
		long seme = Long.getLong("autoattacco.arena.seme", 20261211L);
		String smoothCameraTest = System.getProperty("autoattacco.arena.smoothCamera", "").trim();
		if (!smoothCameraTest.isEmpty() && !smoothCameraTest.equalsIgnoreCase("true")
				&& !smoothCameraTest.equalsIgnoreCase("false")) {
			throw new IllegalArgumentException("smoothCameraArena deve essere true o false.");
		}
		if (coppie < 1) throw new IllegalArgumentException("Serve almeno una coppia di duelli.");
		boolean smoothCameraPrima = contesto.computeOnClient(mc -> mc.options.smoothCamera);
		if (contesto.computeOnClient(CombattimentoClassico::mondoPrivato)) {
			throw new IllegalStateException("Il menu iniziale è stato classificato come mondo privato.");
		}
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (round != null) round.tick();
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((morto, causa, danno) -> {
			Round corrente = round;
			if (corrente == null || !corrente.iniziato
					|| (morto != corrente.bot && morto != corrente.avversario)) return true;
			if (corrente.risultato == null) {
				if (morto == corrente.bot) corrente.concludi("sconfitta", corrente.avversario.getHealth(), 0);
				else corrente.concludi("vittoria", 0, corrente.bot.getHealth());
			}
			// Il colpo letale vale il duello. Conserva lo stesso client per il turno seguente.
			morto.setHealth(1);
			return false;
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register((bersaglio, fonte, dannoBase, danno, bloccato) -> {
			MobProva mob = provaMob;
			if (mob != null && bersaglio.getUUID().equals(mob.id)
					&& fonte.getEntity() instanceof ServerPlayer giocatore
					&& giocatore.getUUID().equals(mob.giocatore)) mob.dannoBot += danno;
			Round corrente = round;
			if (corrente == null || !corrente.iniziato || corrente.risultato != null || bloccato || danno <= 0) return;
			if (bersaglio == corrente.avversario && fonte.getDirectEntity() == corrente.bot && corrente.primoColpoDato < 0) {
				corrente.primoColpoDato = corrente.tick;
			} else if (bersaglio == corrente.bot && fonte.getDirectEntity() == corrente.avversario && corrente.primoColpoPreso < 0) {
				corrente.primoColpoPreso = corrente.tick;
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			Round corrente = round;
			if (corrente != null && corrente.iniziato && corrente.risultato == null) {
				corrente.tickClient++;
				if (mc.gui.screen() == null) corrente.senzaMenu++;
				corrente.rilevaRotazione(mc);
				if (corrente.hotbar) corrente.rilevaHotbar(mc);
				if (mc.hitResult instanceof EntityHitResult hit
						&& hit.getEntity().getUUID().equals(corrente.avversario.getUUID())) {
					corrente.mirino++;
					if (corrente.primoMirino < 0) corrente.primoMirino = corrente.tickClient;
				}
			}
			MobProva mob = provaMob;
			if (mob != null) mob.rileva(mc);
		});
		AttackEntityCallback.EVENT.register((giocatore, livello, mano, bersaglio, hit) -> {
			Round corrente = round;
			if (livello.isClientSide() && corrente != null && corrente.iniziato && corrente.risultato == null
					&& bersaglio.getUUID().equals(corrente.avversario.getUUID())) corrente.attacchiClient++;
			MobProva mob = provaMob;
			if (livello.isClientSide() && mob != null && bersaglio.getUUID().equals(mob.id)) mob.attacchi++;
			return InteractionResult.PASS;
		});
		contesto.runOnClient(mc -> preparaModelli(confronto));
		contesto.runOnClient(mc -> {
			if (!smoothCameraTest.isEmpty()) mc.options.smoothCamera = Boolean.parseBoolean(smoothCameraTest);
			System.out.println("ARENA_CONFIG smooth_camera=" + mc.options.smoothCamera);
		});
		var risultati = new ArrayList<RisultatoConMira>();

		try (var mondo = contesto.worldBuilder().adjustSettings(s -> s.setSeed("60112026")).create()) {
			mondo.getConnection().waitForChunksRender();
			TestServerContext server = mondo.getServer();
			UUID giocatore = contesto.computeOnClient(mc -> mc.player.getUUID());
			server.runOnServer(s -> preparaArena(s, giocatore));
			verificaProfiloLocale(contesto, server, giocatore);
			verificaArena(contesto, server, giocatore, confronto != Confronto.HOTBAR);
			verificaMiraMob(contesto, server, giocatore, seme, false);
			verificaMiraMob(contesto, server, giocatore, seme, true);
			for (int i = 0; i < coppie; i++) {
				int coppia = i + 1;
				boolean candidatoPrima = i % 2 != 0;
				risultati.add(gioca(contesto, server, giocatore, coppia, candidatoPrima, confronto, seme + coppia));
				risultati.add(gioca(contesto, server, giocatore, coppia, !candidatoPrima, confronto, seme + coppia));
			}
			if (confronto == Confronto.CLIC && risultati.stream()
					.filter(r -> r.variante().equals(Confronto.CLIC.candidato))
					.noneMatch(r -> r.clic().clicEmessi() > 0)) {
				throw new IllegalStateException("Il confronto non ha esercitato il clic sincronizzato.");
			}
		} finally {
			contesto.runOnClient(mc -> {
				if (BotNeurale.attivo()) BotNeurale.ferma(mc);
				RegoleOttimali.terminaProvaClassico();
				BotNeurale.provaMiraStabile(null);
				mc.options.smoothCamera = smoothCameraPrima;
			});
		}
		salva(risultati, confronto);
	}

	private static void preparaModelli(Confronto confronto) {
		Path origine = Path.of(System.getProperty("autoattacco.arena.modelli"));
		Path destinazione = BotNeurale.fileModello().getParent();
		Impostazioni.Modalita modalita = confronto == Confronto.HOTBAR
				? Impostazioni.Modalita.SOLO_RETE : Impostazioni.Modalita.SOLO_REGOLE;
		try {
			if (confronto == Confronto.HOTBAR && !Files.isRegularFile(origine.resolve(MODELLO_CANDIDATO))) {
				throw new IllegalArgumentException("La prova hotbar richiede " + origine.resolve(MODELLO_CANDIDATO));
			}
			Files.createDirectories(destinazione);
			for (String nome : new String[] {"modello.json", "mira.json"}) {
				Files.copy(origine.resolve(nome), destinazione.resolve(nome), StandardCopyOption.REPLACE_EXISTING);
			}
			Properties regole = new Properties();
			try (var in = Files.newBufferedReader(origine.resolve("regole_ottimali.properties"))) {
				regole.load(in);
			}
			regole.setProperty("usa_hit_select", "true");
			try (var out = Files.newBufferedWriter(destinazione.resolve("regole_ottimali.properties"))) {
				regole.store(out, "Stesse regole per entrambe le versioni");
			}
			Properties impostazioni = new Properties();
			impostazioni.setProperty("combattimento18", "true");
			impostazioni.setProperty("modalita", modalita.name());
			try (var out = Files.newBufferedWriter(destinazione.resolve("impostazioni.properties"))) {
				impostazioni.store(out, "Impostazioni dell'arena locale");
			}
			ConfigRegole.carica();
		} catch (IOException e) {
			throw new UncheckedIOException("Impossibile preparare i modelli e le regole dell'arena.", e);
		}
		if (!Impostazioni.combattimento18() || Impostazioni.modalita() != modalita) {
			throw new IllegalStateException("L'arena richiede il combattimento 1.8 in modalità " + modalita.nome);
		}
	}

	private static void selezionaModelloHotbar(boolean candidato) {
		Path origine = Path.of(System.getProperty("autoattacco.arena.modelli"));
		Path destinazione = BotNeurale.fileModello();
		Path modello = origine.resolve(candidato ? MODELLO_CANDIDATO : "modello.json");
		try {
			Files.copy(modello, destinazione, StandardCopyOption.REPLACE_EXISTING);
			if (Files.mismatch(modello, destinazione) != -1) {
				throw new IOException("Il modello copiato non corrisponde a " + modello);
			}
		} catch (IOException e) {
			throw new UncheckedIOException("Impossibile selezionare il modello per la prova hotbar.", e);
		}
		System.out.println("ARENA_MODEL " + modello.getFileName());
	}

	static void preparaArena(MinecraftServer server, UUID giocatore) {
		ServerLevel livello = server.overworld();
		var regole = livello.getGameRules();
		regole.set(GameRules.PVP, true, server);
		regole.set(GameRules.SPAWN_MOBS, false, server);
		regole.set(GameRules.NATURAL_HEALTH_REGENERATION, false, server);
		regole.set(GameRules.IMMEDIATE_RESPAWN, true, server);
		regole.set(GameRules.KEEP_INVENTORY, true, server);
		ServerPlayer bot = server.getPlayerList().getPlayer(giocatore);
		bot.teleportTo(CENTRO, ALTEZZA, CENTRO - 1.5);
		for (int x = -4; x <= 20; x++) {
			for (int z = -4; z <= 20; z++) {
				livello.setBlockAndUpdate(new BlockPos(x, ALTEZZA - 1, z), Blocks.SMOOTH_STONE.defaultBlockState());
				if (x != -4 && x != 20 && z != -4 && z != 20) continue;
				for (int y = ALTEZZA; y < ALTEZZA + 4; y++) {
					livello.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.SMOOTH_STONE.defaultBlockState());
				}
			}
		}
	}

	private static void verificaProfiloLocale(ClientGameTestContext contesto, TestServerContext server, UUID giocatore) {
		double velocitaBase = server.computeOnServer(s -> s.getPlayerList().getPlayer(giocatore)
				.getAttributeValue(Attributes.ATTACK_SPEED));
		try {
			contesto.runOnClient(mc -> avviaBot(mc, true, 20261211L));
			attendiVelocitaClassica(server, giocatore, velocitaBase);
			contesto.runOnClient(mc -> Impostazioni.cambiaCombattimento());
			attendiVelocitaBase(server, giocatore, velocitaBase);
			contesto.runOnClient(mc -> Impostazioni.cambiaCombattimento());
			attendiVelocitaClassica(server, giocatore, velocitaBase);
		} finally {
			contesto.runOnClient(mc -> {
				if (!Impostazioni.combattimento18()) Impostazioni.cambiaCombattimento();
				BotNeurale.ferma(mc);
			});
		}
		attendiVelocitaBase(server, giocatore, velocitaBase);
		System.out.println("ARENA_PROFILE attivazione, cambio modalità e ripristino verificati");
	}

	private static void attendiVelocitaClassica(TestServerContext server, UUID giocatore, double velocitaBase) {
		server.waitFor(s -> s.getPlayerList().getPlayer(giocatore)
				.getAttributeValue(Attributes.ATTACK_SPEED) > velocitaBase + 50, 80);
	}

	private static void attendiVelocitaBase(TestServerContext server, UUID giocatore, double velocitaBase) {
		server.waitFor(s -> Math.abs(s.getPlayerList().getPlayer(giocatore)
				.getAttributeValue(Attributes.ATTACK_SPEED) - velocitaBase) < 0.001, 80);
	}

	private void verificaArena(ClientGameTestContext contesto, TestServerContext server, UUID giocatore,
	                           boolean verificaClicSincronizzato) {
		UUID rivale = server.computeOnServer(s -> {
			round = new Round(s, giocatore, 1, false);
			Round.prepara(round.bot, round.avversario.getZ() - 2.25, 0, false);
			return round.avversario.getUUID();
		});
		try {
			contesto.waitFor(mc -> pronto(mc, rivale, false) && mc.hitResult instanceof EntityHitResult hit
					&& hit.getEntity().getUUID().equals(rivale), 160);
			contesto.runOnClient(mc -> {
				if (!(mc.hitResult instanceof EntityHitResult hit)
						|| Bersagli.bersaglioMirato(mc, true) != hit.getEntity()) {
					throw new IllegalStateException("La selezione non segue l'entità colpita dal raycast.");
				}
			});
			contesto.waitTicks(22);
			verificaAssenzaRicarica(server);
			if (!verificaClicSincronizzato) return; // Il clic sincronizzato richiede la modalità Solo regole.
			contesto.runOnClient(mc -> {
				var p = mc.player;
				var bersaglio = mc.level.getPlayerByUUID(rivale);
				int slot = p.getInventory().getSelectedSlot();
				ClicDuello.azzera();
				ClicDuello.prenota(p, bersaglio, (slot + 1) % 9);
				if (ClicDuello.provaClic(mc) >= 0) {
					throw new IllegalStateException("Il clic sincronizzato usa uno slot diverso da quello prenotato.");
				}
				var mirino = mc.hitResult;
				mc.hitResult = null;
				try {
					ClicDuello.prenota(p, bersaglio, slot);
					if (ClicDuello.provaClic(mc) >= 0 || ClicDuello.misure().mirinoPerso() != 1) {
						throw new IllegalStateException("Il clic sincronizzato non ha scartato il tentativo a mirino vuoto.");
					}
				} finally {
					mc.hitResult = mirino;
				}
				var tastoSlot = mc.options.keyHotbarSlots[(slot + 1) % 9];
				KeyMapping.click(KeyMappingHelper.getBoundKeyOf(tastoSlot));
				ClicDuello.prenota(p, bersaglio, slot);
				if (ClicDuello.provaClic(mc) >= 0 || !tastoSlot.consumeClick()) {
					throw new IllegalStateException("Il clic sincronizzato non ha dato priorità al cambio di slot.");
				}
				KeyMapping.click(KeyMappingHelper.getBoundKeyOf(mc.options.keyAttack));
				ClicDuello.prenota(p, bersaglio, slot);
				if (ClicDuello.provaClic(mc) >= 0 || ClicDuello.misure().clicEmessi() != 0) {
					throw new IllegalStateException("Il clic sincronizzato ha duplicato un clic già presente.");
				}
				verificaRegistriClic(p, slot);
			});
			contesto.waitTicks(10);
			float vita = server.computeOnServer(s -> round.avversario.getHealth());
			if (Math.abs(VITA_INIZIALE - vita - 6) > 0.1) {
				throw new IllegalStateException("L'attacco classico di controllo non ha inflitto il danno pieno.");
			}
			System.out.printf(Locale.ROOT, "ARENA_CONTROL danno=%.2f%n", VITA_INIZIALE - vita);
		} finally {
			togliRivale(server);
		}
	}

	private static void verificaRegistriClic(net.minecraft.client.player.LocalPlayer p, int slot) {
		float[] oss = new float[Osservazione.N_OSSERVAZIONI];
		float[] azione = new float[Osservazione.N_AZIONI];
		float[] extra = {0, 0, 0, 0, -1, Osservazione.ROTAZIONE_MAX, 0};
		DiarioBot.apri();
		DiarioBot.scrivi(p, oss, azione, azione, 0, -1, "arena");
		DiarioBot.segnaClicInAttesa();
		DiarioBot.chiudi();
		RegistroCorrezioni.azzeraTotali();
		RegistroCorrezioni.contesto(oss, azione, extra);
		RegistroCorrezioni.segnaClicContesto(slot);
		RegistroCorrezioni.inizia();
		RegistroCorrezioni.correzione(oss, azione, extra);
		RegistroCorrezioni.fine();
		verificaCampoCsv("diario_bot", "clic_sinistro");
		verificaCampoCsv("correzioni", "a_clic_sinistro");
		verificaCampoCsv("correzioni", "x_clic_sinistro");
		verificaCampoCsv("correzioni", "a_slot_con_clic" + slot);
	}

	/** Riproduce il caso segnalato: il giocatore parte già a contatto con un mob fuori dal mirino. */
	private void verificaMiraMob(ClientGameTestContext contesto, TestServerContext server, UUID giocatore, long seme,
	                             boolean smoothCamera) {
		UUID idMob = server.computeOnServer(s -> {
			ServerPlayer bot = s.getPlayerList().getPlayer(giocatore);
			Round.prepara(bot, CENTRO, 0, false);
			ServerLevel livello = s.overworld();
			Zombie mob = new Zombie(livello);
			mob.setNoAi(true);
			mob.setSilent(true);
			mob.setPos(CENTRO + 0.45, ALTEZZA, CENTRO + 0.15);
			mob.setYRot(0);
			mob.setXRot(0);
			if (!livello.addFreshEntity(mob)) throw new IllegalStateException("Impossibile aggiungere lo zombie all'arena.");
			return mob.getUUID();
		});
		MobProva prova = new MobProva(idMob, giocatore);
		boolean smoothCameraPrima = contesto.computeOnClient(mc -> mc.options.smoothCamera);
		try {
			contesto.waitFor(mc -> {
				if (mc.level == null || mc.player == null || !mc.player.isAlive()
						|| !mc.player.getMainHandItem().is(Items.IRON_SWORD)) return false;
				Entity entita = mc.level.getEntity(idMob);
				return entita instanceof Mob mob && Bersagli.valido(mc, mob) && mc.player.distanceTo(mob) < 2;
			}, 160);
			boolean giaNelMirino = contesto.computeOnClient(mc -> mc.hitResult instanceof EntityHitResult hit
					&& hit.getEntity().getUUID().equals(idMob));
			if (giaNelMirino) throw new IllegalStateException("La prova mob parte già con il bersaglio nel mirino.");
			provaMob = prova;
			contesto.runOnClient(mc -> {
				mc.options.smoothCamera = smoothCamera;
				BotNeurale.campionatoreRotazioneFrame(prova::rilevaRotazioneFotogramma);
				avviaBot(mc, true, seme + (smoothCamera ? 2000 : 1000));
			});
			contesto.waitTicks(80);
			float vita = server.computeOnServer(s -> {
				var entita = s.overworld().getEntity(idMob);
				return entita instanceof LivingEntity le ? le.getHealth() : 0f;
			});
			double dannoTotale = VITA_INIZIALE - vita;
			float p95YawTick = percentile95(prova.rotazioniYaw);
			float p95PitchTick = percentile95(prova.rotazioniPitch);
			float p95YawFrame = percentile95(prova.yawFrameInMovimento);
			float p95PitchFrame = percentile95(prova.pitchFrameInMovimento);
			float maxYawTick = massimo(prova.rotazioniYaw);
			float maxPitchTick = massimo(prova.rotazioniPitch);
			float maxYawFrame = massimo(prova.yawFrameInMovimento);
			float maxPitchFrame = massimo(prova.pitchFrameInMovimento);
			System.out.printf(Locale.ROOT,
					"ARENA_MOB smooth_camera=%s danno_totale=%.2f danno_bot=%.2f tick=%d mirino=%d attacchi=%d contatti=%d collisioni=%d "
						+ "p95_yaw_tick=%.2f p95_pitch_tick=%.2f max_yaw_tick=%.2f max_pitch_tick=%.2f "
						+ "p95_yaw_frame=%.2f p95_pitch_frame=%.2f "
						+ "max_yaw_frame=%.2f max_pitch_frame=%.2f%n",
					smoothCamera, dannoTotale, prova.dannoBot, prova.tick, prova.mirino, prova.attacchi, prova.contatti, prova.collisioni,
					p95YawTick, p95PitchTick, maxYawTick, maxPitchTick, p95YawFrame, p95PitchFrame,
					maxYawFrame, maxPitchFrame);
			if (prova.collisioni < 10) {
				throw new IllegalStateException("La prova mob non mantiene abbastanza a lungo la collisione delle hitbox.");
			}
			if (prova.mirino < 5) throw new IllegalStateException("La mira non riaggancia il mob partendo fuori dal mirino.");
			if (prova.rotazioniYaw.size() < 20 || prova.rotazioniPitch.size() < 20
					|| prova.yawFrameInMovimento.size() < 20 || prova.pitchFrameInMovimento.size() < 20) {
				throw new IllegalStateException("La prova mob non ha raccolto abbastanza campioni di rotazione.");
			}
			// Il massimo per tick può sommare più fotogrammi; per lo scatto percepito conta il limite frame sotto.
			if (p95YawTick >= 8 || p95PitchTick >= 8 || maxYawTick >= 14 || maxPitchTick >= 14
					|| p95YawFrame >= 10 || p95PitchFrame >= 10 || maxYawFrame >= 10 || maxPitchFrame >= 10) {
				throw new IllegalStateException("La mira ha ruotato troppo durante la collisione con il mob.");
			}
		} finally {
			contesto.runOnClient(mc -> {
				BotNeurale.campionatoreRotazioneFrame(null);
				BotNeurale.ferma(mc);
				mc.options.smoothCamera = smoothCameraPrima;
			});
			server.runOnServer(s -> {
				var mob = s.overworld().getEntity(idMob);
				if (mob != null) mob.discard();
			});
			provaMob = null;
		}
	}

	private static void verificaCampoCsv(String sottocartella, String campo) {
		try (var file = Files.list(Registratore.cartellaBase().resolve(sottocartella))) {
			Path csv = file.filter(p -> p.toString().endsWith(".csv")).max(Path::compareTo).orElseThrow();
			var righe = Files.readAllLines(csv);
			int colonna = java.util.Arrays.asList(righe.get(0).split(",")).indexOf(campo);
			if (colonna < 0 || Float.parseFloat(righe.get(1).split(",", -1)[colonna]) != 1f) {
				throw new IllegalStateException("Clic sincronizzato assente in " + sottocartella + "/" + campo);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void verificaAssenzaRicarica(TestServerContext server) {
		int tickPartenza = server.computeOnServer(s -> {
			round.bot.resetAttackStrengthTicker();
			round.avversario.resetAttackStrengthTicker();
			return round.bot.tickCount;
		});
		server.waitFor(s -> round.bot.tickCount > tickPartenza, 5);
		server.runOnServer(s -> {
			float ricaricaBot = round.bot.getAttackStrengthScale(0);
			float ricaricaRivale = round.avversario.getAttackStrengthScale(0);
			if (ricaricaBot < 0.99f || ricaricaRivale < 0.99f) {
				throw new IllegalStateException("La ricarica dell'arma resta attiva in arena classica.");
			}
			System.out.printf(Locale.ROOT, "ARENA_CLASSICO ricarica_bot=%.2f ricarica_avversario=%.2f%n",
					ricaricaBot, ricaricaRivale);
		});
	}

	private RisultatoConMira gioca(ClientGameTestContext contesto, TestServerContext server, UUID giocatore,
	                        int coppia, boolean candidato, Confronto confronto, long seme) {
		boolean hotbar = confronto == Confronto.HOTBAR;
		contesto.waitFor(mc -> mc.player != null && mc.player.isAlive(), 100);
		UUID rivale = server.computeOnServer(s -> {
			round = new Round(s, giocatore, coppia, hotbar);
			return round.avversario.getUUID();
		});
		Round rounde = round;
		try {
			contesto.waitFor(mc -> pronto(mc, rivale, hotbar), 160);
			server.waitFor(s -> round.bot.connection.hasClientLoaded(), 100);
			contesto.waitTicks(22);
			contesto.runOnClient(mc -> {
				if (hotbar) {
					if (Impostazioni.modalita() != Impostazioni.Modalita.SOLO_RETE || !pronto(mc, rivale, true)) {
						throw new IllegalStateException("Modalità o dotazione iniziale errata nella prova hotbar.");
					}
					selezionaModelloHotbar(candidato);
				}
				BotNeurale.provaMiraStabile(confronto == Confronto.MIRA ? candidato : null);
				BotNeurale.campionatoreRotazioneFrame((yaw, pitch) -> {
					if (rounde.iniziato && rounde.risultato == null) rounde.rilevaRotazioneFotogramma(yaw, pitch);
				});
				RegoleOttimali.provaDistanzaDuello(confronto == Confronto.DISTANZA ? candidato : null);
				RegoleOttimali.provaMiraApertura(confronto == Confronto.APERTURA ? candidato : null);
				RegoleOttimali.provaClicSincrono(confronto == Confronto.CLIC ? candidato : null);
				avviaBot(mc, confronto != Confronto.TEMPISMO || candidato, seme);
				if (hotbar) round.iniziato = true; // Include la prima scelta dello slot dopo l'avvio.
			});
			if (!hotbar) server.runOnServer(s -> round.iniziato = true);
			contesto.waitFor(mc -> round.risultato != null, TICK_LIMITE * 3);
			Risultato esito = server.computeOnServer(s -> {
				System.out.printf(Locale.ROOT,
						"ARENA_DIAG coppia=%d candidato=%s tickClient=%d senzaMenu=%d mirino=%d attacchiClient=%d distanzaFinale=%.2f%n",
						coppia, candidato, round.tickClient, round.senzaMenu, round.mirino, round.attacchiClient,
						round.bot.distanceTo(round.avversario));
				return round.risultato;
			});
			String variante = candidato ? confronto.candidato : confronto.riferimento;
			RisultatoConMira misurato = contesto.computeOnClient(mc -> new RisultatoConMira(esito, variante,
					rounde.rotazioniYaw.size(), percentile95(rounde.rotazioniYaw), percentile95(rounde.rotazioniPitch),
					percentile95(rounde.variazioniYaw), percentile95(rounde.variazioniPitch), rounde.primoMirino, ClicDuello.misure(),
					seme, rounde.misureFotogramma(), hotbar ? rounde.misureHotbar() : null));
				if (misurato.fotogramma().campioni() == 0) {
					throw new IllegalStateException("L'arena non ha campionato la rotazione per fotogramma.");
				}
			if (hotbar && misurato.hotbar().tick() == 0) {
				throw new IllegalStateException("La prova hotbar non ha campionato il client.");
			}
			System.out.println("ARENA_ROUND " + misurato.csv());
			return misurato;
		} finally {
			contesto.runOnClient(mc -> {
				BotNeurale.campionatoreRotazioneFrame(null);
				BotNeurale.ferma(mc);
			});
			togliRivale(server);
		}
	}

	private void togliRivale(TestServerContext server) {
		server.runOnServer(s -> {
			round.chiudi(s);
			round = null;
		});
	}

	private static boolean pronto(Minecraft mc, UUID rivale, boolean hotbar) {
		if (mc.level == null || mc.player == null || mc.gui.screen() != null
				|| !mc.player.isAlive() || !mc.player.onGround()
				|| !mc.player.getMainHandItem().is(Items.IRON_SWORD)) return false;
		if (hotbar && (mc.player.getInventory().getSelectedSlot() != 0
				|| !mc.player.getInventory().getItem(1).is(Items.FISHING_ROD) || mc.player.fishing != null)) return false;
		var avversario = mc.level.getPlayerByUUID(rivale);
		double y = mc.player.getY();
		return avversario != null && y >= ALTEZZA && y <= ALTEZZA + 0.1
				&& mc.player.distanceTo(avversario) < (hotbar ? 8 : 6) && Bersagli.giocatoreValido(mc, avversario);
	}

	private static void avviaBot(Minecraft mc, boolean candidato, long seed) {
		RegoleOttimali.provaClassico(candidato, seed);
		String stato = BotNeurale.avvia(mc);
		if (!BotNeurale.attivo()) throw new IllegalStateException(stato);
		if (!stato.contains("mira: tua")) throw new IllegalStateException("Rete di mira dell'arena non caricata: " + stato);
	}

	private static void salva(ArrayList<RisultatoConMira> risultati, Confronto confronto) {
		Path destinazione = Path.of(confronto.file);
		var righe = new ArrayList<String>();
		righe.add("coppia,variante,avversario,esito,tick,danno_inflitto,danno_ricevuto,contatti_client,tick_mirino,"
				+ "campioni_rotazione,p95_yaw_gradi_tick,p95_pitch_gradi_tick,p95_variazione_yaw,p95_variazione_pitch,"
				+ "tick_primo_colpo_dato,tick_primo_colpo_preso,tick_distanza_sotto_1_4,tick_client_primo_mirino,"
				+ "clic_sync_intenzioni,clic_sync_inviati,clic_sync_fuori_mirino,seme_bot,"
				+ "campioni_frame,frame_in_movimento_percento,p95_yaw_frame_nonzero_gradi,p95_pitch_frame_nonzero_gradi,"
				+ "p95_variazione_yaw_frame_gradi,p95_variazione_pitch_frame_gradi"
				+ (confronto == Confronto.HOTBAR
						? ",tick_client_hotbar,cambi_slot,tick_canna_in_mano,tick_3_12_blocchi,tick_canna_3_12_blocchi,lanci_canna"
						: ""));
		risultati.forEach(r -> righe.add(r.csv()));
		try {
			Files.write(destinazione, righe);
			System.out.println("ARENA_REPORT " + destinazione.toAbsolutePath());
		} catch (IOException e) {
			throw new UncheckedIOException("Impossibile scrivere il risultato dei duelli.", e);
		}
	}

	private static float percentile95(ArrayList<Float> campioni) {
		if (campioni.isEmpty()) return Float.NaN;
		campioni.sort(null);
		int indice = (int) Math.ceil(campioni.size() * 0.95) - 1;
		return campioni.get(indice);
	}

	private static float massimo(ArrayList<Float> campioni) {
		return campioni.stream().max(Float::compareTo).orElse(Float.NaN);
	}

	private record RisultatoConMira(Risultato esito, String variante, int campioni, float p95Yaw, float p95Pitch,
	                                float p95VariazioneYaw, float p95VariazionePitch, int primoMirino,
	                                ClicDuello.Misure clic, long seme, MisureFotogramma fotogramma, MisureHotbar hotbar) {
		String csv() {
			return esito.csv(variante) + "," + campioni + "," + misura(p95Yaw) + "," + misura(p95Pitch)
					+ "," + misura(p95VariazioneYaw) + "," + misura(p95VariazionePitch)
					+ "," + tickColpo(esito.primoColpoDato()) + "," + tickColpo(esito.primoColpoPreso()) + ","
					+ esito.tickTroppoVicino() + "," + tickColpo(primoMirino) + ","
					+ clic.intenti() + "," + clic.clicEmessi() + "," + clic.mirinoPerso() + "," + seme + "," + fotogramma.csv()
					+ (hotbar == null ? "" : "," + hotbar.csv());
		}

		private static String misura(float valore) {
			return Float.isFinite(valore) ? String.format(Locale.ROOT, "%.2f", valore) : "";
		}

		private static String tickColpo(int valore) {
			return valore < 0 ? "" : Integer.toString(valore);
		}
	}

	private record MisureFotogramma(int campioni, int inMovimento, float p95YawInMovimento, float p95PitchInMovimento,
	                                float p95VariazioneYaw, float p95VariazionePitch) {
		String csv() {
			String percentuale = campioni == 0 ? ""
					: String.format(Locale.ROOT, "%.2f", 100.0 * inMovimento / campioni);
			return campioni + "," + percentuale + "," + misura(p95YawInMovimento) + "," + misura(p95PitchInMovimento)
					+ "," + misura(p95VariazioneYaw) + "," + misura(p95VariazionePitch);
		}

		private static String misura(float valore) {
			return Float.isFinite(valore) ? String.format(Locale.ROOT, "%.2f", valore) : "";
		}
	}

	private record MisureHotbar(int tick, int cambiSlot, int tickCanna, int tickMediaDistanza,
	                            int tickCannaMediaDistanza, int lanciCanna) {
		String csv() {
			return tick + "," + cambiSlot + "," + tickCanna + "," + tickMediaDistanza + ","
					+ tickCannaMediaDistanza + "," + lanciCanna;
		}
	}

	private record Risultato(int coppia, Stile stile, String esito, int tick,
	                         double dannoInflitto, double dannoRicevuto, int contattiClient, int tickMirino,
	                         int primoColpoDato, int primoColpoPreso, int tickTroppoVicino) {
		String csv(String variante) {
			return String.format(Locale.ROOT, "%d,%s,%s,%s,%d,%.2f,%.2f,%d,%d", coppia,
					variante, stile, esito, tick, dannoInflitto, dannoRicevuto, contattiClient, tickMirino);
		}
	}

	private enum Confronto {
		TEMPISMO("arena-duelli-classico.csv", "attuale", "tempismo"),
		MIRA("arena-confronto-mira.csv", "mira_originale", "mira_stabile"),
		DISTANZA("arena-confronto-distanza.csv", "movimento_originale", "spazio_duello"),
		APERTURA("arena-confronto-apertura.csv", "mira_originale", "mira_apertura"),
		CLIC("arena-confronto-clic.csv", "clic_originale", "clic_sincronizzato"),
		HOTBAR("arena-confronto-hotbar.csv", "modello_base", "modello_candidato");

		final String file, riferimento, candidato;

		Confronto(String file, String riferimento, String candidato) {
			this.file = file;
			this.riferimento = riferimento;
			this.candidato = candidato;
		}
	}

	private enum Stile {
		PRESSIONE(0.17, 0.02, 3),
		LATERALE(0.15, 0.09, 5),
		PRUDENTE(0.13, 0.07, 8);

		final double passo;
		final double strafe;
		final int intervallo;

		Stile(double passo, double strafe, int intervallo) {
			this.passo = passo;
			this.strafe = strafe;
			this.intervallo = intervallo;
		}
	}

	private static final class MobProva {
		private final UUID id;
		private final UUID giocatore;
		private final ArrayList<Float> rotazioniYaw = new ArrayList<>(), rotazioniPitch = new ArrayList<>();
		private final ArrayList<Float> yawFrameInMovimento = new ArrayList<>(), pitchFrameInMovimento = new ArrayList<>();
		private float yawPrima = Float.NaN, pitchPrima;
		private volatile int tick, mirino, attacchi, contatti, collisioni;
		private volatile float dannoBot;

		private MobProva(UUID id, UUID giocatore) {
			this.id = id;
			this.giocatore = giocatore;
		}

		private void rileva(Minecraft mc) {
			if (mc.level == null || mc.player == null || mc.gui.screen() != null || !mc.player.isAlive()) return;
			Entity entita = mc.level.getEntity(id);
			if (!(entita instanceof Mob mob) || !mob.isAlive()) return;
			LocalPlayer player = mc.player;
			tick++;
			if (player.getBoundingBox().inflate(0.08).intersects(mob.getBoundingBox())) contatti++;
			if (player.getBoundingBox().intersects(mob.getBoundingBox())) collisioni++;
			if (mc.hitResult instanceof EntityHitResult hit && hit.getEntity().getUUID().equals(id)) mirino++;
			float yaw = player.getYRot(), pitch = player.getXRot();
			if (Float.isFinite(yawPrima)) {
				rotazioniYaw.add(Math.abs(Mth.wrapDegrees(yaw - yawPrima)));
				rotazioniPitch.add(Math.abs(pitch - pitchPrima));
			}
			yawPrima = yaw;
			pitchPrima = pitch;
		}

		private void rilevaRotazioneFotogramma(float yaw, float pitch) {
			if (Math.abs(yaw) > 0.0001f) yawFrameInMovimento.add(Math.abs(yaw));
			if (Math.abs(pitch) > 0.0001f) pitchFrameInMovimento.add(Math.abs(pitch));
		}
	}

	private static final class Round {
		private final ServerPlayer bot;
		private final ServerPlayer avversario;
		private final EmbeddedChannel canale;
		private final int coppia;
		private final Stile stile;
		private final boolean hotbar;
		private FishingHook ultimoAmo;
		private int lanciCanna;
		private int tick;
		private int ultimoAttacco = -100;
		private int primoColpoDato = -1, primoColpoPreso = -1, tickTroppoVicino;
		private volatile boolean iniziato;
		private volatile int tickClient, senzaMenu, mirino, attacchiClient;
		private volatile Risultato risultato;
		// Usati solo sul thread del client, anche quando si produce la riga CSV.
		private final ArrayList<Float> rotazioniYaw = new ArrayList<>();
		private final ArrayList<Float> rotazioniPitch = new ArrayList<>();
		private final ArrayList<Float> variazioniYaw = new ArrayList<>(), variazioniPitch = new ArrayList<>();
		private final ArrayList<Float> yawFotogrammaInMovimento = new ArrayList<>(), pitchFotogrammaInMovimento = new ArrayList<>();
		private final ArrayList<Float> variazioniYawFotogramma = new ArrayList<>(), variazioniPitchFotogramma = new ArrayList<>();
		private float yawPrima = Float.NaN, pitchPrima;
		private float giroYawPrima = Float.NaN, giroPitchPrima;
		private float yawFotogrammaPrima = Float.NaN, pitchFotogrammaPrima;
		private int campioniFotogramma, fotogrammiInMovimento;
		private int primoMirino = -1;
		private int slotPrecedente, tickHotbar, cambiSlot, tickCanna, tickMediaDistanza, tickCannaMediaDistanza;

		Round(MinecraftServer server, UUID giocatore, int coppia, boolean hotbar) {
			this.coppia = coppia;
			this.hotbar = hotbar;
			this.stile = Stile.values()[(coppia - 1) % Stile.values().length];
			bot = server.getPlayerList().getPlayer(giocatore);
			var profilo = new GameProfile(UUID.randomUUID(), "ArenaRivale");
			var dati = CommonListenerCookie.createInitial(profilo, false);
			avversario = new ServerPlayer(server, bot.level(), profilo, dati.clientInformation());
			var connessione = new Connection(PacketFlow.SERVERBOUND);
			canale = new EmbeddedChannel(connessione);
			server.getPlayerList().placeNewPlayer(connessione, avversario, dati);
			// Il server rende invulnerabile chi non ha ancora confermato il caricamento.
			avversario.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());

			double offset = (hotbar ? 3.25 : 1.7) + 0.25 * stile.ordinal();
			prepara(bot, CENTRO - offset, 0, hotbar);
			prepara(avversario, CENTRO + offset, 180, false);
		}

		private void rilevaRotazione(Minecraft mc) {
			if (mc.gui.screen() != null || mc.player == null || !mc.player.isAlive()) {
				yawPrima = Float.NaN;
				giroYawPrima = Float.NaN;
				return;
			}
			float yaw = mc.player.getYRot(), pitch = mc.player.getXRot();
			if (Float.isFinite(yawPrima)) {
				float giroYaw = Mth.wrapDegrees(yaw - yawPrima), giroPitch = pitch - pitchPrima;
				rotazioniYaw.add(Math.abs(giroYaw));
				rotazioniPitch.add(Math.abs(giroPitch));
				if (Float.isFinite(giroYawPrima)) {
					variazioniYaw.add(Math.abs(giroYaw - giroYawPrima));
					variazioniPitch.add(Math.abs(giroPitch - giroPitchPrima));
				}
				giroYawPrima = giroYaw;
				giroPitchPrima = giroPitch;
			}
			yawPrima = yaw;
			pitchPrima = pitch;
		}

		private void rilevaRotazioneFotogramma(float yaw, float pitch) {
			float assolutoYaw = Math.abs(yaw), assolutoPitch = Math.abs(pitch);
			campioniFotogramma++;
			if (assolutoYaw > 0.0001f) yawFotogrammaInMovimento.add(assolutoYaw);
			if (assolutoPitch > 0.0001f) pitchFotogrammaInMovimento.add(assolutoPitch);
			if (assolutoYaw > 0.0001f || assolutoPitch > 0.0001f) fotogrammiInMovimento++;
			if (Float.isFinite(yawFotogrammaPrima)) {
				variazioniYawFotogramma.add(Math.abs(yaw - yawFotogrammaPrima));
				variazioniPitchFotogramma.add(Math.abs(pitch - pitchFotogrammaPrima));
			}
			yawFotogrammaPrima = yaw;
			pitchFotogrammaPrima = pitch;
		}

		private MisureFotogramma misureFotogramma() {
			return new MisureFotogramma(campioniFotogramma, fotogrammiInMovimento,
					percentile95(yawFotogrammaInMovimento), percentile95(pitchFotogrammaInMovimento),
					percentile95(variazioniYawFotogramma), percentile95(variazioniPitchFotogramma));
		}

		private void rilevaHotbar(Minecraft mc) {
			if (mc.gui.screen() != null || mc.player == null || !mc.player.isAlive()) return;
			int slot = mc.player.getInventory().getSelectedSlot();
			if (slot != slotPrecedente) cambiSlot++;
			slotPrecedente = slot;
			tickHotbar++;
			boolean canna = mc.player.getMainHandItem().is(Items.FISHING_ROD);
			if (canna) tickCanna++;
			var rivale = mc.level.getPlayerByUUID(avversario.getUUID());
			if (rivale != null) {
				double distanza = mc.player.distanceTo(rivale);
				if (distanza >= 3 && distanza < 12) {
					tickMediaDistanza++;
					if (canna) tickCannaMediaDistanza++;
				}
			}
		}

		private MisureHotbar misureHotbar() {
			return new MisureHotbar(tickHotbar, cambiSlot, tickCanna, tickMediaDistanza, tickCannaMediaDistanza, lanciCanna);
		}

		private static void prepara(ServerPlayer p, double z, float yaw, boolean hotbar) {
			p.setGameMode(GameType.SURVIVAL);
			p.removeAllEffects();
			p.stopUsingItem();
			p.setHealth((float) VITA_INIZIALE);
			p.setAbsorptionAmount(0);
			p.getFoodData().setFoodLevel(20);
			p.getFoodData().setSaturation(5);
			p.getInventory().clearContent();
			if (hotbar) {
				p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
				p.getInventory().setItem(1, new ItemStack(Items.FISHING_ROD));
			} else {
				for (int slot = 0; slot < 9; slot++) {
					p.getInventory().setItem(slot, new ItemStack(Items.IRON_SWORD));
				}
			}
			p.getInventory().setSelectedSlot(0);
			p.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(1024);
			p.teleportTo(p.level(), CENTRO, ALTEZZA, z, java.util.Set.of(), yaw, 0f, false);
			p.setDeltaMovement(Vec3.ZERO);
			p.resetAttackStrengthTicker();
		}

		void tick() {
			if (risultato != null) return;
			avversario.doTick();
			if (!iniziato) return;
			tick++;
			if (hotbar && bot.fishing != null && bot.fishing.isAlive() && bot.fishing != ultimoAmo) {
				ultimoAmo = bot.fishing;
				lanciCanna++;
			}
			if (avversario.getBoundingBox().distanceToSqr(bot.getEyePosition()) < 1.4 * 1.4) tickTroppoVicino++;
			if (!bot.isAlive()) {
				concludi("sconfitta");
				return;
			}
			if (!avversario.isAlive()) {
				concludi("vittoria");
				return;
			}
			if (tick >= TICK_LIMITE) {
				concludi("pareggio");
				return;
			}

			Vec3 versoBot = bot.position().subtract(avversario.position());
			double distanza = versoBot.horizontalDistance();
			Vec3 avanti = versoBot.multiply(1, 0, 1).normalize();
			double laterale = ((tick / 26 + coppia) % 2 == 0 ? 1 : -1) * stile.strafe;
			double passo = distanza > 2.4 ? stile.passo : 0;
			Vec3 spostamento = avanti.scale(passo).add(-avanti.z * laterale, 0, avanti.x * laterale);
			avversario.move(MoverType.SELF, spostamento);
			avversario.lookAt(EntityAnchorArgument.Anchor.EYES, bot.getEyePosition());
			if (tick - ultimoAttacco >= stile.intervallo
					&& avversario.isWithinEntityInteractionRange(bot, 0)
					&& avversario.hasLineOfSight(bot)) {
				avversario.attack(bot);
				ultimoAttacco = tick;
			}
		}

		void concludi(String esito) {
			concludi(esito, avversario.getHealth(), bot.getHealth());
		}

		void concludi(String esito, double vitaAvversario, double vitaBot) {
			risultato = new Risultato(coppia, stile, esito, tick,
					VITA_INIZIALE - vitaAvversario, VITA_INIZIALE - vitaBot, attacchiClient, mirino,
					primoColpoDato, primoColpoPreso, tickTroppoVicino);
		}

		void chiudi(MinecraftServer server) {
			if (hotbar && bot.fishing != null) bot.fishing.discard();
			server.getPlayerList().remove(avversario);
			canale.finishAndReleaseAll();
		}
	}
}
