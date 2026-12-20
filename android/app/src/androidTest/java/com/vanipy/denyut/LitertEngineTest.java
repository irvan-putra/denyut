package com.vanipy.denyut;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.Contents;
import com.google.ai.edge.litertlm.ConversationConfig;
import com.google.ai.edge.litertlm.EngineConfig;
import com.google.ai.edge.litertlm.ThinkingConfig;
import java.io.File;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The one class no JVM test can reach: LitertEngine builds LitertLM's Engine and calls its native
 * methods, which exist only on a device. It runs here, on the emulator, with a config that cannot
 * load, so what is proved is that the class runs and refuses rather than merely that it exists.
 */
@RunWith(AndroidJUnit4.class)
public class LitertEngineTest {

  private static File cache() {
    return InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
  }

  private static EngineConfig configFor(File model) throws Exception {
    return new EngineConfig(
        model.getCanonicalPath(),
        new Backend.CPU(2, null),
        null,
        null,
        1024,
        null,
        cache().getCanonicalPath());
  }

  @Test
  public void anEngineForAFileThatIsNotThereFailsToLoad() throws Exception {
    File missing = new File(cache(), "no-model-here.litertlm");
    LocalGemma.LitertEngine engine = new LocalGemma.LitertEngine(configFor(missing));

    // The app's own path: initialize closes the half-built engine and reports the failure.
    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, () -> LocalGemma.initialize(() -> engine));
    assertTrue(thrown.getMessage().contains("load failed"));
  }

  @Test
  public void sendingToAnEngineThatNeverLoadedIsRefused() throws Exception {
    File missing = new File(cache(), "no-model-here.litertlm");
    LocalGemma.LitertEngine engine = new LocalGemma.LitertEngine(configFor(missing));
    ConversationConfig conversation =
        new ConversationConfig(
            Contents.Companion.of("system"),
            Collections.emptyList(),
            Collections.emptyList(),
            null,
            false,
            null,
            Collections.emptyMap(),
            null,
            false,
            128,
            new ThinkingConfig(false));

    try {
      assertThrows(Throwable.class, () -> engine.send(conversation, "hello"));
    } finally {
      try {
        engine.close();
      } catch (RuntimeException alreadyClosed) {
        // Same as above: the engine never loaded, so closing it may complain.
      }
    }
  }
}
