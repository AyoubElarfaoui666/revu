package org.rivu.app

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LocalRecommendationsTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val home=Route(RouteKind.HOME)
    private val topics=listOf("German lessons","Kotlin programming","Football matches","تعلم الألمانية","Cuisine française")
    private val pool=List(100){Video("test-$it","${topics[it%5]} $it",authorUrl="creator${it%17}")}
    private val profile=LibraryData(prefs=Preferences(ai=true,topics=listOf("Learn German for Beginners")))
    private fun benchmark(sem:Semantics?) {
        val timings=List(24) {
            val start=System.nanoTime()
            val rows=HybridRanker.rank(pool,profile,home,semantic=sem)
            assertEquals(100,rows.size)
            (System.nanoTime()-start)/1e6
        }.drop(4).sorted()
        val top=HybridRanker.rank(pool,profile,home,semantic=sem).take(10)
        Log.i("RivuBench","semantic=${sem!=null} ms=$timings relevant=${top.count{pool.indexOf(it.video)%5 in listOf(0,3)}} creators=${top.distinctBy{it.video.creator()}.size} pssKiB=${android.os.Debug.getPss()}")
    }
    @Test fun offlineLibraryAndMigration() {
        val prefs=context.getSharedPreferences("rivu_library",0)
        val before=prefs.getString("library",null)
        val old=prefs.getString("home_preview",null)
        val store=LibraryStore(context)
        try {
            prefs.edit().putString("library","""{"schemaVersion":4,"searches":["Deutsch"],"liked":[{"url":"a","title":"German"}]}""").commit()
            val data=store.read()
            assertEquals("German",data.profile().liked.first().title)
            val options=Preferences(ai=true,privateMode=true,blocked=setOf("creator1"),impressions=mapOf("a" to 3),actions=emptySet(),queries=emptyList())
            store.write(data.copy(prefs=options))
            assertEquals(options,store.read().prefs)
            assertTrue(store.read().profile().searches.isEmpty())
            store.homePreview("MA",pool)
            assertTrue(store.homePreview("US").isEmpty())
            val start=System.nanoTime()
            val preview=store.homePreview("MA")
            Log.i("RivuBench","preview read ms=${(System.nanoTime()-start)/1e6}")
            val reads=List(20) {
                val t=System.nanoTime()
                assertEquals(100,store.homePreview("MA").size)
                (System.nanoTime()-t)/1e6
            }.sorted()
            Log.i("RivuBench","preview warm ms=$reads")
            val ranked=HybridRanker.rank(preview,data,home)
            Log.i("RivuBench","preview 21 reads+rank ms=${(System.nanoTime()-start)/1e6}")
            assertEquals(100,ranked.size)
            benchmark(null)
        } finally {prefs.edit().putString("library",before).putString("home_preview",old).commit()}
    }
    @Test fun liveConfigFreshAndRange()=runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("network")=="true")
        val files=ModelFiles(context,this)
        files.wifiOnly=false
        val temp=File(context.cacheDir,"check-bekko")
        temp.mkdirs()
        try {
            val asset=ModelRegistry.bekkoStaticTokenizer
            val f=asset.file(temp)
            f.delete()
            files.fetch(asset,f)
            assertTrue(asset.valid(temp))
            java.io.RandomAccessFile(f,"rw").use { it.setLength(asset.bytes-65536) }
            assertFalse(asset.valid(temp))
            files.fetch(asset,f)
            assertTrue(asset.valid(temp))
            java.io.RandomAccessFile(f,"rw").use { it.write(0) }
            assertFalse(asset.valid(temp))
        } finally {temp.deleteRecursively()}
    }
    @Test fun missingModel()=runBlocking {
        val files=ModelFiles(context,this)
        val engine=SemanticEngine(context,files)
        engine.active=true
        if(!files.installed.exists()) assertNull(engine.prepare(profile,home,null,pool))
        assertEquals(100,HybridRanker.rank(pool,profile,home).size)
    }
    /** Supply the pinned A8M file in cache/encoder-test on a disposable Full emulator. */
    @Test fun bundledRuntimesAndOfflineEncoderParity() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyEncoder") == "true")
        assertTrue("GGUF JNI library failed to load", AI_SUPPORTED)
        assertTrue("ONNX Runtime failed to load", ONNX_SUPPORTED)
        val folder = File(context.cacheDir, "encoder-test")
        val model = ModelRegistry.bekkoA8mEncoder
        assertTrue("Missing or invalid test model", model.valid(folder))
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val rows = JSONArray(assets.open("bekko-reference.json").bufferedReader().use { it.readText() })
        assertTrue(rows.length() > 0)
        openBekko(model.file(folder)).use { encoder ->
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val vector = encoder.encode(listOf(row.getString("text"))).single()
                val expected = row.getJSONArray("vector")
                assertEquals(384, vector.size)
                assertEquals(expected.length(), vector.size)
                assertEquals(1.0, dot(vector, vector), .0001)
                val similarity = dot(vector, FloatArray(vector.size) { expected.getDouble(it).toFloat() })
                assertTrue("Reference $index similarity $similarity", similarity > .999)
            }
        }
    }

    @Test fun modelRecoveryAndParity()=runBlocking {
        assumeTrue(AI_SUPPORTED && context.packageName.endsWith(".localtest"))
        val files=ModelFiles(context,this)
        val dir=files.installed
        val reference=InstrumentationRegistry.getInstrumentation().context.assets.open("bekko-reference.json").bufferedReader().use{it.readText()}
        assumeTrue(dir.isDirectory || File(dir.path+".part").isDirectory)
        if(!dir.isDirectory) {
            files.start()
            withTimeout(90000){files.state.first{it.ready}}
        }
        withTimeout(90000){files.state.first{it.ready}}
        val a8m = ModelRegistry.bekkoA8mEncoder
        assertTrue(a8m.valid(dir))
        val rows=JSONArray(reference)
        val samples=List(rows.length()){rows.getJSONObject(it)}
        val startOpen=System.nanoTime()
        openBekko(a8m.file(dir)).use { encoder ->
            Log.i("RivuBench","modelOpenMs=${(System.nanoTime()-startOpen)/1e6}")
            val fresh=List(21) {
                val t=System.nanoTime()
                val v=encoder.encode(listOf("German lesson A1 dialogue $it")).single()
                assertEquals(384,v.size)
                (System.nanoTime()-t)/1e6
            }
            Log.i("RivuBench","encode first=${fresh.first()} warm=${fresh.drop(1).sorted()}")
            val vectors=samples.chunked(4).flatMap{batch->encoder.encode(batch.map{it.getString("text")})}
            val similarity=vectors.mapIndexed { i,v ->
                val expected=samples[i].getJSONArray("vector")
                assertEquals(1.0,dot(v,v),.0001)
                dot(v,FloatArray(384){expected.getDouble(it).toFloat()})
            }
            Log.i("RivuBench","reference cosines=$similarity")
            assertTrue(similarity.min()>.999)
        }
        val engine=SemanticEngine(context,files)
        engine.active=true
        val semantic=engine.prepare(profile,home,null,pool)
        assertNotNull(engine.message.value,semantic)
        benchmark(semantic)
        val start=System.nanoTime()
        val cached=engine.prepare(profile,home,null,pool)
        HybridRanker.rank(pool,profile,home,semantic=cached)
        Log.i("RivuBench","cached AI prepare+rank ms=${(System.nanoTime()-start)/1e6}")
        val other=listOf("Kotlin coroutines","Bread recipe","Football match","Nouvelles du sport","Cooking rice",
            "Learn Spanish","Violin lessons","Music mix","Learn French","أخبار اليوم","AI programming","Gaming clips",
            "Deutsch lernen A1","تعلم اللغة الألمانية للمبتدئين","Apprendre l’allemand facilement","كيفاش نتعلم الألمانية؟")
            .mapIndexed{i,title->Video("sample$i",title)}
        val cross=engine.prepare(profile,home,null,other)
        assertNotNull(cross)
        for(method in listOf(null,cross)) {
            val order=HybridRanker.rank(other,profile,home,semantic=method).map{other.indexOf(it.video)}
            Log.i("RivuBench","crossLanguage ai=${method!=null} order=$order")
        }
        engine.trim()
        assertNotNull(engine.prepare(profile,home,null,other))
        assertNull(engine.prepare(profile.copy(prefs=profile.prefs.copy(privateMode=true)),home,null,other))
        if(InstrumentationRegistry.getArguments().getString("deleteTestModel")=="true") {
            engine.close(true)
            files.stop(true)
            withTimeout(20000){files.state.first{it.status=="Deleted"}}
            assertFalse(dir.exists())
            assertNull(engine.prepare(profile,home,null,pool))
        } else engine.close()
    }
}
