/* SPDX-FileCopyrightText: 2026 Blender Authors
 *
 * SPDX-License-Identifier: GPL-2.0-or-later */

package org.blender.blender;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Shared runtime extraction and Android XR detection helpers.
 *
 * Extracting the ~62 MB runtime zip on the main UI thread triggers ANR on
 * Android XR headsets and slower devices. Both BlenderBootstrapActivity and
 * BlenderActivity delegate here so extraction runs identically off-thread.
 */
public final class BlenderRuntimeExtractor {

  /* Must match GHOST_SystemPathsAndroid: <filesDir>/blender/<version>. */
  public static final String VERSION = "5.3";
  /* Fallback when payload predates package.sh emitting blender_runtime.rev. */
  public static final String RUNTIME_REVISION = "py313-ui1-net3-pip-assets1";
  public static final String RUNTIME_ZIP = "blender_runtime.zip";
  public static final String RUNTIME_REV = "blender_runtime.rev";

  private static final String TAG = "blender";
  private static final int BUFFER_SIZE = 65536;
  private static final int PROGRESS_ENTRY_INTERVAL = 50;

  public interface ProgressListener {
    void onProgress(int filesExtracted, long bytesExtracted);
  }

  private BlenderRuntimeExtractor() {}

  /** Revision of the packaged runtime: a hash of the archive, written by package.sh. */
  public static String runtimeRevision(Context context) {
    try (InputStream is = context.getAssets().open(RUNTIME_REV)) {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      byte[] chunk = new byte[64];
      int n;
      while ((n = is.read(chunk)) > 0) {
        buf.write(chunk, 0, n);
      }
      String rev = buf.toString("UTF-8").trim();
      if (!rev.isEmpty()) {
        return rev;
      }
    }
    catch (Exception ex) {
      /* Payload predates the revision file; fall back to the constant. */
    }
    return RUNTIME_REVISION;
  }

  public static File runtimeRoot(Context context) {
    return new File(context.getFilesDir(), "blender/" + VERSION);
  }

  public static File markerFile(Context context) {
    return new File(runtimeRoot(context), ".installed-" + VERSION + "-" + runtimeRevision(context));
  }

  public static boolean isExtracted(Context context) {
    return markerFile(context).exists();
  }

  /**
   * True when running on an Android XR device or in freeform/multi-window mode,
   * where sticky-immersive flags and unsolicited Settings launches steal focus
   * or fight the spatial window compositor.
   */
  public static boolean isAndroidXrOrFreeform(Context context, Activity activity) {
    if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      if (activity.isInMultiWindowMode()) {
        return true;
      }
    }
    PackageManager pm = context.getPackageManager();
    if (pm != null) {
      if (pm.hasSystemFeature("android.software.xr.api.spatial")
          || pm.hasSystemFeature("android.software.xr.api.openxr")
          || pm.hasSystemFeature("android.hardware.xr.input.hand_tracking"))
      {
        return true;
      }
    }
    return containsXrToken(Build.BRAND)
        || containsXrToken(Build.MODEL)
        || containsXrToken(Build.DEVICE);
  }

  private static boolean containsXrToken(String value) {
    return value != null && value.toLowerCase(Locale.US).contains("xr");
  }

  /**
   * Idempotently extracts blender_runtime.zip into <filesDir>/blender/<version>.
   * Safe to call from a background thread; callers must guard concurrent calls.
   */
  public static synchronized void extractIfNeeded(Context context, ProgressListener listener) {
    File marker = markerFile(context);
    if (marker.exists()) {
      return;
    }

    File root = runtimeRoot(context);
    root.mkdirs();

    /* Drop markers from earlier revisions so they do not pile up one per build. */
    File[] stale = root.listFiles((dir, name) -> name.startsWith(".installed-"));
    if (stale != null) {
      for (File old : stale) {
        old.delete();
      }
    }

    String canonicalRoot;
    try {
      canonicalRoot = root.getCanonicalPath() + File.separator;
    }
    catch (IOException ex) {
      throw new RuntimeException("Failed to resolve Blender runtime directory", ex);
    }

    int filesExtracted = 0;
    long bytesExtracted = 0L;

    try (InputStream is = context.getAssets().open(RUNTIME_ZIP, AssetManager.ACCESS_STREAMING);
         ZipInputStream zis = new ZipInputStream(is)) {
      ZipEntry entry;
      byte[] buf = new byte[BUFFER_SIZE];
      while ((entry = zis.getNextEntry()) != null) {
        File out = new File(root, entry.getName());
        String canonicalOut = out.getCanonicalPath();
        if (!canonicalOut.startsWith(canonicalRoot)
            && !canonicalOut.equals(root.getCanonicalPath()))
        {
          throw new SecurityException("Blocked zip path traversal entry: " + entry.getName());
        }

        if (entry.isDirectory()) {
          out.mkdirs();
          zis.closeEntry();
          continue;
        }

        File parent = out.getParentFile();
        if (parent != null) {
          parent.mkdirs();
        }
        try (OutputStream os = new FileOutputStream(out)) {
          int n;
          while ((n = zis.read(buf)) > 0) {
            os.write(buf, 0, n);
            bytesExtracted += n;
          }
        }
        zis.closeEntry();
        filesExtracted++;

        if (listener != null && (filesExtracted % PROGRESS_ENTRY_INTERVAL == 0)) {
          listener.onProgress(filesExtracted, bytesExtracted);
        }
      }

      if (listener != null) {
        listener.onProgress(filesExtracted, bytesExtracted);
      }
      marker.createNewFile();
      Log.i(TAG,
            "Extracted Blender runtime (" + filesExtracted + " files, "
                + (bytesExtracted / (1024L * 1024L)) + " MiB)");
    }
    catch (Exception ex) {
      throw new RuntimeException("Failed to extract Blender runtime", ex);
    }
  }
}
