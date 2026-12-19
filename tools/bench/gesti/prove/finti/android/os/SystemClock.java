package android.os;
public class SystemClock {
  public static long ora = 10_000;
  /** Quanto in piu' dura una pausa di tot ms: un tablet che si sveglia tardi. */
  public static java.util.function.LongUnaryOperator inPiu = ms -> 0;
  public static long uptimeMillis() { return ora; }
  public static long uptimeNanos() { return ora * 1_000_000; }
  public static void sleep(long ms) { ora += ms + inPiu.applyAsLong(ms); }
}
