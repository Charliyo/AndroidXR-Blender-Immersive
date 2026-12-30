/* SPDX-FileCopyrightText: 2026 Blender Authors
 *
 * SPDX-License-Identifier: GPL-2.0-or-later */

package org.blender.blender;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight launcher activity that extracts the bundled Blender runtime on a
 * background thread before starting BlenderActivity (which loads libblender.so
 * and spins up the Vulkan native thread). Prevents first-launch ANRs on Android XR.
 */
public class BlenderBootstrapActivity extends Activity {

  private static final String TAG = "blender";

  private ExecutorService executor;
  private TextView statusView;
  private ProgressBar progressBar;
  private Intent pendingIntent;
  private volatile boolean destroyed = false;
  private volatile boolean launched = false;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    pendingIntent = getIntent();

    if (BlenderRuntimeExtractor.isExtracted(this)) {
      launchBlender();
      return;
    }

    buildUi();
    startExtraction();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    pendingIntent = intent;
    if (launched || BlenderRuntimeExtractor.isExtracted(this)) {
      launchBlender();
    }
  }

  private void buildUi() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setGravity(Gravity.CENTER);
    root.setBackgroundColor(Color.parseColor("#12161E"));
    int pad = dp(32);
    root.setPadding(pad, pad, pad, pad);

    TextView title = new TextView(this);
    title.setText("Preparing Blender 5.3 for Android XR");
    title.setTextColor(Color.WHITE);
    title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    title.setGravity(Gravity.CENTER);
    root.addView(title);

    statusView = new TextView(this);
    statusView.setText("Starting runtime extraction...");
    statusView.setTextColor(Color.parseColor("#B8C4D4"));
    statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
    statusView.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    statusLp.topMargin = dp(16);
    root.addView(statusView, statusLp);

    progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    progressBar.setIndeterminate(true);
    LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(360), dp(12));
    barLp.topMargin = dp(20);
    root.addView(progressBar, barLp);

    TextView subtitle = new TextView(this);
    subtitle.setText("First-run runtime extraction (runs off UI thread to prevent ANR)");
    subtitle.setTextColor(Color.parseColor("#7D8A9C"));
    subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
    subtitle.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    subLp.topMargin = dp(16);
    root.addView(subtitle, subLp);

    setContentView(root);
  }

  private void startExtraction() {
    executor = Executors.newSingleThreadExecutor();
    executor.execute(() -> {
      try {
        BlenderRuntimeExtractor.extractIfNeeded(getApplicationContext(),
            (filesExtracted, bytesExtracted) -> runOnUiThread(() -> {
              if (!destroyed && statusView != null) {
                long mib = bytesExtracted / (1024L * 1024L);
                statusView.setText(
                    "Extracted " + filesExtracted + " files (" + mib + " MiB)...");
              }
            }));
        runOnUiThread(() -> {
          if (!destroyed) {
            launchBlender();
          }
        });
      }
      catch (Exception ex) {
        Log.e(TAG, "Runtime extraction failed", ex);
        runOnUiThread(() -> {
          if (!destroyed) {
            if (progressBar != null) {
              progressBar.setIndeterminate(false);
              progressBar.setProgress(0);
            }
            if (statusView != null) {
              statusView.setTextColor(Color.parseColor("#FF8A80"));
              String msg = ex.getMessage();
              statusView.setText("Failed to prepare runtime: "
                  + (msg != null && !msg.isEmpty() ? msg : ex.getClass().getSimpleName()));
            }
          }
        });
      }
    });
  }

  private synchronized void launchBlender() {
    if (launched) {
      return;
    }
    launched = true;

    Intent src = pendingIntent != null ? pendingIntent : getIntent();
    Intent target = new Intent(this, BlenderActivity.class);
    if (src != null) {
      if (src.getAction() != null) {
        target.setAction(src.getAction());
      }
      if (src.getData() != null) {
        target.setDataAndType(src.getData(), src.getType());
      }
      if (src.getExtras() != null) {
        target.putExtras(src.getExtras());
      }
      target.setFlags(src.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION
          | src.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION
          | src.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
      if (src.getClipData() != null) {
        target.setClipData(src.getClipData());
      }
    }
    target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    startActivity(target);
    finish();
  }

  private int dp(int value) {
    return (int)TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    if (executor != null) {
      executor.shutdownNow();
      executor = null;
    }
    super.onDestroy();
  }
}
