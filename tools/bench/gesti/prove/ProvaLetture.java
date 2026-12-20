package dev.pampa.mycloudgallery.gesti;

/** Prove di [Letture] su testi sintetici, nelle forme dei sorgenti pubblici di Android 16: `costruisci.sh` le esegue prima di fare l'APK. */
public final class ProvaLetture {
  private static int fatte = 0;

  private static void vero(String nome, boolean esito) {
    fatte++;
    if (!esito) throw new AssertionError(nome);
  }

  private static void ferma(String nome, Runnable r) {
    fatte++;
    try { r.run(); } catch (IllegalStateException atteso) { return; }
    throw new AssertionError(nome + ": doveva fermarsi");
  }

  private static final String APP = "dev.pampa.mycloudgallery.debug";
  private static final String DEBUG = "a1 dev.pampa.mycloudgallery.debug/dev.pampa.mycloudgallery.MainActivity";
  private static final String VERA = "a1 dev.pampa.mycloudgallery/dev.pampa.mycloudgallery.MainActivity";
  private static final int[][] PUNTI = {{720, 716}, {720, 1279}, {720, 1843}};
  private static final String TUTTO = "[0,0][1600,2560]";

  private static final String GFX = "Applications Graphics Acceleration Info:\nUptime: 1 Realtime: 1\n\n** Graphics info for pid 1 [dev.pampa.mycloudgallery.debug] **\n\n"
      + "Stats since: 5000ns\nTotal frames rendered: 512\nJanky frames: 133 (25.98%)\nJanky frames (legacy): 210 (41.02%)\n50th percentile: 12ms\n90th percentile: 24ms\n"
      + "95th percentile: 31ms\n99th percentile: 44ms\nNumber Missed Vsync: 9\nNumber High input latency: 300\nNumber Slow UI thread: 40\n";
  private static final String VM = "nr_free_pages 1\npgpgin 5\npswpin 1000\npswpout 7\npgfault 9\npgmajfault 2000\n";

  private static String schermo(int id, String misura, String... fuochi) {
    StringBuilder s = new StringBuilder("  Display: mDisplayId=" + id + (id == 0 ? " (organized)" : "") + "\n    init=" + misura + " 340dpi cur=" + misura + " app=" + misura + "\n");
    for (String f : fuochi) s.append("  mCurrentFocus=").append(f).append('\n');
    return s.toString();
  }

  private static String fuoco(String chi) {
    return schermo(0, "1600x2560", "Window{" + chi.replaceFirst(" ", " u0 ") + "}");
  }

  private static String finestra(String nome, String come, String cornice, String zona) {
    return "name=" + nome + ", id=41, displayId=0, inputConfig=" + come + ", alpha=1, frame=" + cornice + ", globalScale=1, applicationInfo.name=ActivityRecord{1 u0 x/.Y t9}"
        + ", applicationInfo.token=0xb4, touchableRegion=" + zona + ", ownerPid=1, ownerUid=10234, dispatchingTimeout=5000ms, token=0xb4, touchOcclusionMode=BLOCK_UNTRUSTED";
  }

  /** `dumpsys input`: le finestre dello schermo 0 da davanti a dietro, e uno schermo della trasmissione elencato prima. */
  private static String input(String... finestre) {
    StringBuilder s = new StringBuilder("INPUT MANAGER (dumpsys input)\n\nInput Dispatcher State:\n  FocusedDisplayId: 0\n  TouchStatesByDisplay: <no displays touched>\n"
        + "  Display: 12\n    logicalSize=1920x1080\n        transform (IDENTITY)\n    Windows: <none>\n  Display: 0\n    logicalSize=1600x2560\n        transform (IDENTITY)\n    Windows:\n");
    for (int i = 0; i < finestre.length; i++) s.append("      ").append(i).append(": ").append(finestre[i]).append("\n        transform (ROT_0) (TRANSLATE)\n");
    return s + CODA;
  }

