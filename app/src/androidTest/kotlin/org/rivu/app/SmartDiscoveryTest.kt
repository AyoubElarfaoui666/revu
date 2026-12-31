package org.rivu.app

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import android.util.Log
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SmartDiscoveryTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val args=InstrumentationRegistry.getArguments()

    @Test fun upgradedProfile() {
        assumeTrue(args.getString("upgrade")=="true")
        val store=LibraryStore(context)
        val data=store.read()
        assertEquals("upgrade",data.saved.single().title)
        assertEquals(data.history,data.liked)
        assertEquals(data.history,data.saved)
        assertEquals(data.saved,data.playlists.single().videos)
        assertEquals(1,data.subscriptions.size)
        assertEquals("dark",data.theme)
        assertEquals("MA",data.country)
        assertEquals(12345L,store.position(data.saved.single().url))
        assertEquals("upgrade",store.homePreview("MA").single().title)
        store.write(data)
        assertEquals(data,store.read())
    }

    @Test fun headlessDiscovery()=runBlocking {
        assumeTrue(context.packageName.endsWith(".localtest") && args.getString("discovery")=="true")
        val store=LibraryStore(context)
        val old=store.read()
        val service=Discovery.get(context)
        val data=LibraryData(prefs=Preferences(topics=listOf("Astronomy")))
        val work=WorkManager.getInstance(context)
        val counters=context.getSharedPreferences("discovery_usage_v1",0)
        val baseBytes=counters.getLong("received",0)
        fun calls()=counters.getInt("used",0)
        try {
            store.write(data)
            val before=calls()
            service.configure(DiscoveryOptions(),data)
            service.run(true)
            assertEquals(before,calls())
            service.configure(DiscoveryOptions(enabled=true, publicFeeds=true, approvedTopics=setOf("Astronomy")),data)
            service.schedule(data)
            withTimeout(90000) {
                while(service.last.value==0L || work.getWorkInfosForUniqueWork("rivu.discovery").get().any{it.state==androidx.work.WorkInfo.State.RUNNING}) {
                    delay(1000)
                    if(service.status.value.startsWith("Refresh failed") || service.status.value.startsWith("Provider")) break
                }
            }
            Log.i("RivuBench","headless status=${service.status.value} calls=${calls()-before} bytes=${counters.getLong("received",0)-baseBytes}")
            assertTrue(service.status.value,service.last.value>0)
            val requests=calls()
            assertTrue(requests-before in 1..60)
            assertEquals(1,work.getWorkInfosForUniqueWork("rivu.discovery").get().count{!it.state.isFinished})
            val feed=service.read(data)
            assertTrue(feed.items.size in 1..100)
            assertEquals(feed.items.size,feed.items.distinctBy{it.url}.size)
            service.run(false)
            assertEquals(requests,calls())
            assertEquals(data,store.read())
            store.write(data.copy(prefs=data.prefs.copy(privateMode=true)))
            service.run(true)
            assertEquals(requests,calls())
            store.write(data)
            val first=async(Dispatchers.IO){service.run(true)}
            delay(40)
            service.invalidate(true)
            first.join()
            assertTrue(service.read(data).items.isEmpty())
        } finally {
            service.configure(DiscoveryOptions(),old)
            store.write(old)
        }
    }
}
