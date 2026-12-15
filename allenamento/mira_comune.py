"""Lettura e suddivisione delle registrazioni per i trainer e gli strumenti di valutazione."""
import csv
import os
import re

import numpy as np

ROTAZIONE_MAX = 60.0  # gradi per tick che valgono 1.0 (uguale a Osservazione.ROTAZIONE_MAX nella mod)
SOGLIA_FERMO_GRADI = 0.05
PUNTI_PROFILO_FOTOGRAMMI = 17
MIN_TICK_PROFILO_FOTOGRAMMI = 20


def maschera_mouse_fermo(yaw, pitch, gradi_per_unita=1.0):
    """Indica il mouse fermo dal modulo del giro; supporta sia array NumPy sia tensori PyTorch."""
    scala_quadrata = gradi_per_unita * gradi_per_unita
    return (yaw * yaw + pitch * pitch) * scala_quadrata < SOGLIA_FERMO_GRADI * SOGLIA_FERMO_GRADI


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


def _indice_colonna(intestazione, nome):
    return intestazione.index(nome) if nome in intestazione else -1


def pesi_tick(intestazione, dati, peso_fuori, peso_recupero):
    """Pesi per combattimento, distanza e recupero mira, più la maschera dei tick attivi."""
    def c(nome):
        indice = _indice_colonna(intestazione, "o_" + nome)
        return dati[:, indice] if indice >= 0 else np.zeros(len(dati), np.float32)

    giocatore = (c("giocatore0_presente") > 0.5) & (c("giocatore0_distanza") * 24 < 12)
    mob = (c("mob0_presente") > 0.5) & (c("mob0_visibile") > 0.5) & (c("mob0_distanza") * 16 < 8)
    bersaglio = c("bersaglio_presente") > 0.5
    combatte = giocatore | mob | bersaglio
    errore = np.where(bersaglio, np.abs(c("bersaglio_errore_oriz")) * 180,
                      np.where(giocatore, np.abs(c("giocatore0_errore_oriz")) * 180, 0))
    pesi = np.where(combatte, 1.0, peso_fuori).astype(np.float32)
    pesi[combatte & (errore > 20)] *= peso_recupero
    return pesi, combatte


def carica_profilo_fotogrammi(cartella_dati, intervalli):
    """Curva mediana del movimento per asse e modalità, solo nei tick di training in combattimento."""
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
            with open(percorso, newline="", encoding="utf-8") as file:
                lettore = csv.DictReader(file)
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
            righe.sort(key=lambda riga: riga[0])
            if len(righe) < 2:
                continue
            tempi_ns = np.asarray([riga[1] for riga in righe], dtype=np.float64)
            if np.all(np.diff(tempi_ns) >= 0) and tempi_ns[-1] > tempi_ns[0]:
                tempi = (tempi_ns - tempi_ns[0]) / (tempi_ns[-1] - tempi_ns[0])
            else:
                tempi = np.arange(1, len(righe) + 1, dtype=np.float64) / len(righe)
            for asse in range(2):
                delta = np.abs(np.asarray([riga[asse + 2] for riga in righe], dtype=np.float64))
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
