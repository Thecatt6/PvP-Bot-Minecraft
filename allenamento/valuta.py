"""
Fa "giocare" il bot su una registrazione che NON ha mai visto e lo confronta con te.

La partita registrata viene rigiocata tick per tick: gli avversari si muovono come nella
registrazione, ma tasti, clic, slot e mira li decide il bot. Dove guarda il bot conta davvero:
gli errori di mira, il mirino sull'avversario e la memoria delle azioni sono quelli del bot.
Come nel bot vero: l'inclinazione dello sguardo è quella del bot, i tasti tenuti hanno la stessa
"persistenza" e con l'arco teso la mira passa al profilo arco.
(Limite: il bot non sposta il proprio corpo nella partita rigiocata, perché i movimenti
degli avversari sono quelli registrati. Il profilo arco si può simulare solo nei momenti in cui
anche tu avevi l'arco in mano, perché solo lì la registrazione sa dove andava mirato.)

Uso:
    python valuta.py --modello modello.json --sessione sessione_XXXX.csv
    python valuta.py --modello modello.json --sessione sessione_XXXX.csv --calibra
    python valuta.py --modello modello.json --sessione sessione_XXXX.csv --calibra-tasti

Con --calibra cerca le "temperature" della mira (quanto variare i movimenti del mouse)
che rendono il bot più simile a te e le salva nel modello.
Con --calibra-tasti cerca per ogni tasto tenuto (avanti, salto, scatto...) quanto deve "restare
com'era" da un tick all'altro, perché il bot prema e rilasci i tasti quante volte lo fai tu
invece di premerli a scatti, e la salva nel modello.
"""
import argparse
import json

import numpy as np
from mira_comune import leggi_csv


# Deve essere uguale a MAI_FERMO_IN_COMBATTIMENTO in BotNeurale.java: true = con un bersaglio entro 6 blocchi
# il mouse non resta mai fermo. Di base false: il bot copia anche le tue pause in combattimento.
MAI_FERMO = False
# Come CLIC_A_VUOTO in BotNeurale.java: senza bersaglio entro 6 blocchi e col mirino sul nulla passa solo
# questa frazione dei clic sinistri
CLIC_A_VUOTO = 0.05


