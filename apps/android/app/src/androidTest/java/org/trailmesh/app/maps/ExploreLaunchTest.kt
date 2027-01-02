package org.trailmesh.app.maps

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.trailmesh.app.MainActivity
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.addMapControls
import org.trailmesh.app.atlasPreferences

@RunWith(AndroidJUnit4::class)
class ExploreLaunchTest {
    @Test
    fun mapControlsAcceptTapsBeforeTheFirstFrame() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val manifest = RegionManifest(
                    "rila", "test", BoundsE7(230000000, 420000000, 240000000, 425000000),
                    emptyList(), "Test", "Rila", "2026-11-16",
                )
                val region = InstalledRegion(manifest, activity.cacheDir)
                val state = ExploreRegionState.Ready(region, "{}", listOf(region))
                val controls = FrameLayout(activity)
                activity.addMapControls(controls, LinearLayout(activity), state)

                val actions = listOf(
                    "Plan a hike", "Search", "Settings", "My location", "Map layers",
                    "Map", "Reports", "Nearby", "Saved",
                )
                for (title in actions) {
                    val matches = arrayListOf<View>()
                    controls.findViewsWithText(
                        matches, title, View.FIND_VIEWS_WITH_TEXT or View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
                    )
                    assertTrue("$title should accept taps before map rendering", matches.any {
                        (it.contentDescription == title || (it as? TextView)?.text == title) &&
                            it.isEnabled && it.hasOnClickListeners()
                    })
                }
            }
        }
    }

    @Test
    fun mapActionsShareARowWhenThereIsRoomAndStackOtherwise() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val atlas = AtlasUi(activity, {}, {}, {}, {}, { false })
                val primary = TextView(activity).apply {
                    minimumWidth = 100
                    minimumHeight = 48
                }
                val sharing = TextView(activity).apply {
                    minimumWidth = 130
                    minimumHeight = 48
                }
                val actions = atlas.mapActions(primary, sharing)
                fun layOutAt(width: Int) {
                    actions.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    )
                    actions.layout(0, 0, width, actions.measuredHeight)
                }

                layOutAt(400)
                assertEquals(LinearLayout.HORIZONTAL, actions.orientation)
                assertEquals(primary.top, sharing.top)
                assertTrue(sharing.left > primary.right)
                layOutAt(200)
                assertEquals(LinearLayout.VERTICAL, actions.orientation)
                assertTrue(sharing.top > primary.bottom)
            }
        }
    }

    @Test
    fun launcherShowsWelcomeOnceThenOpensExplore() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = context.atlasPreferences
        val previouslyCompleted = preferences.getBoolean("welcome_complete", false)
        val previouslyCredited = preferences.getBoolean("launch_map_credit_seen", false)
        assertTrue(preferences.edit().remove("welcome_complete").remove("launch_map_credit_seen").commit())
        val launcher = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        assertEquals(MainActivity::class.java.name, launcher.component?.className)

        fun findWelcome() = instrumentation.uiAutomation.rootInActiveWindow
            ?.findAccessibilityNodeInfosByText("Skip tour")
            ?.firstOrNull { it.isClickable }

        try {
            ActivityScenario.launch<MainActivity>(launcher.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)).use { scenario ->
                val deadline = SystemClock.uptimeMillis() + 15_000
                var skip = findWelcome()
                while (skip == null && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(100)
                    skip = findWelcome()
                }
                val start = instrumentation.uiAutomation.rootInActiveWindow
                    ?.findAccessibilityNodeInfosByText("Try a sample hike")
                    ?.firstOrNull { it.isClickable && it.isVisibleToUser }
                assertTrue("The sample hike must be visible without scrolling.", start != null)
                assertTrue("The first-run welcome must offer Skip tour.",
                    skip?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
                instrumentation.waitForIdleSync()
                assertTrue("The launch credit must finish before welcome.", preferences.getBoolean("launch_map_credit_seen", false))
                scenario.recreate()
                instrumentation.waitForIdleSync()
                assertNull("The welcome must stay dismissed after recreation.", findWelcome())
                scenario.onActivity { activity ->
                    val controls = arrayListOf<View>()
                    activity.window.decorView.findViewsWithText(
                        controls, "Settings", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
                    )
                    assertEquals(1, controls.count { it.isShown && it.contentDescription == "Settings" })
                }
            }
        } finally {
            preferences.edit()
                .putBoolean("welcome_complete", previouslyCompleted)
                .putBoolean("launch_map_credit_seen", previouslyCredited)
                .commit()
        }
    }
}
