package org.trailmesh.app.maps

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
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
import org.trailmesh.app.atlasPreferences

@RunWith(AndroidJUnit4::class)
class ExploreLaunchTest {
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
