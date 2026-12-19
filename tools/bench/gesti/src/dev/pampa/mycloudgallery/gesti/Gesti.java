package dev.pampa.mycloudgallery.gesti;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Le strisciate della misura di fluidita' della Libreria, fatte **dal tablet** a tempi fissi. Da fuori ogni strisciata costava 0,9-1,0 s in piu' e la griglia
 * si fermava in mezzo al gesto (19/12/2026). Il gesto e' quello del 17 e del 18/12: 4 strisciate da 450 ms in andata (il tasto nasce quando la griglia si
 * ferma), 5 in ritorno, e 3 s misurati dopo ognuna delle due serie.
 *
 *   am instrument -w -r --user 0 -e byte 342269718 -e modo prova dev.pampa.mycloudgallery.debug.test/dev.pampa.mycloudgallery.gesti.Gesti
 *   ... -e modo taratura        ... -e modo blocco -e nome P1 -e minimo 300
 *
 * `prova` fa tutti i controlli e nessun tocco. `byte` e' la dimensione dell'APK che deve essere installato: P e M sono diversi, e un'etichetta sbagliata si
 * vede subito. `minimo` sono i fotogrammi sotto i quali un giro non vale, scelti dopo la taratura e uguali per tutti i blocchi.
 *
 * Tocca lo schermo 0 solo se la finestra sotto il dito e' la debug a schermo intero, e lo ricontrolla prima e dopo ogni serie. Dal primo dito alla fine della
 * coda (5,3-6 s) non legge niente: un cambio di app si vede solo se il sistema trattiene un dito (vedi [strisciata]) o se dura fino alla guardia dopo. Non sa se
 * davanti c'e' la Libreria o un'altra schermata della debug, e non vede le dita di una persona. Quindi nessuno deve usare il tablet.
 *
 * Non apre app e non scrive file: tutto esce dalla riga di comando. Non accende l'accessibilita', che farebbe lavorare di piu' l'app misurata, e non ferma i
 * servizi di chi la usa. Alla chiusura e' Android che riscrive il blocco della rotazione com'era all'inizio: va riletto da fuori, prima e dopo.
 */
public final class Gesti extends Instrumentation {
  private static final String APP = "dev.pampa.mycloudgallery.debug";
  private static final int GIRI = 8;
  private static final int ANDATA = 4;
  private static final int RITORNO = 5;
  private static final long STRISCIATA_MS = 450;
  /** Fra una strisciata e l'altra: il 17 e il 18/12 erano 0,1 s piu' l'avvio di `input`, da 2,4 a 3,3 s per serie. */
  private static final long PAUSA_MS = 180;
  private static final long PASSO_MS = 8;
  private static final long CODA_MS = 3_000;
  /** Il sistema ferma un dito giu' finche' c'e' un'animazione fra finestre, e poi lo da' a chi e' arrivato davanti. Oltre, il dito si toglie subito. */
  private static final long ATTESA_MASSIMA_MS = 100;
  /** Puo' capitare anche senza finestre in movimento: se la guardia passa si va avanti, la serie e' scartata, ma non piu' di tante volte per corsa. */
  private static final int TRATTENUTI_MASSIMI = 3;
  private static final int X = Letture.LARGO * 45 / 100;
  private static final int SOPRA = Letture.ALTO * 28 / 100;
  private static final int SOTTO = Letture.ALTO * 72 / 100;
  private static final int[][] PUNTI = {{X, SOPRA}, {X, (SOPRA + SOTTO) / 2}, {X, SOTTO}};

  private Bundle argomenti;
  private UiAutomation ui;
  private String byteAttesi;
  private long minimo;
  private int trattenuti;
  private final List<Long> attese = new ArrayList<>();

  @Override
  public void onCreate(Bundle arguments) {
    super.onCreate(arguments);
    argomenti = arguments == null ? new Bundle() : arguments;
    start();
  }

