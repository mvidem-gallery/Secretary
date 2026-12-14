# Classifier training package (spec 02, sections 1-7 and 9), be-0012

## Choices the spec left open (for review)
- Dedup keeps the winner's `duplicates`; the newer `posted_at` wins inside every priority level, not only manual.
- Calibration is on when the cleaned dataset has >= 300 records; `ensemble=False`, so the regression is fit on all of
  train.
- Cross-validation mode: every manual record is scored by a model (C search and calibration included) that did not see
  it; the final model is then fit on all records.
- `precision_noise` is 0 when nothing is removed, because the contract requires a number.
- `metrics.json` lists top errors without texts; texts are only in `report.md`.
- The embedding cache is `data/embeddings_cache.sqlite` next to the models directory. Its model column also holds the
  ONNX file size, so a quantized model does not reuse vectors.
- The export extra is `optimum[onnxruntime]` (it brings `onnx`, which INT8 quantization needs).
- `alpha = 1 / C` is passed where scikit-learn has it (1.10+ deprecates `C`).

## Known limits
- Spec 4.8 compares with the active model on the current validation data. In cross-validation mode (fewer than 50
  recent manual labels) the active model has seen most of those records, so its recall is optimistic and can block a
  new model. Implemented as written.
- Never run with the real e5 model (workers have no network in the shell): `export_onnx.py` downloads, the
  `OnnxEmbedder` file-loading branch and the spec 9 limit (< 5 min, < 1.5 GB on a CX23) are unverified.
- `server/.gitignore` covers `server/` only. `--out models/` run from the repository root is not ignored (root
  `.gitignore` belongs to ops); `server/README.md` says to run from `server/`.
