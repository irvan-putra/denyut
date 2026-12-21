package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.NotificationManager;
import android.content.Context;
import java.io.File;
import java.nio.file.Files;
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
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * The foreground service: its channel, the bot thread, and what it does when the binary is gone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BotServiceTest {

  private final List<String> calls = new ArrayList<>();
  private final CountDownLatch serving = new CountDownLatch(1);

  @Before
  public void standInForPython() {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          calls.add(module + "." + attr);
          // serve() runs for as long as the bot runs, so hold the thread open while it is called.
          if ("serve".equals(attr)) serving.await(5, TimeUnit.SECONDS);
          return "";
        });
  }

  @After
  public void removeStand() {
    PythonBridge.useForTest(null);
  }

  private static Context context() {
    return RuntimeEnvironment.getApplication();
  }

  private static void nativeBinary(boolean executable) throws Exception {
    File dir = Files.createTempDirectory("native").toFile();
    File exe = new File(dir, "librpcserver.so");
    assertTrue(exe.createNewFile());
    assertTrue(exe.setExecutable(executable, false));
    context().getApplicationInfo().nativeLibraryDir = dir.getAbsolutePath();
  }

  @Test
  public void theServiceCreatesItsNotificationChannel() {
    Robolectric.buildService(BotService.class).create();
    NotificationManager manager = context().getSystemService(NotificationManager.class);
    assertNotNull(manager.getNotificationChannel(BotService.CHANNEL_ID));
  }

  @Test
  public void aMissingBinaryStopsTheServiceStartingTheBot() {
    context().getApplicationInfo().nativeLibraryDir =
        new File(context().getFilesDir(), "nothing-here").getAbsolutePath();
    BotService service = Robolectric.buildService(BotService.class).create().get();
    RuntimeException thrown =
        assertThrows(RuntimeException.class, () -> service.onStartCommand(null, 0, 0));
    assertTrue(thrown.getMessage().contains("rpc-server missing"));
  }

  @Test
  public void startingRunsTheBotOnItsOwnThreadAndStoppingAsksPythonToStop() throws Exception {
    nativeBinary(true);
    BotService service = Robolectric.buildService(BotService.class).create().get();
    assertEquals(BotService.START_STICKY, service.onStartCommand(null, 0, 0));
    for (int i = 0; i < 50 && !calls.contains("android_bot.serve"); i++) Thread.sleep(20);
    assertTrue("the bot thread asks Python to serve", calls.contains("android_bot.serve"));

    service.onDestroy();
    serving.countDown();
    assertTrue("stopping asks Python to stop", calls.contains("android_bot.stop"));
  }

  @Test
  public void aSecondStartDoesNotStartASecondThread() throws Exception {
    nativeBinary(true);
    BotService service = Robolectric.buildService(BotService.class).create().get();
    service.onStartCommand(null, 0, 0);
    for (int i = 0; i < 50 && !calls.contains("android_bot.serve"); i++) Thread.sleep(20);
    service.onStartCommand(null, 0, 0);
    Thread.sleep(100);
    assertEquals(1, calls.stream().filter("android_bot.serve"::equals).count());
    serving.countDown();
  }

  @Test
  public void aServeThatFailsDoesNotTakeTheServiceDown() throws Exception {
    PythonBridge.useForTest(
        (module, attr, args) -> {
          throw new IllegalStateException("interpreter is gone");
        });
    nativeBinary(true);
    BotService service = Robolectric.buildService(BotService.class).create().get();
    assertEquals(BotService.START_STICKY, service.onStartCommand(null, 0, 0));
    Thread.sleep(100);
    service.onDestroy();
  }


  @Test
  public void aThreadThatHasFinishedIsReplacedOnTheNextStart() throws Exception {
    // serve() returns at once here, so the bot thread ends; a second start must notice that and
    // start a new one rather than trusting that a thread object means a running bot.
    PythonBridge.useForTest(
        (module, attr, args) -> {
          calls.add(module + "." + attr);
          return "";
        });
    nativeBinary(true);
    BotService service = Robolectric.buildService(BotService.class).create().get();
    service.onStartCommand(null, 0, 0);
    for (int i = 0; i < 100 && serves() < 1; i++) Thread.sleep(20);
    Thread.sleep(200);

    service.onStartCommand(null, 0, 0);
    for (int i = 0; i < 100 && serves() < 2; i++) Thread.sleep(20);

    assertEquals("the finished thread is replaced", 2, serves());
    service.onDestroy();
  }

  private long serves() {
    return calls.stream().filter("android_bot.serve"::equals).count();
  }

  @Test
  @Config(sdk = 24)
  public void beforeAndroidOTheServiceStartsWithoutAChannel() throws Exception {
    // The channel arrived in API 26 and the app still runs on 24, so both the channel and the
    // two-argument Notification.Builder are guarded. This is the guarded side.
    nativeBinary(true);
    BotService service = Robolectric.buildService(BotService.class).create().get();

    assertEquals(BotService.START_STICKY, service.onStartCommand(null, 0, 0));
    service.onDestroy();
    serving.countDown();
  }

  @Test
  public void onBindHasNoBinder() {
    BotService service = Robolectric.buildService(BotService.class).create().get();

    assertNull(service.onBind(null));
  }

  @Test
  public void destroyingWithoutPythonStartedDoesNothing() {
    PythonBridge.useForTest(null);
    BotService service = Robolectric.buildService(BotService.class).create().get();
    service.onDestroy();
  }
}
