# Third-party notices

Revu (previously named Rivu) is licensed GPL-3.0-or-later. See `LICENSE`.

| Dependency | Pinned version | License / source |
|---|---|---|
| NewPipe Extractor | v0.27.1 | GPL-3.0-or-later; https://github.com/TeamNewPipe/NewPipeExtractor/tree/v0.27.1 |
| TeamNewPipe nanojson (transitive) | e9d656ddb49a412a5a0a5d5ef20ca7ef09549996 | MIT; https://github.com/TeamNewPipe/nanojson |
| AndroidX Compose, Lifecycle, Core, Activity | see Gradle catalog | Apache-2.0; https://android.googlesource.com/platform/frameworks/support/ |
| AndroidX Media3 | 1.6.1 | Apache-2.0; https://github.com/androidx/media |
| AndroidX WorkManager | 2.10.1 | Apache-2.0; https://developer.android.com/jetpack/androidx/releases/work |
| ONNX Runtime Android | 1.24.3 | MIT; https://github.com/microsoft/onnxruntime |
| llama.cpp, included in `libbekko.so` | pinned by `native/build.sh` | MIT; https://github.com/ggml-org/llama.cpp |
| Coil | 2.7.0 | Apache-2.0; https://github.com/coil-kt/coil |
| OkHttp | 4.12.0 | Apache-2.0; https://github.com/square/okhttp |
| Kotlin and coroutines | see Gradle catalog / resolved dependencies | Apache-2.0; https://github.com/JetBrains/kotlin |
| Material icons (core dependency plus 23 selected, unmodified source files) | 1.7.8 | Apache-2.0; https://github.com/google/material-design-icons |

NewPipe Extractor also depends on jsoup (MIT), Rhino (MPL-2.0), protobuf (BSD-3-Clause), and jsr305 (BSD-style). The exact resolved dependency graph can be reproduced with `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`.

Keep these notices and the project’s corresponding source available when distributing binaries. Review dependency licenses and F-Droid scanning results before public distribution. Revu's own logo and UI source are included under the project license.

YouTube is a trademark of Google LLC. NewPipe is an independent project by Team NewPipe/NewPipe e.V. Revu is not affiliated with either project or Google.

Selected Material icon source provenance is recorded in `material-icons-provenance.txt`; original copyright headers are retained. The Apache 2.0 license text is in `licenses/Apache-2.0.txt`.
