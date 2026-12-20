#!/usr/bin/env python3
"""Prove di confronto.py sui due confronti gia' pubblicati (misure-tab-s9-2026-12-17.md e -18.md), piu' i file che non devono dare un esito."""
import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import confronto as c  # noqa: E402

# blocco: nascita %, rientro %, Δpswpin, Δpgmajfault (mediane dei verbali)
DICIASSETTE = dict(M1=(49.50, 34.92, 97.5, 100.5), P1=(42.11, 31.25, 170, 177), P2=(42.91, 30.09, 102, 104.5), M2=(45.80, 34.20, 697, 849),
                   M3=(47.78, 33.68, 111.5, 122), P3=(43.99, 30.96, 296, 301.5))
DICIOTTO = dict(M1=(24.47, 22.83, 1231.5, 1287), P1=(40.04, 29.67, 532, 583), P2=(38.31, 28.47, 350, 417.5), M2=(26.60, 23.93, 183, 180.5),
                M3=(27.31, 24.91, 1166, 1294.5), P3=(39.68, 30.06, 196.5, 205.5))


def riga(blocco, gesto, giro, pct, sw, pg, esito="ok", fotogrammi=500):
    # Sparse attorno alla mediana, cosi' una media al posto della mediana si vede: l'ultimo giro e' molto lontano.
    d = (-3, -2, -1, 0, 0, 1, 2, 40)[giro - 1]
    return (f"{blocco}-{gesto}-{giro},{blocco},{gesto},2400,{fotogrammi},100,{pct + d:.2f},1.00,10,{30 + d},40,{50 + d},5,6,1300000,1290000,260,0,"
            f"1000,{1000 + sw + d * 2:g},2000,{2000 + pg + d * 2:g},{esito}")


def righe(blocco, valori, **altro):
    """Quattro valori; con due in piu', i contatori di memoria del ritorno sono diversi da quelli dell'andata."""
    a, r, *memoria = valori
    return [riga(blocco, g, i, p, *m, **altro) for i in range(1, 9) for g, p, m in (("nascita", a, memoria[:2]), ("rientro", r, memoria[-2:]))]


def uscita(blocco, valori, byte=None, esito="FINITO", colonne=",".join(c.COLONNE), **altro):
    stato = [f"BUILD {byte or c.BYTE[blocco[0]]} byte", "SCHERMO 1600x2560 x=720 y=716..1843", "COLONNE " + colonne]
    for x in righe(blocco, valori, **altro):
        stato += ["TEMPI " + x.split(",")[0] + " byte=1 durata_ms=2400", "RIGA " + x]
    testo = "".join(f"INSTRUMENTATION_STATUS: riga={x}\nINSTRUMENTATION_STATUS_CODE: 0\n" for x in stato + ["ATTESE dita=99 mediana=2 p95=9 massimo=12 trattenute=0"])
    return (testo + f"INSTRUMENTATION_RESULT: esito={esito}\nINSTRUMENTATION_CODE: -1\n").replace("\n", "\r\n")


