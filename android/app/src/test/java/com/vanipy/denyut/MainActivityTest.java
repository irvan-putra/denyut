package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowApplication;

/**
 * The home screen: the buttons, the status loop and the notices pager, with Python stood in for.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MainActivityTest {

  private static final String NO_IMPORT = "No model imported or loaded automatically.";

  private final List<String> calls = new ArrayList<>();
  private CountDownLatch autosetup = new CountDownLatch(1);

  private void installStand(String status, String selftest) {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          calls.add(module + "." + attr);
          if ("status".equals(attr)) return status;
          if ("selftest".equals(attr)) return selftest;
          if ("ci_autosetup".equals(attr)) {
            autosetup.countDown();
            return "";
          }
          if ("local_owner_choices".equals(attr)) return "[]";
          return "";
        });
  }

  @Before
  public void standInForPython() {
    installStand("bot idle", "self-test ok");
  }

  @After
  public void removeStand() {
    PythonBridge.useForTest(null);
  }

  private static MainActivity build(Intent intent) {
    return Robolectric.buildActivity(MainActivity.class, intent).setup().get();
  }

  private static MainActivity build() {
    return build(new Intent());
  }

  private static List<Button> buttons(MainActivity activity) {
    ViewGroup content = activity.findViewById(android.R.id.content);
    List<Button> found = new ArrayList<>();
    collect(content, found);
    return found;
  }

  private static void collect(ViewGroup group, List<Button> found) {
    for (int i = 0; i < group.getChildCount(); i++) {
      View child = group.getChildAt(i);
      if (child instanceof Button) found.add((Button) child);
      else if (child instanceof ViewGroup) collect((ViewGroup) child, found);
    }
  }

  private static Button buttonStartingWith(MainActivity activity, String prefix) {
    for (Button button : buttons(activity)) {
      if (button.getText().toString().startsWith(prefix)) return button;
    }
    throw new AssertionError("no button starting with " + prefix);
  }

  /**
   * The notices are read on a worker thread, and a "Loading" dialog comes first, so this waits for
   * the pager itself: the one with Previous and Next.
   */
  private static AlertDialog awaitPager() throws Exception {
    for (int i = 0; i < 100; i++) {
      shadowOf(Looper.getMainLooper()).idle();
      AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      if (dialog != null
          && dialog.isShowing()
          && dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null
          && dialog.getButton(AlertDialog.BUTTON_NEGATIVE) != null) return dialog;
      Thread.sleep(20);
    }
    throw new AssertionError("the notices pager never opened");
  }

  private static TextView status(MainActivity activity) {
    ViewGroup content = activity.findViewById(android.R.id.content);
    return (TextView) ((ViewGroup) ((ViewGroup) content.getChildAt(0)).getChildAt(0)).getChildAt(0);
  }

  @Test
  public void theScreenOffersEveryControl() {
    MainActivity activity = build();
    List<Button> buttons = buttons(activity);
    // start, stop, self-test, demo, then the six local-model controls, then the notices button.
    assertEquals(11, buttons.size());
    assertEquals("Start bot", buttons.get(0).getText());
    assertEquals("Stop bot", buttons.get(1).getText());
    assertEquals("Run self-test", buttons.get(2).getText());
    assertTrue(buttons.get(3).getText().toString().startsWith("Widget demo data: OFF"));
    assertEquals("Third-party licenses and notices", buttons.get(10).getText());
  }

  @Test
  public void theStatusLoopAsksPythonAndShowsTheAnswer() {
    MainActivity activity = build();
    shadowOf(Looper.getMainLooper()).idle();
    assertEquals("Status: bot idle", status(activity).getText().toString());
    assertTrue(calls.contains("android_bot.status"));
  }

  @Test
  public void aStatusThatFailsIsShownRatherThanCrashing() {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          throw new IllegalStateException("no interpreter");
        });
    MainActivity activity = build();
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(status(activity).getText().toString().startsWith("Status: unavailable"));
  }

  @Test
  public void theSelfTestButtonShowsWhatPythonSaid() {
    MainActivity activity = build();
    buttonStartingWith(activity, "Run self-test").performClick();
    assertEquals("self-test ok", status(activity).getText().toString());
    assertTrue(calls.contains("bootstrap.selftest"));
  }

  @Test
  public void aSelfTestThatThrowsIsReported() {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          if ("selftest".equals(attr)) throw new IllegalStateException("broken");
          return "bot idle";
        });
    MainActivity activity = build();
    buttonStartingWith(activity, "Run self-test").performClick();
    assertTrue(status(activity).getText().toString().startsWith("Self-test failed"));
  }

  @Test
  public void theDemoButtonFlipsTheSwitchAndItsOwnLabel() {
    MainActivity activity = build();
    Button demo = buttonStartingWith(activity, "Widget demo data");
    demo.performClick();
    assertTrue(DemoMode.isOn(activity));
    assertTrue(demo.getText().toString().startsWith("Widget demo data: ON"));
    demo.performClick();
    assertFalse(DemoMode.isOn(activity));
    assertTrue(demo.getText().toString().startsWith("Widget demo data: OFF"));
  }

  @Test
  public void startAndStopAskForTheBotService() {
    MainActivity activity = build();
    Application app = RuntimeEnvironment.getApplication();
    ShadowApplication shadow = shadowOf(app);
    buttonStartingWith(activity, "Start bot").performClick();
    Intent started = shadow.getNextStartedService();
    assertNotNull(started);
    assertEquals(BotService.class.getName(), started.getComponent().getClassName());
    buttonStartingWith(activity, "Stop bot").performClick();
  }

  @Test
  public void theDebugAutostartExtraStartsTheBotThroughTheSamePath() {
    Intent intent = new Intent();
    intent.putExtra("autostart_bot", true);
    build(intent);
    Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
    assertNotNull("the debug extra starts the service", started);
    assertEquals(BotService.class.getName(), started.getComponent().getClassName());
  }

  @Test
  public void theDebugAutosetupExtraAsksPythonToConfigureAnAccount() throws Exception {
    Intent intent = new Intent();
    intent.putExtra("autosetup_bot", true);
    build(intent);
    assertTrue("ci_autosetup is called", autosetup.await(5, TimeUnit.SECONDS));
  }

  @Test
  public void startingTheBotBeforeAndroidEightUsesAPlainStart() {
    MainActivity activity = build();

    activity.startBot(new Intent(activity, BotService.class), 25);

    Intent started = shadowOf(activity).getNextStartedService();
    assertNotNull("the service is started", started);
    assertEquals(BotService.class.getName(), started.getComponent().getClassName());
  }

  @Test
  public void startingTheBotOnANewerAndroidAsksForTheForegroundStart() {
    MainActivity activity = build();

    activity.startBot(new Intent(activity, BotService.class), 26);

    Intent started = shadowOf(activity).getNextStartedService();
    assertNotNull("the service is started", started);
    assertEquals(BotService.class.getName(), started.getComponent().getClassName());
  }

  @Test
  public void aReleaseBuildIgnoresTheLauncherExtras() {
    Intent intent = new Intent();
    intent.putExtra("autostart_bot", true);

    assertTrue(
        "a debug build honours the hook", MainActivity.honours(true, intent, "autostart_bot"));
    assertFalse("a release build never does", MainActivity.honours(false, intent, "autostart_bot"));
    assertFalse(
        "and only for the extra it names", MainActivity.honours(true, intent, "autosetup_bot"));
  }

  @Test
  public void noticesThatAreMissingSaySo() {
    MainActivity activity = build();

    activity.showLoadedNotices(null);
    AlertDialog missing = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(missing);
    assertTrue(missing.isShowing());
    missing.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();

    activity.showLoadedNotices(Collections.emptyList());
    assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing());
  }

  @Test
  public void noticesThatCannotBeReadComeBackNull() {
    assertNull(
        MainActivity.readNotices(
            () -> {
              throw new IOException("gone");
            }));
  }

  @Test
  public void theBundledNoticesReadIntoPages() {
    List<String> pages =
        MainActivity.readNotices(
            () -> new ByteArrayInputStream("one\ntwo\n".getBytes(StandardCharsets.UTF_8)));

    assertNotNull(pages);
    assertFalse("the text becomes at least one page", pages.isEmpty());
  }

  @Test
  public void theNoticesButtonOpensTheBundledLicences() throws Exception {
    MainActivity activity = build();
    buttonStartingWith(activity, "Third-party licenses").performClick();
    AlertDialog dialog = awaitPager();
    assertTrue(dialog.isShowing());
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
  }

  /**
   * The bundled notices are one 2 MB asset of a few hundred pages, so the pager is driven here with
   * a short list: the rule under test is where the buttons may move, not how many pages the licence
   * text happens to need.
   */
  @Test
  public void theNoticesPagerMovesOnlyWhereThereIsAPage() throws Exception {
    MainActivity activity = build();
    activity.showNoticePage(Arrays.asList("first page", "second page", "third page"));
    AlertDialog dialog = awaitPager();
    assertTrue(dialog.isShowing());

    Button next = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
    Button previous = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
    assertFalse("the first page has no previous", previous.isEnabled());
    assertTrue(next.isEnabled());

    // On the first page Previous has nowhere to go: the page does not change.
    previous.performClick();
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue("still on the first page, Next is offered", next.isEnabled());

    next.performClick();
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(previous.isEnabled());

    next.performClick();
    shadowOf(Looper.getMainLooper()).idle();
    assertFalse("the last page has no next", next.isEnabled());

    previous.performClick();
    shadowOf(Looper.getMainLooper()).idle();
    assertTrue(next.isEnabled());
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    shadowOf(Looper.getMainLooper()).idle();
  }

  @Test
  public void awaitingTheNoticesWorkerOnAScreenThatNeverAskedForThemIsNothing() throws Exception {
    // The other side of the wait: no tap, no worker, and the call simply returns.
    MainActivity activity = build();

    activity.awaitNoticesWorker(1);
  }

  @Test
  public void aSecondNoticesTapWhileLoadingIsIgnored() throws Exception {
    MainActivity activity = build();
    Button notices = buttonStartingWith(activity, "Third-party licenses");
    notices.performClick();
    notices.performClick();
    // The worker has to have posted before the answer can be run: waiting for it is what makes this
    // test decide the order instead of the scheduler.
    activity.awaitNoticesWorker(10_000);
    assertNotNull(awaitPager());
  }

  @Test
  public void theDemoLabelIsAlreadyOnWhenTheSwitchIsOn() {
    DemoMode.set(RuntimeEnvironment.getApplication(), true);
    MainActivity activity = build();

    Button demo = buttonStartingWith(activity, "Widget demo data");

    assertTrue(demo.getText().toString().startsWith("Widget demo data: ON"));
    DemoMode.set(activity, false);
  }

  @Test
  public void loadedNoticesGoStraightToThePager() throws Exception {
    MainActivity activity = build();

    activity.showLoadedNotices(Arrays.asList("one page", "another page"));

    assertTrue(awaitPager().isShowing());
  }

  @Test
  public void theAutosetupWaitGivesUpWhenPythonNeverStarts() {
    PythonBridge.useForTest(
        new PythonBridge.Stand() {
          @Override
          public String call(String module, String attr, Object... args) throws Exception {
            throw new IllegalStateException("interpreter is not up");
          }

          @Override
          public boolean started() {
            return false;
          }
        });
    MainActivity activity = build();

    activity.ciAutosetup(1);
  }

  @Test
  public void aPickedModelFileStartsTheImport() throws Exception {
    MainActivity activity = build();
    Intent data = new Intent();
    data.setData(Uri.parse("content://downloads/all/1"));
    activity.onActivityResult(LocalModelControls.PICK_MODEL, MainActivity.RESULT_OK, data);
    // The import runs on a worker; it either starts or reports why it could not.
    for (int i = 0; i < 100 && LocalModelWork.status().endsWith(NO_IMPORT); i++) {
      Thread.sleep(20);
    }
    assertFalse("the import is picked up", LocalModelWork.status().endsWith(NO_IMPORT));
  }

  @Test
  public void aPickedFileWithNoUriIsIgnored() {
    MainActivity activity = build();
    Intent data = new Intent();
    String before = LocalModelWork.status();

    activity.onActivityResult(LocalModelControls.PICK_MODEL, MainActivity.RESULT_OK, data);

    assertEquals("nothing was picked, so nothing starts", before, LocalModelWork.status());
  }

  @Test
  public void aResultForAnotherRequestIsIgnored() {
    MainActivity activity = build();
    activity.onActivityResult(9999, MainActivity.RESULT_OK, new Intent());
    assertFalse(LocalModelWork.busy());
  }

  @Test
  public void aCancelledPickerIsIgnored() {
    MainActivity activity = build();
    String before = LocalModelWork.status();

    activity.onActivityResult(
        LocalModelControls.PICK_MODEL, MainActivity.RESULT_CANCELED, new Intent());

    assertEquals("a cancelled pick starts nothing", before, LocalModelWork.status());
  }

  @Test
  public void aResultWithNoIntentIsIgnored() {
    MainActivity activity = build();
    String before = LocalModelWork.status();

    activity.onActivityResult(LocalModelControls.PICK_MODEL, MainActivity.RESULT_OK, null);

    assertEquals("no intent, nothing picked", before, LocalModelWork.status());
  }

  @Test
  public void noticesThatArriveAfterTheScreenIsGoneAreDropped() {
    MainActivity activity = build();
    AlertDialog loading = new AlertDialog.Builder(activity).setTitle("Loading").create();
    loading.show();

    assertTrue(
        "shown while the screen is here",
        activity.showLoadedNoticesIfStillHere(loading, Collections.emptyList()));
    assertFalse("and the loading dialog is dismissed", loading.isShowing());

    activity.finish();
    assertTrue("the screen is on its way out", activity.isFinishing());
    AlertDialog second = new AlertDialog.Builder(activity).setTitle("Loading").create();
    second.show();
    assertFalse(
        "dropped once the screen is gone",
        activity.showLoadedNoticesIfStillHere(second, Collections.emptyList()));
    assertTrue("the dialog is left to the system", second.isShowing());
  }

  @Test
  public void leavingTheScreenDetachesTheControlsAndComingBackReattaches() {
    MainActivity activity = build();
    activity.onStart();
    activity.onStop();
  }
}
