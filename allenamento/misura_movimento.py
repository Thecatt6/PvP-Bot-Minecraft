"""
Misura come ti muovi e clicchi in combattimento, dalle registrazioni (tasto J) o dalle partite del bot (dati_bot):
i due file hanno lo stesso formato, quindi le misure sono confrontabili.

Usato da confronta_movimento.py (tu contro il bot) e da tara_regole.py (scrive i tuoi valori nelle regole).
Da solo:  python misura_movimento.py CARTELLA   stampa le misure.

"Combattimento" = giocatore più vicino entro 6 blocchi. Tempi in tick (20 tick = 1 secondo), distanze in blocchi.
"""
import glob
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mira_comune import leggi_csv  # noqa: E402

DIST_COMB = 6.0


def _segmenti(x):
    """(inizio, fine, valore) dei tratti a valore costante."""
    if len(x) == 0:
        return []
    cambi = np.flatnonzero(np.diff(x)) + 1
    ini = np.r_[0, cambi]
    fin = np.r_[cambi, len(x)]
    return [(a, b, x[a]) for a, b in zip(ini, fin)]


def _salite(x):
    """Indici dei tick in cui x passa da falso a vero."""
    return np.flatnonzero(x[1:] & ~x[:-1]) + 1


class Raccolta:
    """Campioni grezzi (liste) e contatori, sommati su tutti i file."""

    def __init__(self):
        self.l = {}   # liste di campioni
        self.c = {}   # contatori

    def add(self, k, v):
        self.l.setdefault(k, []).extend(np.atleast_1d(v).tolist())

    def inc(self, k, n=1):
        self.c[k] = self.c.get(k, 0) + n

    def lista(self, k):
        return np.array(self.l.get(k, []), dtype=float)

    def n(self, k):
        return self.c.get(k, 0)


