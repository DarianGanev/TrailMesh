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

    @Test fun longRouteKeepsItsBendAndEndpointsWithoutChangingNavigation() {
        val points = (0..6000).map { i ->
            MapPoint(420000000L + minOf(i, 3000) * 50, 230000000L + maxOf(i - 3000, 0) * 50)
        }
        val route = HikingRoute(points, 30.0, 30000.0)
        val path = route.relevance().route!!.points
        assertTrue(path.size in 3..2048)
        assertEquals(points.first().latE7, path.first().latE7)
        assertEquals(points.last().lonE7, path.last().lonE7)
        assertTrue(path.any { it.latE7 == points[3000].latE7 && it.lonE7 == points[3000].lonE7 })
        assertEquals(6001, route.points.size)
        val zigzag = List(3000) { MapPoint(420000000L + it * 10000, 230000000L + it % 2 * 10000) }
        assertThrows(MapFailure::class.java) { reportPath(zigzag) }
    }

    @Test fun savedPlansKeepLegacyBookmarksAndOrderedStops() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("plans-test", 0)
        prefs.edit().clear().putString("destination", "node/2").putInt("grade", 3).commit()
        val plans = SavedPlans(prefs)
        val old = SavedPlan(null, emptyList(), "node/2", 3)
        val loop = SavedPlan("node/1", listOf("node/2", "node/3"), "node/1", 2)
        assertEquals(listOf(old), plans.all())
        plans.toggle(loop)
        plans.toggle(loop.copy(stops = loop.stops.reversed()))
        assertEquals(listOf(loop.copy(stops = loop.stops.reversed()), loop, old), SavedPlans(prefs).all())
        plans.save(loop, "  Summit return  ")
        assertEquals("Summit return", SavedPlans(prefs).title(loop))
        plans.save(loop, "New name")
        assertEquals(1, plans.all().count { it == loop })
        assertEquals("New name", plans.title(loop))
        plans.toggle(loop)
        assertEquals(null, plans.title(loop))
        assertEquals(listOf(loop.copy(stops = loop.stops.reversed()), old), plans.all())
        plans.toggle(old)
        plans.toggle(loop.copy(stops = loop.stops.reversed()))
        assertTrue(SavedPlans(prefs).all().isEmpty())
    }

    @Test fun regionDownloadsAreIndependent() {
        assertEquals("rila", catalog.first().id)
        assertEquals(catalog.size, catalog.map { it.releaseDirectory }.distinct().size)
        assertEquals(catalog.size, catalog.map { it.hash }.distinct().size)
        for (region in catalog) {
            assertTrue(region.hash.matches(Regex("[0-9a-f]{64}")))
            assertTrue(region.releaseDirectory.endsWith("/maps-${region.id}-${region.revision}/"))
        }
    }

    @Test fun crossRegionRoutesNeedTheMiddleMapAndExactJoins() {
        val west = MapPoint(416317831, 234970950)
        val north = MapPoint(425630927, 232793407)
        val bounds = mapOf(
            "pirin" to BoundsE7(231000000, 414000000, 237500000, 419600000),
            "rila" to BoundsE7(229500000, 417500000, 240500000, 425000000),
            "vitosha" to BoundsE7(230900000, 424200000, 234800000, 426500000),
        )
        val links = catalog.associate { it.id to it.rilaCrossings }
        val missing = assertThrows(MapFailure::class.java) {
            routeOptions(bounds - "rila", links, west, north)
        }
        assertEquals(MapError.OUTSIDE_COVERAGE, missing.reason)
        val plan = routeOptions(bounds, links, west, north).first()
        assertEquals(listOf("pirin", "rila", "vitosha"), plan.map { it.id })
        assertEquals(plan.map { it.id }.reversed(), routeOptions(bounds, links, north, west).first().map { it.id })
        val legs = plan.map {
            HikingRoute(listOf(it.from, it.to), 1.0, 900.0,
                listOf(HikingManeuver(0, 1, "Walk"), HikingManeuver(1, 1, "Arrive", true)),
                listOf(100.0, 110.0))
        }
        val route = requireNotNull(joinRoute(legs))
        assertEquals(4, route.points.size)
        assertEquals(2700.0, route.seconds, 0.0)
        assertEquals(3.0, route.distanceKm, 0.0)
        assertEquals(listOf(0, 1, 2, 3), route.maneuvers.map { it.beginIndex })
        assertEquals(1, route.maneuvers.count { it.arrival })
        assertNull(joinRoute(listOf(legs.first(), legs.last())))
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
