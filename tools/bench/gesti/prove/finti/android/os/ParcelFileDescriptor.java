package android.os;
public class ParcelFileDescriptor {
  final byte[] testo;
  public ParcelFileDescriptor(String s) { testo = s.getBytes(java.nio.charset.StandardCharsets.UTF_8); }
  public static class AutoCloseInputStream extends java.io.ByteArrayInputStream {
    public AutoCloseInputStream(ParcelFileDescriptor p) { super(p.testo); }
  }
}
