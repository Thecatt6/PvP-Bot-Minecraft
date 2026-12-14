"""
Confronta come si muove e clicca il bot con come lo fai tu (combattimento ravvicinato contro giocatori).

Legge:
  - le tue registrazioni (tasto J): cartella dati/ con i file sessione_*.csv
  - le partite del bot: cartella dati_bot/ con i file bot_sessione_*.csv (stesso formato, scritte dalla mod)

Uso:
    python confronta_movimento.py --dati "...\\autoattacco\\dati" --bot "...\\autoattacco\\dati_bot" --da 2026-12-13_16-00
    (--da: solo le partite del bot da quella data/ora in poi; --ultimi N: solo le ultime N)

Usa solo partite giocate in locale.
"""
import argparse
import glob
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from misura_movimento import misura, riassunto  # noqa: E402


def main():
    ap = argparse.ArgumentParser(description="Confronta il movimento del bot con il tuo")
    ap.add_argument("--dati", required=True, help="cartella con le tue registrazioni (sessione_*.csv)")
    ap.add_argument("--bot", required=True, help="cartella dati_bot con i file bot_sessione_*.csv")
    ap.add_argument("--da", default=None, help="solo le partite del bot da questa data/ora, es. 2026-12-13_16-00")
    ap.add_argument("--ultimi", type=int, default=0, help="solo le ultime N partite del bot")
    args = ap.parse_args()

    tuoi = sorted(glob.glob(os.path.join(args.dati, "sessione_*.csv")))
    bot = sorted(glob.glob(os.path.join(args.bot, "bot_sessione_*.csv")))
    if args.da:
        bot = [f for f in bot if os.path.basename(f)[len("bot_sessione_"):len("bot_sessione_") + len(args.da)] >= args.da]
    if args.ultimi:
        bot = bot[-args.ultimi:]
    if not tuoi or not bot:
        sys.exit("Mancano registrazioni tue o partite del bot con questi filtri.")
    print("Misuro le tue registrazioni...")
    rt = riassunto(misura(tuoi))
    print("Misuro le partite del bot...")
    Rb = misura(bot)
    if Rb.n("tick_comb") == 0:
        sys.exit("Nelle partite del bot scelte non c'è combattimento ravvicinato contro giocatori.")
    rb = riassunto(Rb)
    print(f"\n{'misura':<34}{'tu':>9}{'bot':>9}")
    for k in rt:
        a, b = rt[k], rb[k]
        nota = ""
        if k not in ("minuti di combattimento", "lanci di canna") and a == a and b == b:
            if abs(a) < 1e-9:
                nota = "ok" if abs(b) < 1 else "bot più alto"
            else:
                r = b / a
                nota = "ok" if 0.75 <= r <= 1.33 else ("bot più alto" if r > 1 else "bot più basso")
        print(f"{k:<34}{a:9.2f}{b:9.2f}   {nota}")
    print("\n'ok' = entro un terzo del tuo valore. Per avvicinare il bot ai tuoi valori: tara_regole.bat.")


if __name__ == "__main__":
    main()
