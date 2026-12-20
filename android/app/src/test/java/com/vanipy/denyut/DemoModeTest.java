package com.vanipy.denyut;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The opt-in switch the widget reads. Off unless someone turns it on. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DemoModeTest {

  private static Context context() {
    return RuntimeEnvironment.getApplication();
  }

  @Test
  public void demoModeIsOffUntilItIsTurnedOn() {
    assertFalse(DemoMode.isOn(context()));
    DemoMode.set(context(), true);
    assertTrue(DemoMode.isOn(context()));
  }

  @Test
  public void demoModeCanBeTurnedOffAgain() {
    DemoMode.set(context(), true);
    DemoMode.set(context(), false);
    assertFalse(DemoMode.isOn(context()));
  }
}
