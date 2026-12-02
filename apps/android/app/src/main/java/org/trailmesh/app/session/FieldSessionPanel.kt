package org.trailmesh.app.session

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.AtlasUi
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private val canChooseArea: () -> Boolean,
    private val chooseArea: () -> Unit,
    private val closed: () -> Unit,
) {
    private val palette = AtlasPalette(activity)
    private val PAPER get() = palette.paper
    private val INK get() = palette.ink
    private val ACCENT get() = palette.action
    private var dialog: Dialog? = null
    private var prompt: AlertDialog? = null
    private var watching: Job? = null
    private var service: FieldReportSessionService? = null
    private var binding = false
    private var connectionFailed = false
    private var approved: FieldSessionPlan? = null
    private var observedStopRevision = 0L
    private var awaitingPermission = false
    private var notificationRequested = false
    private var stateView: TextView? = null
    private var detailView: TextView? = null
    private var primary: Button? = null
    private var secondary: Button? = null
    private var setup: LinearLayout? = null
    private var selection: FieldSessionPlan? = null
    private var consent = false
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
        val sheet = atlas.sheet("Share with nearby hikers", 0.68f)
        dialog = sheet.dialog
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            stateView = text("", 17f, bold = true).also {
                it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                addView(it)
            }
            detailView = text("", 16f).also { addView(it, margin(top = 8)) }
            setup = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }.also {
                it.visibility = View.GONE
                addView(it, margin(top = 12))
            }
            secondary = action("") {}.also { addView(it, margin(top = 6)) }
        }
        val selectedArea = availablePlans.firstOrNull { it.context.manualArea != null }
        selection = selectedArea ?: availablePlans.firstOrNull()
        setup?.apply {
            if (availablePlans.none { it.context.route != null }) {
                addView(android.widget.RadioButton(activity).apply {
                    text = "Your planned route\nPlan a route first"
                    setTextColor(atlas.muted)
                    isEnabled = false
                    minimumHeight = dp(48)
                })
            }
            for (plan in availablePlans) {
                addView(android.widget.RadioButton(activity).apply {
                    text = if (plan.context.manualArea != null) "Selected map area" else "Your planned route"
                    setTextColor(INK)
                    isChecked = plan === selection
                    minimumHeight = dp(44)
                    setOnClickListener {
                        selection = plan
                        for (index in 0 until childCount) {
                            (getChildAt(index) as? android.widget.RadioButton)?.isChecked = getChildAt(index) === this
                        }
                        primary?.isEnabled = consent
                    }
                })
            }
            addView(android.widget.RadioButton(activity).apply {
                text = if (selectedArea != null) "Choose a different area" else "An area on the map"
                setTextColor(INK)
                isEnabled = canChooseArea()
                minimumHeight = dp(44)
                setOnClickListener {
                    sheet.dialog.dismiss()
                    chooseArea()
                }
            })
            addView(android.widget.Switch(activity).apply {
                text = "Share public reports this session"
                setTextColor(INK)
                minHeight = dp(48)
                setOnCheckedChangeListener { _, checked ->
                    consent = checked
                    primary?.isEnabled = checked && selection != null
                }
            })
            addView(atlas.text(
                "Other hikers can receive the report’s location, time and note. Your route and live location stay on this phone.",
                15f, atlas.muted,
            ), margin(top = 8))
        }
        sheet.content(body)
        primary = atlas.button("", primary = true) {}.also(sheet::footer)
        sheet.show { detach(); closed() }
        connect()
        watching = scope.launch {
            while (isActive) {
                refresh()
                delay(300L)
            }
        }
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
        dialog = null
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
                "Nearby session active",
                "${owner.fieldPlan?.summary.orEmpty()}\n\nKeep TrailMesh open for Nearby exchange. Background and screen-off exchange depend on your device and have not been verified." +
                    if (activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) ""
                    else "\n\nNotifications are off. To stop sharing, return to Nearby.",
                "Stop sharing", Command.Stop,
            )
            owner.fieldStarting || awaitingPermission -> Screen("Starting Nearby", "Waiting for Android.")
            owner.state == ReportSessionState.clockFailure -> Screen(
                "Sharing paused", "The device clock moved backward. Check the date and time before recovering.",
                "Check clock", Command.Clock, if (consented) "Stop sharing" else null,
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
                "Try again", Command.Resume, "Settings",
            )
            missingPermissions.isEmpty() && !owner.bluetoothEnabled() -> Screen(
                "Bluetooth is off or unavailable", "Turn on Bluetooth before starting or resuming sharing.",
                "Bluetooth settings", Command.Bluetooth, if (consented || owner.canResume) "Stop sharing" else null,
            )
            consented || owner.canResume -> Screen(
                if (owner.canResume && owner.fieldPlan == null && !consented) "Session interrupted" else "Sharing paused",
                if (owner.fieldPlan == null && !consented) "Choose an area or route to start sharing again."
                else if (owner.state == ReportSessionState.radioUnavailable) "Nearby couldn't start or continue. Check the connection and try again."
                else if (owner.state == ReportSessionState.interrupted) owner.message
                else "Open TrailMesh when starting or resuming a session.",
                if (consented) "Resume sharing" else "Start sharing",
                if (consented) Command.Resume else Command.Choose,
                "Stop sharing",
            )
            !canChooseArea() -> Screen(
                "Choose a map area", "Open a downloaded map before starting a Nearby session.",
            )
            else -> Screen(
                if (owner.message.startsWith("Stopped")) "Sharing stopped" else "Ready to share",
                "Choose where to exchange public trail reports.",
                "Start sharing", Command.Choose,
            )
        }
        if (rendered == screen) return
        rendered = screen
        stateView?.text = screen.title
        stateView?.visibility = if (screen.command == Command.Choose) View.GONE else View.VISIBLE
        detailView?.text = screen.detail
        setup?.visibility = if (screen.command == Command.Choose && canChooseArea()) View.VISIBLE else View.GONE
        primary?.let { button ->
            button.visibility = if (screen.primary == null) View.GONE else View.VISIBLE
            button.text = screen.primary.orEmpty()
            button.isEnabled = screen.command != Command.Choose || consent && selection != null
            button.setOnClickListener {
                when (screen.command) {
                    Command.Choose -> if (consent && selection != null) {
                        approved = selection
                        startApproved()
                    }
                    Command.Resume -> startApproved()
                    Command.Stop -> stop()
                    Command.Clock -> confirmClockRecovery()
                    Command.Bluetooth -> settings(Settings.ACTION_BLUETOOTH_SETTINGS)
                    Command.Connect -> connect()
                    null -> Unit
                }
            }
        }
        secondary?.let { button ->
            button.visibility = if (screen.secondary == null) View.GONE else View.VISIBLE
            button.text = screen.secondary.orEmpty()
            button.setOnClickListener {
                if (screen.secondary == "Settings") settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                else stop()
            }
        }
    }

    private fun synchronizeStop(owner: FieldReportSessionService) {
        if (observedStopRevision == owner.stopRevision) return
        observedStopRevision = owner.stopRevision
        approved = null
        awaitingPermission = false
    }

    private fun stop() {
        approved = null
        awaitingPermission = false
        service?.stopSharing()
        refresh()
    }

    private fun text(value: String, size: Float, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(INK)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        if (size == 30f && Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun action(value: String, prominent: Boolean = false, click: () -> Unit) = Button(activity).apply {
        text = value
        isAllCaps = false
        minimumHeight = dp(48)
        stateListAnimator = null
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setTextColor(if (prominent) Color.WHITE else INK)
        background = RippleDrawable(ColorStateList.valueOf(if (prominent) 0x33FFFFFF else 0x190E4185),
            GradientDrawable().apply {
                setColor(if (prominent) ACCENT else PAPER)
                cornerRadius = dp(10).toFloat()
            }, null)
        setOnClickListener { click() }
    }

    private fun margin(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    private data class Screen(
        val title: String,
        val detail: String,
        val primary: String? = null,
        val command: Command? = null,
        val secondary: String? = null,
    )

    private enum class Command { Choose, Resume, Stop, Clock, Bluetooth, Connect }

}
