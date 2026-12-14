# Prompt 0003: Add the notification classifier training package
Status: done
Branch: feat/notification-classifier-training-package
Opened: 2026-12-14

## Original prompt
Implement task 2 - training: read 02-training.md and process it. (Plan approved: "ok, so execute the plan".)

## Plan
Python training package in `server/` (pyproject, Python 3.11+), owned by Backend; part 3's server joins the same project and imports `notifilter_ml.features.build_text`.
1. schema.py, features.py (build_text exactly per spec 2.1), data.py (JSONL/SQLite load, validation, dedup with label priority, duplicate weighting, 80/20 time split, CV fallback).
2. embed.py (e5-small via ONNX Runtime + tokenizers, L2, batch 32, sqlite cache) and scripts/export_onnx.py (ready HF ONNX first, torch export fallback).
3. train.py (C search by PR-AUC, sigmoid calibration from 300 records, threshold in [0.02, 0.30] at recall of at least 0.98), evaluate.py (section 4.7 metrics, rules baseline, top-20 errors, report.md), registry.py (models/UTC-version/, active.txt, publication criteria).
4. cli.py (train, evaluate, inspect); offline tests with a fake embedder and about 100 synthetic records.
architect-ops: .gitignore for server/models/, server/assets/, embedding caches, *.jsonl exports, server/.venv/.
Out of scope: nightly retrain and POST /v1/train (part 3), v2 one-hot and app features.

## Summary
Adds `server/notifilter_ml`, the Python training package for the notification classifier (spec part 2): JSONL and SQLite loading and cleaning, a time split with a cross-validation fallback, e5-small ONNX embeddings with a disk cache, logistic regression with C search and calibration, an automatic removal threshold at 98% recall, metrics with a rules baseline and report.md, a model registry with the publication criteria, the train, evaluate and inspect commands, and `scripts/export_onnx.py`. Tests run offline on synthetic data. Training files, models and exports are git-ignored.
