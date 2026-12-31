# SPDX-FileCopyrightText: 2026 Blender Authors
#
# SPDX-License-Identifier: GPL-2.0-or-later
#
# XR_IMMERSIVE Android config — room-scale OpenXR build based on the lite profile.
# Enables WITH_XR_OPENXR while keeping heavy offline subsystems off so builds stay
# tractable on standard Linux runners and fast to iterate on Android XR headsets.

include(${CMAKE_CURRENT_LIST_DIR}/android_features_lite.cmake)

set(WITH_XR_OPENXR ON CACHE BOOL "" FORCE)
