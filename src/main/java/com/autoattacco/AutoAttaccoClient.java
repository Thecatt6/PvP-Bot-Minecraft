package com.autoattacco;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.autoattacco.mixin.KeyMappingAccessor;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * K = auto attacco semplice sui mob vicini.
 * J = registra come giochi (tasti, clic, mira, slot) per allenare il bot.
 * B = bot con rete neurale che gioca come te.
 * G (col bot acceso) = un clic e prendi tu il controllo per correggerlo, un altro clic e lo ridai al bot:
 * la correzione viene registrata.
 */
public class AutoAttaccoClient implements ClientModInitializer {

	// ===== Impostazioni: cambiale qui =====

	/** Distanza massima di attacco in blocchi (il vanilla usa 3.0). */
	private static final double PORTATA = 3.0;

	/** Attacca solo a ricarica piena (1.0 = colpi a danno pieno). Metti 0.0 per spammare. */
	private static final float RICARICA_MINIMA = 1.0f;

	/** Non attacca i mob con un nome (targhetta). */
	private static final boolean RISPARMIA_MOB_CON_NOME = true;

	/** Non attacca villager e mercanti ambulanti. */
	private static final boolean RISPARMIA_VILLAGER = true;

	// =======================================

	public static final Logger LOG = LoggerFactory.getLogger("autoattacco");

	private static boolean attivo = false;
	private static KeyMapping tastoToggle;
	private static KeyMapping tastoRegistra;
	static KeyMapping tastoDuello;
	private static KeyMapping tastoBot;
	private static KeyMapping tastoPrendoIo;
	private static KeyMapping tastoMenu;

	/** true dopo un clic su G, fino al clic successivo (correzione: giochi tu al posto del bot). */
	private static boolean prendoIo = false;

	/** true mentre stai correggendo il bot (G cliccato una volta; un altro clic e ridai il controllo al bot). */
	public static boolean prendoIoPremuto() {
		return prendoIo;
	}

	/** Questi comandi del bot vengono consumati a fine tick. Hanno già la precedenza sul prossimo clic. */
	static boolean cambioControlloInAttesa() {
		return clicPremuto(tastoPrendoIo) || clicPremuto(tastoBot) || clicPremuto(tastoToggle)
				|| clicPremuto(tastoRegistra) || clicPremuto(tastoMenu);
	}

	static boolean clicPremuto(KeyMapping tasto) {
		return tasto != null && ((KeyMappingAccessor) tasto).autoattacco$getClickCount() > 0;
	}

	/** Chiude la modalità correzione (es. quando muori): il bot riprende da solo. */
	public static void smettiDiCorreggere() {
		prendoIo = false;
	}

	@Override
	public void onInitializeClient() {
		KeyMapping.Category categoria = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath("autoattacco", "main"));

		tastoToggle = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.toggle", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, categoria));
		tastoDuello = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.duello", InputConstants.Type.KEYBOARD, InputConstants.KEY_U, categoria));
		tastoRegistra = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.registra", InputConstants.Type.KEYBOARD, InputConstants.KEY_J, categoria));
		tastoBot = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.bot", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, categoria));
		tastoPrendoIo = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.prendo_io", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, categoria));
		tastoMenu = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autoattacco.menu", InputConstants.Type.KEYBOARD, InputConstants.KEY_RSHIFT, categoria));