  /** Dopo gli schermi: la fine della parte nativa, poi quella Java, che ristampa i sorveglianti dei gesti numerati da capo. */
  private static final String CODA = "  mMaximumObscuringOpacityForTouch: 0.800000\n  DisplayTopologyGraph:\n  RecentQueue: length=1\n    MotionEvent(x), age=1ms\n\n"
      + "Input Manager Service (Java) State:\n  Gesture Monitors (implemented as spy windows):\n    0: name='[Gesture Monitor] swipe-up', inputChannelToken=android.os.BinderProxy@1, displayId=0\n"
      + "    1: name='[Gesture Monitor] edge-swipe', inputChannelToken=android.os.BinderProxy@2, displayId=0\n  mAdditionalDisplayInputProperties:\n    displayId: 0\n";

  private static final String[] NORMALI = {
      finestra("[Gesture Monitor] swipe-up", "NOT_FOCUSABLE | TRUSTED_OVERLAY | SPY", TUTTO, TUTTO),
      finestra("b2 ScreenDecorOverlay", "NOT_FOCUSABLE | NOT_TOUCHABLE | TRUSTED_OVERLAY", "[0,0][1600,60]", TUTTO),
      finestra("b3 NotificationShade", "NOT_VISIBLE | WATCH_OUTSIDE_TOUCH", TUTTO, TUTTO),
      finestra("b4 StatusBar", "NOT_FOCUSABLE | TRUSTED_OVERLAY", "[0,0][1600,60]", "[0,0][1600,60]"),
      finestra("b5 NavigationBar0", "NOT_FOCUSABLE | SLIPPERY", "[0,2500][1600,2560]", "[0,2500][700,2560]|[900,2500][1600,2560]"),
  };

  /** Righe vere di `dumpsys input` del Galaxy Tab S9 (Android 17, 20/12/2026), coi nomi e gli indirizzi tolti: Samsung aggiunge tre campi. */
  private static final String TAB_SPIA = "name=x1 X, id=35, displayId=0, inputConfig=NOT_FOCUSABLE | TRUSTED_OVERLAY | SPY | DO_NOT_PILFER, samsungFlags=0x0, alpha=1, frame=[0,0][0,0], "
      + "globalScale=1, applicationInfo.token=<null>, touchableRegion=[-16000,-25600][16000,25600], pTouchableRegion=<empty>, 1HXY=[0, 0, 0], ownerPid=3330, ownerUid=1000, "
      + "dispatchingTimeout=10000ms, token=0x1, touchOcclusionMode=BLOCK_UNTRUSTED";
  private static final String TAB_INVISIBILE = "name=x2 X, id=147650, displayId=0, inputConfig=NO_INPUT_CHANNEL | NOT_VISIBLE, samsungFlags=0x0, alpha=1, frame=[0,0][153,153], "
      + "globalScale=1, applicationInfo.token=<null>, touchableRegion=<empty>, pTouchableRegion=<empty>, 1HXY=[0, -nan, -3.03826e-07], ownerPid=4439, ownerUid=1000";
  private static final String TAB_APP = "name=" + DEBUG + ", id=189936, displayId=0, inputConfig=DUPLICATE_TOUCH_TO_WALLPAPER, samsungFlags=0x0, alpha=1, frame=[0,0][1600,2560], "
      + "globalScale=1, applicationInfo.token=0x1, touchableRegion=[0,0][1600,2560], pTouchableRegion=<empty>, 1HXY=[0, 0, 0], ownerPid=4807, ownerUid=10234";

  private static boolean comincia(String atteso, String trovato) {
    return trovato != null && trovato.startsWith(atteso);
  }

  private static String perche(String displays, String input) {
    return Letture.impedimento(displays, input, APP, PUNTI);
  }

  /** Quello che c'e' di solito sopra, poi [altre]. */
  private static String sopra(String... altre) {
    String[] tutte = java.util.Arrays.copyOf(NORMALI, NORMALI.length + altre.length);
    System.arraycopy(altre, 0, tutte, NORMALI.length, altre.length);
    return input(tutte);
  }

  private static String riga(long ms, long ritardo, String gfx, long memDopo, long termico, String vm) {
    return Letture.riga("M1", "nascita", 1, ms, ritardo, 100, gfx, 1_200_000, memDopo, 257, termico, vm, vm);
  }

