package dev.pampa.mycloudgallery.gesti;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Le letture fra un gesto e l'altro, come testo: niente Android qui, si provano su una JVM (`prove/ProvaLetture.java`). */
final class Letture {
  static final String INTESTAZIONE = "run,blocco,gesto,ms,fotogrammi,ritardo,ritardo_pct,ritardo_legacy_pct,p50,p90,p95,p99,ui_lenti,vsync_persi,"
      + "mem_prima_kb,mem_dopo_kb,temp_decimi,termico,pswpin_prima,pswpin_dopo,pgmajfault_prima,pgmajfault_dopo,esito";

  /** 1,0 GiB, la stessa soglia del 17 e del 18/12. */
  static final long MEMORIA_MINIMA_KB = 1_048_576;
  /** Il tablet in verticale, l'unica posizione in cui si misura. */
  static final int LARGO = 1_600;
  static final int ALTO = 2_560;
  /** Il minimo di fotogrammi lo dice chi lancia il blocco, dopo la taratura. Sotto questo, in piu' di 5 s, la griglia non si e' mossa di sicuro. */
  static final long FOTOGRAMMI_MINIMI = 100;
  /** Oltre, la strisciata non e' piu' quella delle altre serie. */
  static final long RITARDO_MASSIMO_MS = 50;

  private Letture() {}

