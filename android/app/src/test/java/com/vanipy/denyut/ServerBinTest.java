package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The rpc-server binary has to be on disk and executable, or the bot cannot start. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ServerBinTest {

  private static Context contextWithLibraryDir(File dir) {
    Context context = RuntimeEnvironment.getApplication();
    context.getApplicationInfo().nativeLibraryDir = dir.getAbsolutePath();
    return context;
  }

  @Test
  public void aMissingBinaryIsReportedWithItsPath() throws Exception {
    File dir = Files.createTempDirectory("native").toFile();
    SecurityException thrown =
        assertThrows(SecurityException.class, () -> ServerBin.ensure(contextWithLibraryDir(dir)));
    assertTrue(thrown.getMessage().contains("not extracted"));
    assertTrue(thrown.getMessage().contains(dir.getAbsolutePath()));
  }

  @Test
  public void aBinaryThatCannotBeExecutedIsReported() throws Exception {
    File dir = Files.createTempDirectory("native").toFile();
    File exe = new File(dir, "librpcserver.so");
    assertTrue(exe.createNewFile());
    assertTrue(exe.setExecutable(false, false));
    SecurityException thrown =
        assertThrows(SecurityException.class, () -> ServerBin.ensure(contextWithLibraryDir(dir)));
    assertTrue(thrown.getMessage().contains("not executable"));
  }

  @Test
  public void anExtractedExecutableBinaryIsReturnedByPath() throws Exception {
    File dir = Files.createTempDirectory("native").toFile();
    File exe = new File(dir, "librpcserver.so");
    assertTrue(exe.createNewFile());
    assertTrue(exe.setExecutable(true, false));
    assertEquals(exe.getAbsolutePath(), ServerBin.ensure(contextWithLibraryDir(dir)));
  }
}