  public static void main(String[] args) {
    String testa = "WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)\n";
    String trasmissione = schermo(12, "1920x1080", "null");
    String app = finestra(DEBUG, "0x0", TUTTO, TUTTO);
    String dietro = finestra("c1 com.sec.android.app.launcher/.Home", "DUPLICATE_TOUCH_TO_WALLPAPER", TUTTO, TUTTO);

    vero("debug davanti", perche(testa + fuoco(DEBUG), sopra(app, dietro)) == null);
    vero("con la trasmissione dopo", perche(testa + fuoco(DEBUG) + trasmissione, sopra(app)) == null);
    vero("con la trasmissione prima", perche(testa + trasmissione + fuoco(DEBUG), sopra(app)) == null);
    vero("nomi fra virgolette", perche(testa + fuoco(DEBUG), sopra(app.replace("name=" + DEBUG, "name='" + DEBUG + "'"))) == null);

    // Il fuoco.
    vero("la MyCloud vera non e' la debug", "davanti non c'e' la debug".equals(perche(testa + fuoco(VERA), sopra(app))));
    vero("debug solo sull'altro schermo", perche(testa + fuoco(VERA) + schermo(12, "1920x1080", "Window{" + DEBUG + "}"), sopra(app)) != null);
    vero("tendina", perche(testa + schermo(0, "1600x2560", "Window{b2 u0 NotificationShade}"), sopra(app)) != null);
    vero("nessun fuoco", perche(testa + schermo(0, "1600x2560", "null"), sopra(app)) != null);
    vero("riga del fuoco assente", perche(testa + schermo(0, "1600x2560"), sopra(app)) != null);
    vero("due fuochi", perche(testa + schermo(0, "1600x2560", "Window{a u0 " + APP + "/x}", "Window{a u0 " + APP + "/x}"), sopra(app)) != null);
    vero("due sezioni dello schermo 0", perche(testa + fuoco(DEBUG) + fuoco(DEBUG), sopra(app)) != null);
    vero("pacchetto simile", perche(testa + fuoco("a1 dev.pampa.mycloudgallery.debug.test/x.Y"), sopra(app)) != null);
    vero("pacchetto che finisce uguale", perche(testa + fuoco("a1 esempio." + APP + "/x.Y"), sopra(app)) != null);
    vero("testi vuoti", perche("", "") != null && perche(testa + fuoco(DEBUG), "") != null && perche("", sopra(app)) != null);

    // Lo schermo.
    vero("tablet girato", "schermo 2560x1600".equals(perche(testa + schermo(0, "2560x1600", "Window{a u0 " + APP + "/x}"), sopra(app))));
    vero("la misura non viene dalla trasmissione",
        "schermo 1080x1920".equals(perche(testa + schermo(12, "1600x2560", "null") + schermo(0, "1080x1920", "Window{a u0 " + APP + "/x}"), sopra(app))));
    vero("misura assente", perche(testa + fuoco(DEBUG).replace("cur=", "corrente="), sopra(app)) != null);

    // Chi prende il dito.
    String altra = "sotto il dito c'e' un'altra finestra";
    String stretta = "la debug non e' a schermo intero";
    vero("schermo diviso, debug in alto", comincia(stretta, perche(testa + fuoco(DEBUG),
        sopra(finestra(DEBUG, "0x0", "[0,0][1600,1270]", "[0,0][1600,1270]"), finestra("d1 esempio/.Altra", "0x0", "[0,1290][1600,2560]", "[0,1290][1600,2560]")))));
    vero("schermo diviso, debug in basso", comincia(altra, perche(testa + fuoco(DEBUG),
        sopra(finestra(DEBUG, "0x0", "[0,1290][1600,2560]", "[0,1290][1600,2560]"), finestra("d1 esempio/.Altra", "0x0", "[0,0][1600,1270]", "[0,0][1600,1270]")))));
    vero("finestra ridotta che copre tutti i punti", comincia(stretta, perche(testa + fuoco(DEBUG), sopra(finestra(DEBUG, "0x0", "[0,0][1600,2000]", "[0,0][1600,2000]")))));
    vero("tastiera", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d2 InputMethod", "NOT_FOCUSABLE", "[0,60][1600,2560]", "[0,1700][1600,2560]"), app))));
    vero("finestra flottante solo a meta' corsa", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d3 pip", "NOT_FOCUSABLE", "[600,1100][900,1400]", "[600,1100][900,1400]"), app))));
    vero("finestra flottante di lato", perche(testa + fuoco(DEBUG), input(finestra("d3 pip", "NOT_FOCUSABLE", "[1000,1100][1300,1400]", "[1000,1100][1300,1400]"), app)) == null);
    vero("zona in due pezzi", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d4 x", "0x0", TUTTO, "[0,0][10,10]|[700,1800][800,1900]"), app))));
    vero("bordo destro e basso esclusi", perche(testa + fuoco(DEBUG), input(finestra("d5 x", "0x0", TUTTO, "[0,0][720,2560]"), app)) == null);
    vero("bordo basso escluso", perche(testa + fuoco(DEBUG), input(finestra("d5 x", "0x0", TUTTO, "[0,0][1600,716]"), app)) == null);
    vero("bordo alto compreso", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d5 x", "0x0", TUTTO, "[0,716][1600,717]"), app))));
    vero("finestra di un altro schermo nell'elenco dello 0", comincia("finestra 0 non riconosciuta", perche(testa + fuoco(DEBUG), input(app.replace("displayId=0", "displayId=12")))));
    vero("bordo sinistro compreso", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d5 x", "0x0", TUTTO, "[720,0][721,2560]"), app))));
    vero("la MyCloud vera sopra la debug", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra(VERA, "0x0", TUTTO, TUTTO), app))));
    vero("un pacchetto che comincia uguale sopra la debug", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("a2 " + APP + ".test/x.Y", "0x0", TUTTO, TUTTO), app))));
    vero("nessuna finestra", perche(testa + fuoco(DEBUG), input()) != null);
    vero("debug non toccabile", perche(testa + fuoco(DEBUG), sopra(finestra(DEBUG, "NOT_TOUCHABLE", TUTTO, TUTTO))) != null);
    vero("zona vuota", perche(testa + fuoco(DEBUG), sopra(finestra(DEBUG, "0x0", TUTTO, "<empty>"))) != null);
    // Una riga in una forma diversa, sopra la debug, non si salta.
    vero("forma sconosciuta", comincia("finestra 0 non riconosciuta", perche(testa + fuoco(DEBUG), input("name=d6 x, touchableRegion=" + TUTTO, app))));
    vero("titolo che va a capo", perche(testa + fuoco(DEBUG), sopra(finestra("d8 due\nrighe", "NOT_TOUCHABLE", TUTTO, TUTTO), app)) == null);
    vero("titolo che va a capo, sopra il dito", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d8 due\nrighe", "0x0", TUTTO, TUTTO), app))));
    vero("il nome della debug nel titolo di un'altra", comincia(altra, perche(testa + fuoco(DEBUG), input(finestra("d9 x " + DEBUG, "0x0", TUTTO, TUTTO), app))));
    vero("configurazione con bit sconosciuti", perche(testa + fuoco(DEBUG), sopra(finestra("e1 x", "NOT_TOUCHABLE | 0xc00000", TUTTO, TUTTO), app)) == null);
    vero("schermo con numero negativo", perche(testa + fuoco(DEBUG), input(app).replace(CODA, "  Display: -1\n    Windows:\n      0: name=x\n" + CODA)) == null);
    vero("trasmissione elencata dopo", perche(testa + fuoco(DEBUG), input(app).replace(CODA, "  Display: 12\n    logicalSize=1920x1080\n    Windows:\n      0: " + dietro.replace("displayId=0", "displayId=12") + "\n" + CODA)) == null);
    vero("il fermo dice forma e posizione", perche(testa + fuoco(DEBUG), input(finestra("d7 segreta.app/.X", "SLIPPERY", TUTTO, "[0,0][1600,900]|[0,950][9,960]"), app))
        .equals(altra + " (0, inputConfig=SLIPPERY, frame=" + TUTTO + ", touchableRegion=[0,0][1600,900]|[0,950][9,960], punto 720,716)"));
    String strana = perche(testa + fuoco(DEBUG), input(finestra("d7 segreta.app/.X", "Forma-nuova", TUTTO, TUTTO).replace("ActivityRecord{1", "ActivityRecord{segreta"), app));
    vero("anche per una forma sconosciuta: " + strana, strana.equals("finestra 0 non riconosciuta (0, inputConfig=Forma-nuova, alpha=1, frame=" + TUTTO + ", touchableRegion=" + TUTTO + ")"));
    vero("riga mancante", perche(testa + fuoco(DEBUG), input(app).replace("      0: name", "      1: name")) != null);
    vero("due elenchi", perche(testa + fuoco(DEBUG), input(app) + input(app)) != null);
    vero("il nome dell'altra app non esce", !perche(testa + fuoco(DEBUG), input(finestra("d7 segreta.app/.X", "0x0", TUTTO, TUTTO), app)).contains("segreta")
        && !perche(testa + fuoco("d7 segreta.app/.X"), input(app)).contains("segreta"));

    // Le righe vere del Tab S9: con i campi di Samsung la debug passa, e tutto cio' che doveva fermare ferma ancora.
    vero("Tab S9, debug davanti", perche(testa + fuoco(DEBUG), input(TAB_SPIA, TAB_INVISIBILE, TAB_APP)) == null);
    vero("Tab S9, altra app", comincia(altra, perche(testa + fuoco(DEBUG), input(TAB_SPIA, TAB_APP.replace(DEBUG, VERA), TAB_APP))));
    vero("Tab S9, finestra sul centro", comincia(altra, perche(testa + fuoco(DEBUG),
        input(TAB_APP.replace(DEBUG, "x3 X").replace("touchableRegion=" + TUTTO, "touchableRegion=[600,1100][900,1400]"), TAB_APP))));
    vero("Tab S9, debug non a schermo intero", comincia(stretta, perche(testa + fuoco(DEBUG), input(TAB_SPIA, TAB_APP.replace("frame=" + TUTTO, "frame=[0,0][1600,2000]")))));
    vero("Tab S9, riga saltata", comincia("finestra 0 non riconosciuta", perche(testa + fuoco(DEBUG), input(TAB_SPIA, TAB_APP).replace("      0: name", "      1: name"))));
    // Che cosa faccia una seconda zona piena non lo sappiamo: ci si ferma, e il fermo la dice.
    String seconda = perche(testa + fuoco(DEBUG), input(TAB_APP.replace("pTouchableRegion=<empty>", "pTouchableRegion=[0,0][10,20]|[30,40][50,60]")));
    vero("Tab S9, seconda zona piena: " + seconda, seconda.equals("finestra 0 non riconosciuta (0, inputConfig=DUPLICATE_TOUCH_TO_WALLPAPER, samsungFlags=0x0, alpha=1, frame="
        + TUTTO + ", touchableRegion=" + TUTTO + ", pTouchableRegion=[0,0][10,20]|[30,40][50,60])"));
    vero("Tab S9, campi in un altro punto", comincia("finestra 0 non riconosciuta", perche(testa + fuoco(DEBUG),
        input(TAB_APP.replace(", samsungFlags=0x0", "").replace("frame=", "samsungFlags=0x0, frame=")))));
    vero("Tab S9, campo sconosciuto dopo la zona", comincia("finestra 0 non riconosciuta", perche(testa + fuoco(DEBUG), input(TAB_APP.replace(", 1HXY", ", nuovo=1, 1HXY")))));

    // I numeri.
    String buona = Letture.riga("M1", "nascita", 3, 2340, 4, 512, GFX, 1_200_000, 1_100_000, 257, 0, VM, VM.replace("1000", "1180").replace("2000", "2190"));
    vero("riga: " + buona, buona.equals("M1-nascita-3,M1,nascita,2340,512,133,25.98,41.02,12,24,31,44,40,9,1200000,1100000,257,0,1000,1180,2000,2190,ok"));
    vero("tante colonne quante nell'intestazione", buona.split(",").length == Letture.INTESTAZIONE.split(",").length);
    vero("poca memoria dopo", riga(2340, 0, GFX, 900_000, 0, VM).endsWith(",scartato:ram"));
    vero("caldo", riga(2340, 0, GFX, 1_200_000, 1, VM).endsWith(",scartato:termico"));
    vero("troppo lungo", riga(5001, 0, GFX, 1_200_000, 0, VM).endsWith(",scartato:durata"));
    vero("troppo corto e caldo", riga(1999, 0, GFX, 1_200_000, 2, VM).endsWith(",scartato:termico+durata"));
    vero("ritardo al limite", riga(2340, 50, GFX, 1_200_000, 0, VM).endsWith(",ok"));
    vero("strisciata in ritardo", riga(2340, 51, GFX, 1_200_000, 0, VM).endsWith(",scartato:ritardo"));
    ferma("zero fotogrammi, come li scrive Android 16", () -> riga(2340, 0, GFX.replace("512", "0").replace("133 (25.98%)", "0 (0.00%)").replace("210 (41.02%)", "0 (0.00%)"), 1_200_000, 0, VM));
    vero("cento fotogrammi bastano, se il minimo e' cento", riga(2340, 0, GFX.replace("512", "100"), 1_200_000, 0, VM).endsWith(",ok"));
    ferma("pochi fotogrammi", () -> riga(2340, 0, GFX.replace("512", "99"), 1_200_000, 0, VM));
    ferma("meno fotogrammi del minimo scelto", () -> Letture.riga("M1", "nascita", 1, 2340, 0, 513, GFX, 1_200_000, 1_200_000, 257, 0, VM, VM));
    ferma("il minimo non scende sotto 100", () -> Letture.riga("M1", "nascita", 1, 2340, 0, 0, GFX.replace("512", "99"), 1_200_000, 1_200_000, 257, 0, VM, VM));
    vero("memoria al limite", riga(2340, 0, GFX, 1_048_576, 0, VM).endsWith(",ok") && riga(2340, 0, GFX, 1_048_575, 0, VM).endsWith(",scartato:ram"));
    vero("poca memoria prima", Letture.riga("M1", "nascita", 1, 2340, 0, 100, GFX, 1_048_575, 1_200_000, 257, 0, VM, VM).endsWith(",scartato:ram"));
    vero("durata ai limiti", riga(2000, 0, GFX, 1_200_000, 0, VM).endsWith(",ok") && riga(5000, 0, GFX, 1_200_000, 0, VM).endsWith(",ok"));
    ferma("gfxinfo vuoto", () -> riga(2340, 0, "", 1_200_000, 0, VM));
    ferma("contatore assente", () -> riga(2340, 0, GFX, 1_200_000, 0, ""));
    ferma("un numero vuoto non prende la riga dopo", () -> riga(2340, 0, GFX.replace("50th percentile: 12ms", "50th percentile:"), 1_200_000, 0, VM));
    Letture.azzerate(GFX, 5000, 5000);
    ferma("azzeramento di prima", () -> Letture.azzerate(GFX, 5001, 9000));
    ferma("azzeramento dopo il gesto", () -> Letture.azzerate(GFX, 1000, 4999));
    ferma("azzeramento non scritto", () -> Letture.azzerate(GFX.replace("Stats since", "Stats"), 0, 9000));
    vero("percorso", Letture.percorso("package:/data/app/~~aB==/dev.pampa-c==/base.apk\n").equals("/data/app/~~aB==/dev.pampa-c==/base.apk"));
    ferma("app assente", () -> Letture.percorso(""));
    ferma("app in piu' pezzi", () -> Letture.percorso("package:/data/app/a/base.apk\npackage:/data/app/a/split.apk\n"));
    vero("pswpin non e' pswpout", Letture.numero(VM, "pswpin") == 1000);
    vero("stato termico", Letture.numero("IsStatusOverride: false\nThermal Status: 0\n", "Thermal Status:") == 0);
    System.out.println(fatte + " prove su " + fatte);
  }
}
