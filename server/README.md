# notifilter-ml

Training of the notification classifier. Run the commands from `server/`: models, caches and databases made here
are git-ignored, the same folders elsewhere in the repository are not.

```
python -m pip install -e .[dev]
python scripts/export_onnx.py                # once, on a PC: embedding model into assets/e5-small/
python -m notifilter_ml.cli inspect --input data/export.jsonl
python -m notifilter_ml.cli train --input data/export.jsonl --out models/ [--manual-only] [--no-publish]
python -m notifilter_ml.cli evaluate --model models/<version> --input data/export.jsonl
python -m notifilter_ml.cli export-mobile --model models/<version> --out data/model.zip
python -m pytest tests -q
```

- `--input` takes a JSONL export from the phone or the server's SQLite database (table `labels`).
- A model becomes active (`models/active.txt`) only when recall of important is at least 0.98, there are at least 200
  manual labels and it is not worse than the active one. Otherwise it stays as a candidate.
- `models/<version>/report.md` lists the worst mistakes with their texts. Do not share it.
- The server must build model input with `notifilter_ml.features.build_text` and embed it with
  `notifilter_ml.embed.OnnxEmbedder`.

## The model for the phone

`export-mobile` needs the `mobile` extra of `pyproject.toml` (installed like `dev`). It writes one zip to import into
the app:

- `encoder.onnx`: e5-small quantized to INT8, standard ONNX operators only. It takes `input_ids` and `attention_mask`
  [1, tokens] and returns the mean-pooled, L2-normalised `embedding` [1, 384].
- `tokenizer.json`: the tokenizer of training. The app has its own implementation (`XlmRobertaTokenizer`).
- `classifier.json`: weights, bias, calibration, threshold and metrics. With `f = dot(weights, embedding) + bias`,
  `p_important = 1 / (1 + exp(a*f + b))`, or `1 / (1 + exp(-f))` when `calibration` is null. Removed when
  `p_important <= threshold`.
- `golden.json`: 20 synthetic notifications with their text, token ids, embedding and score. The app checks them on
  import.

After `export_onnx.py`, run `python scripts/tokenizer_cases.py` and then the app's unit tests: they compare the app's
tokenizer with `tokenizers` on the real `tokenizer.json`, and skip that comparison while the file is missing.

`golden_max_score_change` and `golden_decisions_changed` in the output show what quantization changed.
