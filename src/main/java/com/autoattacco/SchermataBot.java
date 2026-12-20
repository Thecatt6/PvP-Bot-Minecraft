package com.autoattacco;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Schermata del bot (shift destro): pannelli scuri, schede a sinistra, il tuo personaggio al centro e le
 * impostazioni a destra. Ogni modifica viene salvata subito in regole_ottimali.properties (vedi ConfigRegole).
 *
 * Comandi: clic sulle frecce per cambiare un numero (shift + clic = 5 passi), oppure rotella sopra il valore;
 * clic su un interruttore per accenderlo o spegnerlo; clic su una casella per scriverci (Invio conferma,
 * Esc annulla); rotella sul resto per scorrere.
 */
public class SchermataBot extends Screen {
	// Colori (ARGB)
	private static final int VELO = 0xB0000000;
	private static final int SFONDO = 0xF20C0E10;
	private static final int PANNELLO = 0xFF14171A;
	private static final int BORDO = 0xFF23282D;
	private static final int SCATOLA = 0xFF0E1013;
	private static final int SCATOLA_SOPRA = 0xFF181C20;
	private static final int TESTO = 0xFFE9ECEF;
	private static final int TESTO_RIGA = 0xFFC9CED3;
	private static final int GRIGIO = 0xFF9BA7B1;
	private static final int GRIGIO_SCURO = 0xFF3A4046;
	private static final int ACCENTO = 0xFF21C39F;
	private static final int ACCENTO_FONDO = 0xFF14302A;
	private static final int ARANCIO = 0xFFD49A48;

	private static final String[] DESCRIZIONI = {
			"Modalità, comandi ed effetti.",
			"Movimento e correzioni della visuale.",
			"Quando cliccare, W-tap, S-tap e jump reset.",
			"Spada, ascia e scudo nel combattimento moderno.",
			"Movimento laterale e counter strafe, a caso.",
			"Portata, spaziatura e inseguimento.",
			"Quando lanciare e ritirare la canna.",
			"Mele d'oro, cibo e zuppe.",
			"Reazioni, percezione, fasi ed errori da umano."};

