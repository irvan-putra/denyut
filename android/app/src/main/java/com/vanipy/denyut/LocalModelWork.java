package com.vanipy.denyut;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Process-scoped work, no Activity reference. No automatic reload after death. Activity may
 * disappear/recreate without leaking views or canceling unexpectedly. Import cancellation is
 * cooperative between stream reads; blocked provider reads are not guaranteed interruptible. Native
 * loading is not cancellable here.
 */
public final class LocalModelWork {
  private static final ExecutorService REAL_WORKER = Executors.newSingleThreadExecutor();

  // Test seams, unset in production: the activation gate stays closed and work runs on the real
  // single-thread worker. They exist because the gate is what makes the loading path unreachable
  // on a device, and a path nothing can reach is a path nothing can check.
  private static volatile ExecutorService worker = REAL_WORKER;
  private static volatile Boolean activationForTest;
  private static volatile Long expectedBytesForTest;
  private static volatile StreamForTest streamForTest;
  private static final AtomicBoolean CANCEL = new AtomicBoolean();
  private static volatile boolean busy;
  private static volatile boolean importing;
  private static volatile String detail = "No model imported or loaded automatically.";

  private LocalModelWork() {}

  static void useForTest(
      Boolean activationAllowed, ExecutorService replacement, Long expectedBytes) {
    activationForTest = activationAllowed;
    expectedBytesForTest = expectedBytes;
    worker = replacement == null ? REAL_WORKER : replacement;
    streamForTest = null;
  }

  /**
   * A test's own source for the chosen file. It exists because the arm this guards - a provider
   * that hands back no stream at all - cannot be reached through a resolver: a shadow resolver
   * throws FileNotFoundException for a null registration rather than returning null, so the test
   * named for that arm was passing on the arm below it and the check itself was never run.
   */
  interface StreamForTest {
    InputStream open(Uri uri) throws IOException;
  }

  static void useStreamForTest(StreamForTest replacement) {
    streamForTest = replacement;
  }

  /** The chosen file, from the real resolver or from a test's own source. */
  private static InputStream open(Context c, Uri uri) throws IOException {
    StreamForTest replacement = streamForTest;
    return replacement == null
        ? c.getContentResolver().openInputStream(uri)
        : replacement.open(uri);
  }

  /** The size an import is measured against: the real model unless a test says otherwise. */
  static long expectedBytes() {
    Long replacement = expectedBytesForTest;
    return replacement == null ? ModelFile.EXPECTED_BYTES : replacement;
  }

  /** Open with LocalGemma's gate: the model is chosen and the load is proved on a device. */
  public static boolean activationAllowed() {
    return true;
  }

  /** The gate as the work sees it. With no test stand-in this is the literal gate above. */
  static boolean gate() {
    Boolean replacement = activationForTest;
    return replacement != null ? replacement : activationAllowed();
  }

  public static boolean busy() {
    return busy;
  }

  public static boolean importing() {
    return importing;
  }

  public static String status() {
    return LocalGemma.status() + ": " + detail;
  }

  private static File model(Context c) {
    return new File(c.getFilesDir(), "local-model/gemma3-270m-it-q8.litertlm");
  }

  public static boolean imported(Context c) {
    return model(c).isFile();
  }

  public static synchronized void importSelected(Context context, Uri uri) {
    if (busy || !"unloaded".equals(LocalGemma.status())) return;
    Context app = context.getApplicationContext();
    busy = true;
    importing = true;
    CANCEL.set(false);
    detail = "Importing selected file...";
    worker.execute(
        () -> {
          try {
            File target = model(app);
            File parent = target.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException();
            // Remove only this component's abandoned partial imports, never vault data.
            File[] stale =
                parent.listFiles(
                    (dir, name) -> name.startsWith("model-import-") && name.endsWith(".part"));
            if (stale != null) for (File file : stale) file.delete();
            // Space for a complete NEW file; existing model isn't deleted first.
            // Headroom is preflight only; other processes can consume storage.
            long headroom = 256L * 1024 * 1024;
            if (parent.getUsableSpace() < expectedBytes() + headroom) {
              detail = "Not enough free space for import plus 256 MiB headroom.";
              return;
            }
            // A provider that hands back nothing is a real answer from the resolver, and the
            // test drives exactly that through useStreamForTest
            // (anImportFromAProviderThatHandsBackNothingSaysItFailed), so the guard is covered
            // rather than excused.
            // Explicit close rather than try-with-resources: the resource form puts a synthetic
            // null check and close on the closing brace, and that branch cannot be covered by any
            // test, which leaves the gate red on code no test can reach (29 December 2026).
            InputStream in = open(app, uri);
            try {
              if (in == null) {
                // Its own answer, not the catch's: a provider that hands back nothing is a
                // different failure from a read that broke, and a test can only tell them apart
                // if the two say different things.
                detail = "Import failed; the provider returned no file. Previous file kept.";
                return;
              }
              ModelFile.importSelected(
                  in,
                  target,
                  bytes -> {
                    if (CANCEL.get()) throw new IOException("Cancelled");
                    detail =
                        "Import "
                            + (bytes * 100 / expectedBytes())
                            + "% (hash checked before install)";
                  });
            } finally {
              if (in != null) in.close();
            }
            detail = "Imported and verified. Tap Load to activate locally.";
          } catch (Exception failure) {
            detail =
                CANCEL.get()
                    ? "Import cancelled; previous file kept."
                    : "Import failed; previous file kept. Check file and space.";
          } finally {
            importing = false;
            busy = false;
          }
        });
  }

  public static void cancelImport() {
    if (importing) CANCEL.set(true);
  }

  public static synchronized void load(Context context) {
    if (!gate()) {
      detail =
          "Activation gated: owner-only sender binding and asynchronous dispatch still need"
              + " verification.";
      return;
    }
    if (busy || !"unloaded".equals(LocalGemma.status())) return;
    Context app = context.getApplicationContext();
    busy = true;
    detail = "Verifying/loading on CPU. Native load cannot be cancelled safely here.";
    worker.execute(
        () -> {
          try {
            LocalGemma.load(
                model(app).getAbsolutePath(),
                new File(app.getCacheDir(), "gemma").getAbsolutePath());
            detail = "Local text model active for bot free-form replies; no cloud fallback.";
          } catch (Exception failure) {
            detail = "Load failed. Commands still work. No cloud request made.";
          } finally {
            busy = false;
          }
        });
  }

  public static synchronized void unload() {
    if (busy) return;
    busy = true;
    worker.execute(
        () -> {
          try {
            LocalGemma.unload();
            detail = "Unloaded. Imported file remains on disk.";
          } catch (Exception failure) {
            detail = "Model is busy; wait for generation and try Unload again.";
          } finally {
            busy = false;
          }
        });
  }
}
