"""
Confronta la mira del bot con la tua, con i numeri invece che a occhio.

Legge:
  - le tue registrazioni (tasto J): cartella dati/ con i file sessione_*.csv
  - i diari del bot: cartella diario_bot/ con i file bot_*.csv (scritti dalla mod mentre gioca il bot)

e per ognuno calcola le stesse misure, solo nei tick in cui c'è un giocatore vicino (entro 6 blocchi)
e nel mirino:

  errore oriz / vert      quanto lontano dal centro dell'avversario miri (gradi, mediana e 90° percentile)
  dentro la hitbox        % di tick con il mirino dentro la sagoma dell'avversario
  giro                    quanto giri in un tick (mediana, 95° e 99° percentile)
  giri > 15°              % di tick con un giro grande (scatti)
  sul bersaglio > 10°     già sul bersaglio (errore < 3°), % di tick in cui giri comunque più di 10°
  energia prima/dopo      media dei giri al quadrato nei 10 tick prima e dopo aver "preso" il bersaglio
                          (errore che scende sotto 3° partendo da sopra 10°), come nell'articolo di Farhang

Uso:
    python confronta_mira.py --dati "...\\autoattacco\\dati" --diari "...\\autoattacco\\diario_bot"
    python confronta_mira.py ... --da 2026-12-13_14-30      (solo i diari dopo questa data e ora)
    python confronta_mira.py ... --ultimi 5                (solo gli ultimi 5 diari)

Usa solo partite giocate in locale: le misure servono a rendere il bot simile a te, non altro.
"""
import argparse
import glob
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mira_comune import leggi_csv, ROTAZIONE_MAX  # noqa: E402

DIST_MAX = 6.0       # blocchi: solo combattimento ravvicinato
SUL_BERSAGLIO = 3.0  # gradi
LONTANO = 10.0       # gradi: prima di "prendere" il bersaglio
FINESTRA = 10        # tick prima e dopo la presa


def misure(err_o, err_v, dist, giro_o, giro_v, pezzi):
    """Tutti gli array hanno la stessa lunghezza (solo tick validi); pezzi = lista di (inizio, fine) consecutivi
    per l'energia attorno alle prese."""
    ao, av = np.abs(err_o), np.abs(err_v)
    meta_l = np.degrees(np.arctan(0.3 / np.maximum(dist, 0.5)))   # mezza larghezza della sagoma (0,6 blocchi)
    meta_a = np.degrees(np.arctan(0.9 / np.maximum(dist, 0.5)))   # mezza altezza (1,8 blocchi)
    g = np.hypot(giro_o, giro_v)
    sul = ao < SUL_BERSAGLIO
    r = {
        "tick": len(ao),
        "errore oriz mediana": np.median(ao),
        "errore oriz 90%": np.percentile(ao, 90),
        "errore vert mediana": np.median(av),
        "errore vert 90%": np.percentile(av, 90),
        "dentro la hitbox %": 100 * np.mean((ao < meta_l) & (av < meta_a)),
        "giro mediana": np.median(g),
        "giro 95%": np.percentile(g, 95),
        "giro 99%": np.percentile(g, 99),
        "giri > 15 gradi %": 100 * np.mean(g > 15),
        "sul bersaglio > 10 gradi %": 100 * np.mean(g[sul] > 10) if sul.any() else float("nan"),
        "fermo %": 100 * np.mean(g < 0.05),
    }
    prima, dopo = [], []
    for a, b in pezzi:
        e = ao[a:b]
        gg = g[a:b]
        for t in range(FINESTRA, len(e) - FINESTRA):
            if e[t] < SUL_BERSAGLIO and e[t - 1] >= SUL_BERSAGLIO and e[t - FINESTRA:t].max() > LONTANO:
                prima.append(np.mean(gg[t - FINESTRA:t] ** 2))
                dopo.append(np.mean(gg[t:t + FINESTRA] ** 2))
    r["prese del bersaglio"] = len(prima)
    r["energia prima"] = np.mean(prima) if prima else float("nan")
    r["energia dopo"] = np.mean(dopo) if dopo else float("nan")
    return {k: (v if isinstance(v, int) else float(v)) for k, v in r.items()}


def pezzi_consecutivi(maschera):
    """(inizio, fine) dei tratti consecutivi True, in indici del vettore già filtrato."""
    pezzi, pos, i = [], 0, 0
    n = len(maschera)
    while i < n:
        if maschera[i]:
            j = i
            while j < n and maschera[j]:
                j += 1
            pezzi.append((pos, pos + j - i))
            pos += j - i
            i = j
        else:
            i += 1
    return pezzi