	private static final ItemStack[] ICONE = {
			new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.BOW), new ItemStack(Items.IRON_SWORD), new ItemStack(Items.SHIELD),
			new ItemStack(Items.FEATHER),
			new ItemStack(Items.SPYGLASS), new ItemStack(Items.FISHING_ROD), new ItemStack(Items.GOLDEN_APPLE),
			new ItemStack(Items.PLAYER_HEAD)};

	/** Scheda aperta (resta quella anche se chiudi e riapri). */
	private static int scheda = 0;

	private boolean avanzate;
	private double scorrimento = 0, scorrimentoMax = 0;
	private ConfigRegole.Voce campo = null;   // casella in cui stai scrivendo
	private String testoCampo = "";
	private String errore = null;
	private long erroreFino = 0;
	// Clic: arrivano da mouseClicked e, se Minecraft (o un'altra mod) non lo chiama, dal tasto sinistro letto a
	// ogni fotogramma. Ogni pressione del tasto vale un solo clic, da qualunque parte arrivi.
	private boolean sinistroPrima = false;
	private boolean pressioneGestita = false;
	private static java.lang.reflect.Method glfwTasto;

	/** Zone cliccabili del fotogramma appena disegnato (l'ultima aggiunta vince). */
	private final List<Zona> zone = new ArrayList<>();

	private record Zona(int x, int y, int w, int h, String descrizione, Consumer<Boolean> clic, IntConsumer rotella,
			boolean apreCampo) {
		boolean dentro(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	public SchermataBot() {
		super(Component.literal("Bot"));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float pt) {
		g.fill(0, 0, this.width, this.height, VELO);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float pt) {
		super.extractRenderState(g, mx, my, pt);
		zone.clear();
		ConfigRegole.assicura();
		Minecraft mc = Minecraft.getInstance();

		int larg = Math.min(this.width - 16, 610);
		int alt = Math.min(this.height - 16, 340);
		int x0 = (this.width - larg) / 2, y0 = (this.height - alt) / 2;
		rett(g, x0, y0, larg, alt, SFONDO);
		g.outline(x0, y0, larg, alt, BORDO);

		// ===== Schede (a sinistra) =====
		int sx = x0 + 6, sy = y0 + 6, sw = larg < 365 ? 82 : 102, sh = alt - 12;
		rett(g, sx, sy, sw, sh, PANNELLO);
		int passoSchede = Math.min(30, (sh - 8) / ConfigRegole.CATEGORIE.size());
		for (int i = 0; i < ConfigRegole.CATEGORIE.size(); i++) {
			int tx = sx + 4, ty = sy + 4 + i * passoSchede, h = passoSchede - 1;
			boolean scelta = i == scheda;
			boolean sopra = mx >= tx && mx < tx + sw - 8 && my >= ty && my < ty + h;
			String nome = ConfigRegole.CATEGORIE.get(i);
			if (scelta || sopra) rett(g, tx, ty, sw - 8, h, scelta ? ACCENTO_FONDO : SCATOLA_SOPRA);
			if (scelta) g.fill(tx, ty, tx + 2, ty + h, ACCENTO);
			if (h >= 17) g.item(ICONE[i], tx + 4, ty + (h - 16) / 2);
			g.text(this.font, nome, tx + (h >= 17 ? 23 : 5), ty + (h - 8) / 2, scelta ? ACCENTO : TESTO_RIGA, false);
			final int n = i;
			zone.add(new Zona(tx, ty, sw - 8, h, nome + " · " + DESCRIZIONI[i],
					shift -> apriScheda(n), null, false));
		}

		// ===== Anteprima del personaggio (al centro) =====
		boolean acceso = BotNeurale.attivo();
		int px = sx + sw + 6, py = sy, pw = larg >= 550 ? 148 : 0, ph = sh;
		if (pw > 0) {
			rett(g, px, py, pw, ph, PANNELLO);
			spaziato(g, "AUTOATTACCO", px + 9, py + 9, GRIGIO);
			String stato = acceso ? "ACCESO" : "SPENTO";
			spaziato(g, stato, px + pw - 9 - larghezzaSpaziata(stato), py + 9, acceso ? ACCENTO : GRIGIO);
			int cx = px + pw / 2, cy = py + ph - 26;
			ellisse(g, cx, cy, pw * 0.40, pw * 0.40 * 0.24, 0x5521C39F);
			ellisse(g, cx, cy, pw * 0.30, pw * 0.30 * 0.24, 0x3321C39F);
			// fase di gioco (scheda Umano), sotto il personaggio
			String faseBot = RegoleOttimali.faseTesto();
			if (acceso && faseBot != null && (Impostazioni.soloRegole() || Impostazioni.mista())) {
				int coloreFase = RegoleOttimali.fase() == 1 ? ARANCIO : RegoleOttimali.fase() == 2 ? 0xFF6FA8DC : GRIGIO;
				spaziato(g, faseBot, cx - larghezzaSpaziata(faseBot) / 2, py + ph - 13, coloreFase);
			}
			if (mc.player != null) {
				int alto = py + 26, basso = cy + 4;
				int scala = Math.max(20, (int) ((basso - alto) * 0.42));
				InventoryScreen.extractEntityInInventoryFollowsMouse(g, px + 6, alto, px + pw - 6, basso, scala, 0.0625f,
						mx, my, mc.player);
			}
		}

		// ===== Impostazioni (a destra) =====
		int ix0 = px + (pw > 0 ? pw + 6 : 0), iy0 = sy, iw0 = x0 + larg - 6 - ix0, ih0 = sh;
		rett(g, ix0, iy0, iw0, ih0, PANNELLO);
		int ix = ix0 + 12, iw = iw0 - 24;
		String categoria = ConfigRegole.CATEGORIE.get(scheda);
		spaziato(g, acceso ? "BOT ACCESO" : "BOT SPENTO", ix, iy0 + 9, GRIGIO);

		// Titolo grande + etichetta
		Component titolo = Component.literal(categoria).withStyle(ChatFormatting.BOLD);
		g.pose().pushMatrix();
		g.pose().translate(ix, iy0 + 22);
		g.pose().scale(2f, 2f);
		g.text(this.font, titolo, 0, 0, TESTO, false);
		g.pose().popMatrix();
		boolean moderno = !Impostazioni.combattimento18();
		if (this.font.width(titolo) * 2 + 95 <= iw) spaziato(g, moderno ? "MODERNO" : "1.8", ix + this.font.width(titolo) * 2 + 8, iy0 + 28, ARANCIO);

		// Interruttore del bot
		int bx = ix + iw - 26, by = iy0 + 26;
		interruttore(g, bx, by, acceso, mx, my);
		zone.add(new Zona(bx - 2, by - 3, 30, 18, "Accende o spegne il bot (come il tasto B).",
				shift -> AutoAttaccoClient.alternaBot(mc), null, false));

		String dettaglio = DESCRIZIONI[scheda];
		if (categoria.equals("Mira")) {
			dettaglio = (ConfigRegole.AIUTI_MIRA ? "Aiuti ON" : "Aiuti OFF") + " · " + BotNeurale.statoMira();
		}
		g.text(this.font, this.font.plainSubstrByWidth(dettaglio, iw), ix, iy0 + 46, GRIGIO, false);
		g.fill(ix, iy0 + 59, ix + iw, iy0 + 60, BORDO);

		// Righe (scorrono)
		int listaSu = iy0 + 63, listaGiu = iy0 + ih0 - 30;
		int y = listaSu + 4 - (int) scorrimento;
		g.enableScissor(ix0, listaSu, ix0 + iw0, listaGiu);
		int primaZona = zone.size();
		if (scheda == 0) {
			y = rigaSelettore(g, ix, y, iw, "Modalità", Impostazioni.soloRegole() ? "Regole ottimali" : Impostazioni.modalita().nome,
					"Rete + regole: la rete gioca, le tue regole di stile vicino all'avversario. Solo rete: tutto la rete. "
							+ "Regole ottimali: le regole fanno tutto, la rete solo la mira. Rete + ottimali: media fra le due (Somiglianza).",
					verso -> Impostazioni.cambiaModalita(verso), mx, my);
			y = rigaSelettore(g, ix, y, iw, "Combattimento", Impostazioni.combattimento18() ? "1.8 (raffica)" : "Moderno",
					"1.8: regole 1.8.9 (nessuna ricarica, hit select, canna, zuppe). Moderno: regole 1.9-1.21 (ricarica, critici, ascia e scudo: scheda Moderno).",
					verso -> Impostazioni.cambiaCombattimento(), mx, my);
		}
		for (ConfigRegole.Voce v : ConfigRegole.voci(categoria)) {
			String chiave = v.chiave();
			// Le quattro chiavi storiche restano nel file per compatibilità, ma il modello non le legge.
			if (chiave.startsWith("deriva_") || chiave.equals("giro_sbagliato_max")) continue;
			if (chiave.equals("guadagno_mira")) {
				boolean attivo = ConfigRegole.AIUTI_MIRA && Impostazioni.modalita() != Impostazioni.Modalita.SOLO_RETE
						&& (ConfigRegole.aggancioMira() > 0 || (ConfigRegole.usaReteMira(true)
						&& !ConfigRegole.miraLibera() && ConfigRegole.aggancioReteMira() > 0));
				if (!attivo) {
					g.text(this.font, "Parametri avanzati · aggancio OFF", ix, y + 6, GRIGIO, false);
					y += 22;
					break;
				}
				g.text(this.font, avanzate ? "−  Parametri avanzati" : "+  Parametri avanzati", ix, y + 6, ACCENTO, false);
				zone.add(new Zona(ix, y, iw, 21, "Guadagno, reazione e rumore dell'aggancio",
						shift -> avanzate = !avanzate, null, false));
				y += 22;
				if (!avanzate) break;
			}
			String gruppo = switch (chiave) {
				case "aiuti_mira" -> "MOVIMENTO";
				case "usa_rete_mira" -> "RETE DEDICATA";
				case "aggancio_rete_mira" -> "AGGANCIO";
				case "rete_mira_sempre" -> "ALTRE OPZIONI";
				case "gioca_con_menu" -> "INTERFACCIA";
				case "usa_strafe" -> "TECNICHE";
				default -> null;
			};
			if (gruppo != null) {
				spaziato(g, gruppo, ix, y + 5, ACCENTO);
				y += 18;
			}
			String motivo = inattiva(chiave);
			if (motivo == null) y = riga(g, ix, y, iw, v, mx, my);
			else {
				g.text(this.font, this.font.plainSubstrByWidth(v.nome(), iw - this.font.width(motivo) - 8), ix, y + 5, GRIGIO, false);
				g.text(this.font, motivo, ix + iw - this.font.width(motivo), y + 5, ARANCIO, false);
				zone.add(new Zona(ix, y, iw, 20, v.nome() + " · " + motivo, null, null, false));
				y += 22;
			}
		}
		g.disableScissor();
		// le zone fuori dalla parte visibile non si cliccano
		for (int k = zone.size() - 1; k >= primaZona; k--) {
			Zona z = zone.get(k);
			int su = Math.max(listaSu, z.y()), giu = Math.min(listaGiu, z.y() + z.h());
			if (giu <= su) zone.remove(k);
			else if (su != z.y() || giu - su != z.h())
				zone.set(k, new Zona(z.x(), su, z.w(), giu - su, z.descrizione(), z.clic(), z.rotella(), z.apreCampo()));
		}
		double contenuto = y + scorrimento - listaSu + 4;
		scorrimentoMax = Math.max(0, contenuto - (listaGiu - listaSu));
		scorrimento = Math.min(scorrimento, scorrimentoMax);
		if (scorrimentoMax > 0) {
			// barra di scorrimento
			int altBarra = listaGiu - listaSu;
			int lungh = Math.max(12, (int) (altBarra * altBarra / (contenuto)));
			int pos = listaSu + (int) ((altBarra - lungh) * (scorrimento / scorrimentoMax));
			g.fill(ix0 + iw0 - 4, pos, ix0 + iw0 - 2, pos + lungh, GRIGIO_SCURO);
		}

		// Fondo: spiegazione della riga sotto il mouse e "Ripristina"
		g.fill(ix, listaGiu, ix + iw, listaGiu + 1, BORDO);
		String ripristina = "Ripristina";
		int rw = this.font.width(ripristina);
		int rx = ix + iw - rw, ry = listaGiu + 10;
		boolean sopraRip = mx >= rx - 4 && mx < rx + rw + 4 && my >= ry - 4 && my < ry + 13;
		g.text(this.font, ripristina, rx, ry, sopraRip ? TESTO : TESTO_RIGA, false);
		zone.add(new Zona(rx - 4, ry - 4, rw + 8, 17, "Rimette i valori di base di questa scheda.",
				shift -> ConfigRegole.ripristina(categoria), null, false));

		String testoFondo = null;
		int coloreFondo = GRIGIO;
		if (errore != null && System.currentTimeMillis() < erroreFino) {
			testoFondo = errore;
			coloreFondo = 0xFFE06C6C;
		} else {
			for (int k = zone.size() - 1; k >= 0; k--) {
				if (zone.get(k).dentro(mx, my) && zone.get(k).descrizione() != null) {
					testoFondo = zone.get(k).descrizione();
					break;
				}
			}
		}
		if (testoFondo != null) {
			String corto = this.font.plainSubstrByWidth(testoFondo, iw - rw - 12);
			if (corto.length() < testoFondo.length()) corto = this.font.plainSubstrByWidth(testoFondo, iw - rw - 20) + "...";
			g.text(this.font, corto, ix, ry, coloreFondo, false);
		}

		// Clic letto direttamente dal mouse (se mouseClicked non è arrivato per questa pressione)
		boolean sinistro = tastoSinistroGiu(mc);
		if (sinistro && !sinistroPrima && !pressioneGestita) {
			pressioneGestita = true;
			gestisciClic(mx, my, InputConstants.isKeyDown(InputConstants.KEY_LSHIFT), "mouse");
		}
		if (!sinistro) pressioneGestita = false;
		sinistroPrima = sinistro;
	}

	// ===== Righe =====

	/** Una riga con il nome a sinistra e il controllo giusto a destra. @return la y della riga dopo */
	private String inattiva(String k) {
		boolean solo = Impostazioni.modalita() == Impostazioni.Modalita.SOLO_RETE;
		boolean dedicata = ConfigRegole.usaReteMira(!solo);
		return switch (k) {
			case "somiglianza" -> Impostazioni.mista() ? null : "Solo Rete + ottimali";
			case "variabilita_mira", "mira_libera", "rete_mira_mob" -> dedicata ? null : "Dedicata OFF";
			case "aggancio_rete_mira", "aggancio_mira", "mira_apertura" -> {
				if (!ConfigRegole.AIUTI_MIRA) yield "Aiuti OFF";
				if (solo) yield "Solo rete";
				if (k.equals("aggancio_rete_mira")) {
					if (!dedicata) yield "Dedicata OFF";
					if (ConfigRegole.miraLibera()) yield "Dedicata libera";
				}
				if (k.equals("mira_apertura") && (!Impostazioni.combattimento18()
						|| !(Impostazioni.mista() || Impostazioni.soloRegole())
						|| !CombattimentoClassico.mondoPrivato(Minecraft.getInstance()))) yield "Solo 1.8 privata";
				yield null;
			}
			default -> null;
		};
	}

	private int riga(GuiGraphicsExtractor g, int x, int y, int w, ConfigRegole.Voce v, int mx, int my) {
		String valore = ConfigRegole.valore(v);
		String descr = v.spiegazione() + " (base: " + mostra(v, ConfigRegole.base(v)) + ")";
		switch (v.tipo()) {
			case SI_NO -> {
				boolean on = Boolean.parseBoolean(valore);
				g.text(this.font, v.nome(), x, y + 5, TESTO_RIGA, false);
				int tx = x + w - 26;
				interruttore(g, tx, y + 3, on, mx, my);
				zone.add(new Zona(x, y, w, 20, descr, shift -> cambia(v, Boolean.toString(!on)), null, false));
				return y + 22;
			}
			case LISTA -> {
				g.text(this.font, v.nome(), x, y + 3, TESTO_RIGA, false);
				int cy = y + 14;
				boolean attivo = campo == v;
				boolean sopra = mx >= x && mx < x + w && my >= cy && my < cy + 18;
				rett(g, x, cy, w, 18, attivo || sopra ? SCATOLA_SOPRA : SCATOLA);
				if (attivo) g.outline(x, cy, w, 18, ACCENTO);
				String testo = attivo ? testoCampo : valore;
				if (attivo && (System.currentTimeMillis() / 500) % 2 == 0) testo += "_";
				if (testo.isEmpty()) g.text(this.font, "Scrivi qui...", x + 7, cy + 5, GRIGIO, false);
				else g.text(this.font, this.font.plainSubstrByWidth(testo, w - 14), x + 7, cy + 5, attivo ? TESTO : TESTO_RIGA, false);
				zone.add(new Zona(x, y, w, 34, descr + " - numeri separati da virgole, estratti a caso", null, null, false));
				zone.add(new Zona(x, cy, w, 18, descr + " - numeri separati da virgole, estratti a caso",
						shift -> apriCampo(v), null, true));
				return y + 38;
			}
			default -> {
				return rigaSelettore(g, x, y, w, v.nome(), mostra(v, valore), descr,
						verso -> passo(v, verso, false), mx, my, v);
			}
		}
	}

	private int rigaSelettore(GuiGraphicsExtractor g, int x, int y, int w, String nome, String valore, String descr,
			IntConsumer cambia, int mx, int my) {
		return rigaSelettore(g, x, y, w, nome, valore, descr, cambia, mx, my, null);
	}

	/** Riga con il selettore "‹ valore ›". Le frecce cambiano il valore, shift + clic di 5 passi. */
	private int rigaSelettore(GuiGraphicsExtractor g, int x, int y, int w, String nome, String valore, String descr,
			IntConsumer cambia, int mx, int my, ConfigRegole.Voce v) {
		int sw = v == null ? Math.min(140, Math.max(108, w / 2)) : Math.min(105, Math.max(65, w / 3));
		int sx = x + w - sw, sy = y + 1;
		g.text(this.font, this.font.plainSubstrByWidth(nome, w - sw - 6), x, y + 6, TESTO_RIGA, false);
		boolean sopra = mx >= sx && mx < sx + sw && my >= sy && my < sy + 18;
		rett(g, sx, sy, sw, 18, sopra ? SCATOLA_SOPRA : SCATOLA);
		boolean sopraSx = sopra && mx < sx + 16, sopraDx = sopra && mx >= sx + sw - 16;
		g.text(this.font, "<", sx + 6, sy + 5, sopraSx ? TESTO : GRIGIO, false);
		g.text(this.font, ">", sx + sw - 6 - this.font.width(">"), sy + 5, sopraDx ? TESTO : GRIGIO, false);
		String mostrato = this.font.plainSubstrByWidth(valore, sw - 30);
		g.centeredText(this.font, Component.literal(mostrato).withStyle(ChatFormatting.BOLD), sx + sw / 2, sy + 5, TESTO);
		// clic sul nome = valore successivo; clic sulla metà sinistra del riquadro = precedente, destra = successivo
		zone.add(new Zona(x, y, w, 20, descr, shift -> ripeti(cambia, 1, shift && v != null), verso -> cambia.accept(verso), false));
		zone.add(new Zona(sx, sy, sw / 2, 18, descr,
				shift -> ripeti(cambia, -1, shift && v != null), verso -> cambia.accept(verso), false));
		zone.add(new Zona(sx + sw / 2, sy, sw - sw / 2, 18, descr,
				shift -> ripeti(cambia, 1, shift && v != null), verso -> cambia.accept(verso), false));
		return y + 22;
	}

	private static void ripeti(IntConsumer cambia, int verso, boolean cinque) {
		for (int k = 0; k < (cinque ? 5 : 1); k++) cambia.accept(verso);
	}

	// ===== Valori =====

	/** Come mostrare un valore: percentuali per le probabilità, numeri senza zeri inutili. */
	private static String mostra(ConfigRegole.Voce v, String valore) {
		try {
			return switch (v.tipo()) {
				case PROB -> Math.round(Double.parseDouble(valore) * 100) + "%";
				case DECIMALE -> senzaZeri(Double.parseDouble(valore));
				case SI_NO -> Boolean.parseBoolean(valore) ? "sì" : "no";
				default -> valore;
			};
		} catch (RuntimeException e) {
			return valore;
		}
	}

	private static String senzaZeri(double x) {
		String t = String.format(Locale.ROOT, "%.2f", x);
		if (t.contains(".")) t = t.replaceAll("0+$", "").replaceAll("\\.$", "");
		return t;
	}

	/** Un passo in su o in giù con le frecce o la rotella. */
	private void passo(ConfigRegole.Voce v, int verso, boolean cinque) {
		double x;
		try {
			x = Double.parseDouble(ConfigRegole.valore(v));
		} catch (NumberFormatException e) {
			return;
		}
		double p = v.passo() > 0 ? v.passo() : 1;
		x = Math.round((x + verso * p * (cinque ? 5 : 1)) / p) * p;
		x = Math.max(0, x);
		if (v.tipo() == ConfigRegole.Tipo.PROB) x = Math.min(1, x);
		String nuovo = v.tipo() == ConfigRegole.Tipo.INTERO ? Long.toString(Math.round(x))
				: String.format(Locale.ROOT, "%.4f", x);
		cambia(v, nuovo);
	}

	private void cambia(ConfigRegole.Voce v, String valore) {
		if (!ConfigRegole.imposta(v, valore)) {
			errore = "Valore non valido per " + v.nome() + ": " + valore;
			erroreFino = System.currentTimeMillis() + 3000;
		}
	}

	// ===== Caselle di testo =====

	private void apriCampo(ConfigRegole.Voce v) {
		if (campo == v) return;
		chiudiCampo(true);
		campo = v;
		testoCampo = ConfigRegole.valore(v);
	}

	private void chiudiCampo(boolean conferma) {
		if (campo == null) return;
		ConfigRegole.Voce v = campo;
		campo = null;
		if (conferma && !testoCampo.equals(ConfigRegole.valore(v))) cambia(v, testoCampo);
	}

	private void apriScheda(int n) {
		chiudiCampo(true);
		scheda = n;
		scorrimento = 0;
	}

	// ===== Input =====

	/** Tasto del mouse (sinistro o destro) premuto adesso, letto da GLFW (non dipende da come il gioco passa i clic). */
	private static boolean tastoSinistroGiu(Minecraft mc) {
		try {
			if (glfwTasto == null) {
				glfwTasto = Class.forName("org.lwjgl.glfw.GLFW").getMethod("glfwGetMouseButton", long.class, int.class);
			}
			long finestra = mc.getWindow().handle();
			return ((Integer) glfwTasto.invoke(null, finestra, 0)) == 1 || ((Integer) glfwTasto.invoke(null, finestra, 1)) == 1;
		} catch (Throwable t) {
			return mc.mouseHandler.isLeftPressed();
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doppio) {
		// Tasto 0 o 1: su alcuni PC (tasti del mouse scambiati in Windows o dal programma del mouse) il clic
		// normale arriva come tasto 1. Valgono tutti e due.
		if (e.button() == 0 || e.button() == 1) {
			if (pressioneGestita) return true; // questa pressione è già stata gestita
			pressioneGestita = true;
			if (gestisciClic(e.x(), e.y(), e.hasShiftDown(), "evento")) return true;
		}
		return super.mouseClicked(e, doppio);
	}

	/** Esegue il controllo sotto il mouse. @return true se c'era qualcosa da cliccare */
	private boolean gestisciClic(double x, double y, boolean shift, String da) {
		for (int k = zone.size() - 1; k >= 0; k--) {
			Zona z = zone.get(k);
			if (z.clic() != null && z.dentro(x, y)) {
				if (!z.apreCampo()) chiudiCampo(true);
				z.clic().accept(shift);
				AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
				return true;
			}
		}
		chiudiCampo(true);
		return false;
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		int verso = sy > 0 ? 1 : sy < 0 ? -1 : 0;
		if (verso == 0) return false;
		for (int k = zone.size() - 1; k >= 0; k--) {
			Zona z = zone.get(k);
			if (z.rotella() != null && z.dentro(mx, my) && z.clic() != null) {
				z.rotella().accept(verso);
				return true;
			}
		}
		scorrimento = Math.max(0, Math.min(scorrimentoMax, scorrimento - sy * 14));
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (campo != null) {
			int k = e.key();
			if (k == InputConstants.KEY_BACKSPACE) {
				if (!testoCampo.isEmpty()) testoCampo = testoCampo.substring(0, testoCampo.length() - 1);
			} else if (k == InputConstants.KEY_RETURN || k == InputConstants.KEY_NUMPADENTER || k == InputConstants.KEY_TAB) {
				chiudiCampo(true);
			} else if (k == InputConstants.KEY_ESCAPE) {
				chiudiCampo(false);
			} else {
				// Cifre, virgola e spazio presi direttamente dal tasto: su alcune configurazioni il carattere
				// (charTyped) non arriva alla schermata e si poteva solo cancellare
				String c = carattere(e);
				if (c != null && testoCampo.length() < 60) testoCampo += c;
			}
			return true; // mentre scrivi, i tasti non fanno altro (niente E che chiude, niente movimenti)
		}
		return super.keyPressed(e);
	}

	/**
	 * Il carattere di un tasto per le caselle (cifre, virgola, punto, meno, spazio), o null.
	 * Dalla 26.x Minecraft usa SDL: key() è il tasto fisico (scancode, es. "1" = 30) e keycode() il carattere secondo
	 * la tastiera (es. '1' = 49). Prima si leggevano i numeri di GLFW da key(), che ora sono altri: per questo si
	 * poteva solo cancellare. I caratteri (charTyped) non arrivano perché la schermata non usa una casella di testo
	 * di Minecraft.
	 */
	private static String carattere(KeyEvent e) {
		int kc = e.keycode();
		if (kc >= '0' && kc <= '9') return String.valueOf((char) kc);
		if (kc == ',' || kc == '.' || kc == '-' || kc == ' ') return String.valueOf((char) kc);
		int sc = e.key();
		if (sc >= InputConstants.KEY_NUMPAD1 && sc <= InputConstants.KEY_NUMPAD9) return String.valueOf((char) ('1' + sc - InputConstants.KEY_NUMPAD1));
		if (sc == InputConstants.KEY_NUMPAD0) return "0";
		if (sc == 99) return ".";  // punto del tastierino
		if (sc == 86) return "-";  // meno del tastierino
		if (sc == InputConstants.KEY_NUMPADCOMMA) return ",";
		// riga dei numeri su tastiere dove serve il maiuscolo per le cifre (es. francese)
		if (sc >= InputConstants.KEY_1 && sc <= InputConstants.KEY_9) return String.valueOf((char) ('1' + sc - InputConstants.KEY_1));
		if (sc == InputConstants.KEY_0) return "0";
		return null;
	}

	@Override
	public boolean charTyped(CharacterEvent e) {
		// i caratteri li prende keyPressed (sopra): qui solo per non farli finire altrove
		if (campo != null) return true;
		return super.charTyped(e);
	}

	@Override
	public void onClose() {
		chiudiCampo(true);
		super.onClose();
	}

	// ===== Disegno =====

	/** Rettangolo con gli angoli smussati di un pixel. */
	private static void rett(GuiGraphicsExtractor g, int x, int y, int w, int h, int colore) {
		g.fill(x + 1, y, x + w - 1, y + h, colore);
		g.fill(x, y + 1, x + 1, y + h - 1, colore);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, colore);
	}

	/** Interruttore a pillola (24 x 12). */
	private static void interruttore(GuiGraphicsExtractor g, int x, int y, boolean on, int mx, int my) {
		boolean sopra = mx >= x - 2 && mx < x + 28 && my >= y - 3 && my < y + 15;
		int fondo = on ? ACCENTO : (sopra ? 0xFF353B41 : 0xFF2A2F35);
		g.fill(x + 2, y, x + 22, y + 12, fondo);
		g.fill(x + 1, y + 1, x + 23, y + 11, fondo);
		g.fill(x, y + 2, x + 24, y + 10, fondo);
		int kx = on ? x + 14 : x + 2;
		int pomello = on ? 0xFFFFFFFF : 0xFF8A9299;
		g.fill(kx + 1, y + 2, kx + 7, y + 10, pomello);
		g.fill(kx, y + 3, kx + 8, y + 9, pomello);
	}

	/** Ellisse fatta di punti (l'anello sotto il personaggio). */
	private static void ellisse(GuiGraphicsExtractor g, int cx, int cy, double rx, double ry, int colore) {
		int n = Math.max(40, (int) (rx * 2.2));
		for (int k = 0; k < n; k++) {
			double a = 2 * Math.PI * k / n;
			int x = cx + (int) Math.round(Math.cos(a) * rx);
			int y = cy + (int) Math.round(Math.sin(a) * ry);
			g.fill(x, y, x + 1, y + 1, colore);
		}
	}

	/** Testo maiuscolo con le lettere spaziate (le etichette piccole in alto). */
	private void spaziato(GuiGraphicsExtractor g, String s, int x, int y, int colore) {
		for (int k = 0; k < s.length(); k++) {
			String c = String.valueOf(s.charAt(k));
			g.text(this.font, c, x, y, colore, false);
			x += this.font.width(c) + 1;
		}
	}

	private int larghezzaSpaziata(String s) {
		int w = 0;
		for (int k = 0; k < s.length(); k++) w += this.font.width(String.valueOf(s.charAt(k))) + 1;
		return w;
	}
}
