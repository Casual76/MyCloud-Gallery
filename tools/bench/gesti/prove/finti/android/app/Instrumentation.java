package android.app;
import android.os.Bundle;
public class Instrumentation {
  public static UiAutomation ui;
  public static Bundle uscita;
  public static final java.util.List<String> righe = new java.util.ArrayList<>();
  public void onCreate(Bundle b) {}
  public void onStart() {}
  public void start() { onStart(); }
  public UiAutomation getUiAutomation(int flags) { ui.flags = flags; return ui; }
  public static int codice;
  public void finish(int esito, Bundle b) { uscita = b; codice = esito; }
  public void sendStatus(int n, Bundle b) { righe.add(b.getString("riga", "")); }
}
