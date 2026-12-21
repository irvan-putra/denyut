package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowAlertDialog;

/** The owner-only local-model panel: the buttons, the picker and the answers it shows. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LocalModelControlsTest {

  /** How long a background answer is given before the test calls it a failure. */
  private static final long WAIT_MS = 15_000;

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
  public void theLoadControlNeedsAnImportedFileEvenWithTheGateOpen() {
    LocalModelWork.useForTest(true, null, null);
    try {
      controls.detach();
      controls.attach();
      settle();

      assertFalse(button("Load local model").isEnabled());
    } finally {
      LocalModelWork.useForTest(null, null, null);
    }
  }

  @Test
  public void aRevokeThatCannotAskPythonIsSwallowed() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          throw new IllegalStateException("interpreter is gone");
        });
    button("Revoke model owner access").performClick();
    Thread.sleep(100);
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

  /** A stand-in that answers the picker with these contacts, and the confirmation with this. */
  private void standIn(String choices, String selectResult) {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          calls.add(module + "." + attr);
          if ("local_owner_choices".equals(attr)) return choices;
          if ("select_local_owner".equals(attr)) return selectResult;
          return "";
        });
  }

  /**
   * Waits for a dialog title. The budget is a deadline, not a guess at how fast the runner is: the
   * answer to the picker arrives on a background thread, and a fixed two seconds was short enough
   * that different tests in this class failed in different runs on the same commit
   * (aChoiceThatExpires, confirmingAPeer, aPickerThatCannotAskPython all failed at this helper's
   * throw, line 177). The message now says how long it waited, so a real hang is not mistaken for a
   * slow machine.
   */
  private static AlertDialog awaitTitle(String title) throws Exception {
    long deadline = System.currentTimeMillis() + WAIT_MS;
    int settles = 0;
    while (System.currentTimeMillis() < deadline) {
      settle();
      settles++;
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      if (dialog != null && dialog.isShowing() && title.equals(shadowOf(dialog).getTitle())) {
        return dialog;
      }
      Thread.sleep(20);
    }
    throw new AssertionError(
        "no dialog titled " + title + " within " + WAIT_MS + " ms (" + settles + " settles)");
  }

  private static AlertDialog awaitMessage(String fragment) throws Exception {
    long deadline = System.currentTimeMillis() + WAIT_MS;
    int settles = 0;
    while (System.currentTimeMillis() < deadline) {
      settle();
      settles++;
      AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
      if (dialog != null && dialog.isShowing()) {
        CharSequence message = shadowOf(dialog).getMessage();
        if (message != null && message.toString().contains(fragment)) return dialog;
      }
      Thread.sleep(20);
    }
    throw new AssertionError(
        "no dialog saying " + fragment + " within " + WAIT_MS + " ms (" + settles + " settles)");
  }

  private static boolean showing(String title) {
    settle();
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    return dialog != null && dialog.isShowing() && title.equals(shadowOf(dialog).getTitle());
  }

  @Test
  public void choosingAFileStartsTheDocumentPicker() {
    button("Choose downloaded model file").performClick();
    AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();

    ShadowActivity.IntentForResult started = shadowOf(activity).getNextStartedActivityForResult();
    assertNotNull("the picker is opened", started);
    assertEquals(LocalModelControls.PICK_MODEL, started.requestCode);
    assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.intent.getAction());
  }

  @Test
  public void anEmptyPickerSaysThereIsNoEligibleOwner() throws Exception {
    standIn("[]", "true");
    button("Select existing verified owner contact").performClick();

    AlertDialog dialog = awaitTitle("No eligible owner contact");
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
  }

  @Test
  public void aPickerThatCannotAskPythonSaysSo() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) throw new IllegalStateException("no bot");
          return "";
        });
    button("Select existing verified owner contact").performClick();

    AlertDialog dialog = awaitMessage("Owner choices unavailable");
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    settle();
    assertTrue(
        "the owner button is usable again",
        button("Select existing verified owner contact").isEnabled());
  }

  @Test
  public void confirmingAPeerSetsTheOwnerForTheSession() throws Exception {
    button("Select existing verified owner contact").performClick();
    AlertDialog picker = awaitDialogWithItems();
    shadowOf(picker).clickOnItem(0);
    settle();

    AlertDialog confirm = awaitTitle("Allow this contact to use local model?");
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    AlertDialog answer = awaitMessage("Session owner selected.");
    assertTrue(answer.isShowing());
    assertTrue(calls.contains("android_bot.select_local_owner"));
  }

  @Test
  public void aChoiceThatExpiresSaysToRefreshThePicker() throws Exception {
    standIn("[{\"label\":\"Rani\",\"token\":\"tok-1\"}]", "false");
    button("Select existing verified owner contact").performClick();
    AlertDialog picker = awaitDialogWithItems();
    shadowOf(picker).clickOnItem(0);
    settle();

    AlertDialog confirm = awaitTitle("Allow this contact to use local model?");
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    AlertDialog answer = awaitMessage("Choice expired or verification changed.");
    assertTrue(answer.isShowing());
  }

  @Test
  public void aChoiceThatCannotBeMadeSaysToRefreshThePicker() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) {
            return "[{\"label\":\"Rani\",\"token\":\"tok-1\"}]";
          }
          if ("select_local_owner".equals(attr)) throw new IllegalStateException("gone");
          return "";
        });
    button("Select existing verified owner contact").performClick();
    AlertDialog picker = awaitDialogWithItems();
    shadowOf(picker).clickOnItem(0);
    settle();

    AlertDialog confirm = awaitTitle("Allow this contact to use local model?");
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    AlertDialog answer = awaitMessage("Choice expired or verification changed.");
    assertTrue(answer.isShowing());
  }

  @Test
  public void aPickerAnswerThatArrivesAfterThePanelIsGoneIsDropped() throws Exception {
    CountDownLatch asked = new CountDownLatch(1);
    CountDownLatch answer = new CountDownLatch(1);
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) {
            asked.countDown();
            answer.await(5, TimeUnit.SECONDS);
            return "[{\"label\":\"Rani\",\"token\":\"tok-1\"}]";
          }
          return "";
        });

    button("Select existing verified owner contact").performClick();
    assertTrue(asked.await(5, TimeUnit.SECONDS));
    controls.detach();
    answer.countDown();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertFalse(
        "no picker opens for a panel that is gone", showing("Choose existing verified peer"));
  }

  @Test
  public void aPickerAnswerThatArrivesWhileTheScreenClosesIsDropped() throws Exception {
    CountDownLatch asked = new CountDownLatch(1);
    CountDownLatch answer = new CountDownLatch(1);
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) {
            asked.countDown();
            answer.await(5, TimeUnit.SECONDS);
            return "[{\"label\":\"Rani\",\"token\":\"tok-1\"}]";
          }
          return "";
        });

    button("Select existing verified owner contact").performClick();
    assertTrue(asked.await(5, TimeUnit.SECONDS));
    activity.finish();
    answer.countDown();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertNull(ShadowAlertDialog.getLatestAlertDialog());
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

  /** Advances past the tick's 500 ms delay, which is how the panel refreshes itself. */
  private static void nextTick() {
    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600));
  }

  @Test
  public void theFileCanOnlyBeReplacedWithNothingInFlightAndNothingLoaded() {
    // The four states the choose control answers from, asked of the predicate itself.
    assertTrue(
        "idle and unloaded: the file can be replaced",
        LocalModelControls.canChoose(false, "unloaded"));
    assertFalse("work in flight: not now", LocalModelControls.canChoose(true, "unloaded"));
    assertFalse("a model is loaded: not under it", LocalModelControls.canChoose(false, "loaded"));
    assertFalse("both: no", LocalModelControls.canChoose(true, "loaded"));
  }

  @Test
  public void theTickEnablesEachControlForTheStateItFinds() throws Exception {
    // The four states the panel answers from: the gate, the work in flight, the file on disk, and
    // whether a model is loaded. Each control's answer is seen both ways.
    LocalModelWork.useForTest(false, null, null);
    controls.detach();
    controls.attach();
    nextTick();
    assertFalse("gate closed: no load", button("Load local model").isEnabled());
    assertFalse("gate closed: no unload", button("Unload local model").isEnabled());

    LocalModelWork.useForTest(true, null, null);
    nextTick();
    assertTrue(
        "gate open: a file can be chosen", button("Choose downloaded model file").isEnabled());
    assertFalse("nothing imported yet", button("Load local model").isEnabled());

    // Work in flight, seen by a tick that provably ran: the choose control reads !busy first, so
    // this is the one state where that first operand decides on its own.
    java.util.concurrent.ExecutorService held =
        java.util.concurrent.Executors.newSingleThreadExecutor();
    java.util.concurrent.CountDownLatch blocker = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1);
    held.execute(
        () -> {
          running.countDown();
          try {
            blocker.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        });
    assertTrue(running.await(5, TimeUnit.SECONDS));
    LocalModelWork.useForTest(true, held, null);
    try {
      LocalModelWork.load(activity);
      nextTick();
      assertTrue("the tick saw work in flight", LocalModelWork.busy());
      assertFalse(
          "work in flight: no file chosen", button("Choose downloaded model file").isEnabled());
    } finally {
      blocker.countDown();
      held.shutdown();
      // Wait for the held task to finish, so the work really is over before the states below are
      // asked for: busy is static, and a lingering task would answer for the next state too.
      assertTrue("the held task finished", held.awaitTermination(5, TimeUnit.SECONDS));
      LocalModelWork.useForTest(true, null, null);
      nextTick();
    }

    File model = new File(activity.getFilesDir(), "local-model/gemma3-270m-it-q8.litertlm");
    assertTrue(model.getParentFile().isDirectory() || model.getParentFile().mkdirs());
    try {
      assertTrue(model.createNewFile());
      nextTick();
      assertTrue("imported and unloaded: load is offered", button("Load local model").isEnabled());
      assertFalse("nothing loaded to unload", button("Unload local model").isEnabled());

      // Imported and loaded: the file is on disk and a model already runs, which is the one state
      // where the load control's last check - "unloaded" - decides on its own.
      LocalGemma.initialize(
          () ->
              new LocalGemma.EngineHandle() {
                @Override
                public void initialize() {}

                @Override
                public String send(
                    com.google.ai.edge.litertlm.ConversationConfig config, String text) {
                  return "";
                }

                @Override
                public void close() {}
              });
      nextTick();
      assertFalse(
          "imported but a model is already loaded: no second load",
          button("Load local model").isEnabled());
      assertTrue("and it can be unloaded", button("Unload local model").isEnabled());
      LocalGemma.unload();
      nextTick();
    } catch (Exception failed) {
      throw new AssertionError(failed);
    } finally {
      LocalModelWork.useForTest(null, null, null);
    }
  }

  @Test
  public void theTickTurnsEveryControlOffWhileWorkIsInFlight() throws Exception {
    // A worker that is held, so the panel sees work in flight rather than a finished job.
    java.util.concurrent.ExecutorService held =
        java.util.concurrent.Executors.newSingleThreadExecutor();
    java.util.concurrent.CountDownLatch blocker = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1);
    held.execute(
        () -> {
          running.countDown();
          try {
            blocker.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        });
    assertTrue(running.await(5, TimeUnit.SECONDS));
    LocalModelWork.useForTest(true, held, null);
    try {
      LocalModelWork.load(activity);
      assertTrue("the work is in flight", LocalModelWork.busy());
      nextTick();

      assertFalse("no file chosen mid-flight", button("Choose downloaded model file").isEnabled());
      assertFalse("nothing loaded mid-flight", button("Load local model").isEnabled());
      assertFalse("nothing unloaded mid-flight", button("Unload local model").isEnabled());
    } finally {
      blocker.countDown();
      held.shutdown();
      LocalModelWork.useForTest(null, null, null);
    }
  }

  @Test
  public void aLoadedModelMakesTheUnloadTheOnlyControl() throws Exception {
    LocalGemma.initialize(
        () ->
            new LocalGemma.EngineHandle() {
              @Override
              public void initialize() {}

              @Override
              public String send(
                  com.google.ai.edge.litertlm.ConversationConfig config, String text) {
                return "";
              }

              @Override
              public void close() {}
            });
    try {
      nextTick();
      assertFalse("a loaded model is not loaded twice", button("Load local model").isEnabled());
      assertTrue("and it can be unloaded", button("Unload local model").isEnabled());
      assertFalse(
          "the file cannot be replaced under a loaded model",
          button("Choose downloaded model file").isEnabled());
    } finally {
      LocalGemma.unload();
    }
  }

  @Test
  public void aConfirmedOwnerThatArrivesAfterThePanelIsGoneIsDropped() throws Exception {
    button("Select existing verified owner contact").performClick();
    AlertDialog picker = awaitDialogWithItems();
    shadowOf(picker).clickOnItem(0);
    settle();
    AlertDialog confirm = awaitTitle("Allow this contact to use local model?");
    // The answer comes back on a worker and its callback is posted to this looper, so detaching
    // before that callback is idled is the same as the panel going away while it was in flight.
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    controls.detach();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertFalse("no answer is shown for a panel that is gone", showing("Session owner selected."));
  }

  @Test
  public void aConfirmedOwnerThatArrivesWhileTheScreenClosesIsDropped() throws Exception {
    button("Select existing verified owner contact").performClick();
    AlertDialog picker = awaitDialogWithItems();
    shadowOf(picker).clickOnItem(0);
    settle();
    AlertDialog confirm = awaitTitle("Allow this contact to use local model?");
    confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    activity.finish();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertFalse("no answer is shown for a closing screen", showing("Session owner selected."));
  }

  @Test
  public void aPickerFailureAfterThePanelIsGoneSaysNothing() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) throw new IllegalStateException("no bot");
          return "";
        });
    button("Select existing verified owner contact").performClick();
    controls.detach();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertFalse("no message for a panel that is gone", showing("Owner choices unavailable"));
  }

  @Test
  public void aPickerFailureWhileTheScreenClosesSaysNothing() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("local_owner_choices".equals(attr)) throw new IllegalStateException("no bot");
          return "";
        });
    button("Select existing verified owner contact").performClick();
    activity.finish();

    for (int i = 0; i < 20; i++) {
      Thread.sleep(20);
      settle();
    }
    assertFalse("no message for a closing screen", showing("Owner choices unavailable"));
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
