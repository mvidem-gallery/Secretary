# Corrections

Writer: architect-ops only.

## C-0001: the extensions library was not about 90 MB of the APK
Kind: request
Owner: architect
Target: .agents/architect/reviews.yaml (ops-0004 notes)
Status: open
What is wrong / what is true: removing onnxruntime-extensions-android shrank the release APK from 96.8 MB to
84.2 MB (12.6 MB). Most of the size is ONNX Runtime itself: `libonnxruntime.so` is 36.3 MB on arm64-v8a and 45.0 MB
on x86_64, stored uncompressed. The 16 KB alignment reason for dropping extensions holds.
