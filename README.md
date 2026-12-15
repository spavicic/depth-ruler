# DepthRuler

Live object measurement on Android using ARCore (visual-inertial tracking + Depth API).

**Status:** Stage 1 skeleton — tap-to-measure lines and areas with a live rubber band.
Building blocks for stages 2–3 (raw depth → point cloud → upright bounding box) are in place and unit-tested, not yet wired into the UI.

## Why ARCore

A single camera has no metric scale. ARCore fuses camera and IMU (VIO/SLAM) into a metric world frame
(metres, +Y up against gravity), so any two anchored points give a real-world distance.
The Depth API works without a ToF sensor (depth-from-motion) and uses one when present.

## Architecture

```
MainActivity            permission → ARCore install → Session lifecycle
ar/ArRenderer           GLSurfaceView loop: session.update() → background → controller
ar/BackgroundRenderer   camera image (OES texture) as full-screen quad
ar/MeasureController    anchors, centre-reticle hit test, projection → MeasureUiState (StateFlow)
ar/ArSessionConfig      planes H+V, DepthMode.AUTOMATIC (depth hit-tests + raw depth)
ar/RawDepth             raw depth + confidence → world-space points
ar/Recordings           MP4 dataset store (record / playback / share)
measure/Geometry        distance, segment lengths, Newell polygon area
measure/BoxFitter       gravity-aligned OBB (convex hull + min-area rectangle, trimmed outliers)
ui/MeasureScreen        Compose UI; ui/MeasureOverlay draws points/lines/labels on a Canvas
```

Rendering is plain GLES 2.0 for the camera only; all measurement graphics are a Compose `Canvas`
drawn over the GL view using projected view-pixel coordinates. No 3D engine dependency.

## Build

- Android Studio (current stable), JDK 17+
- An [ARCore-supported device](https://developers.google.com/ar/devices) (USB debugging); the emulator works only with a virtual scene
- `./gradlew testDebugUnitTest` runs the geometry tests on the JVM
- Versions live in `gradle/libs.versions.toml` — use the AGP Upgrade Assistant to move to the latest AGP/Gradle

## Usage

Move the phone slowly until the reticle turns blue, aim at the first point, press **+**, move to the next point.
**Line** sums segments; **Area** closes the ring and shows area + perimeter.

## Recording & playback

**● Rec** records the live session (camera video + IMU + ARCore metadata) to an MP4 dataset;
**Recordings → Play** replays it through the same tracking/depth/measurement pipeline, so algorithm
changes can be tested on identical data. Files (~40 MB/min) live in
`Android/data/io.github.spavicic.depthruler/files/recordings/` (USB) or can be sent via **Share**.

## Offline evaluation

`tools/objectron_eval/` runs the same box-fit algorithm on Google's Objectron AR sessions and
reports L/W/H errors against annotated 3D boxes. See its README.

## Roadmap

1. **Tap-to-measure** *(done)* — lines, polygon area, live distance, range readout
2. **Depth** — confidence-filtered raw depth overlay; snap points to depth edges; temporal smoothing of anchors
3. **Object dimensions (L×W×H, live)**
   - segmentation mask (MediaPipe / LiteRT, e.g. YOLO-seg) on the CPU camera image
   - mask × raw depth (`RawDepth.worldPoints` with ROI) → object point cloud
   - remove support plane (ARCore plane under the object, or RANSAC)
   - `BoxFitter.fitUpright` → upright box: trimmed-quantile outlier rejection + min-area footprint rectangle *(done)*
   - accumulate across frames (voxel grid) and median-filter dimensions
4. **Export** — measurements as GeoJSON/CSV, screenshots with overlay

## Accuracy notes

Rule of thumb for phone ARCore: ~±1–2 cm at 0.5–2 m, degrading with range. Accuracy drops on
textureless, reflective or dark surfaces and after fast motion. For engineering-grade results use a
scale reference (ArUco marker) or a LiDAR/ToF device.

## References

- ARCore Depth: https://developers.google.com/ar/develop/java/depth/developer-guide
- Raw Depth: https://developers.google.com/ar/develop/java/depth/raw-depth
- Hit testing: https://developers.google.com/ar/develop/java/hit-test/developer-guide
- SceneView (Compose 3D/AR, if 3D rendering is needed later): https://github.com/sceneview/sceneview

## Install

Latest APK: https://github.com/spavicic/depth-ruler/releases/download/latest-debug/depth-ruler.apk

## License

Apache License 2.0 — see [LICENSE](LICENSE).
