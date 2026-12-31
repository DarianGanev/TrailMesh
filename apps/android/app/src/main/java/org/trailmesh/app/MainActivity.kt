package org.trailmesh.app

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.trailmesh.app.maps.CairnRoutePanel
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.FIELD_LOCATION_REQUEST
import org.trailmesh.app.maps.FieldLocation
import org.trailmesh.app.maps.FieldMapLayers
import org.trailmesh.app.maps.FieldPlaceDetails
import org.trailmesh.app.maps.FieldReports
import org.trailmesh.app.maps.FieldRoutes
import org.trailmesh.app.maps.MapPoint
import org.trailmesh.app.maps.MountainPlace
import org.trailmesh.app.maps.MountainRegions
import org.trailmesh.app.maps.NativeValhallaFactory
import org.trailmesh.app.maps.OfflineMapViewport
import org.trailmesh.app.maps.PlaceIndex
import org.trailmesh.app.maps.RegionRouter
import org.trailmesh.app.maps.RegionStore
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.RouteParser
import org.trailmesh.app.maps.displayName
import org.trailmesh.app.maps.latLng
import org.trailmesh.app.maps.mapPoint
import org.trailmesh.app.persistence.ReportBounds
import org.trailmesh.app.persistence.StoredReport
import org.trailmesh.app.session.FIELD_NEARBY_NOTIFICATION_REQUEST
import org.trailmesh.app.session.FIELD_NEARBY_PERMISSION_REQUEST
import org.trailmesh.app.session.FieldReportUpdates
import org.trailmesh.app.session.FieldSessionPanel
import org.trailmesh.app.session.ReportSessionService

