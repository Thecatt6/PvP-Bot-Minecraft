"""
Allena la rete neurale del bot sui file registrati in gioco (tasto J).

Uso:
    python allena.py --dati "<cartella .minecraft>/autoattacco/dati" --uscita "<cartella .minecraft>/autoattacco/modello.json"

Requisiti: pip install -r requirements.txt
"""
import argparse
import csv
import glob
import json
import os
import re
import sys

import numpy as np
import torch
from torch import nn
from mira_comune import ROTAZIONE_MAX, dividi_sessioni, intestazione_csv, intestazione_normalizzata, leggi_csv

# Gruppi di azioni, riconosciuti dal nome:
#   "slotN"      -> quale slot della hotbar (uno solo fra 9)
#   "gira_..."   -> rotazione della visuale (numero)
#   tutto il resto -> pulsante si/no


def carica_dati(cartella, quota_validazione, minimo_allena):
    file = sorted(glob.glob(os.path.join(cartella, "sessione_*.csv")))
    if not file:
        sys.exit(f"Nessun file .csv in {cartella}. Registra prima qualche partita con il tasto J.")

    # Versione di riferimento = quella della registrazione più recente (i nomi hanno data e ora):
    # le sessioni fatte con versioni vecchie della mod vengono saltate.
    grezze = [(p, intestazione_csv(p)) for p in file]
    intestazione_rif = next((intestazione_normalizzata(i) for _, i in reversed(grezze) if i), [])
    sessioni, percorsi = [], []
    for percorso, grezza in grezze:
        if not grezza or intestazione_normalizzata(grezza) != intestazione_rif:
            print(f"  ! salto {os.path.basename(percorso)}: registrato con un'altra versione della mod")
            continue
        try:
            _, dati = leggi_csv(percorso)
        except ValueError as e:
            print(f"  ! salto {os.path.basename(percorso)}: {e}")
            continue
        if len(dati) < 20:
            print(f"  ! salto {os.path.basename(percorso)}: troppo corto")
            continue
        sessioni.append(dati)
        percorsi.append(percorso)

    try:
        indici_allen, indici_valid = dividi_sessioni([len(d) for d in sessioni], quota_validazione, minimo_allena, 5)
    except ValueError as e:
        sys.exit(str(e))
    if len(sessioni) == 1:
        print("Una sola sessione: validazione sulla coda dopo un margine di 5 tick.")
    allen = [sessioni[i][s] for i, s in indici_allen]
    valid = [sessioni[i][s] for i, s in indici_valid]
    for nome, indici in (("allenamento", indici_allen), ("validazione", indici_valid)):
        print(f"  {nome}: " + ", ".join(f"{os.path.basename(percorsi[i])} ({len(sessioni[i][s])} tick)"
                                      for i, s in indici))
    percorsi_interi_allen = [percorsi[i] for i, s in indici_allen if s.stop is None]

    colonne = {
        "o": [i for i, n in enumerate(intestazione_rif) if n.startswith("o_")],
        "a": [i for i, n in enumerate(intestazione_rif) if n.startswith("a_")],
        "x": [i for i, n in enumerate(intestazione_rif) if n.startswith("x_")],
    }
    nomi = {k: [intestazione_rif[i][2:] for i in v] for k, v in colonne.items()}
    # Oltre ai tick tutti insieme, restituisce anche i pezzi per sessione: la GRU deve vedere tick consecutivi
    return nomi, colonne, np.concatenate(allen), np.concatenate(valid), allen, valid, percorsi_interi_allen


def gruppi(nomi_az):
    """Divide le azioni: pulsanti si/no, gruppi "uno fra tanti" (slot) e rotazioni.

    - "slotN": lo slot tenuto in mano;
    - "slot_con_clicN": lo slot con cui clicchi (attribute swapping), solo nei tick con clic.
    """
    slot = [i for i, n in enumerate(nomi_az) if re.fullmatch(r"slot\d+", n)]
    slot_clic = [i for i, n in enumerate(nomi_az) if re.fullmatch(r"slot_con_clic\d+", n)]
    gira = [i for i, n in enumerate(nomi_az) if n.startswith("gira_")]
    categoriali = [g for g in (slot, slot_clic) if g]
    usati = set(slot) | set(slot_clic) | set(gira)
    si_no = [i for i in range(len(nomi_az)) if i not in usati]
    return si_no, categoriali, gira


class Rete(nn.Module):
    def __init__(self, n_in, n_out, nascosti):
        super().__init__()
        self.strati = nn.Sequential(
            nn.Linear(n_in, nascosti), nn.ReLU(),
            nn.Linear(nascosti, nascosti), nn.ReLU(),
            nn.Linear(nascosti, n_out),
        )

    def forward(self, x):
        return self.strati(x)


class ReteGRU(nn.Module):
    """Rete con memoria vera: uno strato denso, una GRU che si porta dietro uno stato da un tick all'altro
    e due strati densi che guardano insieme l'istante attuale e la memoria.

    La rete densa vede solo le ultime 5 azioni; la GRU si ricorda quanto vuole (ritmo delle combo,
    da quanto stai strafando, come si sta muovendo l'avversario...). Il collegamento "istante attuale"
    che salta la GRU tiene la mira reattiva anche se la memoria sbaglia.
    """

    def __init__(self, n_in, n_out, nascosti):
        super().__init__()
        self.ingresso = nn.Linear(n_in, nascosti)
        self.gru = nn.GRU(nascosti, nascosti, batch_first=True)
        self.misto = nn.Linear(2 * nascosti, nascosti)
        self.finale = nn.Linear(nascosti, n_out)

    def forward(self, x, h=None):
        """x: (lotto, tick, ingressi) oppure (tick, ingressi) per una sola sequenza. Restituisce (uscite, stato)."""
        singola = x.dim() == 2
        if singola:
            x = x.unsqueeze(0)
        a = torch.relu(self.ingresso(x))
        m, h = self.gru(a, h)
        y = self.finale(torch.relu(self.misto(torch.cat([a, m], dim=-1))))
        return (y.squeeze(0) if singola else y), h


def uscite_rete(rete, segmenti):
    """Uscite della rete su una lista di segmenti (tensori tick x ingressi), concatenate.
    La GRU scorre ogni segmento dall'inizio con la memoria vuota, come il bot quando lo accendi."""
    with torch.no_grad():
        if isinstance(rete, ReteGRU):
            return torch.cat([rete(s)[0] for s in segmenti if len(s)])
        return rete(torch.cat(segmenti))


def finestre(lunghezze, lung, passo, gen):
    """Inizi delle finestre di `lung` tick consecutivi (indici nel tensore di tutti i tick di allenamento),
    una ogni `passo` tick, con uno scarto a caso diverso a ogni epoca. Le finestre non attraversano
    il confine fra due sessioni."""
    inizi, base = [], 0
    for n in lunghezze:
        if n >= lung:
            scarto = int(torch.randint(0, passo, (1,), generator=gen))
            inizi.extend(range(base + min(scarto, n - lung), base + n - lung + 1, passo))
        base += n
    return torch.tensor(inizi, dtype=torch.long)


# Uscite in più (dopo le azioni): "mouse fermo" e, per ogni asse, una miscela di K gaussiane
# (mixture density network): la rete non dice solo "di quanto giri in media" ma "come varia la tua mano",
# con scatti grandi, movimenti piccoli e tick fermi, e il bot ne estrae un valore a caso come fai tu.
K_MDN = 3
# Il tuo stato di movimento (effetto dei tasti premuti): nascosto alla rete, vedi --vedi-velocita
STATO_NASCOSTO = ("vel_avanti", "vel_destra", "scatta", "accovacciato")
SOGLIA_FERMO = 0.05 / ROTAZIONE_MAX  # sotto 0.05 gradi per tick = mouse fermo
NOMI_EXTRA = ["mouse_fermo"] + [f"mdn_{asse}_{t}{k}" for asse in ("oriz", "vert") for t in ("peso", "media", "logdev")
                                 for k in range(K_MDN)]