class Simulatore:
    def __init__(self, m, intestazione, dati):
        self.m = m
        c = {n: i for i, n in enumerate(intestazione)}
        self.c, self.D = c, dati
        self.R = m.get("rotazione_max", 30.0)
        self.ing, self.usc = m["ingressi"], m["uscite"]
        self.NA = m["mdn"]["inizio"]
        self.K = m["mdn"]["k"]
        self.oi = {n: i for i, n in enumerate(self.ing)}
        self.ui = {n: i for i, n in enumerate(self.usc)}
        mancanti = [n for n in self.ing if "o_" + n not in c]
        if mancanti:
            raise SystemExit("La sessione è di un'altra versione della mod rispetto al modello.")
        self.O = dati[:, [c["o_" + n] for n in self.ing]]
        self.nomi_az = self.usc[:self.NA]
        self.Y = dati[:, [c["a_" + n] for n in self.nomi_az]]
        def lin(s):
            return np.array(s["pesi"], np.float32), np.array(s["bias"], np.float32), s["attivazione"]

        def leggi(r):
            if "gru" in r:  # rete con memoria: stato tenuto in "h", azzerato a ogni partita
                g = r["gru"]
                return {"ing": lin(g["ingresso"]), "misto": lin(g["misto"]), "fin": lin(g["finale"]),
                        "wih": np.array(g["pesi_ingresso"], np.float32), "whh": np.array(g["pesi_stato"], np.float32),
                        "bih": np.array(g["bias_ingresso"], np.float32), "bhh": np.array(g["bias_stato"], np.float32),
                        "n": g["nascosti"], "h": np.zeros(g["nascosti"], np.float32)}
            return [lin(s) for s in r["strati"]]
        self.W = leggi(m)
        self.altre = [leggi(r) for r in m.get("altre_reti", [])]
        self.mu = np.array(m["media"], np.float32)
        self.sd = np.array(m["dev"], np.float32)
        # Ingressi che la rete non vede (tasti/clic/slot dei tick prima): valore medio, come nel bot
        self.nascosti = np.array([self.oi[n] for n in m.get("ingressi_nascosti", []) if n in self.oi], dtype=int)
        self.mai_fermo = MAI_FERMO
        self.binarie = [n for n in self.nomi_az if not n.startswith("slot") and not n.startswith("gira_")]
        self.memoria = [[self.oi[f"prima{t}_{n}"] for n in self.nomi_az] for t in range(1, 6)]
        self.limiti = m.get("limiti_rotazione")
        # spinta verso il bersaglio per asse, come nel bot
        self.correzione = (float(m.get("correzione_mira_oriz", 0.0)), float(m.get("correzione_mira_vert", 0.0)))
        self.persistenza = m.get("persistenza_tasti", {})
        # Spostamento della probabilità di clic sinistro (calibrato con --calibra-clic), come nel bot
        self.spostamento_clic = float(m.get("spostamento_clic", 0.0))
        # Spinta verso l'avversario oltre i 6 blocchi (canna, inseguimento), come nel bot
        self.correzione_lontano = float(m.get("correzione_mira_lontano", 0.0))
        self.arco = m.get("profilo_arco")
        self.i_incl = self.oi.get("inclinazione")
        self.errori = []
        for n in self.ing:
            if n.endswith("errore_oriz"):
                prefisso = n.removesuffix("errore_oriz")
                if prefisso + "presente" in self.oi and prefisso + "errore_vert" in self.oi:
                    self.errori.append(tuple(self.oi[prefisso + c]
                                             for c in ("presente", "errore_oriz", "errore_vert")))
        self.slot_attuale = [self.oi[f"slot{s}_attuale"] for s in range(9)]
        categorie = [n.removeprefix("mano_") for n in self.ing
                     if n.startswith("mano_") and f"slot0_{n.removeprefix('mano_')}" in self.oi]
        self.mano = [self.oi["mano_" + c] for c in categorie]
        self.hotbar = [[self.oi[f"slot{s}_{c}"] for c in categorie] for s in range(9)]
        pre = [f"mob{i}_" for i in range(3)] + [f"giocatore{i}_" for i in range(2)]
        self.coppie = [(self.oi[p + "avanti"], self.oi[p + "destra"]) for p in pre]
        self.coppie += [(self.oi[p + "vel_avanti"], self.oi[p + "vel_destra"]) for p in pre]

    def lontano(self, o):
        """Avversario visibile ma oltre il raggio del bersaglio (6 blocchi)."""
        oi = self.oi
        return (o[oi["bersaglio_presente"]] < 0.5 and o[oi["giocatore0_presente"]] > 0.5
                and o[oi["giocatore0_visibile"]] > 0.5 and o[oi["giocatore0_distanza"]] * 24 >= 6)

    def proietta_osservazione(self, o, slot, dyaw, dpitch):
        o[self.slot_attuale] = 0.0
        o[self.slot_attuale[slot]] = 1.0
        o[self.mano] = o[self.hotbar[slot]]
        for presente, oriz, vert in self.errori:
            if o[presente] > 0.5:
                o[oriz] = ((o[oriz] * 180 - dyaw + 180) % 360 - 180) / 180
                o[vert] -= dpitch / 90

    def azzera_memoria(self):
        for W in [self.W] + self.altre:
            if isinstance(W, dict):
                W["h"] = np.zeros(W["n"], np.float32)

    def _avanti(self, W, x):
        if isinstance(W, dict):  # GRU, stesse formule di ReteNeurale.java
            a = self._avanti([W["ing"]], x)
            gi, gh, n, h = W["wih"] @ a + W["bih"], W["whh"] @ W["h"] + W["bhh"], W["n"], W["h"]
            r = 1 / (1 + np.exp(-(gi[:n] + gh[:n])))
            z = 1 / (1 + np.exp(-(gi[n:2 * n] + gh[n:2 * n])))
            nn_ = np.tanh(gi[2 * n:] + r * gh[2 * n:])
            W["h"] = (1 - z) * nn_ + z * h
            return self._avanti([W["misto"], W["fin"]], np.concatenate([a, W["h"]]))
        for w, b, a in W:
            x = w @ x + b
            if a == "relu":
                x = np.maximum(x, 0)
        return x

    def rete(self, o):
        x = (o - self.mu) / self.sd
        if len(self.nascosti):
            x[self.nascosti] = 0.0
        out = self._avanti(self.W, x)
        if self.altre:  # media delle decisioni; la "mano" resta quella della rete migliore
            out = out.copy()
            out[:self.NA] = np.mean([out[:self.NA]] + [self._avanti(W, x)[:self.NA] for W in self.altre], axis=0)
        return out

    def mdn(self, out, asse, rng, t_dev, t_pesi):
        K, base = self.K, self.NA + 1 + asse * 3 * self.K
        lg = out[base:base + K] / t_pesi
        p = np.exp(lg - lg.max())
        p /= p.sum()
        k = rng.choice(K, p=p)
        dev = np.exp(np.clip(out[base + 2 * K + k], -7, 1)) * t_dev
        return float(np.clip(out[base + K + k] + dev * rng.normal(), -1, 1))

    def partita(self, seme, t_dev, t_pesi, b_fermo=0.0, persistenza=None):
        if persistenza is None:
            persistenza = self.persistenza
        self.azzera_memoria()  # come il bot quando lo accendi
        lam = {n: float(persistenza.get(n, 0.0)) for n in self.binarie}
        lam_slot = float(persistenza.get("slot", 0.0))
        stato = {n: 0.0 for n in self.binarie}  # tasti scelti al tick prima (prima delle correzioni)
        slot_prima = int(np.argmax(self.O[0, self.slot_attuale]))
        teso = False
        self.fonte_arco = np.zeros(len(self.O), bool)
        self.incl_bot = np.zeros(len(self.O), np.float32)
        rng = np.random.default_rng(seme)
        oi, ui, R = self.oi, self.ui, self.R
        N = len(self.O)
        storia = [np.zeros(len(self.nomi_az), np.float32) for _ in range(5)]
        dyaw = dpitch = 0.0
        mangia, slot_mangia, conferma = 0, 0, 0  # come nel bot: quando inizia a mangiare, finisce
        A = np.zeros((N, len(self.nomi_az)), np.float32)
        errore = np.full(N, np.nan)
        self.eo_bot = np.full(N, np.nan)  # errore orizzontale con il segno, come nei dati
        self.ev_bot = np.full(N, np.nan)
        self.el_bot = np.full(N, np.nan)  # errore orizzontale verso l'avversario oltre 6 blocchi
        mirino = np.zeros(N, bool)
        for t in range(N):
            o = self.O[t].copy()
            for k in range(5):
                o[self.memoria[k]] = storia[k]
            self.proietta_osservazione(o, slot_prima, dyaw, dpitch)
            if self.i_incl is not None:  # l'inclinazione è quella del bot
                pt = self.D[t, self.c["o_inclinazione"]] * 90
                o[self.i_incl] = float(np.clip(pt + dpitch, -90, 90)) / 90
            r = np.radians(dyaw)
            cs, sn = np.cos(r), np.sin(r)
            for ia, idd in self.coppie:
                a, d = o[ia], o[idd]
                o[ia], o[idd] = a * cs + d * sn, -a * sn + d * cs
            if o[oi["bersaglio_presente"]] > 0.5:
                dist = max(0.5, o[oi["bersaglio_distanza"]] * 6)
                eo, ev = o[oi["bersaglio_errore_oriz"]] * 180, o[oi["bersaglio_errore_vert"]] * 90
                errore[t] = np.hypot(eo, ev)
                self.eo_bot[t], self.ev_bot[t] = eo, ev
                dentro = abs(eo) < np.degrees(np.arctan(0.35 / dist)) and abs(ev) < np.degrees(np.arctan(0.95 / dist))
                mirino[t] = dentro and o[oi["bersaglio_giocatore"]] > 0.5
                o[oi["mirino_su_giocatore"]] = float(mirino[t])
                o[oi["mirino_su_entita"]] = float(dentro)
            out = self.rete(o)
            a = np.zeros(len(self.nomi_az), np.float32)
            for n in self.binarie:
                if lam[n] > 0 and rng.random() < lam[n]:
                    a[ui[n]] = stato[n]  # il tasto resta com'era
                else:
                    z = out[ui[n]] + (self.spostamento_clic if n == "clic_sinistro" else 0.0)
                    a[ui[n]] = float(rng.random() < 1 / (1 + np.exp(-z)))
                stato[n] = a[ui[n]]
            escludi(a, out, ui["avanti"], ui["indietro"])
            escludi(a, out, ui["sinistra"], ui["destra"])
            # Filtro dei clic a vuoto, come nel bot
            if (a[ui["clic_sinistro"]] > 0 and o[oi["bersaglio_presente"]] < 0.5 and o[oi["mirino_su_entita"]] < 0.5
                    and o[oi["mirino_su_blocco"]] < 0.5 and rng.random() >= CLIC_A_VUOTO):
                a[ui["clic_sinistro"]] = 0
            gruppo = "slot_con_clic" if a[ui["clic_sinistro"]] > 0 else "slot"
            s = int(np.argmax([out[ui[f"{gruppo}{k}"]] for k in range(9)]))
            # Come nel bot: lo slot resta quello di prima con la sua persistenza (niente salti avanti e indietro)
            if gruppo == "slot" and rng.random() < lam_slot:
                s = slot_prima
            a[ui[f"slot{s}"]] = 1
            if gruppo == "slot_con_clic":
                a[ui[f"slot_con_clic{s}"]] = 1
            cibo = f"o_slot{s}_cibo" in self.c and self.D[t, self.c[f"o_slot{s}_cibo"]] > 0.5
            if mangia > 0:
                mangia -= 1
                for k in range(9):
                    a[ui[f"slot{k}"]] = 1.0 if k == slot_mangia else 0.0
                    a[ui[f"slot_con_clic{k}"]] = 0.0
                a[ui["tieni_destro"]], a[ui["clic_sinistro"]], a[ui["clic_destro"]] = 1, 0, 0
            else:
                conferma = conferma + 1 if (cibo and out[ui["tieni_destro"]] > 0) else 0
                if conferma >= 2:
                    mangia, slot_mangia, conferma = 32, s, 0
                    a[ui["tieni_destro"]], a[ui["clic_sinistro"]] = 1, 0
            # Arco teso dal bot (arco nello slot scelto prima, destro tenuto): mira dal profilo arco
            arco_mano = f"o_slot{slot_prima}_arco" in self.c and self.D[t, self.c[f"o_slot{slot_prima}_arco"]] > 0.5
            teso_prima = teso
            teso = arco_mano and a[ui["tieni_destro"]] > 0
            if (self.arco and teso and teso_prima and o[oi["arco_presente"]] > 0.5):
                pa = self.arco
                eo = o[oi["arco_errore_oriz"]] * 180 - pa["scarto_oriz"]
                ev = o[oi["arco_errore_vert"]] * 90 - pa["scarto_vert"]
                go = np.clip(eo * pa["guadagno_oriz"] + rng.normal() * pa["rumore_oriz"], -pa["vel_max_oriz"], pa["vel_max_oriz"]) / R
                gv = np.clip(ev * pa["guadagno_vert"] + rng.normal() * pa["rumore_vert"], -pa["vel_max_vert"], pa["vel_max_vert"]) / R
                self.fonte_arco[t] = True
            elif (not (self.mai_fermo and o[oi["bersaglio_presente"]] > 0.5)
                  and rng.random() < 1 / (1 + np.exp(-(out[self.NA] + b_fermo)))):
                go = gv = 0.0
            else:
                go, gv = self.mdn(out, 0, rng, t_dev, t_pesi), self.mdn(out, 1, rng, t_dev, t_pesi)
            # Come BotNeurale: quando mira la rete, una piccola spinta verso il bersaglio (correzione_mira)
            if max(self.correzione) > 0 and not self.fonte_arco[t] and o[oi["bersaglio_presente"]] > 0.5:
                go += self.correzione[0] * o[oi["bersaglio_errore_oriz"]] * 180 / R
                gv += self.correzione[1] * o[oi["bersaglio_errore_vert"]] * 90 / R
            elif self.lontano(o):
                self.el_bot[t] = o[oi["giocatore0_errore_oriz"]] * 180
                if self.correzione_lontano > 0 and not self.fonte_arco[t]:
                    go += self.correzione_lontano * o[oi["giocatore0_errore_oriz"]] * 180 / R
                    gv += self.correzione_lontano * o[oi["giocatore0_errore_vert"]] * 90 / R
            slot_prima = int(np.argmax(a[[ui[f"slot{k}"] for k in range(9)]]))
            if self.limiti:  # come nel bot: mai oltre i tuoi limiti reali (niente giri su sé stesso)
                go = limita(go * R, A[max(0, t - 99):t, ui["gira_orizzontale"]] * R, self.limiti, "oriz") / R
                gv = limita(gv * R, A[max(0, t - 99):t, ui["gira_verticale"]] * R, self.limiti, "vert") / R
            a[ui["gira_orizzontale"]], a[ui["gira_verticale"]] = go, gv
            A[t] = a
            storia = [a] + storia[:4]
            dyaw += (go - self.Y[t, ui["gira_orizzontale"]]) * R
            dpitch += (gv - self.Y[t, ui["gira_verticale"]]) * R
            if "o_inclinazione" in self.c:  # lo sguardo non va oltre ±90°
                pt = self.D[t, self.c["o_inclinazione"]] * 90
                dpitch = float(np.clip(pt + dpitch, -90, 90) - pt)
                self.incl_bot[t] = pt + dpitch
        return A, errore, mirino


