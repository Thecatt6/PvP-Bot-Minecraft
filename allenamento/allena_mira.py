"""
Allena la "rete solo mira": una rete piccola che impara SOLO come muovi il mouse, dalle tue registrazioni.

Perché una rete a parte: la rete grande ha imparato tasti e mira insieme. Quando i tasti li decidono le regole
(modalità Regole ottimali / Rete + ottimali) si trova in situazioni che non ha mai visto e la mira oscilla.
Questa rete invece riceve il movimento come DATO (la tua velocità e i tasti premuti in questo tick, che in gioco
vengono dalle regole) e impara "dato come mi sto muovendo, come miri tu". Così la mira resta tua qualunque
cosa decidano le regole, e l'aggancio della mira si può tenere basso.

Cosa vede (ingressi):
  - l'avversario: dove sta, quanto è lontano, errore della tua mira verso di lui, come si muove, se ti guarda,
    se è stato colpito (giocatore più vicino, mob più vicino, bersaglio nel mirino)
  - tu: velocità, salto/terra, inclinazione della testa, ricarica dell'attacco, se sei stato colpito, cosa hai in mano
  - i tuoi ultimi 5 giri del mouse
  - i tasti di questo tick (avanti, indietro, lati, salto, scatto, clic...)
Cosa fa (uscita): una miscela di gaussiane per il giro orizzontale e verticale INSIEME (una componente sceglie
tutti e due gli assi, come nei bot di Riot/modl.ai) più la probabilità che il mouse resti fermo.

Trucchi presi dagli articoli sui bot "umani":
  - i tick in cui l'avversario è lontano dal mirino (recuperi) pesano di più (Farhang: senza, la mira si blocca
    a guardare il cielo o il terreno)
  - il ricordo degli ultimi giri viene nascosto a caso in allenamento (non gira solo per inerzia)
  - le correzioni fatte col tasto G mentre gioca il bot pesano di più (esempi proprio dove sbagliava)

Uso:
    python allena_mira.py --dati "...\\autoattacco\\dati" --uscita "...\\autoattacco\\mira.json"

Il file mira.json va nella cartella autoattacco dell'istanza, accanto a modello.json. La mod lo carica quando
accendi il bot (messaggio "mira: tua").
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

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mira_comune import ROTAZIONE_MAX, dividi_sessioni, intestazione_csv, intestazione_normalizzata, leggi_csv  # noqa: E402

# ---------------------------------------------------------------- ingressi

SE_STESSO = ["a_terra", "in_acqua", "vel_avanti", "vel_destra", "vel_su", "ricarica_attacco", "colpito", "inclinazione",
             "scatta", "accovacciato", "mirino_su_entita", "mirino_su_giocatore", "tick_da_colpo_dato",
             "tick_da_colpo_ricevuto", "usando_oggetto", "canna_lanciata"]
PREFISSI = ("bersaglio_", "giocatore0_", "mob0_", "mano_")
TASTI = ["avanti", "indietro", "sinistra", "destra", "salto", "scatto", "accovacciato", "clic_sinistro", "clic_destro",
         "tieni_destro"]
SOGLIA_FERMO = 0.05 / ROTAZIONE_MAX  # sotto 0.05 gradi per tick = mouse fermo
PUNTI_PROFILO_FOTOGRAMMI = 17
MIN_TICK_PROFILO_FOTOGRAMMI = 20


def scegli_ingressi(intestazione):
    """Nomi delle colonne usate, nell'ordine: osservazioni ("o:nome") e poi tasti di questo tick ("a:nome")."""
    oss = [n[2:] for n in intestazione if n.startswith("o_")]
    scelti = [n for n in oss if n in SE_STESSO or n.startswith(PREFISSI)
              or re.fullmatch(r"prima\d+_gira_(orizzontale|verticale)", n)]
    az = [n[2:] for n in intestazione if n.startswith("a_")]
    tasti = [t for t in TASTI if t in az]
    return ["o:" + n for n in scelti] + ["a:" + t for t in tasti]


