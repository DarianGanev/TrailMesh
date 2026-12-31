package org.trailmesh.app

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.text.SpannableString
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

internal class CairnWelcome(
    activity: Activity,
    dark: Boolean,
    step: Int,
    back: (() -> Unit)?,
    skip: () -> Unit,
    start: () -> Unit,
) : ScrollView(activity) {
    private val ink = if (dark) Color.WHITE else 0xff0c243b.toInt()
    private val muted = if (dark) 0xffbdccda.toInt() else 0xff486077.toInt()
    private val skyInk = 0xff0e2439.toInt()
    private val blue = 0xff144fc6.toInt()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    init {
        val summit = back != null
        val sharing = step == 4
        val route = step in 2..3
        val report = step == 3
        isFillViewport = true
        setBackgroundColor(if (dark) 0xff101d2a.toInt() else Color.WHITE)
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(column, MATCH_PARENT, WRAP_CONTENT)
        val hero = object : FrameLayout(context) {
            // Reserve room for the panel before measuring the image at its final size.
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    MeasureSpec.makeMeasureSpec(dp(188), MeasureSpec.EXACTLY)
                } else heightMeasureSpec
                super.onMeasure(widthMeasureSpec, height)
            }
        }
        column.addView(hero, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
        if (summit) hero.addView(summitMap(route, report, sharing, start), MATCH_PARENT, MATCH_PARENT)
        else hero.addView(ImageView(context).apply {
            setImageResource(R.drawable.malyovitsa_valley)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, MATCH_PARENT, MATCH_PARENT)
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(if (summit) 20 else 26), dp(16), dp(20), dp(36))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99ffffff.toInt(), Color.TRANSPARENT))
        }
        hero.addView(header, MATCH_PARENT, WRAP_CONTENT)
        if (back != null) {
            header.addView(android.widget.ImageButton(context).apply {
                contentDescription = "Back"
                setImageResource(R.drawable.ic_atlas_back)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xedffffff.toInt()) }
                elevation = dp(2).toFloat()
                setOnClickListener { back() }
            }, dp(44), dp(44))
            val progress = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                orientation = LinearLayout.VERTICAL
                contentDescription = "Sample hike, step $step of 4"
                addView(label("Sample hike", 14f, 650, skyInk), WRAP_CONTENT, WRAP_CONTENT)
                addView(LinearLayout(context).apply {
                    setPadding(0, dp(8), 0, 0)
                    repeat(4) { index ->
                        addView(android.view.View(context).apply {
                            background = GradientDrawable().apply {
                                cornerRadius = dp(2).toFloat()
                                setColor(if (index < step) blue else 0x3010273c)
                            }
                        }, LinearLayout.LayoutParams(dp(26), dp(4)).apply { setMargins(dp(2), 0, dp(2), 0) })
                    }
                }, WRAP_CONTENT, WRAP_CONTENT)
            }
            header.addView(progress, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (sharing) marginStart = dp(10)
            })
        } else header.addView(label("TrailMesh", 24f, 800, skyInk).apply {
            letterSpacing = -0.029f
            symbol(R.drawable.cairn_mountain, 30, skyInk)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(label(if (sharing) "Close" else if (summit) "Skip" else "Skip tour", 15f, 650, skyInk).apply {
            minimumHeight = dp(44)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { skip() }
        })

        val compact = resources.configuration.screenWidthDp <= 355 || resources.configuration.screenHeightDp <= 720
        val inset = dp(if (compact) 18 else 24)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, dp(if (compact) 16 else 24), inset, dp(if (compact) 4 else 8))
        }
        val bottom = if (sharing && !compact) dp(6) else if (summit && !sharing) dp(if (compact) 16 else 20) else dp(if (compact) 4 else 8)
        if (summit) {
            val r = dp(28).toFloat()
            panel.background = GradientDrawable().apply {
                setColor(if (dark) 0xff101d2a.toInt() else Color.WHITE)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            panel.setPadding(inset, panel.paddingTop, inset, bottom)
        }
        column.addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            if (summit) topMargin = -dp(26)
        })
        if (Build.VERSION.SDK_INT >= 30) {
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout())
                header.setPadding(dp(if (summit) 20 else 26), maxOf(dp(16), bars.top), dp(20), dp(36))
                panel.setPadding(inset, panel.paddingTop, inset, maxOf(bottom, bars.bottom - if (summit && !sharing) 0 else dp(12)))
                insets
            }
        }
        fun row(view: TextView, gap: Int) {
            panel.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(gap) })
        }

        val titleSize = if (summit) (resources.configuration.screenWidthDp * .074f).coerceIn(26f, 32f) else (resources.configuration.screenWidthDp * .076f).coerceIn(25f, 34f)
        row(label(if (sharing) "Pass the word along" else if (report) "Loose rocks" else if (route) "Hut to summit" else if (summit) "Choose a summit" else "Hike beyond coverage", titleSize, 700).apply {
            letterSpacing = -.035f
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, 0)
        if (report) {
            val quote = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(3), dp(14), dp(4))
                addView(label("Sample report · 38 min ago", 13f, 500, muted))
                addView(label("Loose stones on the turn above the lake. The path is still visible.",
                    if (compact) 15f else 17f, 400).apply {
                    setPadding(0, dp(11), 0, 0)
                    setLineSpacing(0f, 1.18f)
                })
            }
            val block = LinearLayout(context).apply {
                addView(android.view.View(context).apply { setBackgroundColor(0xffbf6326.toInt()) }, dp(3), MATCH_PARENT)
                addView(quote, MATCH_PARENT, WRAP_CONTENT)
            }
            panel.addView(block, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        } else if (route) {
            val stats = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(53)
            }
            val stroke = if (dark) 0x44ffffff else 0xffd9e3ed.toInt()
            val size = (resources.configuration.screenWidthDp * .057f).coerceIn(19f, 24f)
            fun metric(value: String, name: String) {
                val group = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label(value, size, 700))
                    addView(label(name, 13f, 500, muted).apply { setPadding(0, dp(4), 0, 0) })
                }
                if (stats.childCount > 0) {
                    stats.addView(android.widget.Space(context), LinearLayout.LayoutParams(0, 1, 1f))
                    stats.addView(android.view.View(context).apply { setBackgroundColor(stroke) }, 1, MATCH_PARENT)
                    group.setPadding(dp(if (compact) 10 else 20), 0, 0, 0)
                }
                stats.addView(group, WRAP_CONTENT, WRAP_CONTENT)
            }
            metric("4.1 km", "Distance")
            metric("2 h 08 m", "Est. time")
            metric("740 m", "Ascent")
            panel.addView(stats, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(if (compact) 12 else 22)
                bottomMargin = dp(if (compact) 8 else 16)
            })
            panel.addView(android.view.View(context).apply { setBackgroundColor(stroke) }, MATCH_PARENT, 1)
        }
        row(label(if (sharing) "Open Nearby, choose a route or area and start sharing. Nearby phones can exchange public reports over Bluetooth."
            else if (report) "To add your own observation, open Reports, choose Leave a report and mark the spot."
            else if (route) "Tap the orange marker to see what a hiker spotted on the way up."
            else if (summit) "Tap Malyovitsa Peak on the map. To find another place, use Search."
            else "Download a map before you leave. You can plan a hike and exchange trail reports even without cell service.",
            if (compact) 15f else 17f, 400, muted).apply {
            setLineSpacing(0f, 1.18f)
        }, if (compact) 8 else if (sharing) 16 else if (route) 19 else 12)
        if (sharing) row(label("Reports include the spot, time and note. Your route and live location stay private.",
            if (compact) 14f else 15f, 550).apply {
            symbol(R.drawable.cairn_lock, 21, if (dark) muted else blue)
            setLineSpacing(0f, 1.18f)
        }, if (compact) 12 else 24)
        else if (!route) row(label(if (summit) "From Malyovitsa Hut" else "Settings → Offline maps", if (compact) 14f else 15f, 550).apply {
            symbol(if (summit) R.drawable.cairn_house else R.drawable.cairn_download, 21, if (dark) muted else blue)
        }, if (compact) 12 else 20)
        row(label(if (sharing) "Explore the map" else if (report) "See how sharing works" else if (route) "Read the report" else if (summit) "Choose Malyovitsa Peak" else "Try a sample hike", if (compact) 16f else 17f, 650, Color.WHITE).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(if (compact) 48 else 52)
            val shape = GradientDrawable().apply { setColor(blue); cornerRadius = dp(26).toFloat() }
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33ffffff), shape, null)
            setOnClickListener { start() }
        }, if (compact) 16 else 24)
        if (sharing) row(label("Sharing stays off in this demo.", if (compact) 12f else 13f, 400, muted).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
        }, 0)
        if (!summit) row(label("", if (compact) 12f else 13f, 400, muted).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            val prefix = "Map data © "
            text = SpannableString(prefix + "OpenStreetMap contributors").apply {
                setSpan(UnderlineSpan(), prefix.length, length, 0)
            }
            setOnClickListener {
                val url = Uri.parse("https://www.openstreetmap.org/copyright")
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, url))
                } catch (_: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(context, url.toString(), android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }, 0)
    }

    private fun summitMap(route: Boolean, report: Boolean, sharing: Boolean, choose: () -> Unit): FrameLayout {
        val map = FrameLayout(context)
        val terrain = ImageView(context).apply {
            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
            setImageBitmap(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.cairn_terrain, options))
            scaleType = ImageView.ScaleType.MATRIX
        }
        map.addView(terrain, MATCH_PARENT, MATCH_PARENT)
        val trail = if (route) SampleTrail(context, animate = !report) else null
        if (trail != null) map.addView(trail, MATCH_PARENT, MATCH_PARENT)
        fun marker(icon: Int, action: String? = null): ImageView {
            val active = action != null
            val size = dp(if (active) 46 else 34)
            val pin = ImageView(context).apply {
                setImageResource(icon)
                setColorFilter(if (active) Color.WHITE else skyInk)
                val pad = (size - dp(21)) / 2
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (!active) Color.WHITE else if (route) 0xffa3450b.toInt() else blue)
                    if (active) setStroke(dp(3), Color.WHITE)
                }
                elevation = dp(4).toFloat()
                if (active) {
                    contentDescription = action
                    setOnClickListener { choose() }
                }
            }
            map.addView(pin, size, size)
            return pin
        }
        val hut = marker(R.drawable.cairn_house)
        val ring = android.view.View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (route) 0x22a3450b else 0x241555cb) }
        }
        map.addView(ring, dp(60), dp(60))
        val peak = marker(R.drawable.cairn_mountain, if (route) null else "Malyovitsa Peak")
        val hazard = if (route) marker(R.drawable.cairn_alert, "Hazard") else null
        fun caption(text: String) = label(text, 15f, 750, skyInk).apply {
            setShadowLayer(dp(4).toFloat(), 0f, 0f, Color.WHITE)
            map.addView(this, WRAP_CONTENT, WRAP_CONTENT)
        }
        val origin = caption("Malyovitsa Hut")
        val destination = caption("Malyovitsa Peak").apply { if (!route) setOnClickListener { choose() } }
        if (sharing) {
            ring.visibility = GONE
            if (Build.VERSION.SDK_INT >= 31) {
                val blur = 1.5f * resources.displayMetrics.density
                terrain.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP))
            }
            map.addView(ExchangeDemo(context), MATCH_PARENT, MATCH_PARENT)
        }
        if (report || sharing) {
            listOf(hut, peak, origin, destination).forEach { it.visibility = android.view.View.GONE }
            hazard?.apply {
                setOnClickListener(null)
                isClickable = false
                isFocusable = false
                contentDescription = "Loose rocks"
            }
        }
        map.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val w = map.width.toFloat()
            val h = map.height.toFloat()
            val top = minOf(dp(114).toFloat(), h * .34f)
            val bottom = h - dp(64)
            val zoom = if (report) .78f * resources.displayMetrics.density else minOf((bottom - top) / 714, (w - dp(128)) / 355, .72f * resources.displayMetrics.density)
            val z = maxOf(w / 3200, h / 3200, zoom)
            val focus = if (report) trail?.reportPoint else null
            val x = w / 2 - (focus?.x ?: 1770f) * z
            val y = (top + bottom) / 2 - (focus?.y ?: 1846f) * z
            terrain.imageMatrix = android.graphics.Matrix().apply {
                setScale(2 * z, 2 * z)
                postTranslate(x, y)
            }
            fun place(view: android.view.View, cx: Float, cy: Float) {
                view.x = cx - view.width / 2f
                view.y = cy - view.height / 2f
            }
            place(hut, x + 1913 * z, y + 1482 * z)
            place(peak, x + 1609 * z, y + 2025 * z)
            if (trail != null && hazard != null) {
                trail.project(x, y, z)
                place(hazard, trail.hazard.x, trail.hazard.y)
                place(ring, trail.hazard.x, trail.hazard.y)
            } else place(ring, x + 1609 * z, y + 2025 * z)
            place(origin, x + 1913 * z - dp(23) - origin.width / 2f, y + 1482 * z)
            place(destination, x + 1609 * z + dp(31) + destination.width / 2f, y + 2025 * z)
        }
        return map
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    private fun label(value: String, size: Float, weight: Int, color: Int = ink) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false)
            else if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun TextView.symbol(id: Int, size: Int, color: Int) {
        val image = resources.getDrawable(id, context.theme).mutate()
        image.setBounds(0, 0, dp(size), dp(size))
        image.setTint(color)
        setCompoundDrawablesRelative(image, null, null, null)
        compoundDrawablePadding = dp(8)
    }
}

