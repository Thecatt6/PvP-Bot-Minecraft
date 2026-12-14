import unittest

import numpy as np

from valuta import Simulatore, escludi


class OsservazioneTest(unittest.TestCase):
    def test_hotbar_ed_errore_centrato_seguono_il_bot(self):
        sim = Simulatore.__new__(Simulatore)
        sim.slot_attuale = [0, 1]
        sim.mano = [2, 3]
        sim.hotbar = [[4, 5], [6, 7]]
        sim.errori = [(8, 9, 10), (11, 12, 13)]
        # La registrazione teneva una spada, il bot ha selezionato la canna.
        # Il primo bersaglio era esattamente sul mirino, il secondo è assente.
        o = np.array([1, 0, 1, 0, 1, 0, 0, 1, 1, 0, 0, 0, 0, 0], np.float32)

        sim.proietta_osservazione(o, 1, dyaw=45, dpitch=-18)

        np.testing.assert_array_equal(o[:4], [0, 1, 0, 1])
        np.testing.assert_array_equal(o[4:8], [1, 0, 0, 1])
        np.testing.assert_allclose(o[8:], [1, -0.25, 0.2, 0, 0, 0])


class PrecedenzaTastiTest(unittest.TestCase):
    def test_tiene_il_tasto_piu_probabile_e_in_parita_il_primo(self):
        for uscita, atteso in (([0.1, 0.8], [0, 1]), ([0.9, 0.2], [1, 0]), ([0, 0], [1, 0])):
            with self.subTest(uscita=uscita):
                azione = [1, 1]
                escludi(azione, uscita, 0, 1)
                self.assertEqual(azione, atteso)

    def test_lascia_intatto_il_tasto_premuto_da_solo(self):
        azione = [0, 1]
        escludi(azione, [0.9, 0.2], 0, 1)
        self.assertEqual(azione, [0, 1])


if __name__ == "__main__":
    unittest.main()
