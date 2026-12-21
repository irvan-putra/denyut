package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Calendar;
import java.util.List;
import org.junit.Test;

/** The made-up content demo mode shows, and the next 17:30 it counts down to. */
public class DemoDataTest {

  private static long at(int hour, int minute) {
    Calendar cal = Calendar.getInstance();
    cal.set(2026, Calendar.DECEMBER, 20, hour, minute, 0);
    cal.set(Calendar.MILLISECOND, 0);
    return cal.getTimeInMillis();
  }

  @Test
  public void theDemoHasSixInventedNotesAndOneReminder() {
    List<String> notes = DemoData.notes();
    assertEquals(6, notes.size());
    assertEquals("Ideas for the weekend photo walk", notes.get(0));
    assertEquals("Leave for the meetup", DemoData.reminderText());
  }

  @Test
  public void theReminderIsDueTodayBeforeHalfPastFive() {
    long now = at(9, 0);
    Calendar due = Calendar.getInstance();
    due.setTimeInMillis(DemoData.reminderDueMs(now));
    assertEquals(17, due.get(Calendar.HOUR_OF_DAY));
    assertEquals(30, due.get(Calendar.MINUTE));
    assertEquals(0, due.get(Calendar.SECOND));
    assertTrue(due.getTimeInMillis() > now);
    // Against the day of `now`, not the day of the real clock. This compared with
    // Calendar.getInstance() and so only passed while the machine's date happened to be the
    // hard-coded 2026-12-20: it failed at 00:04Z on 21 December having passed at 23:47Z, which is
    // a verdict that changes with the hour. The sibling test below already does it this way.
    Calendar today = Calendar.getInstance();
    today.setTimeInMillis(now);
    assertEquals(today.get(Calendar.DAY_OF_YEAR), due.get(Calendar.DAY_OF_YEAR));
  }

  @Test
  public void theReminderRollsToTomorrowOnceHalfPastFiveHasPassed() {
    long now = at(18, 0);
    Calendar due = Calendar.getInstance();
    due.setTimeInMillis(DemoData.reminderDueMs(now));
    assertTrue(due.getTimeInMillis() > now);
    Calendar today = Calendar.getInstance();
    today.setTimeInMillis(now);
    assertEquals(today.get(Calendar.DAY_OF_YEAR) + 1, due.get(Calendar.DAY_OF_YEAR));
  }
}