# ---------------------------------------------------------------- dati

class Pezzo:
    """Un tratto di partita: ingressi grezzi, giro vero (normalizzato su 60°) e peso di ogni tick."""

    def __init__(self, x, y, w, nome):
        self.x, self.y, self.w, self.nome = x, y, w, nome


def colonna(intest, nome):
    return intest.index(nome) if nome in intest else -1


def pesi_tick(intest, dati, peso_fuori, peso_recupero):
    """1 in combattimento, peso_fuori lontano da tutti, peso_recupero se l'avversario è lontano dal mirino."""
    def c(n):
        i = colonna(intest, "o_" + n)
        return dati[:, i] if i >= 0 else np.zeros(len(dati), np.float32)
    giocatore = (c("giocatore0_presente") > 0.5) & (c("giocatore0_distanza") * 24 < 12)
    mob = (c("mob0_presente") > 0.5) & (c("mob0_visibile") > 0.5) & (c("mob0_distanza") * 16 < 8)
    bersaglio = c("bersaglio_presente") > 0.5
    combatte = giocatore | mob | bersaglio
    err = np.where(bersaglio, np.abs(c("bersaglio_errore_oriz")) * 180,
                   np.where(giocatore, np.abs(c("giocatore0_errore_oriz")) * 180, 0))
    w = np.where(combatte, 1.0, peso_fuori).astype(np.float32)
    w[combatte & (err > 20)] *= peso_recupero
    return w, combatte


def carica_profilo_fotogrammi(cartella_dati, intervalli):
    """Curva mediana del movimento dentro un tick, appresa dai CSV laterali delle registrazioni J."""
    directory = os.path.join(cartella_dati, "fotogrammi")
    griglia = np.linspace(0.0, 1.0, PUNTI_PROFILO_FOTOGRAMMI)
    profili = {None: ([], []), False: ([], []), True: ([], [])}
    for sessione, inizio, fine in sorted(set(intervalli)):
        percorso = os.path.join(directory, sessione)
        if not os.path.isfile(percorso):
            continue
        try:
            intestazione, dati = leggi_csv(os.path.join(cartella_dati, sessione))
            _, in_combat = pesi_tick(intestazione, dati, 0.0, 1.0)
        except (OSError, csv.Error, ValueError) as e:
            print(f"  ! profilo fotogrammi ignorato: sessione illeggibile {sessione}: {e}")
            continue
        gruppi = {}
        try:
            with open(percorso, newline="", encoding="utf-8") as f:
                lettore = csv.DictReader(f)
                richieste = {"tick", "frame", "tempo_ns", "yaw_delta", "pitch_delta"}
                if not richieste.issubset(lettore.fieldnames or []):
                    print(f"  ! profilo fotogrammi ignorato: intestazione inattesa in {sessione}")
                    continue
                ha_smooth_camera = "smooth_camera" in lettore.fieldnames
                for riga in lettore:
                    try:
                        tick = int(riga["tick"])
                        frame = int(riga["frame"])
                        tempo_ns = int(riga["tempo_ns"])
                        yaw = float(riga["yaw_delta"])
                        pitch = float(riga["pitch_delta"])
                        modo_valore = int(riga["smooth_camera"]) if ha_smooth_camera else -1
                    except (TypeError, ValueError):
                        continue
                    if tick < 1 or frame < 0 or tempo_ns < 0 or not np.isfinite(yaw) or not np.isfinite(pitch):
                        continue
                    modo = bool(modo_valore) if modo_valore in (0, 1) else None
                    gruppi.setdefault((tick, modo), []).append((frame, tempo_ns, yaw, pitch))
        except (OSError, csv.Error) as e:
            print(f"  ! profilo fotogrammi ignorato: {sessione}: {e}")
            continue

        for (tick, modo), righe in gruppi.items():
            indice_tick = tick - 1
            if indice_tick < inizio or indice_tick >= fine or indice_tick >= len(in_combat) or not in_combat[indice_tick]:
                continue
            righe.sort(key=lambda r: r[0])
            if len(righe) < 2:
                continue
            tempi_ns = np.asarray([r[1] for r in righe], dtype=np.float64)
            if np.all(np.diff(tempi_ns) >= 0) and tempi_ns[-1] > tempi_ns[0]:
                tempi = (tempi_ns - tempi_ns[0]) / (tempi_ns[-1] - tempi_ns[0])
            else:
                tempi = np.arange(1, len(righe) + 1, dtype=np.float64) / len(righe)
            for asse in range(2):
                delta = np.abs(np.asarray([r[asse + 2] for r in righe], dtype=np.float64))
                posizioni, inverse = np.unique(tempi, return_inverse=True)
                delta_per_tempo = np.zeros(len(posizioni), dtype=np.float64)
                np.add.at(delta_per_tempo, inverse, delta)
                totale = delta_per_tempo.sum()
                if totale < 0.1:
                    continue
                cumulato = np.cumsum(delta_per_tempo) / totale
                curva = np.interp(griglia, posizioni, cumulato, left=0.0, right=1.0)
                curva[0], curva[-1] = 0.0, 1.0
                profili[modo][asse].append(np.maximum.accumulate(curva))

    nomi_asse = ("yaw", "pitch")
    risultato, conteggi = {}, {}
    for modo, nome_modo in ((None, "generale"), (False, "normale"), (True, "smooth_camera")):
        profilo_modo = {}
        for asse, nome_asse in enumerate(nomi_asse):
            campioni = profili[modo][asse]
            conteggi[nome_modo + "_" + nome_asse] = len(campioni)
            if len(campioni) < MIN_TICK_PROFILO_FOTOGRAMMI:
                continue
            mediana = np.median(np.asarray(campioni), axis=0)
            mediana[0], mediana[-1] = 0.0, 1.0
            profilo_modo[nome_asse] = np.maximum.accumulate(mediana).round(4).tolist()
        if profilo_modo:
            risultato[nome_modo] = profilo_modo
    return risultato, conteggi


