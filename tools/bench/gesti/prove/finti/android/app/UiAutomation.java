package android.app;
import android.os.ParcelFileDescriptor;
import android.view.MotionEvent;
public abstract class UiAutomation {
  public static final int FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1, FLAG_DONT_USE_ACCESSIBILITY = 2;
  public int flags;
  public abstract boolean injectInputEvent(MotionEvent e, boolean sync);
  public abstract ParcelFileDescriptor executeShellCommand(String comando);
}
