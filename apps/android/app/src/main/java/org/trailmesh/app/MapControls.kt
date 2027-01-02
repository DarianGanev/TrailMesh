package org.trailmesh.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.FieldPlaceDetails
import org.trailmesh.app.maps.MountainPlace
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.displayName
import org.trailmesh.app.maps.latLng
import org.trailmesh.app.maps.mapPoint

internal fun MainActivity.addMapControls(
    overlay: FrameLayout, top: LinearLayout, state: ExploreRegionState.Ready,
) {
    val trailState = mapPanel().apply {
        guidancePanel = this
        visibility = View.GONE
        addView(label("", 19f, MUTED, bold = true).apply {
            visibility = View.GONE
        }.also { guidanceDestination = it })
        addView(label("", 23f, bold = true).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }.also { guidance = it }, itemParams(top = 4))
    }
    pickLocation = mapPanel().apply {
        val back = mapIcon(R.drawable.ic_atlas_back, "Back to report") { cancelMapPointSelection() }
        addView(LinearLayout(this@addMapControls).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(back, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
            addView(label("", 22f, bold = true).also { pickerHeading = it }, LinearLayout.LayoutParams(0, -2, 1f))
            val close = mapIcon(R.drawable.ic_map_close, "Close") { finishMapPointSelection() }
            addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
        })
        addView(LinearLayout(this@addMapControls).apply {
            gravity = Gravity.CENTER_VERTICAL
            areaDiagram = FrameLayout(context).apply {
                background = atlas.surface(Color.argb(26, 20, 79, 198), 41).apply {
                    setStroke(dp(2), ACCENT)
                }
                val dot = View(context).apply { background = atlas.surface(ACCENT, 4) }
                addView(dot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER))
            }
            addView(areaDiagram, LinearLayout.LayoutParams(dp(82), dp(82)).apply { marginEnd = dp(14) })
            addView(label("", 15f, MUTED).also { pickerHint = it })
        }, itemParams(top = 10))
        val confirm = atlas.button("✓  Use map center", primary = true) {
            val point = nativeMap?.cameraPosition?.target?.mapPoint()
            if (point != null && isInsideDownloadedMap(point)) {
                val select = chooseReportPoint
                finishMapPointSelection()
                select?.invoke(ReportPoint(point, 0))
            }
        }
        confirm.contentDescription = "Use map center"
        pickerBack = back
        addView(confirm, itemParams(top = 16))
    }
    pickerTarget = android.widget.ImageView(this).apply {
        setImageResource(R.drawable.ic_report_pin)
        setColorFilter(ACCENT)
        background = atlas.surface(PAPER, 22)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }.also { overlay.addView(it, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)) }
    overlay.addView(pickLocation, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        marginStart = dp(18)
        marginEnd = dp(18)
        bottomMargin = dp(8)
    })
    top.addView(trailState, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    val search = button("Search") {
        showPlaceSearch(state) { place ->
            val view = mapView ?: return@showPlaceSearch
            view.getMapAsync { map ->
                if (mapView !== view) return@getMapAsync
                selectedPlace = place
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    place.point.latLng(), maxOf(map.cameraPosition.zoom, 13.5),
                ))
                renderMapHeading()
                if (FieldPlaceDetails.supports(place)) fieldPlaces.show(place)
            }
        }
    }
    val blue = 0xff144fc6.toInt()
    val glass = if (atlas.dark) 0xf21a2937.toInt() else 0xfafcfdff.toInt()
    fun Button.pill(icon: Int, primary: Boolean) {
        val tint = if (primary) Color.WHITE else INK
        val image = buttonIcon(icon, tint)?.apply { setBounds(0, 0, dp(21), dp(21)) }
        setCompoundDrawablesRelative(image, null, null, null)
        setTextColor(tint)
        minimumHeight = dp(if (primary) 52 else 48)
        background = RippleDrawable(ColorStateList.valueOf(0x22144fc6),
            shape(if (primary) blue else glass, 26), null)
        elevation = dp(4).toFloat()
    }
    search.pill(R.drawable.ic_map_search, false)
    val routes = button("Plan a hike") {
        val bounds = nativeMap?.projection?.visibleRegion?.latLngBounds
        fieldRoutes?.open(selectedPlace?.takeIf { bounds?.contains(it.point.latLng()) == true })
    }.apply {
        pill(R.drawable.ic_atlas_route, true)
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }.also { hikeButton = it }

    val settings = mapIcon(R.drawable.cairn_settings, "Settings", group = true) { atlas.showSettings() }.apply {
        background = shape(glass, 22)
        elevation = dp(4).toFloat()
    }
    overlay.addView(settings, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
        topMargin = dp(6)
        marginEnd = dp(16)
    })
    weatherButton = button("") {}.apply {
        background = shape(glass, 22)
        setTextColor(INK)
        visibility = View.GONE
        elevation = dp(3).toFloat()
        overlay.addView(this, FrameLayout.LayoutParams(-2, dp(44), Gravity.TOP or Gravity.START).apply {
            topMargin = dp(94)
            marginStart = dp(16)
        })
    }
    val locate = mapIcon(R.drawable.cairn_locate, "My location", group = true) { locateOnMap() }
    expandRoute = {
        region.fieldRouteSession.route?.let { route ->
            showPanel?.invoke(null)
            frameRoute(route.points, 185)
        }
    }
    var fullscreen = false
    val fit = mapIcon(R.drawable.cairn_fit, "Fit route", group = true) {
        if (fullscreen) routes.performClick() else expandRoute?.invoke()
    }
    val fitRule = View(this).apply { setBackgroundColor(LINE) }
    val rail = column().apply {
        background = shape(glass, 22)
        elevation = dp(4).toFloat()
        clipToOutline = true
        addView(mapIcon(R.drawable.ic_atlas_maps, "Map layers", group = true) { atlas.showLayers() }, dp(44), dp(43))
        addDivider(horizontal = true)
        addView(fit, dp(44), dp(43))
        addView(fitRule, LinearLayout.LayoutParams(dp(23), dp(1)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        fit.visibility = View.GONE
        fitRule.visibility = View.GONE
        addView(locate, dp(44), dp(44))
    }
    val tabs = object : LinearLayout(this@addMapControls) {
        private var start = 0f
        private val tint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = if (atlas.dark) 0x339ec2ff else 0x15144fc6
        }
        private var offset = 0f

        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            val left = paddingLeft + offset
            canvas.drawRoundRect(left, paddingTop.toFloat(), left + getChildAt(0).width, (height - paddingBottom).toFloat(),
                dp(26).toFloat(), dp(26).toFloat(), tint)
            super.dispatchDraw(canvas)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) start = event.x
            return event.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.abs(event.x - start) > dp(5)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val cell = getChildAt(0).width.coerceAtLeast(1)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> offset = (event.x - paddingLeft - cell / 2f).coerceIn(0f, 3f * cell)
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                    offset = 0f
                    if (event.actionMasked == MotionEvent.ACTION_UP && event.y in 0f..height.toFloat()) {
                        getChildAt(((event.x - paddingLeft) / cell).toInt().coerceIn(0, 3)).performClick()
                    }
                }
            }
            invalidate()
            return true
        }
    }.apply {
        background = shape(glass, 30)
        elevation = dp(5).toFloat()
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    fun tab(title: String, icon: Int, selected: Boolean = false, action: () -> Unit): Button {
        val tint = if (selected) (if (atlas.dark) 0xff9ec2ff.toInt() else blue) else INK
        val view = button(title, action = action).apply {
            textSize = 12f
            includeFontPadding = false
            setTextColor(tint)
            setPadding(0, dp(4), 0, dp(4))
            setCompoundDrawables(null, buttonIcon(icon, tint)?.apply { setBounds(0, 0, dp(20), dp(20)) }, null, null)
            compoundDrawablePadding = dp(4)
            isSelected = selected
            background = RippleDrawable(ColorStateList.valueOf(0x22144fc6),
                shape(Color.TRANSPARENT, 26), null)
        }
        tabs.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
        return view
    }
    tab("Map", R.drawable.cairn_map, true) {
        selectedPlace = null
        renderMapHeading()
    }
    tab("Reports", R.drawable.cairn_message) { fieldReports.show(reportBounds(state)) }
    tab("Nearby", R.drawable.ic_atlas_nearby) { showNearby() }
    fun showSaved() {
        val placeIndex = fieldPlaceIndex
        val loading = if (placeIndex?.isCompleted == false) atlas.sheet("Saved").apply {
            note("Loading saved places…")
            show()
        } else null
        scope.launch {
            val index = placeIndex?.await()
            if (loading?.dialog?.isShowing == false || placeIndex !== fieldPlaceIndex) return@launch
            loading?.dialog?.dismiss()
            val sheet = atlas.sheet("Saved")
            if (index == null) {
                sheet.note("Couldn’t open saved places. Check your offline maps.")
                sheet.show()
                return@launch
            }
            if (region.fieldRouteSession.route == null) {
                val path = readSketch()
                if (path.size >= 2) sheet.setting("My drawn path", icon = R.drawable.ic_atlas_route,
                    subtitle = "Unverified straight segments") {
                    sheet.dialog.dismiss()
                    drawPath(path)
                }
                sheet.content(atlas.button("Draw a path") {
                    sheet.dialog.dismiss()
                    drawPath()
                })
            }
            val ids = fieldPlaces.saved
            val savedPlans = fieldRoutes?.savedPlans(index).orEmpty()
            if (ids.isEmpty() && savedPlans.isEmpty()) sheet.note("Use the bookmark on a place or route to find it here.")
            if (savedPlans.isNotEmpty()) sheet.section("Routes")
            for (plan in savedPlans) {
                val hiking = fieldRoutes?.following == true
                sheet.setting(plan.title, icon = R.drawable.ic_atlas_route,
                    subtitle = if (hiking) "End the current hike to open this route" else plan.detail) {
                    if (!hiking && plan.open != null) {
                        sheet.dialog.dismiss()
                        plan.open.invoke()
                    }
                }
            }
            fun entry(place: MountainPlace) {
                val (icon, elevation) = when (place.id) {
                    "way/91744897" -> R.drawable.hut_malyovitsa_winter to "1,976 m"
                    "node/274078291" -> R.drawable.malyovitsa_peak to "2,729 m"
                    else -> (if (place.kind == "hut") R.drawable.cairn_house else R.drawable.cairn_mountain) to null
                }
                sheet.setting(place.displayName, icon = icon, subtitle = elevation) {
                    sheet.dialog.dismiss()
                    fieldPlaces.show(place)
                }
            }
            val places = ids.mapNotNull(index::byId)
            if (places.isNotEmpty()) sheet.section("Places")
            places.forEach(::entry)
            sheet.footer(atlas.secondaryButton("Find a place") {
                sheet.dialog.dismiss()
                search.performClick()
            })
            sheet.show()
        }
    }
    openSaved = ::showSaved
    tab("Saved", R.drawable.cairn_bookmark, action = ::showSaved)
    val pills = object : LinearLayout(this@addMapControls) {
        private var compact: Boolean? = null

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val narrow = width <= dp(276)
            if (compact != narrow) {
                compact = narrow
                val inset = dp(if (narrow) 13 else 22)
                routes.setPadding(inset, 0, inset, 0)
                routes.compoundDrawablePadding = dp(8)
                routes.textSize = if (narrow) 15f else 16f
                search.contentDescription = "Search"
                search.text = if (narrow) "" else "Search"
                search.textSize = 16f
                search.compoundDrawablePadding = if (narrow) 0 else dp(8)
                if (narrow) search.setPadding(dp(13), 0, dp(14), 0)
                else search.setPadding(dp(16), 0, dp(16), 0)
            }
            val needed = listOf(routes, search).sumOf {
                kotlin.math.ceil(it.paint.measureText(it.text.toString())).toInt() +
                    it.compoundPaddingLeft + it.compoundPaddingRight
            }
            val stack = needed + dp(8) > width
            orientation = if (stack) VERTICAL else HORIZONTAL
            (search.layoutParams as LinearLayout.LayoutParams).apply {
                leftMargin = if (stack) 0 else dp(8)
                topMargin = if (stack) dp(6) else 0
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        addView(routes, LinearLayout.LayoutParams(-2, -2))
        addView(search, LinearLayout.LayoutParams(-2, -2))
    }
    val actions = LinearLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        gravity = Gravity.BOTTOM
        setPadding(dp(4), dp(8), dp(4), dp(10))
        addView(pills, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        addView(rail)
    }
    val panelHost = FrameLayout(this).apply { clipChildren = false }
    val bottom = column().apply {
        clipChildren = false
        clipToPadding = false
        addView(mapPanel().also { locationNotice = it },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        addView(actions, LinearLayout.LayoutParams(-1, -2))
        addView(panelHost, LinearLayout.LayoutParams(-1, -2))
        addView(tabs, itemParams(top = 12).apply { height = dp(60) })
    }
    showPanel = { panel ->
        val preview = panel != null && !panel.hiking
        fullscreen = panel == null && region.fieldRouteSession.route != null && !region.fieldRouteSession.following
        search.visibility = if (fullscreen) View.GONE else View.VISIBLE
        if (panel == null) routes.text = when {
            fullscreen -> "Route details"
            region.fieldRouteSession.following -> "Active hike"
            else -> "Plan a hike"
        }
        panelHost.removeAllViews()
        if (panel != null) panelHost.addView(panel, -1, -2)
        pills.visibility = if (panel == null) View.VISIBLE else View.INVISIBLE
        actions.setPadding(dp(4), dp(8), dp(4), dp(if (fullscreen) 78 else if (panel == null) 10 else if (preview) 32 else 28))
        tabs.visibility = if (panel != null || fullscreen) View.GONE else View.VISIBLE
        mapTitleBlock?.visibility = if (panel == null && !fullscreen && fieldRoutes?.following != true) View.VISIBLE else View.GONE
        if (panel?.hiking != true) trailState.visibility = View.GONE
        settings.visibility = View.VISIBLE
        fit.contentDescription = if (fullscreen) "Show details" else "Fit route"
        fit.visibility = if (preview || fullscreen) View.VISIBLE else View.GONE
        fitRule.visibility = fit.visibility
        actions.visibility = if (panel != null && resources.configuration.screenHeightDp < 640) View.GONE else View.VISIBLE
    }
    overlay.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        marginStart = dp(12)
        marginEnd = dp(12)
        bottomMargin = dp(12)
    })
}

