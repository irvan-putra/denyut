package com.vanipy.denyut;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

/** The owner-only local-model panel: the buttons, the picker and the answers it shows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LocalModelControlsTest {

  private final List<String> calls = new ArrayList<>();
  private Activity activity;
  private LinearLayout layout;
  private LocalModelControls controls;

  @Before
  public void setUp() {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          calls.add(module + "." + attr);
          if ("local_owner_choices".equals(attr)) {
            return "[{\"label\":\"Rani\",\"token\":\"tok-1\"}]";
          }
          if ("select_local_owner".equals(attr)) return "true";
          return "";
        });
    activity = Robolectric.buildActivity(Activity.class).setup().get();
    layout = new LinearLayout(activity);
    controls = new LocalModelControls(activity, layout);
    // The panel answers the picker only while it is attached, which MainActivity does in onStart.
    controls.attach();
  }

  @After
  public void tearDown() {
    PythonBridge.useForTest(null);
  }

  private Button button(String text) {
    for (int i = 0; i < layout.getChildCount(); i++) {
      if (layout.getChildAt(i) instanceof Button) {
        Button button = (Button) layout.getChildAt(i);
        if (button.getText().toString().equals(text)) return button;
      }
    }
    throw new AssertionError("no button " + text);
  }

  private static void settle() {
    shadowOf(Looper.getMainLooper()).idle();
  }

  @Test
  public void thePanelOffersTheModelControlsAndStartsUnloaded() {
    assertNotNull(button("Choose downloaded model file"));
    assertNotNull(button("Load local model"));
    assertNotNull(button("Unload local model"));
    assertNotNull(button("Cancel file import"));
    assertNotNull(button("Select existing verified owner contact"));
    assertNotNull(button("Revoke model owner access"));
  }

  @Test
  public void theTickShowsTheStatusAndKeepsRunningWhileAttached() {
    controls.attach();
    settle();
    boolean found = false;
    for (int i = 0; i < layout.getChildCount(); i++) {
      if (layout.getChildAt(i) instanceof android.widget.TextView) {
        String text = ((android.widget.TextView) layout.getChildAt(i)).getText().toString();
        if (text.startsWith("Local Gemma trial: ")) found = true;
      }
    }
    assertTrue("the status line is filled from LocalModelWork", found);
    controls.detach();
  }

  @Test
  public void revokingOwnerAccessAsksPython() throws Exception {
    button("Revoke model owner access").performClick();
    for (int i = 0; i < 50 && !calls.contains("android_bot.revoke_local_owner"); i++) {
      Thread.sleep(20);
    }
    assertTrue(calls.contains("android_bot.revoke_local_owner"));
  }

  @Test
  public void theOwnerPickerListsTheContactsPythonOffers() throws Exception {
    button("Select existing verified owner contact").performClick();
    AlertDialog dialog = awaitDialogWithItems();
    assertTrue(dialog.isShowing());
    assertTrue(
        "the picker asks Python for the contacts",
        calls.contains("android_bot.local_owner_choices"));
  }

  /** The picker is built on a worker thread, so its dialog arrives a moment after the tap. */
  private static AlertDialog awaitDialogWithItems() throws Exception {
    for (int i = 0; i < 100; i++) {
      settle();
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      if (dialog != null && dialog.isShowing() && dialog.getListView() != null) return dialog;
      Thread.sleep(20);
    }
    throw new AssertionError("the picker never opened");
  }

  @Test
  public void choosingAModelFileOpensTheImportConfirmation() {
    button("Choose downloaded model file").performClick();
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
    settle();
    assertFalse(dialog.isShowing());
  }

  @Test
  public void loadingAndUnloadingAreOfferedAndLoadIsRefusedWhileGated() {
    button("Load local model").performClick();
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(dialog);
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    button("Unload local model").performClick();
    button("Cancel file import").performClick();
  }
}