  @Override
  public void onStart() {
    super.onStart();
    Bundle fine = new Bundle();
    int esito = Activity.RESULT_OK;
    try {
      String modo = argomenti.getString("modo", "");
      String nome = argomenti.getString("nome", "");
      if (!modo.matches("prova|taratura|blocco")) throw new IllegalArgumentException("modo: prova, taratura o blocco");
      if (modo.equals("blocco") && !nome.matches("[MP][1-3]")) throw new IllegalArgumentException("nome del blocco: M1, P1, P2, M2, M3 o P3");
      byteAttesi = argomenti.getString("byte", "");
      if (!byteAttesi.matches("\\d{6,12}")) throw new IllegalArgumentException("byte: la dimensione dell'APK che deve essere installato");
      String soglia = argomenti.getString("minimo", "");
      if (modo.equals("blocco") && !soglia.matches("[1-9]\\d{2,3}")) throw new IllegalArgumentException("minimo: i fotogrammi sotto i quali un giro non vale, da 100 in su");
      minimo = modo.equals("blocco") ? Long.parseLong(soglia) : 0;
      ui = getUiAutomation(UiAutomation.FLAG_DONT_USE_ACCESSIBILITY | UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
      build();
      guardia();
      scrivi("SCHERMO " + Letture.LARGO + "x" + Letture.ALTO + " x=" + X + " y=" + SOPRA + ".." + SOTTO);
      if (modo.equals("prova")) {
        prova();
      } else if (modo.equals("taratura")) {
        taratura();
      } else {
        blocco(nome);
      }
      fine.putString("esito", "FINITO");
    } catch (Throwable t) {
      esito = Activity.RESULT_CANCELED;
      fine.putString("esito", "FERMO " + t.getClass().getSimpleName() + ": " + t.getMessage());
    }
    if (!attese.isEmpty()) {
      Collections.sort(attese);
      scrivi("ATTESE dita=" + attese.size() + " mediana=" + attese.get(attese.size() / 2) + " p95=" + attese.get(attese.size() * 95 / 100) + " massimo="
          + attese.get(attese.size() - 1) + " trattenute=" + trattenuti);
    }
    finish(esito, fine);
  }

  /** La build installata e' quella attesa. */
  private void build() throws Exception {
    String trovati = shell("stat -c %s " + Letture.percorso(shell("pm path --user 0 " + APP))).trim();
    if (!trovati.equals(byteAttesi)) throw new IllegalStateException("la debug installata e' di " + trovati + " byte");
    scrivi("BUILD " + trovati + " byte");
  }

  /** Ogni lettura che servira' dopo, senza toccare lo schermo: se una forma non e' quella attesa si sa qui, e non a meta' di un blocco. */
  private void prova() throws Exception {
    long primaNs = SystemClock.uptimeNanos();
    shell("dumpsys gfxinfo " + APP + " reset");
    long dopoNs = SystemClock.uptimeNanos();
    String gfx = shell("dumpsys gfxinfo " + APP);
    Letture.azzerate(gfx, primaNs, dopoNs);
    String vm = shell("cat /proc/vmstat");
    scrivi("PROVA fotogrammi=" + Letture.numero(gfx, "Total frames rendered:") + " pct=" + Letture.percentuale(gfx, "Janky frames:") + " legacy="
        + Letture.percentuale(gfx, "Janky frames (legacy):") + " p50=" + Letture.numero(gfx, "50th percentile:") + " p90=" + Letture.numero(gfx, "90th percentile:")
        + " p95=" + Letture.numero(gfx, "95th percentile:") + " p99=" + Letture.numero(gfx, "99th percentile:") + " ui=" + Letture.numero(gfx, "Number Slow UI thread:")
        + " vsync=" + Letture.numero(gfx, "Number Missed Vsync:") + " memoria=" + memoria() + " temperatura=" + temperatura() + " termico=" + termico()
        + " pswpin=" + Letture.numero(vm, "pswpin") + " pgmajfault=" + Letture.numero(vm, "pgmajfault"));
    guardia();
  }

  /** Una serie di andata e una di ritorno, senza statistica: i tempi veri di ogni strisciata e quanti fotogrammi fa un giro buono. */
  private void taratura() throws Exception {
    inFondo();
    taraturaDi("andata", ANDATA, true);
    taraturaDi("ritorno", RITORNO, false);
  }

  private void taraturaDi(String nome, int quante, boolean versoIVecchi) throws Exception {
    guardia();
    long primaNs = SystemClock.uptimeNanos();
    shell("dumpsys gfxinfo " + APP + " reset");
    long dopoNs = SystemClock.uptimeNanos();
    Tempi tempi = serie(quante, versoIVecchi);
    SystemClock.sleep(CODA_MS);
    String gfx = shell("dumpsys gfxinfo " + APP);
    guardia();
    Letture.azzerate(gfx, primaNs, dopoNs);
    scrivi("TARATURA " + nome + " fotogrammi=" + Letture.numero(gfx, "Total frames rendered:") + " " + tempi);
  }

  private void blocco(String nome) throws Exception {
    long libera = memoria();
    if (libera < Letture.MEMORIA_MINIMA_KB) throw new IllegalStateException("memoria " + libera + " kB");
    scrivi("COLONNE " + Letture.INTESTAZIONE);
    inFondo();
    // Riscaldamento, scartato.
    if (provaSerie("riscaldamento", ANDATA, true) != null) {
      SystemClock.sleep(1_200);
      guardia();
      provaSerie("riscaldamento", RITORNO, false);
      SystemClock.sleep(1_200);
    }
    inFondo();
    for (int giro = 1; giro <= GIRI; giro++) {
      // Senza un'andata intera il ritorno non partirebbe da dove deve.
      if (misura(nome, "nascita", giro, ANDATA, true)) {
        misura(nome, "rientro", giro, RITORNO, false);
      } else {
        scrivi("SCARTATA " + nome + "-rientro-" + giro + " senza andata");
      }
      inFondo();
    }
  }

  private boolean misura(String nome, String gesto, int giro, int strisciate, boolean versoIVecchi) throws Exception {
    String quale = nome + "-" + gesto + "-" + giro;
    long memPrima = memoria();
    String vmPrima = shell("cat /proc/vmstat");
    guardia();
    long primaNs = SystemClock.uptimeNanos();
    shell("dumpsys gfxinfo " + APP + " reset");
    long dopoNs = SystemClock.uptimeNanos();
    Tempi tempi = provaSerie(quale, strisciate, versoIVecchi);
    if (tempi == null) {
      scrivi("SCARTATA " + quale + " dito trattenuto");
      return false;
    }
    SystemClock.sleep(CODA_MS);
    String vmDopo = shell("cat /proc/vmstat");
    String gfx = shell("dumpsys gfxinfo " + APP);
    long memDopo = memoria();
    long temperatura = temperatura();
    long termico = termico();
    guardia();
    Letture.azzerate(gfx, primaNs, dopoNs);
    scrivi("TEMPI " + quale + " byte=" + byteAttesi + " " + tempi);
    scrivi("RIGA " + Letture.riga(nome, gesto, giro, tempi.durata(), tempi.ritardoMassimo, minimo, gfx, memPrima, memDopo, temperatura, termico, vmPrima, vmDopo));
    return true;
  }

  /** Otto strisciate verso i piu' recenti, non misurate: ogni giro comincia dal fondo. Qui si puo' leggere, quindi la guardia c'e' prima di ogni dito. */
  private void inFondo() throws Exception {
    for (int fatte = 0; fatte < 8; ) {
      guardia();
      if (provaSerie("in fondo", 1, false) != null) fatte++;
      SystemClock.sleep(PAUSA_MS);
    }
    SystemClock.sleep(1_500);
    guardia();
  }

  /** Una serie, o null se il sistema ha trattenuto un dito. Se le finestre si sono mosse davvero, la guardia ferma tutto. */
  private Tempi provaSerie(String quale, int quante, boolean versoIVecchi) throws Exception {
    try {
      return serie(quante, versoIVecchi);
    } catch (DitoTrattenuto t) {
      trattenuti++;
      scrivi("TRATTENUTO " + quale + " " + t.getMessage());
      if (trattenuti > TRATTENUTI_MASSIMI) throw t;
      SystemClock.sleep(1_500);
      guardia();
      return null;
    }
  }

  private static final class DitoTrattenuto extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    DitoTrattenuto(long ms) {
      super("il dito ha aspettato " + ms + " ms");
    }
  }

