package org.trailmesh.app.maps

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaceGuideTest {
    @Test fun unreadableExtrasLeaveTheMapUsable() {
        assertTrue(PlaceFacts.readOptional { """{"node/1":{}}""".byteInputStream() }.isEmpty())
        assertTrue(PlaceFacts.readOptional { throw java.io.IOException() }.isEmpty())
    }

    @Test fun allIndexedKindsCanOpenOfflineDetails() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val facts = PlaceFacts.read(assets.open("guides/details.json"))
        assertTrue(facts.size > 1000)
        for ((id, record) in facts) {
            assertTrue(FieldPlaceDetails.supports(MountainPlace(id, "Test", emptyList(), record.kind, MapPoint(0, 0))))
            if (record.excerpt) assertNotNull(record.article)
            assertTrue(record.nearby.size <= 3)
        }
        assertEquals("peak", facts.getValue("node/274078231").kind)
        assertTrue(facts.getValue("way/359187851").nearby.isNotEmpty())
    }

    @Test fun guidesMatchMapIDsAndIncludeOfflineImages() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val guides = PlaceGuides.read(assets)
        assertEquals(2925, guides.getValue("node/274078231").elevation)
        assertEquals("hut", guides.getValue("way/359187851").kind)
        assertNull(guides["way/0"])
        for (guide in guides.values) {
            assertTrue(guide.article.startsWith("https://bg.wikipedia.org/wiki/"))
            assertTrue(guide.photos.isNotEmpty())
            for (photo in guide.photos) {
                assertTrue(photo.credit.isNotBlank())
                if (photo.license != "Public domain") assertNotNull(photo.licenseURL)
                if (photo.asset.first().isUpperCase()) continue
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                assets.open("guides/${photo.asset}.jpg").use { BitmapFactory.decodeStream(it, null, options) }
                assertTrue(options.outWidth > 0 && options.outHeight > 0)
            }
        }
    }
}
