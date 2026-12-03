# Voice wake: x86_64 debug libraries

`src/debug/jniLibs/x86_64` contains the four unmodified Android x86_64 libraries from the official [sherpa-onnx v1.12.30 release](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.12.30), extracted from `jni/x86_64/` in `sherpa-onnx-1.12.30.aar`.

AAR SHA-256: `0a44f3aa516c31eb74cef0ea6bbacf76095434bf6c89be728226c7ecf550232f`.

The libraries are kept together with the ONNX Runtime 1.23.2 shipped by that AAR. Licenses and notices are under `src/debug/assets/third_party/voicewake-x86_64/`. The existing native libraries under `src/main` and the release ABI list are unchanged.