class MainActivity : Activity() {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val atlas by lazy { AtlasUi(
        this, ::showOfflineMaps, ::showSavedReports, ::showMapCredits, ::showDiagnostics,
        { region.state.value is ExploreRegionState.Ready }, ::applyLayers,
        mapHeaderVisible = { visible -> mapControls?.alpha = if (visible) 0f else 1f },
    ) }
    internal val PAPER get() = atlas.paper
    internal val INK get() = atlas.ink
    internal val MUTED get() = atlas.muted
    internal val ACCENT get() = atlas.action
    internal val LINE get() = atlas.line
    internal lateinit var region: MountainRegions
        private set
    internal lateinit var root: LinearLayout
        private set
    private lateinit var header: LinearLayout
    internal lateinit var content: FrameLayout
        private set
    private val systemInsets = Rect()
    internal var stopOverlay: FrameLayout? = null
        private set
    internal var openSaved: (() -> Unit)? = null
    internal var mapControls: FrameLayout? = null
        private set
    internal var mapView: MapView? = null
        private set
    internal var nativeMap: MapLibreMap? = null
        private set
    internal var restoredCamera: CameraPosition? = null
    private var started = false
    internal var resumed = false
        private set
    internal var fieldLayers: FieldMapLayers? = null
        private set
    internal var fieldPlaceIndex: Deferred<PlaceIndex?>? = null
        private set
    internal var placeTap: Job? = null
        private set
    internal var fieldRoutes: FieldRoutes? = null
    internal val fieldReports by lazy {
        FieldReports(this, atlas, scope, { picked, cancelled ->
            startMapPointSelection(picked, cancelled)
        }, { result ->
            requestReportLocation { point ->
                val installed = region.state.value as? ExploreRegionState.Ready
                result(point?.takeIf { installed?.contains(it.point) == true })
            }
        }, { point ->
            fieldRoutes?.pauseCentering()
            centerOn(point)
        }, ::refreshFieldReports) { point ->
            val maps = region.state.value as? ExploreRegionState.Ready
            maps?.contains(point) ?: true
        }
    }
    internal val fieldPlaces by lazy {
        FieldPlaceDetails(this, atlas, ::showPlaceReports, { place ->
            fieldRoutes?.planFromLocation(place)
        }, ::focusPlace, { place ->
            mapReports.count { RouteParser.distance(place.point, MapPoint(it.latE7, it.lonE7)) <= 1000 }
        }, { fieldRoutes?.following == false }, { location.current()?.mapPoint() })
    }
    internal val location by lazy { FieldLocation(this, ::showLocation) }
    internal var locationRequested = false
    internal var locationOneShot: ((ReportPoint?) -> Unit)? = null
    internal var locationTimeout: Job? = null
    internal var fixExpiry: Job? = null
    internal var locationPermissionPending = false
    internal var reportRefresh: Job? = null
    internal var reportExpiry: Job? = null
    internal var fieldActionButtons = emptyList<View>()
        private set
    internal val wantsContinuousLocation: Boolean
        get() = locationRequested || fieldRoutes?.following == true
    internal var mapReports: List<StoredReport> = emptyList()
    internal var chooseReportPoint: ((ReportPoint) -> Unit)? = null
    internal var nearbyArea: MapPoint? = null
    internal var cancelMapPicking: (() -> Unit)? = null
    internal var pickerHeading: TextView? = null
    internal var pickerHint: TextView? = null
    internal var areaDiagram: View? = null
    internal var pickerBack: View? = null
    internal var pickerTarget: View? = null
    internal val hiddenForPicker = mutableListOf<View>()
    internal var showPanel: ((CairnRoutePanel?) -> Unit)? = null
    internal var guidancePanel: View? = null
    internal var guidanceDestination: TextView? = null
    internal var guidance: TextView? = null
    internal var locationNotice: LinearLayout? = null
    private var mapHeading: TextView? = null
    private var mapRegionHeading: TextView? = null
    internal var mapTitleBlock: View? = null
        private set
    internal var hikeButton: Button? = null
    internal var selectedPlace: MountainPlace? = null
    private val reportClockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_TIME_CHANGED) refreshFieldReports()
        }
    }
    internal var pickLocation: LinearLayout? = null
    internal var progressBar: ProgressBar? = null
    internal var progressText: TextView? = null
    internal var nearbyPanel: FieldSessionPanel? = null
    private var showNearbyOnResume = false
    private var refreshAfterReceive: Job? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (atlas.dark) R.style.TrailMesh_Dark else R.style.TrailMesh)
        super.onCreate(savedInstanceState)
        showNearbyOnResume = savedInstanceState == null && intent.action == ReportSessionService.OPEN_NEARBY
        restoredCamera = savedInstanceState?.getParcelable(CAMERA_STATE)
        region = lastNonConfigurationInstance as? MountainRegions
            ?: MountainRegions(applicationContext)

        root = column().apply { setBackgroundColor(PAPER) }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    if (atlas.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                        View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
                systemInsets.set(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                systemInsets.set(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            updateInsets()
            insets
        }

        header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(20), 0, dp(20), 0)
        }
        header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        header.addView(mapIcon(R.drawable.ic_atlas_settings, "Settings") { atlas.showSettings() },
            LinearLayout.LayoutParams(dp(46), dp(46)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        val screen = FrameLayout(this).apply { addView(root, FrameLayout.LayoutParams(-1, -1)) }
        setContentView(screen)
        if (Build.VERSION.SDK_INT >= 30) {
            val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (atlas.dark) 0 else lightBars, lightBars)
        }

        scope.launch { region.state.collect(::render) }
        if (savedInstanceState == null && !showNearbyOnResume) {
            val showMapCredit = !atlasPreferences.getBoolean("launch_map_credit_seen", false)
            val launch = column().apply {
                gravity = Gravity.CENTER
                isClickable = true
                setBackgroundColor(0xFF122D26.toInt())
                addView(AtlasLaunchMark(this@MainActivity).apply {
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
        } else if (!showNearbyOnResume && !atlasPreferences.getBoolean("welcome_complete", false)) {
            root.post { if (!isFinishing && !isDestroyed) atlas.showWelcome() }
        }
        scope.launch {
            FieldReportUpdates.committed.collect {
                if (refreshAfterReceive?.isActive != true) refreshAfterReceive = scope.launch {
                    delay(350L)
                    refreshFieldReports()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != ReportSessionService.OPEN_NEARBY) return
        if (resumed) showNearby() else showNearbyOnResume = true
    }

    override fun onRetainNonConfigurationInstance(): Any = region

    @Deprecated("Debug map diagnostic result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == MAP_DIAGNOSTICS) region.refreshAfterDiagnostics()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        (nativeMap?.cameraPosition ?: restoredCamera)?.let { outState.putParcelable(CAMERA_STATE, it) }
    }

    override fun onStart() {
        super.onStart()
        started = true
        val clockChanges = IntentFilter(Intent.ACTION_TIME_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(reportClockChanged, clockChanges, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(reportClockChanged, clockChanges)
        }
        mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        mapView?.onResume()
        if (fieldLayers != null && (wantsContinuousLocation || locationOneShot != null)) {
            if (location.hasPermission()) startFieldLocation()
            else if (!locationPermissionPending) fieldRoutes?.locationUnavailable()
        }
        refreshFieldReports()
        if (showNearbyOnResume) {
            showNearbyOnResume = false
            showNearby()
        }
    }

    override fun onPause() {
        resumed = false
        location.stop()
        locationTimeout?.cancel()
        fixExpiry?.cancel()
        fieldLayers?.showLocation(null)
        fieldRoutes?.locationPaused()
        reportRefresh?.cancel()
        reportExpiry?.cancel()
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        started = false
        unregisterReceiver(reportClockChanged)
        mapView?.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    override fun onDestroy() {
        nearbyPanel?.close()
        nearbyPanel = null
        scope.cancel()
        atlas.close()
        destroyMap()
        if (!isChangingConfigurations) region.close()
        super.onDestroy()
    }

    internal fun destroyMap() {
        fieldPlaces.close()
        placeTap?.cancel()
        fieldPlaceIndex?.cancel()
        fieldPlaceIndex = null
        fieldRoutes?.close()
        fieldRoutes = null
        fieldLayers = null
        fieldReports.close()
        reportRefresh?.cancel()
        reportExpiry?.cancel()
        fieldActionButtons = emptyList()
        mapReports = emptyList()
        location.stop()
        locationTimeout?.cancel()
        fixExpiry?.cancel()
        locationRequested = false
        locationOneShot = null
        chooseReportPoint = null
        cancelMapPicking = null
        pickerHeading = null
        pickerHint = null
        areaDiagram = null
        pickerBack = null
        pickerTarget = null
        hiddenForPicker.clear()
        showPanel = null
        guidancePanel = null
        guidanceDestination = null
        guidance = null
        mapHeading = null
        mapRegionHeading = null
        mapTitleBlock = null
        locationNotice = null
        hikeButton = null
        selectedPlace = null
        pickLocation = null
        stopOverlay = null
        openSaved = null
        mapControls = null
        val view = mapView ?: return
        mapView = null
        nativeMap = null
        if (resumed) view.onPause()
        if (started) view.onStop()
        view.onDestroy()
    }

    internal fun render(state: ExploreRegionState) {
        if (state is ExploreRegionState.Installing && progressBar != null) {
            updateProgress(state.progress)
            return
        }
        progressBar = null
        progressText = null
        destroyMap()
        content.removeAllViews()
        val showingMap = state is ExploreRegionState.Ready
        header.visibility = if (showingMap) View.GONE else View.VISIBLE
        updateInsets()
        when (state) {
            ExploreRegionState.Checking -> showPanel(
                "Checking for offline maps", "",
            )
            ExploreRegionState.Available -> showPanel(
                if (region.catalog.any(region::saved)) "Choose an offline map" else "No maps downloaded",
                "Choose a region to see trails and plan hikes offline.",
                "Browse offline maps",
                icon = R.drawable.ic_atlas_download,
                showSharing = true,
                action = ::showOfflineMaps,
            )
            ExploreRegionState.Damaged -> showPanel(
                "The saved map couldn’t be opened",
                "Download a fresh copy of ${region.selected.name} to use the map offline.",
                "Replace download",
                "64 MB · Internet required",
            ) { region.download() }
            is ExploreRegionState.Installing -> showDownload(state.progress)
            ExploreRegionState.Cancelling -> showPanel(
                "Cancelling download", "Your download will stop as soon as the current request finishes.",
            )
            is ExploreRegionState.Failed -> showFailure(state)
            is ExploreRegionState.Ready -> showMap(state)
        }
    }

    private fun updateInsets() {
        val mapIsVisible = header.visibility == View.GONE
        val tallDisplay = resources.configuration.screenHeightDp >= 780
        root.setPadding(
            systemInsets.left, if (mapIsVisible) 0 else maxOf(systemInsets.top, if (tallDisplay) dp(48) else 0),
            systemInsets.right, if (mapIsVisible) 0 else systemInsets.bottom,
        )
        val topInset = maxOf(systemInsets.top, dp(44))
        val bottomInset = (systemInsets.bottom - dp(12)).coerceAtLeast(0)
        mapControls?.setPadding(0, topInset, 0, bottomInset)
        // The camera target is at the center of the unpadded map.
        pickerTarget?.translationY = (bottomInset - topInset) / 2f
    }

    private fun showMap(state: ExploreRegionState.Ready) {
        val canvas = FrameLayout(this).apply { setBackgroundColor(MAP_PAPER) }
        content.addView(canvas, FrameLayout.LayoutParams(-1, -1))
        val controls = FrameLayout(this).apply { clipToPadding = false }
        mapControls = controls
        val wash = View(this).apply {
            val color = if (atlas.dark) 0xFF172527.toInt() else 0x88EEFAFA.toInt()
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(color, color and 0x00FFFFFF))
        }
        val top = column()
        controls.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            marginStart = dp(16)
            marginEnd = dp(72)
            topMargin = dp(7)
        })
        val regionName = if (state.region.manifest.id == "rila") "Rila" else state.region.manifest.name
        val regionTitle = column().apply {
            mapRegionHeading = label(regionName, 15f, MUTED, true).apply {
                visibility = View.GONE
            }.also(::addView)
            mapHeading = label(regionName, 32f, bold = true).apply {
                letterSpacing = -.035f
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }.also(::addView)
        }
        val status = label("Opening map…", 14f, MUTED).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        regionTitle.addView(status)
        top.addView(regionTitle, LinearLayout.LayoutParams(-2, -2))
        mapTitleBlock = regionTitle

        fieldActionButtons = addMapControls(controls, top, state)
        updateInsets()

        // Fit the valley between the heading and dock using the DEM's z12 projection.
        val metrics = resources.displayMetrics
        val width = (content.width.takeIf { it > 0 } ?: metrics.widthPixels) / metrics.density
        val height = (content.height.takeIf { it > 0 } ?: metrics.heightPixels) / metrics.density
        val scale = minOf((width - 132) / 355, (height - 240) / 714).coerceIn(.16f, 1f)
        val mountain = region.selected
        val initial = restoredCamera ?: CameraPosition.Builder()
            .target(LatLng(mountain.latitude + .0001628 / scale, mountain.longitude))
            .zoom(12 + kotlin.math.log2(2400.0 * scale / 512))
            .build()
        restoredCamera = null
        try {
            MapLibre.getInstance(applicationContext)
            val view = MapView(
                this,
                MapLibreMapOptions.createFromAttributes(this)
                    .camera(initial)
                    .attributionEnabled(false)
                    .logoEnabled(false)
                    .compassEnabled(false)
                    .rotateGesturesEnabled(false)
                    .tiltGesturesEnabled(false)
                    .maxZoomPreference(17.0)
                    .textureMode(true)
                    .asyncRendererCleanup(false)
                    .foregroundLoadColor(MAP_PAPER),
            )
            mapView = view
            canvas.addView(view, FrameLayout.LayoutParams(-1, -1))
            canvas.addView(wash, FrameLayout.LayoutParams(-1, dp(154), Gravity.TOP))
            stopOverlay = FrameLayout(this).also { canvas.addView(it, FrameLayout.LayoutParams(-1, -1)) }
            canvas.addView(controls, FrameLayout.LayoutParams(-1, -1))
            view.onCreate(null)
            if (started) view.onStart()
            if (resumed) view.onResume()
            view.addOnDidFailLoadingMapListener {
                view.post {
                    if (mapView === view) showMapError(state)
                }
            }
            view.addOnDidFinishRenderingMapListener(object : MapView.OnDidFinishRenderingMapListener {
                override fun onDidFinishRenderingMap(fullyRendered: Boolean) {
                    if (fullyRendered && mapView === view) {
                        view.removeOnDidFinishRenderingMapListener(this)
                        status.visibility = View.GONE
                        fieldActionButtons.forEach { it.isEnabled = true }
                    }
                }
            })
            view.getMapAsync { map ->
                if (mapView === view) {
                    nativeMap = map
                    map.setLatLngBoundsForCameraTarget(bounds(state))
                    var viewport: OfflineMapViewport? = null
                    fun updateViewport() {
                        if (mapView !== view || view.width == 0 || view.height == 0) return
                        val density = resources.displayMetrics.density.toDouble()
                        val resizedViewport = OfflineMapViewport(
                            state.extent, view.width / density, view.height / density,
                        )
                        viewport = resizedViewport
                        map.setMinZoomPreference(resizedViewport.minimumZoom.coerceIn(0.0, map.maxZoomLevel))
                        constrainMapCamera(map, resizedViewport)
                    }
                    view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) updateViewport()
                    }
                    map.addOnCameraMoveListener { if (mapView === view) positionStops(map) }
                    map.addOnCameraIdleListener {
                        if (mapView === view && !constrainMapCamera(map, viewport)) {
                            fieldLayers?.fitPlaceLabels(map, view.width, view.height, resources.displayMetrics.density)
                            renderMapHeading()
                        }
                    }
                    updateViewport()
                    map.setStyle(
                        Style.Builder().fromJson(state.style)
                            .withImage("hut-caption", mapCaption("Malyovitsa Hut", "1,976 m", right = true))
                            .withImage("peak-caption", mapCaption("Malyovitsa Peak", "2,729 m"))
                            .withImage("lake-caption", mapCaption("Elenino Lake"))
                            .withImage("trailmesh-hut", requireNotNull(getDrawable(R.drawable.ic_map_hut)))
                            .withImage("trailmesh-peak", requireNotNull(getDrawable(R.drawable.ic_map_peak))),
                    ) { style ->
                        if (mapView === view) prepareFieldMap(state, map, style)
                    }
                }
            }
        } catch (_: RuntimeException) {
            showMapError(state)
        }
    }

    private fun showMapError(state: ExploreRegionState.Ready) {
        destroyMap()
        content.removeAllViews()
        header.visibility = View.VISIBLE
        updateInsets()
        showPanel("The map didn’t open", "${region.selected.name} is saved on this phone.", "Try again") { render(state) }
    }

    private fun constrainMapCamera(map: MapLibreMap, viewport: OfflineMapViewport?): Boolean {
        viewport ?: return false
        val camera = map.cameraPosition
        val target = camera.target ?: return false
        val zoom = maxOf(camera.zoom, map.minZoomLevel)
        val center = viewport.center(target.latitude, target.longitude, zoom)
        if (kotlin.math.abs(center.latitude - target.latitude) < 1e-7 &&
            kotlin.math.abs(center.longitude - target.longitude) < 1e-7 && zoom == camera.zoom
        ) return false
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.latitude, center.longitude), zoom))
        return true
    }

    internal fun LinearLayout.addDivider(horizontal: Boolean) {
        addView(View(this@MainActivity).apply { setBackgroundColor(LINE) },
            if (horizontal) LinearLayout.LayoutParams(-1, dp(1)).apply {
                marginStart = dp(11)
                marginEnd = dp(11)
            } else LinearLayout.LayoutParams(dp(1), dp(24)))
    }

    internal fun buttonIcon(drawable: Int, tint: Int) = getDrawable(drawable)?.mutate()?.apply {
        setTint(tint)
        setBounds(0, 0, dp(18), dp(18))
    }

    internal fun Button.withControlIcon(drawable: Int, tint: Int = INK) {
        setCompoundDrawablesRelative(buttonIcon(drawable, tint), null, null, null)
        compoundDrawablePadding = dp(7)
    }

    private fun Button.styleMapAction(drawable: Int, tint: Int = INK) {
        withControlIcon(drawable, tint)
        val wide = resources.configuration.screenWidthDp >= 380
        val inset = if (wide) 10 else 6
        textSize = if (wide) 15f else 14f
        compoundDrawablePadding = dp(5)
        setPaddingRelative(dp(inset), dp(8), dp(inset), dp(8))
    }

    private fun sharingRow(reports: Button) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = mapSurface(20)
        clipToOutline = true
        elevation = dp(3).toFloat()
        addView(reports)
        addDivider(horizontal = false)
        addView(button("Nearby") { showNearby() }.apply { styleMapAction(R.drawable.ic_atlas_nearby) })
    }

    internal fun showEmptySharingActions() {
        val reports = button("Reports") {
            fieldReports.show(ReportBounds(), withoutMap = ::showOfflineMaps)
        }.apply { styleMapAction(R.drawable.ic_atlas_reports) }
        content.addView(sharingRow(reports), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
            bottomMargin = dp(if (resources.configuration.screenHeightDp >= 780) 34 else 12)
        })
    }

    internal fun renderMapHeading() {
        val visibleBounds = nativeMap?.projection?.visibleRegion?.latLngBounds
        val place = selectedPlace?.takeIf { visibleBounds?.contains(it.point.latLng()) == true }
        mapRegionHeading?.visibility = if (place == null) View.GONE else View.VISIBLE
        mapHeading?.text = place?.name ?: mapRegionHeading?.text
        mapHeading?.textSize = if (place == null) 32f else 34f
    }

    // The offline glyph pack only includes the regular face.
    private fun mapCaption(name: String, height: String? = null, right: Boolean = false): android.graphics.Bitmap {
        val scale = resources.displayMetrics.density
        val lake = height == null
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (lake) android.graphics.Typeface.create("serif", 2) else android.graphics.Typeface.DEFAULT_BOLD
            textSize = if (lake) 15f else 14f
            color = if (lake) 0xff296881.toInt() else 0xff10293a.toInt()
            textAlign = if (right) android.graphics.Paint.Align.RIGHT else android.graphics.Paint.Align.LEFT
            setShadowLayer(2f, 0f, 0f, Color.WHITE)
        }
        val width = kotlin.math.ceil(paint.measureText(name)).toInt() + 6
        val bitmap = android.graphics.Bitmap.createBitmap(resources.displayMetrics, dp(width), dp(if (lake) 22 else 36),
            android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.scale(scale, scale)
        val x = if (right) width - 3f else 3f
        canvas.drawText(name, x, if (lake) 16f else 15f, paint)
        if (height != null) {
            paint.typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            paint.textSize = 12f
            canvas.drawText(height, x, 30f, paint)
        }
        return bitmap
    }

    private fun applyLayers() {
        val style = nativeMap?.style ?: return
        fun toggle(key: String, vararg ids: String) {
            val value = if (atlasPreferences.getBoolean(key, true)) "visible" else "none"
            val extras = (region.state.value as? ExploreRegionState.Ready)?.maps.orEmpty().drop(1)
            ids.flatMap { base -> listOf(base) + extras.map { "$base:${it.manifest.id}" } }.forEach { id ->
                style.getLayer(id)?.setProperties(org.maplibre.android.style.layers.PropertyFactory.visibility(value))
            }
        }
        toggle("terrain", "mountain-relief", "malyovitsa-contours")
        toggle("peaks", "peaks", "peak-caption")
        toggle("reports", "field-report-points", "report-mark", "field-report-selection-ring")
    }

    private fun prepareFieldMap(state: ExploreRegionState.Ready, map: MapLibreMap, style: Style) {
        val layers = FieldMapLayers(style)
        fieldLayers = layers
        applyLayers()
        mapView?.let { layers.fitPlaceLabels(map, it.width, it.height, resources.displayMetrics.density) }
        fieldPlaceIndex?.cancel()
        val places = loadPlaceIndex(state)
        fieldPlaceIndex = places
        val manifest = state.region.manifest
        fieldRoutes = FieldRoutes(this, scope, RegionRouter(
            RegionStore(File(filesDir, "offline-regions")), manifest.id, manifest.revision,
            NativeValhallaFactory(cacheDir),
        ).apply {
            catalog = region.catalog
            coverage = state.coverage
        }, region.fieldRouteSession, atlas, { heading, back, current, select -> showPlaceSearch(state, heading, back, current, select) },
            { result -> requestReportLocation { result(it?.point?.takeIf(::isInsideDownloadedMap)) } },
            ::showHikingRoute, ::showGuidance,
            ::startFieldLocation, ::releaseUnusedLocation, { showPanel?.invoke(it) }, ::showRouteReports, ::markStops,
            { frameRoute(it, 510) }, { openSaved?.invoke() },
        )
        map.addOnMapClickListener { coordinate ->
            placeTap?.cancel()
            val select = chooseReportPoint
            if (select != null) {
                val point = coordinate.mapPoint()
                if (state.contains(point)) {
                    finishMapPointSelection()
                    select(ReportPoint(point, 0))
                }
                return@addOnMapClickListener true
            }
            val ids = FieldMapLayers.tappedReports(map, coordinate, dp(18).toFloat())
            val now = System.currentTimeMillis()
            val matches = mapReports.filter { it.bundleID in ids && it.isCurrentAt(now) }
            when (matches.size) {
                0 -> {
                    val rendered = FieldMapLayers.tappedPlace(map, coordinate, dp(20).toFloat(), state.coverage)
                        ?: return@addOnMapClickListener false
                    placeTap = scope.launch {
                        val place = withContext(Dispatchers.Default) {
                            places.await()?.resolveRendered(rendered) ?: rendered
                        }
                        if (fieldLayers !== layers || chooseReportPoint != null || !hasWindowFocus()) return@launch
                        selectedPlace = place
                        renderMapHeading()
                        if (FieldPlaceDetails.supports(place)) fieldPlaces.show(place)
                        else fieldRoutes?.planFromLocation(place)
                    }
                    true
                }
                1 -> {
                    openMapReport(matches.single())
                    true
                }
                else -> {
                    AlertDialog.Builder(this).setTitle("Reports at this spot")
                        .setItems(matches.map { fieldReports.reportTitle(it) }.toTypedArray()) { _, index ->
                            openMapReport(matches[index])
                        }.setNegativeButton("Close", null).show()
                    true
                }
            }
        }
        fieldRoutes?.restoreMap()
        if (resumed) {
            if (wantsContinuousLocation && location.hasPermission()) startFieldLocation()
            else if (wantsContinuousLocation) fieldRoutes?.locationUnavailable()
            scheduleReports(state)
        }
    }

    @Deprecated("Used for back navigation on the current View-based Explore screen")
    override fun onBackPressed() {
        when {
            chooseReportPoint != null -> cancelMapPointSelection()
            fieldRoutes?.panelOpen == true -> fieldRoutes?.closePanel()
            else -> super.onBackPressed()
        }
    }

    private fun showGuidance(text: String?) {
        val following = fieldRoutes?.following == true
        val route = region.fieldRouteSession.route
        val instruction = text.orEmpty()
        val panelOpen = fieldRoutes?.panelOpen == true
        mapTitleBlock?.visibility = if (following || panelOpen) View.GONE else View.VISIBLE
        guidancePanel?.visibility = if (following || (!panelOpen && instruction.isNotEmpty())) View.VISIBLE else View.GONE
        guidanceDestination?.apply {
            this.text = region.fieldRouteSession.destination?.displayName.orEmpty()
            visibility = if (following) View.VISIBLE else View.GONE
        }
        hikeButton?.text = when {
            following -> "Active hike"
            route != null -> "Route preview"
            else -> "Plan a hike"
        }
        guidance?.apply {
            if (this.text.toString() != instruction) this.text = instruction
            visibility = if (instruction.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(request, permissions, grants)
        if (request == FIELD_NEARBY_PERMISSION_REQUEST) {
            nearbyPanel?.permissionsResult()
            return
        }
        if (request == FIELD_NEARBY_NOTIFICATION_REQUEST) {
            nearbyPanel?.notificationPermissionResult()
            return
        }
        if (request != FIELD_LOCATION_REQUEST) return
        locationPermissionPending = false
        if (grants.any { it == PackageManager.PERMISSION_GRANTED }) {
            if (wantsContinuousLocation || locationOneShot != null) startFieldLocation()
        } else {
            locationRequested = false
            fieldRoutes?.locationUnavailable()
            finishLocationRequest(null)
        }
    }

    internal fun mapIcon(icon: Int, description: String, group: Boolean = false, action: (View) -> Unit) =
        android.widget.ImageButton(this, null, android.R.attr.borderlessButtonStyle).apply {
            setImageResource(icon)
            setColorFilter(INK)
            contentDescription = description
            background = RippleDrawable(
                ColorStateList.valueOf(if (atlas.dark) 0x33FFFFFF else 0x23001D42),
                if (group) null else mapSurface(24),
                if (group) shape(Color.WHITE, 0) else null,
            )
            setOnClickListener(action)
        }

    private fun mapSurface(radius: Int) = shape(PAPER, radius).apply { setStroke(dp(1), LINE) }

    internal fun mapPanel() = column().apply {
        val fill = if (atlas.palette.appearance == AtlasAppearance.CONTRAST) PAPER
            else (PAPER and 0x00FFFFFF) or 0xED000000.toInt()
        background = shape(fill, 28)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        elevation = dp(3).toFloat()
        visibility = View.GONE
    }

    internal fun bounds(state: ExploreRegionState.Ready) = state.extent.let {
        LatLngBounds.from(it.north / 1e7, it.east / 1e7, it.south / 1e7, it.west / 1e7)
    }

    @Suppress("DEPRECATION")
    private fun showDiagnostics() {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val options = arrayOf("Report session diagnostics", "Map diagnostics")
        val activities = arrayOf("session.ReportDiagnosticsActivity", "maps.MapsDiagnosticsActivity")
        AlertDialog.Builder(this)
            .setTitle("Developer tools")
            .setItems(options) { _, which ->
                val intent = Intent().setClassName(this, "$packageName.${activities[which]}")
                if (which == 1) startActivityForResult(intent, MAP_DIAGNOSTICS)
                else startActivity(intent)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    internal fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    internal fun label(value: String, size: Float, color: Int = INK, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setLineSpacing(dp(3).toFloat(), 1f)
        }

    internal fun button(value: String, primary: Boolean = false, action: () -> Unit) =
        Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = value
            isAllCaps = false
            textSize = 15f
            setTextColor(if (primary) Color.WHITE else INK)
            minimumWidth = 0
            minWidth = 0
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            if (primary) {
                background = RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF), shape(ACCENT, 13), null,
                )
            }
            setOnClickListener { action() }
        }

    internal fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    internal fun itemParams(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    internal fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val CAMERA_STATE = "explore.camera"
        const val MAP_DIAGNOSTICS = 1
        val MAP_PAPER = Color.rgb(223, 233, 225)
    }
}
