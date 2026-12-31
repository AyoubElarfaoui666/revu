package org.rivu.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModelRegistryAndTokenizerTest {
    @Test fun exactFourHybridModesStrictSizeOrderingAndZeroVisionAssets() {
        assertEquals(listOf(ModeId.AI, ModeId.PRO, ModeId.SUPER, ModeId.ULTRA), ModeId.entries)
        assertEquals(listOf("AI", "AI Pro", "Super AI", "Ultra AI"), ModeId.entries.map { it.label })

        // Every mode must have BOTH a text encoder AND a separate dedicated neural reranker
        for (mode in ModeId.entries) {
            val m = mode.manifest()
            assertEquals("Mode ${mode.label} must have 1 encoder", 1, m.count { it.role == AssetRole.ENCODER })
            assertEquals("Mode ${mode.label} must have 1 reranker", 1, m.count { it.role == AssetRole.RERANKER })
            // Zero vision / mmproj / EmbeddingGemma assets allowed
            assertTrue(m.none { it.path.contains("mmproj", true) || it.path.contains("embeddinggemma", true) })
            assertTrue(m.all { it.revision.length == 40 && it.sha.length == 64 && it.bytes > 0L })
        }

        // Strict package size ordering: full AI < AI Pro < Super AI < Ultra AI <= 800 MB
        val aiBytes = ModeId.AI.manifest().sumOf { it.bytes }
        val proBytes = ModeId.PRO.manifest().sumOf { it.bytes }
        val superBytes = ModeId.SUPER.manifest().sumOf { it.bytes }
        val ultraBytes = ModeId.ULTRA.manifest().sumOf { it.bytes }
        assertTrue("Expected AI ($aiBytes) < AI Pro ($proBytes)", aiBytes < proBytes)
        assertTrue("Expected AI Pro ($proBytes) < Super AI ($superBytes)", proBytes < superBytes)
        assertTrue("Expected Super AI ($superBytes) < Ultra AI ($ultraBytes)", superBytes < ultraBytes)
        assertTrue("Expected Ultra AI ($ultraBytes) <= 800 MB review ceiling", ultraBytes <= MAX_PACKAGE_REVIEW_BYTES)

        // Qwen3 Q4_K_M and Q6_K are distinct files and MUST NOT share a digest
        assertNotEquals(ModelRegistry.qwen3RerankerQ4.sha, ModelRegistry.qwen3RerankerQ6.sha)
        assertNotEquals(ModelRegistry.qwen3RerankerQ4.localName, ModelRegistry.qwen3RerankerQ6.localName)

        // Incompatible ABI check (32-bit armeabi-v7a / x86 must fail compatibility)
        for (asset in ModelRegistry.allAssets) {
            assertTrue(asset.compatibleWith(arrayOf("arm64-v8a")))
            assertFalse(asset.compatibleWith(arrayOf("armeabi-v7a")))
            assertFalse(asset.compatibleWith(arrayOf("x86")))
        }
    }

    @Test fun digestInventoryReusesExactMatchesRejectsWrongHashAndFlagsRetiredAssets() {
        val tmpDir = Files.createTempDirectory("rivu-inv-test").toFile()
        try {
            // Corrupt / wrong-hash file matching exact size of bekko-static-tokenizer.json must NOT verify
            val fakeTok = File(tmpDir, ModelRegistry.bekkoStaticTokenizer.localName)
            fakeTok.writeBytes(ByteArray(ModelRegistry.bekkoStaticTokenizer.bytes.toInt()) { 0x42 })
            assertFalse(ModelRegistry.bekkoStaticTokenizer.valid(tmpDir))
            assertTrue(AssetInventory.verifiedDigests(tmpDir).isEmpty())

            // Retired files from 0.5.3 (EmbeddingGemma, mmproj, DevQuasar Qwen) are flagged for user-confirmed cleanup
            val oldGemma = File(tmpDir, "embeddinggemma-2-Q8_0.gguf").apply { writeText("old-gemma") }
            val oldProj = File(tmpDir, "mmproj-Q8_0.gguf").apply { writeText("old-mmproj") }
            val oldDevQuasar = File(tmpDir, "Qwen.Qwen3-Reranker-0.6B.Q4_K_M.gguf").apply { writeText("old-qwen") }
            val retired = AssetInventory.retiredFiles(tmpDir).map { it.name }.toSet()
            assertTrue(oldGemma.name in retired)
            assertTrue(oldProj.name in retired)
            assertTrue(oldDevQuasar.name in retired)

            // Storage breakdown with partial verified A8M (reused from previous 0.5.3 AI in V2 AI Pro!)
            val proPartial = AssetInventory.storageBreakdown(ModeId.PRO, setOf(ModelRegistry.bekkoA8mEncoder.sha))
            assertEquals(ModeId.PRO.manifest().sumOf { it.bytes }, proPartial.fullPackageBytes)
            assertEquals(ModelRegistry.bekkoA8mEncoder.bytes, proPartial.verifiedAvailableBytes)
            assertEquals(
                ModelRegistry.horizonReranker.bytes + ModelRegistry.horizonTokenizer.bytes,
                proPartial.remainingTransferBytes,
            )
            assertTrue(proPartial.tempFreeSpaceRequiredBytes > proPartial.remainingTransferBytes)
            assertFalse(proPartial.exceedsReviewCeiling)

            // Super AI reusing verified A25M still needs Voodisss Q4_K_M (DevQuasar does NOT match digest!)
            val superPartial = AssetInventory.storageBreakdown(ModeId.SUPER, setOf(ModelRegistry.bekkoA25mEncoder.sha))
            assertEquals(ModelRegistry.bekkoA25mEncoder.bytes, superPartial.verifiedAvailableBytes)
            assertEquals(ModelRegistry.qwen3RerankerQ4.bytes, superPartial.remainingTransferBytes)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test fun realOnnxModelsAndPureKotlinTokenizersRunMultilingualInference() {
        val dir = hostOnnxModelDirectory()
        assumeTrue("AI ONNX assets missing", ModeId.AI.manifest().all { it.file(dir).isFile })
        assumeTrue("Horizon ONNX assets missing", ModelRegistry.horizonReranker.file(dir).isFile && ModelRegistry.horizonTokenizer.file(dir).isFile)

        // Verify exact SHA-256 of ALL 6 ONNX + tokenizer files on disk!
        for (asset in ModeId.AI.manifest() + listOf(ModelRegistry.horizonReranker, ModelRegistry.horizonTokenizer)) {
            assertTrue("SHA-256 mismatch for ${asset.localName}", asset.valid(dir))
        }

        val docGerAr = "تعلم اللغة الألمانية A1 للمبتدئين شرح بالعربية Deutsch Arabisch"
        val docGerDe = "Deutsch lernen A1 Dialoge für Anfänger Hallo Deutsch"
        val docAndroid = "Android Kotlin Jetpack Compose Tutorial Dev Academy"
        val docFootball = "Champions League Football Goals Highlights Sports Daily"
        val qGerman = "German A1 lessons explained in Arabic"
        val qFootball = "Champions League football match highlights"

        // 1. Bekko Static 128D INT8 ONNX + WordPiece HfTokenizer
        openOnnxEncoder(
            ModelRegistry.bekkoStaticEncoder.file(dir),
            ModelRegistry.bekkoStaticTokenizer.file(dir),
        ).use { enc ->
            val vecs = enc.encode(listOf(qGerman, qFootball, docGerAr, docGerDe, docAndroid, docFootball))
            assertEquals(6, vecs.size)
            assertEquals(128, vecs[0].size)
            vecs.forEach { v -> assertEquals(1.0, dot(v, v), 1e-3) }
            val simGerOnAr = dot(vecs[0], vecs[2])
            val simGerOnFoot = dot(vecs[0], vecs[5])
            val simFootOnFoot = dot(vecs[1], vecs[5])
            val simFootOnAr = dot(vecs[1], vecs[2])
            println("ONNX Bekko-Static-128D: ger->ar=${"%.4f".format(simGerOnAr)} ger->foot=${"%.4f".format(simGerOnFoot)} | foot->foot=${"%.4f".format(simFootOnFoot)} foot->ar=${"%.4f".format(simFootOnAr)}")
            assertTrue("Bekko Static: expected Arabic German A1 ($simGerOnAr) > Football ($simGerOnFoot)", simGerOnAr > simGerOnFoot + 0.15)
            assertTrue("Bekko Static: expected Football ($simFootOnFoot) > Arabic German A1 ($simFootOnAr)", simFootOnFoot > simFootOnAr + 0.15)
        }

        // 2. mMARCO mMiniLMv2 ARM64 INT8 ONNX + Unigram HfTokenizer
        openOnnxReranker(
            ModelRegistry.mmarcoReranker.file(dir),
            ModelRegistry.mmarcoTokenizer.file(dir),
            384,
        ).use { rr ->
            val sGerAr = rr.score(qGerman, docGerAr)
            val sGerDe = rr.score(qGerman, docGerDe)
            val sGerFoot = rr.score(qGerman, docFootball)
            val sFootFoot = rr.score(qFootball, docFootball)
            val sFootAr = rr.score(qFootball, docGerAr)
            println("ONNX mMARCO-MiniLM: ger->ar=${"%.4f".format(sGerAr)} ger->de=${"%.4f".format(sGerDe)} ger->foot=${"%.4f".format(sGerFoot)} | foot->foot=${"%.4f".format(sFootFoot)} foot->ar=${"%.4f".format(sFootAr)}")
            assertTrue("mMARCO: expected Arabic German A1 ($sGerAr) > Football ($sGerFoot)", sGerAr > sGerFoot + 0.10)
            assertTrue("mMARCO: expected Football ($sFootFoot) > Arabic German A1 ($sFootAr)", sFootFoot > sFootAr + 0.10)
        }

        // 3. Horizon multilingual-reranker-small quantized ONNX + BPE HfTokenizer
        openOnnxReranker(
            ModelRegistry.horizonReranker.file(dir),
            ModelRegistry.horizonTokenizer.file(dir),
            384,
        ).use { rr ->
            val sGerAr = rr.score(qGerman, docGerAr)
            val sGerDe = rr.score(qGerman, docGerDe)
            val sGerFoot = rr.score(qGerman, docFootball)
            val sFootFoot = rr.score(qFootball, docFootball)
            val sFootAr = rr.score(qFootball, docGerAr)
            println("ONNX Horizon-Small: ger->ar=${"%.4f".format(sGerAr)} ger->de=${"%.4f".format(sGerDe)} ger->foot=${"%.4f".format(sGerFoot)} | foot->foot=${"%.4f".format(sFootFoot)} foot->ar=${"%.4f".format(sFootAr)}")
            assertTrue("Horizon: expected Arabic German A1 ($sGerAr) > Football ($sGerFoot)", sGerAr > sGerFoot + 0.15)
            assertTrue("Horizon: expected Football ($sFootFoot) > Arabic German A1 ($sFootAr)", sFootFoot > sFootAr + 0.15)
        }
    }
}


internal fun hostOnnxModelDirectory(): File {
    assumeTrue("Native ONNX is excluded from Lite", ONNX_SUPPORTED)
    val path = System.getenv("RIVU_HOST_MODELS").orEmpty()
    assumeTrue("Set RIVU_HOST_MODELS for local inference tests", path.isNotBlank())
    return File(path).also { assumeTrue("Host model directory is unavailable", it.isDirectory) }
}