def perdita_mdn(extra, gira_vero):
    """extra: [fermo, (pesi K, medie K, logdev K) x 2 assi]; gira_vero: (N, 2) rotazioni normalizzate."""
    fermo_vero = ((gira_vero.abs() < SOGLIA_FERMO).all(dim=1)).float()
    l = nn.functional.binary_cross_entropy_with_logits(extra[:, 0], fermo_vero)
    muove = fermo_vero < 0.5
    if muove.any():
        for a in range(2):
            base = 1 + a * 3 * K_MDN
            pesi = extra[muove, base:base + K_MDN]
            medie = extra[muove, base + K_MDN:base + 2 * K_MDN]
            logdev = extra[muove, base + 2 * K_MDN:base + 3 * K_MDN].clamp(-7.0, 1.0)
            y = gira_vero[muove, a:a + 1]
            log_n = -0.5 * ((y - medie) / logdev.exp()) ** 2 - logdev - 0.9189385
            l = l + 0.25 * (-torch.logsumexp(torch.log_softmax(pesi, dim=1) + log_n, dim=1).mean())
    return l


def carica_correzioni(cartella, cartella_dati):
    """Le correzioni fatte con il tasto G mentre gioca il bot (cartella correzioni/ della mod).

    Ogni file è un pezzo di partita: qualche secondo in cui giocava il bot (x_correzione = 0, serve solo
    a riempire la memoria della GRU) e poi i tick in cui hai giocato tu (x_correzione = 1, gli esempi).
    Stesse colonne delle registrazioni normali più x_correzione in fondo.
    Restituisce (pezzi, maschere): i dati senza l'ultima colonna e per ogni tick 1 se è una correzione.
    """
    if not cartella or not os.path.isdir(cartella):
        return [], []
    file = sorted(glob.glob(os.path.join(cartella, "*.csv")))
    dati_file = sorted(glob.glob(os.path.join(cartella_dati, "*.csv")))
    if not file or not dati_file:
        return [], []
    with open(dati_file[-1], newline="", encoding="utf-8") as f:
        rif = next(csv.reader(f))
    pezzi, maschere, saltati = [], [], 0
    for percorso in file:
        intestazione, dati = leggi_csv(percorso)
        if intestazione[:-1] != rif or intestazione[-1] != "x_correzione" or len(dati) == 0:
            saltati += 1
            continue
        maschera = dati[:, -1] > 0.5
        if not maschera.any():
            continue
        pezzi.append(dati[:, :-1])
        maschere.append(maschera)
    if saltati:
        print(f"  ! {saltati} file di correzioni saltati (altra versione della mod o vuoti)")
    return pezzi, maschere


def gruppi_slot(nomi):
    """Colonne che riguardano gli slot della hotbar, raggruppate: ogni riga = la stessa cosa per gli slot 0-8
    (es. slot0_canna ... slot8_canna, oppure l'azione slot0 ... slot8)."""
    gruppi = {}
    for i, n in enumerate(nomi):
        m = re.fullmatch(r"((?:prima\d+_)?slot(?:_con_clic)?)([0-8])((?:_.*)?)", n)
        if m:
            gruppi.setdefault((m.group(1), m.group(3)), {})[int(m.group(2))] = i
    return np.array([[g[k] for k in range(9)] for g in gruppi.values() if len(g) == 9], dtype=np.int64).reshape(-1, 9)


def perdita(uscita, obiettivo, g, peso_rotazione, pesi_si_no=None):
    si_no, categoriali, gira = g
    n_az = obiettivo.shape[1]
    extra = uscita[:, n_az:]
    uscita = uscita[:, :n_az]
    # pesi_si_no: quanto conta di più un tick in cui il tasto è premuto (es. i clic, che sono rari)
    l = nn.functional.binary_cross_entropy_with_logits(uscita[:, si_no], obiettivo[:, si_no], pos_weight=pesi_si_no)
    for gruppo in categoriali:
        bersagli = obiettivo[:, gruppo]
        righe = bersagli.sum(dim=1) > 0.5  # es. "slot con clic" vale solo nei tick in cui clicchi
        if righe.any():
            l = l + 0.5 * nn.functional.cross_entropy(uscita[righe][:, gruppo], bersagli[righe].argmax(dim=1))
    if gira:
        l = l + peso_rotazione * nn.functional.mse_loss(uscita[:, gira], obiettivo[:, gira])
        if extra.shape[1] == len(NOMI_EXTRA):
            l = l + perdita_mdn(extra, obiettivo[:, gira])
    return l


PROFILO_STANDARD = {"guadagno_oriz": 0.35, "guadagno_vert": 0.35, "vel_max_oriz": 15.0, "vel_max_vert": 10.0,
                    "rumore_oriz": 0.5, "rumore_vert": 0.3, "altezza": 0.6}


def misura_reazioni(sessioni, nomi, colonne, contro_giocatori):
    """Il tuo tempo di reazione: quando compare un bersaglio lontano dal mirino, dopo quanti tick
    inizi a girarti verso di lui (e dopo quanti fai il primo clic)."""
    try:
        idx = {n: colonne["o"][nomi["o"].index(n)] for n in
               ("bersaglio_presente", "bersaglio_giocatore", "bersaglio_da_quanto_visibile", "bersaglio_errore_oriz")}
        idx["gira"] = colonne["a"][nomi["a"].index("gira_orizzontale")]
        idx["clic"] = colonne["a"][nomi["a"].index("clic_sinistro")]
    except ValueError:
        return [], []
    reazioni, clic = [], []
    for d in sessioni:
        pres = d[:, idx["bersaglio_presente"]] > 0.5
        gioc = d[:, idx["bersaglio_giocatore"]] > 0.5
        eta = np.rint(d[:, idx["bersaglio_da_quanto_visibile"]] * 20).astype(int)
        err = d[:, idx["bersaglio_errore_oriz"]] * 180
        gira = d[:, idx["gira"]] * ROTAZIONE_MAX
        cl = d[:, idx["clic"]] > 0.5
        n = len(d)
        eventi = np.where(pres & (eta == 0) & (gioc == contro_giocatori) & (np.abs(err) >= 10))[0]
        for t in eventi:
            # Comparsa vera: nei 10 tick prima non c'era nessun bersaglio vicino al mirino.
            # (Nel boxing l'avversario "lampeggia" spesso dietro di te: quelle non sono reazioni.)
            if t < 10 or pres[t - 10:t].any():
                continue
            verso = np.sign(err[t])
            # Se ti stavi già girando da quella parte, non è una reazione: la saltiamo
            if t > 0 and np.sign(gira[t - 1]) == verso and abs(gira[t - 1]) >= 2:
                continue
            reaz = None
            for k in range(0, 31):
                j = t + k
                if j >= n or not pres[j] or eta[j] != min(k, 20):
                    break  # bersaglio perso o cambiato
                if reaz is None and np.sign(gira[j]) == verso and abs(gira[j]) >= max(2.0, 0.15 * abs(err[j])):
                    reaz = k
                if cl[j]:
                    clic.append(k)
                    break
            # Sotto i 100 ms (2 tick) una persona non reagisce: era un movimento già iniziato
            if reaz is not None and reaz >= 2:
                reazioni.append(reaz)
    return reazioni, clic