def misura_file(R, intest, d):
    def c(nome, base=0.0):
        k = intest.index(nome) if nome in intest else -1
        return d[:, k] if k >= 0 else np.full(len(d), base, np.float32)

    n = len(d)
    if n < 100:
        return
    pres = c("o_giocatore0_presente") > .5
    dist = np.where(pres, c("o_giocatore0_distanza") * 24, np.nan)
    comb = pres & (dist < DIST_COMB)
    if comb.sum() < 40:
        return
    R.inc("tick", n)
    R.inc("tick_comb", int(comb.sum()))
    av, ind = c("a_avanti") > .5, c("a_indietro") > .5
    sx, dx = c("a_sinistra") > .5, c("a_destra") > .5
    salto, scatta = c("a_salto") > .5, c("o_scatta") > .5
    acc = c("a_accovacciato") > .5
    clic = c("a_clic_sinistro") > .5
    # Colpi a segno: x_colpo_giocatore conta ogni clic che prende l'avversario, anche durante la sua invulnerabilità
    # (in 1.8 dopo un colpo per 10 tick gli altri non fanno danno). Il colpo vero è il primo dopo 10 tick di pausa.
    tutti = np.flatnonzero(c("x_colpo_giocatore") > .5)
    veri, ultimo_vero = [], -100
    for t in tutti:
        if t - ultimo_vero >= 10:
            veri.append(t)
            ultimo_vero = t
    colpo = np.zeros(n, bool)
    colpo[veri] = True
    io_colpito = c("o_colpito") > .5
    a_terra = c("o_a_terra") > .5
    spada = (c("o_mano_spada") > .5) | (c("o_mano_ascia") > .5) | (c("o_mano_vuoto") > .5)
    canna = c("o_mano_canna") > .5
    fuori = c("o_canna_lanciata") > .5
    aggancio = c("o_canna_agganciato_giocatore") > .5
    cd = c("a_clic_destro") > .5
    usa = c("o_usando_oggetto") > .5
    cibo = c("o_mano_cibo") > .5
    vita = c("o_vita") * 20
    ricarica = c("o_ricarica_attacco", 1.0)

    # --- Strafe ---
    lat = np.where(dx & ~sx, 1, np.where(sx & ~dx, -1, 0))
    lat_c = np.where(comb, lat, 0)
    R.inc("strafe_tick", int((lat_c != 0).sum()))
    R.inc("strafe_sx", int((lat_c == -1).sum()))
    R.inc("strafe_dx", int((lat_c == 1).sum()))
    R.inc("strafe_con_w", int(((lat_c != 0) & av).sum()))
    ultimo = None
    for a, b, v in _segmenti(lat_c):
        if not comb[a:b].all():
            ultimo = None
            continue
        if v != 0:
            R.add("tratto", b - a)
            if ultimo is not None:
                R.inc("cambi_lato" if ultimo != v else "stesso_lato")
            ultimo = v
        elif b - a <= 10 and ultimo is not None:
            R.add("pausa", b - a)

    # --- Dopo un tuo colpo a un giocatore: W-tap / S-tap ---
    for t in np.flatnonzero(colpo & comb):
        R.inc("colpi")
        R.add("dist_colpo", dist[t])
        fin = min(n, t + 8)
        if t > 0 and av[t - 1]:
            rel = np.flatnonzero(~av[t:fin])
            if len(rel):
                R.inc("wtap")
                R.add("ritardo_reset", rel[0])
                r0 = t + rel[0]
                ripresa = np.flatnonzero(av[r0:min(n, r0 + 20)])
                if len(ripresa):
                    R.add("durata_wtap", ripresa[0])
        s = np.flatnonzero(ind[t:fin])
        if len(s):
            R.inc("stap")
            s0 = t + s[0]
            fine_s = np.flatnonzero(~ind[s0:min(n, s0 + 20)])
            if len(fine_s):
                R.add("durata_stap", fine_s[0])
        vic = dist[t:min(n, t + 12)]
        vic = vic[~np.isnan(vic)]
        if len(vic):
            R.add("dist_min_dopo_colpo", vic.min())

    # --- Clic rispetto all'invulnerabilità dell'avversario (hurtTime 10 -> 0 dopo ogni tuo colpo a segno) ---
    colpi_t = np.flatnonzero(colpo)
    for i, t0 in enumerate(colpi_t):
        if not comb[t0]:
            continue
        fine = colpi_t[i + 1] if i + 1 < len(colpi_t) else min(n, t0 + 40)
        fine = min(fine, t0 + 40)
        cl = np.flatnonzero(clic[t0 + 1:fine])
        R.add("clic_per_finestra", int(clic[t0 + 1:min(fine, t0 + 11)].sum()))
        if len(cl):
            R.add("hurt_primo_clic", max(0, 10 - (cl[0] + 1)))   # invulnerabilità rimasta al primo clic
        if i + 1 < len(colpi_t) and colpi_t[i + 1] - t0 <= 20 and comb[colpi_t[i + 1]]:
            R.add("fra_colpi", colpi_t[i + 1] - t0)              # combo: tick fra due colpi a segno
    R.inc("clic_comb", int((clic & comb).sum()))
    R.add("carica_clic", ricarica[clic & comb])

    # --- Salti e jump reset ---
    su = _salite(salto)
    R.inc("salti_comb", int(comb[su].sum()))
    for t in _salite(io_colpito):
        if t < 1 or not comb[t] or not a_terra[t - 1]:
            continue
        R.inc("colpi_presi_a_terra")
        s = np.flatnonzero(salto[t:min(n, t + 4)])
        if len(s):
            R.inc("jump_reset")
            R.add("reazione_salto", s[0])
    insegue = pres & (dist >= 3) & (dist < 14) & av
    for t in _salite(salto & insegue):
        R.add("dist_salto_insegue", dist[t])
    R.inc("insegue_tick", int(insegue.sum()))
    R.inc("salti_insegue", int(len(_salite(salto & insegue))))

    # --- Scatto e accovacciato in combattimento ---
    R.inc("scatta_comb", int((scatta & comb).sum()))
    R.inc("acc_comb", int((acc & comb).sum()))
    for a, b, v in _segmenti(np.where(comb, acc, False)):
        if v and comb[a:b].all():
            R.add("durata_acc", b - a)
            R.inc("acc_premute")

    # --- Canna ---
    lanci = np.flatnonzero(cd & canna & ~fuori & pres)
    for j, t in enumerate(lanci):
        R.add("dist_lancio", dist[t])
        fin = min(n, t + 30)
        via_canna = np.flatnonzero(~canna[t + 1:fin])
        if len(via_canna):
            R.add("amo_fuori", via_canna[0] + 1)   # tick con la canna in mano dopo il lancio
        ag = np.flatnonzero(aggancio[t + 1:fin])
        if len(ag):
            t_ag = t + 1 + ag[0]
            via = np.flatnonzero(~canna[t_ag:min(n, t_ag + 20)])
            if len(via):
                R.add("ritorno_canna", via[0])
        if j + 1 < len(lanci) and lanci[j + 1] - t < 100:
            R.add("fra_lanci", lanci[j + 1] - t)

    # --- Mangiare (mela d'oro o cibo) ---
    for t in _salite(usa & cibo):
        R.add("vita_mangia", vita[t])
        if pres[t]:
            R.add("dist_mangia", dist[t])

    # --- Distanza in combattimento ---
    R.add("dist_comb", dist[comb])


