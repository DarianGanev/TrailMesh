package org.trailmesh.app.maps

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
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
import org.trailmesh.app.atlasPreferences

@RunWith(AndroidJUnit4::class)
class ExploreLaunchTest {
    @Test
    fun launcherShowsWelcomeOnceThenOpensExplore() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val preferences = context.atlasPreferences
        val previouslyCompleted = preferences.getBoolean("welcome_complete", false)
        assertTrue(preferences.edit().remove("welcome_complete").commit())
        val launcher = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        assertEquals(MainActivity::class.java.name, launcher.component?.className)

        fun findWelcome() = instrumentation.uiAutomation.rootInActiveWindow
            ?.findAccessibilityNodeInfosByText("Explore first")
            ?.firstOrNull { it.isClickable }

        try {
            ActivityScenario.launch<MainActivity>(launcher.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)).use { scenario ->
                val deadline = SystemClock.uptimeMillis() + 5000
                var skip = findWelcome()
                while (skip == null && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(100)
                    skip = findWelcome()
                }
                assertTrue("The first-run welcome must offer Explore first.",
                    skip?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
                instrumentation.waitForIdleSync()
                scenario.recreate()
                instrumentation.waitForIdleSync()
                assertNull("The welcome must stay dismissed after recreation.", findWelcome())
                scenario.onActivity { activity ->
                    val titles = arrayListOf<View>()
                    val decor = activity.window.decorView
                    decor.findViewsWithText(titles, "Explore", View.FIND_VIEWS_WITH_TEXT)
                    if (titles.none { it.isShown }) {
                        titles.clear()
                        decor.findViewsWithText(titles, "Rila National Park", View.FIND_VIEWS_WITH_TEXT)
                        titles.removeAll { (it as? TextView)?.text?.toString() != "Rila National Park" }
                    }
                    assertEquals(1, titles.count { it.isShown })
                }
            }
        } finally {
            preferences.edit().putBoolean("welcome_complete", previouslyCompleted).commit()
        }
    }
}
