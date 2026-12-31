# Android XR Stability Fixes (`5.3.1-xr1`)

This fork targets Android XR headsets/pucks (such as the **XREAL Aura**, Android 14 / `axros_xr-user`, freeform Home Space panels) based on `Wanderson-Magalhaes/blender_for_android` (`741f7f7`).

All C++ changes are strictly guarded under `#ifdef __ANDROID__` so desktop builds remain unchanged.

## Root Causes & Fixes

1. **First-launch ANR from synchronous runtime extraction**
   - *Cause:* `BlenderActivity.onCreate()` unpacked the ~62 MiB `blender_runtime.zip` synchronously on the main UI thread before calling `super.onCreate()`.
   - *Fix:* Extracted runtime unpacking and XR detection into `BlenderRuntimeExtractor.java` (with canonical-path zip-slip protection and progress callbacks), and added a lightweight `BlenderBootstrapActivity.java` launcher that runs extraction off the UI thread before launching `BlenderActivity`. Updated `package.sh` to compile all Java sources under `app/src/main/java`.

2. **Focus stealing and immersive-mode conflict in Android XR panels**
   - *Cause:* `BlenderActivity.onCreate()` unconditionally launched the system `MANAGE_EXTERNAL_STORAGE` Settings screen and applied sticky-immersive fullscreen flags, triggering `APP_CMD_TERM_WINDOW` mid-Vulkan init and fighting Home Space freeform panels.
   - *Fix:* Guarded `enterImmersive()`, `onWindowFocusChanged()`, and `requestAllFilesAccess()` with `BlenderRuntimeExtractor.isAndroidXrOrFreeform(...)`. On XR/freeform devices, sticky-immersive flags and the automatic Settings redirect are skipped (a logcat note is emitted for `MANAGE_EXTERNAL_STORAGE`).

3. **Freeform resize recreating `NativeActivity` (double `android_main`)**
   - *Cause:* `AndroidManifest.xml` omitted `smallestScreenSize` from `configChanges` and fixed `android:screenOrientation="user"` without `<layout>` bounds.
   - *Fix:* Bumped version to `5030102` / `5.3.1-xr1` in `AndroidManifest.xml` and `app/build.gradle`, routed `MAIN`/`LAUNCHER` and `.blend` `VIEW`/`EDIT` filters to `BlenderBootstrapActivity`, added `smallestScreenSize` + `android:resizeableActivity="true"` + `<layout defaultWidth="1280dp" defaultHeight="800dp" minWidth="640dp" minHeight="420dp" />` to both activities, and removed `android:screenOrientation="user"` from `BlenderActivity`.

4. **Background / surface-less busy loop in `GHOST_AndroidMain.cc`**
   - *Cause:* After initial launch, `android_main()` polled with `timeout = 0` and called `WM_main_loop_body(g_context)` even after `APP_CMD_PAUSE`, `APP_CMD_STOP`, or `APP_CMD_TERM_WINDOW`, starving the XR compositor.
   - *Fix:* Tracked `g_has_window` and `g_app_active` across `APP_CMD_START`, `APP_CMD_RESUME`, `APP_CMD_PAUSE`, `APP_CMD_STOP`, `APP_CMD_INIT_WINDOW` (checking `app->window != nullptr` and warning on zero-sized surfaces), and `APP_CMD_TERM_WINDOW`. Both `timeout` and `WM_main_loop_body()` are now gated on `(g_context != nullptr) && g_has_window && g_app_active`.

5. **`ANativeWindow` use-after-free & infinite Vulkan waits in `GHOST_ContextVK.cc`**
   - *Cause:* `GHOST_ContextVK` stored raw `ANativeWindow*` pointers without `ANativeWindow_acquire`/`release`, did not defer surface creation on `0x0` surfaces, and called `vkWaitForFences` / `vkAcquireNextImageKHR` with `UINT64_MAX` (plus an unbounded `VK_ERROR_OUT_OF_DATE_KHR` loop).
   - *Fix:* Acquired/released `native_window_` and a separate `surface_native_window_` across the constructor, `initializeDrawingContext()`, `setAndroidNativeWindow()`, `applyAndroidSurfaceChange()`, and `~GHOST_ContextVK()` (releasing after `vkDestroySurfaceKHR`). Deferred surface creation when width or height `<= 0`. On Android, bounded `vkWaitForFences` to 500 ms and `vkAcquireNextImageKHR` to 100 ms (max 2 out-of-date retries), skipping the frame safely via `swapchain_acquire_skipped_` in `swapBufferRelease()`, flagging `android_surface_dirty_` on `VK_ERROR_SURFACE_LOST_KHR`, and clearing `swapchain_` (without `destroySwapchain()` / `frame_data_.clear()`) on `VK_ERROR_DEVICE_LOST`.

