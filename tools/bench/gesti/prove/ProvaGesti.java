package dev.pampa.mycloudgallery.gesti;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.MotionEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * [Gesti] vero, con un Android finto (`prove/finti`) e un orologio finto: a chi va il dito, quando, e che venga sempre tolto. Ogni comando, strisciata e pausa
 * finisce in un registro, confrontato per intero con quello atteso: una lettura o una guardia spostata si vede.
 */
public final class ProvaGesti {
  private static int fatte = 0;

  private static void vero(String nome, boolean esito) {
    fatte++;
    if (!esito) throw new AssertionError(nome + "\n  uscita: " + Instrumentation.uscita.getString("esito", "") + "\n  righe: " + Instrumentation.righe);
  }

  private static void uguale(String nome, String atteso, String trovato) {
    fatte++;
    if (atteso.equals(trovato)) return;
    int i = 0;
    while (i < Math.min(atteso.length(), trovato.length()) && atteso.charAt(i) == trovato.charAt(i)) i++;
    int da = Math.max(0, i - 80);
    throw new AssertionError(nome + "\n  atteso:  " + atteso.substring(da, Math.min(atteso.length(), i + 80)) + "\n  trovato: " + trovato.substring(da, Math.min(trovato.length(), i + 80)));
  }

  private static final String APP = "dev.pampa.mycloudgallery.debug";

  /** Un tablet: [guasto] dice che cosa va storto, dal dito [dalDito] al dito [alDito]. */
  private static final class Tablet extends UiAutomation {
    final List<MotionEvent> eventi = new ArrayList<>();
    final StringBuilder registro = new StringBuilder();
    final String guasto;
    final int dalDito;
    final int alDito;
    int dita = 0;
    boolean appoggiato = false;
    long azzerato = 0;
    long ultimo = SystemClock.ora;
    long giuDa;
    float partenza;
    int giri = 0;

    Tablet(String guasto, int dalDito, int alDito) {
      this.guasto = guasto;
      this.dalDito = dalDito;
      this.alDito = alDito;
    }

    boolean ora(String quale) {
      return guasto.equals(quale) && dita >= dalDito && dita <= alDito;
    }

    void segna(String che, long da) {
      if (da > ultimo) registro.append("p").append(da - ultimo).append(' ');
      registro.append(che).append(' ');
      ultimo = SystemClock.ora;
    }

    @Override
    public boolean injectInputEvent(MotionEvent e, boolean sync) {
      if (sync) throw new AssertionError("iniezione che aspetta l'app");
      if (e.azione == MotionEvent.ACTION_DOWN) {
        dita++;
        if (ora("dito rifiutato")) return false;
        long da = SystemClock.ora;
        SystemClock.ora += ora("trattenuto") ? 101 : ora("quasi trattenuto") ? 100 : 16;
        segna("giu", da);
        giuDa = SystemClock.ora;
        if (ora("azzerato da altri")) azzerato = SystemClock.uptimeNanos();
        partenza = e.y;
      }
      if (e.azione == MotionEvent.ACTION_MOVE && ora("mossa rifiutata")) return false;
      if (e.azione == MotionEvent.ACTION_UP || e.azione == MotionEvent.ACTION_CANCEL) {
        registro.append((int) partenza).append('-').append((int) e.y).append(e.azione == MotionEvent.ACTION_UP ? " su" : " via").append(SystemClock.ora - giuDa).append(' ');
        ultimo = SystemClock.ora;
      }
      eventi.add(e);
      appoggiato = e.azione == MotionEvent.ACTION_DOWN || e.azione == MotionEvent.ACTION_MOVE;
      return true;
    }

    @Override
    public ParcelFileDescriptor executeShellCommand(String c) {
      if (appoggiato) throw new AssertionError("lettura col dito giu': " + c);
      long da = SystemClock.ora;
      SystemClock.ora += 20;
      String[] r = risposta(c);
      segna(r[0], da);
      return new ParcelFileDescriptor(r[1]);
    }

    private String finestra(String nome, String zona) {
      return nome + ", id=4, displayId=0, inputConfig=0x0, samsungFlags=0x0, alpha=1, frame=[0,0][1600,2560], globalScale=1, touchableRegion=" + zona
          + ", pTouchableRegion=<empty>, 1HXY=[0, 0, 0], ownerPid=1, x\n        transform (ROT_0)\n";
    }