def carica(cartella_dati, cartella_corr, quota_valid, args):
    file = sorted(glob.glob(os.path.join(cartella_dati, "sessione_*.csv")))
    if not file:
        sys.exit(f"Nessuna registrazione in {cartella_dati}. Registra qualche partita con il tasto J.")
    grezze = [(p, intestazione_csv(p)) for p in file]
    rif_grezza = next((i for _, i in reversed(grezze) if i), [])
    if not rif_grezza:
        sys.exit("Le registrazioni non contengono intestazioni CSV.")
    rif = intestazione_normalizzata(rif_grezza)
    nomi = scegli_ingressi(rif)
    idx_x = [rif.index(("o_" if n.startswith("o:") else "a_") + n[2:]) for n in nomi]
    idx_y = [rif.index("a_gira_orizzontale"), rif.index("a_gira_verticale")]

    pezzi = []
    tick_combattimento = 0
    for percorso, grezza in grezze:
        if not grezza or intestazione_normalizzata(grezza) != rif:
            print(f"  ! salto {os.path.basename(percorso)}: registrato con un'altra versione della mod")
            continue
        try:
            intest, dati = leggi_csv(percorso)
        except ValueError as e:
            print(f"  ! salto {os.path.basename(percorso)}: {e}")
            continue
        if len(dati) < 100:
            continue
        w, combatte = pesi_tick(intest, dati, args.peso_fuori, args.peso_recupero)
        tick_combattimento += int(combatte.sum())
        x, y = dati[:, idx_x], dati[:, idx_y]
        nome = os.path.basename(percorso)
        pezzi.append(Pezzo(x, y, w, nome))
        print(f"  {nome}: {len(dati)} tick, {int(combatte.sum())} in combattimento")

    try:
        indici_allen, indici_valid = dividi_sessioni([len(p.x) for p in pezzi], quota_valid, args.sequenza, 5)
    except ValueError as e:
        sys.exit(str(e))
    if len(pezzi) == 1:
        print("Una sola sessione: validazione sulla coda dopo un margine di 5 tick.")
    def estrai_pezzi(nome, indici):
        risultato = [Pezzo(pezzi[i].x[s], pezzi[i].y[s], pezzi[i].w[s], pezzi[i].nome) for i, s in indici]
        print(f"  {nome}: " + ", ".join(f"{p.nome} ({len(p.x)} tick)" for p in risultato))
        return risultato

    allen = estrai_pezzi("allenamento", indici_allen)
    valid = estrai_pezzi("validazione", indici_valid)

    # Correzioni (tasto G): stesse colonne + x_correzione. I tick del bot servono solo come contesto (peso 0).
    corr = 0
    if cartella_corr and os.path.isdir(cartella_corr) and "x_rotazione_max" in rif_grezza:
        # stesse colonne delle registrazioni (già sulla scala di 60°) più x_correzione in fondo
        rif_corr = rif_grezza + ["x_correzione"]
        for percorso in sorted(glob.glob(os.path.join(cartella_corr, "*.csv"))):
            with open(percorso, newline="", encoding="utf-8") as f:
                intest = next(csv.reader(f))
            if intest != rif_corr:
                continue
            _, dati = leggi_csv(percorso)
            maschera = dati[:, len(rif_corr) - 1] > 0.5
            if maschera.sum() == 0 or len(dati) < args.sequenza:
                continue
            x = dati[:, [rif_corr.index(("o_" if n.startswith("o:") else "a_") + n[2:]) for n in nomi]]
            y = dati[:, [rif_corr.index("a_gira_orizzontale"), rif_corr.index("a_gira_verticale")]]
            w = np.where(maschera, args.peso_correzioni, 0.0).astype(np.float32)
            allen.append(Pezzo(x, y, w, os.path.basename(percorso)))
            corr += int(maschera.sum())
    if not allen:
        sys.exit("Nessun dato utilizzabile.")
    print(f"Correzioni col tasto G: {corr} tick ({corr / 20:.0f} s)" if corr else "Correzioni col tasto G: nessuna")
    intervalli_profilo = [(pezzi[i].nome, s.start or 0, s.stop if s.stop is not None else len(pezzi[i].x))
                          for i, s in indici_allen]
    return nomi, allen, valid, tick_combattimento, intervalli_profilo