def limita(valore, prima, lim, asse):
    """Taglia la rotazione perché la somma con gli ultimi 9 e 19 tick non superi i tuoi limiti."""
    v = float(np.clip(valore, -lim[f"{asse}_1"], lim[f"{asse}_1"]))
    for w in (10, 20, 100):
        if f"{asse}_{w}" not in lim:
            continue
        somma = float(np.sum(prima[-(w - 1):])) if len(prima) else 0.0
        v = float(np.clip(v, min(0.0, -lim[f"{asse}_{w}"] - somma), max(0.0, lim[f"{asse}_{w}"] - somma)))
    return v


TASTI_TENUTI = ("avanti", "indietro", "sinistra", "destra", "salto", "scatto", "accovacciato",
                "tieni_sinistro", "tieni_destro")


def escludi(azione, uscita, a, b):
    """Come nel client: fra due tasti opposti prevale il logit maggiore."""
    if azione[a] == 1 and azione[b] == 1:
        azione[b if uscita[a] >= uscita[b] else a] = 0


def pressioni_al_minuto(X, j):
    """Quante volte al minuto il tasto passa da rilasciato a premuto."""
    return float((np.diff(X[:, j]) > 0).sum()) / (len(X) / 1200)


def cambi_slot_al_minuto(X, ui):
    sl = [ui[f"slot{k}"] for k in range(9)]
    return float((np.diff(X[:, sl].argmax(1)) != 0).sum()) / (len(X) / 1200)


