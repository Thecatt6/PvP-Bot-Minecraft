"""Lettura e suddivisione delle registrazioni per i trainer e gli strumenti di valutazione."""
import csv
import re

import numpy as np

ROTAZIONE_MAX = 60.0  # gradi per tick che valgono 1.0 (uguale a Osservazione.ROTAZIONE_MAX nella mod)


def intestazione_csv(percorso):
    with open(percorso, newline="", encoding="utf-8") as f:
        return next(csv.reader(f), [])


def intestazione_normalizzata(intestazione):
    return intestazione if "x_rotazione_max" in intestazione else intestazione + ["x_rotazione_max"]


def leggi_csv(percorso, rotazione_max=ROTAZIONE_MAX):
    intestazione = intestazione_csv(percorso)
    if not intestazione:
        raise ValueError(f"{percorso}: manca l'intestazione CSV")
    try:
        dati = np.loadtxt(percorso, delimiter=",", skiprows=1, dtype=np.float32, ndmin=2)
        if dati.size and dati.shape[1] != len(intestazione):
            raise ValueError("Numero di colonne diverso dall'intestazione")
    except ValueError:
        # Riga tagliata (gioco chiuso di colpo mentre registravi): lettura lenta riga per riga
        righe = []
        with open(percorso, newline="", encoding="utf-8") as f:
            lettore = csv.reader(f)
            next(lettore)
            for riga in lettore:
                if len(riga) == len(intestazione):
                    try:
                        righe.append([float(v) for v in riga])
                    except ValueError:
                        pass
        dati = np.array(righe, dtype=np.float32).reshape(-1, len(intestazione))
    dati = dati.reshape(-1, len(intestazione))
    if not np.isfinite(dati).all():
        raise ValueError(f"{percorso}: valori non finiti nella registrazione")
    return converti_rotazione(intestazione, dati, rotazione_max)


def converti_rotazione(intestazione, dati, rotazione_max=ROTAZIONE_MAX):
    """Porta le azioni e la memoria dei giri sulla scala usata dal modello."""
    if not np.isfinite(rotazione_max) or rotazione_max <= 0:
        raise ValueError("La scala di rotazione richiesta deve essere positiva")
    if "x_rotazione_max" not in intestazione:
        intestazione = intestazione_normalizzata(intestazione)
        dati = np.hstack([dati, np.full((len(dati), 1), 30.0, dtype=np.float32)])
    colonna_scala = intestazione.index("x_rotazione_max")
    if np.any(dati[:, colonna_scala] <= 0):
        raise ValueError("La scala di rotazione deve essere positiva")
    fattore = dati[:, colonna_scala] / rotazione_max
    for i, n in enumerate(intestazione):
        if n in ("a_gira_orizzontale", "a_gira_verticale") or re.fullmatch(r"o_prima\d+_gira_(orizzontale|verticale)", n):
            dati[:, i] *= fattore
    dati[:, colonna_scala] = rotazione_max
    return intestazione, dati


def dividi_sessioni(lunghezze, quota, minimo_allena, minimo_valida):
    """Restituisce coppie (indice di sessione, intervallo di tick) per allenamento e validazione.

    Con più sessioni, riserva le più recenti per intero. Con una sola sessione, lascia cinque
    tick di margine tra le parti perché le osservazioni ricordano gli ultimi cinque tick.
    """
    if not 0 < quota < 1:
        raise ValueError("--validazione deve essere fra 0 e 1 (estremi esclusi)")
    if not lunghezze:
        raise ValueError("Nessuna registrazione compatibile e abbastanza lunga")
    if len(lunghezze) == 1:
        n = lunghezze[0]
        massimo_allena = n - 5 - minimo_valida
        if massimo_allena < minimo_allena:
            raise ValueError("Registrazione troppo corta per allenamento e validazione separate")
        taglio = min(massimo_allena, max(minimo_allena, int(n * (1 - quota))))
        return [(0, slice(0, taglio))], [(0, slice(taglio + 5, None))]

    obiettivo = sum(lunghezze) * quota
    tagli = [i for i in range(1, len(lunghezze))
             if max(lunghezze[:i]) >= minimo_allena and max(lunghezze[i:]) >= minimo_valida]
    if not tagli:
        raise ValueError("Non ci sono sessioni distinte abbastanza lunghe per allenamento e validazione")
    taglio = min(tagli, key=lambda i: abs(sum(lunghezze[i:]) - obiettivo))
    return ([(i, slice(None)) for i in range(taglio)],
            [(i, slice(None)) for i in range(taglio, len(lunghezze))])