def profilo_mira(dati, nomi, colonne, contro_giocatori, sessioni=()):
    """Misura come miri tu, dai dati registrati, contro i mob o contro i giocatori.

    Il bersaglio è quello più vicino al centro del mirino entro 6 blocchi (non l'ultimo colpito),
    quindi l'errore di mira misurato è davvero quello che stai correggendo.
    """
    def col(prefisso, nome):
        return dati[:, colonne[prefisso][nomi[prefisso].index(nome)]]

    etichetta = "PvP" if contro_giocatori else "mob"
    profilo = dict(PROFILO_STANDARD)
    try:
        presente = col("o", "bersaglio_presente")
        giocatore = col("o", "bersaglio_giocatore")
        err_o, err_v = col("o", "bersaglio_errore_oriz") * 180, col("o", "bersaglio_errore_vert") * 90
        gira_o, gira_v = col("a", "gira_orizzontale") * ROTAZIONE_MAX, col("a", "gira_verticale") * ROTAZIONE_MAX
    except ValueError:
        print(f"  ! Colonne per la mira ({etichetta}) non trovate")
        return None

    combattimento = (presente > 0.5) & ((giocatore > 0.5) == contro_giocatori)
    # Solo con spada, ascia o mano vuota: con canna/arco/perle miri in un altro modo (lo impara la rete)
    if all(f"mano_{c}" in nomi["o"] for c in ("spada", "ascia", "vuoto")):
        mischia = (col("o", "mano_spada") + col("o", "mano_ascia") + col("o", "mano_vuoto")) > 0.5
        combattimento &= mischia
    print(f"\nProfilo di mira {etichetta}: {combattimento.sum()} tick con un bersaglio vicino al mirino")
    if combattimento.sum() < 200:
        print("  ! Troppo pochi: " + ("nessun profilo PvP, il bot userà quello dei mob." if contro_giocatori
                                       else "uso un profilo standard. Registra più combattimenti!"))
        return None if contro_giocatori else profilo

    for asse, e, d in (("oriz", err_o, gira_o), ("vert", err_v, gira_v)):
        sel = combattimento & (np.abs(e) > 1.5) & (np.abs(e) < 90)
        if sel.sum() >= 100:
            k = float(np.clip(np.sum(d[sel] * e[sel]) / np.sum(e[sel] ** 2), 0.05, 1.0))
            residuo = d[sel] - k * e[sel]
            profilo[f"guadagno_{asse}"] = k
            profilo[f"rumore_{asse}"] = float(np.clip(np.std(residuo) * 0.5, 0.0, 3.0))
        # 97° percentile: taglia i picchi da teletrasporto/respawn
        profilo[f"vel_max_{asse}"] = float(np.clip(np.percentile(np.abs(d[combattimento]), 97), 3.0, ROTAZIONE_MAX))

    if "altezza_colpo" in nomi["x"]:
        h = col("x", "altezza_colpo")
        su_giocatore = col("x", "colpo_giocatore") > 0.5 if "colpo_giocatore" in nomi["x"] else np.zeros(len(h), bool)
        h = h[(h >= 0) & (su_giocatore == contro_giocatori)]
        if len(h) >= 10:
            profilo["altezza"] = float(np.median(h))
            print(f"  colpi a segno: {len(h)}")

    print(f"  correzione per tick: {profilo['guadagno_oriz'] * 100:.0f}% orizz., {profilo['guadagno_vert'] * 100:.0f}% vert.")
    print(f"  velocità massima: {profilo['vel_max_oriz']:.1f}°/tick orizz., {profilo['vel_max_vert']:.1f}°/tick vert.")
    print(f"  miri a {profilo['altezza'] * 100:.0f}% dell'altezza del bersaglio (0 = piedi, 100 = testa)")

    reazioni, clic = misura_reazioni(sessioni, nomi, colonne, contro_giocatori)
    if len(reazioni) >= 15:
        r = np.array(reazioni)
        print(f"  tempo di reazione ({len(r)} casi): tipico {np.median(r) * 50:.0f} ms, "
              f"veloce {np.percentile(r, 10) * 50:.0f} ms, lento {np.percentile(r, 90) * 50:.0f} ms")
        if len(clic) >= 10:
            print(f"  primo clic dopo che compare: tipico {np.median(clic) * 50:.0f} ms")
        campione = np.random.default_rng(0).choice(r, size=min(len(r), 300), replace=False)
        profilo["reazioni"] = [int(v) for v in campione]
    else:
        print(f"  ! Solo {len(reazioni)} reazioni misurate: il bot userà 200-300 ms standard")
    return profilo


def profilo_arco(dati, nomi, colonne):
    """Come tiri con l'arco: correzione della mira verso il punto giusto, scarto al rilascio, carica."""
    nec = ["arco_presente", "arco_in_mano", "arco_errore_oriz", "arco_errore_vert", "usando_oggetto"]
    if not all(n in nomi["o"] for n in nec) or "rilascio_arco" not in nomi["x"]:
        return None

    def col(prefisso, nome):
        return dati[:, colonne[prefisso][nomi[prefisso].index(nome)]]

    mira = (col("o", "arco_presente") > 0.5) & (col("o", "arco_in_mano") > 0.5) & (col("o", "usando_oggetto") > 0.5)
    rilasci_t = (col("x", "rilascio_arco") > 0) & (col("o", "arco_presente") > 0.5)
    print(f"\nProfilo arco: {mira.sum()} tick con l'arco teso verso un bersaglio, {rilasci_t.sum()} tiri")
    if mira.sum() < 100 or rilasci_t.sum() < 5:
        print("  ! Troppo pochi: il bot userà la rete per l'arco. Registra qualche tiro in più.")
        return None
    err_o, err_v = col("o", "arco_errore_oriz") * 180, col("o", "arco_errore_vert") * 90
    gira_o, gira_v = col("a", "gira_orizzontale") * ROTAZIONE_MAX, col("a", "gira_verticale") * ROTAZIONE_MAX
    p = {}
    for asse, e, d in (("oriz", err_o, gira_o), ("vert", err_v, gira_v)):
        sel = mira & (np.abs(e) > 0.5) & (np.abs(e) < 60)
        k, b = 0.3, 0.0
        if sel.sum() >= 30:
            # Retta con intercetta: con l'arco miri a "perfetto - scarto", non al punto perfetto
            k, b = np.linalg.lstsq(np.vstack([e[sel], np.ones(sel.sum())]).T, d[sel], rcond=None)[0]
            k = float(np.clip(k, 0.05, 1.0))
        p[f"guadagno_{asse}"] = k
        p[f"rumore_{asse}"] = float(np.clip(np.std(d[sel] - k * e[sel] - b) * 0.5, 0.0, 3.0)) if sel.sum() >= 30 else 0.3
        p[f"vel_max_{asse}"] = float(np.clip(np.percentile(np.abs(d[mira]), 97), 2.0, ROTAZIONE_MAX))
        # Scarto: quanto sei lontano dal punto perfetto quando rilasci (tu miri a "perfetto - scarto")
        p[f"scarto_{asse}"] = float(np.median(e[rilasci_t]))
    rilasci = col("x", "rilascio_arco")[rilasci_t].astype(int)
    p["rilasci"] = [int(v) for v in np.random.default_rng(0).choice(rilasci, size=min(len(rilasci), 300), replace=False)]
    print(f"  correzione per tick: {p['guadagno_oriz'] * 100:.0f}% orizz., {p['guadagno_vert'] * 100:.0f}% vert.")
    print(f"  quando rilasci sei a {p['scarto_oriz']:+.1f}° orizz. e {p['scarto_vert']:+.1f}° vert. dal punto perfetto")
    print(f"  carica al rilascio: tipica {np.median(rilasci) * 50:.0f} ms ({np.median(rilasci):.0f} tick, piena = 20)")
    return p