def tuoi(cartella):
    file = sorted(glob.glob(os.path.join(cartella, "sessione_*.csv")))
    if not file:
        sys.exit(f"Nessuna registrazione in {cartella}")
    parti = {k: [] for k in ("eo", "ev", "d", "go", "gv")}
    pezzi, base = [], 0
    for f in file:
        intest, dati = leggi_csv(f)
        try:
            c = {n: intest.index(n) for n in ("o_bersaglio_presente", "o_bersaglio_giocatore", "o_bersaglio_errore_oriz",
                                              "o_bersaglio_errore_vert", "o_giocatore0_presente", "o_giocatore0_distanza",
                                              "a_gira_orizzontale", "a_gira_verticale")}
        except ValueError:
            print(f"  ! salto {os.path.basename(f)}: versione vecchia delle registrazioni")
            continue
        d = dati[:, c["o_giocatore0_distanza"]] * 24.0
        ok = ((dati[:, c["o_bersaglio_presente"]] > 0.5) & (dati[:, c["o_bersaglio_giocatore"]] > 0.5)
              & (dati[:, c["o_giocatore0_presente"]] > 0.5) & (d < DIST_MAX))
        if not ok.any():
            continue
        parti["eo"].append(dati[ok, c["o_bersaglio_errore_oriz"]] * 180)
        parti["ev"].append(dati[ok, c["o_bersaglio_errore_vert"]] * 90)
        parti["d"].append(d[ok])
        parti["go"].append(dati[ok, c["a_gira_orizzontale"]] * ROTAZIONE_MAX)
        parti["gv"].append(dati[ok, c["a_gira_verticale"]] * ROTAZIONE_MAX)
        pezzi += [(a + base, b + base) for a, b in pezzi_consecutivi(ok)]
        base += int(ok.sum())
    if not parti["eo"]:
        sys.exit("Nelle registrazioni non c'è nessun combattimento ravvicinato contro giocatori.")
    v = {k: np.concatenate(x) for k, x in parti.items()}
    return misure(v["eo"], v["ev"], v["d"], v["go"], v["gv"], pezzi), len(file)


def del_bot(cartella, da, ultimi):
    file = sorted(glob.glob(os.path.join(cartella, "bot_*.csv")))
    if da:
        file = [f for f in file if os.path.basename(f)[4:4 + len(da)] >= da]
    if ultimi:
        file = file[-ultimi:]
    if not file:
        sys.exit(f"Nessun diario del bot in {cartella} con questi filtri")
    import csv
    parti = {k: [] for k in ("eo", "ev", "d", "go", "gv")}
    fonti = {}
    pezzi, base = [], 0
    for f in file:
        with open(f, newline="", encoding="utf-8") as fh:
            righe = list(csv.DictReader(fh))
        def num(r, k):
            try:
                return float(r[k])
            except (ValueError, KeyError, TypeError):
                return float("nan")
        eo = np.array([num(r, "errore_oriz") for r in righe])
        ev = np.array([num(r, "errore_vert") for r in righe])
        d = np.array([num(r, "distanza") for r in righe])
        go = np.array([num(r, "gira_oriz") for r in righe])
        gv = np.array([num(r, "gira_vert") for r in righe])
        avv = np.array([r.get("avversario") == "1" for r in righe])
        ok = avv & ~np.isnan(eo) & ~np.isnan(d) & (d < DIST_MAX)
        if not ok.any():
            continue
        for r, k in zip(righe, ok):
            if k:
                fonte = r.get("fonte_mira", "?").split("+")[0]
                fonti[fonte] = fonti.get(fonte, 0) + 1
        for k, x in (("eo", eo), ("ev", ev), ("d", d), ("go", go), ("gv", gv)):
            parti[k].append(x[ok])
        pezzi += [(a + base, b + base) for a, b in pezzi_consecutivi(ok)]
        base += int(ok.sum())
    if not parti["eo"]:
        sys.exit("Nei diari scelti il bot non ha mai combattuto da vicino contro un giocatore.")
    v = {k: np.concatenate(x) for k, x in parti.items()}
    return misure(v["eo"], v["ev"], v["d"], v["go"], v["gv"], pezzi), len(file), fonti


def main():
    ap = argparse.ArgumentParser(description="Confronta la mira del bot con la tua")
    ap.add_argument("--dati", required=True, help="cartella con le tue registrazioni (sessione_*.csv)")
    ap.add_argument("--diari", required=True, help="cartella diario_bot con i file bot_*.csv")
    ap.add_argument("--da", default=None, help="solo i diari da questa data/ora in poi, es. 2026-12-13_14-30")
    ap.add_argument("--ultimi", type=int, default=0, help="solo gli ultimi N diari")
    args = ap.parse_args()

    tu, n_tu = tuoi(args.dati)
    bot, n_bot, fonti = del_bot(args.diari, args.da, args.ultimi)
    print(f"\nTu: {n_tu} registrazioni, {tu['tick']} tick in combattimento ravvicinato contro giocatori")
    print(f"Bot: {n_bot} diari, {bot['tick']} tick (chi decideva la mira: "
          + ", ".join(f"{k} {v}" for k, v in sorted(fonti.items(), key=lambda x: -x[1])) + ")\n")
    print(f"{'misura':<26}{'tu':>10}{'bot':>10}   ")
    for k in tu:
        if k == "tick":
            continue
        a, b = tu[k], bot[k]
        nota = ""
        if isinstance(a, float) and isinstance(b, float) and a == a and b == b and a > 0 and k != "prese del bersaglio":
            rapp = b / a
            nota = "ok" if 0.75 <= rapp <= 1.33 else ("bot più alto" if rapp > 1 else "bot più basso")
        fa = f"{a:.2f}" if isinstance(a, float) else str(a)
        fb = f"{b:.2f}" if isinstance(b, float) else str(b)
        print(f"{k:<26}{fa:>10}{fb:>10}   {nota}")
    print("\n'ok' = valore del bot fra il 75% e il 133% del tuo valore.")


if __name__ == "__main__":
    main()
