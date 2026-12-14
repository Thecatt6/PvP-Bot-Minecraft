"""
Tara le regole del bot sui tuoi dati: misura dalle tue registrazioni come ti muovi e clicchi in combattimento e
scrive i tuoi valori in regole_ottimali.properties (il file della schermata del bot, Shift destro).

Le regole estraggono a caso da liste di valori (es. durata degli strafe "4,5,6,7,8"): qui le liste vengono costruite
dai tuoi tempi veri (percentili dal 10° al 90°), così il bot ha il tuo ritmo e non quello preso dalle guide.
Le probabilità (jump reset, W-tap saltato...) diventano le tue frequenze.

Uso:
    python tara_regole.py --dati "...\\autoattacco\\dati" --regole "...\\autoattacco\\regole_ottimali.properties"
    python tara_regole.py ... --prova      (mostra cosa cambierebbe senza scrivere niente)

Prima di scrivere salva il file com'era in regole_ottimali.prima_taratura.properties.
Un valore viene cambiato solo se ci sono abbastanza esempi nelle registrazioni (di base 20).
La mod ricarica il file da sola entro un secondo, anche con il gioco aperto.
"""
import argparse
import glob
import os
import shutil
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from misura_movimento import misura, riassunto  # noqa: E402


def lista(v, n=8, lo=0, hi=None):
    """Lista di interi dai percentili 10-90 dei campioni (i valori ripetuti escono più spesso, come i tuoi)."""
    q = np.percentile(np.asarray(v, float), np.linspace(10, 90, n))
    q = np.round(q).astype(int)
    q = np.maximum(q, lo)
    if hi is not None:
        q = np.minimum(q, hi)
    return ",".join(str(int(x)) for x in q)


def dec(x, cifre=2):
    return f"{float(x):.{cifre}f}"