  /** Il primo numero dopo [voce], sulla stessa riga; senza la voce si ferma tutto: un dato che manca non diventa zero. */
  static long numero(String testo, String voce) {
    Matcher m = Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(voce) + "[ \\t]*(\\d+)").matcher(testo);
    if (!m.find()) throw new IllegalStateException("manca «" + voce + "»");
    return Long.parseLong(m.group(1));
  }

  /** La percentuale fra parentesi sulla riga di [voce], col punto com'e' scritta. */
  static String percentuale(String testo, String voce) {
    Matcher m = Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(voce) + "[ \\t]*\\d+ \\(([0-9.]+)%\\)").matcher(testo);
    if (!m.find()) throw new IllegalStateException("manca la percentuale di «" + voce + "»");
    return m.group(1);
  }

  /** La parte di [testo] dalla riga che corrisponde a [inizio] fino alla successiva che corrisponde a [altra]; null se non c'e' una volta sola. */
  private static String sezione(String testo, String inizio, String altra) {
    Matcher da = Pattern.compile("(?m)^" + inizio).matcher(testo);
    if (!da.find()) return null;
    int qui = da.start();
    int dopo = da.end();
    if (da.find()) return null;
    Matcher fine = Pattern.compile("(?m)^" + altra).matcher(testo);
    return testo.substring(qui, fine.find(dopo) ? fine.start() : testo.length());
  }

  /**
   * Perche' non si puo' toccare lo schermo 0, o null se si puo'. Di un'altra finestra non si scrive mai il nome.
   *
   * [displays] e' `dumpsys window displays`: il fuoco e la misura contano solo nella sezione dello schermo 0 (la trasmissione ne aggiunge una, di solito
   * prima). [input] e' `dumpsys input`: l'elenco delle finestre da davanti a dietro con la zona che prende i tocchi, cioe' quello che il sistema usa
   * davvero per decidere a chi va il dito. Il fuoco da solo non basta: schermo diviso, finestre flottanti, PiP e tastiera non lo prendono.
   */
  static String impedimento(String displays, String input, String pacchetto, int[][] punti) {
    String zero = sezione(displays, "[ \\t]*Display: mDisplayId=0\\b", "[ \\t]*Display: mDisplayId=");
    if (zero == null) return "schermo 0 non riconosciuto";
    Matcher fuoco = Pattern.compile("(?m)^[ \\t]*mCurrentFocus=(.*)$").matcher(zero);
    if (!fuoco.find()) return "fuoco non riconosciuto";
    if (!fuoco.group(1).contains(" " + pacchetto + "/")) return "davanti non c'e' la debug";
    if (fuoco.find()) return "fuoco scritto due volte";
    Matcher misura = Pattern.compile("\\bcur=(\\d+)x(\\d+)").matcher(zero);
    if (!misura.find()) return "misura dello schermo non riconosciuta";
    if (!misura.group(1).equals("" + LARGO) || !misura.group(2).equals("" + ALTO)) return "schermo " + misura.group(1) + "x" + misura.group(2);

    // Dopo gli schermi l'elenco e' finito: piu' sotto la parte Java ristampa i sorveglianti dei gesti, numerati da capo, che qui ci sono gia'.
    String finestre = sezione(input, "[ \\t]*Display: 0[ \\t]*$",
        "[ \\t]*(?:Display: -?\\d+[ \\t]*$|mMaximumObscuringOpacityForTouch:|DisplayTopologyGraph:|Gesture Monitors )");
    if (finestre == null) return "elenco delle finestre non riconosciuto";
    List<Finestra> elenco = new ArrayList<>();
    Matcher numero = Pattern.compile("(?m)^[ \\t]*(\\d+): name=").matcher(finestre);
    boolean ancora = numero.find();
    while (ancora) {
      int n = Integer.parseInt(numero.group(1));
      int da = numero.end();
      ancora = numero.find();
      // Fino alla finestra dopo: un titolo puo' andare a capo, e sotto ci sono le righe della trasformazione.
      String testo = finestre.substring(da, ancora ? numero.start() : finestre.length());
      Finestra f = n == elenco.size() ? Finestra.leggi(testo) : null;
      // Una riga saltata o di forma diversa potrebbe essere proprio la finestra che copre la debug.
      if (f == null) return "finestra " + elenco.size() + " non riconosciuta (" + n + Finestra.indizi(testo) + ")";
      elenco.add(f);
    }
    for (int[] p : punti) {
      Finestra sotto = null;
      for (Finestra f : elenco) {
        if (f.prende(p[0], p[1])) {
          sotto = f;
          break;
        }
      }
      if (sotto == null) return "nessuna finestra sotto il dito";
      String quale = " (" + elenco.indexOf(sotto) + sotto.indizi + ", punto " + p[0] + "," + p[1] + ")";
      if (!sotto.nome.matches("[0-9a-f]+ " + Pattern.quote(pacchetto) + "/.*")) return "sotto il dito c'e' un'altra finestra" + quale;
      if (!sotto.cornice.equals("[0,0][" + LARGO + "," + ALTO + "]")) return "la debug non e' a schermo intero" + quale;
    }
    return null;
  }

  /**
   * Una voce dell'elenco di `dumpsys input`, nella forma di Android 16 (`libs/gui/WindowInfo.cpp`), coi tre campi che Samsung aggiunge sul Tab S9.
   * `pTouchableRegion` passa solo vuota: che cosa faccia quando e' piena non lo sappiamo.
   */
  private static final class Finestra {
    private static final Pattern FORMA = Pattern.compile("(?s)'?(.*?)'?, id=-?\\d+, displayId=0, inputConfig=([A-Za-z_0-9| ]+)(?:, samsungFlags=0x[0-9a-f]+)?"
        + ", alpha=[^,]*, frame=(\\[-?\\d+,-?\\d+\\]\\[-?\\d+,-?\\d+\\]), .*?touchableRegion=(<empty>|[\\[\\]0-9,|-]+)"
        + "(?:, pTouchableRegion=<empty>)?(?:, 1HXY=\\[[-+.0-9a-z, ]+\\])?, ownerPid=.*");
    private static final Pattern INDIZI = Pattern.compile("(, inputConfig=.*?, frame=.*?), globalScale=");
    private static final Pattern ZONA = Pattern.compile(", (?:t|pT)ouchableRegion=[^,]*(?:,[-0-9\\[\\]|]+)*");
    private static final Pattern RETTANGOLO = Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");
    final String nome;
    final String cornice;
    final String indizi;
    private final boolean riceve;
    private final String zona;

    private Finestra(Matcher m) {
      nome = m.group(1);
      cornice = m.group(3);
      zona = m.group(4);
      indizi = ", inputConfig=" + m.group(2) + ", frame=" + cornice + ", touchableRegion=" + zona;
      // Le stesse esclusioni del sistema: invisibili, non toccabili, e quelle che ascoltano senza prendersi il tocco.
      List<String> come = List.of(m.group(2).split(" \\| "));
      riceve = !come.contains("NOT_VISIBLE") && !come.contains("NOT_TOUCHABLE") && !come.contains("SPY");
    }

    static Finestra leggi(String testo) {
      Matcher m = FORMA.matcher(testo);
      return m.matches() ? new Finestra(m) : null;
    }

    /** Quel che serve per capire un fermo: forma e posizione, mai un nome. */
    static String indizi(String testo) {
      Matcher come = INDIZI.matcher(testo);
      Matcher dove = ZONA.matcher(testo);
      StringBuilder s = new StringBuilder(come.find() ? come.group(1) : "");
      while (dove.find()) s.append(dove.group());
      return s.toString();
    }

    boolean prende(int x, int y) {
      Matcher r = RETTANGOLO.matcher(zona);
      while (riceve && r.find()) {
        if (x >= Integer.parseInt(r.group(1)) && y >= Integer.parseInt(r.group(2)) && x < Integer.parseInt(r.group(3)) && y < Integer.parseInt(r.group(4))) return true;
      }
      return false;
    }
  }

  /** Le statistiche devono cominciare fra la richiesta di azzerarle e il primo dito: se no dentro ci sono fotogrammi di prima. */
  static void azzerate(String gfx, long primaNs, long dopoNs) {
    long da = numero(gfx, "Stats since:");
    if (da < primaNs || da > dopoNs) throw new IllegalStateException("gfxinfo non azzerato");
  }

  /** Il percorso dell'unico APK in `pm path`. */
  static String percorso(String pmPath) {
    Matcher m = Pattern.compile("\\s*package:(/[^\\s]+\\.apk)\\s*").matcher(pmPath);
    if (!m.matches()) throw new IllegalStateException("APK della debug non riconosciuto");
    return m.group(1);
  }

  /** Una riga con le stesse colonne del 17 e del 18/12. [ritardo] e' quanto e' arrivato tardi l'evento peggiore della serie. */
  static String riga(String blocco, String gesto, int giro, long ms, long ritardo, long minimo, String gfx, long memPrima, long memDopo, long temp, long termico, String vmPrima,
      String vmDopo) {
    long fotogrammi = numero(gfx, "Total frames rendered:");
    // Il primo M1 del 17/12: i tocchi non arrivavano all'app. Android scrive «0 (0.00%)», che sembra un giro perfetto.
    if (fotogrammi < Math.max(minimo, FOTOGRAMMI_MINIMI)) throw new IllegalStateException("solo " + fotogrammi + " fotogrammi: la griglia non si e' mossa");
    List<String> scarti = new ArrayList<>();
    if (memPrima < MEMORIA_MINIMA_KB || memDopo < MEMORIA_MINIMA_KB) scarti.add("ram");
    if (termico != 0) scarti.add("termico");
    if (ms < 2_000 || ms > 5_000) scarti.add("durata");
    if (ritardo > RITARDO_MASSIMO_MS) scarti.add("ritardo");
    return String.format(Locale.ROOT, "%s-%s-%d,%s,%s,%d,%d,%d,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s",
        blocco, gesto, giro, blocco, gesto, ms,
        fotogrammi, numero(gfx, "Janky frames:"), percentuale(gfx, "Janky frames:"), percentuale(gfx, "Janky frames (legacy):"),
        numero(gfx, "50th percentile:"), numero(gfx, "90th percentile:"), numero(gfx, "95th percentile:"), numero(gfx, "99th percentile:"),
        numero(gfx, "Number Slow UI thread:"), numero(gfx, "Number Missed Vsync:"),
        memPrima, memDopo, temp, termico,
        numero(vmPrima, "pswpin"), numero(vmDopo, "pswpin"), numero(vmPrima, "pgmajfault"), numero(vmDopo, "pgmajfault"),
        scarti.isEmpty() ? "ok" : "scartato:" + String.join("+", scarti));
  }
}
