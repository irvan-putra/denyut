package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.ai.edge.litertlm.ConversationConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * The local model: the gate that keeps it off, and the load, generate and unload paths behind it,
 * driven through the engine interface the app owns so no native runtime is needed.
 */
public class LocalGemmaTest {

  /** An engine that does what a test tells it to, including failing. */
  private static final class FakeEngine implements LocalGemma.EngineHandle {
    private final String reply;
    private final RuntimeException failOnInitialize;
    private final RuntimeException failOnSend;
    private final RuntimeException failOnClose;
    private boolean closed;

    FakeEngine(String reply) {
      this(reply, null, null, null);
    }

    FakeEngine(
        String reply,
        RuntimeException failOnInitialize,
        RuntimeException failOnSend,
        RuntimeException failOnClose) {
      this.reply = reply;
      this.failOnInitialize = failOnInitialize;
      this.failOnSend = failOnSend;
      this.failOnClose = failOnClose;
    }

    @Override
    public void initialize() {
      if (failOnInitialize != null) throw failOnInitialize;
    }

    @Override
    public String send(ConversationConfig config, String text) {
      if (failOnSend != null) throw failOnSend;
      return reply;
    }

    @Override
    public void close() {
      closed = true;
      if (failOnClose != null) throw failOnClose;
    }
  }

  @Before
  @After
  public void reset() {
    try {
      LocalGemma.unload();
    } catch (RuntimeException alreadyStuck) {
      // Nothing to reset if a test left the lock held; each test asserts on its own state.
    }
  }

  private static File temporaryDirectory() throws IOException {
    File dir = File.createTempFile("gemma", "");
    assertTrue(dir.delete());
    assertTrue(dir.mkdirs());
    return dir;
  }

  private static File smallFile(String name) throws IOException {
    File file = new File(temporaryDirectory(), name);
    try (FileOutputStream out = new FileOutputStream(file)) {
      out.write(new byte[] {1, 2, 3});
    }
    return file;
  }

  private static File newCache() throws IOException {
    return new File(temporaryDirectory(), "cache");
  }

  private static void loadReady(FakeEngine engine) throws Exception {
    LocalGemma.loadVerified(smallFile("model.litertlm"), newCache(), file -> {}, () -> engine);
  }

  private static LocalGemma.EngineFactory unusedFactory() {
    return () -> new FakeEngine("unused");
  }

  @Test
  public void theModelStartsUnloaded() {
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void loadingAMissingFileFailsAndLeavesTheModelUnloaded() throws IOException {
    File nowhere = Files.createTempDirectory("denyut-model").toFile();
    File model = new File(nowhere, "model.litertlm");
    File cache = new File(nowhere, "cache");

    assertThrows(
        Exception.class, () -> LocalGemma.load(model.getAbsolutePath(), cache.getAbsolutePath()));

    assertEquals("unloaded", LocalGemma.status());
    nowhere.delete();
  }

  @Test
  public void aRequestLargerThanTheTrialLimitIsRefused() {
    char[] chars = new char[1501];
    Arrays.fill(chars, 'x');
    String tooLong = new String(chars);
    assertThrows(IllegalArgumentException.class, () -> LocalGemma.complete("system", tooLong));
    assertThrows(IllegalArgumentException.class, () -> LocalGemma.complete(null, "hello"));
    assertThrows(IllegalArgumentException.class, () -> LocalGemma.complete("system", null));
  }

  @Test
  public void aRequestWhileTheModelIsUnloadedIsRefused() {
    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, () -> LocalGemma.complete("system", "hi"));
    assertTrue(thrown.getMessage().contains("unloaded"));
  }

  @Test
  public void aVerifiedFileLoadsAndReportsReady() throws Exception {
    File cache = newCache();
    FakeEngine engine = new FakeEngine("hello");

    LocalGemma.loadVerified(smallFile("model.litertlm"), cache, file -> {}, () -> engine);

    assertEquals("ready", LocalGemma.status());
    assertTrue("the cache directory is made", cache.isDirectory());
    LocalGemma.unload();
    assertEquals("unloaded", LocalGemma.status());
    assertTrue("the engine is closed on unload", engine.closed);
  }

  @Test
  public void aCacheDirectoryThatIsAlreadyThereIsUsedAsItIs() throws Exception {
    File cache = newCache();
    assertTrue("the cache exists before the load", cache.mkdirs());
    FakeEngine engine = new FakeEngine("hello");

    LocalGemma.loadVerified(smallFile("model.litertlm"), cache, file -> {}, () -> engine);

    assertEquals("ready", LocalGemma.status());
    assertTrue("the directory it found is the one it used", cache.isDirectory());
    LocalGemma.unload();
  }

