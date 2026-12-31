# Android XR Room-Scale Immersive Blender Roadmap

This repository (`AndroidXR-Blender-Immersive`, application ID `org.blender.blender.xr`, label **Blender XR**) builds on `AndroidXR-Blender-Enhanced` (`8218a2e`) to evolve Blender from a flat 2D floating panel into a **room-scale immersive Full Space OpenXR application** on Android XR headsets.

Note: `org.blender.blender.xr` installs side-by-side next to the flat panel app (`org.blender.blender`) while keeping the Java package namespace `org.blender.blender` so existing JNI symbols continue to resolve unchanged.

## Verified XREAL Aura OpenXR Capabilities (2026-12-31)

Queried directly from the connected **XREAL Aura** (`axrpuck`, Android 14 / SDK 34, `SXR2330P` / Adreno, 16 GiB RAM):

- `android.software.xr.api.openxr=65538`
- `android.software.xr.api.spatial=5`
- `android.hardware.xr.input.hand_tracking`
- `android.hardware.vulkan.version=4206592` (`level=1`, compute supported)
- `android.software.freeform_window_management`
- System OpenXR loader & broker:
  - `/system/lib64/libopenxr.google.so`
  - `/system/lib64/libopenxr_android.so`
  - `com.android.openxr.broker`
  - `/system/etc/openxr/1`
- Registered OpenXR runtime services observed: `com.hayeco.flipspaces` (Pocket XR), `com.miruxr.app` (MiruXR).

## Phase 1 — Implemented Here (`5.3.1-xr-immersive0`)

- **Full Space XR Manifest:** Declares `XR_ACTIVITY_START_MODE_FULL_SPACE_UNMANAGED`, `XR_BOUNDARY_TYPE_LARGE`, `IMMERSIVE_HMD`, `libopenxr.google.so`, `android.permission.HAND_TRACKING`, and `android.permission.SCENE_UNDERSTANDING_COARSE`.
- **Android Build Profile (`xr_immersive`):** Added `build_files/android/android_features_xr_immersive.cmake` (`WITH_XR_OPENXR=ON` on top of `lite`), wired `xr_immersive` into `build_files/android/build_apk.sh` and `.github/workflows/android-apk.yml`, and added `build_openxr_loader()` in `build_files/android/deps/build.sh` plus `platform_android.cmake` & `intern/ghost/CMakeLists.txt` (`XR_OS_ANDROID`, `XR_USE_PLATFORM_ANDROID`).
- **Native OpenXR Android Loader & Instance Init:** Updated `GHOST_Xr_openxr_includes.hh` and `GHOST_XrContext.cc` to call `xrInitializeLoaderKHR` with `XrLoaderInitInfoAndroidKHR`, chain `XrInstanceCreateInfoAndroidKHR`, require `XR_KHR_ANDROID_CREATE_INSTANCE_EXTENSION_NAME`, and opportunistically request `XR_EXT_HAND_TRACKING_EXTENSION_NAME` and `XR_ANDROID_PASSTHROUGH_CAMERA_STATE_EXTENSION_NAME`.

## Integrated Community XR Foundations

