package org.trailmesh.app.messaging

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*
import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.R

class ContactsActivity : Activity() {
    private val scope = MainScope()
    private val store by lazy { ContactStore(applicationContext) }
    private val colors by lazy { AtlasPalette(this) }
    private lateinit var body: LinearLayout
    private lateinit var book: ContactBook
    private var scanResult: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        if (colors.dark) setTheme(R.style.TrailMesh_Dark)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(24))
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(colors.paper)
            addView(body)
        })
        refresh { store.load() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh(load: () -> ContactBook) {
        body.removeAllViews()
        label("Opening private contacts…")
        scope.launch {
            try {
                book = withContext(Dispatchers.IO) { load() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                body.removeAllViews()
                label("Couldn’t open or save your contacts. Unlock your phone and try again.")
                action("Reload contacts") { refresh { store.load() } }
                action("Back") { finish() }
                return@launch
            }
            val result = scanResult
            scanResult = null
            if (result == null) home() else review(result)
        }
    }

    private fun home(message: String? = null) {
        body.removeAllViews()
        action("Done") { finish() }
        label("Private contacts", 26)
        message?.let { label(it) }
        label("Scan each other’s code in person. Names stay on this phone. Losing your keys can make past chats unreadable. There’s no cloud recovery.")
        action("Scan a code", true) {
            val options = ScanOptions().setDesiredBarcodeFormats(BarcodeFormat.QR_CODE.name)
                .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)
                .setBeepEnabled(false).setPrompt("Scan a TrailMesh contact code")
            startActivityForResult(options.createScanIntent(this), 1)
        }
        action("Show my code") {
            val card = book.mailbox.card
            body.removeAllViews()
            action("Back") { home() }
            label("My contact code", 24)
            val image = BarcodeEncoder().encodeBitmap(card.qr, BarcodeFormat.QR_CODE, 768, 768)
            body.addView(ImageView(this).apply {
                setImageBitmap(image)
                contentDescription = "TrailMesh contact QR code"
                adjustViewBounds = true
                maxHeight = dp(340)
            })
            label(card.fingerprint, 18)
            label("Check that all five groups match on the other phone.")
        }
        action("Private exchange") {
            startActivity(Intent(this, PrivateExchangeActivity::class.java))
        }
        label("Verified contacts", 20)
        if (book.contacts.isEmpty()) label("No contacts yet.")
        book.contacts.forEach { (name, contact) ->
            action(name) {
                startActivity(Intent(this, ChatActivity::class.java)
                    .putExtra("contact", contact.card.digest.toByteArray()))
            }
            action("Verify or remove $name") {
                AlertDialog.Builder(this).setTitle(name).setMessage(contact.card.fingerprint)
                    .setPositiveButton("Done", null)
                    .setNegativeButton("Remove contact") { _, _ ->
                        AlertDialog.Builder(this).setTitle("Remove $name?")
                            .setMessage("History stays encrypted. Clear it in chat first to delete it. Reopening requires the same verified code.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Remove") { _, _ -> refresh { store.update(book) { it.remove(name) } } }
                            .show()
                    }.show()
            }
        }
    }

    @Deprecated("Platform Activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        if (data?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            AlertDialog.Builder(this)
                .setTitle("Camera access is off")
                .setMessage("Allow camera access in Settings to scan a contact. You can still show your code.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$packageName")))
                }.show()
            return
        }
        if (resultCode != RESULT_OK) return
        val value = data?.getStringExtra(Intents.Scan.RESULT).orEmpty()
        if (::book.isInitialized) review(value) else scanResult = value
    }

    private fun review(value: String) {
        val card = try {
            scanCard(value)
        } catch (_: Exception) {
            return home("Invalid TrailMesh code. Ask the other person to open Show my code.")
        }
        try {
            book.checkCard(card)
        } catch (error: IllegalArgumentException) {
            return home(error.message)
        }
        body.removeAllViews()
        action("Cancel") { home() }
        label("Verify contact", 24)
        label("Compare all five groups with the other phone. Only save if they match.")
        label(card.fingerprint, 18)
        val name = EditText(this).apply {
            hint = "Name on this phone"
            setSingleLine()
            setTextColor(colors.ink)
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        }
        body.addView(name)
        val error = label("")
        action("Codes match · Save contact", true) {
            val label = name.text.toString()
            try {
                val next = book.add(label, card, card.fingerprint)
                refresh { store.update(book) { next } }
            } catch (failure: IllegalArgumentException) {
                error.text = failure.message
            }
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Int = 16) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        if (size > 16) typeface = Typeface.DEFAULT_BOLD
        setTextColor(colors.ink)
        setPadding(0, dp(10), 0, dp(10))
        body.addView(this)
    }

    private fun action(title: String, primary: Boolean = false, click: () -> Unit) {
        body.addView(Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(if (primary) Color.WHITE else colors.ink)
            background = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(if (primary) this@ContactsActivity.colors.action else this@ContactsActivity.colors.tinted)
            }
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }
}
