package org.trailmesh.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.net.http.SslError
import android.view.Gravity
import android.view.View
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView

private const val WORLD_MAP = "https://www.openstreetmap.org/export/embed.html?bbox=22.3,41.2,28.8,44.3&layer=mapnik"

@SuppressLint("SetJavaScriptEnabled")
internal fun AtlasUi.showWorldMap() {
    val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
    val page = column().apply {
        setBackgroundColor(paper)
        fitsSystemWindows = true
    }
    val header = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(4), 0)
        addView(TextView(activity).apply {
            text = "Online world map"
            textSize = 18f
            setTextColor(ink)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(button("Done") { dialog.dismiss() })
    }
    page.addView(header)
    val map = WebView(activity)
    lateinit var retry: View
    retry = button("Map unavailable. Tap to retry") {
        retry.visibility = View.GONE
        map.visibility = View.VISIBLE
        map.loadUrl(WORLD_MAP)
    }
    retry.visibility = View.GONE
    page.addView(retry)
    page.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
    // The official embed runs Leaflet. Keep it separate from the offline renderer.
    map.settings.apply {
        allowFileAccess = false
        allowContentAccess = false
        javaScriptEnabled = true
    }
    map.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.hasGesture() && request.url.scheme == "https") {
                val link = Intent(Intent.ACTION_VIEW, request.url)
                if (link.resolveActivity(activity.packageManager) != null) activity.startActivity(link)
            }
            return true
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            showFailure()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) showFailure()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) showFailure()
        }

        private fun showFailure() {
            map.visibility = View.GONE
            retry.visibility = View.VISIBLE
        }
    }
    dialog.setContentView(page)
    show(dialog) {
        page.removeView(map)
        map.destroy()
    }
    map.loadUrl(WORLD_MAP)
}
