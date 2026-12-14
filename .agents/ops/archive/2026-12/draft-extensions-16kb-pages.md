# ONNX Runtime Extensions is not 16 KB page aligned

## Problem
`onnxruntime-extensions-android` 0.13.0 (latest on Maven Central, published 2024-10) ships `libortextensions.so` and
`libonnxruntime_extensions4j_jni.so` with 4 KB LOAD alignment, on arm64-v8a and x86_64. ONNX Runtime 1.32.0 itself is
16 KB aligned. The app targets SDK 37. On a device or emulator image with 16 KB pages these two libraries may fail to
load or run only in Android's compatibility mode, and Google Play rejects such uploads. Not tried on a device here.
Lint reports `Aligned16KB` as a warning, so builds and tests stay green. Upstream:
https://github.com/microsoft/onnxruntime-extensions/issues/950

## Proposal
Keep 0.13.0 for the sideloaded prototype. Test inference on the target phone and an x86_64 emulator with 4 KB pages.
Before any Play release, or if the target phone uses 16 KB pages: build the extensions AAR from source with 16 KB
linker flags, or tokenize in Kotlin and drop the extensions dependency (changes the exported model).

## Impact
No change now. The later options touch the build (ops) or the classifier and model export (backend).

## Status
resolved

## Decision
Architect flagged ops-0004; ops-0005 drops the extensions dependency and the tokenizer moves to Kotlin (Backend).
All native libraries in the ops-0005 debug and release APKs have 16 KB LOAD alignment.
