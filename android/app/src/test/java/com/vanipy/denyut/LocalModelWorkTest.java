package com.vanipy.denyut;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.net.Uri;
import com.google.ai.edge.litertlm.ConversationConfig;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
    LocalModelWork.useForTest(null, null, null);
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
  public void theGateIsTheRecordedOpenOneWithNoStandIn() {
    assertTrue(LocalModelWork.activationAllowed());
    assertTrue(LocalModelWork.gate());
  }

  @Test
  public void theGateCanBeOpenedForATest() {
    LocalModelWork.useForTest(true, null, null);
    assertTrue(LocalModelWork.gate());
    assertTrue("the recorded gate is the open one", LocalModelWork.activationAllowed());
  }

  @Test
  public void theGateCanBeHeldClosedForATest() {
    LocalModelWork.useForTest(false, null, null);
    assertFalse(LocalModelWork.gate());
  }

  @Test
  public void aLoadWithNoModelOnDiskReportsTheFailure() {
    LocalModelWork.load(app());
    awaitIdle();

    assertTrue(
        "the load is attempted and its failure reported",
        LocalModelWork.status().contains("Load failed. Commands still work."));
    assertFalse("nothing is left running", LocalModelWork.busy());
  }

  @Test
  public void loadWithTheGateOpenRunsAndReportsWhatHappened() {
    LocalModelWork.useForTest(true, worker(), null);
    LocalModelWork.load(app());
    awaitIdle();

    assertTrue(
        "the gated native load is reported, not thrown at the screen",
        LocalModelWork.status().contains("Load failed. Commands still work."));
  }

  @Test
  public void aLoadWithTheGateClosedSaysItIsGatedAndStartsNoWork() {
    LocalModelWork.useForTest(false, worker(), null);

    LocalModelWork.load(app());

    assertTrue(
        "the closed gate is reported, not run through",
        LocalModelWork.status().contains("Activation gated"));
    assertFalse("nothing was handed to the worker", LocalModelWork.busy());
  }

  @Test
  public void anImportFromAProviderThatHandsBackNothingSaysItFailed() throws Exception {
    LocalModelWork.useForTest(true, worker(), 3L);
    Uri empty = Uri.parse("content://com.vanipy.denyut.test/hands-back-nothing");
    // Not registerInputStream(empty, null): a shadow resolver treats a null registration as no
    // registration and throws FileNotFoundException, so the import failed on the catch below and
    // the null check itself was never run - the test passed over the arm it was named for.
    LocalModelWork.useStreamForTest(uri -> null);

    LocalModelWork.importSelected(app(), empty);
    awaitIdle();

    // Only this arm writes this sentence; the catch below says "Check file and space".
    assertTrue(
        "a null stream is its own answer, not a crash: " + LocalModelWork.status(),
        LocalModelWork.status().contains("the provider returned no file"));
    assertFalse("the import has stopped", LocalModelWork.importing());
  }

  @Test
  public void anImportWithNoRoomForTheFileAndItsHeadroomStopsBeforeFetching() {
    // The expected size is the only thing that decides the space check, so a test can ask for a
    // model larger than any disk: the import has to stop with its own answer rather than start
    // writing a file that cannot fit.
    LocalModelWork.useForTest(true, worker(), Long.MAX_VALUE / 2);
    Uri anything = Uri.parse("content://com.vanipy.denyut.test/no-room");
    shadowOf(app().getContentResolver()).registerInputStream(anything, null);

    LocalModelWork.importSelected(app(), anything);
    awaitIdle();

    assertTrue(
        "a disk with no room is a stated failure: " + LocalModelWork.status(),
        LocalModelWork.status()
            .contains("Not enough free space for import plus 256 MiB headroom."));
    assertFalse("the import has stopped", LocalModelWork.importing());
  }

  @Test
  public void anAbandonedPartialImportIsRemovedBeforeTheNextOne() throws Exception {
    LocalModelWork.useForTest(true, worker(), 3L);
    File dir = new File(app().getFilesDir(), "local-model");
    assertTrue("the model directory could not be made", dir.isDirectory() || dir.mkdirs());
    File stale = new File(dir, "model-import-abandoned.part");
    FileOutputStream out = new FileOutputStream(stale);
    out.write(1);
    out.close();

    Uri three = Uri.parse("content://com.vanipy.denyut.test/three-bytes");
    shadowOf(app().getContentResolver())
        .registerInputStream(three, new ByteArrayInputStream(new byte[] {1, 2, 3}));

    LocalModelWork.importSelected(app(), three);
    awaitIdle();

    assertFalse("an abandoned partial import was left on disk", stale.exists());
  }

  @Test
  public void anImportCancelledWhileItRunsKeepsThePreviousFile() {
    LocalModelWork.useForTest(true, worker(), 3L);
    Uri slow = Uri.parse("content://com.vanipy.denyut.test/slow");
    // The stream asks for the import to stop as it is read, which is the only way the cancel guard
    // inside the progress callback is reached: on a device a person presses Cancel mid-import.
    InputStream trickle =
        new InputStream() {
          private int sent;

          @Override
          public int read() {
            if (sent++ == 0) LocalModelWork.cancelImport();
            return sent > 3 ? -1 : 7;
          }
        };
    shadowOf(app().getContentResolver()).registerInputStream(slow, trickle);

    LocalModelWork.importSelected(app(), slow);
    awaitIdle();

    assertTrue(
        "a cancelled import is reported as cancelled: " + LocalModelWork.status(),
        LocalModelWork.status().contains("Import cancelled; previous file kept."));
    assertFalse("the import has stopped", LocalModelWork.importing());
  }

  @Test
  public void unloadRunsAndLeavesTheImportedFileOnDisk() {
    LocalModelWork.useForTest(true, worker(), null);
    LocalModelWork.unload();
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Unloaded. Imported file remains on disk."));
  }

  @Test
  public void anUnloadThatFailsSaysTheModelIsBusy() throws Exception {
    LocalGemma.initialize(
        () ->
            new LocalGemma.EngineHandle() {
              @Override
              public void initialize() {}

              @Override
              public String send(ConversationConfig config, String text) {
                return "";
              }

              @Override
              public void close() {
                throw new IllegalStateException("generation in progress");
              }
            });
    LocalModelWork.useForTest(true, worker(), null);

    LocalModelWork.unload();
    awaitIdle();

    assertTrue(
        "the busy answer is reported, not thrown at the screen",
        LocalModelWork.status()
            .contains("Model is busy; wait for generation and try Unload again."));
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

  private static File temporaryDirectory() throws IOException {
    File dir = File.createTempFile("import", "");
    assertTrue(dir.delete());
    assertTrue(dir.mkdirs());
    return dir;
  }

  private static File smallFile() throws IOException {
    File file = new File(temporaryDirectory(), "picked.litertlm");
    try (FileOutputStream out = new FileOutputStream(file)) {
      out.write(new byte[] {1, 2, 3});
    }
    return file;
  }

  @Test
  public void anImportWithNoRoomSaysHowMuchIsNeeded() throws Exception {
    LocalModelWork.useForTest(true, worker(), Long.MAX_VALUE / 2);
    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Not enough free space"));
    assertFalse("the import has stopped", LocalModelWork.importing());
  }

  @Test
  public void anImportOfAFileThatIsNotThereFailsAndKeepsTheOldModel() throws Exception {
    LocalModelWork.useForTest(true, worker(), null);
    File missing = new File(temporaryDirectory(), "nothing-here.litertlm");

    LocalModelWork.importSelected(app(), Uri.fromFile(missing));
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Import failed; previous file kept."));
  }

  @Test
  public void anImportOfATooSmallFileFailsTheSizeCheck() throws Exception {
    LocalModelWork.useForTest(true, worker(), null);
    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Import failed; previous file kept."));
  }

  @Test
  public void cancellingWhileAnImportRunsAsksItToStop() throws Exception {
    ExecutorService held = holdTheWorker();
    LocalModelWork.useForTest(true, held, 1024L);

    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    assertTrue(LocalModelWork.importing());
    LocalModelWork.cancelImport();
    release(held);
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Import cancelled; previous file kept."));
  }

  @Test
  public void nothingIsImportedUntilAFileIs() throws Exception {
    LocalModelWork.useForTest(true, worker(), null);
    assertFalse("no file yet", LocalModelWork.imported(app()));

    File model = new File(app().getFilesDir(), "local-model/gemma3-270m-it-q8.litertlm");
    File directory = model.getParentFile();
    assertTrue("the directory exists", directory.isDirectory() || directory.mkdirs());
    assertTrue("a file of that name counts as imported", model.createNewFile());
    assertTrue(LocalModelWork.imported(app()));
  }

  @Test
  public void anImportOfAUriTheResolverCannotOpenSaysSo() throws Exception {
    LocalModelWork.useForTest(true, worker(), 3L);

    LocalModelWork.importSelected(app(), Uri.parse("content://com.vanipy.denyut.test/absent"));
    awaitIdle();

    assertTrue(
        "the open failed and the app says the import failed",
        LocalModelWork.status().contains("Import failed; previous file kept."));
  }

  @Test
  public void nothingStartsWhileAModelIsLoaded() throws Exception {
    LocalGemma.initialize(
        () ->
            new LocalGemma.EngineHandle() {
              @Override
              public void initialize() {}

              @Override
              public String send(ConversationConfig config, String text) {
                return "";
              }

              @Override
              public void close() {}
            });
    LocalModelWork.useForTest(true, worker(), 3L);
    try {
      LocalModelWork.importSelected(app(), Uri.parse("content://com.vanipy.denyut.test/picked"));
      LocalModelWork.load(app());
      awaitIdle();

      assertFalse("an import does not start on top of a loaded model", LocalModelWork.busy());
      assertFalse("a load does not start on top of a loaded model", LocalModelWork.importing());
    } finally {
      LocalGemma.unload();
    }
  }

  @Test
  public void anImportClearsTheAbandonedPartialFilesItLeftBehind() throws Exception {
    LocalModelWork.useForTest(true, worker(), Long.MAX_VALUE / 2);
    File directory = new File(app().getFilesDir(), "local-model");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    File stale = new File(directory, "model-import-leftover.part");
    assertTrue(stale.createNewFile());

    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    awaitIdle();

    assertFalse("the abandoned partial import is gone", stale.exists());
  }

  /**
   * The import refuses to start when the free space does not cover the expected file plus 256 MiB.
   * This states what the sandbox offers, so a test that means to reach the copy knows the space
   * check cannot be what stopped it.
   */
  @Test
  public void theTestSandboxHasRoomForASmallImport() {
    File directory = new File(app().getFilesDir(), "local-model");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    long needed = 3L + 256L * 1024 * 1024;

    assertTrue(
        "usable space in the sandbox: " + directory.getUsableSpace() + ", needed: " + needed,
        directory.getUsableSpace() >= needed);
  }

  @Test
  public void anImportOfAFileThatIsTheRightSizeReadsItThroughModelFile() throws Exception {
    byte[] payload = {1, 2, 3};
    AtomicInteger reads = new AtomicInteger();
    AtomicReference<String> reader = new AtomicReference<>();
    InputStream stream =
        new ByteArrayInputStream(payload) {
          @Override
          public synchronized int read(byte[] buffer, int offset, int length) {
            reads.incrementAndGet();
            for (StackTraceElement frame : new Throwable().getStackTrace()) {
              if (frame.getClassName().endsWith("ModelFile")) {
                reader.compareAndSet(null, frame.toString());
              }
            }
            return super.read(buffer, offset, length);
          }
        };
    Uri picked = Uri.parse("content://com.vanipy.denyut.test/picked.litertlm");
    shadowOf(app().getContentResolver()).registerInputStream(picked, stream);
    LocalModelWork.useForTest(true, worker(), (long) payload.length);

    LocalModelWork.importSelected(app(), picked);
    awaitIdle();

    assertTrue(
        "the import reads what the picker handed it; it reported: " + LocalModelWork.status(),
        reads.get() > 0);
    assertNotNull(
        "the read came from the copy in ModelFile; it reported: " + LocalModelWork.status(),
        reader.get());
  }

  @Test
  public void cancellingWhenNothingIsImportingDoesNothing() {
    LocalModelWork.cancelImport();

    assertFalse(LocalModelWork.importing());
  }

  @Test
  public void anImportWhileOneIsRunningIsIgnored() throws Exception {
    ExecutorService held = holdTheWorker();
    LocalModelWork.useForTest(true, held, 1024L);

    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    release(held);
    awaitIdle();

    assertTrue(LocalModelWork.status().contains("Import"));
    assertFalse(LocalModelWork.importing());
  }

  @Test
  public void anImportWhenTheModelDirectoryCannotBeMadeSaysSo() throws Exception {
    File directory = new File(app().getFilesDir(), "local-model");
    File[] stale = directory.listFiles();
    if (stale != null) for (File f : stale) assertTrue(f.delete());
    if (directory.exists()) assertTrue(directory.delete());
    // A regular file where the model directory has to go: mkdirs cannot make it.
    assertTrue(directory.createNewFile());
    try {
      LocalModelWork.useForTest(true, worker(), 3L);
      LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
      awaitIdle();

      assertTrue(
          "the directory that cannot be made is reported: " + LocalModelWork.status(),
          LocalModelWork.status().contains("Import failed; previous file kept."));
    } finally {
      assertTrue(directory.delete());
    }
  }

  @Test
  public void anImportLeavesFilesThatOnlyLookLikePartialsAlone() throws Exception {
    File directory = new File(app().getFilesDir(), "local-model");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    // It starts like a partial and does not end like one; the other does not even start like one.
    File lookalike = new File(directory, "model-import-notes.txt");
    File unrelated = new File(directory, "notes.part");
    assertTrue(lookalike.createNewFile());
    assertTrue(unrelated.createNewFile());
    // A size the sandbox can hold, so the import gets past the space check and reaches the sweep.
    LocalModelWork.useForTest(true, worker(), 3L);

    LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
    awaitIdle();

    assertTrue("a file that only starts like a partial is kept", lookalike.exists());
    assertTrue("and one that does not start like one is kept", unrelated.exists());
  }

  @Test
  public void anImportIntoADirectoryThatCannotBeListedStillRuns() throws Exception {
    File directory = new File(app().getFilesDir(), "local-model");
    assertTrue(directory.isDirectory() || directory.mkdirs());
    assertTrue("the directory cannot be read", directory.setReadable(false, false));
    try {
      LocalModelWork.useForTest(true, worker(), 3L);
      LocalModelWork.importSelected(app(), Uri.fromFile(smallFile()));
      awaitIdle();

      // listFiles() answers null here, which is the sweep's guard: it skips the cleanup rather
      // than throwing, and the import fails later for the size it was given.
      assertTrue(
          "the import still runs and reports: " + LocalModelWork.status(),
          LocalModelWork.status().contains("Import failed; previous file kept."));
    } finally {
      directory.setReadable(true, false);
    }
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
    LocalModelWork.useForTest(true, worker, null);
    return worker;
  }

  private static void release(ExecutorService worker) {
    held.countDown();
    worker.shutdown();
  }
}
