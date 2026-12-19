# Rivu 0.6.2 · Optional AI Model Setup

Rivu 0.6.2 starts in Lite mode and offers four optional AI modes — **AI**, **AI Pro**, **Super AI**, and **Ultra AI** — every mode pairing a **Stage 1 text embedding encoder** with a **Stage 2 separate dedicated neural reranker** over text metadata only (title, creator, normalized tags/description/language hints). **Zero thumbnail, image, or vision AI models** are included or executed (`EmbeddingGemma 2`, `mmproj`, and `mtmd` were removed while keeping normal UI thumbnail display untouched).

When no model is installed or when hardware/power guardrails trigger, browsing falls back cleanly to the built-in multilingual lexical + behavior ranker. The `-PliteOnly=true` F-Droid-friendly build omits `libbekko.so` and `onnxruntime-android` completely.

Selecting a mode records the user's preference without starting an automatic download. Downloads require explicit approval in **Settings → Recommendations & AI**, displaying full package size, verified on-device size, remaining transfer size, temporary free space needed, per-file progress, pause/resume, SHA-256 verification, atomic rename into private `noBackupFilesDir`, and user-confirmed cleanup of retired legacy weights (`EmbeddingGemma 2`, `mmproj`, `DevQuasar` Qwen, E5).

| Mode | Package | Stage | Pinned repository & commit | Upstream file → Local name | Exact bytes | SHA-256 | License | Runtime |
| --- | ---: | --- | --- | --- | ---: | --- | --- | --- |
| **AI** | **167.21 MB** | Stage 1 | `hotchpotch/bekko-static-embedding-v1` @ `c18167b8f244c1bc6de21ce9b710bac8a29c4615` | `onnx/model_int8_dim128.onnx` → `bekko-static-model_int8_dim128.onnx` | 26,400,965 | `b848886b593c3b00e99815482ac1e963f93f194ed087390c2ee769d14206e1ab` | MIT | ONNX Runtime 1.24.3 |
| **AI** | *(incl.)* | Stage 1 Tok | `hotchpotch/bekko-static-embedding-v1` @ `c18167b8f244c1bc6de21ce9b710bac8a29c4615` | `tokenizer.json` → `bekko-static-tokenizer.json` | 5,104,874 | `308823060352e35bf9fff6b42ef343f31cc68fa800e284568cc44e9cc0f70a73` | MIT | `HfTokenizer` (WordPiece) |
| **AI** | *(incl.)* | Stage 2 | `cross-encoder/mmarco-mMiniLMv2-L12-H384-v1` @ `1427fd652930e4ba29e8149678df786c240d8825` | `onnx/model_qint8_arm64.onnx` → `mmarco-model_qint8_arm64.onnx` | 118,620,017 | `1825907d6c1a9001ff78124780bbde20a614a8c3df3b63409cf3c72c6fe5c8b4` | Apache-2.0 | ONNX Runtime 1.24.3 |
| **AI** | *(incl.)* | Stage 2 Tok | `cross-encoder/mmarco-mMiniLMv2-L12-H384-v1` @ `1427fd652930e4ba29e8149678df786c240d8825` | `tokenizer.json` → `mmarco-tokenizer.json` | 17,082,660 | `62c24cdc13d4c9952d63718d6c9fa4c287974249e16b7ade6d5a85e7bbb75626` | Apache-2.0 | `HfTokenizer` (Unigram) |
| **AI Pro** | **421.41 MB** | Stage 1 | `hotchpotch/bekko-embedding-v1-a8m-GGUF` @ `4acacdea60b9393ae247a6ebf5b5707938c9755b` | `bekko-embedding-v1-a8m-Q8_0.gguf` | 118,639,520 | `0b0214214287e90ffb98ffb47e1071e5b193fb420d1d99b2ec8aab0ebb507fc0` | MIT | `llama.cpp` JNI |
| **AI Pro** | *(incl.)* | Stage 2 | `Horizon-Labs/multilingual-reranker-small` @ `71cee4be46041e0d204350b57189e5903fe735e1` | `onnx/model_quantized.onnx` → `horizon-model_quantized.onnx` | 268,407,694 | `f913154682468bfe92d6a7e02ed4e994e548c112fddc74452b573b17c949046e` | Apache-2.0 | ONNX Runtime 1.24.3 |
| **AI Pro** | *(incl.)* | Stage 2 Tok | `Horizon-Labs/multilingual-reranker-small` @ `71cee4be46041e0d204350b57189e5903fe735e1` | `tokenizer.json` → `horizon-tokenizer.json` | 34,363,439 | `7925f638b5444897efe3b4608eed56c1652f0ed39c2662c8302de1bc264c6088` | Apache-2.0 | `HfTokenizer` (BPE) |
| **Super AI** | **533.48 MB** | Stage 1 | `hotchpotch/bekko-embedding-v1-a25m-GGUF` @ `e66a79ccc629ecce20a9c54c55bf3d5a8d7a4b13` | `bekko-embedding-v1-a25m-Q8_0.gguf` | 137,000,384 | `f905325002c0ac60729f0abefaf5ea515a8e233f74fe07445ec2a613b5694795` | MIT | `llama.cpp` JNI |
| **Super AI** | *(incl.)* | Stage 2 | `Voodisss/Qwen3-Reranker-0.6B-GGUF-llama_cpp` @ `eb9ad47d4e53c2a6abd6158b505f1539d1c5650c` | `Qwen3-Reranker-0.6B-Q4_K_M.gguf` | 396,476,288 | `c04f5f5657c52e04538c455e8c62817db3d3b795b39e9f547f8581510445f075` | Apache-2.0 | `llama.cpp` JNI (`RANK`) |
| **Ultra AI** | **794.63 MB** | Stage 1 | `Seneelya/harrier-oss-v1-270m-GGUF` @ `8c9ec314f20448ea5b2bcd8d9a25e0efe67cf3c1` | `harrier-270m-q8_0.gguf` | 299,748,064 | `30cae2288307c5a39911bbacb303314380aeecc8aab31cd4a0df095e54cc02a5` | MIT | `llama.cpp` JNI (`LAST`) |
| **Ultra AI** | *(incl.)* | Stage 2 | `Voodisss/Qwen3-Reranker-0.6B-GGUF-llama_cpp` @ `eb9ad47d4e53c2a6abd6158b505f1539d1c5650c` | `Qwen3-Reranker-0.6B-Q6_K.gguf` | 494,879,136 | `5916ab2926388177a0a7b6eedfd909d214a29592ce35153a7d9ff86c08e4b99e` | Apache-2.0 | `llama.cpp` JNI (`RANK`) |

