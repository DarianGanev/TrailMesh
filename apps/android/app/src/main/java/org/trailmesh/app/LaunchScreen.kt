package org.trailmesh.app

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun MainActivity.showLaunchScreen(screen: FrameLayout) {
    val showMapCredit = !atlasPreferences.getBoolean("launch_map_credit_seen", false)
    val launch = column().apply {
        gravity = Gravity.CENTER
        isClickable = true
        setBackgroundColor(0xFF122D26.toInt())
        addView(AtlasLaunchMark(this@showLaunchScreen).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(176), dp(114)))
        addView(label("Follow the trail", 17f, Color.WHITE, true),
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        if (showMapCredit) {
            addView(label("Map data © OpenStreetMap contributors", 14f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                setPadding(dp(24), 0, dp(24), 0)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        }
    }
    screen.addView(launch, FrameLayout.LayoutParams(-1, -1))
    root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    scope.launch {
        delay(if (showMapCredit) 5000L else 1800L)
        if (showMapCredit) atlasPreferences.edit().putBoolean("launch_map_credit_seen", true).apply()
        screen.removeView(launch)
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (!isFinishing && !isDestroyed && !atlasPreferences.getBoolean("welcome_complete", false)) {
            atlas.showWelcome()
        }
    }
}