def calcola(R, minimo):
    """Restituisce {chiave: (valore nuovo, campioni, spiegazione)}."""
    out = {}

    def L(k):
        return R.lista(k)

    def basta(v):
        return len(v) >= minimo

    # Strafe
    v = L("tratto")
    if basta(v):
        out["tratto"] = (lista(v, 9, lo=1, hi=40), len(v), "durata dei tuoi tratti di strafe")
    v = L("pausa")
    if basta(v):
        out["pausa"] = (lista(v, 5, lo=1, hi=10), len(v), "pause fra un tratto e l'altro")
    lati = R.n("strafe_sx") + R.n("strafe_dx")
    if lati >= minimo * 10:
        out["lato_sinistra"] = (dec(R.n("strafe_sx") / lati), lati, "quanto preferisci il lato sinistro (0,5 = uguale)")
    # W-tap / S-tap
    colpi = R.n("colpi")
    if colpi >= minimo:
        reset = min(1.0, (R.n("wtap") + R.n("stap")) / colpi)
        out["prob_salta_wtap"] = (dec(1 - reset), colpi, "colpi dopo cui NON fai né W-tap né S-tap")
    for chiave, k, hi, spieg in (("durata_wtap", "durata_wtap", 15, "quanto tieni W lasciato nel W-tap"),
                                 ("durata_stap", "durata_stap", 15, "quanto tieni S nel S-tap"),
                                 ("ritardo_reset", "ritardo_reset", 7, "tick fra il colpo e il W/S-tap")):
        v = L(k)
        if basta(v):
            out[chiave] = (lista(v, 6, lo=0 if chiave == "ritardo_reset" else 1, hi=hi), len(v), spieg)
    # Distanze
    v = L("dist_colpo")
    if basta(v):
        a, b = np.percentile(v, [25, 75])
        out["distanza_ideale_min"] = (dec(a), len(v), "distanza a cui colpisci (25%)")
        out["distanza_ideale_max"] = (dec(b), len(v), "distanza a cui colpisci (75%)")
        w = L("dist_min_dopo_colpo")
        if basta(w):
            c, d = np.percentile(w, [25, 75])
            c, d = min(c, a - 0.1), min(d, a - 0.05)
            out["troppo_vicino_min"] = (dec(max(0.5, c)), len(w), "quanto ti avvicini dopo il colpo (25%)")
            out["troppo_vicino_max"] = (dec(max(0.6, d)), len(w), "quanto ti avvicini dopo il colpo (75%)")
    v = L("dist_salto_insegue")
    if basta(v):
        a, b = np.percentile(v, [25, 75])
        out["salti_min"] = (dec(a, 1), len(v), "distanza da cui salti mentre insegui (25%)")
        out["salti_max"] = (dec(b, 1), len(v), "distanza da cui salti mentre insegui (75%)")
    # Clic
    v = L("fra_colpi")
    if basta(v):
        # in 1.8 l'avversario torna colpibile dopo 10 tick: quanto aspetti in più prima del colpo successivo
        out["ritardo_clic"] = (lista(np.maximum(v - 10, 0), 6, lo=0, hi=10), len(v),
                               "tick dopo la fine dell'invulnerabilità prima del colpo successivo (1.8)")
    v = L("clic_per_finestra")
    if basta(v):
        out["clic_extra"] = (lista(np.maximum(v - 1, 0), 6, lo=0, hi=8), len(v),
                             "clic in più durante l'invulnerabilità (1.8, non fanno danno)")
    v = L("carica_clic")
    if basta(v):
        a, b = np.percentile(v, [15, 85])
        out["carica_min"] = (dec(max(0.2, a)), len(v), "ricarica dell'attacco quando clicchi (15%, moderno)")
        out["carica_max"] = (dec(min(1.0, max(b, a + 0.02))), len(v), "ricarica dell'attacco quando clicchi (85%, moderno)")
    # Jump reset
    presi = R.n("colpi_presi_a_terra")
    if presi >= minimo:
        out["prob_jump_reset"] = (dec(R.n("jump_reset") / presi), presi, "quanto spesso salti quando ti colpiscono")
        v = L("reazione_salto")
        if basta(v):
            out["reazione_salto"] = (lista(v, 5, lo=0, hi=3), len(v), "tick fra il colpo preso e il salto")
    # Accovacciato
    tc = R.n("tick_comb")
    if tc >= minimo * 20:
        out["prob_accovacciato"] = (dec(R.n("acc_premute") / tc, 4), tc, "probabilità per tick di accovacciarti in combattimento")
        v = L("durata_acc")
        if basta(v):
            out["durata_accovacciato"] = (lista(v, 5, lo=1, hi=40), len(v), "quanto resti accovacciato")
    # Canna
    v = L("dist_lancio")
    if basta(v):
        a, b = np.percentile(v, [25, 75])
        out["canna_min"] = (dec(a, 1), len(v), "distanza a cui lanci la canna (25%)")
        out["canna_max"] = (dec(b, 1), len(v), "distanza a cui lanci la canna (75%)")
    for chiave, k, n, lo, hi, spieg in (("attesa_canna", "amo_fuori", 6, 1, 30, "tick con la canna in mano dopo il lancio"),
                                        ("ritorno_canna", "ritorno_canna", 4, 0, 10, "tick fra amo a segno e ritorno alla spada"),
                                        ("ricarica_canna", "fra_lanci", 6, 8, 100, "tick fra due lanci")):
        v = L(k)
        if basta(v):
            out[chiave] = (lista(v, n, lo=lo, hi=hi), len(v), spieg)
    # Mangiare
    v = L("vita_mangia")
    if len(v) >= max(5, minimo // 4):
        a, b = np.percentile(v, [25, 75])
        out["mela_min"] = (dec(a, 1), len(v), "vita quando mangi la mela (25%)")
        out["mela_max"] = (dec(max(b, a + 0.5), 1), len(v), "vita quando mangi la mela (75%)")
    v = L("dist_mangia")
    if len(v) >= max(5, minimo // 4):
        a, b = np.percentile(v, [25, 75])
        out["distanza_sicura_min"] = (dec(a, 1), len(v), "distanza dall'avversario quando mangi (25%)")
        out["distanza_sicura_max"] = (dec(max(b, a + 0.5), 1), len(v), "distanza dall'avversario quando mangi (75%)")
    return out


def leggi_properties(percorso):
    if not os.path.exists(percorso):
        return []
    with open(percorso, encoding="utf-8") as f:
        return f.read().splitlines()


def main():
    ap = argparse.ArgumentParser(description="Tara le regole del bot sui tuoi dati")
    ap.add_argument("--dati", required=True, help="cartella con le tue registrazioni (sessione_*.csv)")
    ap.add_argument("--regole", required=True, help="file regole_ottimali.properties dell'istanza")
    ap.add_argument("--minimo", type=int, default=20, help="esempi minimi per cambiare un valore")
    ap.add_argument("--prova", action="store_true", help="mostra soltanto, non scrive")
    args = ap.parse_args()

    file = sorted(glob.glob(os.path.join(args.dati, "sessione_*.csv")))
    if not file:
        sys.exit(f"Nessuna registrazione in {args.dati}")
    print(f"Misuro {len(file)} registrazioni...")
    R = misura(file)
    if R.n("tick_comb") == 0:
        sys.exit("Nelle registrazioni non c'è combattimento ravvicinato contro giocatori.")
    print(f"Combattimento ravvicinato: {R.n('tick_comb') / 1200:.1f} minuti")
    nuovi = calcola(R, args.minimo)

    righe = leggi_properties(args.regole)
    attuali = {}
    for r in righe:
        if "=" in r and not r.lstrip().startswith("#"):
            k, v = r.split("=", 1)
            attuali[k.strip()] = v.strip()
    print(f"\n{'chiave':<24}{'prima':>22}  ->  {'tuo':<22} esempi  cosa")
    for k, (v, n, spieg) in nuovi.items():
        prima = attuali.get(k, "(base)")
        segno = "" if prima == v else " *"
        print(f"{k:<24}{prima:>22}  ->  {v:<22}{n:>6}  {spieg}{segno}")
    print("(* = cambia)")

    if args.prova:
        print("\n--prova: non ho scritto niente.")
        return
    if os.path.exists(args.regole):
        copia = os.path.join(os.path.dirname(args.regole), "regole_ottimali.prima_taratura.properties")
        shutil.copyfile(args.regole, copia)
        print(f"\nCopia del file di prima: {copia}")
    fatte = set()
    for i, r in enumerate(righe):
        if "=" in r and not r.lstrip().startswith("#"):
            k = r.split("=", 1)[0].strip()
            if k in nuovi:
                righe[i] = f"{k}={nuovi[k][0]}"
                fatte.add(k)
    mancanti = [k for k in nuovi if k not in fatte]
    if mancanti:
        righe.append("")
        righe.append("# ===== Tarati da tara_regole.py (la mod li sposta al loro posto la prossima volta che salva) =====")
        for k in mancanti:
            righe.append(f"# {nuovi[k][2]}")
            righe.append(f"{k}={nuovi[k][0]}")
    os.makedirs(os.path.dirname(os.path.abspath(args.regole)), exist_ok=True)
    with open(args.regole, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(righe) + "\n")
    print(f"Scritti {len(nuovi)} valori in {args.regole}")
    print("La mod li ricarica da sola. Per tornare indietro: copia regole_ottimali.prima_taratura.properties al suo posto.")


if __name__ == "__main__":
    main()