  private void guardia() throws Exception {
    String perche = Letture.impedimento(shell("dumpsys window displays"), shell("dumpsys input"), APP, PUNTI);
    if (perche != null) throw new IllegalStateException(perche);
  }

  private static final class Tempi {
    long inizio;
    long fine;
    long ritardoMassimo;
    long attesaMassima;
    final StringBuilder singole = new StringBuilder();

    long durata() {
      return fine - inizio;
    }

    @Override
    public String toString() {
      return "durata_ms=" + durata() + " ritardo_evento_max_ms=" + ritardoMassimo + " attesa_dito_max_ms=" + attesaMassima + " strisciate=" + singole;
    }
  }

  private Tempi serie(int quante, boolean versoIVecchi) {
    Tempi tempi = new Tempi();
    tempi.inizio = SystemClock.uptimeMillis();
    for (int i = 0; i < quante; i++) {
      // Le partenze sono fisse dall'inizio della serie: una strisciata in ritardo non sposta le altre.
      long partenza = tempi.inizio + i * (STRISCIATA_MS + PAUSA_MS);
      aspetta(partenza);
      tempi.ritardoMassimo = Math.max(tempi.ritardoMassimo, SystemClock.uptimeMillis() - partenza);
      if (i > 0) tempi.singole.append(';');
      strisciata(tempi, versoIVecchi ? SOPRA : SOTTO, versoIVecchi ? SOTTO : SOPRA);
    }
    return tempi;
  }

