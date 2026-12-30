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

6. **Triple-buffered `MAILBOX` contention on Android XR**
   - *Cause:* Devices with >= 6 GiB RAM selected `VK_PRESENT_MODE_MAILBOX_KHR`, allocating an extra full-screen swapchain image and contending with spatial compositing.
   - *Fix:* Added `GHOST_android_is_xr_device()` (override: `debug.blender.xr`) and `GHOST_android_prefer_fifo_present()` (override: `debug.blender.force_fifo`) in `GHOST_AndroidMemoryTier.hh`, and switched `selectPresentMode()` to use `GHOST_android_prefer_fifo_present()`.

## Rebuilding on Linux / WSL2

These fixes include native C++ changes under `intern/ghost/intern/` that require a Linux/WSL2 Android NDK build (they cannot be compiled into `libblender.so` on stock Windows without WSL2/Linux):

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
