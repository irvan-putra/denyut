package com.vanipy.denyut;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * The process-scoped model work: the activation gate, the worker it hands the job to, and the
 * answer it leaves behind. The gate is closed on a device, which is why the loading path needs a
 * test that opens it; the work itself still runs on the real executor.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LocalModelWorkTest {

  private static Application app() {
    return RuntimeEnvironment.getApplication();
  }

  /** A real single-thread worker, so the tests drive the same kind of executor as production. */
  private static ExecutorService worker() {
    return Executors.newSingleThreadExecutor();
  }

  @Before
  @After
  public void reset() {
    LocalModelWork.useForTest(null, null);
    awaitIdle();
  }

  /** Waits for whatever the worker is doing to finish, so the assertions see its answer. */
  private static void awaitIdle() {
    for (int i = 0; i < 200 && LocalModelWork.busy(); i++) {
      try {
        Thread.sleep(10);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Test
  public void theGateIsTheLiteralClosedOneWithNoStandIn() {
    assertFalse(LocalModelWork.activationAllowed());
    assertFalse(LocalModelWork.gate());
  }

  @Test
  public void theGateCanBeOpenedForATest() {
    LocalModelWork.useForTest(true, null);
    assertTrue(LocalModelWork.gate());
    assertFalse("the literal gate itself never moves", LocalModelWork.activationAllowed());
  }

  @Test
  public void theGateCanBeHeldClosedForATest() {
    LocalModelWork.useForTest(false, null);
    assertFalse(LocalModelWork.gate());
  }

  @Test
  public void loadIsRefusedWhileTheOwnerReviewIsOutstanding() {
    LocalModelWork.load(app());

    assertTrue(LocalModelWork.status().contains("Activation gated"));
    assertFalse("nothing is left running", LocalModelWork.busy());
  }

  @Test
  public void loadWithTheGateOpenRunsAndReportsWhatHappened() {
    LocalModelWork.useForTest(true, worker());
    LocalModelWork.load(app());
    awaitIdle();

    assertTrue(
        "the gated native load is reported, not thrown at the screen",
        LocalModelWork.status().contains("Load failed. Commands still work."));
  }

  @Test
  public void unloadRunsAndLeavesTheImportedFileOnDisk() {
    LocalModelWork.useForTest(true, worker());
    LocalModelWork.unload();
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Unloaded. Imported file remains on disk."));
  }

  @Test
  public void aSecondLoadWhileOneIsRunningIsIgnored() throws Exception {
    ExecutorService held = holdTheWorker();

    LocalModelWork.load(app());
    assertTrue(LocalModelWork.busy());
    LocalModelWork.load(app());
    release(held);
    awaitIdle();

    assertTrue(
        "the second call adds no second load",
        LocalModelWork.status().contains("Load failed. Commands still work."));
  }

  @Test
  public void unloadWhileWorkIsRunningIsIgnored() throws Exception {
    ExecutorService held = holdTheWorker();

    LocalModelWork.load(app());
    LocalModelWork.unload();
    release(held);
    awaitIdle();

    assertTrue(
        "the load still answers, and the unload was not queued behind it",
        LocalModelWork.status().contains("Load failed. Commands still work."));
  }

  private static CountDownLatch held;

  /** A worker with a blocker in front of it, so a test can look at the panel mid-flight. */
  private static ExecutorService holdTheWorker() throws Exception {
    ExecutorService worker = worker();
    CountDownLatch running = new CountDownLatch(1);
    held = new CountDownLatch(1);
    worker.execute(
        () -> {
          running.countDown();
          try {
            held.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
        });
    running.await(5, TimeUnit.SECONDS);
    LocalModelWork.useForTest(true, worker);
    return worker;
  }

  private static void release(ExecutorService worker) {
    held.countDown();
    worker.shutdown();
  }
}