  /** Un dito solo, sempre tolto: con UP se tutto va bene, con CANCEL (che l'app ignora) se qualcosa si ferma a meta'. */
  private void strisciata(Tempi tempi, float da, float a) {
    long giu = SystemClock.uptimeMillis();
    boolean su = false;
    try {
      evento(giu, giu, MotionEvent.ACTION_DOWN, da);
      // I 450 ms partono quando il sistema ha accettato il dito: un'attesa breve non accorcia la corsa.
      long via = SystemClock.uptimeMillis();
      tempi.attesaMassima = Math.max(tempi.attesaMassima, via - giu);
      attese.add(via - giu);
      if (via - giu > ATTESA_MASSIMA_MS) throw new DitoTrattenuto(via - giu);
      for (long passo = PASSO_MS; passo < STRISCIATA_MS; ) {
        aspetta(via + passo);
        long ora = SystemClock.uptimeMillis();
        tempi.ritardoMassimo = Math.max(tempi.ritardoMassimo, ora - via - passo);
        evento(giu, ora, MotionEvent.ACTION_MOVE, da + (a - da) * Math.min(1f, (ora - via) / (float) STRISCIATA_MS));
        passo = ((ora - via) / PASSO_MS + 1) * PASSO_MS;
      }
      aspetta(via + STRISCIATA_MS);
      long ora = SystemClock.uptimeMillis();
      tempi.ritardoMassimo = Math.max(tempi.ritardoMassimo, ora - via - STRISCIATA_MS);
      evento(giu, ora, MotionEvent.ACTION_MOVE, a);
      evento(giu, ora, MotionEvent.ACTION_UP, a);
      su = true;
    } finally {
      if (!su) evento(giu, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, a);
    }
    tempi.fine = SystemClock.uptimeMillis();
    tempi.singole.append(giu - tempi.inizio).append('-').append(tempi.fine - tempi.inizio);
  }

  private void evento(long giu, long quando, int azione, float y) {
    MotionEvent.PointerProperties dito = new MotionEvent.PointerProperties();
    dito.id = 0;
    dito.toolType = MotionEvent.TOOL_TYPE_FINGER;
    MotionEvent.PointerCoords dove = new MotionEvent.PointerCoords();
    dove.x = X;
    dove.y = y;
    dove.pressure = 1f;
    dove.size = 1f;
    MotionEvent e = MotionEvent.obtain(giu, quando, azione, 1, new MotionEvent.PointerProperties[] {dito}, new MotionEvent.PointerCoords[] {dove}, 0, 0, 1f, 1f, 0, 0,
        InputDevice.SOURCE_TOUCHSCREEN, 0);
    // Senza aspettare la risposta dell'app: i tempi del gesto non dipendono da quanto e' lenta la build misurata.
    boolean accettato = ui.injectInputEvent(e, false);
    e.recycle();
    if (!accettato && azione != MotionEvent.ACTION_CANCEL) throw new IllegalStateException("gesto rifiutato dal sistema");
  }

  private static void aspetta(long quando) {
    long manca = quando - SystemClock.uptimeMillis();
    if (manca > 0) SystemClock.sleep(manca);
  }

  private long memoria() throws Exception {
    return Letture.numero(shell("cat /proc/meminfo"), "MemAvailable:");
  }

  private long temperatura() throws Exception {
    return Letture.numero(shell("dumpsys battery"), "temperature:");
  }

  private long termico() throws Exception {
    return Letture.numero(shell("dumpsys thermalservice"), "Thermal Status:");
  }

  private String shell(String comando) throws Exception {
    ParcelFileDescriptor uscita = ui.executeShellCommand(comando);
    try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(uscita)) {
      ByteArrayOutputStream tutto = new ByteArrayOutputStream();
      byte[] pezzo = new byte[16_384];
      for (int n = in.read(pezzo); n >= 0; n = in.read(pezzo)) tutto.write(pezzo, 0, n);
      return new String(tutto.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private void scrivi(String riga) {
    Bundle stato = new Bundle();
    stato.putString("riga", riga);
    sendStatus(0, stato);
  }
}