def transizioni_hotbar(slot, canna):
    """Conta entrate, uscite e ritorni immediati all'interno di una sessione."""
    cambi = slot[1:] != slot[:-1]
    entrate = np.count_nonzero(cambi & canna[1:] & ~canna[:-1])
    uscite = np.count_nonzero(cambi & ~canna[1:] & canna[:-1])
    ritorni = np.count_nonzero(cambi[1:] & cambi[:-1] & (slot[2:] == slot[:-2]))
    return np.array([entrate, uscite, ritorni])


def calibra_clic(sims, t_dev, t_pesi, b_fermo, semi=2):
    """Sposta la probabilità di clic sinistro finché in combattimento (bersaglio entro 6 blocchi) il bot
    clicca quanto te. Ogni rete GRU esce un po' diversa e alcune cliccano molto meno di te."""
    ui = sims[0].ui
    comb = [s.D[:, s.c["o_bersaglio_presente"]] > 0.5 for s in sims]
    tu = np.concatenate([s.Y[c, ui["clic_sinistro"]] for s, c in zip(sims, comb)]).mean() * 1200
    risultati = {}
    for k in (-1.0, -0.5, -0.25, 0.0, 0.25, 0.5, 0.75, 1.0, 1.5, 2.0):
        for s in sims:
            s.spostamento_clic = k
        A = [(s.partita(j, t_dev, t_pesi, b_fermo)[0], c) for s, c in zip(sims, comb) for j in range(semi)]
        risultati[k] = np.concatenate([a[c, ui["clic_sinistro"]] for a, c in A]).mean() * 1200
    scelta = min(risultati, key=lambda k: abs(np.log((risultati[k] + 1) / (tu + 1))))
    for s in sims:
        s.spostamento_clic = scelta
    return scelta, tu, risultati