- **Native text-only `llama.cpp` runtime**: `llama.cpp` (`e68935ee8bf472222daf5508688dc2f6d059138f`, MIT), built with `-DLLAMA_BUILD_MTMD=OFF` and restricted to `LLM_ARCH_MODERN_BERT`, `LLM_ARCH_QWEN3`, and `LLM_ARCH_GEMMA_EMBEDDING` (with Harrier causal full-attention + Gemma BPE fix in `native/build.sh`). Statically linked into `libbekko.so` for `arm64-v8a` (3.18 MB) and `x86_64` (3.39 MB), API 26+, 16 KiB ELF page alignment.
- **ONNX Runtime Android**: `com.microsoft.onnxruntime:onnxruntime-android:1.24.3` (MIT), paired with Rivu's zero-dependency `HfTokenizer.kt` (WordPiece, Unigram Viterbi DP, BPE `byte_fallback`).
- **Sequential session execution**: Every mode closes its Stage 1 encoder session after persisting validated vectors to `VectorDiskCache` (`embeddings-v2-v2`) before opening its Stage 2 reranker session — never keeping both models resident simultaneously.
- **Zero bundled weights**: Neither the AI APK nor the Lite APK bundles any `.gguf`, `.onnx`, or `tokenizer.json` files.


## Building the native runtime

The repository includes `libbekko.so` for ARM64 and x86_64 and the source/build scripts under [`native/`](native/). The build script pins the upstream llama.cpp revision. The optional model weights are not included. Real host inference tests run only when `RIVU_HOST_MODELS` points to matching downloaded model assets; physical-device performance remains to be measured.
