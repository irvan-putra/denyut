package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** What the widget reads without starting Python: open notes, and the next pending reminder. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StoreSnapshotTest {

  private static File store() {
    Context context = RuntimeEnvironment.getApplication();
    File store = new File(context.getFilesDir(), "store");
    assertTrue(store.isDirectory() || store.mkdirs());
    return store;
  }

  private static void write(String name, String body) throws Exception {
    Files.write(new File(store(), name).toPath(), body.getBytes(StandardCharsets.UTF_8));
  }

  private static StoreSnapshot read() {
    return StoreSnapshot.read(RuntimeEnvironment.getApplication());
  }

  @Test
  public void withNoStoreAtAllThereAreNoNotesAndNoReminder() {
    StoreSnapshot snapshot = read();
    assertEquals(0, snapshot.openNotes);
    assertNull(snapshot.nextReminderText);
    assertEquals(Long.MAX_VALUE, snapshot.nextReminderDueMs);
  }

  @Test
  public void openNotesAreCountedAcrossAccounts() throws Exception {
    write(
        "notes.json",
        "{\"acc-1\":{\"open\":[\"a\",\"b\"]},\"acc-2\":{\"open\":[\"c\"]},\"acc-3\":{}}");
    assertEquals(3, read().openNotes);
  }

  @Test
  public void anAccountThatIsNotAnObjectIsSkippedRatherThanCrashingTheWidget() throws Exception {
    write("notes.json", "{\"acc-1\":\"not an object\",\"acc-2\":{\"open\":[\"a\"]}}");
    assertEquals(1, read().openNotes);
  }

  @Test
  public void theEarliestPendingReminderIsTheOneShown() throws Exception {
    write(
        "reminders.json",
        "{\"acc-1\":{\"pending\":["
            + "{\"text\":\"later\",\"due\":1893456000},"
            + "{\"text\":\"soon\",\"due\":1893450000}]}}");
    StoreSnapshot snapshot = read();
    assertEquals("soon", snapshot.nextReminderText);
    assertEquals(1893450000L * 1000L, snapshot.nextReminderDueMs);
  }

  @Test
  public void aLaterReminderAfterTheEarliestOneIsIgnored() throws Exception {
    write(
        "reminders.json",
        "{\"acc-1\":{\"pending\":["
            + "{\"text\":\"soon\",\"due\":1893450000},"
            + "{\"text\":\"later\",\"due\":1893456000}]}}");
    StoreSnapshot snapshot = read();
    assertEquals("soon", snapshot.nextReminderText);
  }

  @Test
  public void aReminderAlreadyInMillisecondsIsNotMultipliedAgain() throws Exception {
    write(
        "reminders.json", "{\"acc-1\":{\"pending\":[{\"text\":\"soon\",\"due\":1893450000000}]}}");
    assertEquals(1893450000000L, read().nextReminderDueMs);
  }

  @Test
  public void entriesWithoutAUsableDueTimeAreIgnored() throws Exception {
    write(
        "reminders.json",
        "{\"acc-1\":{\"pending\":[{\"text\":\"no due\"},{\"text\":\"due\",\"due\":1893450000}]},"
            + "\"acc-2\":\"not an object\","
            + "\"acc-3\":{\"pending\":[\"not an object\"]}}");
    assertEquals("due", read().nextReminderText);
  }

  @Test
  public void aStoreFileThatIsNotJsonLeavesTheWidgetWithNothing() throws Exception {
    write("notes.json", "not json at all");
    write("reminders.json", "{broken");
    StoreSnapshot snapshot = read();
    assertEquals(0, snapshot.openNotes);
    assertNull(snapshot.nextReminderText);
  }
}
