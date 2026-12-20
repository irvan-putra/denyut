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
 * The load the app never runs anywhere else: a real model file, the real engine, one real answer.
 *
 * <p>Everything about the file comes in as an instrumentation argument - its path, its size and its
 * SHA-256 - so nothing here trusts a number copied from a page. The job fetches the file, hashes
 * what it got, and hands those numbers over; the test refuses the file if they disagree.
 */
@RunWith(AndroidJUnit4.class)
public class ModelLoadTest {

  private static String argument(String name) {
    return InstrumentationRegistry.getArguments().getString(name);
  }

  @Test
  public void aRealModelFileLoadsAndAnswersOneQuestion() throws Exception {
    String path = argument("modelFile");
    String size = argument("modelBytes");
    String sha = argument("modelSha256");
    Assume.assumeTrue("no model file was handed to this run", path != null && !path.isEmpty());
    File model = new File(path);
    assertTrue("the model file is there: " + path, model.isFile());
    assertEquals("the file is the size the job measured", Long.parseLong(size), model.length());

    ModelFile.verify(model, model.length(), sha);

    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    File cache = new File(context.getCacheDir(), "model-load-test");
    long started = System.currentTimeMillis();
    LocalGemma.loadVerified(
        model,
        cache,
        file -> ModelFile.verify(file, file.length(), sha),
        () -> LocalGemma.LitertEngine.forModel(model, cache));
    long loaded = System.currentTimeMillis();
    try {
      assertEquals("ready", LocalGemma.status());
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
      LocalGemma.unload();
    }
    assertEquals("unloaded", LocalGemma.status());
  }
}
