package com.vanipy.denyut;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;
import java.util.List;

public class MainActivity extends Activity {
  private final Handler handler = new Handler();
  private TextView statusView;
  private LocalModelControls localControls;
  private boolean noticesLoading;
  private Thread noticesWorker;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    PythonBridge.start(this);

    LinearLayout layout = new LinearLayout(this);
    layout.setOrientation(LinearLayout.VERTICAL);
    statusView = new TextView(this);
    Button startBtn = new Button(this);
    startBtn.setText("Start bot");
    Button stopBtn = new Button(this);
    stopBtn.setText("Stop bot");
    Button selftestBtn = new Button(this);
    selftestBtn.setText("Run self-test");
    layout.addView(statusView);
    layout.addView(startBtn);
    layout.addView(stopBtn);
    layout.addView(selftestBtn);
    Button demoBtn = new Button(this);
    demoBtn.setText(
        DemoMode.isOn(this)
            ? "Widget demo data: ON (made-up) - tap to switch back"
            : "Widget demo data: OFF - tap to show made-up data");
    demoBtn.setOnClickListener(
        v -> {
          DemoMode.set(this, !DemoMode.isOn(this));
          demoBtn.setText(
              DemoMode.isOn(this)
                  ? "Widget demo data: ON (made-up) - tap to switch back"
                  : "Widget demo data: OFF - tap to show made-up data");
        });
    layout.addView(demoBtn);
    localControls = new LocalModelControls(this, layout);
    Button noticesBtn = new Button(this);
    noticesBtn.setText("Third-party licenses and notices");
    noticesBtn.setOnClickListener(v -> showThirdPartyNotices());
    layout.addView(noticesBtn);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(layout);
    setContentView(scroll);

    startBtn.setOnClickListener(
        v -> startBot(new Intent(this, BotService.class), Build.VERSION.SDK_INT));
    stopBtn.setOnClickListener(v -> stopService(new Intent(this, BotService.class)));

    // CI/test hook, DEBUG BUILDS ONLY: launching with --ez autostart_bot
    // true starts the bot immediately, through the exact code path of
    // the Start button. The app starts its own service while foreground
    // (same uid), which adb shell's am start-foreground-service cannot
    // do for a non-exported service on API 34+. The BuildConfig.DEBUG
    // gate keeps release builds from honoring the extra: an external
    // app must never be able to start the assistant via this launcher.
    if (honours(BuildConfig.DEBUG, getIntent(), "autostart_bot")) {
      startBot(new Intent(this, BotService.class), Build.VERSION.SDK_INT);
    }
    // Same DEBUG-only gate: --ez autosetup_bot true asks the running
    // bot to configure a throwaway relay account and print its
    // securejoin invite to logcat, so CI can drive a real setup +
    // chat round trip. Ignored by release builds like autostart_bot.
    if (honours(BuildConfig.DEBUG, getIntent(), "autosetup_bot")) {
      new Thread(() -> ciAutosetup(90)).start();
    }
    selftestBtn.setOnClickListener(
        v -> {
          try {
            statusView.setText(PythonBridge.call("bootstrap", "selftest"));
          } catch (Exception e) {
            statusView.setText("Self-test failed: " + e);
          }
        });

