#!/usr/bin/env python3
"""Esito del confronto di fluidita' fra due build della Libreria, con le regole fissate prima dei dati (docs/bench/copione-confronto-r13.md).

  confronto.py <cartella con M1.txt P1.txt P2.txt M2.txt M3.txt P3.txt> --minimo <fotogrammi>     le uscite di `am instrument -r`
  confronto.py --csv <file>                                                                       le righe del 17 e del 18/12, stesse colonne

Esce 0 se un esito c'e' (anche «non misurabile»), 2 se i file non sono quelli attesi: allora non si interpreta niente.
"""
import argparse
import re
import sys
from pathlib import Path
from statistics import median

COLONNE = ("run,blocco,gesto,ms,fotogrammi,ritardo,ritardo_pct,ritardo_legacy_pct,p50,p90,p95,p99,ui_lenti,vsync_persi,mem_prima_kb,mem_dopo_kb,"
           "temp_decimi,termico,pswpin_prima,pswpin_dopo,pgmajfault_prima,pgmajfault_dopo,esito").split(",")
BYTE = {"M": 364150605, "P": 342269718}
ORDINE = ("M1", "P1", "P2", "M2", "M3", "P3")
GESTI = ("nascita", "rientro")
GIRI, GIRI_MINIMI, COPPIE_MINIME = 8, 5, 2
SOGLIA_PUNTI, RAPPORTO_MEMORIA, SCARTO_MEMORIA = 5.0, 2.0, 500
CONTATORI = ("pswpin", "pgmajfault")


class Inatteso(Exception):
    """Un file che non e' quello che doveva essere."""


def pretendi(vero, perche):
    if not vero:
        raise Inatteso(perche)


def riga(testo, dove):
    campi = testo.split(",")
    pretendi(len(campi) == len(COLONNE), f"{dove}: {len(campi)} colonne invece di {len(COLONNE)}")
    r = dict(zip(COLONNE, campi))
    pretendi(r["gesto"] in GESTI, f"{dove}: gesto «{r['gesto']}»")
    for c in COLONNE[3:-1]:
        pretendi(re.fullmatch(r"\d+(\.\d+)?", r[c]), f"{dove}: {c} = «{r[c]}»")
        r[c] = float(r[c])
    return r


def uscita(testo, nome, minimo):
    """Le righe di un blocco dall'uscita di `am instrument -r`. Un blocco fermato, di un'altra build o con un altro minimo non vale."""
    righe = testo.replace("\r\n", "\n").split("\n")
    stato = [x[len("INSTRUMENTATION_STATUS: riga="):] for x in righe if x.startswith("INSTRUMENTATION_STATUS: riga=")]
    esiti = [x for x in righe if x.startswith("INSTRUMENTATION_RESULT: esito=")]
    pretendi(esiti == ["INSTRUMENTATION_RESULT: esito=FINITO"], f"{nome}: non finito ({'; '.join(esiti) or 'nessun esito'})")
    pretendi([x for x in stato if x.startswith("BUILD ")] == [f"BUILD {BYTE[nome[0]]} byte"], f"{nome}: la build non e' quella attesa")
    pretendi([x for x in stato if x.startswith("COLONNE ")] == ["COLONNE " + ",".join(COLONNE)], f"{nome}: colonne diverse")
    dati = [riga(x[5:], nome) for x in stato if x.startswith("RIGA ")]
    for r in dati:
        pretendi(r["fotogrammi"] >= minimo, f"{nome}: {r['run']} ha {r['fotogrammi']:.0f} fotogrammi, sotto il minimo {minimo}")
    return dati


def controlla(blocchi):
    pretendi(sorted(blocchi) == sorted(ORDINE), "blocchi presenti: " + " ".join(sorted(blocchi)))
    for nome, dati in blocchi.items():
        visti = [r["run"] for r in dati]
        pretendi(len(visti) == len(set(visti)), f"{nome}: giri ripetuti")
        for r in dati:
            m = re.fullmatch(rf"{nome}-{r['gesto']}-([1-{GIRI}])", r["run"])
            pretendi(m and r["blocco"] == nome, f"{nome}: riga di un altro blocco ({r['run']})")


def buoni(dati, gesto):
    return [r for r in dati if r["gesto"] == gesto and r["esito"] == "ok"]