def calibra_tasti(sims, t_dev, t_pesi, b_fermo, semi=2):
    """Per ogni tasto tenuto (e per lo slot) sceglie la persistenza che dà le tue pressioni (cambi) al minuto."""
    ui = sims[0].ui
    tasti = [n for n in TASTI_TENUTI if n in ui]
    misura = {n: (lambda X, j=ui[n]: pressioni_al_minuto(X, j)) for n in tasti}
    misura["slot"] = lambda X: cambi_slot_al_minuto(X, ui)
    tasti = tasti + ["slot"]
    tu = {n: np.mean([misura[n](s.Y) for s in sims]) for n in tasti}
    griglia = (0.0, 0.3, 0.5, 0.65, 0.8, 0.9, 0.95, 0.97, 0.98, 0.99)
    risultati = {}
    for g in griglia:
        pers = {n: g for n in tasti}
        A = [s.partita(k, t_dev, t_pesi, b_fermo, pers)[0] for s in sims for k in range(semi)]
        risultati[g] = {n: np.mean([misura[n](a) for a in A]) for n in tasti}
    scelta = {}
    for n in tasti:
        scelta[n] = min(griglia, key=lambda g: abs(np.log((risultati[g][n] + 0.5) / (tu[n] + 0.5))))
    finali = [s.partita(k, t_dev, t_pesi, b_fermo, scelta)[0] for s in sims for k in range(semi)]
    dopo = {n: np.mean([misura[n](a) for a in finali]) for n in tasti}
    return scelta, tu, risultati[0.0], dopo


def statistiche_mouse(g):
    fermo = (np.abs(g) < 0.05).mean()
    mosso = g[np.abs(g) >= 0.05]
    inversioni = (np.diff(np.sign(mosso)) != 0).mean() if len(mosso) > 1 else 0
    liscio = np.corrcoef(g[:-1], g[1:])[0, 1]
    return {"fermo": fermo, "p50": np.percentile(np.abs(g), 50), "p90": np.percentile(np.abs(g), 90),
            "p99": np.percentile(np.abs(g), 99), "fluidita": liscio, "inversioni": inversioni}


def distanza_mouse(u, b):
    """Quanto la mano del bot è diversa dalla tua (0 = identica)."""
    return (abs(u["fermo"] - b["fermo"]) * 3 + abs(np.log((b["p50"] + .1) / (u["p50"] + .1)))
            + abs(np.log((b["p90"] + .1) / (u["p90"] + .1))) + abs(np.log((b["p99"] + .1) / (u["p99"] + .1)))
            + abs(u["fluidita"] - b["fluidita"]) * 3 + abs(u["inversioni"] - b["inversioni"]) * 3)


