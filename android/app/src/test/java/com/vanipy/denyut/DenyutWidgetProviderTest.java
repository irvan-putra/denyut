package com.vanipy.denyut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAppWidgetManager;

/**
 * The two callbacks the system calls on the widget provider, called the way the system calls them.
 *
 * <p>They were the last class kept out of the coverage measurement, on the argument that a widget
 * id only exists once a launcher binds the widget. That is true of the binding, not of the
 * callbacks: the system hands the provider an AppWidgetManager and a widget id, and both are
 * reachable here - a real manager, a widget the shadow created, the id the manager reports for this
 * provider. What this proves is the callback body itself: the ids it is given, the options it
 * reads, the views it pushes back. The drawing inside buildViews is already covered by
 * WidgetRenderTest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DenyutWidgetProviderTest {

  private static Application app() {
    return RuntimeEnvironment.getApplication();
  }

  @Test
  public void onUpdatePushesTheWidgetForEveryIdItIsGiven() {
    AppWidgetManager manager = AppWidgetManager.getInstance(app());
    ShadowAppWidgetManager shadow = shadowOf(manager);
    int id = shadow.createWidget(DenyutWidgetProvider.class, R.layout.widget_denyut);
    int[] ids = manager.getAppWidgetIds(new ComponentName(app(), DenyutWidgetProvider.class));
    assertEquals("the manager reports the widget the system created", 1, ids.length);
    assertEquals("and reports it by the id the system gave it", id, ids[0]);

    new DenyutWidgetProvider().onUpdate(app(), manager, ids);

    View drawn = shadow.getViewFor(id);
    assertNotNull("the callback pushed views for the widget", drawn);
    TextView reminder = drawn.findViewById(R.id.widget_reminder);
    assertNotNull("the reminder line is part of what it pushed", reminder);
    assertTrue("and it says something: " + reminder.getText(), reminder.getText().length() > 0);
  }

  @Test
  public void onUpdateWithNoWidgetsDrawsNothing() {
    AppWidgetManager manager = AppWidgetManager.getInstance(app());

    new DenyutWidgetProvider().onUpdate(app(), manager, new int[0]);

    assertEquals(
        "no widget was created, so none was updated",
        0,
        manager.getAppWidgetIds(new ComponentName(app(), DenyutWidgetProvider.class)).length);
  }

  @Test
  public void updateAllWithNoWidgetsDrawsNothing() {
    AppWidgetManager manager = AppWidgetManager.getInstance(app());
    ComponentName provider = new ComponentName(app(), DenyutWidgetProvider.class);
    assertEquals("no widget is registered", 0, manager.getAppWidgetIds(provider).length);

    DenyutWidgetProvider.updateAll(app());

    assertEquals(
        "and there is still nothing to update", 0, manager.getAppWidgetIds(provider).length);
  }

  @Test
  public void updateAllRefreshesEveryWidgetTheLauncherRegistered() {
    // updateAll is the path a data change takes to the home screen, and until now every test called
    // it with nothing registered: the loop body - the only part that draws - never ran.
    AppWidgetManager manager = AppWidgetManager.getInstance(app());
    ShadowAppWidgetManager shadow = shadowOf(manager);
    int id = shadow.createWidget(DenyutWidgetProvider.class, R.layout.widget_denyut);

    DenyutWidgetProvider.updateAll(app());

    View drawn = shadow.getViewFor(id);
    assertNotNull("updateAll found the registered widget and pushed views for it", drawn);
    TextView reminder = drawn.findViewById(R.id.widget_reminder);
    assertNotNull("the reminder line is part of what it pushed", reminder);
    assertTrue("and it says something: " + reminder.getText(), reminder.getText().length() > 0);
  }

  @Test
  public void oneOpenNoteReadsAsOneNote() throws Exception {
    writeStore(1);

    View drawn = apply(DenyutWidgetProvider.buildViews(app(), true, false, true));

    String due = text(drawn, R.id.widget_reminder_due).toString();
    assertTrue("one note is singular, not \"1 notes\": " + due, due.endsWith("1 note"));
  }

  @Test
  public void moreThanNineHundredNinetyNineNotesReadAs999Plus() throws Exception {
    writeStore(1000);

    View drawn = apply(DenyutWidgetProvider.buildViews(app(), false, true, false));

    assertEquals("999+", text(drawn, R.id.widget_reminder).toString());
    assertEquals("notes", text(drawn, R.id.widget_reminder_due).toString());
  }

  private static void writeStore(int notes) throws Exception {
    DemoMode.set(app(), false);
    File store = new File(app().getFilesDir(), "store");
    assertTrue(store.isDirectory() || store.mkdirs());
    org.json.JSONArray open = new org.json.JSONArray();
    for (int i = 0; i < notes; i++) open.put("note " + i);
    org.json.JSONObject perAccount =
        new org.json.JSONObject().put("open", open).put("archived", new org.json.JSONArray());
    java.nio.file.Files.write(
        new File(store, "notes.json").toPath(),
        new org.json.JSONObject()
            .put("owner@test", perAccount)
            .toString()
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private static View apply(android.widget.RemoteViews views) {
    return views.apply(app(), new android.widget.FrameLayout(app()));
  }

  private static CharSequence text(View root, int id) {
    TextView found = root.findViewById(id);
    assertNotNull("the widget has the text view " + id, found);
    return found.getText();
  }

  @Test
  public void onAppWidgetOptionsChangedRedrawsWithTheOptionsItWasHanded() {
    AppWidgetManager manager = AppWidgetManager.getInstance(app());
    ShadowAppWidgetManager shadow = shadowOf(manager);
    int id = shadow.createWidget(DenyutWidgetProvider.class, R.layout.widget_denyut);
    Bundle options = new Bundle();
    options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 400);
    options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 400);

    new DenyutWidgetProvider().onAppWidgetOptionsChanged(app(), manager, id, options);

    View drawn = shadow.getViewFor(id);
    assertNotNull("the options change redrew the widget", drawn);
    assertNotNull("with the reminder line in it", drawn.findViewById(R.id.widget_reminder));
  }
}