  @Test
  public void aFileThatFailsVerificationLeavesTheModelUnloaded() throws Exception {
    IOException thrown =
        assertThrows(
            IOException.class,
            () ->
                LocalGemma.loadVerified(
                    smallFile("model.litertlm"),
                    newCache(),
                    file -> {
                      throw new IOException("Unexpected model size");
                    },
                    unusedFactory()));

    assertTrue(thrown.getMessage().contains("Unexpected model size"));
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void aCacheThatCannotBeMadeLeavesTheModelUnloaded() throws Exception {
    File cacheIsAFile = smallFile("not-a-directory");

    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () ->
                LocalGemma.loadVerified(
                    smallFile("model.litertlm"), cacheIsAFile, file -> {}, unusedFactory()));

    assertTrue(thrown.getMessage().contains("Cache unavailable"));
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void aSecondLoadMustUnloadFirst() throws Exception {
    loadReady(new FakeEngine("hello"));

    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () ->
                LocalGemma.loadVerified(
                    smallFile("model.litertlm"), newCache(), file -> {}, unusedFactory()));

    assertTrue(thrown.getMessage().contains("Unload model first"));
  }

  @Test
  public void aGenerationGoesThroughTheEngineAndLeavesItReady() throws Exception {
    loadReady(new FakeEngine("hello"));

    assertEquals("hello", LocalGemma.complete("system", "hi"));
    assertEquals("ready", LocalGemma.status());
  }

  @Test
  public void aGenerationThatFailsIsReportedAndTheModelStaysReady() throws Exception {
    loadReady(new FakeEngine("x", null, new IllegalStateException("no runtime"), null));

    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, () -> LocalGemma.complete("system", "hi"));

    assertTrue(thrown.getMessage().contains("Local generation failed"));
    assertEquals("ready", LocalGemma.status());
  }

  @Test
  public void anEngineThatFailsToInitializeIsClosedAndTheModelStaysUnloaded() {
    FakeEngine engine =
        new FakeEngine("x", new IllegalStateException("no native runtime"), null, null);

    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, () -> LocalGemma.initialize(() -> engine));

    assertTrue(thrown.getMessage().contains("load failed"));
    assertTrue("the half-built engine is closed", engine.closed);
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void anEngineThatFailsToStartAndAlsoFailsToCloseIsStillReported() {
    FakeEngine engine =
        new FakeEngine(
            "x",
            new IllegalStateException("no native runtime"),
            null,
            new IllegalStateException("cannot close"));

    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, () -> LocalGemma.initialize(() -> engine));

    assertTrue(thrown.getMessage().contains("load failed"));
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void anEngineThatFailsToBuildLeavesTheModelUnloaded() {
    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () ->
                LocalGemma.initialize(
                    () -> {
                      throw new IllegalStateException("no native runtime");
                    }));
    assertTrue(thrown.getMessage().contains("load failed"));
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void aCachePathThatIsAFileIsRefused() throws Exception {
    File notADirectory = smallFile("cache");

    assertThrows(
        IllegalStateException.class,
        () ->
            LocalGemma.loadVerified(
                smallFile("model.litertlm"), notADirectory, file -> {}, unusedFactory()));

    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void unloadingAnUnloadedModelIsHarmless() {
    LocalGemma.unload();
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void anUnloadWhoseCloseFailsStillReportsUnloaded() throws Exception {
    loadReady(new FakeEngine("x", null, null, new IllegalStateException("close failed")));

    assertThrows(IllegalStateException.class, LocalGemma::unload);

    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void everyEntryPointRefusesWhileTheModelIsBusy() throws Exception {
    ReentrantLock lock = lock();
    CountDownLatch held = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread holder =
        new Thread(
            () -> {
              lock.lock();
              held.countDown();
              try {
                release.await(5, TimeUnit.SECONDS);
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
              } finally {
                lock.unlock();
              }
            },
            "gemma-lock-holder");
    holder.start();
    assertTrue("another thread holds the model", held.await(5, TimeUnit.SECONDS));
    try {
      assertTrue(
          assertThrows(
                  IllegalStateException.class,
                  () ->
                      LocalGemma.loadVerified(
                          smallFile("model.litertlm"), newCache(), file -> {}, unusedFactory()))
              .getMessage()
              .contains("busy"));
      assertTrue(
          assertThrows(IllegalStateException.class, () -> LocalGemma.complete("system", "hi"))
              .getMessage()
              .contains("busy"));
      assertTrue(
          assertThrows(IllegalStateException.class, LocalGemma::unload)
              .getMessage()
              .contains("busy"));
    } finally {
      release.countDown();
      holder.join(5000);
    }
  }

  /** The lock the model guards itself with, so a test can look at the busy answer. */
  private static ReentrantLock lock() throws Exception {
    Field field = LocalGemma.class.getDeclaredField("LOCK");
    field.setAccessible(true);
    return (ReentrantLock) field.get(null);
  }
}
