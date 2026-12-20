package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The licence text is one long string; the notice screen shows it a page at a time. */
public class NoticePagesSplitTest {

  @Test
  public void anEmptyTextIsOneEmptyPage() {
    assertEquals(Arrays.asList(""), NoticePages.splitText("", 100));
  }

  @Test
  public void aZeroPageSizeIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> NoticePages.splitText("text", 0));
  }

  @Test
  public void textShorterThanAPageIsOnePage() {
    assertEquals(Arrays.asList("short"), NoticePages.splitText("short", 100));
  }

  @Test
  public void aPageEndsOnTheLastLineBreakThatFits() {
    String text = "line one\nline two\nline three";
    List<String> pages = NoticePages.splitText(text, 18);
    assertEquals("line one\nline two\n", pages.get(0));
    assertEquals("line three", pages.get(1));
  }

  @Test
  public void aPageWithNoLineBreakIsCutAtThePageSize() {
    List<String> pages = NoticePages.splitText("abcdefghij", 4);
    assertEquals(Arrays.asList("abcd", "efgh", "ij"), pages);
  }

  @Test
  public void aCutBetweenTheHalvesOfAPairLeavesThePairWhole() {
    String text = "abc\uD83D\uDE00def";
    List<String> pages = NoticePages.splitText(text, 4);
    assertTrue("the surrogate pair stays in one page", pages.get(0).equals("abc"));
    assertEquals("\uD83D\uDE00def", pages.get(1));
  }

  @Test
  public void aPageSizeThatWouldProduceNothingFallsBackToTheFullPage() {
    List<String> pages = NoticePages.splitText("\nabc", 1);
    assertEquals("\n", pages.get(0));
    assertEquals("a", pages.get(1));
  }

  @Test
  public void theStreamIsReadWholeAndSplitTheSameWay() throws Exception {
    byte[] body = "one\ntwo\nthree".getBytes(StandardCharsets.UTF_8);
    List<String> pages = NoticePages.read(new ByteArrayInputStream(body), 4);
    assertEquals("one\n", pages.get(0));
    assertEquals("two\n", pages.get(1));
    assertEquals("three", pages.get(2));
  }
}