# ---------------------------------------------------------------- rete

class ReteMira(nn.Module):
    """Stessa forma della rete grande (letta dalla stessa GRU nella mod), più piccola:
    a = relu(W_ing x); h = GRU(a, h); uscita = W_fin relu(W_misto [a, h])."""

    def __init__(self, n_in, n_out, nascosti):
        super().__init__()
        self.ingresso = nn.Linear(n_in, nascosti)
        self.gru = nn.GRU(nascosti, nascosti, batch_first=True)
        self.misto = nn.Linear(2 * nascosti, nascosti)
        self.finale = nn.Linear(nascosti, n_out)

    def forward(self, x, h=None):
        singola = x.dim() == 2
        if singola:
            x = x.unsqueeze(0)
        a = torch.relu(self.ingresso(x))
        m, h = self.gru(a, h)
        y = self.finale(torch.relu(self.misto(torch.cat([a, m], dim=-1))))
        return (y.squeeze(0) if singola else y), h


def parti_uscita(out, k):
    """out (..., 1 + 5k) -> fermo (...), pesi (..., k), medie (..., k, 2), logdev (..., k, 2)."""
    fermo = out[..., 0]
    pesi = out[..., 1:1 + k]
    medie = out[..., 1 + k:1 + 3 * k].reshape(*out.shape[:-1], k, 2)
    logdev = out[..., 1 + 3 * k:1 + 5 * k].reshape(*out.shape[:-1], k, 2).clamp(-5.0, 1.0)
    return fermo, pesi, medie, logdev