private class SampleTrail(context: android.content.Context, private val animate: Boolean) : android.view.View(context) {
    private val points = resources.openRawResource(R.raw.cairn_route).bufferedReader().use {
        val data = org.json.JSONArray(it.readText())
        List(data.length()) { index ->
            val pair = data.getJSONArray(index)
            PointF(pair.getDouble(0).toFloat(), pair.getDouble(1).toFloat())
        }
    }
    val reportPoint = points[284]
    val hazard = PointF()
    private val path = Path()
    private val measure = android.graphics.PathMeasure()
    private val segment = Path()
    private var fraction = 1f
    private val reveal = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900
        interpolator = android.view.animation.DecelerateInterpolator()
        addUpdateListener {
            fraction = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) reveal.start()
    }

    override fun onDetachedFromWindow() {
        reveal.cancel()
        super.onDetachedFromWindow()
    }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    fun project(x: Float, y: Float, zoom: Float) {
        path.rewind()
        points.forEachIndexed { index, point ->
            val px = x + point.x * zoom
            val py = y + point.y * zoom
            if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
            if (index == 284) hazard.set(px, py)
        }
        measure.setPath(path, false)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        segment.rewind()
        measure.getSegment(0f, measure.length * fraction, segment, true)
        pen.strokeWidth = 9 * resources.displayMetrics.density
        pen.color = Color.WHITE
        canvas.drawPath(segment, pen)
        pen.strokeWidth = 5 * resources.displayMetrics.density
        pen.color = 0xff155bd8.toInt()
        canvas.drawPath(segment, pen)
    }
}