def profilo_puntamento(dati, nomi, colonne, etichetta, prefisso, col_mano, col_evento):
    """Profilo generico per palle di neve ("lancio_") e spleef ("spleef_"): correzione della mira
    verso il punto giusto e scarto medio nei momenti in cui agisci (lancio o rottura del blocco)."""
    nec = [f"{prefisso}presente", f"{prefisso}errore_oriz", f"{prefisso}errore_vert", col_mano]
    if not all(n in nomi["o"] for n in nec) or col_evento not in nomi["a"]:
        return None

    def col(pre, nome):
        return dati[:, colonne[pre][nomi[pre].index(nome)]]

    mira = (col("o", f"{prefisso}presente") > 0.5) & (col("o", col_mano) > 0.5)
    eventi = mira & (col("a", col_evento) > 0.5)
    print(f"\nProfilo {etichetta}: {mira.sum()} tick mirando, {eventi.sum()} azioni")
    if mira.sum() < 100 or eventi.sum() < 5:
        print(f"  ! Troppo pochi: per {etichetta} il bot userà la rete.")
        return None
    err_o, err_v = col("o", f"{prefisso}errore_oriz") * 180, col("o", f"{prefisso}errore_vert") * 90
    gira_o, gira_v = col("a", "gira_orizzontale") * ROTAZIONE_MAX, col("a", "gira_verticale") * ROTAZIONE_MAX
    p = {}
    for asse, e, d in (("oriz", err_o, gira_o), ("vert", err_v, gira_v)):
        sel = mira & (np.abs(e) > 0.5) & (np.abs(e) < 60)
        k, b = 0.3, 0.0
        if sel.sum() >= 30:
            k, b = np.linalg.lstsq(np.vstack([e[sel], np.ones(sel.sum())]).T, d[sel], rcond=None)[0]
            k = float(np.clip(k, 0.05, 1.0))
        p[f"guadagno_{asse}"] = k
        p[f"rumore_{asse}"] = float(np.clip(np.std(d[sel] - k * e[sel] - b) * 0.5, 0.0, 3.0)) if sel.sum() >= 30 else 0.3
        p[f"vel_max_{asse}"] = float(np.clip(np.percentile(np.abs(d[mira]), 97), 2.0, ROTAZIONE_MAX))
        p[f"scarto_{asse}"] = float(np.median(e[eventi]))
    p["rilasci"] = []
    print(f"  correzione per tick: {p['guadagno_oriz'] * 100:.0f}% orizz., {p['guadagno_vert'] * 100:.0f}% vert.;"
          f" scarto {p['scarto_oriz']:+.1f}° / {p['scarto_vert']:+.1f}°")
    return p


def profilo_rifornimento(sessioni):
    """Soup PvP: come ricarichi le zuppe dall'inventario (file *.rifornimenti.txt)."""
    ritardi, intervalli, chiusure, zuppe = [], [], [], []
    for sessione in sessioni:
        f = os.path.splitext(sessione)[0] + ".rifornimenti.txt"
        if not os.path.isfile(f):
            continue
        for riga in open(f, encoding="utf-8"):
            parti = riga.strip().split(",")
            if len(parti) < 3:
                continue
            try:
                durata, spostate = int(parti[0]), int(parti[1])
                passi = [int(v) for v in parti[2].split(";") if v]
            except ValueError:
                continue
            if spostate <= 0 or not passi:
                continue  # aperto l'inventario per altro
            ritardi.append(passi[0])
            intervalli.extend(passi[1:])
            chiusure.append(max(1, durata - sum(passi)))
            zuppe.append(spostate)
    print(f"\nRifornimenti di zuppe: {len(zuppe)}")
    if len(zuppe) < 3:
        print("  ! Troppo pochi: il bot non ricaricherà dall'inventario. Registra qualche partita di soup PvP.")
        return None
    if not intervalli:
        intervalli = ritardi[:]
    print(f"  primo spostamento dopo {np.median(ritardi) * 50:.0f} ms, poi una zuppa ogni {np.median(intervalli) * 50:.0f} ms,"
          f" chiudi dopo {np.median(chiusure) * 50:.0f} ms; sposti di solito {np.median(zuppe):.0f} zuppe")
    return {"ritardi_iniziali": ritardi, "intervalli": intervalli, "attesa_chiusura": chiusure, "zuppe": zuppe}


def profilo_mangiare(sessioni, nomi, colonne, percentile=65):
    """Quando mangi (mele d'oro, cibo): con quanta vita. Contano solo le mangiate finite (almeno 30 tick col
    destro tenuto): spesso inizi a vita piena e smetti dopo pochi tick, e il bot copiava anche quello.
    Il bot non prende e non mangia il cibo sopra il `percentile` della vita delle tue mangiate finite."""
    try:
        i_cibo = colonne["o"][nomi["o"].index("mano_cibo")]
        i_vita = colonne["o"][nomi["o"].index("vita")]
        i_tieni = colonne["a"][nomi["a"].index("tieni_destro")]
    except ValueError:
        return None
    vite, finite, tick = [], [], 0
    for d in sessioni:
        cibo, tieni = d[:, i_cibo] > 0.5, d[:, i_tieni] > 0.5
        inizi = np.where(cibo[1:] & tieni[1:] & ~tieni[:-1])[0] + 1
        for t in inizi:
            k = t
            while k < len(d) and cibo[k] and tieni[k]:
                k += 1
            vite.append(d[t, i_vita])
            if k - t >= 30:
                finite.append(d[t, i_vita])
        tick += len(d)
    v, f = np.array(vite), np.array(finite)
    print(f"\nMangiare: {len(v)} volte ({len(v) / max(1, tick / 1200):.1f} al minuto), {len(f)} finite")
    if len(f) < 5:
        print("  ! Troppo poche: il bot mangia quando lo decide la rete, a qualsiasi vita.")
        return None
    soglia = float(np.percentile(f, percentile))
    print(f"  a vita piena inizi il {np.mean(v >= 0.995) * 100:.0f}% delle volte, ma finisci solo il"
          f" {np.mean(f >= 0.995) / max(1e-9, np.mean(v >= 0.995)) * len(f) / len(v) * 100:.0f}% di quelle")
    print(f"  mangiate finite: vita tipica {np.median(f) * 20:.0f}/20; il bot non mangia sopra {soglia * 20:.1f}/20"
          f" (--mangia-sotto {percentile:g})")
    return {"vita_max": soglia, "vita_tipica": float(np.median(f))}


def statistiche_clic(dati, nomi, colonne):
    if "clic_sinistro" not in nomi["x"]:
        return
    def col(prefisso, nome):
        return dati[:, colonne[prefisso][nomi[prefisso].index(nome)]]
    clic = col("x", "clic_sinistro")
    combattimento = col("o", "bersaglio_presente") > 0.5 if "bersaglio_presente" in nomi["o"] else np.ones(len(clic), bool)
    secondi = combattimento.sum() / 20
    if secondi < 10:
        return
    cps = clic[combattimento].sum() / secondi
    colpi = col("x", "colpo")[combattimento].sum() if "colpo" in nomi["x"] else 0
    print(f"\nClic in combattimento: {cps:.1f} CPS medi, {int(colpi)} colpi a segno su "
          f"{int(clic[combattimento].sum())} clic sinistri")
    if "mano_canna" in nomi["o"]:
        canna = col("o", "mano_canna") > 0.5
        lanci = (col("x", "clic_destro") > 0) & canna
        print(f"Canna da pesca: in mano {canna.sum() / 20:.0f} s, {int(lanci.sum())} lanci/ritiri")
    if "slot_con_clic0" in nomi["a"]:
        slot_mano = np.argmax(dati[:, [colonne['a'][nomi['a'].index(f'slot{k}')] for k in range(9)]], axis=1)
        clic_t = col("a", "clic_sinistro") > 0.5
        # Cambio arma nel tick del colpo e ritorno allo slot di prima subito dopo
        scambi = sum(1 for t in range(1, len(slot_mano) - 1)
                     if clic_t[t] and slot_mano[t] != slot_mano[t - 1] and slot_mano[t + 1] == slot_mano[t - 1])
        print(f"Attribute swapping (cambio arma solo per il colpo): {scambi} volte")
    if "proiettile_presente" in nomi["o"]:
        pr = col("o", "proiettile_presente") > 0.5
        arrivi = int((pr[1:] & ~pr[:-1]).sum())
        mira = int((col("o", "minaccia_mira_mio_blocco") > 0.5).sum())
        crepe = int((col("o", "crepa_sotto_di_me") > 0).sum())
        print(f"Pericoli visti: {arrivi} proiettili in arrivo, {mira / 20:.0f} s con l'avversario che mira il tuo blocco, "
              f"{crepe / 20:.0f} s con il tuo blocco che si crepa")
    if "butta" in nomi["a"] and "zuppe_hotbar" in nomi["o"]:
        butta = int((col("a", "butta") > 0.5).sum())
        zuppa_mano = col("o", "mano_zuppa") > 0.5 if "mano_zuppa" in nomi["o"] else np.zeros(len(dati), bool)
        mangiate = int(((col("a", "clic_destro") > 0.5) & zuppa_mano).sum())
        if butta or mangiate:
            vita = col("o", "vita")[(col("a", "clic_destro") > 0.5) & zuppa_mano]
            extra = f", mangi di solito con {np.median(vita) * 20:.0f} di vita" if len(vita) else ""
            print(f"Soup PvP: {mangiate} zuppe usate, {butta} oggetti buttati{extra}")
    cambi = (np.diff(np.argmax(dati[:, [colonne['a'][nomi['a'].index(f'slot{k}')] for k in range(9)]], axis=1)) != 0).sum()
    print(f"Cambi di slot: {cambi} ({cambi / (len(dati) / 20 / 60):.1f} al minuto)")


