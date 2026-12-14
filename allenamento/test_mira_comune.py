import tempfile
import unittest
from pathlib import Path

import numpy as np

from mira_comune import dividi_sessioni, leggi_csv


class SuddivisioneTest(unittest.TestCase):
    def test_riserva_sessioni_intere_e_recenti(self):
        allen, valid = dividi_sessioni([800, 900, 200, 300], 0.23, 64, 5)
        self.assertEqual(allen, [(0, slice(None)), (1, slice(None))])
        self.assertEqual(valid, [(2, slice(None)), (3, slice(None))])

    def test_una_sessione_lascia_un_margine(self):
        allen, valid = dividi_sessioni([100], 0.2, 64, 5)
        self.assertEqual(allen, [(0, slice(0, 80))])
        self.assertEqual(valid, [(0, slice(85, None))])

    def test_rifiuta_una_sessione_troppo_corta(self):
        with self.assertRaises(ValueError):
            dividi_sessioni([70], 0.2, 64, 5)

    def test_rifiuta_una_quota_senza_validazione(self):
        with self.assertRaises(ValueError):
            dividi_sessioni([80, 80], 0, 64, 5)


class ScalaTest(unittest.TestCase):
    def test_legge_legacy_e_csv_con_scala_esplicita(self):
        header = "a_gira_orizzontale,o_prima2_gira_verticale,a_clic_sinistro"
        with tempfile.TemporaryDirectory() as cartella:
            path = Path(cartella) / "sessione.csv"
            for testo in (f"{header}\n1,-0.5,1\n", f"{header},x_rotazione_max\n1,-0.5,1,30\n"):
                with self.subTest(testo=testo):
                    path.write_text(testo, encoding="utf-8")
                    nomi, valori = leggi_csv(path)
                    self.assertEqual(nomi[-1], "x_rotazione_max")
                    np.testing.assert_array_equal(valori, [[0.5, -0.25, 1, 60]])
                    _, originale = leggi_csv(path, rotazione_max=30)
                    np.testing.assert_array_equal(originale, [[1, -0.5, 1, 30]])

    def test_coerenza_di_colonne_con_riga_tagliata(self):
        with tempfile.TemporaryDirectory() as cartella:
            path = Path(cartella) / "sessione.csv"
            path.write_text("a_gira_orizzontale,x_rotazione_max\n0.25,60\n0.5\n", encoding="utf-8")
            _, valori = leggi_csv(path)
            np.testing.assert_array_equal(valori, [[0.25, 60]])


if __name__ == "__main__":
    unittest.main()