def perdita(out, y, w, k):
    """Errore pesato per tick: mouse fermo (sì/no) + verosimiglianza della miscela 2D nei tick in cui muovi."""
    fermo, pesi, medie, logdev = parti_uscita(out, k)
    fermo_vero = (y.abs() < SOGLIA_FERMO).all(dim=-1).float()
    l_fermo = nn.functional.binary_cross_entropy_with_logits(fermo, fermo_vero, reduction="none")
    log_n = (-0.5 * ((y.unsqueeze(-2) - medie) / logdev.exp()) ** 2 - logdev - 0.9189385).sum(dim=-1)
    nll = -torch.logsumexp(torch.log_softmax(pesi, dim=-1) + log_n, dim=-1)
    l = l_fermo + 0.5 * nll * (1 - fermo_vero)
    return (l * w).sum() / w.sum().clamp(min=1e-6)


def estrai(out, k, rnd, temp_pesi=1.0, temp_dev=1.0, sposta_fermo=0.0):
    """Un giro estratto come farebbe la mod (gradi). out: (N, 1 + 5k) numpy."""
    n = len(out)
    fermo = 1 / (1 + np.exp(-(out[:, 0] + sposta_fermo)))
    pesi = out[:, 1:1 + k] / temp_pesi
    pesi = np.exp(pesi - pesi.max(axis=1, keepdims=True))
    pesi /= pesi.sum(axis=1, keepdims=True)
    medie = out[:, 1 + k:1 + 3 * k].reshape(n, k, 2)
    dev = np.exp(np.clip(out[:, 1 + 3 * k:1 + 5 * k].reshape(n, k, 2), -5, 1)) * temp_dev
    scelta = np.array([rnd.choice(k, p=p) for p in pesi])
    g = medie[np.arange(n), scelta] + dev[np.arange(n), scelta] * rnd.standard_normal((n, 2))
    g = np.clip(g, -1, 1) * ROTAZIONE_MAX
    g[rnd.random(n) < fermo] = 0
    return g


def finestre(lunghezze, lung, passo, gen):
    inizi, base = [], 0
    for n in lunghezze:
        if n >= lung:
            scarto = int(torch.randint(0, passo, (1,), generator=gen))
            inizi.extend(range(base + min(scarto, n - lung), base + n - lung + 1, passo))
        base += n
    return torch.tensor(inizi, dtype=torch.long)


def esporta_gru(rete):
    def t(p):
        return p.detach().cpu().numpy().round(6).tolist()

    def lin(l, att):
        return {"pesi": t(l.weight), "bias": t(l.bias), "attivazione": att}
    g = rete.gru
    return {"nascosti": g.hidden_size, "ingresso": lin(rete.ingresso, "relu"),
            "pesi_ingresso": t(g.weight_ih_l0), "pesi_stato": t(g.weight_hh_l0),
            "bias_ingresso": t(g.bias_ih_l0), "bias_stato": t(g.bias_hh_l0),
            "misto": lin(rete.misto, "relu"), "finale": lin(rete.finale, "lineare")}


# ---------------------------------------------------------------- allenamento