		// Ogni volta che colpisci un'entità (tu o il bot)
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
			if (level.isClientSide()) {
				BotNeurale.colpoDato(entity instanceof Player);
				if (Registratore.attivo()) {
					// In che punto lo hai colpito (0 = piedi, 1 = testa)
					float altezza = -1;
					if (Minecraft.getInstance().hitResult instanceof EntityHitResult ehr && ehr.getEntity() == entity) {
						AABB box = entity.getBoundingBox();
						altezza = (float) Mth.clamp((ehr.getLocation().y - box.minY) / Math.max(0.1, box.getYsize()), 0, 1);
					}
					Registratore.segnaColpo(entity instanceof Player, altezza);
				}
			}
			return InteractionResult.PASS;
		});

		// All'inizio di ogni tick, prima che Minecraft li usi: conta i clic premuti (CPS esatti)
		ClientTickEvents.START_CLIENT_TICK.register(mc -> {
			if (Registratore.attivo() && mc.player != null) {
				int sx = ((KeyMappingAccessor) mc.options.keyAttack).autoattacco$getClickCount();
				int dx = ((KeyMappingAccessor) mc.options.keyUse).autoattacco$getClickCount();
				int butta = ((KeyMappingAccessor) mc.options.keyDrop).autoattacco$getClickCount();
				Registratore.aggiungiClic(sx, dx, butta);
			} else if (BotNeurale.attivo() && BotNeurale.presoIo() && mc.player != null) {
				BotNeurale.aggiungiClic(
						((KeyMappingAccessor) mc.options.keyAttack).autoattacco$getClickCount(),
						((KeyMappingAccessor) mc.options.keyUse).autoattacco$getClickCount(),
						((KeyMappingAccessor) mc.options.keyDrop).autoattacco$getClickCount());
			}
		});

		// Blocco di sicurezza: col bot acceso, nessun attacco a chi non è un bersaglio permesso
		ClientPreAttackCallback.EVENT.register((mc, player, clickCount) -> BotNeurale.deveAnnullareAttacco(mc));

		CombattimentoClassico.registra();
		EffettiBot.registra();
		ClientTickEvents.END_CLIENT_TICK.register(EffettiBot::tick);
		ClientTickEvents.END_CLIENT_TICK.register(AutoAttaccoClient::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			Registratore.ferma();
			RegistroDuello.ferma();
			RegistroBot.chiudi();
		});
	}

	/** Accende o spegne il bot (tasto B o menu). */
	public static void alternaBot(Minecraft mc) {
		LocalPlayer player = mc.player;
		if (player == null) return;
		if (BotNeurale.attivo()) {
			BotNeurale.ferma(mc);
			messaggio(player, "§cBot: OFF");
		} else {
			if (Registratore.attivo()) Registratore.ferma();
			attivo = false;
			messaggio(player, BotNeurale.avvia(mc));
		}
	}

	private static void messaggio(LocalPlayer player, String testo) {
		player.sendOverlayMessage(Component.literal(testo));
	}

	private static void tick(Minecraft mc) {
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null || mc.gameMode == null) {
			// Uscito dal mondo: chiude tutto
			RegistroDuello.ferma();
			if (Registratore.attivo()) Registratore.ferma();
			if (BotNeurale.attivo()) BotNeurale.ferma(mc);
			return;
		}

		// J: registra come giochi
		while (tastoRegistra.consumeClick()) {
			if (Registratore.attivo()) {
				Registratore.ferma();
				messaggio(player, "§eRegistrazione salvata: " + Registratore.righe() + " tick ("
						+ Registratore.righe() / 20 / 60 + " min)");
			} else {
				if (BotNeurale.attivo()) BotNeurale.ferma(mc);
				attivo = false;
				try {
					String nome = Registratore.avvia();
					messaggio(player, "§cREC §f- registro come giochi (" + nome + ")");
				} catch (IOException e) {
					LOG.error("Impossibile avviare la registrazione", e);
					messaggio(player, "§cErrore: " + e.getMessage());
				}
			}
		}

		// B: bot che gioca come te
		while (tastoBot.consumeClick()) alternaBot(mc);

		// Shift destro: schermata del bot (acceso/spento, modalità, combattimento, tutte le regole ottimali)
		while (tastoMenu.consumeClick()) {
			if (mc.gui.screen() == null) mc.gui.setScreen(new SchermataBot());
		}

		// K: auto attacco semplice
		while (tastoToggle.consumeClick()) {
			attivo = !attivo;
			if (attivo) {
				if (Registratore.attivo()) Registratore.ferma();
				if (BotNeurale.attivo()) BotNeurale.ferma(mc);
			}
			messaggio(player, attivo ? "§aAuto attacco: ON" : "§cAuto attacco: OFF");
		}

		// G: un clic prendi tu il controllo, un altro clic lo ridai al bot (solo col bot acceso)
		while (tastoPrendoIo.consumeClick()) {
			prendoIo = BotNeurale.attivo() && !prendoIo;
		}
		if (!BotNeurale.attivo()) prendoIo = false;

		if (Registratore.attivo()) Registratore.tick(mc);
		if (BotNeurale.attivo()) BotNeurale.tick(mc);
		while (tastoDuello.consumeClick()) RegistroDuello.alterna(mc);
		RegistroDuello.tick(mc);

		if (!attivo) return;
		if (mc.gui.screen() != null) return;              // niente attacchi con inventario/menu aperti
		if (!player.isAlive() || player.isSpectator()) return;
		if (player.isUsingItem()) return;           // non interrompe scudo, cibo, arco...
		if (player.getAttackStrengthScale(0.0f) < RICARICA_MINIMA) return;

		Vec3 occhi = player.getEyePosition();
		AABB areaRicerca = player.getBoundingBox().inflate(PORTATA + 1.0);
		double portataQuadra = PORTATA * PORTATA;

		List<Mob> candidati = mc.level.getEntitiesOfClass(Mob.class, areaRicerca, mob ->
				isBersaglioValido(mob)
						&& mob.getBoundingBox().distanceToSqr(occhi) <= portataQuadra
						&& player.hasLineOfSight(mob));

		candidati.stream()
				.min(Comparator.comparingDouble(mob -> mob.getBoundingBox().distanceToSqr(occhi)))
				.ifPresent(bersaglio -> {
					mc.gameMode.attack(player, bersaglio);
					player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
				});
	}

	static boolean isBersaglioValido(Mob mob) {
		if (!mob.isAlive() || mob.isDeadOrDying() || mob.isInvulnerable()) return false;

		// Mai i tuoi animali addomesticati (lupi, gatti, pappagalli, cavalli...)
		if (mob instanceof OwnableEntity animale && animale.getOwnerReference() != null) return false;

		if (RISPARMIA_MOB_CON_NOME && mob.hasCustomName()) return false;

		if (RISPARMIA_VILLAGER) {
			EntityType<?> tipo = mob.getType();
			if (tipo == EntityTypes.VILLAGER || tipo == EntityTypes.WANDERING_TRADER) return false;
		}

		return true;
	}
}