class Confronto(unittest.TestCase):
    def lancia(self, tabella, cambia=None, minimo="250", **altro):
        with tempfile.TemporaryDirectory() as d:
            for b, v in tabella.items():
                Path(d, b + ".txt").write_bytes((cambia or {}).get(b, uscita(b, v, **altro)).encode())
            fuori, male = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(fuori), contextlib.redirect_stderr(male):
                codice = c.main([d, "--minimo", minimo])
        return codice, fuori.getvalue(), male.getvalue()

    def test_17_dicembre(self):
        codice, testo, _ = self.lancia(DICIASSETTE)
        self.assertEqual(codice, 0)
        self.assertIn("**DIFFERENZA VERA: M PEGGIORE di P, +5,59 punti in andata**", testo)
        self.assertIn("| Coppia 1 | +7,39 | +3,67 | sì |", testo)
        self.assertIn("| Coppia 2 | +2,89 | +4,11 | no, memoria: pswpin, pgmajfault |", testo)
        self.assertIn("| Coppia 3 | +3,79 | +2,72 | sì |", testo)
        self.assertIn("| M1 | 8 | 49,50 | 30,0 | 50,0 | 8 | 34,92 | 30,0 | 50,0 | 97,5 | 100,5 |", testo)

    def test_18_dicembre(self):
        codice, testo, _ = self.lancia(DICIOTTO)
        self.assertEqual(codice, 0)
        self.assertIn("**NON MISURABILE: 1 coppie valide, ne servono 2**", testo)
        self.assertIn("| Coppia 1 | -15,57 | -6,84 | no, memoria: pswpin, pgmajfault |", testo)
        self.assertIn("| Coppia 2 | -11,71 | -4,54 | sì |", testo)

    def uguali(self, **blocchi):
        return {b: blocchi.get(b, (40, 30, 100, 100)) for b in c.ORDINE}

    def test_migliore_peggiore_e_soglia(self):
        for punti, atteso in ((-5, "M MIGLIORE"), (5, "M PEGGIORE"), (-4.99, "NON DISTINGUIBILI"), (4.99, "NON DISTINGUIBILI"), (0, "NON DISTINGUIBILI")):
            t = self.uguali(**{m: (40 + punti, 30, 100, 100) for m in ("M1", "M2", "M3")})
            self.assertIn(atteso, self.lancia(t)[1], punti)

    def test_segni_diversi(self):
        t = self.uguali(M1=(50, 30, 100, 100), M2=(52, 30, 100, 100), M3=(39, 30, 100, 100))
        self.assertIn("NON DISTINGUIBILI: +10,00 punti in andata, segni diversi", self.lancia(t)[1])

    def test_memoria_servono_rapporto_e_scarto(self):
        for m, p, vale in ((1100, 500, False), (1000, 500, True), (1200, 600, True), (600, 100, True), (601, 100, False), (100, 601, False)):
            testo = self.lancia(self.uguali(M1=(40, 30, m, 100), P1=(40, 30, p, 100)))[1]
            self.assertEqual("| Coppia 1 | 0,00 | 0,00 | " + ("sì |" if vale else "no, memoria: pswpin |") in testo, True, (m, p))

    def test_memoria_conta_solo_in_andata(self):
        self.assertIn("| Coppia 1 | 0,00 | 0,00 | sì |", self.lancia(self.uguali(M1=(40, 30, 100, 100, 9000, 9000)))[1])
        self.assertIn("| Coppia 1 | 0,00 | 0,00 | no, memoria: pgmajfault |", self.lancia(self.uguali(M1=(40, 30, 100, 9000, 100, 100)))[1])

    def test_giri_scartati(self):
        def con(quanti):
            x = uscita("M1", (40, 30, 100, 100))
            for i in range(1, quanti + 1):
                x = "\r\n".join(y[:-2] + "scartato:ram" if f"RIGA M1-rientro-{i}," in y else y for y in x.split("\r\n"))
            return self.lancia(self.uguali(), cambia=dict(M1=x))[1]
        self.assertIn("| Coppia 1 | 0,00 |", con(3))
        self.assertIn("| Coppia 1 | – | – | no, meno di 5 giri buoni |", con(4))

    def test_niente_esito(self):
        v = (40, 30, 100, 100)
        doppia = uscita("M1", v).replace("M1-nascita-2,", "M1-nascita-1,")
        for nome, x in dict(fermo=uscita("M1", v, esito="FERMO IllegalStateException: davanti"), build=uscita("M1", v, byte=c.BYTE["P"]), altro=uscita("P1", v, byte=c.BYTE["M"]),
                            colonne=uscita("M1", v, colonne="run"), doppia=doppia, fotogrammi=uscita("M1", v, fotogrammi=249), vuoto="",
                            troncato=uscita("M1", v).split("INSTRUMENTATION_RESULT")[0]).items():
            codice, testo, male = self.lancia(self.uguali(), cambia=dict(M1=x))
            self.assertEqual((codice, testo), (2, ""), nome)
            self.assertIn("NIENTE ESITO: M1", male, nome)
        t = self.uguali(); del t["P3"]
        self.assertEqual(self.lancia(t)[0], 2)

    def test_csv(self):
        with tempfile.TemporaryDirectory() as d:
            f = Path(d, "righe.csv")
            f.write_text("\n".join([",".join(c.COLONNE)] + [x for b, v in DICIASSETTE.items() for x in righe(b, v)]) + "\n", encoding="utf-8")
            fuori = io.StringIO()
            with contextlib.redirect_stdout(fuori):
                self.assertEqual(c.main(["--csv", str(f)]), 0)
        self.assertIn("+5,59 punti", fuori.getvalue())


if __name__ == "__main__":
    unittest.main()
