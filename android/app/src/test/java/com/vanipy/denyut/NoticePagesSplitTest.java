package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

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
  public void aSurrogatePairAtThePageEdgeIsNotCutInHalf() {
    // One emoji is two chars. A page boundary between them would show a broken glyph, so the split
    // steps back one char - and with a page size of one, that leaves an empty page, which the
    // splitter then has to resolve rather than loop on.
    String emoji = "\uD83D\uDE00";
    List<String> pages = NoticePages.splitText(emoji, 1);
    assertEquals("the pair is split into its two halves, not dropped", 2, pages.size());
    assertEquals("the first page is the high half", emoji.substring(0, 1), pages.get(0));
    assertEquals("the second page is the low half", emoji.substring(1), pages.get(1));
  }

  @Test
  public void aHighSurrogateWithNoLowHalfAfterItIsNotTreatedAsAPair() {
    // The pair guard has two halves and this is the one that says no: a high surrogate at the edge
    // with an ordinary character after it is not a pair, so the page keeps its full length.
    String halfPair = "a\uD83Db";
    List<String> pages = NoticePages.splitText(halfPair, 2);
    assertEquals("a\uD83D", pages.get(0));
    assertEquals("b", pages.get(1));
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
    assertEquals("no text is lost", text, String.join("", pages));
    for (String page : pages) {
      assertFalse(
          "a page never ends on half a pair",
          Character.isHighSurrogate(page.charAt(page.length() - 1)));
    }
  }

  @Test
  public void aPageSizeThatWouldProduceNothingFallsBackToTheFullPage() {
    List<String> pages = NoticePages.splitText("\nabc", 1);
    assertEquals("\n", pages.get(0));
    assertEquals("a", pages.get(1));
  }

  @Test
  public void theStreamIsReadWholeAndSplitTheSameWay() throws Exception {
    String text = "one\ntwo\nthree";
    byte[] body = text.getBytes(StandardCharsets.UTF_8);
    List<String> pages = NoticePages.read(new ByteArrayInputStream(body), 8);
    assertEquals("one\ntwo\n", pages.get(0));
    assertEquals("three", pages.get(1));
    assertEquals(text, String.join("", pages));
  }
}
