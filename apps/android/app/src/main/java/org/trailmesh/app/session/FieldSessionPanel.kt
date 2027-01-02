package org.trailmesh.app.session

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.trailmesh.app.AtlasAppearance
import org.trailmesh.app.AtlasUi
import org.trailmesh.app.R
import org.trailmesh.app.relevance.RelevanceContext
import kotlin.math.roundToInt

internal const val FIELD_NEARBY_PERMISSION_REQUEST = 22
internal const val FIELD_NEARBY_NOTIFICATION_REQUEST = 23

/** Held only in process. The summary and geometry are never sent to the radio. */
internal data class FieldSessionPlan(val context: RelevanceContext, val summary: String)

internal object FieldReportUpdates {
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val committed = changes.asSharedFlow()
    fun publish() { changes.tryEmit(Unit) }
}

/** Opening the panel binds for status. Only an explicit consent action starts the service. */
internal class FieldSessionPanel(
    private val activity: Activity,
    private val atlas: AtlasUi,
    private val scope: CoroutineScope,
    private val options: () -> List<FieldSessionPlan>,
    private val hasRoute: Boolean,
    private val canChooseArea: () -> Boolean,
    private val chooseArea: () -> Unit,
    private val closed: () -> Unit,
) {
    private var sheet: AtlasUi.Sheet? = null
    private val dialog get() = sheet?.dialog
    private var prompt: AlertDialog? = null
    private var watching: Job? = null
    private var service: FieldReportSessionService? = null
    private var binding = false
    private var connectionFailed = false
    private var approved: FieldSessionPlan? = null
    private var observedStopRevision = 0L
    private var awaitingPermission = false
    private var notificationRequested = false
    private var statusRow: LinearLayout? = null
    private var statusTitle: TextView? = null
    private var scopeView: TextView? = null
    private var detailView: TextView? = null
    private var primary: Button? = null
    private var stopAction: Button? = null
    private var settingsAction: Button? = null
    private var setup: LinearLayout? = null
    private var proximityToggle: Switch? = null
    private var consentToggle: Switch? = null
    private var selection: FieldSessionPlan? = null
    private val consent get() = consentToggle?.isChecked == true
    private var rendered: Screen? = null
    private val availablePlans by lazy(options)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? ReportSessionService.LocalBinder)?.session as? FieldReportSessionService
            observedStopRevision = service?.stopRevision ?: 0L
            connectionFailed = service == null
            refresh()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            connectionFailed = true
            refresh()
        }
    }

    fun show() {
        if (dialog?.isShowing == true) return
        val nearbySheet = atlas.sheet("Nearby")
        sheet = nearbySheet
        val area = availablePlans.firstOrNull { it.context.manualArea != null }
        val route = availablePlans.firstOrNull { it.context.route != null }
        selection = area ?: route
        nearbySheet.content(atlas.column().apply {
            addView(createStatusRow())
            detailView = atlas.text("", 15f, atlas.muted).also { addView(it) }
            setup = setupChoices(route, area).also { addView(it, margin(top = 16)) }
        })
        nearbySheet.footer(atlas.column().apply {
            primary = atlas.button("", primary = true) {}.also { addView(it) }
            stopAction = atlas.secondaryButton("Stop sharing", destructive = true, action = ::stop).also {
                addView(it)
            }
            settingsAction = atlas.secondaryButton("Open settings") {
                settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            }.also { addView(it, margin(top = 8)) }
        })
        refresh()
        nearbySheet.show { detach(); closed() }
        connect()
        watching = scope.launch {
            while (isActive) {
                refresh()
                delay(300L)
            }
        }
    }

    private fun createStatusRow() = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        val inset = dp(12)
        setPadding(inset, inset, inset, inset)
        background = atlas.surface(atlas.palette.tinted, 16).apply {
            if (atlas.palette.appearance == AtlasAppearance.CONTRAST) setStroke(dp(1), atlas.line)
        }
        addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_atlas_nearby)
            setColorFilter(atlas.ink)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.CENTER
            background = atlas.surface(atlas.paper, 12)
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        addView(atlas.column().apply {
            statusTitle = atlas.text("", 17f, bold = true).also {
                it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                addView(it)
            }
            scopeView = atlas.text("", 14f, atlas.muted).also { addView(it) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }.also { statusRow = it }

    private fun setupChoices(route: FieldSessionPlan?, area: FieldSessionPlan?) = atlas.column().apply {
        val options = atlas.column().apply {
            visibility = if (area == null) View.GONE else View.VISIBLE
            val routeChoice = scopeChoice("Your planned route", route)
            val areaChoice = area?.let { scopeChoice("Selected map area", it) }
            val choices = RadioGroup(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(routeChoice, RadioGroup.LayoutParams(-1, -2))
                if (areaChoice != null) addView(areaChoice, RadioGroup.LayoutParams(-1, -2))
                when {
                    areaChoice != null -> check(areaChoice.id)
                    route != null -> check(routeChoice.id)
                }
                setOnCheckedChangeListener { _, checked ->
                    selection = when (checked) {
                        routeChoice.id -> route
                        areaChoice?.id -> area
                        else -> null
                    }
                    updateStartEnabled()
                }
            }
            fun divider() = addView(View(activity).apply { setBackgroundColor(atlas.line) }, -1, dp(1))
            divider()
            addView(choices)
            divider()
            addView(atlas.button(if (area == null) "Choose area on map\n5 km radius" else "Choose a different area") {
                dialog?.dismiss()
                chooseArea()
            }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                typeface = android.graphics.Typeface.DEFAULT
                textSize = 15f
                isEnabled = canChooseArea()
                val icon = activity.getDrawable(R.drawable.ic_report_pin)?.mutate()
                icon?.setTint(atlas.action)
                setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
                compoundDrawablePadding = dp(12)
                minHeight = dp(68)
                setPadding(0, dp(8), dp(8), dp(8))
            })
            divider()
            proximityToggle = Switch(activity).apply {
                text = "Prioritize reports near my route or area center"
                setTextColor(atlas.ink)
                textSize = 15f
                minHeight = dp(48)
                switchPadding = dp(12)
            }.also { addView(it, margin(top = 8)) }
            addView(atlas.text(
                "Nearby hikers can receive each report’s location, time and note.",
                14f, atlas.muted,
            ), margin(top = 4))
        }
        consentToggle = Switch(activity).apply {
            text = "Public reports\nShare signed reports in this area"
            setCompoundDrawablesRelativeWithIntrinsicBounds(activity.getDrawable(R.drawable.ic_atlas_nearby)?.mutate()?.apply {
                setTint(atlas.action)
            }, null, null, null)
            compoundDrawablePadding = dp(12)
            setTextColor(atlas.ink)
            textSize = 15f
            minHeight = dp(48)
            switchPadding = dp(12)
            setOnCheckedChangeListener { _, enabled ->
                options.visibility = if (enabled || area != null) View.VISIBLE else View.GONE
                updateStartEnabled()
                sheet?.refreshSize()
            }
        }.also { addView(it, margin(top = 4)) }
        addView(options)
        addView(View(activity).apply { setBackgroundColor(atlas.line) }, -1, dp(1))
        addView(atlas.detailRow("Private messages", "Pair a contact or exchange encrypted messages",
            R.drawable.cairn_lock, "›") {
            activity.startActivity(Intent(activity, org.trailmesh.app.messaging.ContactsActivity::class.java))
        })
        addView(atlas.text("Use one exchange at a time. Your live location stays on this phone.",
            14f, atlas.muted), margin(top = 8))
    }

    private fun scopeChoice(label: String, plan: FieldSessionPlan?) = RadioButton(activity).apply {
        id = View.generateViewId()
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        val icon = if (plan?.context?.manualArea != null) R.drawable.ic_report_pin else R.drawable.ic_atlas_route
        text = when {
            plan == null && hasRoute -> "$label\nRoute too detailed. Choose an area."
            plan == null -> "$label\nPlan a route first"
            plan.context.manualArea != null -> "$label\n5 km radius"
            else -> "$label\nAlong this hike"
        }
        textSize = 15f
        setTextColor(if (plan == null) atlas.muted else atlas.ink)
        val checked = if (atlas.dark) atlas.ink else atlas.action
        buttonTintList = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(atlas.muted, checked, atlas.muted),
        )
        val indicator = buttonDrawable
        buttonDrawable = null
        val symbol = activity.getDrawable(icon)?.mutate()?.apply { setTint(atlas.action) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(symbol, null, indicator, null)
        setPaddingRelative(0, dp(8), 0, dp(8))
        compoundDrawablePadding = dp(12)
        minHeight = dp(68)
        isEnabled = plan != null
    }

    private fun updateStartEnabled() {
        if (rendered?.command == Command.Choose) primary?.isEnabled = consent && selection != null
    }

    fun permissionsResult() {
        if (!awaitingPermission || dialog?.isShowing != true) return
        awaitingPermission = false
        // A canceled or denied system prompt never starts a radio session.
        if (service?.neededPermissions()?.isEmpty() == true) startApproved()
        refresh()
    }

    fun notificationPermissionResult() {
        if (!awaitingPermission || dialog?.isShowing != true) return
        awaitingPermission = false
        startApproved()
    }

    fun close() {
        dialog?.dismiss()
        detach()
    }

    private fun detach() {
        watching?.cancel()
        watching = null
        prompt?.dismiss()
        prompt = null
        if (binding) activity.unbindService(connection)
        binding = false
        service = null
        sheet = null
        approved = null
        awaitingPermission = false
        rendered = null
    }

    private fun connect() {
        if (binding) activity.unbindService(connection)
        service = null
        binding = activity.bindService(
            Intent(activity, FieldReportSessionService::class.java), connection, Context.BIND_AUTO_CREATE,
        )
        connectionFailed = !binding
        refresh()
    }

    private fun startApproved() {
        val owner = service ?: return
        synchronizeStop(owner)
        val plan = approved ?: owner.fieldPlan ?: return
        if (dialog?.isShowing != true || awaitingPermission) return
        val missing = owner.neededPermissions()
        if (missing.isNotEmpty()) {
            awaitingPermission = true
            val permissions = ReportNearbyPermissions.forRequest(Build.VERSION.SDK_INT, missing)
            activity.requestPermissions(permissions.toTypedArray(), FIELD_NEARBY_PERMISSION_REQUEST)
        } else if (owner.bluetoothEnabled()) {
            if (Build.VERSION.SDK_INT >= 33 && !notificationRequested &&
                activity.checkSelfPermission(POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationRequested = true
                awaitingPermission = true
                activity.requestPermissions(arrayOf(POST_NOTIFICATIONS), FIELD_NEARBY_NOTIFICATION_REQUEST)
            } else {
                owner.startFieldSharing(plan)
            }
        }
        refresh()
    }

    private fun settings(action: String) {
        val intent = if (action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            Intent(action, Uri.fromParts("package", activity.packageName, null))
            else Intent(action)
        try { activity.startActivity(intent) } catch (_: ActivityNotFoundException) { Unit }
    }

    private fun confirmClockRecovery() {
        prompt = AlertDialog.Builder(activity)
            .setTitle("Confirm the device clock")
            .setMessage("Check the date and time before continuing. Existing reports will become history and will no longer be shared as current.")
            .setPositiveButton("Clock is correct") { _, _ ->
                approved = null
                service?.recoverClockAfterConfirmation()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refresh() {
        val owner = service
        if (owner != null) synchronizeStop(owner)
        val consented = approved != null || owner?.fieldPlan != null
        val missingPermissions = owner?.neededPermissions().orEmpty()
        val screen = when {
            connectionFailed -> Screen("Nearby unavailable", "Open Nearby again to retry.", "Retry", Command.Connect)
            owner == null -> Screen("Opening Nearby", "Connecting to the report store.")
            !owner.ready -> Screen(
                if (owner.message.startsWith("Opening")) "Opening Nearby" else "Report storage unavailable",
                owner.message,
            )
            owner.state == ReportSessionState.active -> Screen(
                "Looking for nearby phones",
                "Keep TrailMesh open for Nearby exchange. Background and screen-off exchange depend on your device and have not been verified." +
                    if (activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) ""
                    else "\n\nNotifications are off. To stop sharing, return to Nearby.",
                "Stop sharing", Command.Stop,
                scope = owner.fieldPlan?.displayScope(),
            )
            owner.fieldStarting || awaitingPermission -> Screen("Starting Nearby", "Waiting for Android.")
            owner.state == ReportSessionState.clockFailure -> Screen(
                "Sharing paused", "The device clock moved backward. Check the date and time before recovering.",
                "Check clock", Command.Clock, Command.Stop.takeIf { consented },
            )
            owner.state == ReportSessionState.storageFailure -> Screen(
                "Sharing paused", "The report store couldn't verify or save data.",
                "Stop sharing", Command.Stop,
            )
            missingPermissions.isNotEmpty() && consented -> Screen(
                "Nearby permission needed",
                if (ACCESS_FINE_LOCATION in missingPermissions)
                    "Android Nearby requires precise Location access on this device. Your live location stays on this phone."
                else "Allow the requested access in Settings or try the permission prompt again.",
                "Try again", Command.Resume, Command.Settings,
            )
            missingPermissions.isEmpty() && !owner.bluetoothEnabled() -> Screen(
                "Bluetooth is off or unavailable", "Turn on Bluetooth before starting or resuming sharing.",
                "Bluetooth settings", Command.Bluetooth, Command.Stop.takeIf { consented || owner.canResume },
            )
            consented || owner.canResume -> Screen(
                if (owner.canResume && owner.fieldPlan == null && !consented) "Session interrupted" else "Sharing paused",
                if (owner.fieldPlan == null && !consented) "Choose an area or route to start sharing again."
                else if (owner.state == ReportSessionState.radioUnavailable) "Nearby couldn't start or continue. Check the connection and try again."
                else if (owner.state == ReportSessionState.interrupted) owner.message
                else "Open TrailMesh when starting or resuming a session.",
                if (consented) "Resume sharing" else "Start sharing",
                if (consented) Command.Resume else Command.Choose,
                Command.Stop, owner.fieldPlan?.displayScope(),
            )
            !canChooseArea() -> Screen(
                "Choose a map area", "Open a downloaded map before starting a Nearby session.",
            )
            else -> Screen(
                "Sharing stopped".takeIf { owner.message.startsWith("Stopped") },
                "Exchange with nearby phones without internet. Keep TrailMesh open.",
                "Start sharing", Command.Choose,
            )
        }
        if (rendered == screen) return
        rendered = screen
        sheet?.updateTitle("Nearby")
        statusRow?.visibility = if (screen.title == null) View.GONE else View.VISIBLE
        statusTitle?.text = screen.title
        scopeView?.text = screen.scope
        scopeView?.visibility = if (screen.scope == null) View.GONE else View.VISIBLE
        detailView?.text = screen.detail
        setup?.visibility = if (screen.command == Command.Choose && canChooseArea()) View.VISIBLE else View.GONE
        primary?.let { button ->
            button.visibility = if (screen.primary == null || screen.command == Command.Stop) View.GONE else View.VISIBLE
            button.text = screen.primary.orEmpty()
            button.isEnabled = screen.command != Command.Choose || consent && selection != null
            button.setOnClickListener {
                when (screen.command) {
                    Command.Choose -> if (consent && selection != null) {
                        approved = selection?.let {
                            it.copy(context = it.context.copy(prioritizeNear = proximityToggle?.isChecked == true))
                        }
                        startApproved()
                    }
                    Command.Resume -> startApproved()
                    Command.Clock -> confirmClockRecovery()
                    Command.Bluetooth -> settings(Settings.ACTION_BLUETOOTH_SETTINGS)
                    Command.Connect -> connect()
                    else -> Unit
                }
            }
        }
        stopAction?.let { button ->
            val isPrimary = screen.command == Command.Stop
            button.visibility = if (isPrimary || screen.secondary == Command.Stop) View.VISIBLE else View.GONE
            button.layoutParams = margin(top = if (isPrimary) 0 else 8)
        }
        settingsAction?.visibility = if (screen.secondary == Command.Settings) View.VISIBLE else View.GONE
        sheet?.refreshSize()
    }

    private fun FieldSessionPlan.displayScope() =
        context.manualArea?.let { "Within ${it.radiusM / 1_000} km of your selected point" } ?: summary

    private fun synchronizeStop(owner: FieldReportSessionService) {
        if (observedStopRevision == owner.stopRevision) return
        observedStopRevision = owner.stopRevision
        approved = null
        awaitingPermission = false
        proximityToggle?.isChecked = false
        consentToggle?.isChecked = false
    }

    private fun stop() {
        approved = null
        awaitingPermission = false
        service?.stopSharing()
        refresh()
    }

    private fun margin(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    private data class Screen(
        val title: String?,
        val detail: String,
        val primary: String? = null,
        val command: Command? = null,
        val secondary: Command? = null,
        val scope: String? = null,
    )

    private enum class Command { Choose, Resume, Stop, Clock, Bluetooth, Connect, Settings }
}
