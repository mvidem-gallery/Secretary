"""`python -m notifilter_ml.cli train|evaluate|inspect|export-mobile` (spec 6). Prints numbers, never notification texts."""

import argparse
import json
import sqlite3
import sys
from pathlib import Path

from . import registry
from .data import clean, load
from .embed import DEFAULT_ASSETS, CachedEmbedder, Embedder, OnnxEmbedder
from .evaluate import evaluate_scores, rules_baseline
from .features import TEXT_BUILDER_VERSION, build_text
from .mobile import EncoderBuilder, OnnxEncoderBuilder, export_mobile
from .train import train

TOP_APPS = 10


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="python -m notifilter_ml.cli")
    commands = parser.add_subparsers(dest="command", required=True)
    training = commands.add_parser("train", help="train, save and (if good enough) publish a model")
    training.add_argument("--input", required=True, help="JSONL export or SQLite database")
    training.add_argument("--out", required=True, help="models directory")
    training.add_argument("--manual-only", action="store_true", help="train on manual labels only")
    training.add_argument("--no-publish", action="store_true", help="save as a candidate only")
    evaluation = commands.add_parser("evaluate", help="measure a saved model on a dataset")
    evaluation.add_argument("--model", required=True, help="model directory, models/<version>")
    evaluation.add_argument("--input", required=True)
    inspection = commands.add_parser("inspect", help="dataset statistics")
    inspection.add_argument("--input", required=True)
    export = commands.add_parser("export-mobile", help="one zip with the model, to import into the app")
    export.add_argument("--model", required=True, help="model directory, models/<version>")
    export.add_argument("--out", required=True, help="zip file to write")
    export.add_argument("--assets", default=str(DEFAULT_ASSETS), help="folder made by scripts/export_onnx.py")
    return parser


def _cached(embedder: Embedder | None, models_dir: Path) -> CachedEmbedder:
    """The cache sits next to the models directory: data/embeddings_cache.sqlite."""
    cache = models_dir.resolve().parent / "data" / "embeddings_cache.sqlite"
    return CachedEmbedder(embedder or OnnxEmbedder(), cache)


def _print(value: dict) -> None:
    print(json.dumps(value, indent=2, ensure_ascii=False))


def _train(args, embedder: Embedder | None) -> None:
    loaded = load(args.input)
    rows = clean(loaded.rows, manual_only=args.manual_only)
    embedder = _cached(embedder, Path(args.out))
    result = train(rows, embedder, invalid=loaded.invalid)
    version = registry.save(result, args.out, embedder)
    reasons = registry.rejection_reasons(result, args.out, embedder)
    published = not reasons and not args.no_publish
    if published:
        registry.activate(args.out, version)
    if args.no_publish:
        reasons.append("--no-publish")
    _print(
        {
            "model_version": version,
            "published": published,
            "not_published_because": reasons,
            "active_model": registry.active_version(args.out),
            **result.metrics,
        }
    )


def _evaluate(args, embedder: Embedder | None) -> None:
    model_dir = Path(args.model).resolve()
    model, meta = registry.load_model(model_dir)
    if meta["text_builder"] != TEXT_BUILDER_VERSION:
        raise ValueError(f"model uses text builder {meta['text_builder']}, this code has {TEXT_BUILDER_VERSION}")
    loaded = load(args.input)
    rows = clean(loaded.rows)
    manual = rows[rows["label_source"] == "manual"]
    used = manual if len(manual) else rows
    if not len(used):
        raise ValueError("no valid records in the input")
    embedder = _cached(embedder, model_dir.parent)
    if meta["embedding_model"] != embedder.model_name:
        raise ValueError(f"model was trained on {meta['embedding_model']}, not {embedder.model_name}")
    records = used.to_dict("records")
    p = model.predict_proba(embedder.encode([build_text(r) for r in records]))[:, 1]
    y = used["label"].to_numpy(dtype=int)
    _print(
        {
            "model_version": meta["model_version"],
            "threshold": meta["threshold"],
            "evaluated_on": "manual labels" if len(manual) else "all labels",
            "records": len(used),
            "invalid": loaded.invalid,
            "model": evaluate_scores(y, p, meta["threshold"]),
            "rules": rules_baseline(y, [r["rule_decision"] for r in records]),
        }
    )


def _inspect(args) -> None:
    loaded = load(args.input)
    rows = clean(loaded.rows)
    _print(
        {
            "records": len(loaded.rows),
            "invalid": loaded.invalid,
            "after_dedup": len(rows),
            "labels": {"important": int((rows["label"] == 1).sum()), "noise": int((rows["label"] == 0).sum())},
            "label_sources": {k: int(v) for k, v in rows["label_source"].value_counts().items()},
            "top_apps": {k: int(v) for k, v in rows["app"].value_counts().head(TOP_APPS).items()},
        }
    )


def _export_mobile(args, embedder: Embedder | None, encoder: EncoderBuilder | None) -> None:
    if encoder is None:
        encoder, embedder = OnnxEncoderBuilder(args.assets), embedder or OnnxEmbedder(args.assets)
    _print(export_mobile(args.model, args.out, encoder=encoder, embedder=embedder))


def main(
    argv: list[str] | None = None, *, embedder: Embedder | None = None, encoder: EncoderBuilder | None = None
) -> int:
    """`embedder` and `encoder` replace the ONNX model in tests."""
    args = _parser().parse_args(argv)
    try:
        if args.command == "train":
            _train(args, embedder)
        elif args.command == "evaluate":
            _evaluate(args, embedder)
        elif args.command == "export-mobile":
            _export_mobile(args, embedder, encoder)
        else:
            _inspect(args)
    except (OSError, ValueError, sqlite3.Error) as error:
        print(f"error: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