### 1. Mesh XR (`blender_xr` v0.8.5, GPL-3.0-or-later)
- **Sources:** [extensions.blender.org/add-ons/blender-xr](https://extensions.blender.org/add-ons/blender-xr/) / [dedzedofficial/Blender-XR](https://github.com/dedzedofficial/Blender-XR)
- **Bundled at:** `scripts/addons_core/blender_xr/` (SHA-256 verified against `5074c1672bb16df7d5a0a8dff7a59bba893d7dee85d9d750db97b870b78c2176`, with `LICENSE`, `README.md`, `icons/`, and `icons_src/NOTICE.md` preserved).
- **Android XR adaptations:**
  - Excluded the desktop SteamVR-only `wheels/openvr-2.12.1401-py3-none-any.whl` wheel (`steamvr_hand_bridge.py` already imports `openvr` lazily inside `main()`).
  - Updated `platform_support.py` and `blender_manifest.toml` to recognize `android-arm64` and `linux-arm64` so Mesh XR enables its VR workflows when `bpy.app.build_options.xr_openxr` is true on Android XR.
  - Because Mesh XR already provides hand-mounted radial menus, mesh/sculpt/UV/material/rigging/animation tools, picking, gizmos, and OpenXR session helpers targeting Blender 4.2–5.3, it serves as the primary spatial modeling UI layer for `Blender XR`.

### 2. MARUI-PlugIn/BlenderXR (GPL-3.0-or-later)
- **Source:** [github.com/MARUI-PlugIn/BlenderXR](https://github.com/MARUI-PlugIn/BlenderXR)
- **How it is used:** MARUI's repository is a legacy Blender 2.79/2.80 C++ fork built around Oculus SDK, SteamVR/OpenVR, and FOVE SDK hooks (`blender/source/blender/vr/`). Rather than compiling those discontinued 2.80 SDK hooks verbatim into Blender 5.3, we adapt its proven room-scale VR UX and widget architecture onto Blender 5.3's native OpenXR + Mesh XR stack:
  - **Ported now:** `scripts/addons_core/blender_xr/android_xr_navigation.py` implements MARUI `vr_widget_navi`'s pure-Python single-hand and two-hand ("grab-the-air") room-scale navigation math (midpoint translation, horizontal yaw around pivot, clamped miniature-to-architectural scaling, and degenerate-span guards).
  - **Next widget adaptations (Phases 3–4):** Mid-air Grease Pencil sketching (`vr_widget_annotate`), spatial measuring (`vr_widget_measure`), and floating tool widgets mapped onto OpenXR + `XR_EXT_hand_tracking` and Mesh XR's icon-first menus.

## Next Phases

### Phase 2 — Stereo OpenXR Vulkan Rendering
- Verify `GHOST_XrGraphicsBindingVulkan` on Android XR (`VK_KHR_external_memory_fd` / `VK_ANDROID_external_memory_android_hardware_buffer` swapchain import compatibility with Adreno / `SXR2330P`).
- Auto-start the Blender XR session cleanly on `APP_CMD_INIT_WINDOW` / `APP_CMD_RESUME` once the `XrInstance` is ready, with clean `XR_SESSION_STATE_STOPPING` / `LOSS_PENDING` handling.
- Ensure `XR_VIEW_CONFIGURATION_TYPE_PRIMARY_STEREO` renders at comfortable frame pacing with foveation/dynamic resolution options.

### Phase 3 — Room-Scale `STAGE` Space & Passthrough
- Prefer `XR_REFERENCE_SPACE_TYPE_STAGE` (falling back to `LOCAL_FLOOR` then `LOCAL`) so models sit anchored in physical room coordinates.
- Enable `XR_ENVIRONMENT_BLEND_MODE_ALPHA_BLEND` / `XR_ANDROID_PASSTHROUGH_CAMERA_STATE` / `XR_FB_PASSTHROUGH` toggle between full VR studio and mixed-reality passthrough workbench mode.
- Add world-scale grab/zoom (tabletop miniature <-> 1:1 room-scale architectural review).

### Phase 4 — Hand Tracking & Direct Manipulation
- Integrate `XR_EXT_hand_tracking` (26-joint skeleton per hand) into `GHOST_XrAction` / Blender XR actions.
- Pinch-to-select, two-hand world grab/rotate/scale, ray-casted gizmo dragging, and direct vertex/sculpt interactions.
- Support optional Bluetooth keyboard/mouse and controller profiles alongside hands.

### Phase 5 — Spatial Diegetic UI
- Replace full-screen 2D overlays with curved/detachable world-locked floating toolbars, Outliner, and Properties panels anchored near the non-dominant wrist or workbench plane.
- Keep quick toggles for passthrough, world scale, undo/redo, and save.

## Building

Run the GitHub Actions workflow **Build Android APK** with `profile: xr_immersive` (default), or on Linux/WSL2:

```bash
bash build_files/android/deps/build.sh openxr_loader   # after lite deps
bash build_files/android/build_apk.sh xr_immersive
```