    /** Nome corto per il registro e testo. Solo i comandi esatti: per un altro pacchetto, o un comando in piu', si ferma. */
    private String[] risposta(String c) {
      giri++;
      switch (c) {
        case "pm path --user 0 " + APP: return new String[] {"pm", "package:/data/app/x/base.apk\n"};
        case "stat -c %s /data/app/x/base.apk": return new String[] {"stat", "342269718\n"};
        case "dumpsys window displays": {
          String chi = ora("altra app") ? "esempio/.Altra" : APP + "/.MainActivity";
          return new String[] {"W", "  Display: mDisplayId=0\n    init=1600x2560 cur=" + (ora("girato") ? "2560x1600" : "1600x2560") + "\n  mCurrentFocus=Window{a1 u0 " + chi + "}\n"};
        }
        case "dumpsys input": {
          String sopra = ora("sopra") ? "[720,716][721,717]" : ora("in mezzo") ? "[720,1279][721,1280]" : ora("sotto") ? "[720,1843][721,1844]" : "[719,0][720,2560]|[721,0][1600,2560]";
          return new String[] {"I", "  Display: 0\n    Windows:\n      0: name=" + finestra("b1 InputMethod", sopra) + "      1: name=" + finestra("a1 " + APP + "/.MainActivity", "[0,0][1600,2560]")
              + "  mMaximumObscuringOpacityForTouch: 0.8\nInput Manager Service (Java) State:\n  Gesture Monitors (implemented as spy windows):\n    0: name='[Gesture Monitor] x', token=y\n"};
        }
        case "dumpsys gfxinfo " + APP + " reset":
          if (!ora("gfxinfo non si azzera")) azzerato = SystemClock.uptimeNanos() - 5_000_000;
          return new String[] {"azzera", ""};
        case "dumpsys gfxinfo " + APP: {
          int n = ora("griglia ferma") ? 0 : 512 + dita;
          return new String[] {"gfx", "Stats since: " + azzerato + "ns\nTotal frames rendered: " + n + "\nJanky frames: 12 (3.40%)\nJanky frames (legacy): 13 (5.60%)\n50th percentile: 5ms\n"
              + "90th percentile: 6ms\n95th percentile: 7ms\n99th percentile: 8ms\nNumber Missed Vsync: 9\nNumber Slow UI thread: 10\n"};
        }
        // Ogni lettura da' un numero diverso: uno copiato o scambiato si vede nella riga.
        case "cat /proc/vmstat": return new String[] {"vm", "pswpin " + (1_000 + giri) + "\npgmajfault " + (2_000 + giri) + "\n"};
        case "cat /proc/meminfo": return new String[] {"mem", "MemAvailable:   " + (ora("poca memoria") ? 1_048_575 : 1_500_000 + giri) + " kB\n"};
        case "dumpsys battery": return new String[] {"batt", "  temperature: " + (200 + giri % 50) + "\n"};
        case "dumpsys thermalservice": return new String[] {"term", "Thermal Status: " + (ora("caldo") ? 1 : 0) + "\n"};
        default: throw new AssertionError("comando non previsto: " + c);
      }
    }
  }

  private static Tablet corsa(String modo, String nome, String guasto, int dalDito) {
    return corsa(modo, nome, guasto, dalDito, Integer.MAX_VALUE, "342269718", "300");
  }

  private static Tablet corsa(String modo, String nome, String guasto, int dalDito, int alDito, String dimensione, String minimo) {
    SystemClock.ora = 10_000;
    Tablet t = new Tablet(guasto, dalDito, alDito);
    Instrumentation.ui = t;
    Instrumentation.righe.clear();
    Bundle b = new Bundle();
    b.putString("modo", modo);
    b.putString("nome", nome);
    b.putString("byte", dimensione);
    b.putString("minimo", minimo);
    new Gesti().onCreate(b);
    vero(modo + "/" + guasto + ": dito tolto", !t.appoggiato);
    vero(modo + "/" + guasto + ": codice", Instrumentation.codice == (finito() ? Activity.RESULT_OK : Activity.RESULT_CANCELED));
    return t;
  }

  private static boolean finito() {
    return Instrumentation.uscita.getString("esito", "").equals("FINITO");
  }

  private static boolean fermo(String perche) {
    return Instrumentation.uscita.getString("esito", "").startsWith("FERMO ") && Instrumentation.uscita.getString("esito", "").contains(perche);
  }

  private static List<String> righe(String inizio) {
    return Instrumentation.righe.stream().filter(r -> r.startsWith(inizio)).toList();
  }

  // Il registro atteso, a pezzi.
  private static final String GUARDIA = "W I ";
  private static final String INIZIO = "pm stat " + GUARDIA;

