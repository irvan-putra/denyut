package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The paging rule on its own: no page before the first, and none past the last. */
public class NoticePagerTest {

  @Test
  public void aSinglePageHasNeitherPreviousNorNext() {
    NoticePager pager = new NoticePager(1);
    assertEquals(1, pager.count());
    assertEquals(0, pager.index());
    assertFalse(pager.hasPrevious());
    assertFalse(pager.hasNext());
    pager.next();
    pager.previous();
    assertEquals("staying put leaves the page alone", 0, pager.index());
  }

  @Test
  public void walkingForwardStopsAtTheLastPage() {
    NoticePager pager = new NoticePager(3);
    assertTrue(pager.hasNext());
    pager.next();
    assertEquals(1, pager.index());
    pager.next();
    assertEquals(2, pager.index());
    assertFalse(pager.hasNext());
    pager.next();
    assertEquals("no page past the last", 2, pager.index());
  }

  @Test
  public void walkingBackStopsAtTheFirstPage() {
    NoticePager pager = new NoticePager(3);
    pager.next();
    assertTrue(pager.hasPrevious());
    pager.previous();
    assertEquals(0, pager.index());
    assertFalse(pager.hasPrevious());
    pager.previous();
    assertEquals("no page before the first", 0, pager.index());
  }

  @Test
  public void aPagerNeedsAPage() {
    IllegalArgumentException thrown =
        assertThrows(IllegalArgumentException.class, () -> new NoticePager(0));
    assertTrue(thrown.getMessage().contains("at least one page"));
  }
}
