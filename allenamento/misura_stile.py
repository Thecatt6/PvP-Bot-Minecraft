"""Misura il tuo stile PvP dalle registrazioni: canna, spada dopo la canna, strafe, W-tap, clic.
uso: python misura_stile.py CARTELLA1 [CARTELLA2 ...]"""
import csv, glob, os, sys
import numpy as np

COLONNE = ["o_giocatore0_presente", "o_giocatore0_distanza", "o_mano_canna", "o_mano_spada", "o_canna_lanciata",
           "o_canna_agganciato_giocatore", "a_clic_destro", "a_clic_sinistro", "x_colpo_giocatore", "a_avanti",
           "a_indietro", "a_sinistra", "a_destra", "a_salto", "o_scatta", "o_ricarica_attacco", "o_colpito"]


def carica(p):
    with open(p, newline="") as f:
        r = csv.reader(f)
        h = next(r)
        c = {n: i for i, n in enumerate(h)}
        if any(k not in c for k in COLONNE):
            return None
        righe = [x for x in r if len(x) == len(h)]
    if len(righe) < 200:
        return None
    D = np.array(righe, dtype=np.float32)
    return {k: D[:, c[k]] for k in COLONNE}


def segmenti(x):
    """(inizio, fine, valore) dei tratti a valore costante."""
    cambi = np.flatnonzero(np.diff(x)) + 1
    ini = np.r_[0, cambi]
    fin = np.r_[cambi, len(x)]
    return [(a, b, x[a]) for a, b in zip(ini, fin)]


def pct(v, ps=(25, 50, 75)):
    v = np.asarray(v, float)
    if len(v) == 0:
        return "nessun dato"
    return " / ".join(f"{np.percentile(v, p):.1f}" for p in ps)


lanci, agganci, t_aggancio, t_ritiro, t_spada, t_colpo, avvicina, lanci_banda = [], 0, [], [], [], [], [], {}
strafe_durate, strafe_cambi, strafe_con_w, tick_comb, tick_strafe, sx, dx = [], [], [], 0, 0, 0, 0
hit_tot, wtap_rit, wtap_dur, wtap_n, stap_n, clic_comb, ric_clic, salti = 0, [], [], 0, 0, 0, [], 0
minuti = 0.0

for cartella in sys.argv[1:]:
    for p in sorted(glob.glob(os.path.join(cartella, "sessione_*.csv"))):
        d = carica(p)
        if d is None:
            continue
        n = len(d["a_avanti"])
        minuti += n / 1200
        pres = d["o_giocatore0_presente"] > .5
        dist = np.where(pres, d["o_giocatore0_distanza"] * 24, np.nan)
        canna, spada = d["o_mano_canna"] > .5, d["o_mano_spada"] > .5
        fuori = d["o_canna_lanciata"] > .5
        aggancio = d["o_canna_agganciato_giocatore"] > .5
        cd = d["a_clic_destro"] > .5
        hit = d["x_colpo_giocatore"] > .5

        # --- Canna: lanci (clic destro con la canna in mano e amo non fuori) ---
        for t in np.flatnonzero(cd & canna & ~fuori & pres):
            lanci.append(dist[t])
            b = "0-3" if dist[t] < 3 else "3-6" if dist[t] < 6 else "6-12" if dist[t] < 12 else "12+"
            lanci_banda[b] = lanci_banda.get(b, 0) + 1
            if t >= 5 and not np.isnan(dist[t - 5]):
                avvicina.append(dist[t - 5] - dist[t])  # >0 = la distanza sta calando
            fin = min(n, t + 30)
            ag = np.flatnonzero(aggancio[t + 1:fin])
            if len(ag):
                agganci += 1
                t_aggancio.append(ag[0] + 1)
            rit = np.flatnonzero(cd[t + 1:fin] & fuori[t + 1:fin])
            if len(rit):
                t_ritiro.append(rit[0] + 1)
            fin = min(n, t + 40)
            sp = np.flatnonzero(spada[t + 1:fin])
            if len(sp):
                t_spada.append(sp[0] + 1)
            co = np.flatnonzero(hit[t + 1:fin] & spada[t + 1:fin])
            if len(co):
                t_colpo.append(co[0] + 1)

        # --- Combattimento ravvicinato: avversario entro 6 blocchi ---
        comb = pres & (dist < 6)
        tick_comb += int(comb.sum())
        lat = np.where((d["a_destra"] > .5) & (d["a_sinistra"] < .5), 1,
                       np.where((d["a_sinistra"] > .5) & (d["a_destra"] < .5), -1, 0))
        lat_c = np.where(comb, lat, 0)
        tick_strafe += int((lat_c != 0).sum())
        sx += int((lat_c == -1).sum())
        dx += int((lat_c == 1).sum())
        strafe_con_w += [float(d["a_avanti"][t] > .5) for t in np.flatnonzero(lat_c != 0)]
        ultimo = None
        for a, b, v in segmenti(lat_c):
            if v != 0 and comb[a:b].all():
                strafe_durate.append(b - a)
                if ultimo is not None and ultimo[1] != v and a - ultimo[0] < 40:
                    strafe_cambi.append(a - ultimo[0])  # tick tra un cambio di lato e il successivo
                ultimo = (a, v)

        # --- Dopo ogni tuo colpo di spada a un giocatore: W-tap / S-tap ---
        av, ind = d["a_avanti"] > .5, d["a_indietro"] > .5
        for t in np.flatnonzero(hit & spada & comb):
            hit_tot += 1
            fin = min(n, t + 8)
            if av[t - 1] if t > 0 else False:
                rel = np.flatnonzero(~av[t:fin])
                if len(rel):
                    wtap_n += 1
                    wtap_rit.append(rel[0])
                    r0 = t + rel[0]
                    ripresa = np.flatnonzero(av[r0:min(n, r0 + 20)])
                    if len(ripresa):
                        wtap_dur.append(ripresa[0])
            if ind[t:fin].any():
                stap_n += 1

        cs = (d["a_clic_sinistro"] > .5) & comb
        clic_comb += int(cs.sum())
        ric_clic += list(d["o_ricarica_attacco"][cs])
        salti += int(((d["a_salto"] > .5) & comb).sum())