  private static String strisciate(int quante, boolean versoIVecchi) {
    String una = "giu " + (versoIVecchi ? "716-1843" : "1843-716") + " su450 ";
    // 630 ms da una partenza all'altra: 16 di attesa del dito, 450 di corsa, 164 di pausa.
    return String.join("p164 ", java.util.Collections.nCopies(quante, una));
  }

  private static String inFondo() {
    return String.join("p180 ", java.util.Collections.nCopies(8, GUARDIA + strisciate(1, false))) + "p1680 " + GUARDIA;
  }

  private static String misura(int quante, boolean versoIVecchi) {
    return "mem vm " + GUARDIA + "azzera " + strisciate(quante, versoIVecchi) + "p3000 vm gfx mem batt term " + GUARDIA;
  }

  private static String taratura(int quante, boolean versoIVecchi) {
    return GUARDIA + "azzera " + strisciate(quante, versoIVecchi) + "p3000 gfx " + GUARDIA;
  }

  private static final String PREPARAZIONE = INIZIO + "mem " + inFondo() + strisciate(4, true) + "p1200 " + GUARDIA + strisciate(5, false) + "p1200 " + inFondo();

  public static void main(String[] args) {
    Tablet t = corsa("prova", "", "", 0);
    vero("prova: finita senza toccare", finito() && t.eventi.isEmpty() && righe("PROVA ").size() == 1 && righe("ATTESE").isEmpty());
    uguale("prova: letture", INIZIO + "azzera gfx vm mem batt term " + GUARDIA, t.registro.toString());
    vero("accessibilita': non accesa e non tolta a chi la usa", t.flags == 3);

    t = corsa("taratura", "", "", 0);
    vero("taratura: finita", finito() && righe("TARATURA ").size() == 2 && righe("RIGA ").isEmpty());
    uguale("taratura: registro", INIZIO + inFondo() + taratura(4, true) + taratura(5, false), t.registro.toString());
    vero("taratura: andata", righe("TARATURA andata").get(0).startsWith("TARATURA andata fotogrammi=524 durata_ms=2356 ritardo_evento_max_ms=0 attesa_dito_max_ms=16 strisciate=0-466;630-1096;"));
    vero("taratura: ritorno", righe("TARATURA ritorno").get(0).startsWith("TARATURA ritorno fotogrammi=529 durata_ms=2986 "));
    vero("taratura: attese", righe("ATTESE ").equals(List.of("ATTESE dita=17 mediana=16 p95=16 massimo=16 trattenute=0")));

    t = corsa("blocco", "P1", "", 0);
    vero("blocco: 16 righe buone", finito() && righe("RIGA P1-").size() == 16 && righe("RIGA ").stream().allMatch(r -> r.endsWith(",ok")));
    uguale("blocco: registro", PREPARAZIONE + (misura(4, true) + misura(5, false) + inFondo()).repeat(8), t.registro.toString());
    // Le letture di ogni misura sono in fila: prima mem e vm, poi 3 di guardia e azzeramento, poi vm, gfx, mem, batteria e termico.
    long n = Long.parseLong(righe("RIGA ").get(0).split(",")[14]) - 1_500_000;
    uguale("blocco: prima riga", "RIGA P1-nascita-1,P1,nascita,2356,541,12,3.40,5.60,5,6,7,8,10,9," + (1_500_000 + n) + "," + (1_500_000 + n + 7) + "," + (200 + (n + 8) % 50) + ",0,"
        + (1_000 + n + 1) + "," + (1_000 + n + 5) + "," + (2_000 + n + 1) + "," + (2_000 + n + 5) + ",ok", righe("RIGA ").get(0));
    vero("blocco: nomi", righe("RIGA ").get(1).startsWith("RIGA P1-rientro-1,P1,rientro,2986,546,") && righe("RIGA ").get(15).startsWith("RIGA P1-rientro-8,"));
    vero("blocco: la build in ogni giro", righe("TEMPI P1-").size() == 16 && righe("TEMPI ").stream().allMatch(r -> r.contains(" byte=342269718 ")));
    MotionEvent prima = null;
    for (MotionEvent e : t.eventi) {
      if (e.tipo != MotionEvent.TOOL_TYPE_FINGER || e.fonte != 4098 || e.x != 720f || e.y < 716f || e.y > 1843f || e.pressione != 1f) throw new AssertionError("evento fuori posto");
      if (prima != null && e.azione == MotionEvent.ACTION_MOVE && (e.giu != prima.giu || e.quando < prima.quando || e.quando - prima.quando > 24)) throw new AssertionError("tempi");
      // Corsa uniforme: 8 ms ogni volta, quindi poco piu' di 20 px, e 5 nell'ultimo tratto.
      if (prima != null && prima.azione == MotionEvent.ACTION_MOVE && e.azione == MotionEvent.ACTION_MOVE && Math.abs(Math.abs(e.y - prima.y) - 1127f * (e.quando - prima.quando) / 450f) > .01f) {
        throw new AssertionError("corsa non uniforme");
      }
      prima = e;
    }
    vero("blocco: mosse per strisciata", t.eventi.size() == t.dita * 59L);

    for (String modo : new String[] {"taratura", "blocco"}) {
      t = corsa(modo, "M1", "mossa rifiutata", 10);
      vero(modo + ": mossa rifiutata", fermo("rifiutato") && t.eventi.get(t.eventi.size() - 1).azione == MotionEvent.ACTION_CANCEL && t.dita == 10);
      t = corsa(modo, "M1", "dito rifiutato", 10);
      vero(modo + ": dito rifiutato", fermo("rifiutato") && t.dita == 10);
      // Un'altra app arriva davanti: la serie in corso (dita 9-12) finisce, quella dopo non comincia.
      for (String[] g : new String[][] {{"altra app", "davanti non c'e' la debug"}, {"sopra", "un'altra finestra"}, {"in mezzo", "un'altra finestra"}, {"sotto", "un'altra finestra"},
          {"girato", "schermo 2560x1600"}}) {
        t = corsa(modo, "M1", g[0], 10);
        vero(modo + ": " + g[0], fermo(g[1]) && t.dita == 12);
        t = corsa(modo, "M1", g[0], 4);
        vero(modo + ": " + g[0] + " andando in fondo", fermo(g[1]) && t.dita == 4);
        t = corsa(modo, "M1", g[0], 0);
        vero(modo + ": " + g[0] + " da subito, nessun tocco", fermo(g[1]) && t.dita == 0);
      }
    }

    // Dita trattenute. 25 sono della preparazione: la prima andata misurata ha le dita 26-29, il ritorno 30-34.
    t = corsa("taratura", "", "trattenuto", 10, 10, "342269718", "");
    vero("trattenuto in taratura", fermo("ha aspettato 101 ms") && t.dita == 10 && righe("ATTESE ").get(0).contains("massimo=101"));
    vero("trattenuto: solo giu' e via", t.eventi.get(t.eventi.size() - 1).azione == MotionEvent.ACTION_CANCEL && t.eventi.get(t.eventi.size() - 2).azione == MotionEvent.ACTION_DOWN);
    t = corsa("blocco", "M1", "quasi trattenuto", 27, 27, "342269718", "300");
    vero("attesa al limite", finito() && righe("RIGA ").size() == 16 && righe("TRATTENUTO").isEmpty());
    t = corsa("blocco", "M1", "trattenuto", 27, 27, "342269718", "300");
    vero("trattenuto in andata: perso il giro", finito() && righe("RIGA ").size() == 14 && righe("SCARTATA ").equals(List.of("SCARTATA M1-nascita-1 dito trattenuto", "SCARTATA M1-rientro-1 senza andata")));
    uguale("trattenuto in andata: guardia, poi si torna in fondo", PREPARAZIONE + "mem vm " + GUARDIA + "azzera " + strisciate(1, true) + "p164 giu 716-1843 via0 p1500 " + GUARDIA + inFondo()
        + (misura(4, true) + misura(5, false) + inFondo()).repeat(7), t.registro.toString());
    t = corsa("blocco", "M1", "trattenuto", 31, 31, "342269718", "300");
    vero("trattenuto in ritorno: perso solo il ritorno", finito() && righe("RIGA ").size() == 15 && righe("SCARTATA ").equals(List.of("SCARTATA M1-rientro-1 dito trattenuto")));
    t = corsa("blocco", "M1", "trattenuto", 3, 3, "342269718", "300");
    vero("trattenuto andando in fondo: si rifa'", finito() && righe("RIGA ").size() == 16 && t.dita == 162 && righe("SCARTATA ").isEmpty());
    t = corsa("blocco", "M1", "trattenuto", 9, 9, "342269718", "300");
    vero("trattenuto nel riscaldamento", finito() && righe("RIGA ").size() == 16 && righe("TRATTENUTO riscaldamento").size() == 1);
    t = corsa("blocco", "M1", "trattenuto", 3, 5, "342269718", "300");
    vero("tre trattenute passano", finito() && righe("TRATTENUTO ").size() == 3);
    t = corsa("blocco", "M1", "trattenuto", 3);
    vero("la quarta ferma", fermo("ha aspettato 101 ms") && righe("TRATTENUTO ").size() == 4 && t.dita == 6);

    corsa("blocco", "M1", "griglia ferma", 26);
    vero("griglia ferma", fermo("solo 0 fotogrammi") && righe("RIGA ").isEmpty());
    corsa("blocco", "M1", "", 0, 0, "342269718", "542");
    vero("meno del minimo scelto", fermo("solo 541 fotogrammi") && righe("RIGA ").isEmpty());
    for (String modo : new String[] {"prova", "taratura", "blocco"}) {
      corsa(modo, "M1", "gfxinfo non si azzera", 0);
      vero(modo + ": gfxinfo non si azzera", fermo("non azzerato") && righe("RIGA ").isEmpty());
    }
    for (String modo : new String[] {"taratura", "blocco"}) {
      corsa(modo, "M1", "azzerato da altri", 9);
      vero(modo + ": gfxinfo azzerato a meta' del gesto", fermo("non azzerato") && righe("RIGA ").isEmpty() && righe("TARATURA ").isEmpty());
    }
    t = corsa("blocco", "M1", "poca memoria", 0);
    vero("poca memoria all'inizio", fermo("memoria 1048575 kB") && t.dita == 0);
    corsa("blocco", "M1", "poca memoria", 29, 29, "342269718", "300");
    vero("poca memoria dopo il gesto", finito() && righe("RIGA ").get(0).endsWith(",scartato:ram"));
    corsa("blocco", "M1", "caldo", 29, 29, "342269718", "300");
    vero("caldo", finito() && righe("RIGA ").get(0).endsWith(",scartato:termico") && righe("RIGA ").get(2).endsWith(",ok"));

    // Un risveglio in ritardo si conta dove capita: alla partenza (pausa di 164 ms), durante la corsa (8), all'ultimo tratto (2).
    for (long pausa : new long[] {164, 8, 2}) {
      for (long ritardo : new long[] {50, 51}) {
        long[] quante = {0};
        SystemClock.inPiu = ms -> ms == pausa && ++quante[0] == 1 ? ritardo : 0;
        corsa("taratura", "", "", 0);
        SystemClock.inPiu = ms -> 0;
        boolean inFondo = pausa != 164;
        vero("ritardo di " + ritardo + " ms nella pausa da " + pausa, finito() && quante[0] > 0 && (inFondo || righe("TARATURA andata").get(0).contains("ritardo_evento_max_ms=" + ritardo + " ")));
        quante[0] = 0;
        // Nel blocco: la prima serie misurata, dopo le 25 dita della preparazione.
        Tablet[] b = new Tablet[1];
        boolean[] fatto = {false};
        SystemClock.inPiu = ms -> {
          b[0] = (Tablet) Instrumentation.ui;
          if (fatto[0] || ms != pausa || b[0].dita != 26) return 0;
          fatto[0] = true;
          return ritardo;
        };
        corsa("blocco", "M1", "", 0);
        SystemClock.inPiu = ms -> 0;
        vero("blocco, ritardo di " + ritardo + " ms nella pausa da " + pausa, finito() && fatto[0] && righe("TEMPI ").get(0).contains(" ritardo_evento_max_ms=" + ritardo + " ")
            && righe("RIGA ").get(0).endsWith(ritardo > 50 ? ",scartato:ritardo" : ",ok") && righe("RIGA ").get(1).endsWith(",ok"));
      }
    }

    t = corsa("blocco", "M1", "", 0, 0, "364150605", "300");
    vero("build diversa da quella attesa", fermo("342269718 byte") && t.dita == 0);
    for (String[] a : new String[][] {{"blocco", "M1", "", "300", "byte"}, {"blocco", "Z9", "342269718", "300", "nome del blocco"}, {"blocco", "M1", "342269718", "", "minimo"},
        {"blocco", "M1", "342269718", "99", "minimo"}, {"altro", "", "342269718", "300", "modo"}}) {
      t = corsa(a[0], a[1], "", 0, 0, a[2], a[3]);
      vero("argomento sbagliato: " + a[4], fermo(a[4]) && t.registro.length() == 0);
    }
    System.out.println(fatte + " prove dei gesti su " + fatte);
  }
}
