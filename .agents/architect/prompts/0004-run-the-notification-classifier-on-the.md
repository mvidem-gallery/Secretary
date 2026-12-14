# Prompt 0004: Run the notification classifier on the phone
Status: done
Branch: feat/run-notification-classifier-on-phone
Opened: 2026-12-14

## Original prompt
Change the workflow: collect 1000 notifications, train the model on a laptop, then the phone runs inference itself so filtering works without internet. Tasks 1 and 2 are done; task 3 (server) is not used. Set the app up for this. (Approved with "yes", adding: the human must annotate (label) the dataset.)

## Workflow
1. The phone collects notifications.
2. The human labels them by hand on the labeling screen, up to 1000 manual labels.
3. The human exports the labeled JSONL.
4. On the laptop: `notifilter_ml.cli train`, then `export-mobile` produces one model zip.
5. The human imports the zip in the app; doubtful notifications are classified on the phone, offline.

## Plan
1. Target 1000 (backend + frontend): dataset target and milestone 350 -> 1000 with a new one-time flag; labeling target 1000; existing labels kept; Done screen text explains the laptop export step.
2. Laptop export (backend, Python): `export-mobile --model models/<ver> --out <zip>`: INT8 e5-small ONNX with the tokenizer in the graph (onnxruntime-extensions) where possible, classifier JSON (weights, bias, sigmoid calibration a/b, threshold, version, metrics), golden files (texts, build_text output, embeddings, p_important).
3. On-device classifier (backend, Android): OnDeviceClassifier in place of RemoteClassifier for rule-unsure notifications; lazy load off the main thread; any error = no model; Kotlin buildText with a parity test on a shared fixture; embedding and score parity within 1e-3. Fallback tokenizer: pure Kotlin from tokenizer.json, chosen by the parity test.
4. Model screen (frontend): Settings > Модель: import (file picker, copy to private storage, validate), version/date/recall, threshold slider defaulting to the model's, use-model switch, delete; home card "Модель активна"; server settings and label sync hidden, code kept.
5. Build (architect-ops): onnxruntime-android (+ extensions) dependencies, ProGuard rules, release build green.
Out of scope: the server (03-server.md).

## Summary
The classifier now runs on the phone, offline. The dataset and labeling target is 1000 with its own milestone notification. On the laptop, `notifilter_ml.cli export-mobile` packs a trained model into one zip (INT8 e5-small encoder with standard ONNX ops, tokenizer.json, classifier.json, golden cases). The app imports it in Settings > Модель and asks it only when the rules are not sure; any model failure leaves the rules' decision. Kotlin buildText and the XLM-R tokenizer are checked against shared Python fixtures. ONNX Runtime is in the build; the release APK is arm64-only with compressed native libraries (16.4 MB). Server settings and label sync are hidden. Not verified: the real e5 model end to end, and ONNX Runtime on a device.