internal fun MainActivity.updateWeather() {
    val button = weatherButton ?: return
    weatherJob?.cancel()
    button.visibility = View.GONE
    if (sketchTap != null || mapNetwork == null || chooseReportPoint != null || region.fieldRouteSession.following) return
    val center = nativeMap?.cameraPosition?.target ?: return
    val point = org.trailmesh.app.maps.MapPoint(
        kotlin.math.round(center.latitude * 100).toLong() * 100_000,
        kotlin.math.round(center.longitude * 100).toLong() * 100_000,
    )
    val weather = org.trailmesh.app.maps.PlaceWeather(this, atlas, point, null)
    weatherJob = scope.launch {
        kotlinx.coroutines.delay(800)
        while (true) {
            val hour = weather.current()
            if (hour != null && allowedNetwork() != null && chooseReportPoint == null && !region.fieldRouteSession.following) {
                button.text = "${hour.temperature}°"
                button.contentDescription = "Map forecast, ${hour.temperature} degrees Celsius"
                button.visibility = View.VISIBLE
                button.setOnClickListener {
                    val sheet = atlas.sheet("Weather")
                    sheet.content(weather.panel {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://open-meteo.com/")))
                    })
                    sheet.show()
                }
            } else button.visibility = View.GONE
            kotlinx.coroutines.delay(1_800_000)
        }
    }
}
