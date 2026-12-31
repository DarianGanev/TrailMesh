package org.trailmesh.app

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.provider.Settings
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.WindowManager
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.trailmesh.app.maps.OfflineMapViewport
import org.trailmesh.app.maps.ExploreRegionState
import org.trailmesh.app.maps.MapError
import org.trailmesh.app.maps.MapFailure
import org.trailmesh.app.maps.MountainPlace
import org.trailmesh.app.maps.RegionInstallProgress
import kotlinx.coroutines.flow.first
import org.trailmesh.app.maps.MountainRegions
import org.trailmesh.app.maps.FIELD_LOCATION_REQUEST
import org.trailmesh.app.maps.FieldLocation
import org.trailmesh.app.maps.FieldMapLayers
import org.trailmesh.app.maps.FieldPlaceDetails
import org.trailmesh.app.maps.displayName
import org.trailmesh.app.maps.RouteParser
import org.trailmesh.app.maps.PlaceIndex
import org.trailmesh.app.maps.matchPosition
import org.trailmesh.app.maps.FieldReports
import org.trailmesh.app.maps.CairnRoutePanel
import org.trailmesh.app.maps.FieldRoutes
import org.trailmesh.app.maps.HikingRoute
import org.trailmesh.app.maps.MapPoint
import org.trailmesh.app.maps.NativeValhallaFactory
import org.trailmesh.app.maps.RegionRouter
import org.trailmesh.app.maps.RegionStore
import org.trailmesh.app.maps.ReportPoint
import org.trailmesh.app.maps.latLng
import org.trailmesh.app.maps.mapPoint
import org.trailmesh.app.maps.reportAccuracy
import org.trailmesh.app.maps.remainingFreshMillis
import org.trailmesh.app.relevance.Area
import org.trailmesh.app.relevance.GeoPoint
import org.trailmesh.app.relevance.RelevanceContext
import org.trailmesh.app.session.FIELD_NEARBY_NOTIFICATION_REQUEST
import org.trailmesh.app.session.FIELD_NEARBY_PERMISSION_REQUEST
import org.trailmesh.app.session.FieldReportUpdates
import org.trailmesh.app.session.FieldSessionPanel
import org.trailmesh.app.session.FieldSessionPlan
import org.trailmesh.app.session.ReportSessionService
import org.trailmesh.app.persistence.ReportBounds
import org.trailmesh.app.persistence.StoredReport

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val atlas by lazy { AtlasUi(
        this, ::showOfflineMaps, ::showSavedReports, ::showMapCredits, ::showDiagnostics,
        { region.state.value is ExploreRegionState.Ready }, ::applyLayers,
        mapHeaderVisible = { visible -> mapControls?.alpha = if (visible) 0f else 1f },
    ) }
    private val PAPER get() = atlas.paper
    private val INK get() = atlas.ink
    private val MUTED get() = atlas.muted
    private val ACCENT get() = atlas.action
    private val LINE get() = atlas.line
    private lateinit var region: MountainRegions
    private lateinit var root: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var content: FrameLayout
    private val systemInsets = Rect()
    private var stopOverlay: FrameLayout? = null
    private var openSaved: (() -> Unit)? = null
    private var mapControls: FrameLayout? = null
    private var mapView: MapView? = null
    private var nativeMap: MapLibreMap? = null
    private var restoredCamera: CameraPosition? = null
    private var started = false
    private var resumed = false
    private var fieldLayers: FieldMapLayers? = null
    private var fieldPlaceIndex: Deferred<PlaceIndex?>? = null
    private var placeTap: Job? = null
    private var fieldRoutes: FieldRoutes? = null
    private val fieldReports by lazy {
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
    private val fieldPlaces by lazy {
        FieldPlaceDetails(this, atlas, ::showPlaceReports, { place ->
            fieldRoutes?.planFromLocation(place)
        }, ::focusPlace, { place ->
            mapReports.count { RouteParser.distance(place.point, MapPoint(it.latE7, it.lonE7)) <= 1000 }
        }, { fieldRoutes?.following == false }, { location.current()?.mapPoint() })
    }
    private val location by lazy { FieldLocation(this, ::showLocation) }
    private var locationRequested = false
    private var locationOneShot: ((ReportPoint?) -> Unit)? = null
    private var locationTimeout: Job? = null
    private var fixExpiry: Job? = null
    private var locationPermissionPending = false
    private var reportRefresh: Job? = null
    private var reportExpiry: Job? = null
    private var fieldActionButtons = emptyList<View>()
    private val wantsContinuousLocation: Boolean
        get() = locationRequested || fieldRoutes?.following == true
    private var mapReports: List<StoredReport> = emptyList()
    private var chooseReportPoint: ((ReportPoint) -> Unit)? = null
    private var nearbyArea: MapPoint? = null
    private var cancelMapPicking: (() -> Unit)? = null
    private var pickerHeading: TextView? = null
    private var pickerHint: TextView? = null
    private var areaDiagram: View? = null
    private var pickerBack: View? = null
    private var pickerTarget: View? = null
    private val hiddenForPicker = mutableListOf<View>()
    private var showPanel: ((CairnRoutePanel?) -> Unit)? = null
    private var guidancePanel: View? = null
    private var guidanceDestination: TextView? = null
    private var guidance: TextView? = null
    private var locationNotice: LinearLayout? = null
    private var mapHeading: TextView? = null
    private var mapRegionHeading: TextView? = null
    private var mapTitleBlock: View? = null
    private var hikeButton: Button? = null
    private var selectedPlace: MountainPlace? = null
    private val reportClockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_TIME_CHANGED) refreshFieldReports()
        }
    }
    private var pickLocation: LinearLayout? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null
    private var nearbyPanel: FieldSessionPanel? = null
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

    private fun destroyMap() {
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

    private fun render(state: ExploreRegionState) {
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

    private fun showFailure(state: ExploreRegionState.Failed) {
        val (title, detail) = when (state.reason) {
            MapError.CANCELLED -> "Download cancelled" to "You can download ${region.selected.name} when you’re ready."
            MapError.SPACE -> "Not enough storage" to
                "Free some space on this phone, then try again. The map needs about ${region.selected.megabytes} MB."
            MapError.CORRUPT -> "The download couldn’t be verified" to
                "Try downloading ${region.selected.name} again before you go offline."
            MapError.BUSY -> "The map is in use" to
                "Close map diagnostics and try again."
            else -> "${region.selected.name} couldn’t be downloaded" to
                "Check your internet connection and try again."
        }
        showPanel(
            title, detail,
            if (state.reason == MapError.CANCELLED) "Download ${region.selected.name}" else "Try again",
            action = region::download,
        )
        if (region.catalog.any { it != region.selected && region.saved(it) }) {
            val browse = atlas.secondaryButton("Browse offline maps") { showOfflineMaps() }
            content.addView(browse, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
    }

    private fun showDownload(progress: RegionInstallProgress?) {
        val panel = emptyPanel("Downloading ${region.selected.name}")
        progressText = label("", 16f, MUTED).also {
            it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            panel.addView(it, itemParams(top = 12))
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).also {
            it.max = 100
            it.progressTintList = ColorStateList.valueOf(ACCENT)
            it.indeterminateTintList = ColorStateList.valueOf(ACCENT)
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            panel.addView(it, itemParams(top = 18))
        }
        panel.addView(button("Cancel download", action = region::cancelDownload), itemParams(top = 14))
        updateProgress(progress)
    }

    private fun updateProgress(progress: RegionInstallProgress?) {
        val percent = (progress as? RegionInstallProgress.Downloading)?.let {
            (it.bytes * 100L / it.total).toInt()
        }
        progressBar?.isIndeterminate = percent == null
        progressBar?.progress = percent ?: 0
        val message = when (progress) {
            RegionInstallProgress.Verifying -> "Checking downloaded files…"
            is RegionInstallProgress.Downloading -> "Download ${percent}% complete"
            null -> "Connecting…"
        }
        if (progressText?.text != message) progressText?.text = message
    }

    private fun showPanel(
        title: String,
        detail: String,
        buttonText: String? = null,
        sizeLabel: String? = null,
        showSharing: Boolean = false,
        icon: Int? = null,
        action: () -> Unit = {},
    ) {
        val panel = emptyPanel(title, reserveSharing = showSharing)
        if (detail.isNotEmpty()) panel.addView(label(detail, 17f, MUTED), itemParams(top = 12))
        if (buttonText != null) {
            val submit = atlas.button(buttonText, primary = true, action).apply {
                if (icon != null) withControlIcon(icon, Color.WHITE)
            }
            panel.addView(submit, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        }
        if (showSharing) showEmptySharingActions()
        if (sizeLabel != null) {
            panel.addView(label(sizeLabel, 14f, MUTED).apply {
                gravity = Gravity.START
            }, itemParams(top = 12))
        }
    }

    private fun emptyPanel(title: String, reserveSharing: Boolean = false): LinearLayout {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val dockSpace = when {
            !reserveSharing -> 0
            resources.configuration.screenHeightDp >= 780 -> 92
            else -> 52
        }
        val alignment = FrameLayout(this).apply { setPadding(dp(24), dp(44), dp(24), dp(44 + dockSpace)) }
        val panel = column()
        panel.addView(label(title, 34f, bold = true).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        })
        alignment.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            val width = resources.displayMetrics.widthPixels - dp(48)
            if (width > dp(380)) this.width = dp(380)
        })
        scroll.addView(alignment)
        content.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        return panel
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

    private fun addMapControls(
        overlay: FrameLayout, top: LinearLayout, state: ExploreRegionState.Ready,
    ): List<View> {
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
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(back, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
                addView(label("", 22f, bold = true).also { pickerHeading = it }, LinearLayout.LayoutParams(0, -2, 1f))
                val close = mapIcon(R.drawable.ic_map_close, "Close") { finishMapPointSelection() }
                addView(close, LinearLayout.LayoutParams(dp(44), dp(44)))
            })
            addView(LinearLayout(this@MainActivity).apply {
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
                val map = nativeMap ?: return@showPlaceSearch
                selectedPlace = place
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(
                    place.point.latLng(), maxOf(map.cameraPosition.zoom, 13.5),
                ))
                renderMapHeading()
                if (FieldPlaceDetails.supports(place)) fieldPlaces.show(place)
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
        val locate = mapIcon(R.drawable.cairn_locate, "My location", group = true) { locateOnMap() }
        val fit = mapIcon(R.drawable.cairn_fit, "Fit route", group = true) { fieldRoutes?.fit() }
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
        val tabs = LinearLayout(this).apply {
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
                    shape(if (selected) 0x0d144fc6 else Color.TRANSPARENT, 26), null)
            }
            tabs.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
            return view
        }
        tab("Map", R.drawable.cairn_map, true) {
            selectedPlace = null
            renderMapHeading()
        }
        val reports = tab("Reports", R.drawable.cairn_message) { fieldReports.show(reportBounds(state)) }
        tab("Nearby", R.drawable.ic_atlas_nearby) { showNearby() }
        fun showSaved() {
            scope.launch {
                val index = fieldPlaceIndex?.await() ?: return@launch
                val sheet = atlas.sheet("Saved")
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
        val saved = tab("Saved", R.drawable.cairn_bookmark, action = ::showSaved)
        val pills = object : LinearLayout(this@MainActivity) {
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
            panelHost.removeAllViews()
            if (panel != null) panelHost.addView(panel, -1, -2)
            pills.visibility = if (panel == null) View.VISIBLE else View.INVISIBLE
            actions.setPadding(dp(4), dp(8), dp(4), dp(if (panel == null) 10 else if (preview) 32 else 28))
            tabs.visibility = if (panel != null) View.GONE else View.VISIBLE
            mapTitleBlock?.visibility = if (panel == null && fieldRoutes?.following != true) View.VISIBLE else View.GONE
            if (panel?.hiking != true) trailState.visibility = View.GONE
            settings.visibility = View.VISIBLE
            fit.visibility = if (preview) View.VISIBLE else View.GONE
            fitRule.visibility = fit.visibility
            actions.visibility = if (panel != null && resources.configuration.screenHeightDp < 640) View.GONE else View.VISIBLE
        }
        overlay.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = dp(12)
            marginEnd = dp(12)
            bottomMargin = dp(12)
        })
        return listOf(search, locate, routes, reports, saved, settings).onEach { it.isEnabled = false }
    }

    private fun LinearLayout.addDivider(horizontal: Boolean) {
        addView(View(this@MainActivity).apply { setBackgroundColor(LINE) },
            if (horizontal) LinearLayout.LayoutParams(-1, dp(1)).apply {
                marginStart = dp(11)
                marginEnd = dp(11)
            } else LinearLayout.LayoutParams(dp(1), dp(24)))
    }

    private fun buttonIcon(drawable: Int, tint: Int) = getDrawable(drawable)?.mutate()?.apply {
        setTint(tint)
        setBounds(0, 0, dp(18), dp(18))
    }

    private fun Button.withControlIcon(drawable: Int, tint: Int = INK) {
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

    private fun showEmptySharingActions() {
        val reports = button("Reports") {
            fieldReports.show(ReportBounds(), withoutMap = ::showOfflineMaps)
        }.apply { styleMapAction(R.drawable.ic_atlas_reports) }
        content.addView(sharingRow(reports), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
            bottomMargin = dp(if (resources.configuration.screenHeightDp >= 780) 34 else 12)
        })
    }

    private fun renderMapHeading() {
        val visibleBounds = nativeMap?.projection?.visibleRegion?.latLngBounds
        val place = selectedPlace?.takeIf { visibleBounds?.contains(it.point.latLng()) == true }
        mapRegionHeading?.visibility = if (place == null) View.GONE else View.VISIBLE
        mapHeading?.text = place?.name ?: mapRegionHeading?.text
        mapHeading?.textSize = if (place == null) 32f else 34f
    }

    private fun org.trailmesh.app.maps.RegionManifest.displayRegionName() =
        if (id == "rila") "Rila National Park" else name

    private fun showNearby() {
        if (nearbyPanel != null) return
        nearbyPanel = FieldSessionPanel(this, atlas, scope, ::nearbyPlans,
            hasRoute = region.fieldRouteSession.route != null,
            canChooseArea = { nativeMap != null && fieldLayers != null },
            chooseArea = ::chooseNearbyArea,
        ) {
            nearbyPanel = null
            refreshFieldReports()
        }.also { it.show() }
    }

    private fun chooseNearbyArea() {
        startMapPointSelection(
            select = { selection ->
                nearbyArea = selection.point
                root.post(::showNearby)
            },
            cancelled = { root.post(::showNearby) },
        )
        areaDiagram?.visibility = View.VISIBLE
        pickerHeading?.text = "Set sharing area"
        pickerHint?.text = "Move the map to set the center of your 5 km sharing area."
        pickerBack?.contentDescription = "Back to Nearby"
    }

    private fun nearbyPlans(): List<FieldSessionPlan> {
        val installed = region.state.value as? ExploreRegionState.Ready ?: return emptyList()
        return buildList {
            val route = region.fieldRouteSession.route
            if (route != null) {
                try {
                    add(FieldSessionPlan(route.relevance(), "Selected route · Within 1 km"))
                } catch (_: MapFailure) {
                    // When the route is too detailed, the user can explicitly choose the map area.
                }
            }
            val point = nearbyArea
            if (point != null && installed.contains(point)) {
                add(FieldSessionPlan(
                    RelevanceContext(manualArea = Area(GeoPoint(point.latE7, point.lonE7), 5_000)),
                    "Selected map area",
                ))
            }
        }
    }

    private fun showSavedReports() {
        val state = region.state.value as? ExploreRegionState.Ready
        if (state == null) fieldReports.show(ReportBounds(), withoutMap = { showOfflineMaps() })
        else fieldReports.show(reportBounds(state))
    }

    private fun showOfflineMaps(back: (() -> Unit)? = null) {
        val state = region.state.value
        val sheet = atlas.sheet("Offline maps", back = back)
        val reopen = { showOfflineMaps(back) }
        val detail = when (state) {
            is ExploreRegionState.Ready -> "Downloaded"
            is ExploreRegionState.Installing -> "Downloading"
            ExploreRegionState.Cancelling -> "Cancelling download"
            ExploreRegionState.Checking -> "Checking download"
            ExploreRegionState.Damaged -> "Needs replacement"
            else -> "${region.selected.megabytes} MB download"
        }
        val name = (state as? ExploreRegionState.Ready)?.region?.manifest?.displayRegionName()
            ?: region.selected.name
        sheet.section(if (state is ExploreRegionState.Ready) "Downloaded maps" else "Available regions")
        val subtitle = when (state) {
            is ExploreRegionState.Ready -> "Available offline"
            ExploreRegionState.Available -> "Trails, huts, and summits"
            else -> detail
        }
        sheet.setting(name, subtitle = subtitle, icon = R.drawable.cairn_map) {
            sheet.dialog.dismiss()
            when (state) {
                is ExploreRegionState.Ready -> showInstalledMap(state, reopen)
                is ExploreRegionState.Installing, ExploreRegionState.Cancelling -> Unit
                ExploreRegionState.Checking -> Unit
                else -> showMapDownload(reopen)
            }
        }
        if (region.canSwitch) {
            sheet.section("Other regions")
            for (mountain in region.catalog.filterNot { it == region.selected }) {
                val status = if (region.saved(mountain)) "Open saved map" else "View download · ${mountain.megabytes} MB"
                sheet.setting(mountain.name, subtitle = status, icon = R.drawable.cairn_map) {
                    if (!region.canSwitch) return@setting
                    sheet.dialog.dismiss()
                    fun openRegion() {
                        if (!region.canSwitch) return
                        destroyMap()
                        restoredCamera = null
                        nearbyArea = null
                        region.select(mountain)
                        scope.launch {
                            val checked = region.state.first { it !is ExploreRegionState.Checking }
                            if (checked is ExploreRegionState.Available) region.download()
                            else if (checked is ExploreRegionState.Damaged && resumed && !isDestroyed) reopen()
                        }
                    }
                    if (region.saved(mountain)) openRegion()
                    else {
                        val download = atlas.sheet(mountain.name, back = reopen)
                        download.note("Download trails, places and offline routing. Your other maps stay on this phone.")
                        download.primary("Download ${mountain.name} · ${mountain.megabytes} MB") {
                            download.dialog.dismiss()
                            openRegion()
                        }
                        download.show()
                    }
                }
            }
        } else if (region.fieldRouteSession.following) {
            sheet.note("End your hike before changing regions.")
        }
        sheet.row("Map data and licences") { sheet.dialog.dismiss(); showMapCredits(reopen) }
        sheet.show()
    }

    private fun showMapDownload(back: () -> Unit) {
        val sheet = atlas.sheet(region.selected.name, back = back)
        sheet.note("Download the trails, huts, and summits in this region to use them offline.")
        sheet.primary("Download ${region.selected.name}") {
            sheet.dialog.dismiss()
            region.download()
        }
        sheet.show()
    }

    private fun showInstalledMap(state: ExploreRegionState.Ready, back: () -> Unit) {
        val bytes = state.region.manifest.files.sumOf { it.bytes }
        val size = "%.1f".format(bytes / 1_000_000.0)
        val sheet = atlas.sheet(state.region.manifest.displayRegionName(), back = back)
        sheet.note("Available offline")
        sheet.note("Includes trails, huts, and summits in the downloaded region.")
        sheet.setting("Map storage", "$size MB", R.drawable.ic_atlas_maps)
        sheet.content(atlas.secondaryButton("Show on map") {
            sheet.dialog.dismiss()
            val installed = region.state.value as? ExploreRegionState.Ready ?: return@secondaryButton
            selectedPlace = null
            val map = nativeMap
            if (map == null) {
                if (mapView == null) render(installed)
            } else {
                renderMapHeading()
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds(installed), dp(20)))
            }
        })
        sheet.content(atlas.secondaryButton("Remove downloaded map", destructive = true) {
            sheet.dialog.dismiss()
            AlertDialog.Builder(this)
                .setTitle("Remove the downloaded map?")
                .setMessage("You’ll need to download it again to use trails, search and routes in this region.")
                .setNegativeButton("Cancel") { _, _ -> showInstalledMap(state, back) }
                .setPositiveButton("Remove") { _, _ ->
                    val routeClosed = fieldRoutes?.close()
                    fieldRoutes = null
                    destroyMap()
                    region.removeMap(routeClosed) { removed ->
                        if (!removed && resumed && !isFinishing) AlertDialog.Builder(this)
                            .setMessage("${region.selected.name} could not be removed. Try again.")
                            .setPositiveButton("Close", null).show()
                    }
                }.show()
        })
        sheet.show()
    }

    private fun showMapCredits(back: (() -> Unit)? = null) {
        val installed = region.state.value as? ExploreRegionState.Ready
        val attribution = installed?.region?.manifest?.attribution ?: "© OpenStreetMap contributors"
        val sheet = atlas.sheet("Map and photo credits", back = back, translucent = false)
        sheet.note(attribution)
        sheet.note("Open a hut or summit photo for its source and licence.")
        sheet.row("OpenStreetMap licence") {
            openMapSource("https://www.openstreetmap.org/copyright")
        }
        sheet.row("Terrain credits") {
            openMapSource("https://github.com/tilezen/joerd/blob/master/docs/attribution.md")
        }
        sheet.show()
    }

    private fun openMapSource(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            val sheet = atlas.sheet("Map data and licences")
            sheet.note(url)
            sheet.show()
        }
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

    private fun openMapReport(report: StoredReport) {
        val layers = fieldLayers ?: return
        layers.selectReport(MapPoint(report.latE7, report.lonE7))
        fieldReports.details(
            report,
            fromMap = true,
            onClosed = { if (fieldLayers === layers) layers.selectReport(null) },
        )
    }

    private fun refreshFieldReports() {
        if (!resumed) return
        fieldReports.refreshOpenReports()
        val ready = region.state.value as? ExploreRegionState.Ready
        if (ready != null && fieldLayers != null) scheduleReports(ready)
    }

    private fun reportBounds(state: ExploreRegionState.Ready) =
        state.extent.let { ReportBounds(it.south, it.north, it.west, it.east) }

    private fun showPlaceReports(place: MountainPlace, back: () -> Unit) {
        val installed = region.state.value as? ExploreRegionState.Ready ?: return
        fieldReports.showScoped(
            FieldPlaceDetails.reportsTitle(place), routeReportBounds(listOf(place.point), reportBounds(installed)),
            includes = { point -> RouteParser.distance(place.point, point) <= 1_000 },
            back = back,
        )
    }

    private fun showRouteReports(route: HikingRoute, back: () -> Unit) {
        val installed = region.state.value as? ExploreRegionState.Ready ?: return
        fieldReports.showScoped("Reports along the route", routeReportBounds(route.points, reportBounds(installed)),
            includes = { point -> route.matchPosition(point).distanceM <= 1_000 },
            back = back,
        )
    }

    private fun routeReportBounds(points: List<MapPoint>, regionBounds: ReportBounds): ReportBounds {
        val latPadding = 100_000L
        val extremeLatitude = points.maxOf { kotlin.math.abs(it.latE7) } + latPadding
        val longitudeScale = kotlin.math.cos(Math.toRadians(extremeLatitude / 1e7)).coerceAtLeast(0.001)
        val lonPadding = (latPadding / longitudeScale).toLong()
        return ReportBounds(
            south = maxOf(regionBounds.south, points.minOf { it.latE7 } - latPadding),
            north = minOf(regionBounds.north, points.maxOf { it.latE7 } + latPadding),
            west = maxOf(regionBounds.west, points.minOf { it.lonE7 } - lonPadding),
            east = minOf(regionBounds.east, points.maxOf { it.lonE7 } + lonPadding),
        )
    }

    private fun scheduleReports(state: ExploreRegionState.Ready) {
        if (fieldLayers == null) return
        reportRefresh?.cancel()
        reportRefresh = scope.launch {
            publishMapReports(mapReports)
            while (isActive && resumed) {
                val refresh = try {
                    fieldReports.mapRows(reportBounds(state))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
                publishMapReports(refresh)
                delay(30_000L)
            }
        }
    }

    private fun publishMapReports(reports: List<StoredReport>) {
        val now = System.currentTimeMillis()
        val maps = region.state.value as? ExploreRegionState.Ready
        mapReports = reports.filter {
            it.isCurrentAt(now) && maps?.contains(MapPoint(it.latE7, it.lonE7)) == true
        }
        fieldLayers?.showReports(mapReports)
        fieldRoutes?.refreshReports(mapReports)
        reportExpiry?.cancel()
        val expiry = mapReports.minOfOrNull { it.effectiveExpiresAt } ?: return
        reportExpiry = scope.launch {
            delay((expiry - now).coerceAtLeast(1L))
            publishMapReports(mapReports)
        }
    }

    private fun startMapPointSelection(select: (ReportPoint) -> Unit, cancelled: (() -> Unit)? = null) {
        placeTap?.cancel()
        // A delayed Locate fix must not move the map under the user's next tap.
        locationTimeout?.cancel()
        locationOneShot = null
        releaseUnusedLocation()
        chooseReportPoint = select
        cancelMapPicking = cancelled
        areaDiagram?.visibility = View.GONE
        pickerHeading?.text = "Set report location"
        pickerHint?.text = "Move the map until the pin marks what you saw."
        pickerBack?.contentDescription = "Back to report"
        pickerTarget?.visibility = View.VISIBLE
        fieldActionButtons.forEach { it.isEnabled = false }
        mapControls?.let { controls ->
            for (index in 0 until controls.childCount) {
                val child = controls.getChildAt(index)
                if (child !== pickLocation && child !== pickerTarget && child.visibility == View.VISIBLE) {
                    hiddenForPicker.add(child)
                    child.visibility = View.INVISIBLE
                }
            }
        }
        pickLocation?.visibility = View.VISIBLE
    }

    private fun finishMapPointSelection() {
        chooseReportPoint = null
        cancelMapPicking = null
        fieldActionButtons.forEach { it.isEnabled = true }
        hiddenForPicker.forEach { if (it.visibility == View.INVISIBLE) it.visibility = View.VISIBLE }
        hiddenForPicker.clear()
        pickerTarget?.visibility = View.GONE
        pickLocation?.visibility = View.GONE
    }

    private fun cancelMapPointSelection() {
        val cancelled = cancelMapPicking
        finishMapPointSelection()
        cancelled?.invoke()
    }

    @Deprecated("Used for back navigation on the current View-based Explore screen")
    override fun onBackPressed() {
        when {
            chooseReportPoint != null -> cancelMapPointSelection()
            fieldRoutes?.panelOpen == true -> fieldRoutes?.closePanel()
            else -> super.onBackPressed()
        }
    }

    private fun markStops(stops: List<MountainPlace>) {
        val overlay = stopOverlay ?: return
        overlay.removeAllViews()
        stops.forEachIndexed { index, place ->
            val pin = atlas.text((index + 1).toString(), 15f, Color.WHITE, true).apply {
                tag = place.point.latLng()
                contentDescription = "Stop " + (index + 1) + ", " + place.displayName
                gravity = Gravity.CENTER
                background = atlas.surface(ACCENT, 16).apply { setStroke(dp(2), Color.WHITE) }
                elevation = dp(3).toFloat()
            }
            overlay.addView(pin, dp(32), dp(32))
        }
        nativeMap?.let(::positionStops)
    }

    private fun positionStops(map: MapLibreMap) {
        val overlay = stopOverlay ?: return
        for (index in 0 until overlay.childCount) {
            val pin = overlay.getChildAt(index)
            val point = map.projection.toScreenLocation(pin.tag as LatLng)
            pin.translationX = point.x - dp(16)
            pin.translationY = point.y - dp(16)
        }
    }

    private fun showHikingRoute(route: HikingRoute?, fit: Boolean) {
        fieldLayers?.showRoute(route)
        markStops(if (route == null) emptyList() else region.fieldRouteSession.stops)
        if (fit && route != null) frameRoute(route.points, if (route.elevation.size > 1) 510 else 405)
    }

    private fun frameRoute(points: List<MapPoint>, bottom: Int) {
        if (chooseReportPoint != null || points.isEmpty() || points.all { it == points.first() }) return
        val viewport = mapView?.height ?: return
        if (viewport == 0) return
        val bounds = LatLngBounds.Builder().includes(points.map { it.latLng() }).build()
        nativeMap?.moveCamera(CameraUpdateFactory.newLatLngBounds(
            bounds, dp(40), minOf(dp(106), viewport / 5), dp(40), minOf(dp(bottom), viewport * 2 / 3),
        ))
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

    private fun locateOnMap() {
        locationRequested = true
        locationNotice?.visibility = View.GONE
        requestReportLocation { point ->
            when {
                point != null && isInsideDownloadedMap(point.point) -> centerOn(point.point)
                point != null -> showLocationNotice("Your location is outside this downloaded map.")
                !location.hasPermission() -> showLocationNotice("Location access is off. You can still search the map.", showSettings = true)
                else -> showLocationNotice("A recent location is unavailable.")
            }
        }
    }

    private fun showLocationNotice(message: String, showSettings: Boolean = false) {
        val notice = locationNotice ?: return
        notice.removeAllViews()
        notice.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(label(message, 15f).apply {
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(mapIcon(R.drawable.ic_map_close, "Dismiss location message", group = true) {
                notice.visibility = View.GONE
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
        })
        if (showSettings) {
            notice.addView(atlas.secondaryButton("Open Settings") { openLocationSettings() },
                LinearLayout.LayoutParams(-2, -2))
        }
        notice.visibility = View.VISIBLE
    }

    private fun requestReportLocation(result: (ReportPoint?) -> Unit) {
        val fix = location.current()
        if (fix != null) {
            result(ReportPoint(fix.mapPoint(), fix.reportAccuracy()))
            return
        }
        locationOneShot = result
        startFieldLocation()
    }

    private fun startFieldLocation() {
        if (!resumed || fieldLayers == null || (!wantsContinuousLocation && locationOneShot == null)) return
        if (!location.hasPermission()) {
            if (!locationPermissionPending) {
                locationPermissionPending = true
                requestPermissions(FieldLocation.PERMISSIONS, FIELD_LOCATION_REQUEST)
            }
            return
        }
        if (!location.start()) {
            fieldRoutes?.locationUnavailable()
            finishLocationRequest(null)
        } else if (locationOneShot != null && locationTimeout?.isActive != true) {
            locationTimeout = scope.launch {
                delay(7000L)
                finishLocationRequest(null)
            }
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

    private fun showLocation(fix: Location) {
        val remainingMillis = fix.remainingFreshMillis()
        if (remainingMillis <= 0L) return
        val point = fix.mapPoint()
        if (wantsContinuousLocation) {
            fieldLayers?.showLocation(point)
            fieldRoutes?.onLocation(fix)
            if (chooseReportPoint == null && fieldRoutes?.let { it.following && it.centersOnLocation } == true && fix.accuracy <= 60f) {
                centerOn(point)
            }
            fixExpiry?.cancel()
            fixExpiry = scope.launch {
                delay(remainingMillis)
                fieldLayers?.showLocation(null)
                fieldRoutes?.locationUnavailable()
            }
        }
        finishLocationRequest(ReportPoint(point, fix.reportAccuracy()))
    }

    private fun finishLocationRequest(value: ReportPoint?) {
        locationTimeout?.cancel()
        val pending = locationOneShot
        locationOneShot = null
        if (pending != null) releaseUnusedLocation()
        pending?.invoke(value)
    }

    private fun releaseUnusedLocation() {
        if (wantsContinuousLocation || locationOneShot != null) return
        location.stop()
        fixExpiry?.cancel()
        fieldLayers?.showLocation(null)
    }

    private fun openLocationSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun focusPlace(place: MountainPlace, opening: Boolean) {
        mapControls?.visibility = if (opening) View.INVISIBLE else View.VISIBLE
        val map = nativeMap ?: return
        if (!opening && selectedPlace != place) return
        selectedPlace = place
        renderMapHeading()
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(place.point.latLng(), maxOf(13.87, map.cameraPosition.zoom)))
        if (opening) mapView?.let { view ->
            val center = android.graphics.PointF(view.width / 2f, view.height - dp(162).toFloat())
            map.moveCamera(CameraUpdateFactory.newLatLng(map.projection.fromScreenLocation(center)))
        }
    }

    private fun centerOn(point: MapPoint) {
        if (chooseReportPoint != null || !isInsideDownloadedMap(point)) return
        nativeMap?.let { map ->
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(point.latLng(), maxOf(map.cameraPosition.zoom, 13.5)))
        }
    }

    private fun isInsideDownloadedMap(point: MapPoint): Boolean =
        (region.state.value as? ExploreRegionState.Ready)?.contains(point) == true

    private fun mapIcon(icon: Int, description: String, group: Boolean = false, action: (View) -> Unit) =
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

    private fun loadPlaceIndex(state: ExploreRegionState.Ready): Deferred<PlaceIndex?> = scope.async(Dispatchers.IO) {
        try {
            state.region.places().merging(state.maps.drop(1).map { it.places() })
        } catch (_: java.io.IOException) {
            null
        } catch (_: MapFailure) {
            null
        }
    }

    private fun showPlaceSearch(
        state: ExploreRegionState.Ready,
        title: String = "Find a place",
        back: (() -> Unit)? = null,
        current: (() -> Unit)? = null,
        select: (MountainPlace) -> Unit,
    ) {
        placeTap?.cancel()
        val sheet = atlas.sheet(title, 0.86f, back)
        val field = EditText(this).apply {
            hint = "Search huts and summits"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine()
            minHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(INK)
            setHintTextColor(MUTED)
        }
        val clear = mapIcon(R.drawable.ic_map_close, "Clear search", group = true) { field.text.clear() }
        clear.visibility = View.GONE
        val searchBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = atlas.surface(atlas.palette.tinted, 16)
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_map_search)
                setColorFilter(INK)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(12) })
            addView(field, LinearLayout.LayoutParams(0, -2, 1f))
            addView(clear, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        sheet.content(searchBox)
        if (current != null) sheet.setting("Use current location", icon = R.drawable.ic_atlas_locate) {
            sheet.dialog.dismiss()
            current()
        }
        val results = column()
        sheet.content(results)
        var request: Job? = null
        val sharedIndex = fieldPlaceIndex
        val index = sharedIndex ?: loadPlaceIndex(state)
        fun search() {
            request?.cancel()
            val term = field.text.toString().trim()
            results.removeAllViews()
            clear.visibility = if (term.isEmpty()) View.GONE else View.VISIBLE
            results.addView(label("Searching…", 16f, MUTED))
            request = scope.launch {
                delay(120)
                val matches = withContext(Dispatchers.IO) { index.await()?.let { if (term.isEmpty()) it.suggestions() else it.search(term) } }
                results.removeAllViews()
                if (matches.isNullOrEmpty()) {
                    results.addView(label(
                        if (matches == null) "Place search couldn’t open." else "No matching places",
                        16f, MUTED,
                    ))
                } else {
                    for ((position, place) in matches.withIndex()) {
                        val icon = when (place.kind) {
                            "hut", "shelter" -> R.drawable.ic_map_hut
                            "peak" -> R.drawable.ic_map_peak
                            else -> R.drawable.ic_atlas_locate
                        }
                        results.addView(atlas.detailRow(place.displayName, subtitle = if (place.displayName == place.name) placeKind(place) else place.name, icon = icon) {
                            sheet.dialog.dismiss()
                            select(place)
                        })
                        if (position < matches.lastIndex) {
                            results.addView(View(this@MainActivity).apply { setBackgroundColor(LINE) },
                                LinearLayout.LayoutParams(-1, dp(1)))
                        }
                    }
                }
            }
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = search()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        field.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) false
            else {
                search()
                true
            }
        }
        search()
        sheet.show {
            request?.cancel()
            if (sharedIndex == null) index.cancel()
        }
        sheet.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun placeKind(place: MountainPlace) = when (place.kind) {
        "hut" -> "Hut"
        "peak" -> "Summit"
        "shelter" -> "Shelter"
        "water" -> "Water"
        "trailhead" -> "Trailhead"
        else -> "Place"
    }

    private fun mapSurface(radius: Int) = shape(PAPER, radius).apply { setStroke(dp(1), LINE) }

    private fun mapPanel() = column().apply {
        val fill = if (atlas.palette.appearance == AtlasAppearance.CONTRAST) PAPER
            else (PAPER and 0x00FFFFFF) or 0xED000000.toInt()
        background = shape(fill, 28)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        elevation = dp(3).toFloat()
        visibility = View.GONE
    }

    private fun bounds(state: ExploreRegionState.Ready) = state.extent.let {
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

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, size: Float, color: Int = INK, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setLineSpacing(dp(3).toFloat(), 1f)
        }

    private fun button(value: String, primary: Boolean = false, action: () -> Unit) =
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

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun itemParams(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val CAMERA_STATE = "explore.camera"
        const val MAP_DIAGNOSTICS = 1
        val MAP_PAPER = Color.rgb(223, 233, 225)
    }
}