print(f"Registrazioni: {minuti:.0f} minuti, {tick_comb / 1200:.1f} minuti con l'avversario entro 6 blocchi\n")
print("CANNA")
print(f"  lanci verso un giocatore: {len(lanci)} ({len(lanci) / max(minuti, 1e-9):.1f} al minuto)")
print(f"  distanza quando lanci (25% / mediana / 75%): {pct(lanci)} blocchi")
print(f"  lanci per distanza: " + ", ".join(f"{k}: {lanci_banda.get(k, 0)}" for k in ("0-3", "3-6", "6-12", "12+")))
print(f"  amo che prende il giocatore: {agganci / max(len(lanci), 1) * 100:.0f}% dei lanci, dopo {pct(t_aggancio)} tick")
print(f"  ritiri la canna dopo: {pct(t_ritiro)} tick dal lancio")
print(f"  passi alla spada dopo: {pct(t_spada)} tick dal lancio ({len(t_spada) / max(len(lanci), 1) * 100:.0f}% dei lanci)")
print(f"  primo colpo di spada dopo: {pct(t_colpo)} tick dal lancio ({len(t_colpo) / max(len(lanci), 1) * 100:.0f}% dei lanci)")
avv = np.array(avvicina)
if len(avv):
    print(f"  quando lanci la distanza sta calando (lui arriva o tu avanzi) nel {np.mean(avv > 0.3) * 100:.0f}% dei casi,"
          f" sta crescendo nel {np.mean(avv < -0.3) * 100:.0f}%")
print("\nSTRAFE (avversario entro 6 blocchi)")
print(f"  fai strafe il {tick_strafe / max(tick_comb, 1) * 100:.0f}% del tempo: sinistra {sx / max(tick_comb, 1) * 100:.0f}%,"
      f" destra {dx / max(tick_comb, 1) * 100:.0f}%")
print(f"  ogni tratto di strafe dura: {pct(strafe_durate)} tick")
print(f"  cambi lato ogni: {pct(strafe_cambi)} tick (quando cambi entro 2 secondi)")
print(f"  mentre fai strafe tieni anche W il {np.mean(strafe_con_w) * 100 if strafe_con_w else 0:.0f}% del tempo")
print("\nW-TAP E S-TAP (dopo un tuo colpo di spada a un giocatore)")
print(f"  colpi: {hit_tot}; lasci W entro 8 tick dopo il {wtap_n / max(hit_tot, 1) * 100:.0f}% dei colpi")
print(f"  lasci W dopo: {pct(wtap_rit)} tick dal colpo; W resta lasciato per {pct(wtap_dur)} tick")
print(f"  premi S entro 8 tick dopo il {stap_n / max(hit_tot, 1) * 100:.0f}% dei colpi")
print("\nCLIC (avversario entro 6 blocchi)")
print(f"  {clic_comb / max(tick_comb / 1200, 1e-9):.0f} clic al minuto; ricarica quando clicchi (25% / mediana / 75%):"
      f" {pct(np.array(ric_clic) * 100)}%")
print(f"  salto il {salti / max(tick_comb, 1) * 100:.0f}% del tempo")
