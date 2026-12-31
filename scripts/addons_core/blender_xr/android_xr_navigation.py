# SPDX-License-Identifier: GPL-3.0-or-later
"""Pure-Python room-scale grab-the-air navigation math for Android XR.

Inspired by the single-hand and two-hand ("grab-the-air") navigation ergonomics
in MARUI-PlugIn/BlenderXR (https://github.com/MARUI-PlugIn/BlenderXR,
`vr_widget_navi`, GPL-3.0-or-later), re-implemented without `bpy` dependencies
so it runs identically inside Blender 5.3 Android XR and in host unit tests.
"""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Tuple

Vec3 = Tuple[float, float, float]


@dataclass(frozen=True)
class GrabNavigationDelta:
    """World-space transform delta to apply to the XR viewer/stage origin.

    - `translation`: (dx, dy, dz) world offset in metres.
    - `yaw_radians`: horizontal rotation about the Z-up axis around `pivot`.
    - `scale_factor`: uniform scale multiplier clamped to [min_scale, max_scale].
    - `pivot`: world-space midpoint around which yaw/scale are applied.
    """

    translation: Vec3
    yaw_radians: float
    scale_factor: float
    pivot: Vec3


def _sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def _midpoint(a: Vec3, b: Vec3) -> Vec3:
    return ((a[0] + b[0]) * 0.5, (a[1] + b[1]) * 0.5, (a[2] + b[2]) * 0.5)


def _norm(v: Vec3) -> float:
    return math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])


def _clamp(value: float, low: float, high: float) -> float:
    return max(low, min(high, value))


def _wrap_angle(radians: float) -> float:
    while radians > math.pi:
        radians -= 2.0 * math.pi
    while radians < -math.pi:
        radians += 2.0 * math.pi
    return radians


def compute_single_hand_grab_delta(
    start_pos: Vec3,
    current_pos: Vec3,
    start_yaw: float = 0.0,
    current_yaw: float = 0.0,
    enable_yaw: bool = False,
) -> GrabNavigationDelta:
    """Compute a grab-the-air delta from a single hand or controller.

    Dragging the hand forward pulls the world forward relative to the user,
    so the viewer moves opposite to the hand displacement (`start - current`).
    """
    translation = _sub(start_pos, current_pos)
    yaw_delta = _wrap_angle(start_yaw - current_yaw) if enable_yaw else 0.0
    return GrabNavigationDelta(
        translation=translation,
        yaw_radians=yaw_delta,
        scale_factor=1.0,
        pivot=current_pos,
    )


def compute_two_hand_grab_delta(
    left_start: Vec3,
    right_start: Vec3,
    left_current: Vec3,
    right_current: Vec3,
    current_world_scale: float = 1.0,
    min_scale: float = 0.05,
    max_scale: float = 20.0,
    min_span: float = 0.03,
) -> GrabNavigationDelta:
    """Compute bimanual grab-the-air translation, yaw, and clamped scale.

    Matches MARUI BlenderXR's two-hand world navigation model:
    - Midpoint shift translates the viewer (`start_mid - current_mid`).
    - Horizontal angle change between hands orbits around the current midpoint.
    - Ratio of current hand separation to starting separation scales the scene
      between tabletop miniature (`min_scale`) and architectural room-scale
      (`max_scale`), guarded against degenerate near-zero hand spans.
    """
    start_mid = _midpoint(left_start, right_start)
    current_mid = _midpoint(left_current, right_current)
    translation = _sub(start_mid, current_mid)

    start_vec = _sub(right_start, left_start)
    current_vec = _sub(right_current, left_current)
    start_span = _norm(start_vec)
    current_span = _norm(current_vec)

    if start_span < min_span or current_span < min_span:
        return GrabNavigationDelta(
            translation=translation,
            yaw_radians=0.0,
            scale_factor=1.0,
            pivot=current_mid,
        )

    # Guard horizontal yaw separately so vertical stacked hands do not spin wildly.
    start_xy = math.hypot(start_vec[0], start_vec[1])
    current_xy = math.hypot(current_vec[0], current_vec[1])
    if start_xy >= min_span and current_xy >= min_span:
        start_angle = math.atan2(start_vec[1], start_vec[0])
        current_angle = math.atan2(current_vec[1], current_vec[0])
        yaw_radians = _wrap_angle(start_angle - current_angle)
    else:
        yaw_radians = 0.0

    safe_world_scale = max(current_world_scale, 1e-6)
    raw_factor = start_span / current_span
    desired_world_scale = _clamp(safe_world_scale * raw_factor, min_scale, max_scale)
    clamped_factor = desired_world_scale / safe_world_scale

    return GrabNavigationDelta(
        translation=translation,
        yaw_radians=yaw_radians,
        scale_factor=clamped_factor,
        pivot=current_mid,
    )
