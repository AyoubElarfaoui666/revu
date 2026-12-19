#!/usr/bin/env bash
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
rev=e68935ee8bf472222daf5508688dc2f6d059138f
work=${RIVU_BUILD:-"$root/app/build/bekko"}
mkdir -p "$work"
cd "$work"
if [ ! -d "llama.cpp-$rev" ]; then
    curl -4 -fsSL "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/$rev" -o llama.tar.gz
    tar xzf llama.tar.gz
fi
src="$work/llama.cpp-$rev"
# Limit the compiled model factory strictly to the pinned text-only architectures:
#   modern-bert (Bekko A8M & A25M), qwen3 (Qwen3-Reranker 0.6B Q4_K_M & Q6_K), gemma-embedding (Harrier 270M).
# No vision / mtmd code is compiled into libbekko.so.
python3 - "$src" <<'PY'
import re, sys, pathlib
src = pathlib.Path(sys.argv[1]) / 'src'
p = src / 'llama-model.cpp'
s = p.read_text()
m_start = s.index('static llama_model * llama_model_mapping')
m_end = s.index('llama_model * llama_model_create', m_start)
body = s[m_start:m_end]
switch_pos = body.index('switch (arch) {') + len('switch (arch) {')
default_pos = body.index('        default:', switch_pos)
replacement = (
    '\n        case LLM_ARCH_MODERN_BERT: return new llama_model_modern_bert(params);'
    '\n        case LLM_ARCH_QWEN3: return new llama_model_qwen3(params);'
    '\n        case LLM_ARCH_GEMMA_EMBEDDING: return new llama_model_gemma_embedding(params);\n'
)
s = s[:m_start + switch_pos] + replacement + s[m_start + default_pos:]
if 'dynamic_cast<const llama_model_dflash' in s:
    a = s.index('    const auto * dflash = dynamic_cast<const llama_model_dflash')
    b = s.index('\n}', a)
    s = s[:a] + '    return LLAMA_DFLASH_VARIANT_NONE;' + s[b:]
p.write_text(s)

cm = src / 'CMakeLists.txt'
cs = cm.read_text()
cs = re.sub(
    r'(?:file\(GLOB LLAMA_MODELS_SOURCES "models/\*\.cpp"\)|set\(LLAMA_MODELS_SOURCES[^)]*\))',
    'set(LLAMA_MODELS_SOURCES models/modern-bert.cpp models/qwen3.cpp models/gemma-embedding.cpp)',
    cs,
    count=1,
)
cm.write_text(cs)

# Fix Seneelya/harrier-oss-v1-270m-GGUF conversion metadata without modifying the verified GGUF file:
# 1) Harrier-OSS-v1-270m is a causal Gemma3TextModel with full attention on all 18 layers and LAST-token pooling.
ge = src / 'models' / 'gemma-embedding.cpp'
ges = ge.read_text()
old_ge = """    hparams.swa_type = LLAMA_SWA_TYPE_SYMMETRIC;
    load_swa_pattern(ml, 6);

    hparams.causal_attn = false; // embeddings do not use causal attention"""
new_ge = """    if (hparams.pooling_type == LLAMA_POOLING_TYPE_LAST) {
        // Harrier-OSS-v1-270m: causal Gemma3TextModel with full attention on all layers
        hparams.swa_type = LLAMA_SWA_TYPE_NONE;
        hparams.causal_attn = true;
    } else {
        hparams.swa_type = LLAMA_SWA_TYPE_SYMMETRIC;
        load_swa_pattern(ml, 6);
        hparams.causal_attn = false; // embeddings do not use causal attention
    }"""
if old_ge in ges:
    ge.write_text(ges.replace(old_ge, new_ge, 1))

# 2) Harrier GGUF stores Gemma3 SPM-style BPE tokens (▁ + <0xXX>) with pre="llama-bpe"; route to GEMMA4 pre-tokenizer.
lv = src / 'llama-vocab.cpp'
lvs = lv.read_text()
old_lv = """            } else if (
                    tokenizer_pre == "llama3"   ||"""
new_lv = """            } else if (
                    tokenizer_pre == "llama-bpe" && ml.get_arch() == LLM_ARCH_GEMMA_EMBEDDING) {
                pre_type = LLAMA_VOCAB_PRE_TYPE_GEMMA4;
                escape_whitespaces = true;
                clean_spaces = false;
            } else if (
                    tokenizer_pre == "llama3"   ||"""
if old_lv in lvs and 'ml.get_arch() == LLM_ARCH_GEMMA_EMBEDDING' not in lvs:
    lv.write_text(lvs.replace(old_lv, new_lv, 1))
PY
for abi in "$@"; do
    args=()
    if [ "$abi" != host ]; then
        args=(-DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=26 -DANDROID_STL=c++_static)
    fi
    cmake -S "$root/native" -B "$abi" -GNinja -DLLAMA_DIR="$src" -DCMAKE_BUILD_TYPE=Release "-DCMAKE_CXX_FLAGS_RELEASE=-O1 -DNDEBUG" -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF -DGGML_BMI2=OFF -DGGML_SSE42=OFF -DLLAMA_BUILD_MTMD=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_COMMON=OFF -DLLAMA_BUILD_APP=OFF "${args[@]}"
    cmake --build "$abi" --target bekko -j "${JOBS:-3}"
    if [ "$abi" != host ]; then
        dest="$root/app/src/ai/jniLibs/$abi"
        mkdir -p "$dest"
        "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" -o "$dest/libbekko.so" "$abi/libbekko.so"
    fi
done