def misura(file):
    R = Raccolta()
    usati = 0
    for f in file:
        try:
            intest, d = leggi_csv(f)
        except Exception as e:  # file rotto: lo salta
            print(f"  ! salto {os.path.basename(f)}: {e}")
            continue
        prima = R.n("tick_comb")
        misura_file(R, intest, d)
        if R.n("tick_comb") > prima:
            usati += 1
    R.inc("file", usati)
    return R


def riassunto(R):
    """Le misure principali, come dizionario nome -> valore (per le tabelle)."""
    tc = max(R.n("tick_comb"), 1)
    colpi = max(R.n("colpi"), 1)
    pres_terra = max(R.n("colpi_presi_a_terra"), 1)

    def med(k):
        v = R.lista(k)
        return float(np.median(v)) if len(v) else float("nan")

    def pct(k, p):
        v = R.lista(k)
        return float(np.percentile(v, p)) if len(v) else float("nan")
    return {
        "minuti di combattimento": tc / 1200,
        "strafe % del tempo": 100 * R.n("strafe_tick") / tc,
        "strafe a sinistra %": 100 * R.n("strafe_sx") / max(R.n("strafe_tick"), 1),
        "strafe con W %": 100 * R.n("strafe_con_w") / max(R.n("strafe_tick"), 1),
        "tratto di strafe (tick)": med("tratto"),
        "pausa fra tratti (tick)": med("pausa"),
        "cambia lato %": 100 * R.n("cambi_lato") / max(R.n("cambi_lato") + R.n("stesso_lato"), 1),
        "colpi al minuto": R.n("colpi") / (tc / 1200),
        "W-tap dopo il colpo %": 100 * R.n("wtap") / colpi,
        "durata W-tap (tick)": med("durata_wtap"),
        "S-tap dopo il colpo %": 100 * R.n("stap") / colpi,
        "durata S-tap (tick)": med("durata_stap"),
        "distanza quando colpisci": med("dist_colpo"),
        "distanza in combattimento": med("dist_comb"),
        "clic al secondo": R.n("clic_comb") / (tc / 20),
        "clic per invulnerabilità": med("clic_per_finestra"),
        "hurtTime al primo clic": med("hurt_primo_clic"),
        "tick fra due colpi (combo)": med("fra_colpi"),
        "carica al clic %": 100 * med("carica_clic"),
        "salti in combattimento al secondo": R.n("salti_comb") / (tc / 20),
        "jump reset %": 100 * R.n("jump_reset") / pres_terra,
        "salti inseguendo al secondo": R.n("salti_insegue") / max(R.n("insegue_tick") / 20, 1e-9),
        "scatto % del tempo": 100 * R.n("scatta_comb") / tc,
        "accovacciato % del tempo": 100 * R.n("acc_comb") / tc,
        "lanci di canna": len(R.lista("dist_lancio")),
        "distanza del lancio": med("dist_lancio"),
        "vita quando mangi": med("vita_mangia"),
    }


def stampa(R, titolo):
    print(f"\n{titolo} ({R.n('file')} file)")
    for k, v in riassunto(R).items():
        print(f"  {k:<32}{v:8.2f}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("uso: python misura_movimento.py CARTELLA [CARTELLA ...]")
    file = []
    for cart in sys.argv[1:]:
        file += sorted(glob.glob(os.path.join(cart, "*.csv")))
    stampa(misura(file), "Misure")
