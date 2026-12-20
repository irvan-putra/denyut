package com.vanipy.denyut;

import android.content.Context;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

/**
 * The one place the app reaches into Chaquopy.
 *
 * <p>The real interpreter only exists on a device, so a JVM unit test can build the activity and
 * press the buttons but cannot start Python. A test installs a stand-in here; with none installed
 * every call goes straight through to Chaquopy exactly as before, which is the path the emulator
 * smoke test drives on a real build.
 */
final class PythonBridge {

  /** Stands in for the interpreter in a unit test: same module, attribute and arguments. */
  interface Stand {
    String call(String module, String attr, Object... args) throws Exception;

    /** Whether the interpreter the stand models is up. A stand is up unless it says otherwise. */
    default boolean started() {
      return true;
    }
  }

  private static Stand stand;

  private PythonBridge() {}

  static synchronized void useForTest(Stand replacement) {
    stand = replacement;
  }

  static synchronized boolean started() {
    return stand != null ? stand.started() : Python.isStarted();
  }

  static synchronized void start(Context context) {
    if (stand != null) return;
    if (!Python.isStarted()) {
      Python.start(new AndroidPlatform(context));
    }
  }

  static String call(String module, String attr, Object... args) throws Exception {
    Stand replacement;
    synchronized (PythonBridge.class) {
      replacement = stand;
    }
    if (replacement != null) return replacement.call(module, attr, args);
    return Python.getInstance().getModule(module).callAttr(attr, args).toString();
  }

  static boolean callBool(String module, String attr, Object... args) throws Exception {
    Stand replacement;
    synchronized (PythonBridge.class) {
      replacement = stand;
    }
    if (replacement != null) return Boolean.parseBoolean(replacement.call(module, attr, args));
    return Python.getInstance().getModule(module).callAttr(attr, args).toBoolean();
  }
}
