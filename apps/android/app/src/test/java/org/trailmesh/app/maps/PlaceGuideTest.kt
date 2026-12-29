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
