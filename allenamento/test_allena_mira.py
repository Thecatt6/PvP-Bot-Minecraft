import csv
import tempfile
import unittest
from pathlib import Path

import numpy as np

from mira_comune import ROTAZIONE_MAX, carica_profilo_fotogrammi, maschera_mouse_fermo, pesi_tick


class SogliaFermoTest(unittest.TestCase):
    def test_training_e_taratura_usano_il_modulo_totale_del_giro(self):
        giri = np.asarray([[0.04, 0.04], [0.03, 0.02], [0.01, 0.04], [0.0, 0.0]], dtype=np.float32)
        atteso = np.asarray([False, True, True, True])

        etichette_training = maschera_mouse_fermo(giri[:, 0] / ROTAZIONE_MAX,
                                                  giri[:, 1] / ROTAZIONE_MAX, ROTAZIONE_MAX)
        etichette_taratura = maschera_mouse_fermo(giri[:, 0], giri[:, 1])

        np.testing.assert_array_equal(etichette_training, atteso)
        np.testing.assert_array_equal(etichette_taratura, atteso)


class ProfiloFotogrammiTest(unittest.TestCase):
    def crea_sessione(self, cartella, tick, smooth_colonna=True):
        nome = "sessione_test.csv"
        percorso = Path(cartella) / nome
        intestazione = [
            "o_giocatore0_presente",
            "o_giocatore0_distanza",
            "o_mob0_presente",
            "o_mob0_visibile",
            "o_mob0_distanza",
            "o_bersaglio_presente",
        ]
        with percorso.open("w", newline="", encoding="utf-8") as file:
            scrittore = csv.writer(file)
            scrittore.writerow(intestazione)
            scrittore.writerows([[1, 0.2, 0, 0, 0, 0] for _ in range(tick)])

        cartella_frame = Path(cartella) / "fotogrammi"
        cartella_frame.mkdir()
        sidecar = cartella_frame / nome
        header_frame = ["tick", "frame", "tempo_ns", "yaw_delta", "pitch_delta"]
        if smooth_colonna:
            header_frame.append("smooth_camera")
        with sidecar.open("w", newline="", encoding="utf-8") as file:
            scrittore = csv.writer(file)
            scrittore.writerow(header_frame)
            frame = 0
            for numero_tick in range(1, tick + 1):
                # Il 41° tick è volutamente diverso: l'intervallo di training deve escluderlo.
                if numero_tick == tick and tick == 41:
                    smooth, yaw, pitch = 1, (0, 8), (0, 8)
                elif numero_tick <= 20:
                    smooth, yaw, pitch = 0, (1, 3), (2, 2)
                else:
                    smooth, yaw, pitch = 1, (3, 1), (1, 3)
                for frazione, dyaw, dpitch in ((0, yaw[0], pitch[0]), (1, yaw[1], pitch[1])):
                    riga = [numero_tick, frame, numero_tick * 50_000_000 + frazione * 10_000_000,
                            dyaw, dpitch]
                    if smooth_colonna:
                        riga.append(smooth)
                    scrittore.writerow(riga)
                    frame += 1
        return nome

    def test_separa_modalita_e_rispetta_intervallo_di_training(self):
        with tempfile.TemporaryDirectory() as cartella:
            sessione = self.crea_sessione(cartella, 41)
            profilo, conteggi = carica_profilo_fotogrammi(cartella, [(sessione, 0, 40)])

        self.assertEqual(conteggi["normale_yaw"], 20)
        self.assertEqual(conteggi["normale_pitch"], 20)
        self.assertEqual(conteggi["smooth_camera_yaw"], 20)
        self.assertEqual(conteggi["smooth_camera_pitch"], 20)
        self.assertNotIn("generale", profilo)
        self.assertIn("normale", profilo)
        self.assertIn("smooth_camera", profilo)
        self.assertGreater(profilo["smooth_camera"]["yaw"][8], profilo["normale"]["yaw"][8])
        self.assertGreater(profilo["normale"]["pitch"][8], profilo["smooth_camera"]["pitch"][8])
        self.assertAlmostEqual(profilo["smooth_camera"]["yaw"][-1], 1.0)

    def test_sidecar_legacy_produce_un_profilo_generale(self):
        with tempfile.TemporaryDirectory() as cartella:
            sessione = self.crea_sessione(cartella, 21, smooth_colonna=False)
            profilo, conteggi = carica_profilo_fotogrammi(cartella, [(sessione, 0, 21)])

        self.assertEqual(conteggi["generale_yaw"], 21)
        self.assertEqual(conteggi["generale_pitch"], 21)
        self.assertIn("generale", profilo)
        self.assertNotIn("normale", profilo)
        self.assertNotIn("smooth_camera", profilo)

    def test_non_pubblica_profilo_con_meno_di_20_tick(self):
        with tempfile.TemporaryDirectory() as cartella:
            sessione = self.crea_sessione(cartella, 19)
            profilo, conteggi = carica_profilo_fotogrammi(cartella, [(sessione, 0, 19)])

        self.assertEqual(conteggi["normale_yaw"], 19)
        self.assertEqual(conteggi["normale_pitch"], 19)
        self.assertEqual(profilo, {})


class PesiTickTest(unittest.TestCase):
    def test_pesa_combattimento_recupero_e_tick_fuori_combattimento(self):
        intestazione = [
            "o_giocatore0_presente",
            "o_giocatore0_distanza",
            "o_giocatore0_errore_oriz",
            "o_mob0_presente",
            "o_mob0_visibile",
            "o_mob0_distanza",
            "o_bersaglio_presente",
            "o_bersaglio_errore_oriz",
        ]
        dati = np.asarray([
            [1, 0.1, 0.2, 0, 0, 0, 0, 0],
            [0, 0, 0, 0, 0, 0, 0, 0],
            [0, 0, 0, 0, 0, 0, 1, 0.05],
        ], dtype=np.float32)

        pesi, combatte = pesi_tick(intestazione, dati, peso_fuori=0.1, peso_recupero=2.0)

        np.testing.assert_array_equal(combatte, [True, False, True])
        np.testing.assert_allclose(pesi, [2.0, 0.1, 1.0])


if __name__ == "__main__":
    unittest.main()
