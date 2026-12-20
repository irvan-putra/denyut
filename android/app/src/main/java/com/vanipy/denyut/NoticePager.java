package com.vanipy.denyut;

/**
 * Which page of the bundled notices is on screen. Kept out of the dialog so the paging rule - a
 * page change only where a page exists - is a plain object a test can walk end to end.
 */
final class NoticePager {
  private final int count;
  private int index;

  NoticePager(int count) {
    if (count < 1) throw new IllegalArgumentException("a pager needs at least one page");
    this.count = count;
  }

  int count() {
    return count;
  }

  int index() {
    return index;
  }

  boolean hasPrevious() {
    return index > 0;
  }

  boolean hasNext() {
    return index + 1 < count;
  }

  void previous() {
    if (hasPrevious()) index--;
  }

  void next() {
    if (hasNext()) index++;
  }
}
