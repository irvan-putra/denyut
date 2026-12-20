package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The app's own load, run against a real model file on a device.
 *
 * <p>The job fetches the artifact, measures what arrived, and hands over the path, the size and the
 * SHA-256. This test first checks that the app's constants are the ones that arrived - so a number
 * copied from a page fails here - then drives the same load the screen drives and asks for one
 * answer.
 */
@RunWith(AndroidJUnit4.class)
public class ModelLoadTest {

  private static String argument(String name) {
    return InstrumentationRegistry.getArguments().getString(name);
  }

  private static Context context() {
    return InstrumentationRegistry.getInstrumentation().getTargetContext();
  }

  private static File modelFile() {
    return new File(context().getFilesDir(), "local-model/gemma3-270m-it-q8.litertlm");
  }

  @Test
  public void theAppsConstantsAreTheFileThatWasFetched() {
    String size = argument("modelBytes");
    String sha = argument("modelSha256");
    Assume.assumeTrue("no model file was handed to this run", size != null && !size.isEmpty());

    assertEquals(
        "the app expects the size that arrived", ModelFile.EXPECTED_BYTES, Long.parseLong(size));
    assertEquals("the app expects the hash that arrived", ModelFile.EXPECTED_SHA256, sha);
  }

  @Test
  public void theAppsOwnLoadRunsAndAnswersOneQuestion() throws Exception {
    Assume.assumeTrue("no model file was handed to this run", argument("modelFile") != null);
    File model = modelFile();
    assertTrue("the job put the model where the app looks: " + model, model.isFile());

    long started = System.currentTimeMillis();
    LocalModelWork.load(context());
    for (int i = 0; i < 600 && !"ready".equals(LocalGemma.status()); i++) {
      Thread.sleep(100);
    }
    long loaded = System.currentTimeMillis();
    assertEquals("the model is ready", "ready", LocalGemma.status());
    try {
      String answer = LocalGemma.complete("Answer in one short sentence.", "What is two plus two?");
      long answered = System.currentTimeMillis();
      assertFalse("the model answered something", answer.trim().isEmpty());
      System.out.println(
          "MODEL_LOAD_MS="
              + (loaded - started)
              + " MODEL_ANSWER_MS="
              + (answered - loaded)
              + " ANSWER="
              + answer.trim());
    } finally {
      LocalModelWork.unload();
      for (int i = 0; i < 100 && !"unloaded".equals(LocalGemma.status()); i++) {
        Thread.sleep(100);
      }
    }
    assertEquals("unloaded", LocalGemma.status());
  }
}