def limiti_rotazione(sessioni, nomi, colonne):
    """I tuoi limiti reali: quanto giri al massimo in 1, 10, 20 e 100 tick (99,9° percentile).
    Il bot non li supera mai: evita che si metta a girare su sé stesso."""
    lim = {}
    for asse, nome in (("oriz", "gira_orizzontale"), ("vert", "gira_verticale")):
        j = colonne["a"][nomi["a"].index(nome)]
        for w in (1, 10, 20, 100):
            finestre = [np.abs(np.convolve(d[:, j] * ROTAZIONE_MAX, np.ones(w), "valid"))
                        for d in sessioni if len(d) >= w]
            if finestre:
                lim[f"{asse}_{w}"] = float(np.percentile(np.concatenate(finestre), 99.9))
    print("\nLimiti di rotazione orizzontale: " + ", ".join(f"{lim[f'oriz_{w}']:.0f}° su {w} tick"
                                                           for w in (1, 10, 20, 100) if f"oriz_{w}" in lim))
    return lim


def strati_di(rete):
    strati = []
    lineari = [m for m in rete.strati if isinstance(m, nn.Linear)]
    for i, lin in enumerate(lineari):
        strati.append({
            "pesi": lin.weight.detach().cpu().numpy().round(6).tolist(),
            "bias": lin.bias.detach().cpu().numpy().round(6).tolist(),
            "attivazione": "relu" if i < len(lineari) - 1 else "lineare",
        })
    return strati


def _lineare(lin, attivazione):
    return {"pesi": lin.weight.detach().cpu().numpy().round(6).tolist(),
            "bias": lin.bias.detach().cpu().numpy().round(6).tolist(),
            "attivazione": attivazione}


def gru_di(rete):
    """La GRU per la mod: pesi come in PyTorch (porte in ordine r, z, n), letti da ReteNeurale.java."""
    g = rete.gru

    def t(p):
        return p.detach().cpu().numpy().round(6).tolist()
    return {
        "nascosti": g.hidden_size,
        "ingresso": _lineare(rete.ingresso, "relu"),
        "pesi_ingresso": t(g.weight_ih_l0), "pesi_stato": t(g.weight_hh_l0),
        "bias_ingresso": t(g.bias_ih_l0), "bias_stato": t(g.bias_hh_l0),
        "misto": _lineare(rete.misto, "relu"),
        "finale": _lineare(rete.finale, "lineare"),
    }


def pesi_di(rete):
    return {"gru": gru_di(rete)} if isinstance(rete, ReteGRU) else {"strati": strati_di(rete)}


def esporta(rete, media, dev, nomi_oss, nomi_az, profilo, profilo_pvp, percorso, arco=None, lancio=None, pala=None,
            rifornimento=None, altre=(), limiti=None, nascosti=(), mangiare=None):
    modello = {
        # versione 2 = rete con memoria (GRU): le mod vecchie non la sanno leggere e lo dicono, invece di sbagliare
        "versione": 2 if isinstance(rete, ReteGRU) else 1,
        "rotazione_max": ROTAZIONE_MAX,
        "ingressi": nomi_oss,
        "uscite": nomi_az + NOMI_EXTRA,
        "mdn": {"k": K_MDN, "inizio": len(nomi_az)},
        "media": media.round(6).tolist(),
        "dev": dev.round(6).tolist(),
        **pesi_di(rete),
        "altre_reti": [pesi_di(r) for r in altre],
        "limiti_rotazione": limiti,
        "profilo_mira": profilo,
        "profilo_mira_pvp": profilo_pvp,
        "profilo_arco": arco,
        "profilo_lancio": lancio,
        "profilo_pala": pala,
        "profilo_rifornimento": rifornimento,
        "profilo_mangiare": mangiare,
        # Ingressi che la rete non ha mai visto in allenamento: la mod (e valuta.py) li mette al valore medio
        "ingressi_nascosti": list(nascosti),
    }
    os.makedirs(os.path.dirname(os.path.abspath(percorso)), exist_ok=True)
    with open(percorso, "w", encoding="utf-8") as f:
        json.dump(modello, f)


def scegli_dispositivo(scelta):
    """CPU o GPU NVIDIA (CUDA). Con "auto" usa la GPU se PyTorch la vede."""
    if scelta == "cuda" and not torch.cuda.is_available():
        sys.exit("--dispositivo cuda, ma PyTorch non vede nessuna GPU NVIDIA. Probabilmente hai installato la versione"
                 " di PyTorch solo per CPU: guarda requirements.txt per installare quella con CUDA.")
    if scelta == "cpu" or not torch.cuda.is_available():
        print("Alleno sulla CPU" + ("" if scelta == "cpu" else " (nessuna GPU NVIDIA trovata da PyTorch)"))
        return torch.device("cpu")
    nome = torch.cuda.get_device_name(0)
    memoria = torch.cuda.get_device_properties(0).total_memory / 2 ** 30
    print(f"Alleno sulla GPU: {nome} ({memoria:.1f} GB)")
    # TF32 sulle GPU RTX 30xx e successive: moltiplicazioni molto più veloci, differenza trascurabile
    torch.backends.cuda.matmul.allow_tf32 = True
    torch.backends.cudnn.allow_tf32 = True
    return torch.device("cuda")


