package android.window;

import android.util.Pair;
import android.view.InputWindowHandle;

public abstract class WindowInfosListener {
    public abstract void onWindowInfosChanged(InputWindowHandle[] windows, DisplayInfo[] displays);
    public Pair<InputWindowHandle[], DisplayInfo[]> register() { throw new RuntimeException("stub"); }

    public static final class DisplayInfo {}
}
