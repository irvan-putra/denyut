package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The local model is gated off, and what it refuses before it would ever touch weights. */
public class LocalGemmaTest {

  @Test
  public void theModelStartsUnloaded() {
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void loadingIsRefusedWhileActivationIsUnderReview() {
    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () -> LocalGemma.load("/tmp/model.litertlm", "/tmp/cache"));
    assertTrue(thrown.getMessage().contains("gated"));
    assertEquals("unloaded", LocalGemma.status());
  }

  @Test
  public void aRequestLargerThanTheTrialLimitIsRefused() {
    char[] chars = new char[1501];
    java.util.Arrays.fill(chars, 'x');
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
  public void unloadingAnUnloadedModelIsHarmless() {
    LocalGemma.unload();
    assertEquals("unloaded", LocalGemma.status());
  }
}
