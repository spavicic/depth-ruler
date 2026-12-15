# Objectron evaluation of the box fit

Measures how well `BoxFitter` (Python twin: `boxfit.py`) recovers L/W/H from **real AR session
point clouds**, using Google's [Objectron](https://github.com/google-research-datasets/Objectron)
dataset: short object-centric videos with AR metadata (camera poses, sparse feature points,
planes) and manually annotated 3D boxes.

```bash
cd tools/objectron_eval
python -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
python objectron_eval.py --categories cereal_box book --count 20
```

Only `geometry.pbdata` + annotation files are downloaded (no videos, typically a few MB per
sequence), cached in `.objectron_cache/`. Results go to `objectron_results.csv` plus a summary.

Pipeline per annotated object:

1. accumulate the session's feature points (deduplicated by id; world frame, +Y up)
2. **ideal segmentation**: keep points inside the GT box grown by 10 % + 3 cm
3. drop the support plane (highest horizontal AR plane under the object, +1 cm clearance)
4. `fit_upright` → compare L/W/H with ground truth; boxes tilted > 15° are skipped

Step 2 uses ground truth deliberately, so the numbers isolate point quality + fitting from
segmentation — an upper bound for the full app pipeline.

Caveats: Objectron was captured mostly with ARKit (iPhone) — sparse feature points, not ARCore
raw depth. Textureless faces get few points, so expect larger errors there than with dense depth.

`pytest` runs parity tests against the Kotlin `BoxFitterTest` cases and an end-to-end test on a
synthetic sequence written with the real Objectron protobuf schema.

Objectron data is licensed under C-UDA-1.0 and is not stored in this repository.