def main():
    ap = argparse.ArgumentParser(description="Allena la rete che copia solo la tua mira")
    ap.add_argument("--dati", required=True, help="cartella con le tue registrazioni (sessione_*.csv)")
    ap.add_argument("--correzioni", default=None, help="cartella delle correzioni col tasto G (di base: 'correzioni'"
                                                       " accanto a --dati, se c'è)")
    ap.add_argument("--uscita", default="mira.json")
    ap.add_argument("--nascosti", type=int, default=128)
    ap.add_argument("--k", type=int, default=5, help="componenti della miscela (tipi di movimento del mouse)")
    ap.add_argument("--sequenza", type=int, default=64, help="tick consecutivi per esempio (64 = 3,2 s)")
    ap.add_argument("--riscaldamento", type=int, default=16, help="primi tick di ogni esempio che riempiono la memoria")
    ap.add_argument("--lotto", type=int, default=1024, help="tick per lotto")
    ap.add_argument("--epoche", type=int, default=60)
    ap.add_argument("--lr", type=float, default=5e-4)
    ap.add_argument("--pazienza", type=int, default=8, help="epoche senza miglioramento prima di fermarsi")
    ap.add_argument("--semi", type=int, default=2, help="quanti allenamenti fare per tenere il migliore")
    ap.add_argument("--validazione", type=float, default=0.15)
    ap.add_argument("--peso-fuori", type=float, default=0.1, help="peso dei tick senza nessuno vicino")
    ap.add_argument("--peso-recupero", type=float, default=2.0, help="peso dei tick con l'avversario lontano dal mirino")
    ap.add_argument("--peso-correzioni", type=float, default=3.0)
    ap.add_argument("--nascondi-memoria", type=float, default=0.3,
                    help="quanto spesso nascondere i tuoi ultimi giri in allenamento (0 = mai)")
    ap.add_argument("--dispositivo", choices=("auto", "cpu", "cuda"), default="auto")
    args = ap.parse_args()
    if not 0 <= args.riscaldamento < args.sequenza:
        sys.exit("--riscaldamento deve essere più piccolo di --sequenza")

    if args.dispositivo == "cuda" and not torch.cuda.is_available():
        sys.exit("PyTorch non vede la GPU: usa --dispositivo cpu oppure installa PyTorch con CUDA")
    disp = torch.device("cuda" if args.dispositivo != "cpu" and torch.cuda.is_available() else "cpu")
    print(f"Alleno su: {torch.cuda.get_device_name(0) if disp.type == 'cuda' else 'CPU'}")

    print("Carico i dati...")
    cartella_corr = args.correzioni or os.path.join(os.path.dirname(os.path.abspath(args.dati)), "correzioni")
    nomi, allen, valid, tick_comb, intervalli_profilo = carica(args.dati, cartella_corr, args.validazione, args)
    print(f"Ingressi: {len(nomi)} ({sum(n.startswith('a:') for n in nomi)} tasti di questo tick)")
    print(f"Combattimento: {tick_comb} tick = {tick_comb / 20 / 60:.1f} minuti")
    if tick_comb < 20 * 60 * 15:
        print("  ! Meno di 15 minuti di combattimento: funziona, ma con più registrazioni la mira viene più tua.")

    x_tutti = np.concatenate([p.x for p in allen])
    media = x_tutti.mean(axis=0)
    dev = x_tutti.std(axis=0)
    dev[dev < 1e-4] = 1.0

    def tens(a):
        return torch.from_numpy(np.ascontiguousarray(a, dtype=np.float32)).to(disp)

    xa = tens(np.concatenate([(p.x - media) / dev for p in allen]))
    ya = tens(np.concatenate([p.y for p in allen]))
    wa = tens(np.concatenate([p.w for p in allen]))
    lung = [len(p.x) for p in allen]
    xv = [tens((p.x - media) / dev) for p in valid if len(p.x)]
    yv = [tens(p.y) for p in valid if len(p.x)]
    wv = [tens(p.w) for p in valid if len(p.x)]
    idx_memoria = torch.tensor([i for i, n in enumerate(nomi) if re.fullmatch(r"o:prima\d+_gira_(orizzontale|verticale)", n)],
                               dtype=torch.long, device=disp)
    k = args.k
    n_out = 1 + 5 * k

    def nascondi(xb):
        if args.nascondi_memoria <= 0 or not len(idx_memoria):
            return xb
        xb = xb.clone()
        tieni = (torch.rand(xb.shape[:-1], device=disp) >= args.nascondi_memoria).unsqueeze(-1).float()
        xb[..., idx_memoria] = xb[..., idx_memoria] * tieni
        return xb

    def valuta(rete):
        rete.eval()
        tot, peso = 0.0, 0.0
        with torch.no_grad():
            for x, y, w in zip(xv, yv, wv):
                out, _ = rete(x)
                tot += perdita(out, y, w, k).item() * w.sum().item()
                peso += w.sum().item()
        return tot / max(peso, 1e-6)

    def allena(seme):
        torch.manual_seed(seme)
        gen = torch.Generator().manual_seed(seme)
        rete = ReteMira(len(nomi), n_out, args.nascosti).to(disp)
        ottim = torch.optim.AdamW(rete.parameters(), lr=args.lr, weight_decay=1e-4)
        sched = torch.optim.lr_scheduler.ReduceLROnPlateau(ottim, factor=0.5, patience=3)
        migliore, stato, pazienza = float("inf"), None, 0
        passi = torch.arange(args.sequenza, device=disp)
        per_lotto = max(1, args.lotto // (args.sequenza - args.riscaldamento))
        for epoca in range(1, args.epoche + 1):
            rete.train()
            inizi = finestre(lung, args.sequenza, args.sequenza - args.riscaldamento, gen)
            inizi = inizi[torch.randperm(len(inizi), generator=gen)].to(disp)
            totale, n = 0.0, 0
            for i in range(0, len(inizi), per_lotto):
                idx = inizi[i:i + per_lotto, None] + passi
                w = wa[idx][:, args.riscaldamento:]
                if w.sum() <= 0:
                    continue
                out, _ = rete(nascondi(xa[idx]))
                l = perdita(out[:, args.riscaldamento:], ya[idx][:, args.riscaldamento:], w, k)
                ottim.zero_grad()
                l.backward()
                nn.utils.clip_grad_norm_(rete.parameters(), 1.0)
                ottim.step()
                totale += l.item()
                n += 1
            lv = valuta(rete)
            sched.step(lv)
            print(f"Epoca {epoca:3d}  allenamento {totale / max(n, 1):.4f}  validazione {lv:.4f}")
            if lv < migliore - 1e-4:
                migliore, pazienza = lv, 0
                stato = {kk: v.clone() for kk, v in rete.state_dict().items()}
            else:
                pazienza += 1
                if pazienza >= args.pazienza:
                    print("La validazione non migliora più: mi fermo.")
                    break
        rete.load_state_dict(stato)
        rete.eval()
        return rete, migliore

    risultati = []
    for s in range(args.semi):
        if args.semi > 1:
            print(f"\n--- Allenamento {s + 1} di {args.semi} ---")
        risultati.append(allena(s))
    risultati.sort(key=lambda r: r[1])
    rete, migliore = risultati[0]
    if len(risultati) > 1:
        print("\nValidazione (più basso = meglio):", ", ".join(f"{r[1]:.4f}" for r in risultati))

    # ---- Taratura e resoconto sui tick di validazione con il bersaglio nel mirino (partite mai viste):
    # 1) "mouse fermo": la rete tende a sovrastimarlo (i tick lontani dai combattimenti sono quasi tutti fermi),
    #    si sposta il suo logit finché la frequenza è la tua;
    # 2) variabilità: si sceglie la temperatura delle deviazioni che rende i giri grandi come i tuoi.
    i_err = nomi.index("o:bersaglio_errore_oriz") if "o:bersaglio_errore_oriz" in nomi else -1
    i_pres = nomi.index("o:bersaglio_presente") if "o:bersaglio_presente" in nomi else -1
    uscite, veri, err_o = [], [], []
    with torch.no_grad():
        for p, x in zip([p for p in valid if len(p.x)], xv):
            out, _ = rete(x)
            sel = p.w > 0.5
            if i_pres >= 0:
                sel &= p.x[:, i_pres] > 0.5
            if sel.any():
                uscite.append(out.cpu().numpy()[sel])
                veri.append(p.y[sel] * ROTAZIONE_MAX)
                err_o.append(np.abs(p.x[sel, i_err]) * 180 if i_err >= 0 else np.full(sel.sum(), 99.0))
    sposta, temp_dev = 0.0, 1.0
    if uscite:
        u, v, eo = np.concatenate(uscite), np.concatenate(veri), np.concatenate(err_o)
        gv = np.hypot(v[:, 0], v[:, 1])
        fermo_vero = np.mean(gv < 0.05)
        basso, alto = -10.0, 10.0
        for _ in range(50):
            sposta = (basso + alto) / 2
            if np.mean(1 / (1 + np.exp(-(u[:, 0] + sposta)))) > fermo_vero:
                alto = sposta
            else:
                basso = sposta

        def stat(g):
            sul = eo < 3
            return (np.median(g), np.percentile(g, 95), 100 * np.mean(g > 15),
                    100 * np.mean(g[sul] > 10) if sul.any() else np.nan, 100 * np.mean(g < 0.05))
        tuoi = stat(gv)
        migliore_d = None
        for t in (0.25, 0.3, 0.35, 0.4, 0.45, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0, 1.1):
            e = estrai(u, k, np.random.default_rng(0), temp_dev=t, sposta_fermo=sposta)
            st = stat(np.hypot(e[:, 0], e[:, 1]))
            d = abs(st[1] - tuoi[1]) / max(tuoi[1], 1e-3) + abs(st[2] - tuoi[2]) / max(tuoi[2], 0.5)
            if migliore_d is None or d < migliore_d:
                migliore_d, temp_dev, st_rete = d, t, st
        print(f"\nTaratura: mouse fermo spostato di {sposta:+.2f}, variabilità {temp_dev:.2f}")
        print("Su partite che la rete non ha visto (bersaglio nel mirino):")
        print(f"{'':<28}{'tu':>8}{'rete':>8}")
        for nome, a, b in zip(("giro mediana (gradi)", "giro 95% (gradi)", "giri > 15 gradi (%)",
                               "sul bersaglio > 10 gradi (%)", "mouse fermo (%)"), tuoi, st_rete):
            print(f"{nome:<28}{a:8.2f}{b:8.2f}")
        print("(Qui la rete non gioca davvero: per la prova vera usa confronta_mira.py dopo qualche partita col bot.)")

    # ---- Prova per la mod: i primi tick di una partita di validazione con le uscite attese.
    # La mod li ricalcola quando carica il file e avvisa se non vengono uguali (pesi letti male).
    p0 = next(p for p in valid if len(p.x) >= 5)
    with torch.no_grad():
        out0, _ = rete(tens((p0.x[:5] - media) / dev))
    profilo_fotogrammi, tick_profilo = carica_profilo_fotogrammi(args.dati, intervalli_profilo)
    if profilo_fotogrammi:
        print("Profilo temporale mira: " + ", ".join(
            f"{a} {n} tick" for a, n in tick_profilo.items() if n))
    modello = {
        "tipo": "rete_mira",
        "versione": 1,
        "rotazione_max": ROTAZIONE_MAX,
        "ingressi": nomi,
        "media": media.round(6).tolist(),
        "dev": dev.round(6).tolist(),
        "k": k,
        "temperatura_pesi": 1.0,
        "temperatura_dev": temp_dev,
        "spostamento_fermo": round(float(sposta), 4),
        "gru": esporta_gru(rete),
        "prova": {"ingressi": p0.x[:5].round(6).tolist(), "uscite": out0.cpu().numpy().round(5).tolist()},
        "info": {"validazione": round(migliore, 5), "tick_combattimento": tick_comb,
                 "registrazioni": sorted({p.nome for p in allen}), "tick_profilo_fotogrammi": tick_profilo},
    }
    if profilo_fotogrammi:
        modello["profilo_fotogrammi"] = profilo_fotogrammi
    os.makedirs(os.path.dirname(os.path.abspath(args.uscita)), exist_ok=True)
    with open(args.uscita, "w", encoding="utf-8") as f:
        json.dump(modello, f)
    print(f"\nRete della mira salvata in {os.path.abspath(args.uscita)}")
    print("Mettila nella cartella autoattacco dell'istanza (accanto a modello.json) e accendi il bot.")


if __name__ == "__main__":
    main()