def main():
    ap = argparse.ArgumentParser(description="Confronta il bot con te su registrazioni mai viste")
    ap.add_argument("--modello", required=True)
    ap.add_argument("--sessione", required=True, nargs="+", help="una o più registrazioni escluse dall'allenamento")
    ap.add_argument("--partite", type=int, default=2)
    ap.add_argument("--calibra", action="store_true")
    ap.add_argument("--calibra-tasti", action="store_true")
    ap.add_argument("--calibra-clic", action="store_true",
                    help="sposta la probabilità di clic sinistro perché in combattimento il bot clicchi quanto te")
    ap.add_argument("--calibra-mira", action="store_true",
                    help="cerca la spinta verso il bersaglio che fa sbagliare il bot quanto te e la salva nel modello")
    args = ap.parse_args()

    with open(args.modello, encoding="utf-8") as f:
        m = json.load(f)
    if "mdn" not in m:
        raise SystemExit("Modello vecchio: rilancia allena.py.")
    sims = []
    for p in args.sessione:
        try:
            intestazione, dati = leggi_csv(p, float(m.get("rotazione_max", 30.0)))
        except ValueError as e:
            raise SystemExit(f"{p}: {e}") from e
        if len(dati) < 200:
            print(f"  salto {p}: troppo corta")
            continue
        sims.append(Simulatore(m, intestazione, dati))
    if not sims:
        raise SystemExit("Nessuna registrazione utilizzabile.")
    ui, R = sims[0].ui, sims[0].R
    # "Mouse fermo" si confronta solo fuori dal combattimento: in combattimento il bot non lo tiene mai fermo
    # (MAI_FERMO_IN_COMBATTIMENTO), e confrontarlo su tutti i tick spostava i tick fermi lontano dall'avversario
    # (il bot da lontano si girava poco). Velocità, fluidità e inversioni si confrontano su tutti i tick.
    fuori = [s.D[:, s.c["o_bersaglio_presente"]] < 0.5 if MAI_FERMO else np.ones(len(s.D), bool) for s in sims]

    def mano(g, f):
        st = statistiche_mouse(g)
        st["fermo"] = float((np.abs(g[f]) < 0.05).mean()) if f.any() else st["fermo"]
        return st
    tue = [mano(s.Y[:, ui["gira_orizzontale"]] * R, f) for s, f in zip(sims, fuori)]

    # Valori predefiniti di ReteNeurale per i modelli senza calibrazione della mira.
    t_dev = m.get("temperatura_dev", 0.3)
    t_pesi = m.get("temperatura_pesi", 0.6)
    b_fermo = m.get("spostamento_fermo", 0.0)
    if args.calibra:
        print(f"Cerco la mano più simile a te su {len(sims)} partite (media fra le partite)...")
        migliore = None
        for td in (0.2, 0.3, 0.4, 0.5, 0.7, 1.0):
            for tp in (0.3, 0.4, 0.6, 0.8, 1.0):
                for bf in (-0.9, -0.6, -0.3, 0.0, 0.3, 0.6):
                    dist = np.mean([distanza_mouse(tu, mano(
                        s.partita(0, td, tp, bf)[0][:, ui["gira_orizzontale"]] * R, f)) for s, tu, f in zip(sims, tue, fuori)])
                    if migliore is None or dist < migliore[0]:
                        migliore = (dist, td, tp, bf)
        _, t_dev, t_pesi, b_fermo = migliore
        m["temperatura_dev"], m["temperatura_pesi"], m["spostamento_fermo"] = t_dev, t_pesi, b_fermo
        with open(args.modello, "w", encoding="utf-8") as f:
            json.dump(m, f)
        print(f"  scelte: variazione {t_dev}, scelta del tipo di movimento {t_pesi}, mouse fermo {b_fermo:+} "
              f"(salvate nel modello)\n")

    if args.calibra_tasti:
        print(f"Cerco quanto tenere i tasti come li tieni tu, su {len(sims)} partite...")
        scelta, tu_p, senza, dopo = calibra_tasti(sims, t_dev, t_pesi, b_fermo)
        print(f"  {'tasto':16s}{'tu':>8s}{'senza':>8s}{'dopo':>8s}  persistenza")
        for n, g in scelta.items():
            print(f"  {n:16s}{tu_p[n]:8.1f}{senza[n]:8.1f}{dopo[n]:8.1f}  {g}")
        m["persistenza_tasti"] = scelta
        for s in sims:
            s.persistenza = scelta
        with open(args.modello, "w", encoding="utf-8") as f:
            json.dump(m, f)
        print("  (salvata nel modello; pressioni al minuto senza persistenza e con tutti i valori scelti)\n")

    if args.calibra_clic:
        print(f"Cerco quanto far cliccare il bot in combattimento, su {len(sims)} partite...")
        scelta, tu_c, ris = calibra_clic(sims, t_dev, t_pesi, b_fermo)
        for k, v in ris.items():
            print(f"    spostamento {k:+.2f}: {v:5.0f} clic al minuto in combattimento (tu {tu_c:.0f})")
        m["spostamento_clic"] = scelta
        with open(args.modello, "w", encoding="utf-8") as f:
            json.dump(m, f)
        print(f"  scelto: {scelta:+} (salvato nel modello)\n")

    if args.calibra_mira:
        # Un asse alla volta: prima l'orizzontale (con il verticale spento), poi il verticale.
        # Per ogni asse sceglie la spinta con cui l'errore tipico del bot è più vicino al tuo.
        print(f"Cerco la correzione della mira che ti somiglia di più, su {len(sims)} partite...")
        scelte = [0.0, 0.0]
        for asse, nome, col, scala in ((0, "orizzontale", "o_bersaglio_errore_oriz", 180),
                                       (1, "verticale", "o_bersaglio_errore_vert", 90)):
            tu_e = np.abs(np.concatenate([s.D[s.D[:, s.c["o_bersaglio_presente"]] > 0.5, s.c[col]] * scala for s in sims]))
            tu_med = np.median(tu_e)
            print(f"  {nome}: il tuo errore tipico è {tu_med:.1f}°")
            migliore = None
            for k in (0.0, 0.05, 0.1, 0.15, 0.2, 0.25, 0.3, 0.35, 0.4):
                prova = list(scelte)
                prova[asse] = k
                es = []
                for s in sims:
                    s.correzione = tuple(prova)
                    for seme in range(2):
                        s.partita(seme, t_dev, t_pesi, b_fermo)
                        e = s.eo_bot if asse == 0 else s.ev_bot
                        es.append(e[~np.isnan(e)])
                med = np.median(np.abs(np.concatenate(es)))
                print(f"    correzione {k:.2f}: errore tipico del bot {med:4.1f}°")
                if migliore is None or abs(med - tu_med) < migliore[0]:
                    migliore = (abs(med - tu_med), k)
            scelte[asse] = migliore[1]
        for s in sims:
            s.correzione = tuple(scelte)
        # Da lontano (avversario oltre 6 blocchi, visibile): una spinta sola per i due assi
        tu_l = np.abs(np.concatenate([s.O[[s.lontano(o) for o in s.O], s.oi["giocatore0_errore_oriz"]] * 180 for s in sims]))
        if len(tu_l) >= 200:
            print(f"  da lontano (oltre 6 blocchi): il tuo errore tipico è {np.median(tu_l):.1f}°")
            migliore = None
            for k in (0.0, 0.02, 0.05, 0.08, 0.12, 0.16, 0.2, 0.25):
                es = []
                for s in sims:
                    s.correzione_lontano = k
                    for seme in range(2):
                        s.partita(seme, t_dev, t_pesi, b_fermo)
                        es.append(s.el_bot[~np.isnan(s.el_bot)])
                med = np.median(np.abs(np.concatenate(es)))
                print(f"    correzione {k:.2f}: errore tipico del bot {med:4.1f}°")
                if migliore is None or abs(med - np.median(tu_l)) < migliore[0]:
                    migliore = (abs(med - np.median(tu_l)), k)
            m["correzione_mira_lontano"] = migliore[1]
            for s in sims:
                s.correzione_lontano = migliore[1]
            print(f"  scelta da lontano: {migliore[1]}")
        m["correzione_mira_oriz"], m["correzione_mira_vert"] = scelte
        m.pop("correzione_mira", None)
        with open(args.modello, "w", encoding="utf-8") as f:
            json.dump(m, f)
        print(f"  scelte: orizzontale {scelte[0]}, verticale {scelte[1]}, da lontano {m.get('correzione_mira_lontano', 0)}"
              " (salvate nel modello)\n")

    tutte = []
    for s in sims:
        for k in range(args.partite):
            r = s.partita(k, t_dev, t_pesi, b_fermo)
            tutte.append((s, r + (s.incl_bot.copy(), s.fonte_arco.copy(), s.eo_bot.copy(), s.el_bot.copy())))
    Y = np.concatenate([s.Y for s in sims])
    tick = len(Y)
    calibrazione = args.calibra or args.calibra_tasti or args.calibra_clic or args.calibra_mira
    gruppo = "Registrazioni di calibrazione" if calibrazione else "Registrazioni di prova"
    print(f"{gruppo}: {len(sims)}, {tick} tick ({tick / 1200:.1f} min), {args.partite} partite simulate ciascuna.\n")

    def media_bot(fn):
        return np.mean([fn(r) for _, r in tutte])

    print(f"{'':26s}{'tu':>9s}{'bot':>9s}")
    for n, lab in (("avanti", "avanti"), ("indietro", "indietro"), ("sinistra", "strafe sinistra"),
                   ("destra", "strafe destra"), ("salto", "salto"), ("scatto", "scatto"),
                   ("tieni_destro", "tiene premuto il destro")):
        print(f"{lab:26s}{Y[:, ui[n]].mean() * 100:8.0f}%{media_bot(lambda r: r[0][:, ui[n]].mean()) * 100:8.0f}%")
    for n, lab in (("clic_sinistro", "clic sinistri al minuto"), ("clic_destro", "clic destri al minuto")):
        print(f"{lab:26s}{Y[:, ui[n]].mean() * 1200:9.0f}{media_bot(lambda r: r[0][:, ui[n]].mean()) * 1200:9.0f}")
    sl = [ui[f"slot{k}"] for k in range(9)]
    cambi_tu = sum(int((np.diff(s.Y[:, sl].argmax(1)) != 0).sum()) for s in sims)
    cambi_bot = sum((np.diff(r[0][:, sl].argmax(1)) != 0).sum() for _, r in tutte) / args.partite
    print(f"{'cambi di slot':26s}{cambi_tu:9d}{cambi_bot:9.0f}")

    def traccia_hotbar(s, X):
        scelti = X[:, sl].argmax(1)
        canna = s.D[np.arange(len(scelti)), [s.c[f"o_slot{k}_canna"] for k in scelti]] > 0.5
        return scelti, canna

    media_dist = [(s.D[:, s.c["o_giocatore0_presente"]] > .5) & (s.D[:, s.c["o_giocatore0_distanza"]] * 24 >= 3)
                  & (s.D[:, s.c["o_giocatore0_distanza"]] * 24 < 12) for s in sims]
    hotbar_tu = [traccia_hotbar(s, s.Y) for s in sims]
    hotbar_bot = [traccia_hotbar(s, r[0]) for s, r in tutte]
    c_tu = np.concatenate([canna[m] for (_, canna), m in zip(hotbar_tu, media_dist)])
    c_b = np.concatenate([canna[media_dist[sims.index(s)]] for (s, _), (_, canna) in zip(tutte, hotbar_bot)])
    if len(c_tu):
        print(f"{'canna in mano a 3-12 blocchi':26s}{c_tu.mean() * 100:8.0f}%{c_b.mean() * 100:8.0f}%")

    trans_tu = sum(transizioni_hotbar(*traccia) for traccia in hotbar_tu) / (tick / 1200)
    trans_bot = sum(transizioni_hotbar(*traccia) for traccia in hotbar_bot) / (args.partite * tick / 1200)
    print("\nHOTBAR (transizioni al minuto)")
    for nome, tu, bot in zip(("passa alla canna", "lascia la canna", "torna subito allo slot"), trans_tu, trans_bot):
        print(f"{nome:26s}{tu:9.1f}{bot:9.1f}")

    print("\nTASTI TENUTI (pressioni al minuto)")
    for n in TASTI_TENUTI:
        if n not in ui:
            continue
        pt = np.mean([pressioni_al_minuto(s.Y, ui[n]) for s in sims])
        pb = np.mean([pressioni_al_minuto(r[0], ui[n]) for _, r in tutte])
        print(f"{n:26s}{pt:9.1f}{pb:9.1f}")

    if all("o_inclinazione" in s.c for s in sims):
        print("\nSGUARDO (inclinazione: + = in basso)")
        for etichetta, filtro in (("in combattimento", lambda s: s.D[:, s.c["o_bersaglio_presente"]] > 0.5),
                                  ("avversario oltre 6 blocchi", lambda s: (s.D[:, s.c["o_bersaglio_presente"]] < 0.5)
                                   & (s.D[:, s.c["o_giocatore0_presente"]] > 0.5)),
                                  ("nessuno intorno", lambda s: s.D[:, s.c["o_giocatore0_presente"]] < 0.5)):
            it = np.concatenate([s.D[filtro(s), s.c["o_inclinazione"]] * 90 for s in sims])
            ib = np.concatenate([r[3][filtro(s)] for s, r in tutte])
            if len(it) < 20:
                continue
            print(f"  {etichetta:24s} media tu {it.mean():5.1f}° bot {ib.mean():5.1f}°   "
                  f"oltre 45° in basso: tu {np.mean(it > 45) * 100:3.0f}% bot {np.mean(ib > 45) * 100:3.0f}%")
        fa = np.mean([r[4].mean() for _, r in tutte])
        print(f"  tempo con la mira dal profilo arco (arco teso): {fa * 100:.1f}%")

    gu = np.concatenate([s.Y[:, ui["gira_orizzontale"]] * R for s in sims])
    gb = np.concatenate([r[0][:, ui["gira_orizzontale"]] * R for _, r in tutte])
    tu, bot = statistiche_mouse(gu), statistiche_mouse(gb)
    print("\nMOUSE (rotazione orizzontale)")
    print(f"{'fermo':26s}{tu['fermo'] * 100:8.0f}%{bot['fermo'] * 100:8.0f}%")
    for q, lab in (("p50", "velocità tipica"), ("p90", "velocità alta (90%)"), ("p99", "scatti (99%)")):
        print(f"{lab:26s}{tu[q]:8.1f}°{bot[q]:8.1f}°")
    print(f"{'fluidità (0-1)':26s}{tu['fluidita']:9.2f}{bot['fluidita']:9.2f}")
    print(f"{'inversioni di direzione':26s}{tu['inversioni'] * 100:8.0f}%{bot['inversioni'] * 100:8.0f}%")

    eu = np.concatenate([np.where(s.D[:, s.c["o_bersaglio_presente"]] > 0.5, np.hypot(
        s.D[:, s.c["o_bersaglio_errore_oriz"]] * 180, s.D[:, s.c["o_bersaglio_errore_vert"]] * 90), np.nan) for s in sims])
    eb = np.concatenate([r[1] for _, r in tutte])
    # "Mirino sull'avversario" per te con la STESSA formula usata per il bot nel simulatore (sagoma
    # approssimata): il dato vero del gioco è molto più severo, e confrontarli dava numeri falsati.
    def mirino_formula(s):
        D, c = s.D, s.c
        dist = np.maximum(0.5, D[:, c["o_bersaglio_distanza"]] * 6)
        eo, ev = D[:, c["o_bersaglio_errore_oriz"]] * 180, D[:, c["o_bersaglio_errore_vert"]] * 90
        return ((D[:, c["o_bersaglio_presente"]] > 0.5) & (D[:, c["o_bersaglio_giocatore"]] > 0.5)
                & (np.abs(eo) < np.degrees(np.arctan(0.35 / dist))) & (np.abs(ev) < np.degrees(np.arctan(0.95 / dist))))
    mir_tu = np.mean(np.concatenate([mirino_formula(s) for s in sims]))
    print("\nCOMBATTIMENTO (avversario entro 6 blocchi)")
    print(f"{'distanza dal centro':26s}{np.nanmedian(eu):8.1f}°{np.nanmedian(eb):8.1f}°")
    eo_tu = np.concatenate([s.D[s.D[:, s.c["o_bersaglio_presente"]] > 0.5, s.c["o_bersaglio_errore_oriz"]] * 180
                            for s in sims])
    eo_b = np.concatenate([r[5][~np.isnan(r[5])] for _, r in tutte])
    if len(eo_tu) and len(eo_b):
        # Errore con il segno: se è lontano da 0 il bot resta sempre da un lato del bersaglio
        print(f"{'errore oriz. con segno':26s}{np.mean(eo_tu[np.abs(eo_tu) < 30]):+8.1f}°{np.mean(eo_b[np.abs(eo_b) < 30]):+8.1f}°")
        print(f"{'mirino entro 3° (oriz.)':26s}{(np.abs(eo_tu) < 3).mean() * 100:8.0f}%{(np.abs(eo_b) < 3).mean() * 100:8.0f}%")
    print(f"{'mirino sull avversario':26s}{mir_tu * 100:8.0f}%{np.mean(np.concatenate([r[2] for _, r in tutte])) * 100:8.0f}%")
    colpi_veri = int(sum(s.D[:, s.c["x_colpo"]].sum() for s in sims))
    colpi_tu = int(sum(((s.D[:, s.c["x_clic_sinistro"]] > 0) & mirino_formula(s)).sum() for s in sims))
    colpi_b = sum(((r[0][:, ui["clic_sinistro"]] > 0) & r[2]).sum() for _, r in tutte) / args.partite
    print(f"{'clic sinistri a segno':26s}{colpi_tu:9d}{colpi_b:9.0f}   (stessa stima per tutti e due;"
          f" i tuoi colpi veri registrati: {colpi_veri})")

    # Da lontano: avversario visibile oltre 6 blocchi (canna, inseguimento)
    el_tu = np.abs(np.concatenate([s.O[[s.lontano(o) for o in s.O], s.oi["giocatore0_errore_oriz"]] * 180 for s in sims]))
    el_b = np.abs(np.concatenate([r[6][~np.isnan(r[6])] for _, r in tutte]))
    if len(el_tu) >= 50 and len(el_b):
        lont = [np.array([s.lontano(o) for o in s.O]) for s in sims]
        g_tu = np.concatenate([np.abs(s.Y[l, ui["gira_orizzontale"]]) * R for s, l in zip(sims, lont)])
        g_b = np.concatenate([np.abs(r[0][l, ui["gira_orizzontale"]]) * R for (s, r) in tutte
                              for l in [lont[sims.index(s)]]])
        print("\nDA LONTANO (avversario visibile oltre 6 blocchi)")
        print(f"{'errore oriz. tipico':26s}{np.median(el_tu):8.1f}°{np.median(el_b):8.1f}°")
        print(f"{'giro medio per tick':26s}{g_tu.mean():8.1f}°{g_b.mean():8.1f}°")
        cd_tu = np.concatenate([s.Y[l, ui["clic_destro"]] for s, l in zip(sims, lont)]).mean() * 1200
        cd_b = np.concatenate([r[0][l, ui["clic_destro"]] for (s, r) in tutte for l in [lont[sims.index(s)]]]).mean() * 1200
        print(f"{'clic destri al minuto':26s}{cd_tu:9.0f}{cd_b:9.0f}")


if __name__ == "__main__":
    main()