    handler.post(
        new Runnable() {
          @Override
          public void run() {
            try {
              statusView.setText("Status: " + PythonBridge.call("android_bot", "status"));
            } catch (Exception e) {
              statusView.setText("Status: unavailable (" + e + ")");
            }
            handler.postDelayed(this, 2000);
          }
        });
  }

  private void showThirdPartyNotices() {
    if (noticesLoading) return;
    noticesLoading = true;
    AlertDialog loading =
        new AlertDialog.Builder(this)
            .setTitle("Third-party licenses and notices")
            .setMessage("Loading bundled notices...")
            .setCancelable(false)
            .create();
    loading.show();
    noticesWorker =
        new Thread(
            () -> {
              final List<String> loadedPages =
                  readNotices(() -> getAssets().open("third_party_notices.txt"));
              runOnUiThread(() -> showLoadedNoticesIfStillHere(loading, loadedPages));
            },
            "denyut-license-notices");
    noticesWorker.start();
  }

  /**
   * Waits for the notices worker to finish, so a test decides when the answer was posted instead of
   * racing the worker and hoping.
   *
   * <p>Without this the answer's own probe was covered in some runs and not in others on the same
   * code: whether the worker got to post before the test let go of the looper was luck, and a
   * measurement that is sometimes missing cannot gate anything.
   */
  void awaitNoticesWorker(long millis) throws InterruptedException {
    Thread worker = noticesWorker;
    if (worker != null) worker.join(millis);
  }

  /**
   * The notices answer, on the UI thread, and only if the screen is still here to show it.
   *
   * <p>It returns whether the answer was shown, which is also how a test reaches the answer a
   * closing screen drops: the guard used to sit inside a runnable nothing could call.
   */
  boolean showLoadedNoticesIfStillHere(AlertDialog loading, List<String> pages) {
    noticesLoading = false;
    if (isFinishing()) return false;
    loading.dismiss();
    showLoadedNotices(pages);
    return true;
  }

  /**
   * Starting the bot at an SDK the caller names, so both sides of the API 26 split can be tested: a
   * foreground start is required from 26, a plain one before it.
   */
  void startBot(Intent intent, int sdk) {
    if (sdk >= 26) {
      startInForeground(intent);
    } else {
      startService(intent);
    }
  }

  /** The API 26 call on its own, annotated so lint can see the level the branch guarantees. */
  @TargetApi(26)
  private void startInForeground(Intent intent) {
    startForegroundService(intent);
  }

  /**
   * Whether a launcher extra is honoured. Never in a release build, whatever the intent carries: an
   * external app must not be able to start the assistant through these hooks.
   */
  static boolean honours(boolean debugBuild, Intent intent, String extra) {
    return debugBuild && intent.getBooleanExtra(extra, false);
  }

  /** The bundled notices, or null when this build cannot read them. */
  static List<String> readNotices(NoticesSource source) {
    try {
      return NoticePages.read(source.open(), 5000);
    } catch (Exception ignored) {
      return null;
    }
  }

  /**
   * The CI-only wait for the bot to come up, then the setup call. Package-private and counted so a
   * test can watch it give up in a second rather than ninety.
   */
  void ciAutosetup(int attempts) {
    try {
      for (int i = 0; i < attempts && !PythonBridge.started(); i++) {
        Thread.sleep(1000);
      }
      PythonBridge.call("android_bot", "ci_autosetup");
    } catch (Exception ignored) {
    }
  }

  /** Where the notice text comes from. Production opens the bundled asset. */
  interface NoticesSource {
    InputStream open() throws Exception;
  }

  /** What to show once the notices are read: the pager, or the reason there is none. */
  void showLoadedNotices(List<String> pages) {
    if (pages == null || pages.isEmpty()) {
      new AlertDialog.Builder(this)
          .setTitle("Third-party licenses and notices")
          .setMessage("Notices are unavailable in this build.")
          .setPositiveButton("Close", null)
          .show();
      return;
    }
    showNoticePage(pages);
  }

  // Package-private so the pager can be driven from a test with a short page list: the real
  // notices are one 2 MB asset of a few hundred pages, and clicking through all of them proves
  // nothing the three-page walk below does not.
  void showNoticePage(List<String> pages) {
    final NoticePager pager = new NoticePager(pages.size());
    TextView pageNumber = new TextView(this);
    TextView text = new TextView(this);
    text.setTextSize(13);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    text.setPadding(pad, pad, pad, pad);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(text);
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.addView(pageNumber);
    content.addView(
        scroll,
        new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (int) (420 * getResources().getDisplayMetrics().density)));

    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("Third-party licenses and notices")
            .setView(content)
            .setNeutralButton("Previous", null)
            .setNegativeButton("Next", null)
            .setPositiveButton("Close", null)
            .create();
    dialog.setOnShowListener(
        ignored -> {
          dialog
              .getButton(AlertDialog.BUTTON_NEUTRAL)
              .setOnClickListener(
                  v -> {
                    pager.previous();
                    renderNoticePage(pages, pager, pageNumber, text, scroll, dialog);
                  });
          dialog
              .getButton(AlertDialog.BUTTON_NEGATIVE)
              .setOnClickListener(
                  v -> {
                    pager.next();
                    renderNoticePage(pages, pager, pageNumber, text, scroll, dialog);
                  });
          renderNoticePage(pages, pager, pageNumber, text, scroll, dialog);
        });
    dialog.show();
  }

  private void renderNoticePage(
      List<String> pages,
      NoticePager pager,
      TextView pageNumber,
      TextView text,
      ScrollView scroll,
      AlertDialog dialog) {
    pageNumber.setText("Page " + (pager.index() + 1) + " of " + pager.count());
    text.setText(pages.get(pager.index()));
    scroll.scrollTo(0, 0);
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(pager.hasPrevious());
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(pager.hasNext());
  }

  @Override
  protected void onStart() {
    super.onStart();
    localControls.attach();
  }

  @Override
  protected void onStop() {
    localControls.detach();
    super.onStop();
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == LocalModelControls.PICK_MODEL
        && result == RESULT_OK
        && data != null
        && data.getData() != null) {
      LocalModelWork.importSelected(this, data.getData());
    }
  }
}
