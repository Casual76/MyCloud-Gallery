package android.os;
public class Bundle {
  private final java.util.Map<String, String> m = new java.util.HashMap<>();
  public String getString(String k, String d) { return m.getOrDefault(k, d); }
  public void putString(String k, String v) { m.put(k, v); }
}
