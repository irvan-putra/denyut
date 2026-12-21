package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The import path of {@link LocalModelWork}, run against the real model on a device.
 *
 * <p>Every JVM test of the import makes it fail on purpose: a missing file, a file of the wrong
 * size, a cancel. {@code ModelFile.importSelected} pins the real model's size and hash, so the
 * success path cannot be reached without the real bytes - and JaCoCo marks a call covered only
 * when the probe after it is reached, which is why the import's own lines read as missed while the
 * failure tests demonstrably ran it. This takes the path that succeeds: the real file, read
 * through the content resolver, verified, moved into place, and reported.
 */
@RunWith(AndroidJUnit4.class)
public class LocalModelImportTest {

  private static String argument(String name) {
    return InstrumentationRegistry.getArguments().getString(name);
  }

  private static Context context() {
    return InstrumentationRegistry.getInstrumentation().getTargetContext();
  }

  @Test
  public void anImportOfTheRealModelSucceedsAndSaysSo() throws Exception {
    Assume.assumeTrue("no model file was handed to this run", argument("modelFile") != null);
    File model = new File(context().getFilesDir(), "local-model/gemma3-270m-it-q8.litertlm");
    assertTrue("the job put the model where the app looks: " + model, model.isFile());
    assertEquals("nothing is loaded while this runs", "unloaded", LocalGemma.status());

    // The import needs room for a complete second copy plus the 256 MiB headroom the work insists
    // on, and says so itself rather than failing part way through. Stating it here means a device
    // that is short of space fails on this line, not on a hash of half a file.
    File directory = model.getParentFile();
    assertTrue(
        "usable space for the copy plus headroom: " + directory.getUsableSpace(),
        directory.getUsableSpace() > ModelFile.EXPECTED_BYTES + 256L * 1024 * 1024);

    LocalModelWork.importSelected(context(), Uri.fromFile(model));
    for (int i = 0; i < 900 && LocalModelWork.importing(); i++) {
      Thread.sleep(100);
    }

    assertFalse("the import finished", LocalModelWork.importing());
    assertFalse("nothing is left running", LocalModelWork.busy());
    assertTrue(
        "it reports the verified import: " + LocalModelWork.status(),
        LocalModelWork.status().contains("Imported and verified. Tap Load to activate locally."));
    assertTrue("the model is where the app looks for it", LocalModelWork.imported(context()));
    // And what was moved into place is still the real model, not a half-written one.
    ModelFile.verify(model);
  }
}