6. **Triple-buffered `MAILBOX` contention & `frame_data_` overflow on Android XR**
   - *Cause:* Devices with >= 6 GiB RAM selected `VK_PRESENT_MODE_MAILBOX_KHR`, allocating an extra full-screen swapchain image and contending with spatial compositing. On XREAL Aura (`SXR2330P` / Adreno / 16 GiB RAM), `MAILBOX` also returned `acquired=7` swapchain images, exceeding `frame_data_.reserve(6)`.
   - *Fix:* Added `GHOST_android_is_xr_device()` (override: `debug.blender.xr`) and `GHOST_android_prefer_fifo_present()` (override: `debug.blender.force_fifo`) in `GHOST_AndroidMemoryTier.hh`, switched `selectPresentMode()` to use `GHOST_android_prefer_fifo_present()`, reserved `16` slots in `frame_data_` on Android, and grew `frame_data_` capacity dynamically in `recreateSwapchain()` if `actual_image_count > frame_data_.capacity()`.

## Verified XREAL Aura A/B Test Results (2026-12-31)

Tested on **XREAL Aura** (`axrpuck`, Android 14 / SDK 34, `SXR2330P` / Adreno, 16 GiB RAM) using the `5.3.1-xr1` Java-repackaged APK:

| Test | Runtime Overrides | Swapchain | Result |
| --- | --- | --- | --- |
| **Test A** | `debug.blender.lowmem=1`, `debug.blender.renderdiv=1` | `VK_PRESENT_MODE_FIFO_KHR` (`requested=3 acquired=4 min=3`) | **Pass:** Crisp `1704×1065` Home Space panel, `~14.8%` CPU (`630M` RES), touch tap/swipe worked, `userpref.blend` saved, **0 ANRs / 0 crashes**. |
| **Test C** | `debug.blender.lowmem=0`, `debug.blender.renderdiv=1` | `VK_PRESENT_MODE_MAILBOX_KHR` (`requested=4 acquired=6`, then `requested=5 acquired=7 min=5`) | **ANR in 8s (`2026-12-31 09:30:20`):** Identical stack to `2026-12-30 20:23:27`: `GHOST_ContextVK::swapBufferRelease -> vulkan::driver::QueuePresentKHR -> android::BufferQueueProducer::queueBuffer -> android::Fence::waitForever`. |

Note: `debug.blender.lowmem` and `debug.blender.renderdiv` are non-persistent until `libblender.so` is rebuilt with these C++ fixes.

## Rebuilding via GitHub Actions or Linux / WSL2

These fixes include native C++ changes under `intern/ghost/intern/` that require a Linux/WSL2 Android NDK build:

- **GitHub Actions:** Run the manual workflow **Build Android APK** (`.github/workflows/android-apk.yml`) with `profile: lite` (fits on `ubuntu-latest` after disk cleanup) or `profile: full` (use a self-hosted / large runner with >= 90 GB free disk).
- **Local Linux / WSL2:**

```bash
python3 build_files/android/build.py full --repackage
```

Refer to `ANDROID_BUILD_GUIDE.md` for NDK/SDK/dependency setup. Note that the legacy unused copy at `build_files/android/java/org/blender/blender/BlenderActivity.java` was intentionally left untouched; `package.sh` and `app/build.gradle` build from `build_files/android/apk/app/src/main/java/`.

## Device Diagnostics & Runtime Overrides (Once Aura Is Online)

Capture crashes, ANRs, and Vulkan logs:

```bash
adb logcat -b crash -v time
adb logcat -s blender blender-surface blender-swapchain AndroidRuntime DEBUG
```

Optional runtime overrides (no rebuild required):

- Force FIFO present mode (or disable for A/B testing):
  ```bash
  adb shell setprop debug.blender.force_fifo 1
  ```
- Force XR or low-memory tier heuristics (`renderdiv=2` + FIFO):
  ```bash
  adb shell setprop debug.blender.xr 1
  adb shell setprop debug.blender.lowmem 1
  ```
- Pass extra Blender flags via `blender_args.txt`:
  ```bash
  adb shell "echo --debug-gpu-force-workarounds > /sdcard/Android/data/org.blender.blender/files/blender_args.txt"
  ```
- If Qualcomm Adreno proprietary Vulkan driver issues persist even with `--debug-gpu-force-workarounds`, testing with an alternative Mesa Turnip ICD (where supported by the port/device) is the next diagnostic step.
- Note: On Android XR freeform mode, `MANAGE_EXTERNAL_STORAGE` is no longer auto-opened at launch; grant it manually in Android Settings if opening `.blend` files outside app storage.
