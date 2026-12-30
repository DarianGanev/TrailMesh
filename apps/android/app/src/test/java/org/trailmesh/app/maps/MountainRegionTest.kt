package org.trailmesh.app.maps

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.gson.Gson
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MountainRegionTest {
    private val catalog = ApplicationProvider.getApplicationContext<Context>().assets.open("guides/regions.json")
        .bufferedReader().use { Gson().fromJson(it, Array<MountainRegion>::class.java) }

    @Test fun regionDownloadsAreIndependent() {
        assertEquals("rila", catalog.first().id)
        assertEquals(catalog.size, catalog.map { it.releaseDirectory }.distinct().size)
        assertEquals(catalog.size, catalog.map { it.hash }.distinct().size)
        for (region in catalog) {
            assertTrue(region.hash.matches(Regex("[0-9a-f]{64}")))
            assertTrue(region.releaseDirectory.endsWith("/maps-${region.id}-${region.revision}/"))
        }
    }

    @get:Rule val temporary = TemporaryFolder()

    @Test fun openLocalPacks() {
        val artifacts = System.getenv("TRAILMESH_TEST_REGIONS")
        assumeTrue("Set TRAILMESH_TEST_REGIONS to the extracted map build artifacts", artifacts != null)
        val root = temporary.newFolder()
        for (region in catalog.filter { it.id != "rila" }) {
            val pack = File(artifacts, "TrailMesh-${region.id}-region/pack")
            val target = File(root, "${region.id}--${region.revision}")
            pack.copyRecursively(target)
            File(target, "manifest.sha256").writeText(region.hash)
        }
        val store = RegionStore(root)
        for ((id, query) in listOf("pirin" to "Вихрен", "vitosha" to "Черни връх", "pirin" to "Вихрен")) {
            val region = catalog.single { it.id == id }
            store.acquire(id, region.revision, region.hash).use {
                assertTrue(it.region.manifest.bounds.contains(MapPoint((region.latitude * 1e7).toLong(), (region.longitude * 1e7).toLong())))
                assertTrue(it.region.places().search(query).any { p -> p.kind == "peak" && p.facts != null })
            }
        }
        store.remove("pirin", catalog.single { it.id == "pirin" }.revision)
        assertEquals("vitosha", store.discover().single().manifest.id)
    }
}
