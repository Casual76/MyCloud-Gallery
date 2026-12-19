package android.view;
public class MotionEvent {
  public static final int ACTION_DOWN = 0, ACTION_UP = 1, ACTION_MOVE = 2, ACTION_CANCEL = 3, TOOL_TYPE_FINGER = 1;
  public static class PointerProperties { public int id, toolType; }
  public static class PointerCoords { public float x, y, pressure, size; }
  public long giu, quando;
  public int azione, tipo, fonte;
  public float x, y, pressione;
  public static MotionEvent obtain(long giu, long quando, int azione, int quanti, PointerProperties[] p, PointerCoords[] c, int meta, int tasti, float px, float py, int dispositivo,
      int bordi, int fonte, int flags) {
    MotionEvent e = new MotionEvent();
    e.giu = giu; e.quando = quando; e.azione = azione; e.tipo = p[0].toolType; e.fonte = fonte; e.x = c[0].x; e.y = c[0].y; e.pressione = c[0].pressure;
    return e;
  }
  public void recycle() {}
}