private class ExchangeDemo(context: android.content.Context) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = android.graphics.DashPathEffect(floatArrayOf(6f, 4f), 0f)
    private val bubble = Path()
    private val corners = floatArrayOf(16f, 16f, 16f, 16f, 4f, 4f, 16f, 16f)
    private val ink = 0xff10273c.toInt()
    private val blue = 0xff144fc6.toInt()
    private val icons = listOf(R.drawable.ic_atlas_locate, R.drawable.cairn_person,
        R.drawable.cairn_message, R.drawable.cairn_alert).associateWith { context.getDrawable(it)!!.mutate() }
    private var time = 1460f
    private var reducedMotion = false
    private val animation = android.animation.ValueAnimator.ofFloat(0f, 1460f).apply {
        duration = 1460
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { time = it.animatedValue as Float; invalidate() }
    }

    init {
        contentDescription = "Sample exchange. A loose rocks report travels from you to a nearby hiker."
        setBackgroundColor(0x55eef6fa)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        reducedMotion = !android.animation.ValueAnimator.areAnimatorsEnabled()
        if (!reducedMotion) animation.start()
    }

    override fun onDetachedFromWindow() {
        animation.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val w = width / density
        canvas.scale(density, density)
        canvas.translate(w / 2, height / density / 2)
        val offset = w * .28f
        fun icon(id: Int, x: Float, y: Float, color: Int) {
            val image = icons.getValue(id)
            image.setTint(color)
            val left = x.roundToInt() - 10
            val top = y.roundToInt() - 10
            image.setBounds(left, top, left + 20, top + 20)
            image.draw(canvas)
        }
        fun paper() {
            paint.color = Color.WHITE
            paint.setShadowLayer(9f, 0f, 3f, 0x33112c45)
        }
        paint.color = blue
        paint.strokeWidth = 2f
        paint.pathEffect = dash
        canvas.drawLine(-w * .187f, 0f, w * .187f, 0f, paint)
        paint.pathEffect = null
        paper()
        canvas.drawCircle(-offset, 0f, 24f, paint)
        canvas.drawCircle(offset, 0f, 24f, paint)
        paint.clearShadowLayer()
        paint.color = blue
        canvas.drawCircle(-offset, 0f, 21f, paint)
        icon(R.drawable.ic_atlas_locate, -offset, 0f, Color.WHITE)
        icon(R.drawable.cairn_person, offset, 0f, ink)
        paint.color = ink
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 14f
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.setShadowLayer(4f, 0f, 0f, Color.WHITE)
        canvas.drawText("You", -offset, 47f, paint)
        canvas.drawText("Nearby hiker", offset, 47f, paint)
        val t = if (reducedMotion) .5f else (time / 1400).coerceAtMost(1f)
        val x = w * .13f * (2 * t * t * (3 - 2 * t) - 1)
        val opacity = minOf(t * 4, 1f, (1 - t) * 5)
        canvas.saveLayerAlpha(null, (255 * opacity).toInt())
        paper()
        canvas.drawCircle(x, 0f, 17f, paint)
        icon(R.drawable.cairn_message, x, 0f, blue)
        canvas.restore()
        val delivered = ((time - 1100) / 360).coerceIn(0f, 1f)
        canvas.saveLayerAlpha(null, (255 * delivered).toInt())
        canvas.translate(w * .44f, 8 * (1 - delivered))
        paper()
        bubble.rewind()
        bubble.addRoundRect(-139f, -89f, 0f, -48f, corners, Path.Direction.CW)
        canvas.drawPath(bubble, paint)
        paint.clearShadowLayer()
        icon(R.drawable.cairn_alert, -115f, -69f, 0xff964308.toInt())
        paint.color = ink
        paint.textSize = 15f
        canvas.drawText("Loose rocks", -55f, -63f, paint)
        canvas.restore()
    }
}