def riassunto(dati):
    """Le mediane di un blocco; None per un gesto con meno di cinque giri buoni."""
    tutto = {}
    for g in GESTI:
        b = buoni(dati, g)
        tutto[g] = None if len(b) < GIRI_MINIMI else dict(
            giri=len(b), **{c: median(r[c] for r in b) for c in ("ritardo_pct", "p90", "p99", "fotogrammi", "ms")},
            **{c: median(r[c + "_dopo"] - r[c + "_prima"] for r in b) for c in CONTATORI})
    return tutto


def pressione(m, p):
    """I contatori di memoria, in andata, per cui le due build non hanno lavorato nelle stesse condizioni."""
    return [c for c in CONTATORI if max(m[c], p[c]) > RAPPORTO_MEMORIA * min(m[c], p[c]) and abs(m[c] - p[c]) > SCARTO_MEMORIA]


def giudica(blocchi):
    controlla(blocchi)
    s = {n: riassunto(blocchi[n]) for n in ORDINE}
    coppie = []
    for i in "123":
        m, p = s["M" + i], s["P" + i]
        if not all(m.values()) or not all(p.values()):
            coppie.append((i, None, None, f"meno di {GIRI_MINIMI} giri buoni"))
            continue
        fuori = pressione(m["nascita"], p["nascita"])
        coppie.append((i, *(m[g]["ritardo_pct"] - p[g]["ritardo_pct"] for g in GESTI), "memoria: " + ", ".join(fuori) if fuori else ""))
    valide = [n for _, n, _, perche in coppie if not perche]
    if len(valide) < COPPIE_MINIME:
        esito = f"NON MISURABILE: {len(valide)} coppie valide, ne servono {COPPIE_MINIME}"
    else:
        centro = median(valide)
        concordi = all(x > 0 for x in valide) or all(x < 0 for x in valide)
        if concordi and abs(centro) >= SOGLIA_PUNTI:
            esito = f"DIFFERENZA VERA: M {'PEGGIORE' if centro > 0 else 'MIGLIORE'} di P, {punti(centro)} punti in andata"
        else:
            esito = f"NON DISTINGUIBILI: {punti(centro)} punti in andata" + ("" if concordi else ", segni diversi fra le coppie")
    return s, coppie, esito


def n(x, cifre=2):
    return f"{x:.{cifre}f}".replace(".", ",")


def punti(x):
    return ("+" if x > 0 else "") + n(x)


def rapporto(s, coppie, esito):
    r = [f"**{esito}**", "", "| Blocco | Giri | nascita % | p90 ms | p99 ms | Giri | rientro % | p90 ms | p99 ms | Δ`pswpin` | Δ`pgmajfault` |", "|---|" + "---:|" * 10]
    for b in ORDINE:
        celle = []
        for g in GESTI:
            d = s[b][g]
            celle += [str(d["giri"]), n(d["ritardo_pct"]), n(d["p90"], 1), n(d["p99"], 1)] if d else [f"<{GIRI_MINIMI}", "–", "–", "–"]
        a = s[b]["nascita"]
        r.append(f"| {b} | " + " | ".join(celle + ([n(a[c], 1) for c in CONTATORI] if a else ["–", "–"])) + " |")
    r += ["", "| M − P | nascita, punti | rientro, punti | Vale |", "|---|---:|---:|---|"]
    r += [f"| Coppia {i} | " + ("– | –" if a is None else f"{punti(a)} | {punti(b)}") + f" | {'no, ' + perche if perche else 'sì'} |"
          for i, a, b, perche in coppie]
    return "\n".join(r)


def main(argomenti):
    a = argparse.ArgumentParser(description="Esito del confronto di fluidita'")
    a.add_argument("cartella", nargs="?")
    a.add_argument("--minimo", type=int)
    a.add_argument("--csv")
    o = a.parse_args(argomenti)
    if bool(o.cartella) == bool(o.csv) or (o.cartella and not o.minimo):
        a.error("una cartella con --minimo, oppure --csv")
    try:
        if o.csv:
            testo = [x for x in Path(o.csv).read_text(encoding="utf-8-sig").splitlines() if x.strip()]
            pretendi(testo and testo[0] == ",".join(COLONNE), "intestazione del CSV diversa")
            blocchi = {}
            for x in testo[1:]:
                r = riga(x, "CSV")
                blocchi.setdefault(r["blocco"], []).append(r)
        else:
            blocchi = {}
            for nome in ORDINE:
                f = Path(o.cartella) / f"{nome}.txt"
                pretendi(f.is_file(), f"manca {f.name}")
                blocchi[nome] = uscita(f.read_bytes().decode("utf-8"), nome, o.minimo)
        print(rapporto(*giudica(blocchi)))
    except Inatteso as e:
        print(f"NIENTE ESITO: {e}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
