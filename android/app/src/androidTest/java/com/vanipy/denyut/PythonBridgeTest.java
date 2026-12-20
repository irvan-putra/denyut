package com.vanipy.denyut;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The half of PythonBridge a JVM test cannot reach: the real interpreter. On a device Chaquopy
 * starts for real, so these are the calls the app makes when no test stand-in is installed.
 */
@RunWith(AndroidJUnit4.class)
public class PythonBridgeTest {

  private static Context context() {
    return InstrumentationRegistry.getInstrumentation().getTargetContext();
  }

  @Test
  public void theRealInterpreterStartsAndAnswers() throws Exception {
    PythonBridge.start(context());

    assertTrue("the interpreter is up", PythonBridge.started());
    assertNotNull(PythonBridge.call("android_bot", "status"));
  }

  @Test
  public void aBooleanAnswerComesBackAsABoolean() throws Exception {
    PythonBridge.start(context());

    assertFalse(
        "no bot is running, so no owner can be selected",
        PythonBridge.callBool("android_bot", "select_local_owner", "no-such-token"));
  }
}
