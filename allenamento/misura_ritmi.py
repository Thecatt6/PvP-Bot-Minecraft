"""Ritmi: intervallo tra i clic sinistri in combattimento e tra un lancio di canna e il successivo.
uso: python misura_ritmi.py CARTELLA1 [CARTELLA2 ...]"""
import csv, glob, os, sys
import numpy as np

K = ["o_giocatore0_presente", "o_giocatore0_distanza", "o_mano_canna", "o_canna_lanciata", "a_clic_destro",
     "a_clic_sinistro", "o_giocatore0_errore_oriz", "a_scatto", "a_avanti"]
clic_int, canna_int, err_clic, dist_clic, scatto, raffiche = [], [], [], [], [], []
for cart in sys.argv[1:]:
    for p in sorted(glob.glob(os.path.join(cart, "sessione_*.csv"))):
        with open(p, newline="") as f:
            r = csv.reader(f); h = next(r); c = {n: i for i, n in enumerate(h)}
            if any(k not in c for k in K):
                continue
            D = np.array([x for x in r if len(x) == len(h)], dtype=np.float32)
        if len(D) < 200:
            continue
        g = lambda k: D[:, c[k]]
        pres = g("o_giocatore0_presente") > .5
        dist = np.where(pres, g("o_giocatore0_distanza") * 24, 99)
        comb = dist < 6
        cl = np.flatnonzero((g("a_clic_sinistro") > .5) & comb)
        d = np.diff(cl)
        clic_int += list(d[d <= 20])  # stesso scambio di colpi (entro 1 secondo)
        err_clic += list(np.abs(g("o_giocatore0_errore_oriz")[cl] * 180))
        dist_clic += list(dist[cl])
        # raffiche: clic consecutivi a meno di 20 tick
        if len(cl):
            lung = 1
            for x in d:
                if x <= 20:
                    lung += 1
                else:
                    raffiche.append(lung); lung = 1
            raffiche.append(lung)
        lanci = np.flatnonzero((g("a_clic_destro") > .5) & (g("o_mano_canna") > .5) & (g("o_canna_lanciata") < .5) & pres)
        d = np.diff(lanci)
        canna_int += list(d[d <= 100])
        scatto += list(g("a_scatto")[comb])
p = lambda v: " / ".join(f"{np.percentile(v, q):.1f}" for q in (10, 25, 50, 75, 90)) if len(v) else "-"
print(f"intervallo tra clic (tick, 10/25/50/75/90%): {p(clic_int)}")
print(f"  distribuzione: " + ", ".join(f"{k}:{np.mean(np.array(clic_int) == k) * 100:.0f}%" for k in range(1, 13)))
print(f"clic per raffica (10/25/50/75/90%): {p(raffiche)}")
print(f"errore orizzontale quando clicchi (gradi): {p(err_clic)}")
print(f"distanza quando clicchi (blocchi): {p(dist_clic)}")
print(f"intervallo tra un lancio di canna e il successivo (tick, entro 5 s): {p(canna_int)}")
print(f"tasto scatto in combattimento: {np.mean(scatto) * 100:.0f}%")
