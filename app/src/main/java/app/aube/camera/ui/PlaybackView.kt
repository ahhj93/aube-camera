package app.aube.camera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import app.aube.camera.Photo
import app.aube.camera.PhotoInfo
import app.aube.camera.PhotoStore
import app.aube.camera.R
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Image playback: full screen, zoom, shooting data with histogram, index and erase. */
@SuppressLint("ViewConstructor")
class PlaybackView(ctx: Context, private val listener: Listener) : LcdView(ctx) {
    interface Listener {
        fun onShare(p: Photo)
        fun onPlaybackClosed()
    }

    private class Details(val info: PhotoInfo?, val hist: IntArray)

    private var photos: List<Photo> = emptyList()
    private var index = 0
    private var loaded = false
    private var infoMode = 1
    private var grid = false
    private var askDelete = false
    private var deleteYes = false
    private var note: String? = null

    private var scale = 1f
    private var panX = 0f
    private var panY = 0f
    private var drag = 0f

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val large = LruCache<Long, Bitmap>(3)
    private val thumbs = LruCache<Long, Bitmap>(48)
    private val details = LruCache<Long, Details>(12)
    private val pending = HashSet<String>()
    private val r = RectF()
    private val path = Path()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)

    fun open() {
        loaded = false; grid = false; askDelete = false; note = null; resetZoom()
        load { photos.lastIndex }
    }

    private fun load(pick: () -> Int) {
        worker.execute {
            val l = try { PhotoStore.list(context) } catch (e: Exception) { emptyList() }
            main.post { photos = l; index = pick().coerceIn(0, max(0, l.lastIndex)); loaded = true; invalidate() }
        }
    }

    fun shutdown() { worker.shutdownNow() }

    // ------------------------------------------------------------------ buttons

    fun turn(d: Int) {
        when {
            askDelete -> deleteYes = d > 0
            else -> show(index + d)
        }
        invalidate()
    }

    fun key(b: Btn) {
        if (askDelete) {
            when (b) {
                Btn.LEFT, Btn.RIGHT -> deleteYes = b == Btn.RIGHT
                Btn.SET -> if (deleteYes) delete() else askDelete = false
                Btn.MENU, Btn.TRASH -> askDelete = false
                Btn.PLAY -> listener.onPlaybackClosed()
                else -> {}
            }
            invalidate(); return
        }
        when (b) {
            Btn.LEFT -> show(index - 1)
            Btn.RIGHT -> show(index + 1)
            Btn.UP -> if (grid) show(index - COLS)
            Btn.DOWN -> if (grid) show(index + COLS)
            Btn.SET -> { grid = !grid; resetZoom() }
            Btn.INFO -> { if (grid) grid = false else infoMode = (infoMode + 1) % 3; resetZoom() }
            Btn.TRASH -> if (photos.isNotEmpty()) { askDelete = true; deleteYes = false; grid = false; resetZoom() }
            Btn.PLAY, Btn.MENU -> back()
            else -> {}
        }
        invalidate()
    }

    fun back() {
        when {
            askDelete -> askDelete = false
            scale > 1f -> resetZoom()
            else -> listener.onPlaybackClosed()
        }
        invalidate()
    }

    private fun show(i: Int) {
        if (photos.isEmpty()) return
        note = null
        index = if (grid) i.coerceIn(photos.indices) else i.mod(photos.size) // playback wraps around, as on a real camera
        resetZoom()
    }

    private fun resetZoom() { scale = 1f; panX = 0f; panY = 0f; drag = 0f }

    private fun delete() {
        val p = photos.getOrNull(index) ?: return
        askDelete = false
        if (PhotoStore.delete(context, p)) load { index } else note = context.getString(R.string.erase_protected)
    }

    // ------------------------------------------------------------------ loading

    private fun <T : Any> cached(cache: LruCache<Long, T>, kind: String, p: Photo, make: () -> T?): T? {
        cache[p.id]?.let { return it }
        val k = "$kind${p.id}"
        if (pending.add(k) && !worker.isShutdown) worker.execute {
            val v = try { make() } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
            main.post {
                if (v != null) { cache.put(p.id, v); pending.remove(k) } // a failure stays marked: no endless retry
                invalidate()
            }
        }
        return null
    }

    private fun image(p: Photo) = cached(large, "L", p) { PhotoStore.decode(context, p.uri, 1600) }
    private fun thumb(p: Photo) = cached(thumbs, "T", p) { PhotoStore.decode(context, p.uri, 200) }

    private fun details(p: Photo) = cached(details, "D", p) {
        val hist = IntArray(64)
        PhotoStore.decode(context, p.uri, 200)?.let { b ->
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            for (v in px) hist[((v shr 16 and 255) * 54 + (v shr 8 and 255) * 183 + (v and 255) * 19) shr 10]++
            b.recycle()
        }
        Details(PhotoStore.info(context, p.uri), hist)
    }

    // ------------------------------------------------------------------ drawing

    override fun render(c: Canvas) {
        c.drawColor(Color.BLACK)
        val p = photos.getOrNull(index)
        if (p == null) {
            if (loaded) g.text(c, context.getString(R.string.no_image), w / 2, h / 2, 22 * u, C.GREY)
            return
        }
        if (grid) { drawGrid(c); return }
        if (infoMode == 2 && scale == 1f) drawDetails(c, p)
        else {
            drawImage(c, p, drag)
            if (scale == 1f && photos.size > 1 && drag != 0f) {
                drawImage(c, photos[(index + if (drag < 0) 1 else -1).mod(photos.size)], drag + if (drag < 0) w else -w)
            }
            if (infoMode == 1 && scale == 1f && !askDelete) drawCaption(c, p)
            if (scale > 1f) drawNavigator(c)
        }
        if (askDelete) drawDelete(c)
        note?.let {
            r.set(30 * u, h * 0.55f, w - 30 * u, h * 0.66f)
            g.box(c, r, Color.argb(220, 20, 20, 22), 4 * u)
            g.text(c, it, w / 2, r.centerY(), 14 * u, C.ORANGE, maxW = w - 80 * u)
        }
    }

    private fun drawImage(c: Canvas, p: Photo, dx: Float) {
        val b = image(p) ?: thumbs[p.id]
        if (b == null) { g.text(c, "…", w / 2 + dx, h / 2, 30 * u, C.GREY); return }
        fit(b, 0f, 0f, w, h)
        val hw = r.width() / 2 * scale; val hh = r.height() / 2 * scale
        panX = panX.coerceIn(-max(0f, hw - w / 2), max(0f, hw - w / 2))
        panY = panY.coerceIn(-max(0f, hh - h / 2), max(0f, hh - h / 2))
        r.set(w / 2 + dx + panX - hw, h / 2 + panY - hh, w / 2 + dx + panX + hw, h / 2 + panY + hh)
        c.drawBitmap(b, null, r, paint)
    }

    private fun fit(b: Bitmap, l: Float, t: Float, ri: Float, bo: Float) {
        val k = min((ri - l) / b.width, (bo - t) / b.height)
        val cx = (l + ri) / 2; val cy = (t + bo) / 2
        r.set(cx - b.width * k / 2, cy - b.height * k / 2, cx + b.width * k / 2, cy + b.height * k / 2)
    }

    private fun drawCaption(c: Canvas, p: Photo) {
        g.box(c, 0f, 0f, w, 32 * u, C.GLASS)
        g.text(c, "${index + 1}/${photos.size}", 14 * u, 16 * u, 16 * u, align = Paint.Align.LEFT, bold = true)
        if (p.hasRaw) g.text(c, "RAW+JPEG", 100 * u, 16 * u, 13 * u, C.GREY, Paint.Align.LEFT, bold = true)
        g.text(c, p.name.substringBeforeLast('.').replace('_', '-'), w - 96 * u, 16 * u, 16 * u, align = Paint.Align.RIGHT, bold = true)
        Icons.draw(c, Ic.SHARE, w - 30 * u, 16 * u, 20 * u, C.WHITE)
        hit(w - 60 * u, 0f, w, 44 * u) { listener.onShare(p) }
        Icons.draw(c, Ic.AF_WHOLE, w - 72 * u, 16 * u, 22 * u, C.WHITE)
        hit(w - 92 * u, 0f, w - 60 * u, 44 * u) { grid = true; invalidate() }
        g.box(c, 0f, h - 30 * u, w, h, C.GLASS)
        val i = details(p)?.info
        val line = listOfNotNull(i?.speed, i?.aperture, i?.iso?.let { "ISO $it" }).joinToString("   ")
        g.text(c, line, 14 * u, h - 15 * u, 16 * u, align = Paint.Align.LEFT, bold = true)
        g.text(c, date.format(Date(p.takenMs)), w - 14 * u, h - 15 * u, 14 * u, align = Paint.Align.RIGHT)
    }

    private fun drawDetails(c: Canvas, p: Photo) {
        c.drawColor(Color.rgb(16, 16, 18))
        (image(p) ?: thumbs[p.id])?.let { b -> fit(b, 14 * u, 40 * u, w * 0.54f, 208 * u); c.drawBitmap(b, null, r, paint) }
        g.text(c, "${index + 1}/${photos.size}", 14 * u, 20 * u, 16 * u, align = Paint.Align.LEFT, bold = true)
        g.text(c, p.name, w - 14 * u, 20 * u, 16 * u, align = Paint.Align.RIGHT, bold = true)
        val d = details(p) ?: return
        val l = w * 0.58f; val ri = w - 14 * u; val t = 40 * u; val b = 150 * u
        g.box(c, l, t, ri, b, Color.rgb(30, 30, 34))
        val top = max(1, d.hist.sortedArray()[61])
        path.rewind(); path.moveTo(l, b)
        for (i in d.hist.indices) path.lineTo(l + (ri - l) * i / 63f, b - (b - t) * 0.94f * min(1f, d.hist[i].toFloat() / top))
        path.lineTo(ri, b); path.close()
        c.drawPath(path, g.fill.apply { shader = null; color = Color.rgb(214, 214, 218) })
        for (i in 1..3) g.line(c, l + (ri - l) * i / 4, t, l + (ri - l) * i / 4, b, Color.argb(90, 120, 120, 126), 0.8f * u)
        g.text(c, context.getString(R.string.brightness), l, 164 * u, 12 * u, C.GREY, Paint.Align.LEFT)

        val i = d.info
        val y = 246 * u
        g.box(c, 14 * u, y - 24 * u, w - 14 * u, y + 24 * u, Color.rgb(30, 30, 34), 4 * u)
        val cells = listOf(i?.speed ?: "--", i?.aperture ?: "F--", "ISO " + (i?.iso ?: "--"), context.getString(R.string.ev_value, i?.ev ?: "±0"), i?.focal ?: "--")
        val cw = (w - 28 * u) / cells.size
        cells.forEachIndexed { k, s -> g.text(c, s, 14 * u + cw * (k + 0.5f), y, 18 * u, bold = true, maxW = cw - 8 * u) }
        val size = if ((i?.width ?: 0) > 0) "%.1f M   %d×%d".format(i!!.width / 1e6 * i.height, i.width, i.height) else ""
        g.text(c, (if (p.hasRaw) "RAW+JPEG   " else "JPEG   ") + size, 18 * u, 296 * u, 15 * u, align = Paint.Align.LEFT)
        g.text(c, context.getString(R.string.file_size, p.size / 1e6), w - 18 * u, 296 * u, 15 * u, align = Paint.Align.RIGHT)
        g.text(c, date.format(Date(p.takenMs)), 18 * u, 322 * u, 15 * u, C.GREY, Paint.Align.LEFT)
    }

    private fun drawNavigator(c: Canvas) {
        val b = image(photos[index]) ?: return
        fit(b, 0f, 0f, w, h)
        val fw = r.width(); val fh = r.height()
        val nw = 80 * u; val nh = nw * fh / fw
        val l = w - nw - 12 * u; val t = h - nh - 12 * u
        g.box(c, l, t, l + nw, t + nh, Color.argb(130, 60, 60, 64))
        val vw = min(1f, w / (fw * scale)); val vh = min(1f, h / (fh * scale))
        val cx = 0.5f - panX / (fw * scale); val cy = 0.5f - panY / (fh * scale)
        r.set(l + nw * (cx - vw / 2), t + nh * (cy - vh / 2), l + nw * (cx + vw / 2), t + nh * (cy + vh / 2))
        g.frame(c, r, C.WHITE, 1.6f * u)
    }

    private fun drawGrid(c: Canvas) {
        val pad = 8 * u
        val cw = (w - pad * (COLS + 1)) / COLS
        val ch = (h - pad * (ROWS + 1)) / ROWS
        val page = index / (COLS * ROWS)
        for (k in 0 until COLS * ROWS) {
            val i = page * COLS * ROWS + k
            val p = photos.getOrNull(i) ?: break
            val l = pad + (k % COLS) * (cw + pad); val t = pad + (k / COLS) * (ch + pad)
            g.box(c, l, t, l + cw, t + ch, Color.rgb(28, 28, 31))
            thumb(p)?.let { b -> fit(b, l, t, l + cw, t + ch); c.drawBitmap(b, null, r, paint) }
            r.set(l, t, l + cw, t + ch)
            if (i == index) g.frame(c, r, C.ORANGE, 3 * u)
            hit(l, t, l + cw, t + ch) { if (i == index) grid = false else index = i; invalidate() }
        }
        val pages = ceil(photos.size / (COLS * ROWS).toDouble()).toInt()
        if (pages > 1) {
            val y0 = h * page / pages
            g.box(c, w - 4 * u, y0, w - 1 * u, y0 + h / pages, C.GREY, 1.5f * u)
        }
    }

    private fun drawDelete(c: Canvas) {
        val t = h - 88 * u
        g.box(c, 0f, t, w, h, Color.argb(225, 22, 22, 25))
        g.text(c, context.getString(if (photos[index].hasRaw) R.string.erase_confirm_raw else R.string.erase_confirm), w / 2, t + 20 * u, 17 * u, bold = true)
        for ((k, label) in listOf(context.getString(R.string.cancel), context.getString(R.string.erase)).withIndex()) {
            val l = w * (if (k == 0) 0.2f else 0.52f)
            r.set(l, t + 40 * u, l + w * 0.28f, t + 76 * u)
            g.box(c, r, Color.rgb(52, 52, 57), 4 * u)
            if (deleteYes == (k == 1)) g.frame(c, r, C.ORANGE, 2.4f * u, 4 * u)
            g.text(c, label, r.centerX(), r.centerY(), 17 * u, bold = true)
            hit(r) { if (k == 1) delete() else askDelete = false; invalidate() }
        }
    }

    // ------------------------------------------------------------------ touch

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var pinched = false
    private var lastTap = 0L

    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (grid || askDelete) return true
            pinched = true; drag = 0f
            val before = scale
            scale = (scale * d.scaleFactor).coerceIn(0.6f, 10f)
            val k = scale / before
            panX = (panX - (d.focusX - w / 2)) * k + (d.focusX - w / 2)
            panY = (panY - (d.focusY - h / 2)) * k + (d.focusY - h / 2)
            invalidate()
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (scale < 0.85f && !askDelete) grid = true // pinching in from full screen opens the index
            if (scale < 1.02f) resetZoom()
            invalidate()
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (photos.isEmpty()) return true
        pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; moved = false; pinched = false; drag = 0f }
            MotionEvent.ACTION_POINTER_UP -> { // the remaining finger must not make the image jump
                val k = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(k); lastY = e.getY(k)
            }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1) {
                if (abs(e.x - downX) > 12 * u || abs(e.y - downY) > 12 * u) moved = true
                if (moved && !askDelete) {
                    if (scale > 1f) { panX += e.x - lastX; panY += e.y - lastY }
                    else if (!grid && !pinched && photos.size > 1) drag = e.x - downX
                    invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && !pinched) {
                    val now = e.eventTime
                    if (!tap(e.x, e.y) && !grid && !askDelete) {
                        if (now - lastTap < 300) {
                            if (scale > 1f) resetZoom() else { scale = 3f; panX = (w / 2 - e.x) * 2; panY = (h / 2 - e.y) * 2 }
                            lastTap = 0
                        } else lastTap = now
                    }
                } else if (scale == 1f && !pinched && !askDelete) {
                    if (grid && abs(e.y - downY) > 50 * u) show(index + if (e.y < downY) COLS * ROWS else -COLS * ROWS)
                    else if (!grid && abs(drag) > w * 0.15f) show(index + if (drag < 0) 1 else -1)
                }
                drag = 0f
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { drag = 0f; invalidate() }
        }
        return true
    }

    private companion object { const val COLS = 4; const val ROWS = 3 }
}
