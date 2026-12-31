package org.trailmesh.app.messaging

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import kotlinx.coroutines.*
import org.trailmesh.app.AtlasPalette
import org.trailmesh.app.R
import java.text.DateFormat
import java.util.Date

class ChatActivity : Activity() {
    private val scope = MainScope()
    private val palette by lazy { AtlasPalette(this) }
    private lateinit var store: ConversationStore
    private lateinit var thread: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var draft: EditText
    private lateinit var send: Button
    private lateinit var notice: TextView
    private var busy = false
    private var messages = emptyList<ChatMessage>()
    private var loaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        if (palette.dark) setTheme(R.style.TrailMesh_Dark)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(palette.paper)
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = label("Private chat", 18)
        header.addView(button("Back") { finish() })
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Clear") {
            if (::store.isInitialized && !busy && messages.isNotEmpty()) {
                AlertDialog.Builder(this).setTitle("Clear this chat?")
                    .setMessage("Delete local messages and pending sends. Other phones may still have copies.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ -> update {
                        store.clear()
                        emptyList()
                    } }.show()
            }
        })
        root.addView(header)
        root.addView(label("End-to-end encrypted. Relays can’t read messages. Open Private exchange in contacts to send and receive.", 14))
        thread = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(thread) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        notice = label("", 13)
        notice.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        root.addView(notice)
        draft = EditText(this).apply {
            hint = "Message"
            maxLines = 4
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setTextColor(palette.ink)
        }
        send = button("Queue") {
            val text = draft.text.toString()
            update(clearDraft = true) { store.send(text, System.currentTimeMillis()) }
        }
        send.isEnabled = false
        draft.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = validate()
        })
        val composer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        composer.addView(draft, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(send)
        root.addView(composer)
        setContentView(root)
        val expected = intent.getByteArrayExtra("contact")
        scope.launch {
            try {
                val (name, history) = withContext(Dispatchers.IO) {
                    val contacts = ContactStore(applicationContext)
                    val book = contacts.load()
                    val peer = book.contacts.entries.single { it.value.card.digest.toByteArray().contentEquals(expected) }
                    peer.key to contacts.history(book, peer.value)
                }
                title.text = name
                store = history
                update { store.load() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice.text = "Couldn’t open this contact. Go back and check the verified code."
            }
        }
        scope.launch {
            while (isActive) {
                delay(30_000)
                render(false)
            }
        }
    }

    private fun validate() {
        val text = draft.text.toString()
        val size = text.encodeToByteArray().size
        send.isEnabled = loaded && !busy && text.isNotBlank() && size <= 1024
        if (::store.isInitialized) notice.text = if (size > 900) "$size / 1024 bytes" else ""
    }

    private fun update(clearDraft: Boolean = false, change: () -> List<ChatMessage>) {
        if (busy) return
        busy = true
        draft.isEnabled = false
        send.isEnabled = false
        scope.launch {
            try {
                messages = withContext(Dispatchers.IO) { change() }
                loaded = true
                if (clearDraft) draft.text.clear()
                render(true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                loaded = false
                AlertDialog.Builder(this@ChatActivity).setTitle("Couldn’t update chat")
                    .setMessage("Check available storage and try again. Your draft hasn’t been cleared.")
                    .setPositiveButton("Reload") { _, _ -> update { store.load() } }
                    .setNegativeButton("Back") { _, _ -> finish() }.setCancelable(false).show()
            } finally {
                busy = false
                draft.isEnabled = true
                validate()
            }
        }
    }

    private fun render(bottom: Boolean) {
        thread.removeAllViews()
        if (loaded && messages.isEmpty()) thread.addView(label("No messages yet.", 16))
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val now = System.currentTimeMillis()
        messages.forEach { item ->
            val outgoing = item.delivery != null
            val gravity = if (outgoing) Gravity.END else Gravity.START
            val bubble = label(item.text, 17).apply {
                maxWidth = (resources.displayMetrics.widthPixels * 0.8).toInt()
                if (outgoing) setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (outgoing) palette.action else palette.tinted)
                }
            }
            thread.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
                this.gravity = gravity
                setMargins(dp(14), dp(6), dp(14), 0)
            })
            val state = when (item.status(now)) {
                null -> "Received"
                MessageDelivery.PENDING -> "Pending · On this phone"
                MessageDelivery.RELAYED -> "Relayed · Awaiting receipt"
                MessageDelivery.UNKNOWN -> "Delivery unknown · Retry in Private exchange"
                MessageDelivery.EXPIRED -> "Expired · Forwarding stopped"
                MessageDelivery.DELIVERED -> "Delivered"
            }
            thread.addView(label(date.format(Date(item.time)) + " · " + state, 12).apply { this.gravity = gravity })
        }
        if (bottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(if (size < 16) palette.muted else palette.ink)
        setPadding(dp(16), dp(9), dp(16), dp(9))
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { action() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