def main():
    ap = argparse.ArgumentParser(description="Allena il bot che gioca come te")
    ap.add_argument("--dati", required=True, help="cartella con i file sessione_*.csv")
    ap.add_argument("--correzioni", default=None,
                    help="cartella con le correzioni fatte con il tasto G (di base: 'correzioni' accanto a --dati,"
                         " se esiste)")
    ap.add_argument("--peso-correzioni", type=float, default=3.0,
                    help="quanto conta un tick di correzione rispetto a un tick delle registrazioni normali")
    ap.add_argument("--uscita", default="modello.json", help="dove salvare il modello")
    ap.add_argument("--epoche", type=int, default=40)
    ap.add_argument("--nascosti", type=int, default=256, help="neuroni per strato nascosto")
    ap.add_argument("--lotto", type=int, default=512)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--peso-rotazione", type=float, default=10.0)
    ap.add_argument("--peso-clic", type=float, default=1.0,
                    help="quanto contano di più, in allenamento, i tick in cui clicchi (1 = nessun peso). Alla fine la"
                         " frequenza dei clic viene riportata alla tua. Prova del 10/12/2026 con 4: in valuta.py non"
                         " colpiva di più (67 colpi contro 73 su 10 partite), quindi di base è spento")
    ap.add_argument("--validazione", type=float, default=0.15)
    ap.add_argument("--semi", type=int, default=3, help="quanti allenamenti fare per tenere il migliore")
    ap.add_argument("--media", action="store_true", help="usa la media delle reti se in validazione va meglio")
    ap.add_argument("--nascondi-memoria", type=float, default=0.3,
                    help="quanto spesso nascondere il ricordo delle ultime rotazioni durante l'allenamento (0 = mai)")
    ap.add_argument("--nascondi-azioni", type=float, default=1.0,
                    help="quanto spesso nascondere alla rete i tasti, i clic e gli slot dei 5 tick prima (1 = sempre, anche"
                         " in gioco). Se li vede, impara \"rifaccio quello che ho appena fatto\" e in partita si blocca: va"
                         " sempre indietro, fa strafe da un lato solo, smette di cliccare e di saltare. 0 = comportamento vecchio")
    ap.add_argument("--mangia-sotto", type=float, default=65,
                    help="il bot mangia solo sotto questo percentile della vita delle tue mangiate finite (100 = nessun"
                         " limite; più basso = mangia solo quando è più ferito)")
    ap.add_argument("--hotbar-fissa", action="store_true",
                    help="non mescolare gli slot in allenamento: la rete impara i numeri degli slot (comportamento vecchio,"
                         " se sposti la canna in un altro slot il bot non la prende più)")
    ap.add_argument("--nascondi-hotbar-attuale", action="store_true",
                    help="nasconde slot attuale e oggetto in mano: la rete sceglie in base agli oggetti disponibili")
    ap.add_argument("--vedi-velocita", action="store_true",
                    help="lascia vedere alla rete la tua velocità, lo scatto e l'accovacciato. Di base sono nascosti per lo"
                         " stesso motivo dei tasti: il bot che va indietro vede di andare indietro e continua")
    ap.add_argument("--rete", choices=("gru", "densa"), default="gru",
                    help="gru = rete con memoria (consigliata); densa = la rete di prima, senza memoria")
    ap.add_argument("--sequenza", type=int, default=64,
                    help="GRU: quanti tick consecutivi vede in ogni esempio (64 = 3,2 secondi)")
    ap.add_argument("--dispositivo", choices=("auto", "cpu", "cuda"), default="auto",
                    help="dove allenare: auto = la GPU NVIDIA se c'è (molto più veloce), altrimenti la CPU")
    ap.add_argument("--riscaldamento", type=int, default=16,
                    help="GRU: primi tick di ogni sequenza che servono solo a riempire la memoria (non contano nell'errore)")
    args = ap.parse_args()
    if args.rete == "gru" and not 0 <= args.riscaldamento < args.sequenza:
        sys.exit("--riscaldamento deve essere più piccolo di --sequenza")

    disp = scegli_dispositivo(args.dispositivo)

    print("Carico i dati...")
    minimo_allena = args.sequenza if args.rete == "gru" else 20
    nomi, colonne, allen, valid, pezzi_allen, pezzi_valid, percorsi_allen = carica_dati(
        args.dati, args.validazione, minimo_allena)
    nomi_oss, nomi_az = nomi["o"], nomi["a"]
    g = gruppi(nomi_az)
    if args.peso_clic <= 0:
        sys.exit("--peso-clic deve essere maggiore di 0")
    si_no, categoriali, gira = g
    minuti = (len(allen) + len(valid)) / 20 / 60
    print(f"Totale: {len(allen) + len(valid)} tick = {minuti:.1f} minuti di gioco")
    if minuti < 30:
        print("  ! Pochi dati: il bot sarà goffo. Più registri (ore, non minuti), meglio gioca.")

    x_all, y_all = allen[:, colonne["o"]], allen[:, colonne["a"]]
    x_val, y_val = valid[:, colonne["o"]], valid[:, colonne["a"]]

    media = x_all.mean(axis=0)
    dev = x_all.std(axis=0)
    # Hotbar mescolata (vedi mescola_hotbar): gli slot devono avere la stessa scala, altrimenti "canna nello
    # slot 2" e "canna nello slot 3" sarebbero numeri diversi per la rete anche dopo averli scambiati
    gruppi_o = gruppi_slot(nomi_oss)
    gruppi_a = gruppi_slot(nomi_az)
    if not args.hotbar_fissa and len(gruppi_o):
        for cols in gruppi_o:
            media[cols] = x_all[:, cols].mean()
            dev[cols] = x_all[:, cols].std()
        print(f"Hotbar mescolata in allenamento: la rete sceglie l'oggetto (canna, spada...), non il numero dello slot")
    dev[dev < 1e-4] = 1.0

    def tens(a):
        # Tutti i dati vanno subito sul dispositivo (GPU): così non vengono ricopiati a ogni lotto
        return torch.from_numpy(np.ascontiguousarray(a)).to(disp)

    xa, ya = tens((x_all - media) / dev), tens(y_all)
    xv, yv = tens((x_val - media) / dev), tens(y_val)
    # Validazione per sessione (la GRU la scorre un pezzo alla volta, in ordine)
    xv_pezzi = [tens((p[:, colonne["o"]] - media) / dev) for p in pezzi_valid]
    lunghezze_allen = [len(p) for p in pezzi_allen]

    # Correzioni (tasto G): si aggiungono in coda ai dati di allenamento, ognuna come pezzo a sé.
    # Peso per tick: 1 = registrazione normale, 0 = contesto (giocava il bot), --peso-correzioni = correzione tua.
    cartella_corr = args.correzioni or os.path.join(os.path.dirname(os.path.abspath(args.dati)), "correzioni")
    pezzi_corr, maschere_corr = carica_correzioni(cartella_corr, args.dati)
    pesi_tick = np.ones(len(x_all), np.float32)
    if pezzi_corr:
        if args.peso_correzioni <= 0:
            sys.exit("--peso-correzioni deve essere maggiore di 0")
        xc = np.concatenate([p[:, colonne["o"]] for p in pezzi_corr])
        yc = np.concatenate([p[:, colonne["a"]] for p in pezzi_corr])
        mc = np.concatenate(maschere_corr)
        xa = torch.cat([xa, tens((xc - media) / dev)])
        ya = torch.cat([ya, tens(yc)])
        pesi_tick = np.concatenate([pesi_tick, np.where(mc, args.peso_correzioni, 0.0).astype(np.float32)])
        lunghezze_allen += [len(p) for p in pezzi_corr]
        corti = sum(1 for p in pezzi_corr if args.rete == "gru" and len(p) < args.sequenza)
        print(f"Correzioni: {len(pezzi_corr)} ({mc.sum()} tick tuoi = {mc.sum() / 20:.0f} s), peso {args.peso_correzioni:g}"
              + (f"; {corti} troppo corte per la GRU (< {args.sequenza} tick) e saltate" if corti else ""))
    else:
        print(f"Correzioni: nessuna (cartella {cartella_corr})")
    pesi_t = tens(pesi_tick)

    # Indici del "ricordo" delle ultime rotazioni: durante l'allenamento lo nascondiamo a caso,
    # così la rete impara a girarsi per dove sta l'avversario e non solo per inerzia
    # (senza questo, in partita poteva mettersi a girare su sé stessa).
    idx_memoria_giro = [i for i, n in enumerate(nomi_oss) if re.fullmatch(r"prima\d+_gira_(orizzontale|verticale)", n)]

    idx_memoria_t = torch.tensor(idx_memoria_giro, dtype=torch.long, device=disp)
    # Tasti, clic e slot dei tick prima (tutto il "ricordo" tranne le rotazioni)
    idx_azioni_passate = [i for i, n in enumerate(nomi_oss) if n.startswith("prima") and i not in idx_memoria_giro]
    idx_azioni_t = torch.tensor(idx_azioni_passate, dtype=torch.long, device=disp)
    # Il tuo stato di movimento è l'effetto dei tasti del tick prima: stesso problema delle azioni passate
    idx_stato = [] if args.vedi_velocita else [nomi_oss.index(n) for n in STATO_NASCOSTO if n in nomi_oss]
    idx_hotbar = []
    if args.nascondi_hotbar_attuale:
        idx_hotbar = [i for i, n in enumerate(nomi_oss)
                      if re.fullmatch(r"slot[0-8]_attuale", n)
                      or n.startswith("mano_") and not n.startswith("mano_sinistra_")]
    idx_sempre = ((idx_azioni_passate if args.nascondi_azioni >= 1.0 else []) + idx_stato + idx_hotbar)
    idx_sempre_t = torch.tensor(idx_sempre, dtype=torch.long, device=disp)
    nascosti_sempre = [nomi_oss[i] for i in idx_sempre]
    if nascosti_sempre:
        print(f"Nascosti alla rete, anche in gioco: {len(nascosti_sempre)} ingressi"
              f" (tasti/clic/slot dei tick prima{'' if args.vedi_velocita else ', tua velocità, scatto, accovacciato'}"
              f"{', slot attuale e oggetto in mano' if idx_hotbar else ''})")

    # Clic: sono pochi tick (il 5-10%), quindi senza pesi alla rete basta "cliccare ogni tanto, a caso".
    # Pesandoli di più impara meglio in quali tick cliccare (mirino sul bersaglio, attacco ricaricato...).
    clic_az = [k for k in si_no if nomi_az[k] in ("clic_sinistro", "clic_destro")]
    pesi_si_no = torch.tensor([args.peso_clic if k in clic_az else 1.0 for k in si_no], device=disp)

    def perd(uscita, obiettivo):
        return perdita(uscita, obiettivo, g, args.peso_rotazione, pesi_si_no)

    def perd_pesata(uscita, obiettivo, pesi):
        """Errore con un peso per tick: calcolato a parte per ogni valore di peso (registrazioni normali,
        correzioni) e poi combinato. I tick con peso 0 (contesto delle correzioni) non contano."""
        totale, somma_pesi = 0.0, 0.0
        for w in torch.unique(pesi):
            if w <= 0:
                continue
            m = pesi == w
            n = m.sum()
            totale = totale + w * n * perd(uscita[m], obiettivo[m])
            somma_pesi = somma_pesi + w * n
        return totale / somma_pesi if somma_pesi > 0 else None

    def correggi_clic(r):
        """Con il peso p la rete sovrastima i clic: il suo logit è spostato di log(p). Lo togliamo dal bias
        dell'ultimo strato, così la probabilità di clic torna quella vera (quanto clicchi tu) e resta
        solo il guadagno: i clic finiscono nei tick giusti."""
        if args.peso_clic == 1.0 or not clic_az:
            return
        ultimo = r.finale if isinstance(r, ReteGRU) else r.strati[-1]
        with torch.no_grad():
            ultimo.bias[clic_az] -= float(np.log(args.peso_clic))

    def nascondi_memoria(xb):
        """Azzera a caso il ricordo delle ultime rotazioni e (di base sempre) quello di tasti, clic e slot
        (xb: tick x ingressi, o lotto x tick x ingressi). Azzerato = valore medio, dopo la normalizzazione."""
        nasc_giro = args.nascondi_memoria > 0 and idx_memoria_giro
        nasc_az = 0 < args.nascondi_azioni < 1.0 and idx_azioni_passate
        if not nasc_giro and not nasc_az and not idx_sempre:
            return xb
        xb = xb.clone()
        if idx_sempre:
            xb[..., idx_sempre_t] = 0
        if nasc_giro:
            tieni = (torch.rand(xb.shape[:-1], device=xb.device) >= args.nascondi_memoria).unsqueeze(-1).to(xb.dtype)
            xb[..., idx_memoria_t] = xb[..., idx_memoria_t] * tieni
        if nasc_az:
            tieni = (torch.rand(xb.shape[:-1], device=xb.device) >= args.nascondi_azioni).unsqueeze(-1).to(xb.dtype)
            xb[..., idx_azioni_t] = xb[..., idx_azioni_t] * tieni
        return xb

    def senza_nascosti(pezzi):
        """Per validazione e resoconto: gli ingressi nascosti sempre valgono il valore medio, come in gioco."""
        if not nascosti_sempre:
            return pezzi
        fuori = []
        for p in pezzi:
            p = p.clone()
            p[..., idx_sempre_t] = 0
            fuori.append(p)
        return fuori

    g_o_t = torch.tensor(gruppi_o, dtype=torch.long, device=disp)
    g_a_t = torch.tensor(gruppi_a, dtype=torch.long, device=disp)

    def indici_mescolati(gruppi, n, inv):
        """Per ogni esempio, da quale colonna prendere ogni colonna dopo aver rimescolato gli slot."""
        src = torch.arange(n, device=disp).expand(inv.shape[0], n).clone()
        if len(gruppi):
            src[:, gruppi.reshape(-1)] = gruppi[:, inv].permute(1, 0, 2).reshape(inv.shape[0], -1)
        return src

    def mescola_hotbar(xb, yb):
        """Scambia a caso gli slot della hotbar (uno scambio diverso per ogni esempio, uguale per tutti i suoi
        tick): contenuto degli slot, slot in mano e slot scelto si spostano insieme. Senza, la rete impara
        "per la canna premo il 3" e se sposti la canna in un altro slot non la prende più."""
        if args.hotbar_fissa or not len(gruppi_o):
            return xb, yb
        f = xb.shape[0]
        inv = torch.argsort(torch.rand(f, 9, device=disp), dim=1)
        so, sa = indici_mescolati(g_o_t, xb.shape[-1], inv), indici_mescolati(g_a_t, yb.shape[-1], inv)
        if xb.dim() == 3:
            so = so[:, None, :].expand(-1, xb.shape[1], -1)
            sa = sa[:, None, :].expand(-1, yb.shape[1], -1)
        return torch.gather(xb, -1, so), torch.gather(yb, -1, sa)

    def epoca_densa(rete, ottim):
        utili = (pesi_t > 0).nonzero(as_tuple=True)[0]  # il contesto delle correzioni non serve alla rete densa
        ordine = utili[torch.randperm(len(utili), device=disp)]
        totale = 0.0
        for i in range(0, len(ordine), args.lotto):
            idx = ordine[i:i + args.lotto]
            ottim.zero_grad()
            xb, yb = mescola_hotbar(xa[idx], ya[idx])
            l = perd_pesata(rete(nascondi_memoria(xb)), yb, pesi_t[idx])
            l.backward()
            ottim.step()
            totale += l.item() * len(idx)
        return totale / len(ordine)

    def epoca_gru(rete, ottim, gen):
        # Esempi = finestre di tick consecutivi. Ogni finestra parte con la memoria vuota: i primi
        # "riscaldamento" tick la riempiono e non contano nell'errore. Le finestre si sovrappongono
        # proprio di quei tick, così ogni tick viene allenato una volta per epoca.
        lung, risc = args.sequenza, args.riscaldamento
        inizi = finestre(lunghezze_allen, lung, lung - risc, gen)
        inizi = inizi[torch.randperm(len(inizi), generator=gen)].to(disp)
        per_lotto = max(1, args.lotto // (lung - risc))
        passi = torch.arange(lung, device=disp)
        totale, contati = 0.0, 0
        for i in range(0, len(inizi), per_lotto):
            idx = inizi[i:i + per_lotto, None] + passi  # (finestre, tick)
            xb, yb = mescola_hotbar(xa[idx], ya[idx])
            out, _ = rete(nascondi_memoria(xb))
            out = out[:, risc:].reshape(-1, out.shape[-1])
            obiettivo = yb[:, risc:].reshape(-1, yb.shape[-1])
            ottim.zero_grad()
            l = perd_pesata(out, obiettivo, pesi_t[idx[:, risc:].reshape(-1)])
            if l is None:  # finestra di solo contesto
                continue
            l.backward()
            nn.utils.clip_grad_norm_(rete.parameters(), 1.0)  # le GRU a volte "esplodono" senza
            ottim.step()
            totale += l.item() * len(obiettivo)
            contati += len(obiettivo)
        return totale / max(1, contati)

    xv_pezzi = senza_nascosti(xv_pezzi)

    def allena_rete(seme):
        torch.manual_seed(seme)
        gen = torch.Generator().manual_seed(seme)
        classe = ReteGRU if args.rete == "gru" else Rete
        rete = classe(len(nomi_oss), len(nomi_az) + len(NOMI_EXTRA), args.nascosti).to(disp)
        ottim = torch.optim.AdamW(rete.parameters(), lr=args.lr, weight_decay=1e-4)
        migliore, stato_migliore, pazienza = float("inf"), None, 0
        for epoca in range(1, args.epoche + 1):
            rete.train()
            errore = epoca_gru(rete, ottim, gen) if args.rete == "gru" else epoca_densa(rete, ottim)
            rete.eval()
            lv = perd(uscite_rete(rete, xv_pezzi), yv).item() if len(xv) else errore
            print(f"Epoca {epoca:3d}  errore allenamento {errore:.4f}  validazione {lv:.4f}")
            if lv < migliore - 1e-4:
                migliore, pazienza = lv, 0
                stato_migliore = {k: v.clone() for k, v in rete.state_dict().items()}
            else:
                pazienza += 1
                if pazienza >= 6:
                    print("La validazione non migliora più: mi fermo.")
                    break
        rete.load_state_dict(stato_migliore)
        rete.eval()
        return rete, migliore

    # Più allenamenti con partenze diverse: si tiene il migliore (e, se conviene, la media delle loro decisioni)
    reti = []
    for k in range(args.semi):
        if args.semi > 1:
            print(f"\n--- Allenamento {k + 1} di {args.semi} ---")
        reti.append(allena_rete(k))
    reti.sort(key=lambda r: r[1])
    rete = reti[0][0]
    altre = []
    if len(reti) > 1:
        print("\nRisultati (validazione, più basso = meglio):", ", ".join(f"{r[1]:.4f}" for r in reti))
        with torch.no_grad():
            uscite = [uscite_rete(r[0], xv_pezzi) for r in reti]
            ens = uscite[0].clone()
            ens[:, :len(nomi_az)] = torch.stack([u[:, :len(nomi_az)] for u in uscite]).mean(dim=0)
            l_ens = perd(ens, yv).item()
        print(f"Media delle {len(reti)} reti: {l_ens:.4f}")
        if args.media and l_ens < reti[0][1]:
            altre = [r[0] for r in reti[1:]]
            print("  -> uso la media delle reti per le decisioni, e la mano della rete migliore")
        else:
            print("  -> uso solo la rete migliore" + ("" if args.media else
                  " (la media si attiva con --media: nelle prove su partite mai viste non migliorava)"))

    for r in [rete] + list(altre):
        correggi_clic(r)
    if clic_az and args.peso_clic != 1.0:
        print(f"\nClic pesati x{args.peso_clic:g} in allenamento, poi riportati alla tua frequenza")

    # Resoconto: quanto spesso fai ogni azione vs quanto la rete la sceglie
    if len(xv):
        with torch.no_grad():
            out = uscite_rete(rete, xv_pezzi)
            if altre:
                out[:, :len(nomi_az)] = torch.stack([uscite_rete(r, xv_pezzi)[:, :len(nomi_az)]
                                                     for r in [rete] + altre]).mean(dim=0)
        prob = torch.sigmoid(out[:, si_no]).cpu().numpy()
        vere = yv[:, si_no].cpu().numpy()
        print("\nAzione          tu lo fai   rete (media)   accuratezza")
        for j, k in enumerate(si_no):
            acc = ((prob[:, j] > 0.5) == (vere[:, j] > 0.5)).mean()
            print(f"{nomi_az[k]:<15} {vere[:, j].mean() * 100:8.1f}%   {prob[:, j].mean() * 100:10.1f}%   {acc * 100:9.1f}%")
        # Clic nei momenti giusti: che parte dei clic sinistri cade con il mirino su un'entità
        if "clic_sinistro" in nomi_az and "mirino_su_entita" in nomi_oss:
            j = si_no.index(nomi_az.index("clic_sinistro"))
            mirino = x_val[:, nomi_oss.index("mirino_su_entita")] > 0.5
            if vere[:, j].sum() > 0 and prob[:, j].sum() > 0:
                print(f"Clic sinistri con il mirino su un'entità: tu {vere[mirino, j].sum() / vere[:, j].sum() * 100:.0f}%,"
                      f" rete {prob[mirino, j].sum() / prob[:, j].sum() * 100:.0f}%")
        for gruppo in categoriali:
            righe = yv[:, gruppo].sum(dim=1) > 0.5
            if righe.any():
                acc = (out[righe][:, gruppo].argmax(dim=1) == yv[righe][:, gruppo].argmax(dim=1)).float().mean().item()
                nome = "Slot con cui clicchi" if "clic" in nomi_az[gruppo[0]] else "Slot della hotbar"
                print(f"{nome} indovinato: {acc * 100:.1f}%")
        if gira:
            errore_gradi = (out[:, gira] - yv[:, gira]).abs().mean(dim=0).cpu().numpy() * ROTAZIONE_MAX
            fermo_vero = (yv[:, gira].abs() < SOGLIA_FERMO).all(dim=1).float().mean().item()
            fermo_rete = torch.sigmoid(out[:, len(nomi_az)]).mean().item()
            print(f"Mouse fermo: tu {fermo_vero * 100:.0f}% dei tick, la rete {fermo_rete * 100:.0f}%")
            print(f"Errore medio rotazione (rete): {errore_gradi[0]:.2f}° orizzontale, {errore_gradi[1]:.2f}° verticale per tick")

    statistiche_clic(allen, nomi, colonne)
    profilo = profilo_mira(allen, nomi, colonne, contro_giocatori=False, sessioni=pezzi_allen)
    profilo_pvp = profilo_mira(allen, nomi, colonne, contro_giocatori=True, sessioni=pezzi_allen)
    arco = profilo_arco(allen, nomi, colonne)
    rifornimento = profilo_rifornimento(percorsi_allen)
    lancio = profilo_puntamento(allen, nomi, colonne, "palle di neve", "lancio_", "lancio_in_mano", "clic_destro")
    pala = profilo_puntamento(allen, nomi, colonne, "spleef (pala)", "spleef_", "spleef_pala_in_mano", "tieni_sinistro")
    if pala is not None and "spleef_previsto_errore_oriz" in nomi["o"]:
        # Anticipi l'avversario? Confronta quanto miri vicino al blocco attuale e a quello previsto
        def c(n, pre="o"):
            return allen[:, colonne[pre][nomi[pre].index(n)]]
        sel = ((c("spleef_presente") > 0.5) & (c("spleef_pala_in_mano") > 0.5) & (c("tieni_sinistro", "a") > 0.5)
               & (c("spleef_previsto_diverso") > 0.5))
        if sel.sum() >= 20:
            attuale = np.hypot(c("spleef_errore_oriz")[sel] * 180, c("spleef_errore_vert")[sel] * 90)
            previsto = np.hypot(c("spleef_previsto_errore_oriz")[sel] * 180, c("spleef_previsto_errore_vert")[sel] * 90)
            pala["anticipa"] = bool(np.median(previsto) < np.median(attuale))
            print(f"  quando l'avversario corre miri {'dove sta andando' if pala['anticipa'] else 'dove si trova'} "
                  f"(errore mediano {np.median(previsto):.1f}° vs {np.median(attuale):.1f}°)")
    limiti = limiti_rotazione(pezzi_allen, nomi, colonne)
    mangiare = profilo_mangiare(pezzi_allen, nomi, colonne, args.mangia_sotto)
    esporta(rete, media, dev, nomi_oss, nomi_az, profilo, profilo_pvp, args.uscita, arco, lancio, pala, rifornimento,
            altre, limiti, nascosti_sempre, mangiare)
    print(f"\nModello salvato in {os.path.abspath(args.uscita)}")
    print("In gioco premi B per far giocare il bot.")


if __name__ == "__main__":
    main()
